import Foundation
import Security

/// Private Keychain access group shared by the app and its notification service extension ONLY.
/// WidgetKit/ShareExtension never join it. The E2EE identity never enters an App Group file.
enum NotificationSnapshotStore {
    struct Snapshot: Decodable {
        let userId: String
        let accessToken: String
        let projectUrl: String
        let publishableKey: String
        let secrets: [String: String]
    }

    private static let service = "com.metoly.metochat.notification.snapshot"
    private static let account = "snapshot-v1"
    private static let maxBytes = 256 * 1024

    static func replace(_ json: String) -> Bool {
        guard let query = baseQuery() else { return false }
        let bytes = Data(json.utf8)
        guard bytes.count <= maxBytes,
              let snapshot = try? JSONDecoder().decode(Snapshot.self, from: bytes),
              !snapshot.userId.isEmpty, !snapshot.accessToken.isEmpty else { return false }
        var item = query
        item[kSecValueData as String] = bytes
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let added = SecItemAdd(item as CFDictionary, nil)
        if added == errSecSuccess { return true }
        guard added == errSecDuplicateItem else { return false }
        let updates: [String: Any] = [
            kSecValueData as String: bytes,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        return SecItemUpdate(query as CFDictionary, updates as CFDictionary) == errSecSuccess
    }

    static func read() -> Snapshot? {
        guard var query = baseQuery() else { return nil }
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let bytes = result as? Data, bytes.count <= maxBytes else { return nil }
        return try? JSONDecoder().decode(Snapshot.self, from: bytes)
    }

    static func forget() -> Bool {
        guard let query = baseQuery() else { return false }
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    private static func baseQuery() -> [String: Any]? {
        // Xcode expands the prefix in the signed entitlement and in BOTH Info.plists. Guessing
        // TEAM_ID would silently turn a missing entitlement into an unsafe data fallback.
        guard let group = Bundle.main.object(forInfoDictionaryKey: "MetoNotificationKeychainGroup") as? String,
              group.hasSuffix(".com.metoly.metochat.notifications"), !group.contains("$(") else { return nil }
        return [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccessGroup as String: group,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }
}
