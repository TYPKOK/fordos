package nl.fordos.core

import kotlin.test.*

/** Gesimuleerde scenario's (testgroepen A–C uit TEST_PLAN.md, softwareniveau). */
class StoreAndForwardTest {
    private val clock = TestClock()
    private fun dev(n: String, cfg: MeshConfig = MeshConfig()) = SimDevice(n, clock, cfg)

    @Test fun directDeliveryOnlyMarkedDeliveredAfterReceipt() {
        val a = dev("A"); val b = dev("B")
        val m = a.send(b, "Hallo B")
        assertEquals(DeliveryState.STORED, a.state(m))
        val r = encounter(a, b)
        assertEquals(listOf("Hallo B"), b.inboxTexts(), "A:\n" + a.node.log.toCsv() + "\nB:\n" + b.node.log.toCsv())
        // Ontvangstbevestiging reist in dezelfde ontmoeting terug.
        assertEquals(DeliveryState.DELIVERED, a.state(m))
        assertNotNull(r.a.stats.syncCompleteAtMs)
        assertEquals(0, a.node.queue().size, "afgeleverd bericht hoort niet meer in de wachtrij")
    }

    @Test fun relayIsNeverPresentedAsDelivered() {
        val a = dev("A"); val b = dev("B"); val d = dev("D")
        val m = a.send(d, "Voor D via B")
        encounter(a, b)
        assertEquals(DeliveryState.HANDED_TO_RELAY, a.state(m))
        assertTrue(b.inboxTexts().isEmpty(), "relais mag bericht niet als eigen inbox tonen")
        assertEquals(1, b.node.counters().relayed)
    }

    @Test fun storeAndForwardChainWithReceiptBack() {
        // A ontmoet nooit D. Route: A→B, B→C, C→D; bevestiging D→C→B→A.
        val a = dev("A"); val b = dev("B"); val c = dev("C"); val d = dev("D")
        val m = a.send(d, "Status: thuis, iedereen in orde (TEST)")
        encounter(a, b); clock.advanceSec(600)
        encounter(b, c); clock.advanceSec(600)
        assertEquals(DeliveryState.HANDED_TO_RELAY, a.state(m))
        encounter(c, d)
        assertEquals(listOf("Status: thuis, iedereen in orde (TEST)"), d.inboxTexts())
        assertEquals(3, d.node.inbox().single().hopCount)
        assertEquals(DeliveryState.HANDED_TO_RELAY, a.state(m))
        clock.advanceSec(600); encounter(d, c)  // al eerder gezien: geen dubbele uitwisseling
        clock.advanceSec(600); encounter(c, b)
        clock.advanceSec(600); encounter(b, a)
        assertEquals(DeliveryState.DELIVERED, a.state(m))
    }

    @Test fun noDuplicateDeliveryViaTwoPaths() {
        val a = dev("A"); val b = dev("B"); val c = dev("C"); val d = dev("D")
        a.send(d, "Eén keer")
        encounter(a, b); encounter(a, c)
        encounter(b, d); encounter(c, d)
        assertEquals(1, d.node.inbox().size)
    }

    @Test fun expiredMessageNotForwardedAndMarkedExpired() {
        val a = dev("A"); val b = dev("B"); val c = dev("C")
        val m = a.send(c, "Kort houdbaar", ttlSec = 60)
        encounter(a, b)
        clock.advanceSec(120)
        b.node.expire(); a.node.expire()
        encounter(b, c)
        assertTrue(c.inboxTexts().isEmpty())
        assertEquals(DeliveryState.EXPIRED, a.state(m))
        assertEquals(0, b.node.queue().size)
    }

    @Test fun hopLimitStopsPropagation() {
        val devs = List(5) { dev("N$it") }
        devs[0].send(devs[4], "max 2 hops", hopLimit = 2)
        for (i in 0 until 4) encounter(devs[i], devs[i + 1])
        assertTrue(devs[4].inboxTexts().isEmpty())
        assertEquals(0, devs[3].node.queue().size)
    }

    @Test fun boundedSprayLimitsCopies() {
        val cfg = MeshConfig(maxHandoffsPerBundle = 2)
        val a = dev("A", cfg); val dest = dev("D", cfg)
        a.send(dest, "beperkt")
        val relays = List(5) { dev("R$it", cfg) }
        relays.forEach { encounter(a, it) }
        assertEquals(2, relays.count { it.node.queue().isNotEmpty() })
    }

    @Test fun storageLimitEvictsLowPriorityRelayedFirst() {
        val cfg = MeshConfig(maxStoredBundles = 3)
        val relay = dev("R", cfg)
        val senders = List(4) { dev("S$it") }
        val target = dev("T")
        senders[0].send(target, "laag-1", priority = Priority.LOW)
        senders[1].send(target, "laag-2", priority = Priority.LOW)
        senders[2].send(target, "normaal")
        senders[3].send(target, "hoog", priority = Priority.HIGH)
        senders.forEach { encounter(it, relay) }
        val texts = relay.node.queue().map { it.bundle.payload.decodeToString() }
        assertEquals(3, texts.size)
        assertTrue("hoog" in texts && "normaal" in texts)
        assertFalse("laag-1" in texts)
    }

    @Test fun relayDisabledStillDeliversOwnAndDirect() {
        val a = dev("A"); val b = dev("B", MeshConfig(relayEnabled = false)); val c = dev("C")
        a.send(c, "via B?")
        a.send(b, "voor B")
        encounter(a, b)
        assertEquals(listOf("voor B"), b.inboxTexts())
        assertEquals(0, b.node.counters().relayed)
    }

    @Test fun persistenceSurvivesRestart() {
        val a = dev("A"); val b = dev("B"); val d = dev("D")
        val m = a.send(d, "overleeft herstart")
        encounter(a, b)
        val snap = b.node.snapshot()
        val bRestarted = SimDevice("B2", clock, id = b.id)
        bRestarted.node.restore(snap)
        assertEquals(1, bRestarted.node.queue().size)
        encounter(bRestarted, d)
        assertEquals(listOf("overleeft herstart"), d.inboxTexts())
        val aSnap = a.node.snapshot()
        val aRestarted = SimDevice("A2", clock, id = a.id); aRestarted.node.restore(aSnap)
        assertEquals(DeliveryState.HANDED_TO_RELAY, aRestarted.state(m))
    }

    @Test fun smallMtuStillWorks() {
        val a = dev("A"); val b = dev("B")
        a.send(b, "x".repeat(2000))
        val r = encounter(a, b, mtu = 20)  // minimale BLE ATT-MTU (23) minus 3
        assertEquals(1, b.inboxTexts().size)
        assertTrue(r.fragments > 100)
    }

    @Test fun directDeliveryNeverBlockedByBloomFalsePositives() {
        // 200 herhalingen met telkens nieuwe willekeurige seeds: directe berichten moeten altijd aankomen.
        repeat(200) {
            val a = dev("A"); val b = dev("B")
            repeat(10) { a.send(b, "a$it"); b.send(a, "b$it") }
            encounter(a, b)
            assertEquals(10, b.inboxTexts().size)
            assertEquals(10, a.node.counters().delivered)
        }
    }

    /** Gevonden op 2 iPhones: Close-frame ging verloren, oude sessie bleef hangen en blokkeerde elke volgende ontmoeting. */
    @Test fun staleSessionDoesNotBlockNextEncounter() {
        repeat(20) {
            val a = dev("A"); val b = dev("B")
            a.send(b, "eerste")
            encounter(a, b, leaveBOpen = true)
            assertEquals(listOf("eerste"), b.inboxTexts())
            val m = a.send(b, "tweede")
            encounter(a, b)
            assertTrue("tweede" in b.inboxTexts(), "tweede bericht niet afgeleverd")
            assertEquals(DeliveryState.DELIVERED, a.state(m))
        }
    }

    /** Gevonden op 2 iPhones: central verbindt opnieuw, peripheral krijgt geen nieuwe aanmelding maar wel een nieuwe HELLO. */
    @Test fun newHelloOnExistingLinkStartsNewSession() {
        val a = dev("A"); val b = dev("B")
        val sentToB = ArrayDeque<Pair<Channel, ByteArray>>()
        val first = PeerLink(a.node, a.registry, TEST_NET_KEY, isCentral = true, maxFragmentSize = 180, transmit = { ch, f -> sentToB.addLast(ch to f) })
        assertFalse(PeerLink.needsNewSession(null, Channel.INVENTORY, byteArrayOf(0, 0, 0, 0, 0, 1, 1)))
        first.start()
        val (ch, hello) = sentToB.removeFirst()
        assertTrue(PeerLink.isHelloFragment(ch, hello))
        assertTrue(PeerLink.needsNewSession(null, ch, hello))
        val lb = PeerLink(b.node, b.registry, TEST_NET_KEY, isCentral = false, maxFragmentSize = 180, transmit = { _, _ -> })
        lb.start()
        assertFalse(PeerLink.needsNewSession(lb, ch, hello), "verse sessie verwacht juist een HELLO")
        lb.onFragment(ch, hello)
        assertTrue(PeerLink.needsNewSession(lb, ch, hello), "tweede HELLO = nieuwe sessie")
        lb.close(CloseReason.TRANSPORT_LOST)
        assertTrue(PeerLink.needsNewSession(lb, ch, hello))
    }

    @Test fun manyMessagesBothDirections() {
        val a = dev("A"); val b = dev("B")
        repeat(30) { a.send(b, "a$it"); b.send(a, "b$it") }
        encounter(a, b)
        assertEquals(30, a.inboxTexts().size)
        assertEquals(30, b.inboxTexts().size)
        assertEquals(30, a.node.counters().delivered)
    }
}

/** Testgroep I (beveiliging), voor zover op dit niveau (vóór end-to-end-encryptie, M3) toetsbaar. */
class SecurityTest {
    private val clock = TestClock()
    private fun dev(n: String) = SimDevice(n, clock)

    @Test fun wrongNetworkKeyRejected() {
        val a = dev("A"); val intruder = dev("X")
        a.send(intruder, "geheim")
        val r = encounter(a, intruder, keyB = "verkeerde-sleutel".encodeToByteArray())
        assertTrue(intruder.inboxTexts().isEmpty())
        assertEquals(0, intruder.node.queue().size)
        assertNull(r.a.stats.authenticatedAtMs)
    }

    @Test fun replayedHandshakeRejected() {
        val a = dev("A"); val b = dev("B")
        val recorded = mutableListOf<Pair<Channel, ByteArray>>()
        encounter(a, b, tamper = { from, ch, f -> if (from == "B") recorded += ch to f; f })
        // Aanvaller speelt B's opgenomen handshake opnieuw af richting A (nieuwe nonce van A).
        val a2 = PeerLink(a.node, a.registry, TEST_NET_KEY, true, 180, transmit = { _, _ -> })
        a2.start()
        recorded.filter { it.first == Channel.HANDSHAKE }.forEach { a2.onFragment(it.first, it.second) }
        assertEquals(LinkState.CLOSED, a2.state)
        assertNull(a2.stats.authenticatedAtMs)
    }

    @Test fun tamperedBundleRejectedByIntegrityCheck() {
        val a = dev("A"); val b = dev("B")
        a.send(b, "origineel")
        encounter(a, b, mtu = 400, tamper = { from, ch, f ->
            if (from == "A" && ch == Channel.DATA) f.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() } else f
        })
        assertTrue(b.inboxTexts().isEmpty())
        assertTrue(b.node.log.snapshot().any { it.type == "bundle_integrity_failed" })
    }

    @Test fun droppedFragmentsDoNotCorruptStore() {
        val a = dev("A"); val b = dev("B")
        a.send(b, "y".repeat(600))
        var n = 0
        encounter(a, b, mtu = 60, tamper = { from, ch, f -> if (from == "A" && ch == Channel.DATA && n++ == 3) null else f })
        assertTrue(b.inboxTexts().isEmpty())
        // Volgende ontmoeting lukt alsnog (herhaalde poging binnen grenzen).
        encounter(a, b)
        assertEquals(1, b.inboxTexts().size)
    }

    @Test fun replayedBundleIsDuplicate() {
        val a = dev("A"); val b = dev("B")
        val m = a.send(b, "eenmalig")
        encounter(a, b)
        val res = b.node.accept(m, m.encode(), 1, a.id)
        assertEquals(AcceptResult.DUPLICATE, res)
        assertEquals(1, b.inboxTexts().size)
    }

    @Test fun excessiveTtlAndFutureTimestampsRejected() {
        val b = dev("B")
        val now = clock.now / 1000
        val src = NodeId.random()
        fun mk(created: Long, expires: Long) = Bundle(BundleKind.DATA, 0, Priority.NORMAL, created, expires, 8, NodeId.random(), src, byteArrayOf(1))
        val tooLong = mk(now, now + 365L * 24 * 3600)
        assertEquals(AcceptResult.TTL_TOO_LONG, b.node.accept(tooLong, tooLong.encode(), 1, src))
        val future = mk(now + 10 * 3600, now + 11 * 3600)
        assertEquals(AcceptResult.INVALID, b.node.accept(future, future.encode(), 1, src))
    }

    @Test fun spamFromOneSourceRateLimited() {
        val b = dev("B")
        val now = clock.now / 1000
        val src = NodeId.random()
        val results = (0 until 100).map {
            val m = Bundle(BundleKind.DATA, 0, Priority.NORMAL, now, now + 600, 8, NodeId.random(), src, byteArrayOf(it.toByte()))
            b.node.accept(m, m.encode(), 1, src)
        }
        assertEquals(60, results.count { it == AcceptResult.ACCEPTED_RELAY })
        assertEquals(40, results.count { it == AcceptResult.RATE_LIMITED })
    }

    @Test fun forgedReceiptFromNonDestinationIgnored() {
        val a = dev("A"); val d = dev("D"); val x = dev("X")
        val m = a.send(d, "bericht")
        val now = clock.now / 1000
        val forged = Bundle(BundleKind.RECEIPT, 0, Priority.HIGH, now, now + 600, 8, a.id, x.id, m.id.bytes)
        a.node.accept(forged, forged.encode(), 1, x.id)
        assertNotEquals(DeliveryState.DELIVERED, a.state(m))
        // NB: een aanvaller die het source-veld vervalst naar D kan dit (nog) wel; opgelost in M3 met ondertekende bevestigingen.
    }

    @Test fun duplicateSessionArbitration() {
        val a = dev("A"); val b = dev("B")
        val lowIsA = a.id < b.id
        // Twee gelijktijdige verbindingen: A als central en B als central.
        val q = ArrayDeque<() -> Unit>()
        lateinit var a1: PeerLink; lateinit var b1: PeerLink; lateinit var a2: PeerLink; lateinit var b2: PeerLink
        a1 = PeerLink(a.node, a.registry, TEST_NET_KEY, true, 180, { ch, f -> q.addLast { b1.onFragment(ch, f) } })
        b1 = PeerLink(b.node, b.registry, TEST_NET_KEY, false, 180, { ch, f -> q.addLast { a1.onFragment(ch, f) } })
        b2 = PeerLink(b.node, b.registry, TEST_NET_KEY, true, 180, { ch, f -> q.addLast { a2.onFragment(ch, f) } })
        a2 = PeerLink(a.node, a.registry, TEST_NET_KEY, false, 180, { ch, f -> q.addLast { b2.onFragment(ch, f) } })
        listOf(a1, b1, b2, a2).forEach { it.start() }
        while (q.isNotEmpty()) q.removeFirst()()
        val survivingA = listOf(a1, a2).filter { it.state != LinkState.CLOSED }
        assertEquals(1, survivingA.size, "precies één sessie mag overblijven")
        assertEquals(lowIsA, survivingA.single().isCentral)
    }
}

class DiagnosticsTest {
    @Test fun exportsCsvAndJson() {
        val clock = TestClock()
        val log = DiagnosticsLog(clock)
        log.event("test", "a" to "x,y", "b" to "q\"uote")
        assertTrue(log.toCsv().lines()[1].startsWith("${clock.now},test,"))
        assertEquals("[{\"time_ms\":${clock.now},\"type\":\"test\",\"fields\":{\"a\":\"x,y\",\"b\":\"q\\\"uote\"}}]", log.toJson())
    }
}
