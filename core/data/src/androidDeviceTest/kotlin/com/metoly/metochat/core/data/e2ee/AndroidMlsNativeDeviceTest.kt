package com.metoly.metochat.core.data.e2ee

import android.content.Context
import android.util.Base64
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Instant

/**
 * Manual, offline device smoke: synthetic UUIDs in an isolated no-backup test directory and
 * Keystore namespace. Never reads a user's session, modifies live MLS state or calls Supabase.
 * A passing test is NOT end-to-end E2EE, independent identity verification or a release signoff.
 */
@RunWith(AndroidJUnit4::class)
internal class AndroidMlsNativeDeviceTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val root: File get() = File(context.noBackupFilesDir, "mls-native-device-tests")
    private val aliasPrefix = "metochat.mls.device-tests"

    private fun fixture(
        owner: String = UUID.randomUUID().toString(),
        directory: File = root,
    ): TestInstallation {
        val device = UUID.randomUUID().toString()
        val vault = AndroidMlsKeyVault(context, directory, aliasPrefix)
        return TestInstallation(owner, device, vault, AndroidMlsSessionBridge(context, { device }, vault))
    }

    @Test
    fun missingJniOperationFailsClosedWithoutCrashingOrLeakingLinkerDetails() {
        val failure = assertThrows(IllegalStateException::class.java) {
            requireAndroidMlsNativeLibrary {
                throw UnsatisfiedLinkError("No implementation found: private APK path")
            }
        }
        assertEquals("Incompatible MLS native operation set", failure.message)
        assertNull(failure.cause)
        // An ABI mismatch is also a refusal; never retry an older native entrypoint.
        val incompatible = assertThrows(IllegalStateException::class.java) {
            requireAndroidMlsNativeLibrary { check(false) { "Incompatible MLS native operation set" } }
        }
        assertEquals("Incompatible MLS native operation set", incompatible.message)
        assertEquals(1, MlsNativeJni().operationSetVersion())
    }

    // JUnit 4 requires void test methods; runBlocking must not infer a return value from the last expression.
    @Test
    fun keystoreSqlcipherIdentityPackagesAndDraftSurviveRestart(): Unit = runBlocking {
        val test = fixture()
        with(test) {
            try {
                assertNull(bridge.signatureKey(owner, device))
                bridge.provisionForRegisteredDevice(owner, device)
                val signer = requireNotNull(bridge.signatureKey(owner, device))
                assertEquals(32, signer.size)
                val database = File(root, "$owner/$device.db")
                assertTrue(database.isFile)
                val header = database.inputStream().use { input ->
                    ByteArray(16).also { java.io.DataInputStream(input).readFully(it) }.decodeToString()
                }
                assertFalse("SQLCipher must not produce a plaintext SQLite header",
                    header.startsWith("SQLite format 3"))

                val first = MlsPinnedDevice(device, signer)
                assertEquals(MlsDirectoryObservation.FirstObservedUnverified,
                    bridge.observeDirectory(owner, owner, 1, listOf(first)))
                val peer = UUID.randomUUID().toString()
                assertEquals(MlsDirectoryObservation.FirstObservedUnverified,
                    bridge.observeDirectory(owner, peer, 1, listOf(first)))
                assertEquals(MlsDirectoryObservation.UnchangedUnverified,
                    bridge.observeDirectory(owner, peer, 2, listOf(first)))
                val changed = MlsPinnedDevice(device, signer.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() })
                assertEquals(MlsDirectoryObservation.Changed,
                    bridge.observeDirectory(owner, peer, 3, listOf(changed)))
                assertEquals(MlsDirectoryObservation.Rollback,
                    bridge.observeDirectory(owner, peer, 1, listOf(first)))

                val now = Instant.fromEpochSeconds(1_900_000_000)
                bridge.generatePackages(owner, device, 1, now, Instant.fromEpochSeconds(1_900_086_400))
                val before = bridge.unpublishedPackages(owner, device, now)
                assertEquals(1, before.size)
                assertEquals(32, before.single().reference.size)
                assertTrue(before.single().wire.size in 32..32768)

                bridge.close()
                val reopened = AndroidMlsSessionBridge(context, { device }, vault)
                try {
                    assertArrayEquals(signer, reopened.signatureKey(owner, device))
                    val after = reopened.unpublishedPackages(owner, device, now)
                    assertEquals(1, after.size)
                    assertArrayEquals(before.single().reference, after.single().reference)
                    assertArrayEquals(before.single().wire, after.single().wire)
                } finally {
                    reopened.eraseOwner(owner, device)
                }
                assertNull(bridge.signatureKey(owner, device))
            } finally {
                bridge.eraseOwner(owner, device)
            }
        }
    }

    @Test
    fun missingKeystoreKeyAndPartialIdentityNeverRegenerate(): Unit = runBlocking {
        val test = fixture()
        with(test) {
            try {
                bridge.provisionForRegisteredDevice(owner, device)
                bridge.close()
                val db = File(root, "$owner/$device.db")
                val before = db.readBytes()
                val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val alias = "$aliasPrefix.$owner.$device"
                assertTrue(store.containsAlias(alias))
                store.deleteEntry(alias)
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { bridge.signatureKey(owner, device) }
                }
                assertArrayEquals(before, db.readBytes())
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { bridge.provisionForRegisteredDevice(owner, device) }
                }
            } finally {
                bridge.eraseOwner(owner, device)
            }
        }

        val partial = fixture()
        with(partial) {
            try {
                val marker = File(root, "$owner/$device.key")
                assertTrue(marker.parentFile!!.mkdirs())
                assertTrue(marker.createNewFile())
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { bridge.signatureKey(owner, device) }
                }
            } finally {
                bridge.eraseOwner(owner, device)
            }
        }
    }

    @Test
    fun wrongInstallationAndOwnerCannotOpenExistingStore(): Unit = runBlocking {
        val test = fixture()
        with(test) {
            try {
                bridge.provisionForRegisteredDevice(owner, device)
                bridge.close()
                val otherOwner = UUID.randomUUID().toString()
                val otherDevice = UUID.randomUUID().toString()
                assertNull(bridge.signatureKey(otherOwner, device))
                val wrongDevice = AndroidMlsSessionBridge(context, { otherDevice }, vault)
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { wrongDevice.signatureKey(owner, otherDevice) }
                }
                // Even with a correct handle, a different owner in the v2 request is refused.
                val forged = JSONObject().put("owner_id", otherOwner).put("operation", "pending")
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { bridge.execute(owner, forged.toString().encodeToByteArray()) }
                }
            } finally {
                bridge.eraseOwner(owner, device)
            }
        }
    }

    @Test
    fun nativeOwnerWipeErasesAllAccountsBeforeAnAccountSwitch(): Unit = runBlocking {
        val isolated = File(root, "signout-${UUID.randomUUID()}")
        val first = fixture(directory = isolated)
        val second = fixture(directory = isolated)
        try {
            first.bridge.provisionForRegisteredDevice(first.owner, first.device)
            second.bridge.provisionForRegisteredDevice(second.owner, second.device)
            second.bridge.close()
            assertTrue(File(isolated, "${first.owner}/${first.device}.db").isFile)
            assertTrue(File(isolated, "${second.owner}/${second.device}.db").isFile)
            first.bridge.eraseAll()
            assertNull(first.bridge.signatureKey(first.owner, first.device))
            assertNull(second.bridge.signatureKey(second.owner, second.device))
            assertFalse(isolated.exists())
        } finally {
            first.bridge.eraseOwner(first.owner, first.device)
            second.bridge.eraseOwner(second.owner, second.device)
            assertTrue(isolated.deleteRecursively())
        }
    }

    @Test
    fun signOutRotatesInstallationBeforeCreatingANewSigner(): Unit = runBlocking {
        val isolated = File(root, "rotate-${UUID.randomUUID()}")
        val original = fixture(directory = isolated)
        val replacementId = UUID.randomUUID().toString()
        var nextId = replacementId
        val rotating = AndroidMlsSessionBridge(context, { original.device }, original.vault,
            rotateInstallation = { nextId.also { nextId = UUID.randomUUID().toString() } })
        try {
            rotating.provisionForRegisteredDevice(original.owner, original.device)
            val oldSigner = requireNotNull(rotating.signatureKey(original.owner, original.device))
            rotating.eraseAll()
            assertFalse(isolated.exists())
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { rotating.signatureKey(original.owner, original.device) }
            }
            assertNull(rotating.signatureKey(original.owner, replacementId))
            rotating.provisionForRegisteredDevice(original.owner, replacementId)
            val replacement = requireNotNull(rotating.signatureKey(original.owner, replacementId))
            assertFalse(oldSigner.contentEquals(replacement))
        } finally {
            rotating.eraseAll()
            assertTrue(isolated.deleteRecursively())
        }
    }

    @Test
    fun threeIsolatedInstallationsJoinAndOpenTheSameEpochOneWire(): Unit = runBlocking {
        // Three *local test stores* emulate independent installations. The production adapter
        // still refuses sends until independently verified; this test directly exercises the
        // isolated ABI and makes no claim about a real server or a default send policy.
        val base = File(root, "three-devices-${UUID.randomUUID()}")
        val alice = fixture(directory = File(base, "alice"))
        val bobOwner = UUID.randomUUID().toString()
        val bobPhone = fixture(owner = bobOwner, directory = File(base, "phone"))
        val bobTablet = fixture(owner = bobOwner, directory = File(base, "tablet"))
        val devices = listOf(alice, bobPhone, bobTablet)
        try {
            devices.forEach { it.bridge.provisionForRegisteredDevice(it.owner, it.device) }
            val keys = devices.map { requireNotNull(it.bridge.signatureKey(it.owner, it.device)) }
            val alicePin = MlsPinnedDevice(alice.device, keys[0])
            val bobPins = listOf(MlsPinnedDevice(bobPhone.device, keys[1]),
                MlsPinnedDevice(bobTablet.device, keys[2]))
            devices.forEach { installation ->
                assertEquals(MlsDirectoryObservation.FirstObservedUnverified,
                    installation.bridge.observeDirectory(installation.owner, alice.owner, 4, listOf(alicePin)))
                assertEquals(MlsDirectoryObservation.FirstObservedUnverified,
                    installation.bridge.observeDirectory(installation.owner, bobOwner, 7, bobPins))
            }
            val roster = JSONArray()
                .put(member(alice, keys[0], 4))
                .put(member(bobPhone, keys[1], 7))
                .put(member(bobTablet, keys[2], 7))
            val verified = JSONObject().put("operation", "verify_directory").put("roster", roster)
            devices.forEach { installation ->
                val observation = objectResult(installation, JSONObject(verified.toString()))
                assertTrue(observation.getBoolean("matches_first_observed"))
                assertFalse(observation.getBoolean("independently_verified"))
            }

            val now = Instant.fromEpochSeconds(System.currentTimeMillis() / 1000)
            val expiry = Instant.fromEpochSeconds(now.epochSeconds + 3600)
            bobPhone.bridge.generatePackages(bobOwner, bobPhone.device, 1, now, expiry)
            bobTablet.bridge.generatePackages(bobOwner, bobTablet.device, 1, now, expiry)
            val phonePackage = bobPhone.bridge.unpublishedPackages(bobOwner, bobPhone.device, now).single()
            val tabletPackage = bobTablet.bridge.unpublishedPackages(bobOwner, bobTablet.device, now).single()
            val claimed = JSONArray()
                .put(claim(bobPhone, keys[1], 7, phonePackage))
                .put(claim(bobTablet, keys[2], 7, tabletPackage))
            val conversation = UUID.randomUUID().toString()
            val bootstrap = UUID.randomUUID().toString()
            val prepare = JSONObject().put("operation", "prepare_initial")
                .put("conversation_id", conversation).put("bootstrap_id", bootstrap)
                .put("membership_revision", 5).put("roster", roster).put("claimed", claimed)
            val prepared = objectResult(alice, prepare).getJSONObject("prepared")
            val reloaded = objectResult(alice,
                JSONObject().put("operation", "load_initial").put("conversation_id", conversation))
                .getJSONObject("prepared")
            assertEquals(prepared.getString("welcome_wire"), reloaded.getString("welcome_wire"))
            assertEquals(2, prepared.getJSONArray("recipients").length())

            fun welcome(packageEntry: MlsLocallyPreparedPackage) =
                JSONObject().put("conversation_id", conversation).put("bootstrap_id", bootstrap)
                    .put("sender_id", alice.owner).put("sender_device_id", alice.device)
                    .put("group_id", prepared.getString("group_id")).put("epoch", 1)
                    .put("membership_revision", 5).put("roster", prepared.getJSONArray("roster"))
                    .put("recipients", prepared.getJSONArray("recipients"))
                    .put("welcome_wire", prepared.getString("welcome_wire"))
                    .put("wire_version", 1).put("package_ref", encode(packageEntry.reference))
                    .put("created_at", now.toString()).put("acknowledged_at", JSONObject.NULL)

            val phoneWelcome = welcome(phonePackage)
            val tamperedGroup = Base64.decode(prepared.getString("group_id"), Base64.DEFAULT)
                .also { it[0] = (it[0].toInt() xor 1).toByte() }
            assertThrows(IllegalStateException::class.java) {
                runBlocking { objectResult(bobPhone, JSONObject().put("operation", "accept_initial")
                    .put("welcome", JSONObject(phoneWelcome.toString()).put("group_id", encode(tamperedGroup)))) }
            }
            assertTrue(objectResult(bobPhone, JSONObject().put("operation", "accept_initial")
                .put("welcome", phoneWelcome)).getBoolean("joined"))
            assertTrue(objectResult(bobTablet, JSONObject().put("operation", "accept_initial")
                .put("welcome", welcome(tabletPackage))).getBoolean("joined"))
            assertTrue(objectResult(bobPhone, JSONObject().put("operation", "accept_initial")
                .put("welcome", phoneWelcome)).getBoolean("already_stored"))
            devices.forEach { installation ->
                assertEquals("true", rawResult(installation,
                    JSONObject().put("operation", "has_group").put("conversation_id", conversation)))
            }

            val client = UUID.randomUUID().toString()
            val content = SealedContent.encode(MessageContent.Text("isolated native device smoke"),
                SealedContent.Context(conversation, client))
            val attempt = objectResult(alice, JSONObject().put("operation", "prepare_content")
                .put("conversation_id", conversation).put("client_id", client)
                .put("content", encode(content)).put("enabled", true)
                .put("group_id", prepared.getString("group_id"))
                .put("epoch", 1).put("membership_revision", 5)).getJSONObject("prepared")
            val same = objectResult(alice, JSONObject().put("operation", "prepared_for_content")
                .put("conversation_id", conversation).put("client_id", client)
                .put("content", encode(content))).getJSONObject("prepared")
            assertEquals(attempt.getString("wire"), same.getString("wire"))
            val row = JSONObject().put("id", UUID.randomUUID().toString())
                .put("conversation_id", conversation).put("client_id", client)
                .put("sender_id", alice.owner).put("sender_device_id", alice.device)
                .put("group_id", prepared.getString("group_id"))
                .put("epoch", 1).put("membership_revision", 5).put("wire_version", 1)
                .put("wire", attempt.getString("wire")).put("roster", attempt.getJSONArray("roster"))
                .put("created_at_us", now.epochSeconds * 1_000_000).put("delivery_order", 91)
            val tamperedWire = Base64.decode(attempt.getString("wire"), Base64.DEFAULT)
                .also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            assertThrows(IllegalStateException::class.java) {
                runBlocking { objectResult(bobPhone, JSONObject().put("operation", "stage")
                    .put("row", JSONObject(row.toString()).put("wire", encode(tamperedWire)))) }
            }
            assertEquals("null", rawResult(bobPhone,
                JSONObject().put("operation", "cursor").put("conversation_id", conversation)))
            devices.forEach { installation ->
                val stage = JSONObject().put("operation", "stage").put("row", row)
                val opened = objectResult(installation, stage)
                assertArrayEquals(content, Base64.decode(opened.getString("content"), Base64.DEFAULT))
                assertEquals(alice.owner, opened.getString("sender_id"))
                val complete = objectResult(installation,
                    JSONObject().put("operation", "complete").put("row", row))
                assertEquals(opened.getString("content"), complete.getString("content"))
                val cursor = objectResult(installation,
                    JSONObject().put("operation", "cursor").put("conversation_id", conversation))
                assertEquals(91L, cursor.getLong("delivery_order"))
            }
            val history = JSONArray(rawResult(bobPhone, JSONObject().put("operation", "history")
                .put("conversation_id", conversation).put("before_created_at_us", JSONObject.NULL)
                .put("before_message_id", JSONObject.NULL).put("limit", 10)))
            assertEquals(1, history.length())
            assertArrayEquals(content, Base64.decode(history.getJSONObject(0).getString("content"), Base64.DEFAULT))

            val draft = encode("only in SQLCipher after join".encodeToByteArray())
            assertEquals("true", rawResult(bobPhone, JSONObject().put("operation", "save_draft")
                .put("conversation_id", conversation).put("content", draft)))
            bobPhone.bridge.close()
            val reopened = AndroidMlsSessionBridge(context, { bobPhone.device }, bobPhone.vault)
            try {
                val response = rawResult(bobPhone.copy(bridge = reopened),
                    JSONObject().put("operation", "read_draft").put("conversation_id", conversation))
                assertEquals(draft, JSONObject("{\"value\":$response}").getString("value"))
            } finally { reopened.close() }
        } finally {
            devices.forEach { it.bridge.eraseOwner(it.owner, it.device) }
            // Only this run's isolated, synthetic test directory is removed.
            assertTrue(base.deleteRecursively())
        }
    }

    private fun member(device: TestInstallation, signature: ByteArray, revision: Int) =
        JSONObject().put("user_id", device.owner).put("device_id", device.device)
            .put("revision", revision).put("signature_key", encode(signature))
            .put("credential_identity", "metochat:mls:v1:${device.owner}:${device.device}")

    private fun claim(
        device: TestInstallation, signature: ByteArray, revision: Int,
        entry: MlsLocallyPreparedPackage,
    ) = JSONObject().put("package_ref", encode(entry.reference))
        .put("key_package", encode(entry.wire)).put("expires_at", entry.expiresAt.toString())
        .put("signature_key", encode(signature))
        .put("credential_identity", "metochat:mls:v1:${device.owner}:${device.device}")
        .put("revision", revision)

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private suspend fun rawResult(device: TestInstallation, request: JSONObject): String {
        request.put("owner_id", device.owner)
        return device.bridge.execute(device.owner, request.toString().encodeToByteArray()).decodeToString()
    }

    private suspend fun objectResult(device: TestInstallation, request: JSONObject): JSONObject =
        JSONObject(rawResult(device, request))

    private data class TestInstallation(
        val owner: String,
        val device: String,
        val vault: AndroidMlsKeyVault,
        val bridge: AndroidMlsSessionBridge,
    )
}
