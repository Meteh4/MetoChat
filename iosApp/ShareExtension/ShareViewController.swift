import UIKit
import UniformTypeIdentifiers

/// Small, system-native handoff: the host app owns account state, conversation selection and sending.
final class ShareViewController: UIViewController {
    private let group = "group.com.metoly.metochat"
    private var isTurkish: Bool { Locale.current.language.languageCode?.identifier == "tr" }
    private let button = UIButton(type: .system)
    private let status = UILabel()

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        status.text = isTurkish ? "MetoChat’e gönder" : "Send to MetoChat"
        status.font = .preferredFont(forTextStyle: .title2)
        status.textAlignment = .center
        button.setTitle(isTurkish ? "Sohbet seç" : "Choose conversation", for: .normal)
        button.addTarget(self, action: #selector(prepareShare), for: .touchUpInside)
        let stack = UIStackView(arrangedSubviews: [status, button])
        stack.axis = .vertical
        stack.spacing = 24
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            stack.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 24),
            stack.trailingAnchor.constraint(lessThanOrEqualTo: view.trailingAnchor, constant: -24)
        ])
    }

    @objc private func prepareShare() {
        guard let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) else {
            status.text = isTurkish ? "Paylaşım kullanılamıyor" : "Sharing is unavailable"
            return
        }
        button.isEnabled = false
        status.text = isTurkish ? "Hazırlanıyor…" : "Preparing…"
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? [])
            .flatMap { $0.attachments ?? [] }.prefix(10)
        let queue = DispatchGroup()
        let lock = NSLock()
        var texts = (extensionContext?.inputItems as? [NSExtensionItem] ?? [])
            .compactMap { $0.attributedContentText?.string }
        var files = [[String: Any]]()
        let allProviders = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        var rejected = max(0, allProviders.count - providers.count)
        let shareId = UUID().uuidString
        let folder = container.appendingPathComponent("incoming-\(shareId)", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)

        func store(_ url: URL, type: UTType, name: String?) {
            let safeName = (name ?? url.lastPathComponent).replacingOccurrences(of: "/", with: "_")
            let destination = folder.appendingPathComponent(UUID().uuidString + "-" + safeName)
            // Bound bytes while copying: an item provider can omit or lie about its size.
            var size = 0
            do {
                FileManager.default.createFile(atPath: destination.path, contents: nil)
                let input = try FileHandle(forReadingFrom: url)
                let output = try FileHandle(forWritingTo: destination)
                defer { try? input.close(); try? output.close() }
                while let chunk = try input.read(upToCount: 65536), !chunk.isEmpty {
                    size += chunk.count
                    if size > 50 * 1024 * 1024 { throw CocoaError(.fileWriteOutOfSpace) }
                    try output.write(contentsOf: chunk)
                }
                if size == 0 { throw CocoaError(.fileReadUnknown) }
            } catch {
                try? FileManager.default.removeItem(at: destination)
                lock.lock(); rejected += 1; lock.unlock()
                return
            }
            lock.lock()
            files.append(["file": ["uri": destination.path, "name": safeName,
                                   "sizeBytes": size, "mimeType": UTType(filenameExtension: destination.pathExtension)?.preferredMIMEType
                                    ?? UTType(filenameExtension: url.pathExtension)?.preferredMIMEType
                                    ?? type.preferredMIMEType ?? "application/octet-stream"], "asDocument": false])
            lock.unlock()
        }

        for provider in providers {
            if provider.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier) {
                queue.enter()
                provider.loadItem(forTypeIdentifier: UTType.fileURL.identifier, options: nil) { item, _ in
                    defer { queue.leave() }
                    if let url = item as? URL, url.isFileURL { store(url, type: .fileURL, name: provider.suggestedName) }
                    else { lock.lock(); rejected += 1; lock.unlock() }
                }
            } else if
                provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) ||
                provider.hasItemConformingToTypeIdentifier(UTType.movie.identifier) ||
                (!provider.hasItemConformingToTypeIdentifier(UTType.url.identifier) &&
                 provider.hasItemConformingToTypeIdentifier(UTType.data.identifier)) {
                let type = [UTType.image, .movie, .data].first {
                    provider.hasItemConformingToTypeIdentifier($0.identifier)
                }!
                queue.enter()
                provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, _ in
                    defer { queue.leave() }
                    guard let url else { lock.lock(); rejected += 1; lock.unlock(); return }
                    store(url, type: type, name: provider.suggestedName)
                }
            } else if provider.hasItemConformingToTypeIdentifier(UTType.url.identifier) ||
                        provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier) {
                let type = provider.hasItemConformingToTypeIdentifier(UTType.url.identifier) ? UTType.url : .plainText
                queue.enter()
                provider.loadItem(forTypeIdentifier: type.identifier, options: nil) { item, _ in
                    lock.lock()
                    if let text = item as? String { texts.append(text) }
                    if let url = item as? URL { texts.append(url.absoluteString) }
                    if item == nil { rejected += 1 }
                    lock.unlock()
                    queue.leave()
                }
            } else { rejected += 1 }
        }
        queue.notify(queue: .main) { [weak self] in
            guard let self else { return }
            guard !texts.isEmpty || !files.isEmpty else {
                self.status.text = self.isTurkish ? "Desteklenen içerik yok" : "No supported content"
                self.button.isEnabled = true
                return
            }
            let payload: [String: Any] = ["id": shareId, "text": texts.reduce(into: [String]()) { unique, value in
                                            if !unique.contains(value) { unique.append(value) }
                                          }.joined(separator: "\n"),
                                          "files": files, "rejectedCount": rejected]
            guard let data = try? JSONSerialization.data(withJSONObject: payload),
                  (try? data.write(to: container.appendingPathComponent("pending-\(shareId).json"), options: .atomic)) != nil,
                  let url = URL(string: "metochat://incoming-share") else {
                self.status.text = self.isTurkish ? "Paylaşım hazırlanamadı" : "Could not prepare share"
                self.button.isEnabled = true
                return
            }
            self.extensionContext?.open(url) { opened in
                DispatchQueue.main.async {
                    if opened { self.extensionContext?.completeRequest(returningItems: nil) }
                    else {
                        self.status.text = self.isTurkish ? "Devam etmek için MetoChat’i aç" : "Open MetoChat to continue"
                        self.button.isEnabled = true
                    }
                }
            }
        }
    }
}
