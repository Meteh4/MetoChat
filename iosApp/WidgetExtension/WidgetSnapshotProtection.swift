import CryptoKit
import Foundation
import Security

/// WidgetKit can open ONLY the already-authenticated, device-encrypted preview snapshot. It has
/// no Room database, no Supabase credentials and no E2EE identity/group sender key (ADR 0049).
/// Mirrors the `mcw1:` AES-GCM envelope produced by WidgetSnapshotProtection in the main app.
enum WidgetSnapshotProtection {
    private static let prefix = "mcw1:"
    private static let aad = Data("MetoChat widget snapshot v1".utf8)
    private static let service = "com.metoly.metochat.widgets.snapshot"
    private static let account = "snapshot-v1"

    static func open(_ envelope: Data) -> Data? {
        guard envelope.count <= 2_000_000,
              let text = String(data: envelope, encoding: .utf8), text.hasPrefix(prefix) else { return nil }
        let encoded = String(text[text.index(text.startIndex, offsetBy: prefix.count)...])
        guard let combined = Data(base64Encoded: encoded),
              combined.count >= 28, combined.count <= 1_000_028,
              let key = loadKey(),
              let box = try? AES.GCM.SealedBox(combined: combined) else { return nil }
        return try? AES.GCM.open(box, using: key, authenticating: aad)
    }

    private static func loadKey() -> SymmetricKey? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "MetoWidgetKeychainGroup") as? String,
              group.hasSuffix(".com.metoly.metochat.widgets"), !group.contains("$(") else { return nil }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccessGroup as String: group,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data, data.count == 32 else { return nil }
        return SymmetricKey(data: data)
    }
}
