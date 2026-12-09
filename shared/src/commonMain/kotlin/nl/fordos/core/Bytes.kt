package nl.fordos.core

class DecodeException(message: String) : Exception(message)

/** Eenvoudige big-endian schrijver voor het binaire draadformaat. */
class ByteWriter(initial: Int = 64) {
    private var buf = ByteArray(initial)
    var size = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
    }

    fun u8(v: Int) = apply { require(v in 0..0xFF) { "u8 buiten bereik: $v" }; ensure(1); buf[size++] = v.toByte() }
    fun u16(v: Int) = apply { require(v in 0..0xFFFF) { "u16 buiten bereik: $v" }; u8(v ushr 8); u8(v and 0xFF) }
    fun u32(v: Long) = apply {
        require(v in 0..0xFFFF_FFFFL) { "u32 buiten bereik: $v" }
        u16(((v ushr 16) and 0xFFFF).toInt()); u16((v and 0xFFFF).toInt())
    }
    fun i64(v: Long) = apply { for (i in 7 downTo 0) { ensure(1); buf[size++] = (v ushr (i * 8)).toByte() } }
    fun bytes(b: ByteArray) = apply { ensure(b.size); b.copyInto(buf, size); size += b.size }
    fun blob16(b: ByteArray) = apply { u16(b.size); bytes(b) }
    fun toByteArray(): ByteArray = buf.copyOf(size)
}

class ByteReader(private val data: ByteArray, private var pos: Int = 0, private val end: Int = data.size) {
    val remaining get() = end - pos

    private fun need(n: Int) { if (n < 0 || pos + n > end) throw DecodeException("Onverwacht einde van gegevens") }
    fun u8(): Int { need(1); return data[pos++].toInt() and 0xFF }
    fun u16(): Int = (u8() shl 8) or u8()
    fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()
    fun i64(): Long { var v = 0L; repeat(8) { v = (v shl 8) or u8().toLong() }; return v }
    fun bytes(n: Int): ByteArray { need(n); return data.copyOfRange(pos, pos + n).also { pos += n } }
    fun blob16(): ByteArray = bytes(u16())
    fun rest(): ByteArray = bytes(remaining)
    fun expectEnd() { if (remaining != 0) throw DecodeException("Onverwachte extra bytes: $remaining") }
}

private const val HEX = "0123456789abcdef"

fun ByteArray.toHex(): String = buildString(size * 2) {
    for (b in this@toHex) { val v = b.toInt() and 0xFF; append(HEX[v ushr 4]); append(HEX[v and 0xF]) }
}

fun hexToBytes(s: String): ByteArray {
    require(s.length % 2 == 0) { "Ongeldige hex-lengte" }
    return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

/** Identificatie van een apparaat/ontvanger: 8 bytes (afgeleid van publieke sleutel vanaf M3). */
class NodeId(bytes: ByteArray) : Comparable<NodeId> {
    val bytes: ByteArray = bytes.copyOf()
    init { require(bytes.size == SIZE) { "NodeId moet $SIZE bytes zijn" } }

    val isBroadcast get() = bytes.all { it == 0xFF.toByte() }
    val isZero get() = bytes.all { it == 0.toByte() }

    override fun equals(other: Any?) = other is NodeId && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = bytes.toHex()
    override fun compareTo(other: NodeId): Int {
        for (i in 0 until SIZE) {
            val c = (bytes[i].toInt() and 0xFF) - (other.bytes[i].toInt() and 0xFF)
            if (c != 0) return c
        }
        return 0
    }

    companion object {
        const val SIZE = 8
        val BROADCAST = NodeId(ByteArray(SIZE) { 0xFF.toByte() })
        val ZERO = NodeId(ByteArray(SIZE))
        fun random() = NodeId(PlatformCrypto.randomBytes(SIZE))
        fun fromHex(hex: String) = NodeId(hexToBytes(hex))
    }
}

/** Unieke bericht-ID: eerste 16 bytes van SHA-256 over de onveranderlijke bundel. */
class MessageId(bytes: ByteArray) {
    val bytes: ByteArray = bytes.copyOf()
    init { require(bytes.size == SIZE) { "MessageId moet $SIZE bytes zijn" } }

    override fun equals(other: Any?) = other is MessageId && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = bytes.toHex()
    fun short() = bytes.toHex().take(8)

    companion object {
        const val SIZE = 16
        fun fromHex(hex: String) = MessageId(hexToBytes(hex))
    }
}
