import Foundation

/// The app's last known setting is not authoritative after it is suspended: another device can
/// switch previews off. Confirm the current server value before opening any pushed ciphertext.
/// Offline, expired session, timeout, malformed answer and redirects all mean generic content.
enum NotificationPreviewPermission {
    private struct Row: Decodable { let preview_enabled: Bool }

    static func confirmed(_ snapshot: NotificationSnapshotStore.Snapshot) async -> Bool {
        guard let base = URLComponents(string: snapshot.projectUrl), base.scheme == "https",
              base.host?.hasSuffix(".supabase.co") == true,
              base.user == nil, base.password == nil, base.port == nil,
              base.query == nil, base.fragment == nil,
              base.path.isEmpty || base.path == "/",
              let root = base.url,
              UUID(uuidString: snapshot.userId) != nil,
              !snapshot.accessToken.isEmpty, !snapshot.publishableKey.isEmpty else { return false }
        var url = root
        for part in ["rest", "v1", "notification_preferences"] {
            url.appendPathComponent(part, isDirectory: false)
        }
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return false }
        components.queryItems = [
            URLQueryItem(name: "select", value: "preview_enabled"),
            URLQueryItem(name: "user_id", value: "eq.\(snapshot.userId)"),
        ]
        guard let endpoint = components.url else { return false }
        var request = URLRequest(url: endpoint)
        request.setValue("Bearer \(snapshot.accessToken)", forHTTPHeaderField: "Authorization")
        request.setValue(snapshot.publishableKey, forHTTPHeaderField: "apikey")
        request.timeoutInterval = 3
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpShouldSetCookies = false
        let session = URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let (bytes, response) = try await session.data(for: request)
            guard !Task.isCancelled, let http = response as? HTTPURLResponse,
                  http.statusCode == 200, http.url?.host == base.host,
                  bytes.count <= 1024,
                  let rows = try? JSONDecoder().decode([Row].self, from: bytes), rows.count == 1
            else { return false }
            return rows[0].preview_enabled
        } catch { return false }
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                        completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}
