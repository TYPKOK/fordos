package nl.fordos.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.posix.memcpy

// LET OP: op Linux niet gecompileerd. Eenvoudige façade zodat Swift geen Kotlin-collecties hoeft te gebruiken.

@OptIn(ExperimentalForeignApi::class)
fun ByteArray.toNSData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
fun NSData.toByteArray(): ByteArray {
    val len = length.toInt()
    val out = ByteArray(len)
    if (len > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

class MessageItem(val messageId: String, val peer: String, val text: String, val state: String, val expiresAtSec: Long, val hops: Int, val priority: String)

class CounterSnapshot(val stored: Int, val relayed: Int, val created: Int, val handedOver: Int, val delivered: Int, val expired: Int, val inbox: Int)

/** Swift-vriendelijke toegang tot de gedeelde kern. Alleen aanroepen vanaf één seriële DispatchQueue. */
class FordosEngine(nodeIdHex: String?, private val networkKey: String, relayEnabled: Boolean) {
    private val clock = Clock { (NSDate().timeIntervalSince1970 * 1000).toLong() }
    val log = DiagnosticsLog(clock, 20_000)
    val nodeId: NodeId = nodeIdHex?.let { NodeId.fromHex(it) } ?: NodeId.random()
    var node = MeshNode(nodeId, MeshConfig(relayEnabled = relayEnabled), clock, log)
        private set
    private val registry = SessionRegistry(nodeId)

    val nodeIdHex: String get() = nodeId.toString()
    val relayEnabled: Boolean get() = node.config.relayEnabled

    fun setOnChange(block: () -> Unit) { node.onChange = block }

    fun setRelay(enabled: Boolean) {
        val snap = node.snapshot(); val cb = node.onChange
        node = MeshNode(nodeId, node.config.copy(relayEnabled = enabled), clock, log).also { it.restore(snap); it.onChange = cb }
    }

    fun restore(data: NSData): String? = try { node.restore(data.toByteArray()); null } catch (e: Exception) { e.message }
    fun snapshot(): NSData = node.snapshot().toNSData()
    fun expire() = node.expire()

    /** @return foutmelding of null. */
    fun createMessage(destHex: String, text: String, priority: Int, ttlHours: Int): String? = try {
        node.createMessage(NodeId.fromHex(destHex.trim().lowercase()), text.encodeToByteArray(), Priority.of(priority), ttlHours * 3600L)
        null
    } catch (e: Exception) { e.message ?: "fout" }

    fun isHelloFragment(channel: Int, data: NSData): Boolean = PeerLink.isHelloFragment(Channel.of(channel), data.toByteArray())

    fun createLink(isCentral: Boolean, maxFragmentSize: Int, transmit: (Int, NSData) -> Unit): LinkHandle =
        LinkHandle(PeerLink(node, registry, networkKey.encodeToByteArray(), isCentral, maxFragmentSize, { ch, bytes -> transmit(ch.code, bytes.toNSData()) }))

    fun protocolInfo(): NSData = ByteWriter().u8(PeerLink.PROTOCOL_VERSION).bytes(nodeId.bytes).u8(PeerLink.CAPABILITIES).u8(1).toByteArray().toNSData()

    fun counters(): CounterSnapshot = node.counters().let { CounterSnapshot(it.stored, it.relayed, it.created, it.handedOver, it.delivered, it.expired, it.inbox) }

    private fun text(b: Bundle) = if (b.kind == BundleKind.RECEIPT) "[ontvangstbevestiging]" else b.payload.decodeToString()

    fun outbox(): List<MessageItem> = node.outbox().reversed().map {
        MessageItem(it.bundle.id.short(), it.bundle.destination.toString(), text(it.bundle), it.state.label + it.relays.count { r -> r != it.bundle.destination }.let { n -> if (n > 0) " ($n relais)" else "" }, it.bundle.expiresAtSec, -1, it.bundle.priority.name)
    }
    fun inbox(): List<MessageItem> = node.inbox().reversed().map {
        MessageItem(it.bundle.id.short(), it.bundle.source.toString(), text(it.bundle), "Ontvangen", it.bundle.expiresAtSec, it.hopCount, it.bundle.priority.name)
    }
    fun queue(): List<MessageItem> = node.queue().map {
        MessageItem(it.id.short(), it.bundle.destination.toString(), it.origin.name, "${it.handedTo.size}× overgedragen", it.bundle.expiresAtSec, it.hopCount, it.bundle.priority.name)
    }
    fun recentLog(max: Int): List<String> = log.snapshot().takeLast(max).reversed().map { e -> "${e.timeMillis} ${e.type} " + e.fields.entries.joinToString(" ") { "${it.key}=${it.value}" } }
    fun logCsv() = log.toCsv()
    fun logJson() = log.toJson()
    fun event(type: String, detail: String) = log.event(type, "detail" to detail)
}

class LinkHandle internal constructor(private val link: PeerLink) {
    val peerIdHex: String? get() = link.peerId?.toString()
    val isClosed: Boolean get() = link.state == LinkState.CLOSED
    /** Zie PeerLink.needsNewSession. */
    fun needsNewSession(channel: Int, data: NSData): Boolean = PeerLink.needsNewSession(link, Channel.of(channel), data.toByteArray())
    val isAuthenticated: Boolean get() = link.stats.authenticatedAtMs != null
    val exchanged: Int get() = link.stats.bundlesSent + link.stats.bundlesReceived

    fun start() = link.start()
    fun onFragment(channel: Int, data: NSData) = link.onFragment(Channel.of(channel), data.toByteArray())
    fun refreshOffer() = link.refreshOffer()
    fun closeTransportLost() = link.close(CloseReason.TRANSPORT_LOST)
    fun closeNormal() = link.close(CloseReason.NORMAL)
    fun setOnSyncComplete(block: () -> Unit) { link.onSyncComplete = block }
    fun setOnClosed(block: (String) -> Unit) { link.onClosed = { block(it.name) } }
    fun statsSummary(): String = with(link.stats) {
        "auth_ms=${authenticatedAtMs?.minus(startedAtMs)} sync_ms=${syncCompleteAtMs?.minus(startedAtMs)} sent=$bundlesSent received=$bundlesReceived bytes_out=$bytesSent bytes_in=$bytesReceived"
    }
}
