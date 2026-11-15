import Foundation

/**
 * Minimal iOS process-lifetime owner for the UniFFI bootstrap handle.
 *
 * The generated UniFFI error is retained as an `Error` value (never converted to text), and a
 * reported ABI mismatch or byte/error probe failure is fail-closed. This is a loader/ABI and
 * boundary gate, not an initialized MLS group or a substitute for the future Kotlin adapter and
 * vault-backed storage provider.
 */
enum IosMlsCoreBootstrapRuntime {
    private(set) static var handle: MlsCoreBootstrap?
    private(set) static var failure: Error?

    @discardableResult
    static func initialize() -> Bool {
        if handle != nil { return true }
        if failure != nil { return false }

        do {
            let bootstrap = try MlsCoreBootstrap.initialize(expectedAbiVersion: 1)
            let actualAbiVersion = try bootstrap.abiVersion()
            guard actualAbiVersion == 1 else {
                failure = IosMlsCoreBootstrapFailure.abiVersionMismatch(
                    expected: 1,
                    actual: actualAbiVersion
                )
                return false
            }
            // Exercise the real UniFFI byte/error surface before the app starts Koin. This sends
            // binary-safe Data through the owner-bound recovery bridge and requires the native
            // invalid-address result to remain its generated typed error; it never serializes the
            // probe through String or falls back to a legacy MLS path.
            try IosMlsCoreFfiBoundaryProbe.verify()
            handle = bootstrap
            return true
        } catch {
            // Keep the UniFFI-generated typed error object intact; never stringify or fall back.
            failure = error
            return false
        }
    }
}

private enum IosMlsCoreBootstrapFailure: Error {
    case abiVersionMismatch(expected: UInt32, actual: UInt32)
}
