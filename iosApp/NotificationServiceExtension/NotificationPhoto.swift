import Foundation
import ImageIO
import UIKit
import UserNotifications

/// Fetches the message's photo, video poster or uploaded sticker from the private bucket with
/// the signed-in session the app left in the Keychain snapshot, then persists only a small JPEG
/// thumbnail for the OS attachment. The bearer token is never forwarded to another host.
enum NotificationPhoto {
    private static let maxDownloadBytes = 8 * 1024 * 1024

    static func attachment(path: String,
                           isSticker: Bool,
                           snapshot: NotificationSnapshotStore.Snapshot) async -> UNNotificationAttachment? {
        guard let base = URLComponents(string: snapshot.projectUrl),
              base.scheme == "https", base.host?.hasSuffix(".supabase.co") == true,
              base.user == nil, base.password == nil, base.query == nil, base.fragment == nil,
              base.path.isEmpty || base.path == "/",
              let projectURL = base.url,
              !snapshot.accessToken.isEmpty, !snapshot.publishableKey.isEmpty,
              path.count <= 1024 else { return nil }
        let parts = path.split(separator: "/", omittingEmptySubsequences: false)
        guard !parts.isEmpty, parts.allSatisfy({ segment in
            !segment.isEmpty && segment != "." && segment != ".." &&
            segment.utf8.allSatisfy { byte in
                (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) ||
                byte == 45 || byte == 95 || byte == 46
            }
        }) else { return nil }

        var url = projectURL
        for part in ["storage", "v1", "object", "authenticated", "chat-media"] + parts.map({ String($0) }) {
            url.appendPathComponent(part, isDirectory: false)
        }
        var request = URLRequest(url: url)
        request.setValue("Bearer \(snapshot.accessToken)", forHTTPHeaderField: "Authorization")
        request.setValue(snapshot.publishableKey, forHTTPHeaderField: "apikey")
        request.timeoutInterval = 8
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.urlCache = nil
        let session = URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let (location, response) = try await session.download(for: request)
            defer { try? FileManager.default.removeItem(at: location) }
            guard !Task.isCancelled, let http = response as? HTTPURLResponse,
                  http.statusCode == 200, http.url?.host == base.host,
                  let fileSize = (try FileManager.default.attributesOfItem(atPath: location.path))[.size] as? Int,
                  fileSize > 0, fileSize <= maxDownloadBytes,
                  let imageSource = CGImageSourceCreateWithData(try Data(contentsOf: location, options: .mappedIfSafe) as CFData, nil),
                  let thumbnail = CGImageSourceCreateThumbnailAtIndex(imageSource, 0, [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceThumbnailMaxPixelSize: isSticker ? 512 : 1024,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                  ] as CFDictionary),
                  let jpeg = UIImage(cgImage: thumbnail).jpegData(compressionQuality: 0.76),
                  jpeg.count <= 1 * 1024 * 1024 else { return nil }
            let target = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString).appendingPathExtension("jpg")
            try jpeg.write(to: target, options: .atomic)
            // UNNotificationAttachment takes ownership of the temporary file. Nothing is cached
            // in the app's or widget's shared container.
            return try UNNotificationAttachment(identifier: "photo", url: target)
        } catch { return nil }
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                        completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil) // never forward a bearer token to another host
        }
    }
}
