package nl.fordis.core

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
 * Draadformaat v1 (big-endian, 31 bytes kop + inhoud):
 *  version u8 | kind u8 | flags u8 | priority u8 | createdAt u32 | expiresAt u32 |
 *  hopLimit u8 | destination 8B | source 8B | payloadLen u16 | payload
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
) {
    init {
        require(hopLimit in 0..255)
        require(payload.size <= MAX_PAYLOAD) { "Inhoud te groot: ${payload.size}" }
        require(flags in 0..255)
    }

    val isEncrypted get() = flags and FLAG_ENCRYPTED != 0
    val isSealedSender get() = flags and FLAG_SEALED_SENDER != 0
    val isBroadcast get() = destination.isBroadcast

    fun encode(): ByteArray = ByteWriter(HEADER_SIZE + payload.size)
        .u8(VERSION).u8(kind.code).u8(flags).u8(priority.code)
        .u32(createdAtSec).u32(expiresAtSec).u8(hopLimit)
        .bytes(destination.bytes).bytes(source.bytes)
        .blob16(payload)
        .toByteArray()

    val id: MessageId by lazy { idOf(encode()) }

    /** Voor RECEIPT-bundels: de ID van het bevestigde bericht. */
    fun receiptFor(): MessageId? = if (kind == BundleKind.RECEIPT && payload.size >= MessageId.SIZE)
        MessageId(payload.copyOfRange(0, MessageId.SIZE)) else null

    companion object {
        const val VERSION = 1
        const val HEADER_SIZE = 31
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
                payload = r.blob16().also { if (it.size > MAX_PAYLOAD) throw DecodeException("Inhoud te groot") },
            )
            r.expectEnd()
            return b
        }
    }
}
