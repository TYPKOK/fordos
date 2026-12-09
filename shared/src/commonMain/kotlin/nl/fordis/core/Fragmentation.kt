package nl.fordis.core

/**
 * Fragmentatie van frames over een transport met beperkte payload (BLE ATT-MTU, LoRa).
 *
 * Fragmentkop (6 bytes): transferId u16 | index u16 | count u16, gevolgd door de data.
 */
object Fragmenter {
    const val HEADER_SIZE = 6
    const val MAX_FRAGMENTS = 1024

    fun split(transferId: Int, data: ByteArray, maxFragmentSize: Int): List<ByteArray> {
        require(maxFragmentSize > HEADER_SIZE) { "Fragmentgrootte te klein: $maxFragmentSize" }
        val chunk = maxFragmentSize - HEADER_SIZE
        val count = maxOf(1, (data.size + chunk - 1) / chunk)
        require(count <= MAX_FRAGMENTS) { "Frame te groot voor fragmentatie" }
        return List(count) { i ->
            val from = i * chunk
            val to = minOf(data.size, from + chunk)
            ByteWriter(HEADER_SIZE + (to - from)).u16(transferId and 0xFFFF).u16(i).u16(count)
                .bytes(data.copyOfRange(from, to)).toByteArray()
        }
    }
}

sealed class ReassemblyResult {
    class Complete(val data: ByteArray) : ReassemblyResult()
    object Pending : ReassemblyResult()
    class Rejected(val reason: String) : ReassemblyResult()
}

/**
 * Herassemblage met harde limieten tegen geheugenuitputting:
 * maximaal aantal gelijktijdige overdrachten, maximale totale grootte en een time-out.
 */
class Reassembler(
    private val clock: Clock,
    private val maxTotalBytes: Int = 64 * 1024,
    private val maxConcurrent: Int = 8,
    private val timeoutMillis: Long = 30_000,
) {
    private class Partial(val count: Int, val startedAt: Long) {
        val parts = arrayOfNulls<ByteArray>(count)
        var received = 0
        var bytes = 0
    }

    private val partials = HashMap<Int, Partial>()

    val pendingTransfers get() = partials.size

    fun accept(fragment: ByteArray): ReassemblyResult {
        purgeExpired()
        if (fragment.size < Fragmenter.HEADER_SIZE) return ReassemblyResult.Rejected("fragment te kort")
        val r = ByteReader(fragment)
        val transferId = r.u16()
        val index = r.u16()
        val count = r.u16()
        val data = r.rest()
        if (count == 0 || count > Fragmenter.MAX_FRAGMENTS || index >= count) return ReassemblyResult.Rejected("ongeldige fragmentindex $index/$count")

        if (count == 1) return ReassemblyResult.Complete(data)

        var p = partials[transferId]
        if (p != null && p.count != count) {
            partials.remove(transferId)
            return ReassemblyResult.Rejected("tegenstrijdig aantal fragmenten voor overdracht $transferId")
        }
        if (p == null) {
            if (partials.size >= maxConcurrent) return ReassemblyResult.Rejected("te veel gelijktijdige overdrachten")
            p = Partial(count, clock.nowMillis())
            partials[transferId] = p
        }
        if (p.parts[index] != null) return ReassemblyResult.Pending // duplicaat fragment: negeren
        if (p.bytes + data.size > maxTotalBytes) {
            partials.remove(transferId)
            return ReassemblyResult.Rejected("overdracht groter dan $maxTotalBytes bytes")
        }
        p.parts[index] = data
        p.received++
        p.bytes += data.size
        if (p.received < p.count) return ReassemblyResult.Pending

        partials.remove(transferId)
        val w = ByteWriter(p.bytes)
        p.parts.forEach { w.bytes(it!!) }
        return ReassemblyResult.Complete(w.toByteArray())
    }

    fun purgeExpired() {
        val now = clock.nowMillis()
        partials.entries.removeAll { now - it.value.startedAt > timeoutMillis }
    }
}
