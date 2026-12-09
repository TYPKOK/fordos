package nl.fordos.core

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Bloom-filter over bericht-ID's, gebruikt om in één bericht te vertellen welke bundels
 * een apparaat al kent. Geen valse negatieven; valse positieven (~1%) betekenen alleen dat
 * een bundel in déze ontmoeting niet wordt aangeboden. Omdat elke sessie een nieuwe
 * willekeurige seed gebruikt, verschilt die kleine kans per ontmoeting.
 */
class BloomFilter(val bitCount: Int, val hashCount: Int, val seed: Int, private val bits: ByteArray = ByteArray((bitCount + 7) / 8)) {
    init {
        require(bitCount in 8..MAX_BITS) { "Ongeldig aantal bits $bitCount" }
        require(hashCount in 1..16)
        require(bits.size == (bitCount + 7) / 8)
    }

    private fun indices(id: MessageId): IntArray {
        val b = id.bytes
        val h1 = readInt(b, 0) xor seed
        val h2 = (readInt(b, 4) xor (seed * 0x9E3779B1.toInt())) or 1
        return IntArray(hashCount) { i -> (((h1 + i * h2).toLong() and 0xFFFF_FFFFL) % bitCount).toInt() }
    }

    fun add(id: MessageId) { for (i in indices(id)) bits[i ushr 3] = (bits[i ushr 3].toInt() or (1 shl (i and 7))).toByte() }

    fun mightContain(id: MessageId): Boolean = indices(id).all { i -> (bits[i ushr 3].toInt() shr (i and 7)) and 1 == 1 }

    fun encode(w: ByteWriter) { w.u16(bitCount).u8(hashCount).u32(seed.toLong() and 0xFFFF_FFFFL).bytes(bits) }

    val sizeBytes get() = bits.size + 7

    companion object {
        const val MAX_BITS = 0xFFFF

        private fun readInt(b: ByteArray, o: Int) =
            ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

        /** Optimale afmeting voor [expected] elementen met fout-positief-kans [fpRate]. */
        fun create(expected: Int, fpRate: Double, seed: Int): BloomFilter {
            val n = maxOf(expected, 1)
            val m = ceil(-n * ln(fpRate) / (ln(2.0) * ln(2.0))).toInt().coerceIn(64, MAX_BITS)
            val k = (m.toDouble() / n * ln(2.0)).roundToInt().coerceIn(1, 16)
            return BloomFilter(m, k, seed)
        }

        fun decode(r: ByteReader): BloomFilter {
            val m = r.u16()
            val k = r.u8()
            val seed = r.u32().toInt()
            if (m < 8 || k !in 1..16) throw DecodeException("Ongeldige Bloom-parameters")
            return BloomFilter(m, k, seed, r.bytes((m + 7) / 8))
        }
    }
}
