import Foundation

/**
 * A process-start boundary check for the generated UniFFI Swift surface.
 *
 * This deliberately uses the real owner-bound recovery-state FFI, rather than a Swift-only echo:
 * Swift sends opaque bytes to Rust, Rust sends the authenticated checkpoint bytes back, and an
 * invalid address must arrive as the generated typed `MlsRecoveryStateError.InvalidInput` case.
 * There is no String/Data conversion in this path, so NUL and non-UTF-8 byte values remain part of
 * the regression vector. The probe does not create a group or expose group secrets.
 */
enum IosMlsCoreFfiBoundaryProbe {
    private static let deviceId = "ios-ffi-boundary-probe"
    private static let groupId = Data([0x00, 0x01, 0x7f, 0x80, 0xfe, 0xff])
    private static let digest = Data([
        0x00, 0xff, 0x01, 0xfe, 0x02, 0xfd, 0x03, 0xfc,
        0x04, 0xfb, 0x05, 0xfa, 0x06, 0xf9, 0x07, 0xf8,
        0x08, 0xf7, 0x09, 0xf6, 0x0a, 0xf5, 0x0b, 0xf4,
        0x0c, 0xf3, 0x0d, 0xf2, 0x0e, 0xf1, 0x0f, 0xf0
    ])
    private static let serializedState = Data([0x01, 0x02]) + digest

    @discardableResult
    static func verify() throws -> Bool {
        let backend = ProbeRecoveryStateBackend(
            expectedDeviceId: deviceId,
            expectedGroupId: groupId,
            serializedState: serializedState
        )
        let reader = MlsRecoveryStateReader(backend: backend)
        guard let snapshot = try reader.readState(localDeviceId: deviceId, groupId: groupId),
              snapshot.serializedState == serializedState,
              snapshot.stateDigest == digest,
              backend.callCount == 1 else {
            throw IosMlsCoreFfiBoundaryProbeFailure.byteArrayRoundTrip
        }

        do {
            _ = try reader.readState(localDeviceId: "", groupId: groupId)
            throw IosMlsCoreFfiBoundaryProbeFailure.typedErrorWasNotRaised
        } catch let error as MlsRecoveryStateError {
            guard case .InvalidInput = error else {
                throw IosMlsCoreFfiBoundaryProbeFailure.wrongTypedError
            }
        }
        return true
    }
}

private final class ProbeRecoveryStateBackend: MlsRecoveryStateBackend, @unchecked Sendable {
    private let expectedDeviceId: String
    private let expectedGroupId: Data
    private let serializedState: Data
    private(set) var callCount = 0

    init(expectedDeviceId: String, expectedGroupId: Data, serializedState: Data) {
        self.expectedDeviceId = expectedDeviceId
        self.expectedGroupId = expectedGroupId
        self.serializedState = serializedState
    }

    func readState(localDeviceId: String, groupId: Data) throws -> Data? {
        callCount += 1
        guard localDeviceId == expectedDeviceId, groupId == expectedGroupId else {
            throw MlsRecoveryStateError.InvalidInput
        }
        return serializedState
    }
}

private enum IosMlsCoreFfiBoundaryProbeFailure: Error {
    case byteArrayRoundTrip
    case typedErrorWasNotRaised
    case wrongTypedError
}
