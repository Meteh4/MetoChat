@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import uniffi.metochat_mls_core.MlsCoreBootstrap
import uniffi.metochat_mls_core.MlsCoreInitializationException
import uniffi.metochat_mls_core.uniffiEnsureInitialized

/** Typed failure categories for loading and initializing the Android MLS native core. */
public sealed interface MlsCoreInitializationFailure {
    /** JNA could not find, load, or link the packaged native library. */
    public data object NativeLibraryUnavailable : MlsCoreInitializationFailure

    /** Generated UniFFI bindings and the native library disagree about their contract. */
    public data object BindingContractMismatch : MlsCoreInitializationFailure

    /** The loaded library reports a different MLS core ABI version than this client expects. */
    public data class AbiVersionMismatch(
        public val expected: UInt,
        public val actual: UInt,
    ) : MlsCoreInitializationFailure

    /** Rust returned its payload-free internal-failure error or initialization otherwise failed. */
    public data object InitializationFailed : MlsCoreInitializationFailure
}

/** Result of the fail-closed Android native-core initialization gate. */
public sealed interface MlsCoreInitializationResult {
    /** The native library and ABI were checked; [abiVersion] is safe to report, not an MLS session. */
    public data class Ready(public val abiVersion: UInt) : MlsCoreInitializationResult

    /** Initialization did not complete; callers must not route MLS traffic to a legacy cipher. */
    public data class Failed(
        public val failure: MlsCoreInitializationFailure,
    ) : MlsCoreInitializationResult
}

/**
 * Android/JVM UniFFI bootstrap gate. It exposes no generated UniFFI handles and deliberately has
 * no legacy-cipher fallback. The Rust library must be packaged for this device's ABI before this
 * can return [MlsCoreInitializationResult.Ready].
 */
public object AndroidMlsCoreRuntime {
    private val initializer = MlsCoreInitializer(UniFFIMlsCoreBridge)

    /** Loads the JNA library, checks the UniFFI contract, then checks the Rust MLS ABI version. */
    public fun initialize(): MlsCoreInitializationResult = initializer.initialize()
}

internal interface MlsCoreBootstrapHandle : AutoCloseable {
    fun abiVersion(): UInt
}

internal interface MlsCoreNativeBridge {
    fun ensureInitialized()
    fun initialize(expectedAbiVersion: UInt): MlsCoreBootstrapHandle
}

/** Injectable state machine so failures can be verified without loading native code in tests. */
internal class MlsCoreInitializer(
    private val bridge: MlsCoreNativeBridge,
    private val expectedAbiVersion: UInt = EXPECTED_MLS_CORE_ABI_VERSION,
) {
    @Volatile
    private var cachedResult: MlsCoreInitializationResult? = null

    // Keep the opaque generated object alive for this process after successful initialization.
    @Suppress("unused")
    private var bootstrap: MlsCoreBootstrapHandle? = null

    @Synchronized
    fun initialize(): MlsCoreInitializationResult {
        cachedResult?.let { return it }
        val result = initializeOnce()
        cachedResult = result
        return result
    }

    private fun initializeOnce(): MlsCoreInitializationResult {
        try {
            bridge.ensureInitialized()
        } catch (_: LinkageError) {
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.NativeLibraryUnavailable,
            )
        } catch (_: RuntimeException) {
            // UniFFI throws RuntimeException when its embedded API/contract checks disagree.
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.BindingContractMismatch,
            )
        }

        val handle = try {
            bridge.initialize(expectedAbiVersion)
        } catch (error: MlsCoreInitializationException.AbiVersionMismatch) {
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.AbiVersionMismatch(
                    expected = error.expected,
                    actual = error.actual,
                ),
            )
        } catch (_: MlsCoreInitializationException.InternalFailure) {
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.InitializationFailed,
            )
        } catch (_: LinkageError) {
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.NativeLibraryUnavailable,
            )
        } catch (_: RuntimeException) {
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.InitializationFailed,
            )
        }

        val actualAbiVersion = try {
            handle.abiVersion()
        } catch (error: MlsCoreInitializationException.AbiVersionMismatch) {
            closeWithoutMasking(handle)
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.AbiVersionMismatch(
                    expected = error.expected,
                    actual = error.actual,
                ),
            )
        } catch (_: MlsCoreInitializationException.InternalFailure) {
            closeWithoutMasking(handle)
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.InitializationFailed,
            )
        } catch (_: LinkageError) {
            closeWithoutMasking(handle)
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.NativeLibraryUnavailable,
            )
        } catch (_: RuntimeException) {
            closeWithoutMasking(handle)
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.InitializationFailed,
            )
        }

        if (actualAbiVersion != expectedAbiVersion) {
            closeWithoutMasking(handle)
            return MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.AbiVersionMismatch(
                    expected = expectedAbiVersion,
                    actual = actualAbiVersion,
                ),
            )
        }

        bootstrap = handle
        return MlsCoreInitializationResult.Ready(actualAbiVersion)
    }

    private fun closeWithoutMasking(handle: MlsCoreBootstrapHandle) {
        try {
            handle.close()
        } catch (_: LinkageError) {
            // Preserve the original typed initialization failure; never treat close as success.
        } catch (_: RuntimeException) {
            // Preserve the original typed initialization failure; no native details escape.
        }
    }

    private companion object {
        const val EXPECTED_MLS_CORE_ABI_VERSION: UInt = 1u
    }
}

private object UniFFIMlsCoreBridge : MlsCoreNativeBridge {
    override fun ensureInitialized() {
        // Resolve the APK-packaged library through Android's classloader before JNA direct
        // registration. This also lets the targeted instrumentation test surface any raw linker
        // or missing-dependency error instead of only the runtime's payload-free failure code.
        System.loadLibrary("metochat_mls_core")
        uniffiEnsureInitialized()
    }

    override fun initialize(expectedAbiVersion: UInt): MlsCoreBootstrapHandle {
        val generatedHandle = MlsCoreBootstrap.initialize(expectedAbiVersion)
        return object : MlsCoreBootstrapHandle {
            override fun abiVersion(): UInt = generatedHandle.abiVersion()

            override fun close() {
                generatedHandle.close()
            }
        }
    }
}
