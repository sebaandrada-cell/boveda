// Crypto.swift — Cripto de cliente E2EE (CryptoKit). Implementa docs/E2EE-SPEC.md, igual que Android y la referencia en Node.
//   - Par de claves X25519; la privada se guarda en el llavero y nunca sale del teléfono sin envolver.
//   - Sealed-box para repartir la clave del grupo (DEK):  E(32) | iv(12) | tag(16) | ct
//   - Foto, miniatura y eslabón de la cadena de claves:   iv(12) | tag(16) | ct

import Foundation
import CryptoKit

extension SymmetricKey {
    var data: Data { withUnsafeBytes { Data($0) } }
}

enum E2EE {
    enum Failure: Error { case badFormat }

    private static let sealInfo = Data("AppParejas-seal-v1".utf8)
    private static let recoverySalt = Data("AppParejas-recovery-v1".utf8)
    private static let zeroNonce = Data(count: 12)   // seguro en el sello: cada clave derivada se usa una vez

    // MARK: Par de claves del usuario
    /// La clave privada del usuario. La crea la primera vez. Si el llavero no se puede leer ahora (teléfono bloqueado)
    /// lanza: crear otra en ese caso dejaría sin abrir los grupos.
    static func myPrivateKey() throws -> Curve25519.KeyAgreement.PrivateKey {
        if let raw = try Keychain.read(.privateKey) {
            guard let data = Data(base64Encoded: raw) else { throw Failure.badFormat }
            return try .init(rawRepresentation: data)
        }
        let key = Curve25519.KeyAgreement.PrivateKey()
        try Keychain.write(key.rawRepresentation.base64EncodedString(), .privateKey)
        return key
    }
    static func myPublicKeyB64() throws -> String { try myPrivateKey().publicKey.rawRepresentation.base64EncodedString() }

    static func newDEK() -> SymmetricKey { SymmetricKey(size: .bits256) }

    // MARK: Sealed-box
    /// Sella `dek` para la clave pública del destinatario (Base64 de 32 bytes crudos).
    static func seal(dek: SymmetricKey, toPublicKeyB64 pub: String) throws -> String {
        guard let raw = Data(base64Encoded: pub) else { throw Failure.badFormat }
        let recipient = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: raw)
        let eph = Curve25519.KeyAgreement.PrivateKey(), e = eph.publicKey.rawRepresentation
        let shared = try eph.sharedSecretFromKeyAgreement(with: recipient)
        // Una clave pública de orden bajo da un secreto todo ceros, que cualquiera puede calcular.
        guard shared.withUnsafeBytes({ $0.contains { $0 != 0 } }) else { throw Failure.badFormat }
        let key = shared.hkdfDerivedSymmetricKey(using: SHA256.self, salt: e + raw, sharedInfo: sealInfo, outputByteCount: 32)
        let box = try AES.GCM.seal(dek.data, using: key, nonce: .init(data: zeroNonce))
        return (e + zeroNonce + box.tag + box.ciphertext).base64EncodedString()
    }

    /// Abre una clave de grupo sellada para mí.
    static func open(sealedB64: String) throws -> SymmetricKey {
        guard let buf = Data(base64Encoded: sealedB64), buf.count > 60 else { throw Failure.badFormat }
        let e = buf.subdata(in: 0..<32), mine = try myPrivateKey()
        let key = try mine.sharedSecretFromKeyAgreement(with: .init(rawRepresentation: e))
            .hkdfDerivedSymmetricKey(using: SHA256.self, salt: e + mine.publicKey.rawRepresentation, sharedInfo: sealInfo, outputByteCount: 32)
        let box = try AES.GCM.SealedBox(nonce: .init(data: zeroNonce), ciphertext: buf.subdata(in: 60..<buf.count), tag: buf.subdata(in: 44..<60))
        return SymmetricKey(data: try AES.GCM.open(box, using: key))
    }

    // MARK: Foto
    /// Salida: iv(12) | tag(16) | ct.
    static func encryptPhoto(_ data: Data, dek: SymmetricKey) throws -> Data {
        let box = try AES.GCM.seal(data, using: dek)       // iv aleatorio de 12 bytes
        return Data(box.nonce) + box.tag + box.ciphertext
    }
    static func decryptPhoto(_ blob: Data, dek: SymmetricKey) throws -> Data {
        guard blob.count >= 28 else { throw Failure.badFormat }
        let b = Data(blob)                                  // índices desde 0 aunque llegue un trozo de otro Data
        let box = try AES.GCM.SealedBox(nonce: .init(data: b[0..<12]), ciphertext: b[28...], tag: b[12..<28])
        return try AES.GCM.open(box, using: dek)
    }

    // MARK: Cadena de claves: la anterior, cifrada con la nueva (mismo formato que una foto)
    static func wrapPrevKey(_ prev: SymmetricKey, with new: SymmetricKey) throws -> String {
        try encryptPhoto(prev.data, dek: new).base64EncodedString()
    }
    static func unwrapPrevKey(_ wrapped: String, with key: SymmetricKey) throws -> SymmetricKey {
        guard let blob = Data(base64Encoded: wrapped) else { throw Failure.badFormat }
        let plain = try decryptPhoto(blob, dek: key)
        guard plain.count == 32 else { throw Failure.badFormat }
        return SymmetricKey(data: plain)
    }

    // MARK: Recuperación (clave privada envuelta con el código)
    /// 16 bytes aleatorios. Se enseñan con `recoveryText`.
    static func newRecoverySecret() -> Data { SymmetricKey(size: .bits128).data }

    /// 26 caracteres Crockford en grupos de cuatro.
    static func recoveryText(_ secret: Data) -> String { Crockford.encode(secret).chunks(4).joined(separator: "-") }

    /// Acepta el código (con o sin guiones, en minúsculas) y el Base64 de las primeras versiones. nil si no es ninguno.
    static func recoverySecret(from text: String) -> Data? {
        let norm = Crockford.normalize(text)
        if norm.count == 26 { return Crockford.decode(norm, size: 16) }
        var old = text.filter { !$0.isWhitespace }
        while old.hasSuffix("=") { old.removeLast() }
        guard old.count == 22, let secret = Data(base64Encoded: old + "=="), secret.count == 16 else { return nil }
        return secret
    }

    private static func recoveryKey(_ secret: Data) -> SymmetricKey {
        HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: secret), salt: recoverySalt, info: Data(), outputByteCount: 32)
    }
    /// Envuelve la clave privada con el código → Base64 (iv | tag | ct).
    static func wrapPrivateKey(with secret: Data) throws -> String {
        try encryptPhoto(myPrivateKey().rawRepresentation, dek: recoveryKey(secret)).base64EncodedString()
    }
    private static func unwrapPrivateKey(_ wrapped: String, secret: Data) throws -> Curve25519.KeyAgreement.PrivateKey {
        guard let blob = Data(base64Encoded: wrapped) else { throw Failure.badFormat }
        return try .init(rawRepresentation: decryptPhoto(blob, dek: recoveryKey(secret)))   // lanza si el código no es el suyo
    }
    static func opensRecovery(_ wrapped: String, secret: Data) -> Bool { (try? unwrapPrivateKey(wrapped, secret: secret)) != nil }

    /// Recupera la clave privada con el código y la guarda en el llavero.
    static func restorePrivateKey(wrappedB64: String, secret: Data) throws {
        try Keychain.write(unwrapPrivateKey(wrappedB64, secret: secret).rawRepresentation.base64EncodedString(), .privateKey)
    }
}
