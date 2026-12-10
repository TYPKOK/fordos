import Foundation
import CryptoKit
import Security
import FordosCore

/// Levert de cryptografie aan de gedeelde kern via Apple CryptoKit (geen eigen cryptografie).
/// Suite: Ed25519 + HPKE (RFC 9180) DHKEM(X25519, HKDF-SHA256) / HKDF-SHA256 / ChaCha20-Poly1305.
/// Samenwerking met BouncyCastle (Android) wordt in CI gecontroleerd met scripts/crypto-interop.swift.
final class CryptoKitProvider: NSObject, IosCrypto {
    private let suite = HPKE.Ciphersuite.Curve25519_SHA256_ChachaPoly

    func generateSigningKey() -> Data { Curve25519.Signing.PrivateKey().rawRepresentation }

    func signingPublic(seed: Data) -> Data? {
        try? Curve25519.Signing.PrivateKey(rawRepresentation: seed).publicKey.rawRepresentation
    }

    func generateAgreementKey() -> Data { Curve25519.KeyAgreement.PrivateKey().rawRepresentation }

    func agreementPublic(secret: Data) -> Data? {
        try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: secret).publicKey.rawRepresentation
    }

    func sign(seed: Data, data: Data) -> Data? {
        try? Curve25519.Signing.PrivateKey(rawRepresentation: seed).signature(for: data)
    }

    func verify(key: Data, data: Data, sig: Data) -> Bool {
        guard let pk = try? Curve25519.Signing.PublicKey(rawRepresentation: key) else { return false }
        return pk.isValidSignature(sig, for: data)
    }

    func hpkeSeal(recipient: Data, info: Data, aad: Data, plain: Data) -> Data? {
        guard let pk = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: recipient),
              var sender = try? HPKE.Sender(recipientKey: pk, ciphersuite: suite, info: info),
              let ct = try? sender.seal(plain, authenticating: aad) else { return nil }
        return sender.encapsulatedKey + ct
    }

    func hpkeOpen(secret: Data, info: Data, aad: Data, box: Data) -> Data? {
        guard box.count >= 48, let sk = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: secret) else { return nil }
        guard var r = try? HPKE.Recipient(privateKey: sk, ciphersuite: suite, info: info, encapsulatedKey: Data(box.prefix(32))) else { return nil }
        return try? r.open(Data(box.dropFirst(32)), authenticating: aad)
    }
}

/// Bewaart de geheime sleutels van dit toestel in de Keychain: alleen op dit toestel, na de eerste ontgrendeling.
/// Niet in back-ups of iCloud (…ThisDeviceOnly).
enum IdentityStore {
    private static let base: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "nl.fordos.poc.identity",
        kSecAttrAccount as String: "identity-v1",
    ]

    static func load() -> Data? {
        var q = base
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: AnyObject?
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }

    @discardableResult
    static func save(_ data: Data) -> Bool {
        SecItemDelete(base as CFDictionary)
        var q = base
        q[kSecValueData as String] = data
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(q as CFDictionary, nil) == errSecSuccess
    }
}
