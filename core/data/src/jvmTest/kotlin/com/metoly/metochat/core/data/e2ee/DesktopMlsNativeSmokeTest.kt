package com.metoly.metochat.core.data.e2ee

import java.nio.file.Files
import java.nio.file.Path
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
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** Offline macOS native smoke. Never opens or erases the product vault or Keychain service. */
internal class DesktopMlsNativeSmokeTest {
    @Test
    fun keychainSqlcipherSignerAndExactPackagesSurviveColdReopen(): Unit = runBlocking {
        requireMac()
        withFixture {
            assertNull(bridge.signatureKey(owner, device))
            bridge.provisionForRegisteredDevice(owner, device)
            val signer = assertNotNull(bridge.signatureKey(owner, device))
            assertEquals(32, signer.size)
            val database = root.resolve(owner).resolve("$device.db")
            assertTrue(Files.isRegularFile(database))
            val prefix = Files.newInputStream(database).use { it.readNBytes(16) }
            assertEquals(16, prefix.size)
            assertFalse(prefix.contentEquals("SQLite format 3\u0000".encodeToByteArray()))
            assertEquals(MlsDirectoryObservation.FirstObservedUnverified,
                bridge.observeDirectory(owner, owner, 1, listOf(MlsPinnedDevice(device, signer))))
            // The same handle must serve v2 and release its private JSON result buffer.
            val request = """{"owner_id":"$owner","operation":"has_group","conversation_id":"${Uuid.random()}"}"""
                .encodeToByteArray()
            assertEquals("false", bridge.execute(owner, request).decodeToString())
            val now = Instant.fromEpochSeconds(1_900_000_000)
            bridge.generatePackages(owner, device, 1, now, Instant.fromEpochSeconds(1_900_086_400))
            val pending = bridge.unpublishedPackages(owner, device, now).single()
            assertEquals(32, pending.reference.size)
            assertTrue(pending.wire.size in 32..32768)

            bridge.close()
            val reopened = DesktopMlsSessionBridge({ device }, vault)
            try {
                assertContentEquals(signer, reopened.signatureKey(owner, device))
                val again = reopened.unpublishedPackages(owner, device, now).single()
                assertContentEquals(pending.reference, again.reference)
                assertContentEquals(pending.wire, again.wire)
                val wrong = ByteArray(32) { 0x41 }
                val ownerBytes = nativeMlsUuidBytes(owner)
                try {
                    assertFailsWith<IllegalStateException> {
                        MlsNativeJni().open(database.toString().toByteArray(Charsets.UTF_8),
                            ownerBytes, device.toByteArray(Charsets.US_ASCII), wrong)
                    }
                    assertFailsWith<IllegalStateException> { vault.open(Uuid.random().toString(), device) }
                } finally {
                    wrong.fill(0)
                    ownerBytes.fill(0)
                }
            } finally { reopened.close() }
        }
    }

    @Test
    fun missingKeyAndPartialReservationNeverRegenerate(): Unit = runBlocking {
        requireMac()
        withFixture {
            bridge.provisionForRegisteredDevice(owner, device)
            bridge.close()
            // Erase ONLY this fixture's randomly named service; the DB remains to test key loss.
            DesktopMlsMacKeychain(service).eraseAll()
            assertFalse(DesktopMlsMacKeychain(service).hasAny())
            assertBlocked { bridge.signatureKey(owner, device) }
            assertBlocked { bridge.provisionForRegisteredDevice(owner, device) }
        }
        withFixture {
            Files.createDirectories(root.resolve(owner))
            Files.createFile(root.resolve(owner).resolve("$device.reserved"))
            assertBlocked { bridge.signatureKey(owner, device) }
            assertBlocked { bridge.provisionForRegisteredDevice(owner, device) }
        }
    }

    @Test
    fun serviceScopedErasureRemovesOnlyTheIsolatedIdentity(): Unit = runBlocking {
        requireMac()
        withFixture {
            val first = this
            bridge.provisionForRegisteredDevice(owner, device)
            withFixture {
                bridge.provisionForRegisteredDevice(owner, device)
                first.bridge.eraseAll()
                assertFalse(DesktopMlsMacKeychain(first.service).hasAny())
                assertFalse(Files.exists(first.root))
                // Erasing one synthetic Keychain service must not erase another one.
                assertTrue(DesktopMlsMacKeychain(service).hasAny())
                assertEquals(32, assertNotNull(bridge.signatureKey(owner, device)).size)
            }
            assertNull(bridge.signatureKey(owner, device))
        }
    }

    private fun requireMac() {
        assumeTrue("Requires the macOS login Keychain", System.getProperty("os.name")
            .startsWith("Mac", ignoreCase = true))
    }

    private data class Fixture(
        val root: Path,
        val service: String,
        val owner: String,
        val device: String,
        val vault: DesktopMlsKeyVault,
        val bridge: DesktopMlsSessionBridge,
    )

    /** Cleanup is service-scoped and preserves the first failure if cleanup also fails. */
    private suspend fun withFixture(block: suspend Fixture.() -> Unit) {
        val parent = Files.createTempDirectory("metochat-mls-native-test-")
        val root = parent.resolve("mls-native")
        val service = DESKTOP_MLS_TEST_SERVICE_PREFIX + Uuid.random().toString()
        val owner = Uuid.random().toString()
        val device = Uuid.random().toString()
        var vault: DesktopMlsKeyVault? = null
        var bridge: DesktopMlsSessionBridge? = null
        var failure: Throwable? = null
        fun remember(error: Throwable) {
            val previous = failure
            if (previous == null) failure = error else previous.addSuppressed(error)
        }
        try {
            val created = DesktopMlsKeyVault(root, serviceName = service)
            vault = created
            val session = DesktopMlsSessionBridge({ device }, created)
            bridge = session
            Fixture(root, service, owner, device, created, session).block()
        } catch (error: Throwable) { remember(error) }
        try { bridge?.close() } catch (error: Throwable) { remember(error) }
        try { vault?.eraseAll() } catch (error: Throwable) { remember(error) }
        try {
            check(parent.toFile().deleteRecursively()) { "MLS isolated test directory cleanup failed" }
        } catch (error: Throwable) { remember(error) }
        failure?.let { throw it }
    }

    private suspend fun assertBlocked(block: suspend () -> Unit) {
        var blocked = false
        try { block() } catch (_: IllegalStateException) { blocked = true }
        assertTrue(blocked, "A missing or partial native identity must block rather than regenerate")
    }
}
