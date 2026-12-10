package nl.fordos.core

import kotlin.test.*

class CodecTest {
    private fun sample(payload: String = "Testbericht: alles goed hier.") = Bundle(
        BundleKind.DATA, Bundle.FLAG_TEST, Priority.HIGH, 1_800_000_000, 1_800_003_600, 8,
        NodeId.fromHex("0102030405060708"), NodeId.fromHex("1112131415161718"), payload.encodeToByteArray(),
    )

    @Test fun bundleRoundTrip() {
        val b = sample()
        val enc = b.encode()
        assertEquals(Bundle.HEADER_SIZE + b.payload.size, enc.size)
        val d = Bundle.decode(enc)
        assertContentEquals(enc, d.encode())
        assertEquals(b.id, d.id)
        assertEquals(Priority.HIGH, d.priority)
    }

    @Test fun idChangesWithContent() {
        assertNotEquals(sample("a").id, sample("b").id)
        assertEquals(sample("a").id, sample("a").id)
    }

    @Test fun truncatedBundleRejected() {
        val enc = sample().encode()
        assertFailsWith<DecodeException> { Bundle.decode(enc.copyOf(enc.size - 1)) }
        assertFailsWith<DecodeException> { Bundle.decode(enc + byteArrayOf(0)) }
    }

    @Test fun framesRoundTrip() {
        val id = sample().id
        val frames = listOf(
            Frame.Hello(1, NodeId.fromHex("0102030405060708"), ByteArray(16) { it.toByte() }, 1),
            Frame.Auth(ByteArray(16) { 7 }),
            Frame.BundleTransfer(3, id, sample().encode()),
            Frame.BundleAck(id, AcceptResult.ACCEPTED_RELAY),
            Frame.Done(5),
            Frame.Close(2),
            Frame.Keys(listOf(KeyRecord(ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(64) { 3 })), ByteArray(64) { 4 }),
        )
        for (f in frames) assertContentEquals(f.encode(), Frame.decode(f.encode()).encode())
    }

    @Test fun sha256KnownVector() {
        // NIST-testvector voor "abc"
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", PlatformCrypto.sha256("abc".encodeToByteArray()).toHex())
    }
}

class FragmentationTest {
    private val clock = TestClock()

    @Test fun splitAndReassembleOutOfOrderWithDuplicates() {
        val data = ByteArray(1000) { (it * 7).toByte() }
        val frags = Fragmenter.split(42, data, 50)
        assertEquals(23, frags.size)
        val r = Reassembler(clock)
        val shuffled = frags.reversed().let { it.take(10) + it.take(3) + it.drop(10) }
        var result: ByteArray? = null
        for (f in shuffled) (r.accept(f) as? ReassemblyResult.Complete)?.let { result = it.data }
        assertContentEquals(data, result)
        assertEquals(0, r.pendingTransfers)
    }

    @Test fun singleFragmentAndEmpty() {
        val r = Reassembler(clock)
        val res = r.accept(Fragmenter.split(1, ByteArray(0), 20).single())
        assertTrue(res is ReassemblyResult.Complete && res.data.isEmpty())
    }

    @Test fun invalidIndexRejected() {
        val bad = ByteWriter().u16(1).u16(5).u16(3).bytes(byteArrayOf(1)).toByteArray()
        assertTrue(Reassembler(clock).accept(bad) is ReassemblyResult.Rejected)
    }

    @Test fun oversizeTransferRejected() {
        val r = Reassembler(clock, maxTotalBytes = 100)
        val frags = Fragmenter.split(9, ByteArray(500), 50)
        val results = frags.map { r.accept(it) }
        assertTrue(results.any { it is ReassemblyResult.Rejected })
        assertTrue(results.none { it is ReassemblyResult.Complete })
    }

    @Test fun incompleteTransferTimesOut() {
        val r = Reassembler(clock, timeoutMillis = 1000)
        r.accept(Fragmenter.split(3, ByteArray(200), 50).first())
        assertEquals(1, r.pendingTransfers)
        clock.advanceSec(2); r.purgeExpired()
        assertEquals(0, r.pendingTransfers)
    }

    @Test fun tooManyConcurrentTransfers() {
        val r = Reassembler(clock, maxConcurrent = 2)
        for (t in 0 until 2) r.accept(Fragmenter.split(t, ByteArray(100), 50).first())
        assertTrue(r.accept(Fragmenter.split(99, ByteArray(100), 50).first()) is ReassemblyResult.Rejected)
    }
}

class BloomFilterTest {
    @Test fun noFalseNegativesAndLowFalsePositives() {
        val ids = List(500) { MessageId(PlatformCrypto.sha256(byteArrayOf(it.toByte(), (it shr 8).toByte())).copyOf(16)) }
        val f = BloomFilter.create(500, 0.01, 12345)
        ids.forEach { f.add(it) }
        assertTrue(ids.all { f.mightContain(it) })
        val others = List(10_000) { MessageId(PlatformCrypto.randomBytes(16)) }
        val fp = others.count { f.mightContain(it) }.toDouble() / others.size
        assertTrue(fp < 0.03, "fout-positief-percentage te hoog: $fp")
        val w = ByteWriter(); f.encode(w)
        val g = BloomFilter.decode(ByteReader(w.toByteArray()))
        assertTrue(ids.all { g.mightContain(it) })
        assertTrue(f.sizeBytes < 700, "inventaris voor 500 berichten moet compact zijn: ${f.sizeBytes}")
    }
}
