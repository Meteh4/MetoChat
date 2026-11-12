package com.metoly.metochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.metoly.metochat.core.crypto.AndroidMlsCoreRuntime
import com.metoly.metochat.core.crypto.MlsCoreInitializationResult
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises JNA's real APK library loading, UniFFI contract checks, and Rust ABI bootstrap. */
@RunWith(AndroidJUnit4::class)
class MlsCoreNativeSmokeTest {
    @Test
    fun packagedRustLibraryLoadsAndMatchesTheGeneratedBindings() {
        assertEquals(
            MlsCoreInitializationResult.Ready(1u),
            AndroidMlsCoreRuntime.initialize(),
        )
    }
}
