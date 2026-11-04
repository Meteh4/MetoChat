@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.user.IosProtectedLocalStorage
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsReceivedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.io.encoding.Base64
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

    /** Simulator-only two-installation fixture. It exercises the real iOS C ABI/Keychain/SQLCipher
     * path with disposable keys, never an auth session or live relay. Passing is not evidence of
     * Android-to-iOS interoperability or a successful production-device message delivery. */
    @Test
    fun lateWelcomeOpensProtectedGroupTitleAndDirectReplyAfterColdReopen(): Unit = runBlocking {
        withTestVault {
            val peer = Uuid.random().toString()
            val peerDevice = Uuid.random().toString()
            val peerVault = IosMlsKeyVault("$root-peer",
                IosMlsKeychain("com.metoly.metochat.mls.test.${Uuid.random()}"))
            val peerBridge = IosMlsSessionBridge({ peerDevice }, peerVault)
            try {
                bridge.provisionForRegisteredDevice(owner, device)
                peerBridge.provisionForRegisteredDevice(peer, peerDevice)
                val ownStore = NativeMlsSessionAdapter(bridge, FakeLocalDataOwner(owner))
                val peerStore = NativeMlsSessionAdapter(peerBridge, FakeLocalDataOwner(peer))
                val roster = listOf(owner to (device to bridge.signatureKey(owner, device)),
                    peer to (peerDevice to peerBridge.signatureKey(peer, peerDevice)))
                    .map { (userId, pair) ->
                        val (id, key) = pair
                        MlsWireRecipientDto(userId, 1, id, Base64.Default.encode(assertNotNull(key)),
                            "metochat:mls:v1:$userId:$id")
                    }.sortedWith(compareBy(MlsWireRecipientDto::userId, MlsWireRecipientDto::deviceId))
                val group = Uuid.random().toString()
                val direct = Uuid.random().toString()
                for (conversation in listOf(group, direct)) {
                    assertTrue(ownStore.verifyDirectory(owner, conversation, device, roster))
                    assertTrue(peerStore.verifyDirectory(peer, conversation, peerDevice, roster))
                }
                val now = Instant.fromEpochSeconds(1_900_000_000)
                peerBridge.generatePackages(peer, peerDevice, 2, now,
                    Instant.fromEpochSeconds(now.epochSeconds + 86_400))
                val packages = peerBridge.unpublishedPackages(peer, peerDevice, now)
                assertEquals(2, packages.size)

                suspend fun join(conversation: String, packageIndex: Int): MlsReceivedWelcomeDto {
                    val packageRow = packages[packageIndex]
                    val recipient = roster.single { it.userId == peer }
                    val prepared = ownStore.prepareInitial(owner, conversation, Uuid.random().toString(),
                        device, 1, roster, listOf(MlsClaimedKeyPackageDto(
                            Base64.Default.encode(packageRow.reference), Base64.Default.encode(packageRow.wire),
                            packageRow.expiresAt.toString(), recipient.signatureKey!!,
                            recipient.credentialIdentity!!, recipient.revision,
                        )))
                    return MlsReceivedWelcomeDto(conversation, prepared.prepared.bootstrapId, owner,
                        device, prepared.prepared.groupId, 1, 1, roster, prepared.prepared.recipients,
                        prepared.prepared.welcomeWire, 1, prepared.prepared.recipients.single().packageRef,
                        now)
                }

                val groupWelcome = join(group, 0)
                val titleClient = Uuid.random().toString()
                val title = "Protected group name"
                val titlePayload = SealedContent.encodeMls(MessageContent.System(GroupMembershipEvent(
                    GroupMembershipEvent.Kind.TitleChanged, "", "", title,
                )), SealedContent.Context(group, titleClient))
                val groupState = MlsConversationStateDto(true, groupWelcome.groupId, 1, 1, roster)
                val preparedTitle = ownStore.prepareContent(owner, group, titleClient, titlePayload, groupState)
                val titleRow = MlsApplicationMessageDto(Uuid.random().toString(), group, owner,
                    device, titleClient, groupWelcome.groupId, 1, 1, 1, preparedTitle.prepared.wire,
                    roster, now, 26, senderWasGroupAdmin = true)
                assertFalse(peerStore.hasLocalGroup(peer, group))
                assertTrue(peerStore.acceptInitial(peer, peerDevice, groupWelcome))
                assertTrue(peerStore.hasLocalGroup(peer, group))
                assertContentEquals(titlePayload, peerStore.stage(peer, titleRow).content)
                peerStore.complete(peer, titleRow)
                assertEquals(title, (peerStore.indexedGroupTitle(peer, group)
                    ?.toVisibleMessage(group)?.content as? MessageContent.System)?.event?.newTitle)
                assertEquals(26L, peerStore.receiveCursor(peer, group)?.deliveryOrder)

                val directWelcome = join(direct, 1)
                assertTrue(peerStore.acceptInitial(peer, peerDevice, directWelcome))
                val replyClient = Uuid.random().toString()
                val replyPayload = SealedContent.encodeMls(MessageContent.Text("private reply"),
                    SealedContent.Context(direct, replyClient))
                val preparedReply = peerStore.prepareContent(peer, direct, replyClient, replyPayload,
                    MlsConversationStateDto(true, directWelcome.groupId, 1, 1, roster))
                val reply = MlsApplicationMessageDto(Uuid.random().toString(), direct, peer,
                    peerDevice, replyClient, directWelcome.groupId, 1, 1, 1,
                    preparedReply.prepared.wire, roster, now, 31)
                assertContentEquals(replyPayload, ownStore.stage(owner, reply).content)
                ownStore.complete(owner, reply)
                assertEquals(31L, ownStore.receiveCursor(owner, direct)?.deliveryOrder)

                peerBridge.close()
                val coldPeer = IosMlsSessionBridge({ peerDevice }, peerVault)
                try {
                    val reopened = NativeMlsSessionAdapter(coldPeer, FakeLocalDataOwner(peer))
                    assertTrue(reopened.hasLocalGroup(peer, group))
                    assertEquals(title, (reopened.indexedGroupTitle(peer, group)
                        ?.toVisibleMessage(group)?.content as? MessageContent.System)?.event?.newTitle)
                } finally { coldPeer.close() }
            } finally {
                peerBridge.close()
                peerVault.eraseAll()
            }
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
