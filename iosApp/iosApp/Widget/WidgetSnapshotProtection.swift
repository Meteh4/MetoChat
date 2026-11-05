import CryptoKit
import Foundation
import Security

/// The app encrypts widget data before it enters the App Group (ADR 0049). This is a NEW,
/// widget-only symmetric key, never the Room E2EE identity or a group sender key. WidgetKit can
/// read the key through Keychain Sharing but cannot use it to decrypt incoming E2EE ciphertext.
/// `mcw1:` + Base64(AES-GCM combined nonce/ciphertext/tag); the extension mirrors the contract.
enum WidgetSnapshotProtection {
    private static let prefix = "mcw1:"
    private static let aad = Data("MetoChat widget snapshot v1".utf8)
    private static let maxBytes = 1_000_000
    private static let service = "com.metoly.metochat.widgets.snapshot"
    private static let account = "snapshot-v1"

    static func protect(json: String) -> String? {
        let plaintext = Data(json.utf8)
        guard plaintext.count <= maxBytes, let key = loadOrCreateKey(),
              let box = try? AES.GCM.seal(plaintext, using: key, authenticating: aad),
              let combined = box.combined else { return nil }
        return prefix + combined.base64EncodedString()
    }

    static func forget() -> Bool {
        guard let query = baseQuery() else { return false }
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    private static func loadOrCreateKey() -> SymmetricKey? {
        if let existing = loadKey() { return SymmetricKey(data: existing) }
        guard let query = baseQuery() else { return nil }
        let key = SymmetricKey(size: .bits256)
        let data = key.withUnsafeBytes { Data($0) }
        var newItem = query
        newItem[kSecValueData as String] = data
        newItem[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(newItem as CFDictionary, nil)
        if status == errSecSuccess { return key }
        // Another writer could have won the race. An entitlement/locked-Keychain error is NOT a
        // reason to write plaintext into the App Group.
        return status == errSecDuplicateItem ? loadKey().map { SymmetricKey(data: $0) } : nil
    }

    private static func loadKey() -> Data? {
        guard var query = baseQuery() else { return nil }
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data, data.count == 32 else { return nil }
        return data
    }

    private static func baseQuery() -> [String: Any]? {
        // This build setting is expanded by Xcode in Info.plist AND the signed entitlement. Do
        // not guess TEAM_ID or hard-code an AppIdentifierPrefix: a mismatch fails closed.
        guard let group = Bundle.main.object(forInfoDictionaryKey: "MetoWidgetKeychainGroup") as? String,
              group.hasSuffix(".com.metoly.metochat.widgets"), !group.contains("$(") else { return nil }
        return [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccessGroup as String: group,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }
}
