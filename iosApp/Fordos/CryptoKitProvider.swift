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

    func signingPublic(privateKey: Data) -> Data? {
        try? Curve25519.Signing.PrivateKey(rawRepresentation: privateKey).publicKey.rawRepresentation
    }

    func generateAgreementKey() -> Data { Curve25519.KeyAgreement.PrivateKey().rawRepresentation }

    func agreementPublic(privateKey: Data) -> Data? {
        try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: privateKey).publicKey.rawRepresentation
    }

    func sign(privateKey: Data, message: Data) -> Data? {
        try? Curve25519.Signing.PrivateKey(rawRepresentation: privateKey).signature(for: message)
    }

    func verify(publicKey: Data, message: Data, signature: Data) -> Bool {
        guard let pk = try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey) else { return false }
        return pk.isValidSignature(signature, for: message)
    }

    func hpkeSeal(recipientPublic: Data, info: Data, aad: Data, plaintext: Data) -> Data? {
        guard let pk = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: recipientPublic),
              var sender = try? HPKE.Sender(recipientKey: pk, ciphersuite: suite, info: info),
              let ct = try? sender.seal(plaintext, authenticating: aad) else { return nil }
        return sender.encapsulatedKey + ct
    }

    func hpkeOpen(recipientPrivate: Data, info: Data, aad: Data, sealed: Data) -> Data? {
        guard sealed.count >= 48, let sk = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: recipientPrivate) else { return nil }
        guard var r = try? HPKE.Recipient(privateKey: sk, ciphersuite: suite, info: info, encapsulatedKey: Data(sealed.prefix(32))) else { return nil }
        return try? r.open(Data(sealed.dropFirst(32)), authenticating: aad)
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
