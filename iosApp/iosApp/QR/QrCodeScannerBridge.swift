import AVFoundation
import Shared
import UIKit

/// Swift implementation of the Kotlin `IosQrCodeScannerBridge` (see `:shared` iosMain).
///
/// Presents a full-screen AVFoundation QR scanner over the Compose app. The camera is opened only
/// after the user taps "Scan" and never on screen appearance (R-PERM-1); a refused permission is
/// reported as `onPermissionDenied`, and the app offers its paste-link fallback plus the
/// system settings path (R-PERM-2). The UI is deliberately minimal and uses the app's primary
/// color passed as an ARGB int, because this camera sheet is drawn outside Compose.
final class QrCodeScannerBridge: NSObject, IosQrCodeScannerBridge {

    func isAvailable() -> Bool { AVCaptureDevice.default(for: .video) != nil }

    func startScanning(
        accentArgb: Int64,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback
    ) {
        guard isAvailable(), let root = PresentationContext.topViewController else {
            callback.onUnavailable()
            return
        }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            present(
                from: root,
                accent: accentArgb,
                title: title,
                subtitle: subtitle,
                cancelLabel: cancelLabel,
                callback: callback
            )
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { granted in
                DispatchQueue.main.async {
                    guard granted else {
                        callback.onPermissionDenied()
                        return
                    }
                    guard let root = PresentationContext.topViewController else {
                        callback.onUnavailable()
                        return
                    }
                    self.present(
                        from: root,
                        accent: accentArgb,
                        title: title,
                        subtitle: subtitle,
                        cancelLabel: cancelLabel,
                        callback: callback
                    )
                }
            }
        default:
            // Denied or restricted: only Settings can change it. No repeated prompt (R-PERM-2/3).
            callback.onPermissionDenied()
        }
    }

    private func present(
        from root: UIViewController,
        accent: Int64,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback
    ) {
        let scanner = QrScannerViewController(
            accent: QrCodeScannerBridge.color(fromArgb: accent),
            title: title,
            subtitle: subtitle,
            cancelLabel: cancelLabel,
            callback: callback
        )
        scanner.modalPresentationStyle = .fullScreen
        root.present(scanner, animated: true)
    }

    private static func color(fromArgb argb: Int64) -> UIColor {
        let value = UInt32(truncatingIfNeeded: argb)
        let alpha = CGFloat((value >> 24) & 0xFF) / 255
        let red = CGFloat((value >> 16) & 0xFF) / 255
        let green = CGFloat((value >> 8) & 0xFF) / 255
        let blue = CGFloat(value & 0xFF) / 255
        return UIColor(red: red, green: green, blue: blue, alpha: alpha == 0 ? 1 : alpha)
    }
}

/// The camera sheet itself. Exactly one terminal callback is delivered, on the main thread.
private final class QrScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {

    private let callback: IosQrCodeScannerCallback
    private let accent: UIColor
    private let scannerTitle: String
    private let scannerSubtitle: String
    private let cancelLabel: String
    private let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "com.metoly.metochat.qr-session", qos: .userInitiated)
    private let dimLayer = CAShapeLayer()
    private let frameLayer = CAShapeLayer()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var finished = false

    init(
        accent: UIColor,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback
    ) {
        self.accent = accent
        self.scannerTitle = title
        self.scannerSubtitle = subtitle
        self.cancelLabel = cancelLabel
        self.callback = callback
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        buildChrome()

        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            finishAfterFailure()
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            finishAfterFailure()
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.insertSublayer(layer, at: 0)
        previewLayer = layer
        sessionQueue.async { self.session.startRunning() }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
        let side = min(view.bounds.width, view.bounds.height) * 0.72
        let window = CGRect(
            x: (view.bounds.width - side) / 2,
            y: (view.bounds.height - side) / 2,
            width: side,
            height: side
        )
        let rounded = UIBezierPath(roundedRect: window, cornerRadius: 24)
        let overlay = UIBezierPath(rect: view.bounds)
        overlay.append(rounded)
        dimLayer.fillColor = UIColor.black.withAlphaComponent(0.55).cgColor
        dimLayer.fillRule = .evenOdd
        dimLayer.path = overlay.cgPath
        dimLayer.frame = view.bounds
        frameLayer.strokeColor = accent.cgColor
        frameLayer.fillColor = UIColor.clear.cgColor
        frameLayer.lineWidth = 3
        frameLayer.path = rounded.cgPath
        frameLayer.frame = view.bounds
    }

    private func buildChrome() {
        view.layer.addSublayer(dimLayer)
        view.layer.addSublayer(frameLayer)

        let title = UILabel()
        title.text = scannerTitle
        title.textColor = .white
        title.font = .preferredFont(forTextStyle: .headline)
        title.textAlignment = .center
        title.adjustsFontForContentSizeCategory = true
        title.translatesAutoresizingMaskIntoConstraints = false

        let subtitle = UILabel()
        subtitle.text = scannerSubtitle
        subtitle.textColor = UIColor.white.withAlphaComponent(0.8)
        subtitle.font = .preferredFont(forTextStyle: .subheadline)
        subtitle.textAlignment = .center
        subtitle.adjustsFontForContentSizeCategory = true
        subtitle.translatesAutoresizingMaskIntoConstraints = false

        let cancel = UIButton(type: .system)
        cancel.setTitle(cancelLabel, for: .normal)
        cancel.setTitleColor(accent, for: .normal)
        cancel.titleLabel?.font = .preferredFont(forTextStyle: .body)
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        cancel.translatesAutoresizingMaskIntoConstraints = false

        view.addSubview(title)
        view.addSubview(subtitle)
        view.addSubview(cancel)
        NSLayoutConstraint.activate([
            title.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 28),
            title.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            title.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            subtitle.topAnchor.constraint(equalTo: title.bottomAnchor, constant: 8),
            subtitle.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            subtitle.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
            cancel.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -24),
            cancel.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            cancel.heightAnchor.constraint(greaterThanOrEqualToConstant: 48),
        ])
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !finished else { return }
        guard let value = metadataObjects
            .compactMap({ $0 as? AVMetadataMachineReadableCodeObject })
            .first(where: { $0.type == .qr })?.stringValue,
            !value.isEmpty else { return }
        finish { $0.onCode(value: value) }
    }

    @objc private func cancelTapped() {
        finish { $0.onCancelled() }
    }

    private func finishAfterFailure() {
        finished = true
        callback.onUnavailable()
        dismiss(animated: true)
    }

    private func finish(_ deliver: @escaping (IosQrCodeScannerCallback) -> Void) {
        guard !finished else { return }
        finished = true
        // Session teardown can block while the camera pipeline drains; never hold the UI thread.
        // One serial queue also orders an immediate Cancel after the asynchronous start.
        sessionQueue.async { self.session.stopRunning() }
        dismiss(animated: true) { deliver(self.callback) }
    }
}
