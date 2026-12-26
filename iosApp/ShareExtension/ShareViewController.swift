import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// A share extension cannot depend on the host app's authenticated UI or assume iOS will open it.
/// Stage in the App Group, offer the handoff, and always provide a working Done action if iOS refuses.
final class ShareViewController: UIViewController {
    private let group = "group.com.metoly.metochat.Metochat"
    private let state = ShareViewState()
    private var isTurkish: Bool { Locale.current.language.languageCode?.identifier == "tr" }

    override func viewDidLoad() {
        super.viewDidLoad()
        preferredContentSize = CGSize(width: 390, height: 480)
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        state.sourceCount = providers.count
        state.sourceName = providers.first?.suggestedName
        state.sourceText = (extensionContext?.inputItems as? [NSExtensionItem] ?? [])
            .compactMap { $0.attributedContentText?.string }.first
        let host = UIHostingController(rootView: ShareExtensionView(
            state: state,
            onContinue: { [weak self] in self?.prepareShare() },
            onClose: { [weak self] in self?.closeSheet() }
        ))
        addChild(host)
        host.view.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(host.view)
        NSLayoutConstraint.activate([
            host.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            host.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            host.view.topAnchor.constraint(equalTo: view.topAnchor),
            host.view.bottomAnchor.constraint(equalTo: view.bottomAnchor)
        ])
        host.didMove(toParent: self)
    }

    private func closeSheet() {
        guard state.phase != .preparing else { return }
        // If a receipt was saved, completeRequest dismisses the extension without discarding it.
        // Before saving, this just cancels the share without leaving anything in the App Group.
        extensionContext?.completeRequest(returningItems: nil)
    }

    private func prepareShare() {
        guard state.phase == .ready else { return }
        guard let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) else {
            state.phase = .failed
            return
        }
        state.phase = .preparing
        let allProviders = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        let providers = Array(allProviders.prefix(10))
        let queue = DispatchGroup()
        let lock = NSLock()
        var texts = (extensionContext?.inputItems as? [NSExtensionItem] ?? [])
            .compactMap { $0.attributedContentText?.string }
        var files = [[String: Any]]()
        var rejected = max(0, allProviders.count - providers.count)
        let shareId = UUID().uuidString
        let folder = container.appendingPathComponent("incoming-\(shareId)", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)

        func store(_ url: URL, type: UTType, name: String?) {
            let safeName = (name ?? url.lastPathComponent).replacingOccurrences(of: "/", with: "_")
            let destination = folder.appendingPathComponent(UUID().uuidString + "-" + safeName)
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
            } else if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) ||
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
                try? FileManager.default.removeItem(at: folder)
                self.state.phase = .failed
                return
            }
            let uniqueText = texts.reduce(into: [String]()) { unique, value in
                if !unique.contains(value) { unique.append(value) }
            }.joined(separator: "\n")
            let payload: [String: Any] = ["id": shareId, "text": uniqueText, "files": files, "rejectedCount": rejected]
            let receipt = container.appendingPathComponent("pending-\(shareId).json")
            guard let data = try? JSONSerialization.data(withJSONObject: payload),
                  (try? data.write(to: receipt, options: .atomic)) != nil else {
                try? FileManager.default.removeItem(at: folder)
                self.state.phase = .failed
                return
            }
            self.state.phase = .saved
            // This may return false for Share Extensions. The saved receipt and Done button are
            // the supported fallback; do not present an endlessly retrying fake navigation button.
            guard let url = URL(string: "metochat://incoming-share") else { return }
            self.extensionContext?.open(url) { [weak self] opened in
                DispatchQueue.main.async {
                    if opened { self?.extensionContext?.completeRequest(returningItems: nil) }
                    // On refusal the screen already says what to do and Done actually closes it.
                }
            }
        }
    }
}

private final class ShareViewState: ObservableObject {
    enum Phase: Equatable { case ready, preparing, saved, failed }
    @Published var phase: Phase = .ready
    @Published var sourceCount: Int = 0
    @Published var sourceName: String?
    @Published var sourceText: String?
}

/// Uses the host app's indigo/rose palette and rounded surface language, not the system's bare sheet.
private struct ShareExtensionView: View {
    @ObservedObject var state: ShareViewState
    let onContinue: () -> Void
    let onClose: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    private var tr: Bool { Locale.current.language.languageCode?.identifier == "tr" }
    private var dark: Bool { colorScheme == .dark }
    private var background: Color { dark ? Color(red: 0.075, green: 0.075, blue: 0.094) : Color(red: 0.984, green: 0.973, blue: 1) }
    private var surface: Color { dark ? Color(red: 0.165, green: 0.161, blue: 0.184) : Color(red: 0.937, green: 0.929, blue: 0.957) }
    private var accent: Color { dark ? Color(red: 0.741, green: 0.761, blue: 1) : Color(red: 0.298, green: 0.337, blue: 0.686) }
    private var ink: Color { dark ? Color(red: 0.894, green: 0.882, blue: 0.914) : Color(red: 0.106, green: 0.106, blue: 0.129) }

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            HStack {
                Capsule().fill(accent.opacity(0.45)).frame(width: 36, height: 4)
                Spacer()
                Button(action: onClose) {
                    Image(systemName: "xmark").font(.system(size: 14, weight: .semibold))
                        .frame(width: 44, height: 44).background(surface, in: Circle())
                }
                .disabled(state.phase == .preparing)
                .accessibilityLabel(tr ? "Kapat" : "Close")
            }
            HStack(spacing: 16) {
                Image(systemName: "bubble.left.and.bubble.right.fill")
                    .font(.system(size: 25, weight: .medium))
                    .foregroundStyle(accent)
                    .frame(width: 58, height: 58)
                    .background(accent.opacity(0.13), in: RoundedRectangle(cornerRadius: 20))
                VStack(alignment: .leading, spacing: 4) {
                    Text(tr ? "MetoChat’e paylaş" : "Share to MetoChat")
                        .font(.system(.title2, design: .rounded, weight: .bold))
                        .foregroundStyle(ink)
                    Text(tr ? "Önce kaydet, sonra sohbetini seç." : "Save first, then choose your chat.")
                        .font(.subheadline).foregroundStyle(ink.opacity(0.68))
                }
            }
            VStack(alignment: .leading, spacing: 14) {
                Text(tr ? "PAYLAŞILACAK İÇERİK" : "SHARED CONTENT")
                    .font(.system(size: 11, weight: .semibold, design: .rounded))
                    .tracking(1.1).foregroundStyle(accent)
                if let text = state.sourceText, !text.isEmpty {
                    Text(text).lineLimit(2).foregroundStyle(ink).font(.body)
                } else if let name = state.sourceName, !name.isEmpty {
                    Label(name, systemImage: "paperclip").lineLimit(2).foregroundStyle(ink)
                } else {
                    Label(tr ? "Metin, bağlantı veya dosya" : "Text, link or file", systemImage: "square.and.arrow.up")
                        .foregroundStyle(ink)
                }
                if state.sourceCount > 1 {
                    Text(tr ? "\(state.sourceCount) öğe" : "\(state.sourceCount) items")
                        .font(.caption).foregroundStyle(ink.opacity(0.65))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
            .background(surface, in: RoundedRectangle(cornerRadius: 24, style: .continuous))

            if state.phase == .saved {
                Label(tr ? "Kaydedildi. Bu sayfayı kapatıp MetoChat’i aç; sohbet seçici orada hazır olacak."
                         : "Saved. Close this sheet and open MetoChat; your chat picker will be ready there.",
                      systemImage: "checkmark.circle.fill")
                    .font(.subheadline).foregroundStyle(accent)
                    .fixedSize(horizontal: false, vertical: true)
            } else if state.phase == .failed {
                Label(tr ? "İçerik hazırlanamadı. Kaynak uygulamadan tekrar paylaşmayı dene."
                         : "Couldn't prepare this share. Please try again from the source app.",
                      systemImage: "exclamationmark.circle.fill")
                    .font(.subheadline).foregroundStyle(.red)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 12)
            Button(action: state.phase == .saved || state.phase == .failed ? onClose : onContinue) {
                HStack(spacing: 10) {
                    if state.phase == .preparing { ProgressView().tint(dark ? .black : .white) }
                    Text(buttonTitle)
                        .font(.system(.headline, design: .rounded, weight: .semibold))
                    if state.phase == .ready { Image(systemName: "arrow.right") }
                }
                .frame(maxWidth: .infinity).frame(minHeight: 54)
            }
            .buttonStyle(.plain)
            .foregroundStyle(dark ? Color(red: 0.106, green: 0.141, blue: 0.498) : .white)
            .background(accent, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .disabled(state.phase == .preparing)
            .opacity(state.phase == .preparing ? 0.6 : 1)
            if state.phase == .ready {
                Text(tr ? "iOS uygulamayı otomatik açmazsa MetoChat’i kendin açabilirsin."
                     : "If iOS doesn't open MetoChat automatically, you can open it yourself.")
                    .font(.caption).foregroundStyle(ink.opacity(0.6))
                    .frame(maxWidth: .infinity).multilineTextAlignment(.center)
            }
        }
        .padding(.horizontal, 24)
        .padding(.top, 16)
        .padding(.bottom, 24)
        .frame(maxWidth: 500)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(background.ignoresSafeArea())
        .tint(accent)
    }

    private var buttonTitle: String {
        switch state.phase {
        case .ready: tr ? "MetoChat için kaydet" : "Save for MetoChat"
        case .preparing: tr ? "Hazırlanıyor…" : "Preparing…"
        case .saved: tr ? "Tamam" : "Done"
        case .failed: tr ? "Kapat" : "Close"
        }
    }
}
