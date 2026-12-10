// Controle in CI (macOS): werkt Apple CryptoKit samen met BouncyCastle (Android/kern-tests)?
// 1. RFC 9180 A.2.1 (HPKE X25519/HKDF-SHA256/ChaCha20-Poly1305) openen met CryptoKit.
// 2. RFC 8032 TEST 1 (Ed25519) controleren met CryptoKit.
// 3. Een echt FORDOS-bericht (bundel v2), versleuteld door BouncyCastle, openen en alle handtekeningen controleren.
// Gebruik: swift scripts/crypto-interop.swift testdata/crypto-interop.json
import Foundation
import CryptoKit

func hex(_ s: String) -> Data {
    var d = Data(); var i = s.startIndex
    while i < s.endIndex { let j = s.index(i, offsetBy: 2); d.append(UInt8(s[i..<j], radix: 16)!); i = j }
    return d
}
func hexString(_ d: Data) -> String { d.map { String(format: "%02x", $0) }.joined() }
var failures = 0
func check(_ ok: Bool, _ what: String) { print((ok ? "OK   " : "FOUT ") + what); if !ok { failures += 1 } }
let suite = HPKE.Ciphersuite.Curve25519_SHA256_ChachaPoly

func hpkeOpen(sk: Curve25519.KeyAgreement.PrivateKey, info: Data, aad: Data, enc: Data, ct: Data) -> Data? {
    guard var r = try? HPKE.Recipient(privateKey: sk, ciphersuite: suite, info: info, encapsulatedKey: enc) else { return nil }
    return try? r.open(ct, authenticating: aad)
}

// 1. RFC 9180
do {
    let sk = try! Curve25519.KeyAgreement.PrivateKey(rawRepresentation: hex("8057991eef8f1f1af18f4a9491d16a1ce333f695d4db8e38da75975c4478e0fb"))
    let pt = hpkeOpen(sk: sk, info: hex("4f6465206f6e2061204772656369616e2055726e"), aad: hex("436f756e742d30"),
                      enc: hex("1afa08d3dec047a643885163f1180476fa7ddb54c6a8029ea33f95796bf2ac4a"),
                      ct: hex("1c5250d8034ec2b784ba2cfd69dbdb8af406cfe3ff938e131f0def8c8b60b4db21993c62ce81883d2dd1b51a28"))
    check(pt.map { String(decoding: $0, as: UTF8.self) } == "Beauty is truth, truth beauty", "RFC 9180 A.2.1 HPKE met CryptoKit")
}
// 2. RFC 8032
do {
    let pk = try! Curve25519.Signing.PublicKey(rawRepresentation: hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"))
    let sig = hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
    check(pk.isValidSignature(sig, for: Data()), "RFC 8032 TEST 1 Ed25519 met CryptoKit")
    let sk = try! Curve25519.Signing.PrivateKey(rawRepresentation: hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"))
    check(sk.publicKey.rawRepresentation == pk.rawRepresentation, "Ed25519 publieke sleutel uit seed (CryptoKit = RFC 8032)")
}
// 3. FORDOS-bericht van BouncyCastle
do {
    let path = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "testdata/crypto-interop.json"
    let json = try! JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: path))) as! [String: String]
    let bundle = hex(json["bundle"]!)
    let headerLen = 45 // kop zonder payloadLen (Bundle v2)
    check(bundle[0] == 2, "bundelversie 2")
    let aad = bundle.prefix(headerLen)
    let commit = bundle.subdata(in: 29..<45)
    let payloadLen = Int(bundle[headerLen]) << 8 | Int(bundle[headerLen + 1])
    let payload = bundle.subdata(in: (headerLen + 2)..<(headerLen + 2 + payloadLen))
    let encSk = try! Curve25519.KeyAgreement.PrivateKey(rawRepresentation: hex(json["recipient_enc_private"]!))
    let inner = hpkeOpen(sk: encSk, info: Data("FORDOS-HPKE-v2".utf8), aad: aad, enc: payload.prefix(32), ct: payload.dropFirst(32))
    check(inner != nil, "FORDOS-bericht (BouncyCastle) ontsleuteld met CryptoKit")
    if let inner = inner {
        let i = Data(inner)
        let signPub = i.subdata(in: 0..<32), encPub = i.subdata(in: 32..<64), keySig = i.subdata(in: 64..<128)
        let r = i.subdata(in: 128..<144), sig = i.subdata(in: 144..<208), text = i.subdata(in: 208..<i.count)
        let pk = try! Curve25519.Signing.PublicKey(rawRepresentation: signPub)
        check(pk.isValidSignature(keySig, for: Data("FORDOS-KEYS-v1".utf8) + encPub), "sleutelrecord afzender: handtekening geldig")
        check(pk.isValidSignature(sig, for: Data("FORDOS-MSG-v2".utf8) + aad + r + text), "berichthandtekening geldig")
        check(Data(SHA256.hash(data: r)).prefix(16) == commit, "H(r) klopt met de kop (bevestiging controleerbaar)")
        check(hexString(Data(SHA256.hash(data: signPub)).prefix(8)) == json["sender_node_id"], "afzender-ID volgt uit sleutel")
        check(hexString(text) == json["expected_text_hex"], "tekst klopt")
        var tampered = Data(aad); tampered[10] ^= 1
        check(hpkeOpen(sk: encSk, info: Data("FORDOS-HPKE-v2".utf8), aad: tampered, enc: payload.prefix(32), ct: payload.dropFirst(32)) == nil, "gewijzigde kop wordt geweigerd")
    }
    // Omgekeerde richting: CryptoKit versleutelt, en opent met dezelfde suite (BouncyCastle doet dit in CryptoVectorTest).
    let pkR = encSk.publicKey
    var sender = try! HPKE.Sender(recipientKey: pkR, ciphersuite: suite, info: Data("x".utf8))
    let ct = try! sender.seal(Data("terug".utf8), authenticating: Data("a".utf8))
    check(hpkeOpen(sk: encSk, info: Data("x".utf8), aad: Data("a".utf8), enc: sender.encapsulatedKey, ct: ct) == Data("terug".utf8), "CryptoKit seal/open")
}
print(failures == 0 ? "ALLES OK" : "\(failures) FOUT(EN)")
exit(failures == 0 ? 0 : 1)
