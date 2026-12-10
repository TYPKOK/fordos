package nl.fordos.core

import kotlin.test.*

/** Officiële testvectoren: bewijst dat de bibliotheek de standaard volgt (en dus samenwerkt met CryptoKit). */
class CryptoVectorTest {
    private val c = BcCrypto()

    // RFC 9180, bijlage A.2.1 — DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, ChaCha20Poly1305, base mode, volgnummer 0.
    @Test fun hpkeRfc9180VectorA21() {
        val skR = hexToBytes("8057991eef8f1f1af18f4a9491d16a1ce333f695d4db8e38da75975c4478e0fb")
        assertContentEquals(hexToBytes("4310ee97d88cc1f088a5576c77ab0cf5c3ac797f3d95139c6c84b5429c59662a"), c.agreementPublic(skR))
        val enc = hexToBytes("1afa08d3dec047a643885163f1180476fa7ddb54c6a8029ea33f95796bf2ac4a")
        val info = hexToBytes("4f6465206f6e2061204772656369616e2055726e")
        val aad = hexToBytes("436f756e742d30")
        val ct = hexToBytes("1c5250d8034ec2b784ba2cfd69dbdb8af406cfe3ff938e131f0def8c8b60b4db21993c62ce81883d2dd1b51a28")
        val pt = c.hpkeOpen(skR, info, aad, enc + ct)
        assertNotNull(pt)
        assertEquals("Beauty is truth, truth beauty", pt.decodeToString())
        // Gewijzigde AAD of ciphertext moet falen.
        assertNull(c.hpkeOpen(skR, info, hexToBytes("436f756e742d31"), enc + ct))
        assertNull(c.hpkeOpen(skR, info, aad, enc + ct.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }))
    }

    // RFC 8032 §7.1, TEST 1.
    @Test fun ed25519Rfc8032Test1() {
        val sk = hexToBytes("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        val pk = hexToBytes("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val sig = hexToBytes("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
        assertContentEquals(pk, c.signingPublic(sk))
        assertContentEquals(sig, c.sign(sk, ByteArray(0)))
        assertTrue(c.verify(pk, ByteArray(0), sig))
        assertFalse(c.verify(pk, byteArrayOf(1), sig))
    }

    @Test fun sealOpenRoundTrip() {
        val sk = c.newAgreementKey(); val pk = c.agreementPublic(sk)
        val sealed = c.hpkeSeal(pk, "i".encodeToByteArray(), "a".encodeToByteArray(), "geheim".encodeToByteArray())
        assertEquals("geheim", c.hpkeOpen(sk, "i".encodeToByteArray(), "a".encodeToByteArray(), sealed)?.decodeToString())
        assertNull(c.hpkeOpen(c.newAgreementKey(), "i".encodeToByteArray(), "a".encodeToByteArray(), sealed))
    }
}
