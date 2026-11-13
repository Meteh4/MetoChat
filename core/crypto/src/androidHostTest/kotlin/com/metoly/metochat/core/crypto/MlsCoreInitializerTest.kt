package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import uniffi.metochat_mls_core.MlsCoreInitializationException

class MlsCoreInitializerTest {
    @Test
    fun missingNativeLibraryIsTypedAndCachedWithoutCallingInitialization() {
        val bridge = FakeBridge(ensureFailure = UnsatisfiedLinkError("synthetic missing library"))
        val initializer = MlsCoreInitializer(bridge)

        val first = initializer.initialize()
        val second = initializer.initialize()

        assertEquals(
            MlsCoreInitializationResult.Failed(MlsCoreInitializationFailure.NativeLibraryUnavailable),
            first,
        )
        assertSame(first, second)
        assertEquals(1, bridge.ensureCalls)
        assertEquals(0, bridge.initializeCalls)
    }

    @Test
    fun generatedBindingContractMismatchReturnsTypedFailure() {
        val bridge = FakeBridge(ensureFailure = IllegalStateException("synthetic binding mismatch"))
        val initializer = MlsCoreInitializer(bridge)

        val result = initializer.initialize()

        assertEquals(
            MlsCoreInitializationResult.Failed(MlsCoreInitializationFailure.BindingContractMismatch),
            result,
        )
        assertEquals(0, bridge.initializeCalls)
    }

    @Test
    fun typedRustAbiMismatchMapsToTypedFailure() {
        val bridge = FakeBridge(
            initializeFailure = MlsCoreInitializationException.AbiVersionMismatch(
                expected = 1u,
                actual = 2u,
            ),
        )

        val result = MlsCoreInitializer(bridge).initialize()

        assertEquals(
            MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.AbiVersionMismatch(expected = 1u, actual = 2u),
            ),
            result,
        )
    }

    @Test
    fun rustInternalFailureMapsToTypedInitializationFailure() {
        val bridge = FakeBridge(
            initializeFailure = MlsCoreInitializationException.InternalFailure(),
        )

        val result = MlsCoreInitializer(bridge).initialize()

        assertEquals(
            MlsCoreInitializationResult.Failed(MlsCoreInitializationFailure.InitializationFailed),
            result,
        )
    }

    @Test
    fun unexpectedActualAbiVersionClosesHandleAndFailsClosed() {
        val handle = FakeHandle(actualVersion = 2u)
        val bridge = FakeBridge(handle = handle)

        val result = MlsCoreInitializer(bridge).initialize()

        assertEquals(
            MlsCoreInitializationResult.Failed(
                MlsCoreInitializationFailure.AbiVersionMismatch(expected = 1u, actual = 2u),
            ),
            result,
        )
        assertTrue(handle.closed)
    }

    @Test
    fun matchingAbiRetainsHandleAndReturnsReadyWithoutReinitializing() {
        val handle = FakeHandle(actualVersion = 1u)
        val bridge = FakeBridge(handle = handle)
        val initializer = MlsCoreInitializer(bridge)

        val first = initializer.initialize()
        val second = initializer.initialize()

        assertEquals(MlsCoreInitializationResult.Ready(1u), first)
        assertSame(first, second)
        assertFalse(handle.closed)
        assertEquals(1, bridge.ensureCalls)
        assertEquals(1, bridge.initializeCalls)
    }

    private class FakeBridge(
        private val handle: FakeHandle = FakeHandle(actualVersion = 1u),
        private val ensureFailure: Throwable? = null,
        private val initializeFailure: Throwable? = null,
    ) : MlsCoreNativeBridge {
        var ensureCalls: Int = 0
            private set
        var initializeCalls: Int = 0
            private set

        override fun ensureInitialized() {
            ensureCalls += 1
            ensureFailure?.let { throw it }
        }

        override fun initialize(expectedAbiVersion: UInt): MlsCoreBootstrapHandle {
            initializeCalls += 1
            initializeFailure?.let { throw it }
            return handle
        }
    }

    private class FakeHandle(
        private val actualVersion: UInt,
    ) : MlsCoreBootstrapHandle {
        var closed: Boolean = false
            private set

        override fun abiVersion(): UInt = actualVersion

        override fun close() {
            closed = true
        }
    }
}
