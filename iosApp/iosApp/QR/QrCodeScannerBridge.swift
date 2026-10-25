import AVFoundation
import Shared
import UIKit

/// AVFoundation implementation behind the Kotlin scanner port (ADR 0047).
///
/// The bridge owns at most one modal scanner, resolves camera permission just in time, and turns
/// every attempted start into exactly one terminal callback. The invite payload is still validated
/// in common Kotlin before navigation.
final class QrCodeScannerBridge: NSObject, IosQrCodeScannerBridge {
    private weak var activeScanner: QrScannerViewController?
    private var permissionRequestInFlight = false

    func isAvailable() -> Bool {
        AVCaptureDevice.default(for: .video) != nil
    }

    func startScanning(
        accentArgb: Int64,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback
    ) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else {
                callback.onUnavailable()
                return
            }
            guard self.activeScanner == nil, !self.permissionRequestInFlight else {
                callback.onUnavailable()
                return
            }
            self.resolvePermissionAndPresent(
                accentArgb: accentArgb,
                title: title,
                subtitle: subtitle,
                cancelLabel: cancelLabel,
                callback: callback
            )
        }
    }

    private func resolvePermissionAndPresent(
        accentArgb: Int64,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback
    ) {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            presentScanner(
                accentArgb: accentArgb,
                title: title,
                subtitle: subtitle,
                cancelLabel: cancelLabel,
                callback: callback
            )
        case .notDetermined:
            permissionRequestInFlight = true
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    guard let self = self else {
                        callback.onUnavailable()
                        return
                    }
                    self.permissionRequestInFlight = false
                    if granted {
                        self.presentScanner(
                            accentArgb: accentArgb,
                            title: title,
                            subtitle: subtitle,
                            cancelLabel: cancelLabel,
                            callback: callback
                        )
                    } else {
                        callback.onPermissionDenied()
                    }
                }
            }
        case .denied, .restricted:
            // Restricted access (parental/MDM policy) cannot be requested and follows the same
            // settings/help path as a denial.
            callback.onPermissionDenied()
        @unknown default:
            callback.onUnavailable()
        }
    }

    private func presentScanner(
        accentArgb: Int64,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: IosQrCodeScannerCallback
    ) {
        guard activeScanner == nil,
              let camera = AVCaptureDevice.default(for: .video),
              let presenter = Self.topViewController(),
              presenter.viewIfLoaded?.window != nil else {
            callback.onUnavailable()
            return
        }

        let controller = QrScannerViewController(
            camera: camera,
            accent: Self.color(argb: accentArgb),
            titleText: title,
            subtitleText: subtitle,
            cancelText: cancelLabel,
            callback: callback
        )
        guard controller.prepareCaptureSession() else {
            callback.onUnavailable()
            return
        }

        controller.modalPresentationStyle = .fullScreen
        controller.onFinished = { [weak self, weak controller] in
            guard let self = self, let controller = controller else { return }
            if self.activeScanner === controller {
                self.activeScanner = nil
            }
        }
        activeScanner = controller
        presenter.present(controller, animated: true) {
            controller.presentationController?.delegate = controller
        }
    }

    /// Finds a visible, attached presenter instead of assuming the key window's root is on screen.
    private static func topViewController() -> UIViewController? {
        var windows: [UIWindow] = []
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            guard scene.activationState == .foregroundActive ||
                    scene.activationState == .foregroundInactive else { continue }
            windows.append(contentsOf: scene.windows)
        }
        guard let root = (windows.first { $0.isKeyWindow } ?? windows.first { !$0.isHidden })?.rootViewController else {
            return nil
        }
        return visibleViewController(from: root)
    }

    private static func visibleViewController(from controller: UIViewController) -> UIViewController {
        if let presented = controller.presentedViewController, !presented.isBeingDismissed {
            return visibleViewController(from: presented)
        }
        if let navigation = controller as? UINavigationController,
           let visible = navigation.visibleViewController {
            return visibleViewController(from: visible)
        }
        if let tabs = controller as? UITabBarController,
           let selected = tabs.selectedViewController {
            return visibleViewController(from: selected)
        }
        if let split = controller as? UISplitViewController,
           let last = split.viewControllers.last {
            return visibleViewController(from: last)
        }
        return controller
    }

    private static func color(argb: Int64) -> UIColor {
        let bits = UInt64(bitPattern: argb)
        let alpha = CGFloat((bits >> 24) & 0xFF) / 255.0
        let red = CGFloat((bits >> 16) & 0xFF) / 255.0
        let green = CGFloat((bits >> 8) & 0xFF) / 255.0
        let blue = CGFloat(bits & 0xFF) / 255.0
        return UIColor(red: red, green: green, blue: blue, alpha: alpha)
    }
}

private enum ScannerOutcome {
    case code(String)
    case cancelled
    case unavailable
}

private final class QrScannerViewController: UIViewController,
    AVCaptureMetadataOutputObjectsDelegate,
    UIAdaptivePresentationControllerDelegate {

    private let camera: AVCaptureDevice
    private let accent: UIColor
    private let titleText: String
    private let subtitleText: String
    private let cancelText: String
    private let callback: IosQrCodeScannerCallback
    private let session = AVCaptureSession()
    private let metadataOutput = AVCaptureMetadataOutput()
    private let sessionQueue = DispatchQueue(label: "com.metoly.metochat.qr.capture")
    private let dimLayer = CAShapeLayer()
    private let frameLayer = CAShapeLayer()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var notificationTokens: [NSObjectProtocol] = []
    private var isPrepared = false
    private var hasFinished = false

    var onFinished: (() -> Void)?

    init(
        camera: AVCaptureDevice,
        accent: UIColor,
        titleText: String,
        subtitleText: String,
        cancelText: String,
        callback: IosQrCodeScannerCallback
    ) {
        self.camera = camera
        self.accent = accent
        self.titleText = titleText
        self.subtitleText = subtitleText
        self.cancelText = cancelText
        self.callback = callback
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        return nil
    }

    /// Configures all fallible AVFoundation pieces before UIKit presents a camera surface.
    func prepareCaptureSession() -> Bool {
        guard !isPrepared else { return true }
        session.beginConfiguration()
        defer { session.commitConfiguration() }
        session.sessionPreset = .high

        do {
            let input = try AVCaptureDeviceInput(device: camera)
            guard session.canAddInput(input), session.canAddOutput(metadataOutput) else { return false }
            session.addInput(input)
            session.addOutput(metadataOutput)
            guard metadataOutput.availableMetadataObjectTypes.contains(.qr) else { return false }
            metadataOutput.setMetadataObjectsDelegate(self, queue: .main)
            metadataOutput.metadataObjectTypes = [.qr]
            isPrepared = true
            return true
        } catch {
            return false
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)
        previewLayer = preview
        dimLayer.fillRule = .evenOdd
        frameLayer.fillColor = UIColor.clear.cgColor
        frameLayer.strokeColor = accent.cgColor
        frameLayer.lineWidth = 3
        view.layer.addSublayer(dimLayer)
        view.layer.addSublayer(frameLayer)

        let shade = UIView()
        shade.translatesAutoresizingMaskIntoConstraints = false
        shade.backgroundColor = UIColor.black.withAlphaComponent(0.36)
        view.addSubview(shade)

        let titleLabel = UILabel()
        titleLabel.translatesAutoresizingMaskIntoConstraints = false
        titleLabel.text = titleText
        titleLabel.textColor = .white
        titleLabel.font = .preferredFont(forTextStyle: .title2)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textAlignment = .center
        titleLabel.numberOfLines = 0

        let subtitleLabel = UILabel()
        subtitleLabel.translatesAutoresizingMaskIntoConstraints = false
        subtitleLabel.text = subtitleText
        subtitleLabel.textColor = UIColor.white.withAlphaComponent(0.82)
        subtitleLabel.font = .preferredFont(forTextStyle: .body)
        subtitleLabel.adjustsFontForContentSizeCategory = true
        subtitleLabel.textAlignment = .center
        subtitleLabel.numberOfLines = 0

        let stack = UIStackView(arrangedSubviews: [titleLabel, subtitleLabel])
        stack.translatesAutoresizingMaskIntoConstraints = false
        stack.axis = .vertical
        stack.spacing = 8
        shade.addSubview(stack)

        let cancel = UIButton(type: .system)
        cancel.translatesAutoresizingMaskIntoConstraints = false
        cancel.setTitle(cancelText, for: .normal)
        cancel.setTitleColor(accent, for: .normal)
        cancel.titleLabel?.font = .preferredFont(forTextStyle: .headline)
        cancel.titleLabel?.adjustsFontForContentSizeCategory = true
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        shade.addSubview(cancel)

        NSLayoutConstraint.activate([
            shade.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            shade.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            shade.topAnchor.constraint(equalTo: view.topAnchor),
            stack.leadingAnchor.constraint(equalTo: shade.leadingAnchor, constant: 24),
            stack.trailingAnchor.constraint(equalTo: shade.trailingAnchor, constant: -24),
            stack.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 18),
            cancel.topAnchor.constraint(equalTo: stack.bottomAnchor, constant: 10),
            cancel.centerXAnchor.constraint(equalTo: shade.centerXAnchor),
            cancel.heightAnchor.constraint(greaterThanOrEqualToConstant: 44),
            cancel.bottomAnchor.constraint(equalTo: shade.bottomAnchor, constant: -12),
        ])

        observeLifecycle()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard isPrepared, !hasFinished else { return }
        sessionQueue.async { [weak self] in
            guard let self = self, !self.session.isRunning else { return }
            self.session.startRunning()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
        let side = min(view.bounds.width, view.bounds.height) * 0.68
        let scanRect = CGRect(
            x: (view.bounds.width - side) / 2,
            y: (view.bounds.height - side) / 2,
            width: side,
            height: side
        )
        let opening = UIBezierPath(roundedRect: scanRect, cornerRadius: 24)
        let overlay = UIBezierPath(rect: view.bounds)
        overlay.append(opening)
        dimLayer.frame = view.bounds
        dimLayer.path = overlay.cgPath
        dimLayer.fillColor = UIColor.black.withAlphaComponent(0.48).cgColor
        frameLayer.frame = view.bounds
        frameLayer.path = opening.cgPath
        updateVideoOrientation()
    }

    override func viewWillTransition(
        to size: CGSize,
        with coordinator: UIViewControllerTransitionCoordinator
    ) {
        super.viewWillTransition(to: size, with: coordinator)
        coordinator.animate(alongsideTransition: { [weak self] _ in
            guard let self = self else { return }
            self.previewLayer?.frame = self.view.bounds
            self.updateVideoOrientation()
        })
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        if !hasFinished, presentingViewController == nil {
            finish(.cancelled, dismiss: false)
        }
    }

    override func accessibilityPerformEscape() -> Bool {
        finish(.cancelled)
        return true
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        finish(.cancelled, dismiss: false)
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard let qr = metadataObjects
            .compactMap({ $0 as? AVMetadataMachineReadableCodeObject })
            .first(where: { $0.type == .qr }) else { return }
        // A QR with non-text bytes is still a completed scan; common validation explains that its
        // empty text representation is not a MetoChat invite.
        finish(.code(qr.stringValue ?? ""))
    }

    @objc private func cancelTapped() {
        finish(.cancelled)
    }

    private func observeLifecycle() {
        let center = NotificationCenter.default
        notificationTokens.append(
            center.addObserver(
                forName: UIApplication.didEnterBackgroundNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.finish(.cancelled)
            }
        )
        notificationTokens.append(
            center.addObserver(
                forName: AVCaptureSession.wasInterruptedNotification,
                object: session,
                queue: .main
            ) { [weak self] _ in
                self?.finish(.unavailable)
            }
        )
        notificationTokens.append(
            center.addObserver(
                forName: AVCaptureSession.runtimeErrorNotification,
                object: session,
                queue: .main
            ) { [weak self] _ in
                self?.finish(.unavailable)
            }
        )
    }

    private func updateVideoOrientation() {
        guard let interfaceOrientation = view.window?.windowScene?.interfaceOrientation else { return }
        let videoOrientation: AVCaptureVideoOrientation
        switch interfaceOrientation {
        case .portrait:
            videoOrientation = .portrait
        case .portraitUpsideDown:
            videoOrientation = .portraitUpsideDown
        case .landscapeLeft:
            videoOrientation = .landscapeLeft
        case .landscapeRight:
            videoOrientation = .landscapeRight
        default:
            return
        }
        if let connection = previewLayer?.connection, connection.isVideoOrientationSupported {
            connection.videoOrientation = videoOrientation
        }
        if let connection = metadataOutput.connection(with: .video), connection.isVideoOrientationSupported {
            connection.videoOrientation = videoOrientation
        }
    }

    private func finish(_ outcome: ScannerOutcome, dismiss: Bool = true) {
        guard !hasFinished else { return }
        hasFinished = true
        removeLifecycleObservers()
        sessionQueue.async { [weak self] in
            guard let self = self, self.session.isRunning else { return }
            self.session.stopRunning()
        }

        // Mark the terminal state before invoking foreign callbacks: even a re-entrant callback or
        // a racing AVFoundation notification cannot deliver a second result.
        switch outcome {
        case .code(let value):
            callback.onCode(value: value)
        case .cancelled:
            callback.onCancelled()
        case .unavailable:
            callback.onUnavailable()
        }

        let releaseBridge = { [weak self] in
            self?.onFinished?()
            self?.onFinished = nil
        }
        if dismiss, presentingViewController != nil {
            self.dismiss(animated: true, completion: releaseBridge)
        } else {
            releaseBridge()
        }
    }

    private func removeLifecycleObservers() {
        let center = NotificationCenter.default
        for token in notificationTokens {
            center.removeObserver(token)
        }
        notificationTokens.removeAll()
    }

    deinit {
        removeLifecycleObservers()
    }
}
