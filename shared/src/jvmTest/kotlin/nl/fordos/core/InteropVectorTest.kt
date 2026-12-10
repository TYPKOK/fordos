package nl.fordos.core

import java.io.File
import kotlin.test.*

/**
 * Vector voor samenwerking BouncyCastle (Android) ↔ CryptoKit (iOS): een echt versleuteld FORDOS-bericht,
 * gemaakt met BouncyCastle. scripts/crypto-interop.swift opent het in CI met CryptoKit (macOS).
 * Alleen testsleutels — nooit voor echte gegevens gebruiken.
 *
 * Opnieuw maken (bij een formaatwijziging): FORDOS_WRITE_VECTORS=1 ./gradlew :shared:jvmTest --tests '*InteropVectorTest*'
 */
class InteropVectorTest {
    private val file = File(System.getProperty("user.dir")).let { d -> listOf(d, d.parentFile).map { File(it, "testdata/crypto-interop.json") }.first { it.parentFile.exists() } }
    private val c = BcCrypto()

    private fun field(json: String, name: String) = Regex("\"$name\"\\s*:\\s*\"([0-9a-f]*)\"").find(json)!!.groupValues[1]

    @Test fun vector() {
        if (System.getenv("FORDOS_WRITE_VECTORS") == "1") {
            val clock = TestClock()
            val sender = MeshNode(Identity.generate(c), c, MeshConfig(), clock)
            val recipient = Identity.generate(c)
            sender.learnKeys(listOf(recipient.keyRecord(c)), null)
            val b = sender.createMessage(recipient.nodeId, "Interop-test FORDOS (fictief)".encodeToByteArray())
            file.writeText("""
                {
                  "comment": "Alleen testsleutels. Gemaakt met BouncyCastle; gecontroleerd met CryptoKit door scripts/crypto-interop.swift.",
                  "recipient_sign_private": "${recipient.signPrivate.toHex()}",
                  "recipient_enc_private": "${recipient.encPrivate.toHex()}",
                  "recipient_node_id": "${recipient.nodeId}",
                  "sender_node_id": "${sender.self}",
                  "bundle": "${b.encode().toHex()}",
                  "expected_text_hex": "${"Interop-test FORDOS (fictief)".encodeToByteArray().toHex()}"
                }
            """.trimIndent() + "\n")
        }
        val json = file.readText()
        val me = Identity.decode(byteArrayOf(Identity.VERSION.toByte()) + hexToBytes(field(json, "recipient_sign_private")) + hexToBytes(field(json, "recipient_enc_private")), c)
        assertEquals(field(json, "recipient_node_id"), me.nodeId.toString())
        val bundle = Bundle.decode(hexToBytes(field(json, "bundle")))
        val opened = MessageSeal.open(c, me, bundle.aad(), bundle.payload)
        assertNotNull(opened)
        assertContentEquals(hexToBytes(field(json, "expected_text_hex")), opened.text)
        assertEquals(field(json, "sender_node_id"), opened.sender.nodeId.toString())
        assertContentEquals(MessageSeal.commitment(opened.r), bundle.receiptCommit)
    }
}
