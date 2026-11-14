import Foundation

/**
 * Minimal iOS process-lifetime owner for the UniFFI bootstrap handle.
 *
 * The generated UniFFI error is retained as an `Error` value (never converted to text), and a
 * reported ABI mismatch is fail-closed. This is only a loader/ABI gate, not an initialized MLS group
 * or a substitute for the future Kotlin adapter and vault-backed storage provider.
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
