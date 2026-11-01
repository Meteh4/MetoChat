// Swift scratch caller for the feature-gated SQLCipher store ABI. This is not an app bridge.
import Foundation

private enum StoreAction { case create, reopen }
private enum StoreProbeFailure: Error { case boundary, plaintextFile }

private func runStoreProbe() throws {
    let store = FileManager.default.temporaryDirectory
        .appendingPathComponent("metochat-mls-store-\(UUID().uuidString).sqlite")
    defer { try? FileManager.default.removeItem(at: store) }
    let path = Array(store.path.utf8)
    var owner = [UInt8](repeating: 0, count: 16)
    owner[0] = 0x31
    var key = [UInt8](repeating: 0, count: 32)
    key[0] = 0x62
    var wrongOwner = owner
    wrongOwner[0] = 0x32
    var wrongKey = key
    wrongKey[0] = 0x63

    func call(_ action: StoreAction, owner: [UInt8], key: [UInt8]) -> Int32 {
        path.withUnsafeBufferPointer { p in
            owner.withUnsafeBufferPointer { o in
                key.withUnsafeBufferPointer { k in
                    switch action {
                    case .create:
                        metochat_openmls_store_probe_create(
                            p.baseAddress, p.count, o.baseAddress, o.count, k.baseAddress, k.count)
                    case .reopen:
                        metochat_openmls_store_probe_reopen(
                            p.baseAddress, p.count, o.baseAddress, o.count, k.baseAddress, k.count)
                    }
                }
            }
        }
    }

    guard metochat_openmls_store_probe_abi_version() == 1,
          call(.reopen, owner: owner, key: key) == Int32(METOCHAT_STORE_PROBE_FAILED),
          !FileManager.default.fileExists(atPath: store.path),
          call(.create, owner: owner, key: key) == Int32(METOCHAT_STORE_PROBE_SUCCESS),
          call(.create, owner: owner, key: key) == Int32(METOCHAT_STORE_PROBE_FAILED),
          call(.reopen, owner: owner, key: wrongKey) == Int32(METOCHAT_STORE_PROBE_FAILED),
          call(.reopen, owner: wrongOwner, key: key) == Int32(METOCHAT_STORE_PROBE_FAILED),
          call(.reopen, owner: owner, key: key) == Int32(METOCHAT_STORE_PROBE_SUCCESS) else {
        throw StoreProbeFailure.boundary
    }
    let disk = try Data(contentsOf: store)
    guard !disk.starts(with: Array("SQLite format 3\0".utf8)) else {
        throw StoreProbeFailure.plaintextFile
    }
    print("OpenMLS encrypted store Swift host smoke passed")
}

try runStoreProbe()
