package nl.fordos.core

enum class BundleKind(val code: Int) {
    /** Gewoon bericht (tekst of versleutelde inhoud). */
    DATA(0),
    /** End-to-end ontvangstbevestiging van de eindontvanger, gericht aan de oorspronkelijke afzender. */
    RECEIPT(1);

    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: throw DecodeException("Onbekend bundeltype $code") }
}

enum class Priority(val code: Int) {
    HIGH(0), NORMAL(1), LOW(2);

    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: throw DecodeException("Onbekende prioriteit $code") }
}

/**
 * Transportonafhankelijke berichteenheid ("bundel", naar analogie van RFC 9171).
 *
 * Alle velden hier zijn onveranderlijk en vormen samen de bericht-ID.
 * Het hop-aantal is veranderlijk en reist daarom buiten de bundel mee (in het BUNDLE-frame).
 *
 * Draadformaat v2 (big-endian, 47 bytes kop + inhoud):
 *  version u8 | kind u8 | flags u8 | priority u8 | createdAt u32 | expiresAt u32 |
 *  hopLimit u8 | destination 8B | source 8B | receiptCommit 16B | payloadLen u16 | payload
 *
 * v2 (M3): DATA-inhoud is HPKE-versleuteld met de kop (zonder payloadLen) als AAD; source = nul (sealed sender);
 * receiptCommit = H(r), waarmee iedereen een echte ontvangstbevestiging kan controleren (SECURITY_MODEL §5).
 */
class Bundle(
    val kind: BundleKind,
    val flags: Int,
    val priority: Priority,
    val createdAtSec: Long,
    val expiresAtSec: Long,
    val hopLimit: Int,
    val destination: NodeId,
    val source: NodeId,
    val payload: ByteArray,
    val receiptCommit: ByteArray = ByteArray(COMMIT_SIZE),
) {
    init {
        require(hopLimit in 0..255)
        require(payload.size <= MAX_PAYLOAD) { "Inhoud te groot: ${payload.size}" }
        require(flags in 0..255)
        require(receiptCommit.size == COMMIT_SIZE)
    }

    val isEncrypted get() = flags and FLAG_ENCRYPTED != 0
    val isSealedSender get() = flags and FLAG_SEALED_SENDER != 0
    val isBroadcast get() = destination.isBroadcast

    private fun writeHeader(w: ByteWriter) = w
        .u8(VERSION).u8(kind.code).u8(flags).u8(priority.code)
        .u32(createdAtSec).u32(expiresAtSec).u8(hopLimit)
        .bytes(destination.bytes).bytes(source.bytes).bytes(receiptCommit)

    /** Kop zonder lengteveld: de AAD voor HPKE en de handtekening. */
    fun aad(): ByteArray = writeHeader(ByteWriter(HEADER_SIZE)).toByteArray()

    fun encode(): ByteArray = writeHeader(ByteWriter(HEADER_SIZE + payload.size)).blob16(payload).toByteArray()

    /** Nieuwe bundel met dezelfde kop en andere inhoud (inhoud wordt pas na het vastleggen van de kop versleuteld). */
    fun withPayload(p: ByteArray) = Bundle(kind, flags, priority, createdAtSec, expiresAtSec, hopLimit, destination, source, p, receiptCommit)

    val id: MessageId by lazy { idOf(encode()) }

    /** Voor RECEIPT-bundels: de ID van het bevestigde bericht. Inhoud: bericht-ID (16 B) ‖ r (16 B). */
    fun receiptFor(): MessageId? = if (kind == BundleKind.RECEIPT && payload.size == MessageId.SIZE + MessageSeal.R_SIZE)
        MessageId(payload.copyOfRange(0, MessageId.SIZE)) else null

    /** Klopt deze bevestiging bij [original]? Alleen de echte ontvanger kent r (zat in de versleutelde inhoud). */
    fun confirms(original: Bundle): Boolean {
        if (receiptFor() != original.id) return false
        val r = payload.copyOfRange(MessageId.SIZE, payload.size)
        return constantTimeEquals(MessageSeal.commitment(r), original.receiptCommit) && !original.receiptCommit.all { it == 0.toByte() }
    }

    companion object {
        const val VERSION = 2
        const val COMMIT_SIZE = 16
        /** Kop inclusief payloadLen. */
        const val HEADER_SIZE = 47
        const val MAX_PAYLOAD = 16 * 1024
        const val FLAG_ENCRYPTED = 0x01
        /** Afzender verborgen in de versleutelde inhoud; source-veld is dan nul (vanaf M3). */
        const val FLAG_SEALED_SENDER = 0x02
        /** Testbericht: uitsluitend fictieve inhoud. In de PoC altijd gezet. */
        const val FLAG_TEST = 0x80

        fun idOf(encoded: ByteArray) = MessageId(PlatformCrypto.sha256(encoded).copyOfRange(0, MessageId.SIZE))

        fun decode(data: ByteArray): Bundle {
            val r = ByteReader(data)
            val version = r.u8()
            if (version != VERSION) throw DecodeException("Niet-ondersteunde bundelversie $version")
            val b = Bundle(
                kind = BundleKind.of(r.u8()),
                flags = r.u8(),
                priority = Priority.of(r.u8()),
                createdAtSec = r.u32(),
                expiresAtSec = r.u32(),
                hopLimit = r.u8(),
                destination = NodeId(r.bytes(NodeId.SIZE)),
                source = NodeId(r.bytes(NodeId.SIZE)),
                receiptCommit = r.bytes(COMMIT_SIZE),
                payload = r.blob16().also { if (it.size > MAX_PAYLOAD) throw DecodeException("Inhoud te groot") },
            )
            r.expectEnd()
            return b
        }
    }
}
