package nl.fordos.core

/**
 * Logische GATT-kanalen. Elk kanaal is een eigen characteristic (zie PROTOCOL_SPECIFICATION.md).
 * Andere transports (LoRa, simulatie) mogen alle kanalen over één verbinding multiplexen.
 */
enum class Channel(val code: Int) {
    HANDSHAKE(1), INVENTORY(2), DATA(3), ACK(4);

    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: throw DecodeException("Onbekend kanaal $code") }
}

/** Resultaatcode die een ontvanger per overgedragen bundel teruggeeft (link-niveau, géén aflevering!). */
enum class AcceptResult(val code: Int, val stored: Boolean) {
    ACCEPTED_FOR_ME(0, true),
    ACCEPTED_RELAY(1, true),
    DUPLICATE(2, false),
    EXPIRED(3, false),
    HOP_LIMIT(4, false),
    STORE_FULL(5, false),
    RATE_LIMITED(6, false),
    INVALID(7, false),
    TTL_TOO_LONG(8, false),
    NOT_RELAYING(9, false);

    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: INVALID }
}

sealed class Frame(val type: Int, val channel: Channel) {
    abstract fun body(w: ByteWriter)
    fun encode(): ByteArray = ByteWriter().u8(type).also { body(it) }.toByteArray()

    /** Stap 1 handshake: identiteit en verse nonce. */
    class Hello(val protocolVersion: Int, val nodeId: NodeId, val nonce: ByteArray, val capabilities: Int) : Frame(T_HELLO, Channel.HANDSHAKE) {
        override fun body(w: ByteWriter) { w.u8(protocolVersion).bytes(nodeId.bytes).bytes(nonce).u8(capabilities) }
    }

    /** Stap 2 handshake: bewijs van lidmaatschap van het testnetwerk (HMAC over beide nonces). */
    class Auth(val mac: ByteArray) : Frame(T_AUTH, Channel.HANDSHAKE) {
        override fun body(w: ByteWriter) { w.bytes(mac) }
    }

    /** Samenvatting van alle bekende bericht-ID's als Bloom-filter. */
    class Inventory(val filter: BloomFilter) : Frame(T_INVENTORY, Channel.INVENTORY) {
        override fun body(w: ByteWriter) { filter.encode(w) }
    }

    /** Overdracht van één bundel. id wordt door de ontvanger herberekend (integriteit / beschadigde fragmenten). */
    class BundleTransfer(val hopCount: Int, val id: MessageId, val bundleBytes: ByteArray) : Frame(T_BUNDLE, Channel.DATA) {
        override fun body(w: ByteWriter) { w.u8(hopCount).bytes(id.bytes).bytes(bundleBytes) }
    }

    /** Link-niveau bevestiging: "ik heb jouw kopie verwerkt". Betekent NIET dat de eindontvanger het heeft. */
    class BundleAck(val id: MessageId, val result: AcceptResult) : Frame(T_BUNDLE_ACK, Channel.ACK) {
        override fun body(w: ByteWriter) { w.bytes(id.bytes).u8(result.code) }
    }

    /** Afzender heeft niets meer aan te bieden in deze sessie. */
    class Done(val offered: Int) : Frame(T_DONE, Channel.ACK) {
        override fun body(w: ByteWriter) { w.u16(offered.coerceAtMost(0xFFFF)) }
    }

    /**
     * Publieke sleutels (M3): eigen record eerst, daarna doorgegeven contacten. Elk record is zelf ondertekend.
     * [proof]: Ed25519-handtekening over beide sessie-nonces met de eigen sleutel — bewijst dat de afzender
     * de geheime sleutel bezit (anders zou iemand andermans openbare record kunnen naspelen).
     */
    class Keys(val records: List<KeyRecord>, val proof: ByteArray) : Frame(T_KEYS, Channel.HANDSHAKE) {
        init { require(records.size in 1..MAX_KEY_RECORDS && proof.size == E2eCrypto.SIGNATURE_SIZE) }
        override fun body(w: ByteWriter) { w.bytes(proof).u8(records.size); records.forEach { it.write(w) } }
    }

    /** Sessie wordt afgebroken, met reden (diagnostiek). */
    class Close(val reason: Int) : Frame(T_CLOSE, Channel.HANDSHAKE) {
        override fun body(w: ByteWriter) { w.u8(reason) }
    }

    companion object {
        const val T_HELLO = 0x01
        const val T_AUTH = 0x02
        const val T_INVENTORY = 0x03
        const val T_BUNDLE = 0x04
        const val T_BUNDLE_ACK = 0x05
        const val T_DONE = 0x06
        const val T_CLOSE = 0x07
        const val T_KEYS = 0x08
        const val MAX_KEY_RECORDS = 32
        const val NONCE_SIZE = 16
        const val MAC_SIZE = 16

        fun decode(data: ByteArray): Frame {
            val r = ByteReader(data)
            val f = when (val t = r.u8()) {
                T_HELLO -> Hello(r.u8(), NodeId(r.bytes(NodeId.SIZE)), r.bytes(NONCE_SIZE), r.u8())
                T_AUTH -> Auth(r.bytes(MAC_SIZE))
                T_INVENTORY -> Inventory(BloomFilter.decode(r))
                T_BUNDLE -> BundleTransfer(r.u8(), MessageId(r.bytes(MessageId.SIZE)), r.rest())
                T_BUNDLE_ACK -> BundleAck(MessageId(r.bytes(MessageId.SIZE)), AcceptResult.of(r.u8()))
                T_DONE -> Done(r.u16())
                T_CLOSE -> Close(r.u8())
                T_KEYS -> { val proof = r.bytes(E2eCrypto.SIGNATURE_SIZE); val n = r.u8(); if (n !in 1..MAX_KEY_RECORDS) throw DecodeException("Ongeldig aantal sleutels $n"); Keys(List(n) { KeyRecord.read(r) }, proof) }
                else -> throw DecodeException("Onbekend frametype $t")
            }
            r.expectEnd()
            return f
        }
    }
}
