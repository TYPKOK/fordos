package nl.fordos.core

/**
 * End-to-end-cryptografie (M3). Bewust een smalle interface: alle primitieven komen uit gevestigde
 * bibliotheken (BouncyCastle op JVM/Android, Apple CryptoKit op iOS). Hier wordt niets zelf uitgevonden;
 * deze code combineert alleen standaardbouwstenen volgens SECURITY_MODEL.md §3–5.
 *
 * Suite: Ed25519 (handtekeningen), HPKE RFC 9180 base mode DHKEM(X25519, HKDF-SHA256) / HKDF-SHA256 / ChaCha20-Poly1305.
 * Sleutels zijn ruwe 32-byte waarden (Ed25519-seed resp. X25519-scalar), zoals CryptoKit `rawRepresentation`.
 */
interface E2eCrypto {
    fun newSigningKey(): ByteArray
    fun signingPublic(privateKey: ByteArray): ByteArray
    fun newAgreementKey(): ByteArray
    fun agreementPublic(privateKey: ByteArray): ByteArray
    fun sign(privateKey: ByteArray, message: ByteArray): ByteArray
    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
    /** HPKE single-shot seal. Resultaat: encapsulated key (32 B) ‖ ciphertext. */
    fun hpkeSeal(recipientPublic: ByteArray, info: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray
    /** HPKE single-shot open; null als de ontsleuteling of authenticatie mislukt. */
    fun hpkeOpen(recipientPrivate: ByteArray, info: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray?

    companion object {
        const val KEY_SIZE = 32
        const val SIGNATURE_SIZE = 64
        const val ENC_SIZE = 32
        const val TAG_SIZE = 16
    }
}

/** NodeId = eerste 8 bytes SHA-256 van de Ed25519-publieke sleutel: zelfcertificerend. */
fun nodeIdOf(signPublic: ByteArray) = NodeId(PlatformCrypto.sha256(signPublic).copyOfRange(0, NodeId.SIZE))

/** Eigen sleutelpaar van dit toestel. Wordt door de platformlaag veilig opgeslagen (iOS Keychain). */
class Identity(val signPrivate: ByteArray, val signPublic: ByteArray, val encPrivate: ByteArray, val encPublic: ByteArray) {
    val nodeId = nodeIdOf(signPublic)

    fun keyRecord(crypto: E2eCrypto) = KeyRecord(signPublic, encPublic, crypto.sign(signPrivate, KeyRecord.signedPart(encPublic)))

    fun encode(): ByteArray = ByteWriter(1 + 2 * E2eCrypto.KEY_SIZE).u8(VERSION).bytes(signPrivate).bytes(encPrivate).toByteArray()

    companion object {
        const val VERSION = 1
        fun generate(crypto: E2eCrypto): Identity {
            val s = crypto.newSigningKey(); val e = crypto.newAgreementKey()
            return Identity(s, crypto.signingPublic(s), e, crypto.agreementPublic(e))
        }
        fun decode(data: ByteArray, crypto: E2eCrypto): Identity {
            val r = ByteReader(data)
            if (r.u8() != VERSION) throw DecodeException("Onbekende identiteitsversie")
            val s = r.bytes(E2eCrypto.KEY_SIZE); val e = r.bytes(E2eCrypto.KEY_SIZE)
            r.expectEnd()
            return Identity(s, crypto.signingPublic(s), e, crypto.agreementPublic(e))
        }
    }
}

/**
 * Publieke sleutels van een toestel, ondertekend met zijn eigen Ed25519-sleutel. Zelfcertificerend:
 * de NodeId volgt uit de ondertekeningssleutel, dus records mogen via andere toestellen worden doorgegeven.
 */
class KeyRecord(val signPublic: ByteArray, val encPublic: ByteArray, val signature: ByteArray) {
    init {
        require(signPublic.size == E2eCrypto.KEY_SIZE && encPublic.size == E2eCrypto.KEY_SIZE && signature.size == E2eCrypto.SIGNATURE_SIZE)
    }
    val nodeId by lazy { nodeIdOf(signPublic) }
    fun isValid(crypto: E2eCrypto) = crypto.verify(signPublic, signedPart(encPublic), signature)
    fun sameKeys(o: KeyRecord) = signPublic.contentEquals(o.signPublic) && encPublic.contentEquals(o.encPublic)
    fun write(w: ByteWriter): ByteWriter = w.bytes(signPublic).bytes(encPublic).bytes(signature)

    /** Korte vingerafdruk voor weergave/handmatige controle (later QR, SECURITY_MODEL §7). */
    fun fingerprint(): String = PlatformCrypto.sha256(signPublic + encPublic).copyOfRange(0, 8).toHex()

    companion object {
        const val SIZE = 2 * E2eCrypto.KEY_SIZE + E2eCrypto.SIGNATURE_SIZE
        private val LABEL = "FORDOS-KEYS-v1".encodeToByteArray()
        fun signedPart(encPublic: ByteArray) = LABEL + encPublic
        fun read(r: ByteReader) = KeyRecord(r.bytes(E2eCrypto.KEY_SIZE), r.bytes(E2eCrypto.KEY_SIZE), r.bytes(E2eCrypto.SIGNATURE_SIZE))
    }
}

/** Contact in het sleutelboek. [direct]: zelf ontmoet (anders: via een ander toestel doorgegeven). */
class Contact(val keys: KeyRecord, var direct: Boolean, val firstSeenMs: Long, var lastSeenMs: Long) {
    val nodeId get() = keys.nodeId
}

/**
 * Inhoud van een versleuteld bericht (alleen zichtbaar voor de ontvanger):
 * sleutels afzender (KeyRecord) ‖ r (16 B) ‖ Ed25519-handtekening ‖ tekst.
 * Handtekening over: label ‖ kop (AAD) ‖ r ‖ tekst — bindt bestemming, tijden en H(r) aan de afzender.
 */
object MessageSeal {
    val HPKE_INFO = "FORDOS-HPKE-v2".encodeToByteArray()
    private val SIG_LABEL = "FORDOS-MSG-v2".encodeToByteArray()
    const val R_SIZE = 16
    const val OVERHEAD = E2eCrypto.ENC_SIZE + E2eCrypto.TAG_SIZE + KeyRecord.SIZE + R_SIZE + E2eCrypto.SIGNATURE_SIZE

    fun commitment(r: ByteArray) = PlatformCrypto.sha256(r).copyOfRange(0, Bundle.COMMIT_SIZE)

    fun seal(crypto: E2eCrypto, me: Identity, recipient: KeyRecord, aad: ByteArray, r: ByteArray, text: ByteArray): ByteArray {
        val sig = crypto.sign(me.signPrivate, SIG_LABEL + aad + r + text)
        val inner = me.keyRecord(crypto).write(ByteWriter(KeyRecord.SIZE + R_SIZE + sig.size + text.size)).bytes(r).bytes(sig).bytes(text).toByteArray()
        return crypto.hpkeSeal(recipient.encPublic, HPKE_INFO, aad, inner)
    }

    class Opened(val sender: KeyRecord, val r: ByteArray, val text: ByteArray)

    /** Null als ontsleutelen, handtekening of afzendersleutels niet kloppen. */
    fun open(crypto: E2eCrypto, me: Identity, aad: ByteArray, sealed: ByteArray): Opened? {
        val inner = crypto.hpkeOpen(me.encPrivate, HPKE_INFO, aad, sealed) ?: return null
        return try {
            val rd = ByteReader(inner)
            val sender = KeyRecord.read(rd)
            val r = rd.bytes(R_SIZE)
            val sig = rd.bytes(E2eCrypto.SIGNATURE_SIZE)
            val text = rd.rest()
            if (!sender.isValid(crypto)) return null
            if (!crypto.verify(sender.signPublic, SIG_LABEL + aad + r + text, sig)) return null
            Opened(sender, r, text)
        } catch (e: DecodeException) { null }
    }
}
