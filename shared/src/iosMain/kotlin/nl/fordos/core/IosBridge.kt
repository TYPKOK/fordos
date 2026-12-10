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

class ContactItem(val nodeId: String, val direct: Boolean, val fingerprint: String)

/**
 * Cryptografie geleverd door Swift (Apple CryptoKit), zie iosApp/Fordos/CryptoKitProvider.swift.
 * Kotlin/Native kan CryptoKit niet rechtstreeks aanroepen; daarom deze smalle brug.
 */
// Parameternamen bewust anders dan in E2eCrypto: anders botsen de Objective-C-selectors en hernoemt Kotlin de labels.
interface IosCrypto {
    fun generateSigningKey(): NSData
    fun signingPublic(seed: NSData): NSData?
    fun generateAgreementKey(): NSData
    fun agreementPublic(secret: NSData): NSData?
    fun sign(seed: NSData, data: NSData): NSData?
    fun verify(key: NSData, data: NSData, sig: NSData): Boolean
    fun hpkeSeal(recipient: NSData, info: NSData, aad: NSData, plain: NSData): NSData?
    fun hpkeOpen(secret: NSData, info: NSData, aad: NSData, box: NSData): NSData?
}

private class IosE2eCrypto(private val p: IosCrypto) : E2eCrypto {
    private fun NSData?.req(what: String) = this?.toByteArray() ?: throw IllegalStateException("CryptoKit: $what mislukt")
    override fun newSigningKey() = p.generateSigningKey().toByteArray()
    override fun signingPublic(privateKey: ByteArray) = p.signingPublic(privateKey.toNSData()).req("publieke sleutel")
    override fun newAgreementKey() = p.generateAgreementKey().toByteArray()
    override fun agreementPublic(privateKey: ByteArray) = p.agreementPublic(privateKey.toNSData()).req("publieke sleutel")
    override fun sign(privateKey: ByteArray, message: ByteArray) = p.sign(privateKey.toNSData(), message.toNSData()).req("ondertekenen")
    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray) = p.verify(publicKey.toNSData(), message.toNSData(), signature.toNSData())
    override fun hpkeSeal(recipientPublic: ByteArray, info: ByteArray, aad: ByteArray, plaintext: ByteArray) =
        p.hpkeSeal(recipientPublic.toNSData(), info.toNSData(), aad.toNSData(), plaintext.toNSData()).req("versleutelen")
    override fun hpkeOpen(recipientPrivate: ByteArray, info: ByteArray, aad: ByteArray, sealed: ByteArray) =
        p.hpkeOpen(recipientPrivate.toNSData(), info.toNSData(), aad.toNSData(), sealed.toNSData())?.toByteArray()
}

class CounterSnapshot(val stored: Int, val relayed: Int, val created: Int, val handedOver: Int, val delivered: Int, val expired: Int, val inbox: Int)

/** Swift-vriendelijke toegang tot de gedeelde kern. Alleen aanroepen vanaf één seriële DispatchQueue. */
/**
 * [identity]: eerder opgeslagen sleutelmateriaal (uit de Keychain), of null voor een nieuwe identiteit.
 * Na aanmaken moet Swift [identityData] opslaan (Keychain) als [isNewIdentity] waar is.
 */
class FordosEngine(identity: NSData?, cryptoProvider: IosCrypto, private val networkKey: String, relayEnabled: Boolean) {
    private val clock = Clock { (NSDate().timeIntervalSince1970 * 1000).toLong() }
    val log = DiagnosticsLog(clock, 20_000)
    private val crypto: E2eCrypto = IosE2eCrypto(cryptoProvider)
    private val id: Identity = identity?.let { runCatching { Identity.decode(it.toByteArray(), crypto) }.getOrNull() } ?: Identity.generate(crypto)
    val isNewIdentity: Boolean = identity == null || !id.encode().contentEquals(identity.toByteArray())
    val nodeId: NodeId = id.nodeId
    var node = MeshNode(id, crypto, MeshConfig(relayEnabled = relayEnabled), clock, log)
        private set

    fun identityData(): NSData = id.encode().toNSData()
    val fingerprint: String get() = node.ownKeys.fingerprint()
    fun contacts(): List<ContactItem> = node.contacts().sortedByDescending { it.lastSeenMs }.map { ContactItem(it.nodeId.toString(), it.direct, it.keys.fingerprint()) }
    private val registry = SessionRegistry(nodeId)

    val nodeIdHex: String get() = nodeId.toString()
    val relayEnabled: Boolean get() = node.config.relayEnabled

    fun setOnChange(block: () -> Unit) { node.onChange = block }

    fun setRelay(enabled: Boolean) {
        val snap = node.snapshot(); val cb = node.onChange
        node = MeshNode(id, crypto, node.config.copy(relayEnabled = enabled), clock, log).also { it.restore(snap); it.onChange = cb }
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

    fun outbox(): List<MessageItem> = node.outbox().reversed().map {
        MessageItem(it.bundle.id.short(), it.bundle.destination.toString(), it.text.decodeToString(), it.state.label + it.relays.count { r -> r != it.bundle.destination }.let { n -> if (n > 0) " ($n relais)" else "" }, it.bundle.expiresAtSec, -1, it.bundle.priority.name)
    }
    fun inbox(): List<MessageItem> = node.inbox().reversed().map {
        MessageItem(it.bundle.id.short(), it.sender.toString(), it.text.decodeToString(), "Ontvangen · handtekening geldig · versleuteld verzonden", it.bundle.expiresAtSec, it.hopCount, it.bundle.priority.name)
    }
    fun queue(): List<MessageItem> = node.queue().map {
        MessageItem(it.id.short(), it.bundle.destination.toString(), if (it.bundle.kind == BundleKind.RECEIPT) "${it.origin.name} · bevestiging" else "${it.origin.name} · versleuteld (${it.bundle.payload.size} B)", "${it.handedTo.size}× overgedragen", it.bundle.expiresAtSec, it.hopCount, it.bundle.priority.name)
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
