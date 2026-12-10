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
    /**
     * Spam-bescherming: max. door te geven bundels per directe buur per uur. (Sinds M3 is de afzender
     * verborgen — sealed sender — dus begrenzen we per toestel waarvan we de bundel krijgen.)
     */
    val maxRelayPerNeighborPerHour: Int = 120,
    /** Maximaal aantal bewaarde contacten (publieke sleutels). */
    val maxContacts: Int = 500,
    /** Maximaal aantal sleutelrecords dat per ontmoeting wordt doorgegeven. */
    val maxKeyRecordsPerExchange: Int = 20,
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

/** Eigen verzonden bericht. [text] is de leesbare tekst (alleen op dit toestel; onderweg is alles versleuteld). */
class OutboxEntry(val bundle: Bundle, val text: ByteArray, val createdAtMs: Long, var state: DeliveryState, val relays: MutableSet<NodeId> = mutableSetOf(), var deliveredAtMs: Long? = null)

/** Ontvangen bericht na ontsleutelen. [sender] is gecontroleerd via de handtekening; [fromPeer] is de laatste buur. */
class InboxEntry(val bundle: Bundle, val text: ByteArray, val sender: NodeId, val receivedAtMs: Long, val hopCount: Int, val fromPeer: NodeId)

data class MeshCounters(val stored: Int, val created: Int, val handedOver: Int, val delivered: Int, val expired: Int, val inbox: Int, val relayed: Int)

/**
 * Store-and-forward-motor van één apparaat. Transportonafhankelijk en volledig deterministisch.
 * Niet thread-safe: de platformlaag roept dit aan vanaf één seriële wachtrij.
 */
class MeshNode(
    val identity: Identity,
    val crypto: E2eCrypto,
    val config: MeshConfig = MeshConfig(),
    val clock: Clock,
    val log: DiagnosticsLog = DiagnosticsLog(clock),
) {
    val self: NodeId = identity.nodeId
    val ownKeys: KeyRecord = identity.keyRecord(crypto)
    private val contacts = LinkedHashMap<NodeId, Contact>()
    private val store = LinkedHashMap<MessageId, StoredBundle>()
    private val outbox = LinkedHashMap<MessageId, OutboxEntry>()
    private val inbox = LinkedHashMap<MessageId, InboxEntry>()
    /** Alle ooit geziene ID's met vervaltijd (seconden): deduplicatie en inventaris. */
    private val seen = HashMap<MessageId, Long>()
    private val relayWindow = HashMap<NodeId, ArrayDeque<Long>>()
    private var storedBytes = 0
    var onChange: (() -> Unit)? = null

    private fun nowSec() = clock.nowMillis() / 1000

    fun contacts(): List<Contact> = contacts.values.toList()
    fun contact(id: NodeId): Contact? = contacts[id]

    /**
     * Neemt sleutelrecords op (uit een ontmoeting of uit een ontvangen bericht). Alleen geldig ondertekende records;
     * een record waarvan de NodeId gelijk is aan [directPeer] telt als "zelf ontmoet".
     * Een ander sleutelpaar voor een bekende NodeId kan alleen door een (64-bit) botsing ontstaan en wordt geweigerd.
     */
    fun learnKeys(records: List<KeyRecord>, directPeer: NodeId?): Int {
        var added = 0
        val now = clock.nowMillis()
        for (rec in records.take(config.maxKeyRecordsPerExchange + 1)) {
            val id = rec.nodeId
            if (id == self) continue
            if (!rec.isValid(crypto)) { log.event("key_record_invalid", "node" to id); continue }
            val existing = contacts[id]
            if (existing != null) {
                if (!existing.keys.sameKeys(rec)) { log.event("key_conflict", "node" to id); continue }
                existing.lastSeenMs = now
                if (id == directPeer && !existing.direct) existing.direct = true
                continue
            }
            if (contacts.size >= config.maxContacts) {
                // Oudste niet-direct ontmoete contact eerst weg.
                val victim = contacts.values.filter { !it.direct }.minByOrNull { it.lastSeenMs } ?: contacts.values.minByOrNull { it.lastSeenMs }
                victim?.let { contacts.remove(it.nodeId) }
            }
            contacts[id] = Contact(rec, id == directPeer, now, now)
            log.event("contact_learned", "node" to id, "direct" to (id == directPeer), "fingerprint" to rec.fingerprint())
            added++
        }
        if (added > 0) onChange?.invoke()
        return added
    }

    /** Wat we bij een ontmoeting delen: eigen sleutels eerst, dan recent geziene contacten. */
    fun keyRecordsToShare(): List<KeyRecord> =
        listOf(ownKeys) + contacts.values.sortedByDescending { it.lastSeenMs }.take(config.maxKeyRecordsPerExchange).map { it.keys }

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

    /**
     * Maakt een nieuw (test)bericht aan, versleuteld voor de ontvanger, en plaatst het in de lokale wachtrij.
     * Vereist de publieke sleutel van de ontvanger (zelf ontmoet of via een ander toestel doorgekregen).
     */
    fun createMessage(
        destination: NodeId,
        text: ByteArray,
        priority: Priority = Priority.NORMAL,
        ttlSec: Long = config.defaultTtlSec,
        hopLimit: Int = config.defaultHopLimit,
    ): Bundle {
        require(text.size <= config.maxPayloadBytes - MessageSeal.OVERHEAD) { "Bericht te groot (max ${config.maxPayloadBytes - MessageSeal.OVERHEAD} bytes)" }
        require(destination != self) { "Bestemming is dit apparaat zelf" }
        require(!destination.isBroadcast && !destination.isZero) { "Ongeldige bestemming" }
        val recipient = contacts[destination]?.keys
            ?: throw IllegalArgumentException("Sleutel van ontvanger onbekend: laat de toestellen elkaar eerst ontmoeten (direct of via een ander toestel)")
        val now = nowSec()
        val r = PlatformCrypto.randomBytes(MessageSeal.R_SIZE)
        val header = Bundle(
            kind = BundleKind.DATA, flags = Bundle.FLAG_ENCRYPTED or Bundle.FLAG_SEALED_SENDER or Bundle.FLAG_TEST, priority = priority,
            createdAtSec = now, expiresAtSec = now + ttlSec.coerceIn(1, config.maxTtlSec),
            hopLimit = hopLimit.coerceIn(1, config.maxHopLimit),
            destination = destination, source = NodeId.ZERO, payload = ByteArray(0),
            receiptCommit = MessageSeal.commitment(r),
        )
        val bundle = header.withPayload(MessageSeal.seal(crypto, identity, recipient, header.aad(), r, text))
        val entry = OutboxEntry(bundle, text, clock.nowMillis(), DeliveryState.CREATED)
        outbox[bundle.id] = entry
        log.event("message_created", "id" to bundle.id.short(), "dest" to destination, "bytes" to text.size, "encrypted_bytes" to bundle.payload.size, "priority" to priority)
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
        when (bundle.kind) {
            BundleKind.DATA -> {
                val opened = if (bundle.isEncrypted) MessageSeal.open(crypto, identity, bundle.aad(), bundle.payload) else null
                if (opened == null) {
                    // Niet te ontsleutelen of handtekening ongeldig: niet tonen, niet bevestigen. Wel onthouden (geen herhaling).
                    markSeen(bundle)
                    log.event("message_rejected", "id" to bundle.id.short(), "reason" to if (bundle.isEncrypted) "decrypt_or_signature_failed" else "not_encrypted")
                    return AcceptResult.INVALID
                }
                markSeen(bundle)
                learnKeys(listOf(opened.sender), directPeer = null)
                val sender = opened.sender.nodeId
                inbox[bundle.id] = InboxEntry(bundle, opened.text, sender, clock.nowMillis(), hopCount, fromPeer)
                log.event("message_delivered_to_me", "id" to bundle.id.short(), "sender" to sender, "hops" to hopCount, "signature" to "ok")
                createReceipt(bundle, sender, opened.r)
            }
            BundleKind.RECEIPT -> {
                markSeen(bundle)
                val ref = bundle.receiptFor()
                val entry = ref?.let { outbox[it] }
                if (entry != null && bundle.confirms(entry.bundle) && entry.state != DeliveryState.DELIVERED) {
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

    private fun createReceipt(original: Bundle, sender: NodeId, r: ByteArray) {
        val now = nowSec()
        val receipt = Bundle(
            kind = BundleKind.RECEIPT, flags = Bundle.FLAG_SEALED_SENDER or Bundle.FLAG_TEST, priority = Priority.HIGH,
            createdAtSec = now, expiresAtSec = original.expiresAtSec.coerceAtLeast(now + 3600),
            hopLimit = config.defaultHopLimit, destination = sender, source = NodeId.ZERO,
            payload = original.id.bytes + r,
        )
        if (insert(StoredBundle(receipt, receipt.encode(), 0, clock.nowMillis(), Origin.RECEIPT_OUT))) {
            log.event("receipt_created", "for" to original.id.short())
        }
    }

    private fun relay(bundle: Bundle, encoded: ByteArray, hopCount: Int, fromPeer: NodeId): AcceptResult {
        if (bundle.kind == BundleKind.RECEIPT && config.purgeOnReceipt) {
            // Relais: een bevestiging voor bericht X maakt eigen kopie van X overbodig.
            // Alleen als de bevestiging aantoonbaar echt is (r past bij H(r) in de kop van onze kopie).
            bundle.receiptFor()?.let { ref -> store[ref]?.takeIf { it.origin == Origin.RELAYED && bundle.confirms(it.bundle) }?.let { store.remove(ref); storedBytes -= it.encoded.size; log.event("relay_purged_on_receipt", "id" to ref.short()) } }
        }
        if (!config.relayEnabled) return AcceptResult.NOT_RELAYING
        if (hopCount >= bundle.hopLimit && !bundle.isBroadcast) return AcceptResult.HOP_LIMIT
        if (!rateAllow(fromPeer)) return AcceptResult.RATE_LIMITED
        val stored = StoredBundle(bundle, encoded, hopCount, clock.nowMillis(), Origin.RELAYED)
        if (!insert(stored)) return AcceptResult.STORE_FULL
        return AcceptResult.ACCEPTED_RELAY
    }

    private fun rateAllow(neighbor: NodeId): Boolean {
        val now = clock.nowMillis()
        val q = relayWindow.getOrPut(neighbor) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() > 3_600_000) q.removeFirst()
        if (q.size >= config.maxRelayPerNeighborPerHour) return false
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
            w.blob16(e.bundle.encode()).blob16(e.text).i64(e.createdAtMs).u8(e.state.ordinal).i64(e.deliveredAtMs ?: -1)
            w.u16(e.relays.size); e.relays.forEach { w.bytes(it.bytes) }
        }
        w.u32(inbox.size.toLong())
        for (e in inbox.values) w.blob16(e.bundle.encode()).blob16(e.text).bytes(e.sender.bytes).i64(e.receivedAtMs).u8(e.hopCount).bytes(e.fromPeer.bytes)
        w.u32(seen.size.toLong())
        for ((id, exp) in seen) w.bytes(id.bytes).u32(exp)
        w.u32(contacts.size.toLong())
        for (c in contacts.values) { c.keys.write(w); w.u8(if (c.direct) 1 else 0).i64(c.firstSeenMs).i64(c.lastSeenMs) }
        return w.toByteArray()
    }

    fun restore(data: ByteArray) {
        val r = ByteReader(data)
        if (r.u8() != SNAPSHOT_VERSION) throw DecodeException("Onbekende snapshotversie (oude gegevens van vóór M3 worden niet overgenomen)")
        store.clear(); outbox.clear(); inbox.clear(); seen.clear(); contacts.clear(); storedBytes = 0
        repeat(r.u32().toInt()) {
            val origin = Origin.entries[r.u8()]
            val hop = r.u8(); val at = r.i64(); val enc = r.blob16()
            val handed = MutableList(r.u16()) { NodeId(r.bytes(NodeId.SIZE)) }.toMutableSet()
            val sb = StoredBundle(Bundle.decode(enc), enc, hop, at, origin, handed)
            store[sb.id] = sb; storedBytes += enc.size
        }
        repeat(r.u32().toInt()) {
            val b = Bundle.decode(r.blob16()); val text = r.blob16(); val at = r.i64(); val st = DeliveryState.entries[r.u8()]; val del = r.i64()
            val relays = MutableList(r.u16()) { NodeId(r.bytes(NodeId.SIZE)) }.toMutableSet()
            outbox[b.id] = OutboxEntry(b, text, at, st, relays, del.takeIf { it >= 0 })
        }
        repeat(r.u32().toInt()) {
            val b = Bundle.decode(r.blob16()); val text = r.blob16(); val sender = NodeId(r.bytes(NodeId.SIZE))
            inbox[b.id] = InboxEntry(b, text, sender, r.i64(), r.u8(), NodeId(r.bytes(NodeId.SIZE)))
        }
        repeat(r.u32().toInt()) { seen[MessageId(r.bytes(MessageId.SIZE))] = r.u32() }
        repeat(r.u32().toInt()) {
            val k = KeyRecord.read(r); val direct = r.u8() == 1; val first = r.i64(); val last = r.i64()
            if (k.isValid(crypto) && k.nodeId != self) contacts[k.nodeId] = Contact(k, direct, first, last)
        }
        r.expectEnd()
        log.event("snapshot_restored", "stored" to store.size, "outbox" to outbox.size, "inbox" to inbox.size, "contacts" to contacts.size)
    }

    companion object { const val SNAPSHOT_VERSION = 2 }
}
