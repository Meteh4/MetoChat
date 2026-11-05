package com.metoly.metochat.core.data.e2ee

/** LinkageError is not an Exception: an older APK's JNI pair must fail closed rather than crash
 * a foreground MLS coroutine. Do not preserve the raw linker message (it may contain paths).
 * Never use this guard to retry with older native entrypoints or to create replacement keys. */
internal fun requireAndroidMlsNativeLibrary(loadAndCheck: () -> Unit) {
    try {
        loadAndCheck()
    } catch (_: LinkageError) {
        throw IllegalStateException("Incompatible MLS native operation set")
    }
}

/**
 * Thin owner of the native JNI transport. These entrypoints require one live, serialized handle;
 * only [AndroidMlsSessionBridge] may call them. ByteArray results are Java-owned copies: the JNI
 * shim releases the corresponding Rust allocation BEFORE returning. No secrets are logged.
 */
internal class MlsNativeJni {
    init {
        requireAndroidMlsNativeLibrary {
            System.loadLibrary("metochat_mls_native")
            System.loadLibrary("metochat_mls_jni")
            check(abiVersion() == 2 && operationSetVersion() == 1) {
                "Incompatible MLS native operation set"
            }
        }
    }

    external fun abiVersion(): Int
    external fun operationSetVersion(): Int
    external fun create(path: ByteArray, owner: ByteArray, device: ByteArray, key: ByteArray): Long
    external fun open(path: ByteArray, owner: ByteArray, device: ByteArray, key: ByteArray): Long
    external fun close(handle: Long)
    external fun signatureKey(handle: Long): ByteArray
    external fun observeDirectory(handle: Long, user: ByteArray, revision: Long, roster: ByteArray): Int
    external fun generatePackages(handle: Long, count: Int, expiry: Long, now: Long)
    external fun unpublishedPackages(handle: Long, now: Long): ByteArray
    external fun markPublishedBatch(handle: Long, references: ByteArray)
    external fun execute(handle: Long, request: ByteArray): ByteArray
}
