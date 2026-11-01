@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.conversation.MlsNativePreviewOpener
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationRemote
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.FakePendingReadDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.data.media.FileKitLocalFileStore
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** A legacy RPC must not be invoked when the group title/roster has no MLS implementation. */
internal class OfflineFirstGroupCreationSecurityTest {
    private val userId = "11111111-1111-1111-1111-111111111111"
    private val chatId = ConversationId("22222222-2222-2222-2222-222222222222")
    private val owner = FakeLocalDataOwner(userId)
    private val network = FakeNetworkMonitor(true)
    private val routingRemote = FakeMlsRoutingRemoteDataSource()
    private val cached = FakeConversationDao()

    private fun TestScope.repository(
        nativeGroups: MlsNativeApplicationStore? = null,
        nativePreviews: MlsNativePreviewOpener? = null,
    ) = OfflineFirstGroupRepository(
        remote = NoGroupRemote(), // Every legacy group RPC throws if accidentally invoked.
        media = FakeMediaRemoteDataSource(),
        files = FileKitLocalFileStore(),
        imageCompressor = ImageCompressor { bytes, _, _, _ -> bytes },
        conversationsRemote = FakeConversationRemote(rows = { emptyList() }),
        conversations = cached,
        messages = FakeMessageDao(), outbox = FakeOutboxDao(), drafts = FakeComposerDraftDao(),
        pendingReads = FakePendingReadDao(), pagingStates = FakePagingStateDao(),
        transactions = ImmediateTransactions, owner = owner, network = network,
        applicationScope = backgroundScope,
        mlsRouting = MlsRoutingGate(routingRemote, owner),
        nativeGroups = nativeGroups,
        nativePreviews = nativePreviews,
    )

    @Test
    fun titleNeverReachesLegacyGroupCreationRpc() = runTest {
        val repo = repository()
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.createGroup("Private family plans", listOf(UserId("friend"))))
        assertEquals(AppResult.Failure(GroupError.InvalidTitle), repo.createGroup("  ", listOf(UserId("friend"))))
        assertEquals(emptyList(), cached.rows.value.values.toList())
    }

    @Test
    fun aLocalMlsGroupOrLockedVaultBlocksLegacyGroupMutationsDespiteServerLegacyClaim() = runTest {
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        val repo = repository(native)
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.renameGroup(chatId, "Private family name"))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.addMembers(chatId, listOf(UserId("new member"))))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.removeGroupPhoto(chatId))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.leaveGroup(chatId))
        native.localGroupError = true
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.renameGroup(chatId, "Still private"))
        assertEquals(emptyList(), cached.rows.value.values.toList())
    }

    @Test
    fun groupListOpensTheAuthenticatedPreviewButRoomRetainsOnlyItsOriginalRow() = runTest {
        network.isOnline.value = false
        cached.store(chatId.value, activityMicros = 1_000, kind = "group")
        val original = cached.get(chatId.value)!!
        cached.upsert(listOf(original.copy(
            lastMessageId = "legacy-id", lastMessageSenderId = userId,
            lastMessageKind = "Text", lastMessageText = "untrusted server title",
            lastMessageSentMicros = 1_000,
        )))
        val native = FakeMlsApplicationStore(userId, "test-device", "test-group")
        val row = FakeMlsApplicationRemote(userId, "test-group").row(
            "native-group-message", "native-client", chatId.value, userId,
        )
        native.incomingContent[row.id] = SealedContent.encodeMls(
            MessageContent.Text("opened group line"), SealedContent.Context(chatId.value, row.clientId),
        )
        native.stage(userId, row)
        native.complete(userId, row)
        val e2ee = E2eeKeyManager(CryptoPlatform(), FakeDeviceKeyRemoteDataSource(),
            cached::get, FakeMetadataDao(), owner, backgroundScope)
        val opener = MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), e2ee, owner), network,
            MlsRoutingGate(routingRemote, owner))
        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository(native, opener).observeGroups()
                .first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data
        assertEquals("opened group line", page.items.single().lastMessage?.text)
        assertEquals("untrusted server title", cached.get(chatId.value)?.lastMessageText)
    }

    @Test
    fun metadataAndMemberChangesCannotBypassEncryptedCommitWhenMlsRequired() = runTest {
        routingRemote.protectedConversations += chatId.value
        val repo = repository()
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.renameGroup(chatId, "Do not leak this title"))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable),
            repo.addMembers(chatId, listOf(UserId("new member"))))
        assertEquals(AppResult.Failure(GroupError.EncryptionUnavailable), repo.leaveGroup(chatId))
        assertEquals(listOf(chatId.value), routingRemote.checked) // Positive MLS routing is sticky.
    }
}
