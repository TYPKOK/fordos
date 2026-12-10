package nl.fordos.core

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

/** E2eCrypto via BouncyCastle (JVM en Android). Getest tegen de testvectoren van RFC 9180 en RFC 8032. */
class BcCrypto : E2eCrypto {
    private val random = SecureRandom()
    private fun hpke() = HPKE(HPKE.mode_base, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)

    override fun newSigningKey() = ByteArray(32).also { random.nextBytes(it) }
    override fun signingPublic(privateKey: ByteArray): ByteArray = Ed25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded
    override fun newAgreementKey() = ByteArray(32).also { random.nextBytes(it) }
    override fun agreementPublic(privateKey: ByteArray): ByteArray = X25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded

    override fun sign(privateKey: ByteArray, message: ByteArray): ByteArray =
        Ed25519Signer().apply { init(true, Ed25519PrivateKeyParameters(privateKey, 0)); update(message, 0, message.size) }.generateSignature()

    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
        if (publicKey.size != 32 || signature.size != 64) false
        else Ed25519Signer().apply { init(false, Ed25519PublicKeyParameters(publicKey, 0)); update(message, 0, message.size) }.verifySignature(signature)
    } catch (e: IllegalArgumentException) { false }

    override fun hpkeSeal(recipientPublic: ByteArray, info: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        val h = hpke()
        val out = h.seal(h.deserializePublicKey(recipientPublic), info, aad, plaintext, null, null, null)
        return out[1] + out[0] // enc ‖ ct
    }

    override fun hpkeOpen(recipientPrivate: ByteArray, info: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < E2eCrypto.ENC_SIZE + E2eCrypto.TAG_SIZE) return null
        val h = hpke()
        return try {
            val kp = h.deserializePrivateKey(recipientPrivate, agreementPublic(recipientPrivate))
            h.open(sealed.copyOfRange(0, E2eCrypto.ENC_SIZE), kp, info, aad, sealed.copyOfRange(E2eCrypto.ENC_SIZE, sealed.size), null, null, null)
        } catch (e: InvalidCipherTextException) { null } catch (e: IllegalArgumentException) { null }
    }
}
