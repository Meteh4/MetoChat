package com.metoly.metochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.metoly.metochat.core.crypto.AndroidMlsCoreRuntime
import com.metoly.metochat.core.crypto.MlsCoreInitializationResult
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.metochat_mls_core.MlsCoreBootstrap
import uniffi.metochat_mls_core.uniffiEnsureInitialized

/** Exercises JNA's real APK library loading, UniFFI contract checks, and Rust ABI bootstrap. */
@RunWith(AndroidJUnit4::class)
class MlsCoreNativeSmokeTest {
    @Test
    fun packagedRustLibraryLoadsAndMatchesTheGeneratedBindings() {
        // Keep the raw loader/binding exception visible in instrumentation output. The runtime
        // intentionally maps native failures to payload-free typed codes for app diagnostics.
        System.loadLibrary("metochat_mls_core")
        uniffiEnsureInitialized()
        MlsCoreBootstrap.initialize(1u).use { bootstrap ->
            assertEquals(1u, bootstrap.abiVersion())
        }

        assertEquals(
            MlsCoreInitializationResult.Ready(1u),
            AndroidMlsCoreRuntime.initialize(),
        )
    }
}
