@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.FakePendingReadDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.database.entity.ComposerDraftEntity
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/**
 * The two lists of the Chats tab and the archive that moves a chat between them (ADR 0033): the
 * stored row follows the user's tap at once, a refusal puts it back, and the lists never show the
 * same chat — the Archive's reconciliation must not touch the chat list's rows, or the other way
 * round.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstConversationRepositoryTest {

    private val conversations = FakeConversationDao()
    private val drafts = FakeComposerDraftDao()
    private val remote = FakeConversationRemote(rows = { conversations.rows.value.values.toList() })
    private val isOnline = FakeNetworkMonitor(isOnline = true)
    private val pendingReads = FakePendingReadDao()
    private val metadata = FakeMetadataDao()

    private fun e2eeManager() = E2eeKeyManager(
        crypto = CryptoPlatform(),
        deviceKeys = FakeDeviceKeyRemoteDataSource(),
        conversationOf = conversations::get,
        metadata = metadata,
        owner = FakeLocalDataOwner(USER_ID),
        // The repository's own background loops live as long as the app, not as long as a test.
        applicationScope = CoroutineScope(Dispatchers.Unconfined),
    )

    /** A clock that stands still, so the optimistic instants are predictable. */
    private val clock = object : Clock {
        override fun now(): Instant = Instant.parse("2026-10-28T10:00:00Z")
    }

    private fun TestScope.repository(e2ee: E2eeKeyManager = e2eeManager()): OfflineFirstConversationRepository = OfflineFirstConversationRepository(
        remote = remote,
        e2ee = e2ee,
        sealedPreviews = SealedPreviewOpener(
            crypto = CryptoPlatform(),
            e2ee = e2eeManager(),
            owner = FakeLocalDataOwner(USER_ID),
        ),
        groupRemote = NoGroupRemote(),
        conversations = conversations,
        messages = FakeMessageDao(),
        outbox = FakeOutboxDao(),
        drafts = drafts,
        pendingReads = pendingReads,
        pagingStates = FakePagingStateDao(),
        transactions = ImmediateTransactions,
        owner = FakeLocalDataOwner(USER_ID),
        network = isOnline,
        clock = clock,
        // The repository's own background loops live as long as the app, not as long as a test.
        applicationScope = backgroundScope,
    )

    /**
     * The migration rule of ADR 0048: a chat is E2EE from the moment it exists, so the very first
     * message cannot go out in the clear. The designation is written before
     * [OfflineFirstConversationRepository.createDirectConversation] returns — a send that starts
     * right after the returned id exists already sees it.
     */
    @Test
    fun aNewChatIsMarkedEndToEndEncryptedBeforeItCanBeUsed() = runTest {
        val repository = repository()

        val result = repository.createDirectConversation(UserId(PEER))

        val created = assertIs<AppResult.Success<ConversationId>>(result).data
        assertEquals(listOf(PEER), remote.createDirectCalls)
        assertEquals(
            PEER,
            metadata.rows.value[E2eeKeyManager.DESIGNATED_PREFIX + created.value],
        )
    }

    @Test
    fun aFailedE2eeDesignationDoesNotOpenAPlaintextChat() = runTest {
        val manager = e2eeManager()
        val repository = repository(manager)
        metadata.failDesignations = true

        val result = repository.createDirectConversation(UserId(PEER))

        assertEquals(AppResult.Failure(ConversationError.Unknown), result)
        assertEquals(listOf(PEER), remote.createDirectCalls)
        assertNull(metadata.rows.value[E2eeKeyManager.DESIGNATED_PREFIX + remote.createdConversationId])
        assertTrue(manager.isEndToEnd(ConversationId(remote.createdConversationId)),
            "the current process must not see an unrecorded new chat as plaintext")
    }

    @Test
    fun deletingAChatForgetsItsComposerDraft() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        drafts.upsert(
            ComposerDraftEntity(
                conversationId = CHAT,
                text = "Half a thought",
                replyJson = null,
                updatedAtMicros = 5_000,
            ),
        )
        val repository = repository()

        val result = repository.deleteConversation(ConversationId(CHAT))

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT), remote.deleteCalls)
        assertNull(drafts.get(CHAT))
    }

    @Test
    fun anArchivedChatLeavesTheChatListAndAppearsInTheArchive() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = true)

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT to true), remote.archiveCalls)
        assertTrue((conversations.archivedAt(CHAT) ?: 0) > 0)
        assertEquals(emptyList(), conversations.observeFirstPinned(KIND, LIMIT).first())
        assertEquals(listOf(CHAT), conversations.observeFirstArchived(KIND, LIMIT).first().map { it.id })
    }

    @Test
    fun aRefusedArchivePutsTheStoredRowBackInTheChatList() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        remote.failArchiveWith = IllegalStateException("the server said no")
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = true)

        assertIs<AppResult.Failure<ConversationError>>(result)
        assertNull(conversations.archivedAt(CHAT))
        assertEquals(listOf(CHAT), conversations.observeFirstPinned(KIND, LIMIT).first().map { it.id })
        assertEquals(emptyList(), conversations.observeFirstArchived(KIND, LIMIT).first())
    }

    @Test
    fun offlineAnArchiveIsRefusedWithoutTouchingAnything() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        isOnline.isOnline.value = false
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = true)

        assertEquals(AppResult.Failure(ConversationError.Network), result)
        assertNull(conversations.archivedAt(CHAT))
        assertEquals(emptyList(), remote.archiveCalls)
    }

    @Test
    fun unarchivingBringsTheChatBackToItsOwnListAndKeepsThePin() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, pinnedAtMicros = 42, archivedAtMicros = 99)
        val repository = repository()

        val result = repository.setConversationArchived(ConversationId(CHAT), archived = false)

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT to false), remote.archiveCalls)
        assertNull(conversations.archivedAt(CHAT))
        // The pin is a separate per-participant state: archiving and unarchiving leave it alone.
        assertEquals(42L, conversations.pinnedAt(CHAT))
        assertEquals(listOf(CHAT), conversations.observeFirstPinned(KIND, LIMIT).first().map { it.id })
        assertEquals(emptyList(), conversations.observeFirstArchived(KIND, LIMIT).first())
    }

    @Test
    fun theArchiveCountsOnlyItsOwnUnreadMessages() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000, unreadCount = 2)
        conversations.store(id = ARCHIVED, activityMicros = 2_000, unreadCount = 3, archivedAtMicros = 5)
        val repository = repository()

        assertEquals(3, repository.observeArchivedUnreadCount().first())
    }

    @Test
    fun pinningRefreshesTheChatListAndNeverMovesTheChat() = runTest {
        conversations.store(id = CHAT, activityMicros = 1_000)
        val repository = repository()

        val result = repository.setConversationPinned(ConversationId(CHAT), pinned = true)

        assertIs<AppResult.Success<Unit>>(result)
        assertEquals(listOf(CHAT to true), remote.pinCalls)
        assertTrue((conversations.pinnedAt(CHAT) ?: 0) > 0)
        assertNull(conversations.archivedAt(CHAT))
        assertEquals(listOf(CHAT), conversations.observeFirstPinned(KIND, LIMIT).first().map { it.id })
        assertEquals(emptyList(), conversations.observeFirstArchived(KIND, LIMIT).first())
    }

    private companion object {
        const val USER_ID = "user-id"
        const val CHAT = "chat-id"
        const val PEER = "peer-id"
        const val ARCHIVED = "archived-id"
        const val KIND = "direct"
        const val LIMIT = 50
    }
}
