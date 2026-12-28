// Crypto.swift — Cripto de cliente E2EE (CryptoKit). Implementa el esquema de docs/E2EE-SPEC.md.
//   - Par de claves X25519 (privada guardada en Keychain, nunca sale del dispositivo).
//   - Sealed-box para repartir la DEK:  E(32) | iv(12) | tag(16) | ct
//   - Cifrado de foto con la DEK:        iv(12) | tag(16) | ct

import Foundation
import CryptoKit

enum E2EE {
    static let sealInfo = Data("AppParejas-seal-v1".utf8)

    // MARK: Par de claves del usuario (persistido en Keychain)
    /// Devuelve la clave privada del usuario, creándola la primera vez.
    static func myPrivateKey() -> Curve25519.KeyAgreement.PrivateKey {
        if let raw = Keychain.get("x25519_priv"), let data = Data(base64Encoded: raw),
           let key = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: data) {
            return key
        }
        let key = Curve25519.KeyAgreement.PrivateKey()
        Keychain.set(key.rawRepresentation.base64EncodedString(), for: "x25519_priv")
        return key
    }

    static func myPublicKeyB64() -> String {
        myPrivateKey().publicKey.rawRepresentation.base64EncodedString()
    }

    static func newDEK() -> SymmetricKey { SymmetricKey(size: .bits256) }

    // MARK: Sealed-box
    /// Sella `dek` para la clave pública del destinatario (Base64 de 32 bytes crudos).
    static func seal(dek: SymmetricKey, toPublicKeyB64 pubB64: String) throws -> String {
        let R = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: Data(base64Encoded: pubB64)!)
        let eph = Curve25519.KeyAgreement.PrivateKey()
        let shared = try eph.sharedSecretFromKeyAgreement(with: R)
        let E = eph.publicKey.rawRepresentation
        let salt = E + R.rawRepresentation
        let K = shared.hkdfDerivedSymmetricKey(using: SHA256.self, salt: salt, sharedInfo: sealInfo, outputByteCount: 32)
        let iv = try AES.GCM.Nonce(data: Data(count: 12))      // 12 bytes en cero (K es única por sello)
        let box = try AES.GCM.seal(dekData(dek), using: K, nonce: iv)
        // Formato spec: E | iv | tag | ct
        return (E + Data(count: 12) + box.tag + box.ciphertext).base64EncodedString()
    }

    /// Abre una DEK sellada para mí con mi clave privada.
    static func open(sealedB64: String) throws -> SymmetricKey {
        let buf = Data(base64Encoded: sealedB64)!
        let E = buf.subdata(in: 0..<32)
        let tag = buf.subdata(in: 44..<60)
        let ct = buf.subdata(in: 60..<buf.count)
        let priv = myPrivateKey()
        let Epub = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: E)
        let shared = try priv.sharedSecretFromKeyAgreement(with: Epub)
        let salt = E + priv.publicKey.rawRepresentation
        let K = shared.hkdfDerivedSymmetricKey(using: SHA256.self, salt: salt, sharedInfo: sealInfo, outputByteCount: 32)
        let iv = try AES.GCM.Nonce(data: Data(count: 12))
        let box = try AES.GCM.SealedBox(nonce: iv, ciphertext: ct, tag: tag)
        return SymmetricKey(data: try AES.GCM.open(box, using: K))
    }

    // MARK: Foto
    /// Cifra una foto con la DEK. Salida: iv(12) | tag(16) | ct.
    static func encryptPhoto(_ data: Data, dek: SymmetricKey) throws -> Data {
        let iv = AES.GCM.Nonce()                                // 12 bytes aleatorios
        let box = try AES.GCM.seal(data, using: dek, nonce: iv)
        return Data(iv) + box.tag + box.ciphertext
    }

    /// Descifra un blob iv(12) | tag(16) | ct con la DEK.
    static func decryptPhoto(_ blob: Data, dek: SymmetricKey) throws -> Data {
        let iv = try AES.GCM.Nonce(data: blob.subdata(in: 0..<12))
        let tag = blob.subdata(in: 12..<28)
        let ct = blob.subdata(in: 28..<blob.count)
        let box = try AES.GCM.SealedBox(nonce: iv, ciphertext: ct, tag: tag)
        return try AES.GCM.open(box, using: dek)
    }

    private static func dekData(_ key: SymmetricKey) -> Data {
        key.withUnsafeBytes { Data($0) }
    }

    // MARK: - Recuperación (clave privada envuelta con la frase)
    static let recoveryInfo = Data()
    static let recoverySalt = Data("AppParejas-recovery-v1".utf8)

    /// Genera un secreto de recuperación de 16 bytes.
    /// Se enseña con `recoveryText`.
    static func newRecoverySecret() -> Data { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) }

    private static let crockford = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")

    /// 16 bytes → 26 caracteres Crockford en grupos de cuatro. Igual que RecoveryText en Android.
    static func recoveryText(_ secret: Data) -> String {
        var out: [Character] = [], acc = 0, bits = 0
        for b in secret {
            acc = (acc << 8) | Int(b); bits += 8
            while bits >= 5 { out.append(crockford[(acc >> (bits - 5)) & 31]); bits -= 5 }
            acc &= (1 << bits) - 1
        }
        if bits > 0 { out.append(crockford[(acc << (5 - bits)) & 31]) }
        return stride(from: 0, to: out.count, by: 4).map { String(out[$0..<min($0 + 4, out.count)]) }.joined(separator: "-")
    }

    /// Acepta el código nuevo (con o sin guiones, en minúsculas) y el Base64 de antes. nil si no es ninguno.
    static func recoverySecret(from text: String) -> Data? {
        let plain = text.filter { !$0.isWhitespace }
        let norm = plain.uppercased().filter { $0 != "-" }.map { (c: Character) -> Character in
            switch c { case "O": return "0"; case "I", "L": return "1"; default: return c }
        }
        if norm.count == 26 {
            var out = Data(), acc = 0, bits = 0
            for c in norm {
                guard let v = crockford.firstIndex(of: c) else { return nil }
                acc = (acc << 5) | v; bits += 5
                if bits >= 8 { out.append(UInt8((acc >> (bits - 8)) & 0xFF)); bits -= 8; acc &= (1 << bits) - 1 }
            }
            return out.count == 16 && acc == 0 ? out : nil
        }
        var old = plain
        while old.hasSuffix("=") { old.removeLast() }
        guard old.count == 22, let secret = Data(base64Encoded: old + "=="), secret.count == 16 else { return nil }
        return secret
    }

    private static func recoveryKey(_ secret: Data) -> SymmetricKey {
        let prk = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: secret),
                                         salt: recoverySalt, info: recoveryInfo, outputByteCount: 32)
        return prk
    }

    /// Envuelve la clave privada actual con el secreto de recuperación → Base64 (iv|tag|ct).
    static func wrapPrivateKey(with secret: Data) throws -> String {
        let priv = myPrivateKey().rawRepresentation
        let box = try AES.GCM.seal(priv, using: recoveryKey(secret), nonce: AES.GCM.Nonce())
        return (Data(box.nonce) + box.tag + box.ciphertext).base64EncodedString()
    }

    /// Restaura la clave privada desde su versión envuelta + secreto, y la guarda en el Keychain.
    static func restorePrivateKey(wrappedB64: String, secret: Data) throws {
        try storePrivateKey(unwrap(wrappedB64: wrappedB64, key: recoveryKey(secret)))
    }

    // MARK: - Envoltorio por CONTRASEÑA (login en otro dispositivo)
    /// PBKDF2-HMAC-SHA256(password, salt, 100000) -> 32 bytes. Interoperable con backend/web/Android.
    private static func pbkdf2(_ password: String, salt: Data, iterations: Int = 100_000) -> SymmetricKey {
        let key = SymmetricKey(data: Data(password.utf8))
        var u = Data(HMAC<SHA256>.authenticationCode(for: salt + Data([0, 0, 0, 1]), using: key))
        var result = u
        for _ in 1..<iterations {
            u = Data(HMAC<SHA256>.authenticationCode(for: u, using: key))
            for i in 0..<result.count { result[i] ^= u[i] }
        }
        return SymmetricKey(data: result)
    }

    static func newPwSalt() -> Data { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) }

    /// Envuelve la clave privada actual con la contraseña → Base64 (iv|tag|ct).
    static func wrapPrivateKey(withPassword password: String, salt: Data) throws -> String {
        let priv = myPrivateKey().rawRepresentation
        let box = try AES.GCM.seal(priv, using: pbkdf2(password, salt: salt), nonce: AES.GCM.Nonce())
        return (Data(box.nonce) + box.tag + box.ciphertext).base64EncodedString()
    }

    /// Restaura la clave privada desde su versión envuelta por contraseña, y la guarda en el Keychain.
    static func restorePrivateKey(wrappedB64: String, password: String, salt: Data) throws {
        try storePrivateKey(unwrap(wrappedB64: wrappedB64, key: pbkdf2(password, salt: salt)))
    }

    // MARK: - Helpers compartidos de des-envoltorio
    private static func unwrap(wrappedB64: String, key: SymmetricKey) throws -> Data {
        let buf = Data(base64Encoded: wrappedB64)!
        let iv = try AES.GCM.Nonce(data: buf.subdata(in: 0..<12))
        let tag = buf.subdata(in: 12..<28)
        let ct = buf.subdata(in: 28..<buf.count)
        return try AES.GCM.open(AES.GCM.SealedBox(nonce: iv, ciphertext: ct, tag: tag), using: key)
    }
    private static func storePrivateKey(_ priv: Data) throws {
        _ = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: priv) // valida antes de guardar
        Keychain.set(priv.base64EncodedString(), for: "x25519_priv")
    }
}
