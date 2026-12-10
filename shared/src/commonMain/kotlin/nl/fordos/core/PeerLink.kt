package nl.fordos.core

enum class LinkState { HANDSHAKE, SYNCING, IDLE, CLOSED }

/** Redenen voor afbreken (ook als Close-frame verstuurd). */
enum class CloseReason(val code: Int) {
    NORMAL(0), AUTH_FAILED(1), PROTOCOL_ERROR(2), SELF_CONNECTION(3), DUPLICATE_SESSION(4), VERSION_MISMATCH(5), TIMEOUT(6), TRANSPORT_LOST(7), REMOTE_CLOSED(8);

    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: PROTOCOL_ERROR }
}

/** Meetwaarden van één ontmoeting, voor testregistratie (deel 19 van de opdracht). */
class LinkStats(val startedAtMs: Long) {
    var authenticatedAtMs: Long? = null
    var firstBundleAtMs: Long? = null
    var syncCompleteAtMs: Long? = null
    var bundlesSent = 0
    var bundlesReceived = 0
    var bytesSent = 0L
    var bytesReceived = 0L
    var fragmentsRejected = 0
}

/**
 * Voorkomt dubbele sessies tussen dezelfde twee apparaten (beide kunnen tegelijk central én peripheral zijn).
 * Regel: blijft er een dubbele sessie over, dan wint de sessie waarin het apparaat met de laagste NodeId central is.
 */
class SessionRegistry(private val self: NodeId) {
    private val active = HashMap<NodeId, PeerLink>()

    fun activeSessions(): Map<NodeId, PeerLink> = active.toMap()

    /** @return true als [link] mag blijven; anders moet de aanroeper [link] sluiten. */
    fun register(peer: NodeId, link: PeerLink): Boolean {
        val existing = active[peer]
        if (existing == null || existing.state == LinkState.CLOSED) { active[peer] = link; return true }
        if (existing === link) return true
        // Zelfde rol als de bestaande sessie: een toestel heeft per rol maar één verbinding met dezelfde peer,
        // dus de oude is achterhaald (verbinding weg zonder dat het Close-frame aankwam). Ook een sessie die al
        // klaar is met synchroniseren (IDLE) mag plaatsmaken. Anders zou een nieuwe ontmoeting voorgoed geweigerd worden.
        if (existing.isCentral == link.isCentral || existing.state == LinkState.IDLE) {
            active[peer] = link
            existing.close(if (existing.isCentral == link.isCentral) CloseReason.TRANSPORT_LOST else CloseReason.DUPLICATE_SESSION)
            return true
        }
        val preferredIsCentral = self < peer
        return if (link.isCentral == preferredIsCentral && existing.isCentral != preferredIsCentral) {
            active[peer] = link
            existing.close(CloseReason.DUPLICATE_SESSION)
            true
        } else false
    }

    fun unregister(peer: NodeId, link: PeerLink) { if (active[peer] === link) active.remove(peer) }
}

/**
 * Eén ontmoeting tussen twee apparaten, onafhankelijk van het transport.
 *
 * Verloop: HELLO ⇄ HELLO → AUTH ⇄ AUTH → INVENTORY ⇄ INVENTORY → BUNDLE/ACK (beide richtingen, venster) → DONE ⇄ DONE.
 * Het platform levert alleen ruwe fragmenten aan ([onFragment]) en verstuurt wat [transmit] aanbiedt.
 */
class PeerLink(
    private val node: MeshNode,
    private val registry: SessionRegistry,
    private val networkKey: ByteArray,
    val isCentral: Boolean,
    private val maxFragmentSize: Int,
    private val transmit: (Channel, ByteArray) -> Unit,
    private val window: Int = 4,
    private val maxAcceptPerSession: Int = 200,
) {
    private val clock = node.clock
    private val log = node.log
    private val reassemblers = Channel.entries.associateWith { Reassembler(clock) }
    private var nextTransferId = PlatformCrypto.randomBytes(2).let { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) }
    private val myNonce = PlatformCrypto.randomBytes(Frame.NONCE_SIZE)
    private var peerHello: Frame.Hello? = null
    private var peerAuthed = false
    private var myAuthSent = false
    private var peerFilter: BloomFilter? = null
    private var peerKeysOk = false
    private var queue = ArrayDeque<StoredBundle>()
    private val inFlight = HashSet<MessageId>()
    private val peerHas = HashSet<MessageId>()
    private var acceptedThisSession = 0
    private var sentDone = false
    private var peerDone = false

    var state = LinkState.HANDSHAKE
        private set
    var peerId: NodeId? = null
        private set
    /** Heeft deze sessie de HELLO van de peer al ontvangen? Zo ja, dan hoort een nieuwe HELLO bij een nieuwe sessie. */
    val hasPeerHello get() = peerHello != null
    val stats = LinkStats(clock.nowMillis())
    var onClosed: ((CloseReason) -> Unit)? = null
    var onSyncComplete: (() -> Unit)? = null

    /** Is deze ontmoeting volledig afgerond (alles uitgewisseld)? */
    val isComplete get() = sentDone && peerDone && inFlight.isEmpty()

    fun start() {
        log.event("link_start", "central" to isCentral, "mtu_payload" to maxFragmentSize)
        send(Frame.Hello(PROTOCOL_VERSION, node.self, myNonce, CAPABILITIES))
    }

    fun onFragment(channel: Channel, fragment: ByteArray) {
        if (state == LinkState.CLOSED) return
        stats.bytesReceived += fragment.size
        when (val r = reassemblers.getValue(channel).accept(fragment)) {
            is ReassemblyResult.Complete -> handleFrame(r.data)
            is ReassemblyResult.Pending -> {}
            is ReassemblyResult.Rejected -> {
                stats.fragmentsRejected++
                log.event("fragment_rejected", "channel" to channel, "reason" to r.reason)
            }
        }
    }

    private fun handleFrame(data: ByteArray) {
        val frame = try { Frame.decode(data) } catch (e: DecodeException) {
            log.event("frame_invalid", "reason" to e.message); close(CloseReason.PROTOCOL_ERROR); return
        }
        // Vóór authenticatie worden alleen handshake-frames geaccepteerd.
        if (!peerAuthed && frame !is Frame.Hello && frame !is Frame.Auth && frame !is Frame.Close) {
            log.event("frame_before_auth", "type" to frame.type); close(CloseReason.AUTH_FAILED); return
        }
        when (frame) {
            is Frame.Hello -> onHello(frame)
            is Frame.Auth -> onAuth(frame)
            is Frame.Inventory -> { peerFilter = frame.filter; log.event("inventory_received", "peer" to peerId, "bloom_bytes" to frame.filter.sizeBytes); if (peerKeysOk) startSync() }
            is Frame.BundleTransfer -> onBundle(frame)
            is Frame.BundleAck -> onAck(frame)
            is Frame.Keys -> onKeys(frame)
            is Frame.Done -> { peerDone = true; checkComplete() }
            is Frame.Close -> { log.event("remote_close", "reason" to CloseReason.of(frame.reason)); finish(CloseReason.REMOTE_CLOSED) }
        }
    }

    private fun onKeys(k: Frame.Keys) {
        val peer = peerId ?: return
        // Het eerste record moet bij de geauthenticeerde peer horen; anders klopt er iets niet.
        val own = k.records.first()
        val theirNonce = peerHello?.nonce ?: return
        if (own.nodeId != peer || !own.isValid(node.crypto) ||
            !node.crypto.verify(own.signPublic, possessionMessage(peer, theirNonce, myNonce), k.proof)) {
            log.event("keys_proof_failed", "peer" to peer); close(CloseReason.AUTH_FAILED); return
        }
        if (peerKeysOk) return
        peerKeysOk = true
        val added = node.learnKeys(k.records, directPeer = peer)
        log.event("keys_received", "peer" to peer, "records" to k.records.size, "new" to added)
        // Pas bundels uitwisselen als de peer heeft bewezen wie hij is (KEYS) én zijn inventaris stuurde.
        if (peerFilter != null) startSync()
    }

    private fun possessionMessage(signer: NodeId, signerNonce: ByteArray, otherNonce: ByteArray) =
        POP_LABEL + signer.bytes + signerNonce + otherNonce

    private fun authMac(fromId: NodeId, toId: NodeId, fromNonce: ByteArray, toNonce: ByteArray): ByteArray {
        val msg = ByteWriter().bytes(AUTH_LABEL).bytes(fromId.bytes).bytes(toId.bytes).bytes(fromNonce).bytes(toNonce).toByteArray()
        return PlatformCrypto.hmacSha256(networkKey, msg).copyOfRange(0, Frame.MAC_SIZE)
    }

    private fun onHello(h: Frame.Hello) {
        if (peerHello != null) { close(CloseReason.PROTOCOL_ERROR); return }
        if (h.protocolVersion != PROTOCOL_VERSION) { log.event("version_mismatch", "peer_version" to h.protocolVersion); close(CloseReason.VERSION_MISMATCH); return }
        if (h.nodeId == node.self) { close(CloseReason.SELF_CONNECTION); return }
        peerHello = h
        peerId = h.nodeId
        myAuthSent = true
        send(Frame.Auth(authMac(node.self, h.nodeId, myNonce, h.nonce)))
    }

    private fun onAuth(a: Frame.Auth) {
        val h = peerHello ?: run { close(CloseReason.PROTOCOL_ERROR); return }
        val expected = authMac(h.nodeId, node.self, h.nonce, myNonce)
        if (!constantTimeEquals(expected, a.mac)) {
            log.event("auth_failed", "peer" to h.nodeId); close(CloseReason.AUTH_FAILED); return
        }
        peerAuthed = true
        stats.authenticatedAtMs = clock.nowMillis()
        if (!registry.register(h.nodeId, this)) {
            log.event("duplicate_session", "peer" to h.nodeId); close(CloseReason.DUPLICATE_SESSION); return
        }
        state = LinkState.SYNCING
        log.event("link_authenticated", "peer" to h.nodeId, "ms" to (stats.authenticatedAtMs!! - stats.startedAtMs))
        val seed = PlatformCrypto.randomBytes(4).let { (it[0].toInt() shl 24) or ((it[1].toInt() and 0xFF) shl 16) or ((it[2].toInt() and 0xFF) shl 8) or (it[3].toInt() and 0xFF) }
        send(Frame.Keys(node.keyRecordsToShare().take(Frame.MAX_KEY_RECORDS), node.crypto.sign(node.identity.signPrivate, possessionMessage(node.self, myNonce, h.nonce))))
        send(Frame.Inventory(node.inventory(seed)))
    }

    private fun startSync() {
        val peer = peerId ?: return
        queue = ArrayDeque(node.offerFor(peer, peerFilter))
        log.event("sync_start", "peer" to peer, "offer" to queue.size)
        pump()
    }

    /** Nieuw bericht aangemaakt tijdens een lopende sessie: opnieuw aanbieden. */
    fun refreshOffer() {
        val peer = peerId ?: return
        if (peerFilter == null || !peerKeysOk || (state != LinkState.SYNCING && state != LinkState.IDLE)) return
        val known = queue.map { it.id }.toSet() + inFlight
        val extra = node.offerFor(peer, peerFilter).filter { it.id !in known && it.id !in peerHas }
        if (extra.isEmpty()) return
        extra.forEach { queue.addLast(it) }
        sentDone = false
        state = LinkState.SYNCING
        pump()
    }

    private fun pump() {
        while (inFlight.size < window && queue.isNotEmpty()) {
            val sb = queue.removeFirst()
            if (sb.id in peerHas || node.queue().none { it.id == sb.id }) continue
            inFlight += sb.id
            stats.bundlesSent++
            send(Frame.BundleTransfer(sb.hopCount + 1, sb.id, sb.encoded))
        }
        if (queue.isEmpty() && inFlight.isEmpty() && !sentDone && peerFilter != null) {
            sentDone = true
            send(Frame.Done(stats.bundlesSent))
            checkComplete()
        }
    }

    private fun onBundle(f: Frame.BundleTransfer) {
        val peer = peerId ?: return
        if (stats.firstBundleAtMs == null) stats.firstBundleAtMs = clock.nowMillis()
        stats.bundlesReceived++
        val result = try {
            val actualId = Bundle.idOf(f.bundleBytes)
            when {
                actualId != f.id -> { log.event("bundle_integrity_failed", "claimed" to f.id.short()); AcceptResult.INVALID }
                acceptedThisSession >= maxAcceptPerSession -> AcceptResult.RATE_LIMITED
                else -> node.accept(Bundle.decode(f.bundleBytes), f.bundleBytes, f.hopCount, peer).also { if (it.stored) acceptedThisSession++ }
            }
        } catch (e: DecodeException) {
            log.event("bundle_decode_failed", "reason" to e.message); AcceptResult.INVALID
        } catch (e: IllegalArgumentException) {
            log.event("bundle_decode_failed", "reason" to e.message); AcceptResult.INVALID
        }
        peerHas += f.id
        send(Frame.BundleAck(f.id, result))
        // Een ontvangen bericht kan een ontvangstbevestiging opleveren: die direct meegeven.
        if (result == AcceptResult.ACCEPTED_FOR_ME) refreshOffer()
    }

    private fun onAck(a: Frame.BundleAck) {
        val peer = peerId ?: return
        if (!inFlight.remove(a.id)) return
        peerHas += a.id
        node.onHandedOver(a.id, peer, a.result)
        pump()
    }

    private fun checkComplete() {
        if (isComplete && stats.syncCompleteAtMs == null) {
            stats.syncCompleteAtMs = clock.nowMillis()
            state = LinkState.IDLE
            log.event("sync_complete", "peer" to peerId, "sent" to stats.bundlesSent, "received" to stats.bundlesReceived,
                "ms" to (stats.syncCompleteAtMs!! - stats.startedAtMs))
            onSyncComplete?.invoke()
        }
    }

    private fun send(frame: Frame) {
        if (state == LinkState.CLOSED) return
        val bytes = frame.encode()
        val id = nextTransferId; nextTransferId = (nextTransferId + 1) and 0xFFFF
        for (frag in Fragmenter.split(id, bytes, maxFragmentSize)) {
            stats.bytesSent += frag.size
            transmit(frame.channel, frag)
        }
    }

    fun close(reason: CloseReason) {
        if (state == LinkState.CLOSED) return
        if (reason != CloseReason.TRANSPORT_LOST && reason != CloseReason.REMOTE_CLOSED) send(Frame.Close(reason.code))
        finish(reason)
    }

    private fun finish(reason: CloseReason) {
        if (state == LinkState.CLOSED) return
        state = LinkState.CLOSED
        peerId?.let { registry.unregister(it, this) }
        log.event("link_closed", "peer" to peerId, "reason" to reason, "sent" to stats.bundlesSent, "received" to stats.bundlesReceived)
        onClosed?.invoke(reason)
    }

    companion object {
        /** Is dit het eerste fragment van een HELLO (begin van een nieuwe sessie)? */
        fun isHelloFragment(channel: Channel, fragment: ByteArray): Boolean =
            channel == Channel.HANDSHAKE && fragment.size > Fragmenter.HEADER_SIZE &&
                fragment[2].toInt() == 0 && fragment[3].toInt() == 0 &&           // eerste fragment van de overdracht
                (fragment[Fragmenter.HEADER_SIZE].toInt() and 0xFF) == Frame.T_HELLO

        /**
         * Moet de peripheral-kant voor dit fragment een nieuwe sessie starten? Ja als er nog geen (open) sessie is,
         * of als de huidige sessie al een HELLO had: de central is dan opnieuw verbonden over dezelfde Bluetooth-
         * verbinding zonder dat het besturingssysteem een nieuwe aanmelding meldde (gezien op twee iPhones, 10-12-2026).
         */
        fun needsNewSession(current: PeerLink?, channel: Channel, fragment: ByteArray): Boolean =
            isHelloFragment(channel, fragment) && (current == null || current.state == LinkState.CLOSED || current.hasPeerHello)

        /** v2 (M3): versleutelde bundels v2 + KEYS-frame. Toestellen met v1 weigeren elkaar (VERSION_MISMATCH). */
        const val PROTOCOL_VERSION = 2
        const val CAPABILITIES = 0x01 // bit0: BLE
        private val AUTH_LABEL = "FORDOS-AUTH-v1".encodeToByteArray()
        private val POP_LABEL = "FORDOS-POP-v1".encodeToByteArray()
    }
}
