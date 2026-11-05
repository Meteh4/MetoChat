import CryptoKit
import Foundation
import ImageIO
import UIKit
import UserNotifications

/// Only a sealed file key taken from an authenticated, bound message can reach this downloader.
/// Fetch ciphertext from the private bucket; decrypt each independently tagged chunk, verify the
/// declared total length, then persist only a small JPEG thumbnail for the OS attachment.
enum NotificationPhoto {
    static func attachment(_ photo: NotificationPreviewCrypto.Photo,
                           snapshot: NotificationSnapshotStore.Snapshot) async -> UNNotificationAttachment? {
        guard let base = URLComponents(string: snapshot.projectUrl),
              base.scheme == "https", base.host?.hasSuffix(".supabase.co") == true,
              base.user == nil, base.password == nil, base.query == nil, base.fragment == nil,
              base.path.isEmpty || base.path == "/",
              let projectURL = base.url,
              !snapshot.accessToken.isEmpty, !snapshot.publishableKey.isEmpty,
              photo.path.count <= 1024 else { return nil }
        let parts = photo.path.split(separator: "/", omittingEmptySubsequences: false)
        guard !parts.isEmpty, parts.allSatisfy({ segment in
            !segment.isEmpty && segment != "." && segment != ".." &&
            segment.utf8.allSatisfy { byte in
                (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) ||
                byte == 45 || byte == 95 || byte == 46
            }
        }) else { return nil }
        let chunks = (photo.size + photo.key.chunkSizeBytes - 1) / photo.key.chunkSizeBytes
        let sealedSize = photo.size + chunks * 16
        guard sealedSize <= 5 * 1024 * 1024 + 16 * 81 else { return nil }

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
                  fileSize == sealedSize else { return nil }
            let ciphertext = try Data(contentsOf: location, options: .mappedIfSafe)
            guard let plain = decrypt(ciphertext, photo: photo), !Task.isCancelled,
                  let imageSource = CGImageSourceCreateWithData(plain as CFData, nil),
                  let thumbnail = CGImageSourceCreateThumbnailAtIndex(imageSource, 0, [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceThumbnailMaxPixelSize: 1024,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                  ] as CFDictionary),
                  let jpeg = UIImage(cgImage: thumbnail).jpegData(compressionQuality: 0.76),
                  jpeg.count <= 1 * 1024 * 1024 else { return nil }
            let target = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString).appendingPathExtension("jpg")
            try jpeg.write(to: target, options: .atomic)
            // UNNotificationAttachment takes ownership of the temporary file. Do not cache a
            // decrypted original in the app's or widget's shared container.
            return try UNNotificationAttachment(identifier: "sealed-photo", url: target)
        } catch { return nil }
    }

    private static func decrypt(_ data: Data, photo: NotificationPreviewCrypto.Photo) -> Data? {
        guard let keyBytes = NotificationPreviewCrypto.base64(photo.key.key), keyBytes.count == 32,
              let prefix = NotificationPreviewCrypto.base64(photo.key.noncePrefix), prefix.count == 8 else { return nil }
        let key = SymmetricKey(data: keyBytes)
        var output = Data()
        var offset = 0
        let chunks = (photo.size + photo.key.chunkSizeBytes - 1) / photo.key.chunkSizeBytes
        do {
            for index in 0..<chunks {
                let length = min(photo.key.chunkSizeBytes, photo.size - output.count)
                let slice = data.subdata(in: offset..<(offset + length + 16))
                var counter = Data()
                withUnsafeBytes(of: UInt32(index).bigEndian) { counter.append(contentsOf: $0) }
                let nonce = prefix + counter
                let aad = Data("MetoChat E2EE v1 file".utf8) + counter
                let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: nonce),
                                                ciphertext: Data(slice.dropLast(16)), tag: Data(slice.suffix(16)))
                let opened = try AES.GCM.open(box, using: key, authenticating: aad)
                guard opened.count == length else { return nil }
                output.append(opened)
                offset += length + 16
            }
        } catch { return nil }
        return output.count == photo.size && offset == data.count ? output : nil
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                        completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil) // never forward a bearer token to another host
        }
    }
}
