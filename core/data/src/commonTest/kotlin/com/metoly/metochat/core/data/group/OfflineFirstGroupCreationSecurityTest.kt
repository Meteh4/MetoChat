@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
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
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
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

    private fun TestScope.repository(nativeGroups: MlsNativeApplicationStore? = null) = OfflineFirstGroupRepository(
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
