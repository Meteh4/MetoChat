@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.user.IosProtectedLocalStorage
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSData
import platform.posix.memcpy

/** Offline, synthetic, isolated namespace. Never accesses an app session or production vault. */
internal class IosMlsNativeSmokeTest {
    private val owner = Uuid.random().toString()
    private val device = Uuid.random().toString()
    private val root = "${IosProtectedLocalStorage.base}/mls-native-test-${Uuid.random()}"
    private val keychain = IosMlsKeychain("com.metoly.metochat.mls.test.${Uuid.random()}")
    private val vault = IosMlsKeyVault(root, keychain)
    private val bridge = IosMlsSessionBridge({ device }, vault)

    @Test
    fun keychainSqlcipherSignerAndExactPackagesSurviveColdReopen(): Unit = runBlocking {
        withTestVault {
            assertNull(bridge.signatureKey(owner, device))
            bridge.provisionForRegisteredDevice(owner, device)
            val signer = assertNotNull(bridge.signatureKey(owner, device))
            assertEquals(32, signer.size)
            val database = "$root/$owner/$device.db"
            assertTrue(IosProtectedLocalStorage.isRegularFile(database))
            val raw = assertNotNull(IosProtectedLocalStorage.manager.contentsAtPath(database))
            val prefix = ByteArray(16)
            prefix.usePinned { memcpy(it.addressOf(0), raw.bytes, 16uL) }
            assertFalse(prefix.decodeToString().startsWith("SQLite format 3"))
            assertEquals(MlsDirectoryObservation.FirstObservedUnverified,
                bridge.observeDirectory(owner, owner, 1, listOf(MlsPinnedDevice(device, signer))))
            // The same native handle must also serve v2 and release its private JSON buffer.
            val request = """{"owner_id":"$owner","operation":"has_group","conversation_id":"${Uuid.random()}"}"""
                .encodeToByteArray()
            assertEquals("false", bridge.execute(owner, request).decodeToString())
            val now = Instant.fromEpochSeconds(1_900_000_000)
            bridge.generatePackages(owner, device, 1, now, Instant.fromEpochSeconds(1_900_086_400))
            val pending = bridge.unpublishedPackages(owner, device, now).single()
            assertEquals(32, pending.reference.size)
            assertTrue(pending.wire.size in 32..32768)

            bridge.close()
            val reopened = IosMlsSessionBridge({ device }, vault)
            try {
                assertContentEquals(signer, reopened.signatureKey(owner, device))
                val again = reopened.unpublishedPackages(owner, device, now).single()
                assertContentEquals(pending.reference, again.reference)
                assertContentEquals(pending.wire, again.wire)
                val key = assertNotNull(vault.open(owner, device)).key
                try {
                    val wrong = ByteArray(32) { 0x41 }
                    assertFailsWith<IllegalStateException> {
                        IosMlsNative().open(database, nativeMlsUuidBytes(owner), device, wrong)
                    }
                    assertFailsWith<IllegalStateException> { vault.open(Uuid.random().toString(), device) }
                } finally { key.fill(0) }
            } finally { reopened.close() }
        }
    }

    @Test
    fun deletedKeychainItemAndPartialReservationNeverRegenerate(): Unit = runBlocking {
        withTestVault {
            bridge.provisionForRegisteredDevice(owner, device)
            bridge.close()
            keychain.erase("$owner.$device")
            assertBlocked { bridge.signatureKey(owner, device) }
            assertBlocked { bridge.provisionForRegisteredDevice(owner, device) }
        }

        val secondOwner = Uuid.random().toString()
        val marker = "$root/$secondOwner/$device.reserved"
        withTestVault {
            IosProtectedLocalStorage.ensureDirectory(root)
            IosProtectedLocalStorage.ensureDirectory("$root/$secondOwner")
            assertTrue(IosProtectedLocalStorage.manager.createFileAtPath(marker, NSData(), null))
            assertBlocked { bridge.signatureKey(secondOwner, device) }
            assertBlocked { bridge.provisionForRegisteredDevice(secondOwner, device) }
        }
    }

    @Test
    fun serviceScopedErasureClearsOrphanedKeysAndReservations(): Unit = runBlocking {
        withTestVault {
            bridge.provisionForRegisteredDevice(owner, device)
            bridge.eraseAll()
            assertFalse(keychain.hasAny())
            assertFalse(IosProtectedLocalStorage.manager.fileExistsAtPath(root))
            assertNull(bridge.signatureKey(owner, device))
        }
    }

    /** Always clean up the isolated fixture, but report the original failure before cleanup. */
    private suspend fun withTestVault(block: suspend () -> Unit) {
        var failure: Throwable? = null
        try { block() } catch (error: Throwable) { failure = error }
        try { bridge.close() } catch (error: Throwable) {
            if (failure == null) failure = error else failure.addSuppressed(error)
        }
        try { vault.eraseAll() } catch (error: Throwable) {
            if (failure == null) failure = error else failure.addSuppressed(error)
        }
        failure?.let { throw it }
    }

    private suspend fun assertBlocked(block: suspend () -> Unit) {
        var blocked = false
        try { block() } catch (_: IllegalStateException) { blocked = true }
        assertTrue(blocked, "A missing/partial native identity must block rather than regenerate")
    }
}
