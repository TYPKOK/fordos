package nl.fordos.core

/** Bestuurbare klok voor simulaties. */
class TestClock(var now: Long = 1_800_000_000_000L) : Clock {
    override fun nowMillis() = now
    fun advanceSec(s: Long) { now += s * 1000 }
}

val TEST_NET_KEY = "fordos-testnet-sleutel-0001".encodeToByteArray()

/** Cryptografie voor tests: BouncyCastle op de JVM (zie jvmTest). */
expect fun testCrypto(): E2eCrypto

class SimDevice(val name: String, val clock: TestClock, config: MeshConfig = MeshConfig(), identity: Identity = Identity.generate(testCrypto())) {
    val node = MeshNode(identity, testCrypto(), config, clock)
    val registry = SessionRegistry(id)
    val id get() = node.self
}

class EncounterResult(val a: PeerLink, val b: PeerLink, val fragments: Int)

/**
 * Simuleert één ontmoeting via een in-memory link. [tamper] kan fragmenten wijzigen of laten vallen
 * (beveiligingstests). Gesimuleerd resultaat — geen hardwaremeting.
 */
fun encounter(
    a: SimDevice, b: SimDevice, mtu: Int = 180,
    keyA: ByteArray = TEST_NET_KEY, keyB: ByteArray = TEST_NET_KEY,
    maxFragments: Int = Int.MAX_VALUE,
    leaveBOpen: Boolean = false,
    tamper: ((from: String, Channel, ByteArray) -> ByteArray?)? = null,
): EncounterResult {
    val pending = ArrayDeque<Triple<Boolean, Channel, ByteArray>>() // first=true: naar b
    lateinit var la: PeerLink
    lateinit var lb: PeerLink
    la = PeerLink(a.node, a.registry, keyA, isCentral = true, maxFragmentSize = mtu, transmit = { ch, f -> pending.addLast(Triple(true, ch, f)) })
    lb = PeerLink(b.node, b.registry, keyB, isCentral = false, maxFragmentSize = mtu, transmit = { ch, f -> pending.addLast(Triple(false, ch, f)) })
    la.start(); lb.start()
    var count = 0
    while (pending.isNotEmpty() && count < maxFragments) {
        val (toB, ch, frag) = pending.removeFirst()
        count++
        val data = if (tamper == null) frag else tamper(if (toB) a.name else b.name, ch, frag) ?: continue
        if (toB) lb.onFragment(ch, data) else la.onFragment(ch, data)
    }
    if (leaveBOpen) { if (la.state != LinkState.CLOSED) la.close(CloseReason.TRANSPORT_LOST) }
    else if (la.state != LinkState.CLOSED) la.close(CloseReason.NORMAL)
    if (!leaveBOpen && lb.state != LinkState.CLOSED) lb.close(CloseReason.NORMAL)
    return EncounterResult(la, lb, count)
}

/** Zoals het uitwisselen van sleutels bij een eerdere ontmoeting (of later: QR-code scannen). */
fun SimDevice.knows(other: SimDevice) { node.learnKeys(listOf(other.node.ownKeys), directPeer = null) }

/** Stuurt een bericht; de afzender kent de sleutels van de ontvanger (gesimuleerde eerdere ontmoeting). */
fun SimDevice.send(to: SimDevice, text: String, ttlSec: Long = 3600, hopLimit: Int = 8, priority: Priority = Priority.NORMAL): Bundle {
    knows(to)
    return node.createMessage(to.id, text.encodeToByteArray(), priority, ttlSec, hopLimit)
}

fun SimDevice.state(b: Bundle) = node.outbox().first { it.bundle.id == b.id }.state
fun SimDevice.inboxTexts() = node.inbox().map { it.text.decodeToString() }
