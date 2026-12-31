// Keychain.swift — Lo secreto que se guarda en el teléfono: sesión, clave privada, código de recuperación sin confirmar y llave de
// los avisos. También la clave pública recordada de cada integrante, que no es secreta pero nadie más debe poder cambiarla.
// No se sincroniza con iCloud ni pasa a otro teléfono con una copia.

import Foundation
import Security

enum Keychain {
    enum Key: String { case access, refresh, news = "news_token", privateKey = "x25519_priv", pendingRecovery = "pending_recovery", keyPins = "key_pins" }
    /// Todo se lee solo con el iPhone desbloqueado, menos la llave de los avisos: se pregunta también con él bloqueado.
    private static func access(_ key: Key) -> CFString { key == .news ? kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly : kSecAttrAccessibleWhenUnlockedThisDeviceOnly }
    struct Failure: Error { let status: OSStatus }

    private static func query(_ key: Key) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.appparejas.tokens", kSecAttrAccount as String: key.rawValue]
    }

    /// nil si no hay nada guardado. Lanza si lo hay o podría haberlo pero no se puede leer.
    static func read(_ key: Key) throws -> String? {
        var q = query(key), out: CFTypeRef?
        q[kSecReturnData as String] = true
        let status = SecItemCopyMatching(q as CFDictionary, &out)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = out as? Data else { throw Failure(status: status) }
        return String(data: data, encoding: .utf8)
    }

    /// Guarda el valor; nil lo borra. Cambia el que hubiera sin borrarlo antes, para no perderlo si algo falla.
    static func write(_ value: String?, _ key: Key) throws {
        guard let value else { SecItemDelete(query(key) as CFDictionary); return }
        let attrs: [String: Any] = [kSecValueData as String: Data(value.utf8),
                                    kSecAttrAccessible as String: access(key)]
        var status = SecItemUpdate(query(key) as CFDictionary, attrs as CFDictionary)
        if status == errSecItemNotFound { status = SecItemAdd(query(key).merging(attrs) { $1 } as CFDictionary, nil) }
        guard status == errSecSuccess else { throw Failure(status: status) }
    }
}
