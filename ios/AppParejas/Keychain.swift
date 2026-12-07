// Keychain.swift — Almacenamiento seguro de los tokens en el Keychain de iOS.
// El Keychain cifra los valores y sobrevive reinicios; nunca guardar tokens en UserDefaults.

import Foundation
import Security

enum Keychain {
    private static let service = "com.appparejas.tokens"

    static func set(_ value: String?, for key: String) {
        // Borrar cualquier valor previo.
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        SecItemDelete(base as CFDictionary)
        guard let value, let data = value.data(using: .utf8) else { return }
        var add = base
        add[kSecValueData as String] = data
        // Accesible solo cuando el dispositivo esta desbloqueado; no se sincroniza ni respalda fuera del device.
        add[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }

    static func get(_ key: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
              let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func clear() {
        set(nil, for: "access"); set(nil, for: "refresh")
    }
}
