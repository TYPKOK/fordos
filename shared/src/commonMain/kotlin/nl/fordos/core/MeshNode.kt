package nl.fordos.core

/** Alle grenzen van het store-and-forward-mechanisme. Bewust conservatief en configureerbaar. */
data class MeshConfig(
    val maxStoredBundles: Int = 500,
    val maxStoredBytes: Int = 2_000_000,
    val maxPayloadBytes: Int = 4096,
    val defaultTtlSec: Long = 24 * 3600,
    val maxTtlSec: Long = 7 * 24 * 3600,
    val defaultHopLimit: Int = 8,
    val maxHopLimit: Int = 16,
    /** Toegestane klokafwijking tussen apparaten. */
    val maxClockSkewSec: Long = 3600,
    /** Spam-bescherming: max. door te geven bundels per (zichtbare) afzender per uur. */
    val maxRelayPerSourcePerHour: Int = 60,
    /** Begrensde verspreiding: na zoveel relais alleen nog rechtstreeks aan de bestemming aanbieden. */
    val maxHandoffsPerBundle: Int = 6,
    /** Mag dit apparaat berichten van anderen doorgeven (Mesh Test Mode)? */
    val relayEnabled: Boolean = true,
    /** Relais verwijdert een kopie zodra een ontvangstbevestiging voor dat bericht passeert. */
    val purgeOnReceipt: Boolean = true,
)

enum class DeliveryState(val label: String) {
    CREATED("Aangemaakt"),
    STORED("Lokaal opgeslagen"),
    HANDED_TO_RELAY("Overgedragen aan relais"),
    DELIVERED("Ontvangen door eindontvanger"),
    EXPIRED("Verlopen"),
}

enum class Origin { LOCAL, RELAYED, RECEIPT_OUT }

class StoredBundle(
    val bundle: Bundle,
    val encoded: ByteArray,
    val hopCount: Int,
    val receivedAtMs: Long,
    val origin: Origin,
    val handedTo: MutableSet<NodeId> = mutableSetOf(),
) {
    val id get() = bundle.id
}

class OutboxEntry(val bundle: Bundle, val createdAtMs: Long, var state: DeliveryState, val relays: MutableSet<NodeId> = mutableSetOf(), var deliveredAtMs: Long? = null)

class InboxEntry(val bundle: Bundle, val receivedAtMs: Long, val hopCount: Int, val fromPeer: NodeId)

data class MeshCounters(val stored: Int, val created: Int, val handedOver: Int, val delivered: Int, val expired: Int, val inbox: Int, val relayed: Int)

/**
 * Store-and-forward-motor van één apparaat. Transportonafhankelijk en volledig deterministisch.
 * Niet thread-safe: de platformlaag roept dit aan vanaf één seriële wachtrij.
 */
class MeshNode(
    val self: NodeId,
    val config: MeshConfig = MeshConfig(),
    val clock: Clock,
    val log: DiagnosticsLog = DiagnosticsLog(clock),
) {
    private val store = LinkedHashMap<MessageId, StoredBundle>()
    private val outbox = LinkedHashMap<MessageId, OutboxEntry>()
    private val inbox = LinkedHashMap<MessageId, InboxEntry>()
    /** Alle ooit geziene ID's met vervaltijd (seconden): deduplicatie en inventaris. */
    private val seen = HashMap<MessageId, Long>()
    private val relayWindow = HashMap<NodeId, ArrayDeque<Long>>()
    private var storedBytes = 0
    var onChange: (() -> Unit)? = null

    private fun nowSec() = clock.nowMillis() / 1000

    fun outbox(): List<OutboxEntry> = outbox.values.toList()
    fun inbox(): List<InboxEntry> = inbox.values.toList()
    fun queue(): List<StoredBundle> = store.values.toList()
    fun knownIds(): Set<MessageId> = seen.keys
    fun hasSeen(id: MessageId) = seen.containsKey(id)

    fun counters() = MeshCounters(
        stored = store.size,
        created = outbox.size,
        handedOver = outbox.values.count { it.relays.isNotEmpty() },
        delivered = outbox.values.count { it.state == DeliveryState.DELIVERED },
        expired = outbox.values.count { it.state == DeliveryState.EXPIRED },
        inbox = inbox.size,
        relayed = store.values.count { it.origin == Origin.RELAYED },
    )

    /** Maakt een nieuw (test)bericht aan en plaatst het in de lokale wachtrij. */
    fun createMessage(
        destination: NodeId,
        payload: ByteArray,
        priority: Priority = Priority.NORMAL,
        ttlSec: Long = config.defaultTtlSec,
        hopLimit: Int = config.defaultHopLimit,
        flags: Int = Bundle.FLAG_TEST,
    ): Bundle {
        require(payload.size <= config.maxPayloadBytes) { "Bericht te groot (max ${config.maxPayloadBytes} bytes)" }
        require(destination != self) { "Bestemming is dit apparaat zelf" }
        val now = nowSec()
        val bundle = Bundle(
            kind = BundleKind.DATA, flags = flags, priority = priority,
            createdAtSec = now, expiresAtSec = now + ttlSec.coerceIn(1, config.maxTtlSec),
            hopLimit = hopLimit.coerceIn(1, config.maxHopLimit),
            destination = destination, source = self, payload = payload,
        )
        val entry = OutboxEntry(bundle, clock.nowMillis(), DeliveryState.CREATED)
        outbox[bundle.id] = entry
        log.event("message_created", "id" to bundle.id.short(), "dest" to destination, "bytes" to payload.size, "priority" to priority)
        if (!insert(StoredBundle(bundle, bundle.encode(), 0, clock.nowMillis(), Origin.LOCAL))) {
            throw IllegalStateException("Opslag vol: bericht kan niet worden opgeslagen")
        }
        entry.state = DeliveryState.STORED
        log.event("message_stored", "id" to bundle.id.short())
        onChange?.invoke()
        return bundle
    }

    /**
     * Verwerkt een van [fromPeer] ontvangen bundel. [hopCount] = aantal hops inclusief de laatste.
     */
    fun accept(bundle: Bundle, encoded: ByteArray, hopCount: Int, fromPeer: NodeId): AcceptResult {
        val id = bundle.id
        val now = nowSec()
        val result = when {
            seen.containsKey(id) -> AcceptResult.DUPLICATE
            bundle.expiresAtSec <= now -> AcceptResult.EXPIRED
            bundle.createdAtSec > now + config.maxClockSkewSec -> AcceptResult.INVALID
            bundle.expiresAtSec - bundle.createdAtSec > config.maxTtlSec -> AcceptResult.TTL_TOO_LONG
            bundle.payload.size > config.maxPayloadBytes -> AcceptResult.INVALID
            hopCount < 1 || hopCount > bundle.hopLimit -> AcceptResult.HOP_LIMIT
            bundle.destination == self -> deliverToMe(bundle, hopCount, fromPeer)
            else -> relay(bundle, encoded, hopCount, fromPeer)
        }
        log.event("bundle_received", "id" to id.short(), "from" to fromPeer, "hops" to hopCount, "kind" to bundle.kind, "result" to result)
        if (result.stored) onChange?.invoke()
        return result
    }

    private fun deliverToMe(bundle: Bundle, hopCount: Int, fromPeer: NodeId): AcceptResult {
        markSeen(bundle)
        when (bundle.kind) {
            BundleKind.DATA -> {
                inbox[bundle.id] = InboxEntry(bundle, clock.nowMillis(), hopCount, fromPeer)
                log.event("message_delivered_to_me", "id" to bundle.id.short(), "source" to bundle.source, "hops" to hopCount)
                if (!bundle.source.isZero && !bundle.source.isBroadcast) createReceipt(bundle)
            }
            BundleKind.RECEIPT -> {
                val ref = bundle.receiptFor()
                val entry = ref?.let { outbox[it] }
                if (entry != null && entry.bundle.destination == bundle.source && entry.state != DeliveryState.DELIVERED) {
                    entry.state = DeliveryState.DELIVERED
                    entry.deliveredAtMs = clock.nowMillis()
                    store.remove(ref)?.let { storedBytes -= it.encoded.size }
                    log.event("message_delivered_confirmed", "id" to ref.short(), "latency_ms" to (clock.nowMillis() - entry.createdAtMs))
                } else {
                    log.event("receipt_ignored", "ref" to (ref?.short() ?: "-"))
                }
            }
        }
        return AcceptResult.ACCEPTED_FOR_ME
    }

    private fun createReceipt(original: Bundle) {
        val now = nowSec()
        val receipt = Bundle(
            kind = BundleKind.RECEIPT, flags = Bundle.FLAG_TEST, priority = Priority.HIGH,
            createdAtSec = now, expiresAtSec = original.expiresAtSec.coerceAtLeast(now + 3600),
            hopLimit = config.defaultHopLimit, destination = original.source, source = self,
            payload = original.id.bytes,
        )
        if (insert(StoredBundle(receipt, receipt.encode(), 0, clock.nowMillis(), Origin.RECEIPT_OUT))) {
            log.event("receipt_created", "for" to original.id.short())
        }
    }

    private fun relay(bundle: Bundle, encoded: ByteArray, hopCount: Int, fromPeer: NodeId): AcceptResult {
        if (bundle.kind == BundleKind.RECEIPT && config.purgeOnReceipt) {
            // Relais: een bevestiging voor bericht X maakt eigen kopie van X overbodig.
            bundle.receiptFor()?.let { ref -> store[ref]?.takeIf { it.origin == Origin.RELAYED }?.let { store.remove(ref); storedBytes -= it.encoded.size; log.event("relay_purged_on_receipt", "id" to ref.short()) } }
        }
        if (!config.relayEnabled) return AcceptResult.NOT_RELAYING
        if (hopCount >= bundle.hopLimit && !bundle.isBroadcast) return AcceptResult.HOP_LIMIT
        if (!bundle.source.isZero && !rateAllow(bundle.source)) return AcceptResult.RATE_LIMITED
        val stored = StoredBundle(bundle, encoded, hopCount, clock.nowMillis(), Origin.RELAYED)
        if (!insert(stored)) return AcceptResult.STORE_FULL
        if (bundle.isBroadcast) inbox[bundle.id] = InboxEntry(bundle, clock.nowMillis(), hopCount, fromPeer)
        return AcceptResult.ACCEPTED_RELAY
    }

    private fun rateAllow(source: NodeId): Boolean {
        val now = clock.nowMillis()
        val q = relayWindow.getOrPut(source) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() > 3_600_000) q.removeFirst()
        if (q.size >= config.maxRelayPerSourcePerHour) return false
        q.addLast(now)
        return true
    }

    private fun markSeen(b: Bundle) { seen[b.id] = b.expiresAtSec }

    /** Plaatst een bundel in de wachtrij; verdringt zo nodig minder belangrijke doorgegeven bundels. */
    private fun insert(sb: StoredBundle): Boolean {
        val size = sb.encoded.size
        fun fits() = store.size < config.maxStoredBundles && storedBytes + size <= config.maxStoredBytes
        if (!fits()) {
            val candidates = store.values
                .filter { it.origin == Origin.RELAYED && it.bundle.priority.code >= sb.bundle.priority.code }
                .sortedWith(compareByDescending<StoredBundle> { it.bundle.priority.code }.thenBy { it.receivedAtMs })
            for (c in candidates) {
                if (fits()) break
                store.remove(c.id); storedBytes -= c.encoded.size
                log.event("bundle_evicted", "id" to c.id.short(), "priority" to c.bundle.priority)
            }
            if (!fits()) { log.event("store_full", "id" to sb.id.short()); return false }
        }
        store[sb.id] = sb
        storedBytes += size
        markSeen(sb.bundle)
        return true
    }

    /**
     * Bundels om aan [peer] aan te bieden, in volgorde van belang.
     * [peerKnows] is het Bloom-filter van de peer (null = onbekend).
     */
    fun offerFor(peer: NodeId, peerKnows: BloomFilter?): List<StoredBundle> {
        val now = nowSec()
        return store.values.filter { sb ->
            val b = sb.bundle
            val toDest = b.destination == peer
            b.expiresAtSec > now &&
                peer !in sb.handedTo &&
                // Voor de bestemming zelf het Bloom-filter negeren: een vals positief mag een directe
                // aflevering (of ontvangstbevestiging) nooit tegenhouden. Kost hooguit een DUPLICATE.
                (toDest || peerKnows == null || !peerKnows.mightContain(sb.id)) &&
                sb.hopCount + 1 <= b.hopLimit &&
                (toDest || b.isBroadcast || sb.handedTo.size < config.maxHandoffsPerBundle) &&
                (toDest || config.relayEnabled || sb.origin != Origin.RELAYED)
        }.sortedWith(
            compareByDescending<StoredBundle> { it.bundle.destination == peer }
                .thenBy { it.bundle.priority.code }
                .thenBy { it.bundle.createdAtSec }
        )
    }

    /** Verwerkt de link-bevestiging van [peer] voor een aangeboden bundel. */
    fun onHandedOver(id: MessageId, peer: NodeId, result: AcceptResult) {
        val sb = store[id] ?: return
        if (result.stored || result == AcceptResult.DUPLICATE || result == AcceptResult.EXPIRED || result == AcceptResult.HOP_LIMIT) sb.handedTo += peer
        val entry = outbox[id]
        if (entry != null && result.stored) {
            entry.relays += peer
            if (entry.state == DeliveryState.STORED) {
                entry.state = DeliveryState.HANDED_TO_RELAY
                log.event("message_handed_to_relay", "id" to id.short(), "peer" to peer, "peer_is_destination" to (peer == entry.bundle.destination))
            }
        }
        if (sb.origin == Origin.RECEIPT_OUT && result == AcceptResult.ACCEPTED_FOR_ME) {
            // Bevestiging staat bij de oorspronkelijke afzender: niet verder verspreiden.
            store.remove(id); storedBytes -= sb.encoded.size
        }
        onChange?.invoke()
    }

    /** Verwijdert verlopen bundels en markeert eigen onbevestigde berichten als verlopen. */
    fun expire() {
        val now = nowSec()
        val removed = store.values.filter { it.bundle.expiresAtSec <= now }
        removed.forEach { store.remove(it.id); storedBytes -= it.encoded.size }
        var changed = removed.isNotEmpty()
        for (e in outbox.values) if (e.state != DeliveryState.DELIVERED && e.state != DeliveryState.EXPIRED && e.bundle.expiresAtSec <= now) {
            e.state = DeliveryState.EXPIRED
            log.event("message_expired", "id" to e.bundle.id.short())
            changed = true
        }
        seen.entries.removeAll { it.value + config.maxClockSkewSec < now }
        if (changed) onChange?.invoke()
    }

    /** Bloom-filter van alles wat dit apparaat al kent, voor de inventaris-uitwisseling. */
    fun inventory(seed: Int): BloomFilter {
        val f = BloomFilter.create(seen.size.coerceAtLeast(16), 0.01, seed)
        seen.keys.forEach { f.add(it) }
        return f
    }

    // ---------- Persistentie (overleeft herstart van app/telefoon) ----------

    fun snapshot(): ByteArray {
        val w = ByteWriter(4096).u8(SNAPSHOT_VERSION)
        w.u32(store.size.toLong())
        for (sb in store.values) {
            w.u8(sb.origin.ordinal).u8(sb.hopCount).i64(sb.receivedAtMs).blob16(sb.encoded)
            w.u16(sb.handedTo.size); sb.handedTo.forEach { w.bytes(it.bytes) }
        }
        w.u32(outbox.size.toLong())
        for (e in outbox.values) {
            w.blob16(e.bundle.encode()).i64(e.createdAtMs).u8(e.state.ordinal).i64(e.deliveredAtMs ?: -1)
            w.u16(e.relays.size); e.relays.forEach { w.bytes(it.bytes) }
        }
        w.u32(inbox.size.toLong())
        for (e in inbox.values) w.blob16(e.bundle.encode()).i64(e.receivedAtMs).u8(e.hopCount).bytes(e.fromPeer.bytes)
        w.u32(seen.size.toLong())
        for ((id, exp) in seen) w.bytes(id.bytes).u32(exp)
        return w.toByteArray()
    }

    fun restore(data: ByteArray) {
        val r = ByteReader(data)
        if (r.u8() != SNAPSHOT_VERSION) throw DecodeException("Onbekende snapshotversie")
        store.clear(); outbox.clear(); inbox.clear(); seen.clear(); storedBytes = 0
        repeat(r.u32().toInt()) {
            val origin = Origin.entries[r.u8()]
            val hop = r.u8(); val at = r.i64(); val enc = r.blob16()
            val handed = MutableList(r.u16()) { NodeId(r.bytes(NodeId.SIZE)) }.toMutableSet()
            val sb = StoredBundle(Bundle.decode(enc), enc, hop, at, origin, handed)
            store[sb.id] = sb; storedBytes += enc.size
        }
        repeat(r.u32().toInt()) {
            val b = Bundle.decode(r.blob16()); val at = r.i64(); val st = DeliveryState.entries[r.u8()]; val del = r.i64()
            val relays = MutableList(r.u16()) { NodeId(r.bytes(NodeId.SIZE)) }.toMutableSet()
            outbox[b.id] = OutboxEntry(b, at, st, relays, del.takeIf { it >= 0 })
        }
        repeat(r.u32().toInt()) {
            val b = Bundle.decode(r.blob16())
            inbox[b.id] = InboxEntry(b, r.i64(), r.u8(), NodeId(r.bytes(NodeId.SIZE)))
        }
        repeat(r.u32().toInt()) { seen[MessageId(r.bytes(MessageId.SIZE))] = r.u32() }
        r.expectEnd()
        log.event("snapshot_restored", "stored" to store.size, "outbox" to outbox.size, "inbox" to inbox.size)
    }

    companion object { const val SNAPSHOT_VERSION = 1 }
}
