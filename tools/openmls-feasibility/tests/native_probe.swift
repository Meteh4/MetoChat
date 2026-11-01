// Manual macOS Swift caller for the disposable OpenMLS ABI probe; not an iOS app client.
import Foundation

let payload: [UInt8] = [0x00, 0x41, 0xff, 0x42, 0x00]
guard metochat_openmls_probe_abi_version() == 1 else {
    fatalError("OpenMLS probe ABI version mismatch")
}
let result = payload.withUnsafeBufferPointer { pointer in
    metochat_openmls_probe_round_trip(pointer.baseAddress, pointer.count)
}
guard result == 0 else {
    fatalError("OpenMLS probe round trip failed: \(result)")
}
print("OpenMLS probe Swift host smoke passed")
