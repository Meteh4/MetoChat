import CryptoKit
import Foundation
import Security

/// Replay protection for ID-token sign-in: the provider receives `sha256(raw)`, Supabase receives
/// `raw`, hashes it and compares it with the `nonce` claim inside the ID token.
enum Nonce {

    /// 32 cryptographically secure random bytes, hex encoded.
    static func random(byteCount: Int = 32) -> String {
        var bytes = [UInt8](repeating: 0, count: byteCount)
        let status = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        precondition(status == errSecSuccess, "SecRandomCopyBytes failed with status \(status)")
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    /// Lowercase hex SHA-256, the format Supabase expects in the token's `nonce` claim.
    static func sha256(_ input: String) -> String {
        SHA256.hash(data: Data(input.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}
