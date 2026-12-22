import Foundation
import Security

/// Keeps the Dropbox sign-in or the QuantiLink key in the iOS Keychain, on this device only. Readable after the first unlock, so uploads can
/// carry on while the phone is locked in a pocket.
final class Keychain: TokenStore {
    private func query(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.quantisheet.quanticam.uploads", kSecAttrAccount as String: key]
    }

    func get(_ key: String) -> String? {
        var q = query(key); q[kSecReturnData as String] = true
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }

    func set(_ key: String, _ value: String?) {
        SecItemDelete(query(key) as CFDictionary)
        guard let value else { return }
        var q = query(key)
        q[kSecValueData as String] = Data(value.utf8)
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }
}

/// For tests and demo screens.
final class MemoryStore: TokenStore {
    private var values: [String: String]
    private let lock = NSLock()
    init(_ v: [String: String] = [:]) { values = v }
    func get(_ key: String) -> String? { lock.withLock { values[key] } }
    func set(_ key: String, _ value: String?) { lock.withLock { values[key] = value } }
}
