package nl.fordos.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nl.fordos.core.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Waargenomen apparaat (Mesh Explorer). Alleen observaties, geen aannames over dekking. */
data class PeerView(
    val address: String,
    val nodeId: String?,
    val lastSeenMs: Long,
    val rssi: Int?,
    val status: String,
    val exchanged: Int,
    val transports: String = "BLE",
)

data class MessageView(val id: String, val peer: String, val text: String, val state: String, val expires: String, val hops: Int?, val priority: String)

data class ContactView(val nodeId: String, val direct: Boolean, val fingerprint: String)

data class UiState(
    val nodeId: String = "",
    val fingerprint: String = "",
    val contacts: List<ContactView> = emptyList(),
    val os: String = "",
    val bluetooth: String = "onbekend",
    val meshRunning: Boolean = false,
    val relayEnabled: Boolean = true,
    val online: Boolean = false,
    val counters: MeshCounters = MeshCounters(0, 0, 0, 0, 0, 0, 0),
    val peers: List<PeerView> = emptyList(),
    val outbox: List<MessageView> = emptyList(),
    val inbox: List<MessageView> = emptyList(),
    val queue: List<MessageView> = emptyList(),
    val log: List<String> = emptyList(),
)

/**
 * Houdt de gedeelde kern vast. Alle aanroepen naar [node] lopen via één seriële thread ([handler]).
 */
class FordosRuntime(val context: Context) {
    private val thread = HandlerThread("fordos-core").apply { start() }
    val handler = Handler(thread.looper)
    val clock = Clock { System.currentTimeMillis() }
    private val prefs = context.getSharedPreferences("fordos", Context.MODE_PRIVATE)
    val log = DiagnosticsLog(clock, capacity = 20_000)

    val crypto: E2eCrypto = BcCrypto()
    private val identityStore = IdentityStore(prefs)
    /** M3: sleutelpaar (Keystore-beveiligd); het apparaat-ID volgt uit de publieke sleutel. */
    val identity: Identity = identityStore.load()?.let { runCatching { Identity.decode(it, crypto) }.getOrNull() }
        ?: Identity.generate(crypto).also { val ok = identityStore.save(it.encode()); log.event("identity_created", "stored" to ok); prefs.edit().remove("node_id").apply() }
    val nodeId: NodeId = identity.nodeId

    /** Testnetwerksleutel: alleen apparaten met dezelfde sleutel nemen deel (zie SECURITY_MODEL.md). */
    var networkKey: String
        get() = prefs.getString("network_key", DEFAULT_TEST_NETWORK_KEY)!!
        set(v) { prefs.edit().putString("network_key", v).apply() }

    @Volatile var node: MeshNode = MeshNode(identity, crypto, MeshConfig(relayEnabled = prefs.getBoolean("relay", true)), clock, log)
        private set
    val registry = SessionRegistry(nodeId)
    val peers = LinkedHashMap<String, PeerView>()
    val transport = BleTransport(context, this)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private val snapshotFile = File(context.filesDir, "mesh-snapshot.bin")
    private var saveScheduled = false

    init {
        handler.post {
            log.event("app_start", "model" to "${Build.MANUFACTURER} ${Build.MODEL}", "os" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "app" to BuildConfigInfo.VERSION, "node" to nodeId)
            if (snapshotFile.exists()) runCatching { node.restore(snapshotFile.readBytes()) }
                .onFailure { log.event("snapshot_restore_failed", "error" to it.message) }
            node.onChange = { scheduleSave(); publish() }
            log.listener = { publishSoon() }
            tick()
        }
    }

    fun post(block: () -> Unit) = handler.post(block)

    private fun tick() {
        node.expire()
        publish()
        handler.postDelayed({ tick() }, 15_000)
    }

    private fun scheduleSave() {
        if (saveScheduled) return
        saveScheduled = true
        handler.postDelayed({
            saveScheduled = false
            val tmp = File(snapshotFile.path + ".tmp")
            tmp.writeBytes(node.snapshot())
            tmp.renameTo(snapshotFile)
        }, 500)
    }

    private var publishScheduled = false
    private fun publishSoon() {
        if (publishScheduled) return
        publishScheduled = true
        handler.postDelayed({ publishScheduled = false; publish() }, 300)
    }

    fun setRelayEnabled(enabled: Boolean) = post {
        prefs.edit().putBoolean("relay", enabled).apply()
        val snap = node.snapshot()
        node = MeshNode(identity, crypto, node.config.copy(relayEnabled = enabled), clock, log).also { it.restore(snap); it.onChange = { scheduleSave(); publish() } }
        log.event("relay_mode", "enabled" to enabled)
        publish()
    }

    fun sendMessage(destHex: String, text: String, priority: Priority, ttlHours: Int, onError: (String) -> Unit) = post {
        try {
            val dest = NodeId.fromHex(destHex.trim().lowercase())
            node.createMessage(dest, text.encodeToByteArray(), priority, ttlHours * 3600L)
            transport.onNewLocalMessage()
        } catch (e: Exception) {
            onError(e.message ?: "Onbekende fout")
        }
    }

    /** Testgroep A: reeks genummerde testberichten naar één ontvanger. */
    fun sendTestSeries(destHex: String, count: Int) = post {
        val dest = runCatching { NodeId.fromHex(destHex.trim().lowercase()) }.getOrNull() ?: return@post
        val runId = System.currentTimeMillis().toString(36)
        log.event("test_series_start", "run" to runId, "dest" to dest, "count" to count)
        repeat(count) { i -> node.createMessage(dest, "FORDOS-TEST $runId #${i + 1}/$count".encodeToByteArray(), Priority.NORMAL, 3600) }
        transport.onNewLocalMessage()
    }

    fun publish() {
        val n = node
        val fmt = SimpleDateFormat("dd-MM HH:mm", Locale("nl", "NL"))
        fun exp(b: Bundle) = fmt.format(Date(b.expiresAtSec * 1000))
        _state.value = UiState(
            nodeId = nodeId.toString(),
            os = "Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}",
            bluetooth = transport.bluetoothStatus(),
            meshRunning = transport.running,
            relayEnabled = n.config.relayEnabled,
            online = isOnline(),
            counters = n.counters(),
            peers = peers.values.sortedByDescending { it.lastSeenMs },
            fingerprint = n.ownKeys.fingerprint(),
            contacts = n.contacts().sortedByDescending { it.lastSeenMs }.map { ContactView(it.nodeId.toString(), it.direct, it.keys.fingerprint()) },
            outbox = n.outbox().reversed().map { MessageView(it.bundle.id.short(), it.bundle.destination.toString(), it.text.decodeToString(), it.state.label + it.relays.count { r -> r != it.bundle.destination }.let { n -> if (n > 0) " ($n relais)" else "" }, exp(it.bundle), null, it.bundle.priority.name) },
            inbox = n.inbox().reversed().map { MessageView(it.bundle.id.short(), it.sender.toString(), it.text.decodeToString(), "Ontvangen · handtekening geldig", exp(it.bundle), it.hopCount, it.bundle.priority.name) },
            queue = n.queue().map { MessageView(it.id.short(), it.bundle.destination.toString(), if (it.bundle.kind == BundleKind.RECEIPT) "${it.origin.name} · bevestiging" else "${it.origin.name} · versleuteld (${it.bundle.payload.size} B)", "${it.handedTo.size}× overgedragen", exp(it.bundle), it.hopCount, it.bundle.priority.name) },
            log = log.snapshot().takeLast(200).reversed().map { e -> "${SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date(e.timeMillis))} ${e.type} ${e.fields.entries.joinToString(" ") { "${it.key}=${it.value}" }}" },
        )
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        const val DEFAULT_TEST_NETWORK_KEY = "FORDOS-TESTNET-2026"
    }
}

object BuildConfigInfo { const val VERSION = "0.2.0-m3" }
