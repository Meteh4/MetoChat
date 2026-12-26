@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.conversation.toEntity
import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.FakePendingReadDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.data.message.PassThroughImageCompressor
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** The Groups tab shows the newest message of each group, offline and through search. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstGroupRepositoryPreviewTest {

    private val conversations = FakeConversationDao()
    private val owner = FakeLocalDataOwner(ME)
    private val network = FakeNetworkMonitor(isOnline = false)
    private val groupRows = object : GroupRemoteDataSource by NoGroupRemote() {
        lateinit var newest: ConversationPreviewDto

        override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
            listOf(newest)

        override suspend fun searchMyGroups(query: String, before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
            listOf(newest)
    }

    private fun TestScope.fixture(): OfflineFirstGroupRepository {
        groupRows.newest = ConversationPreviewDto(
            conversationId = GROUP,
            createdAt = SENT_AT,
            lastMessageAt = SENT_AT,
            lastMessageId = MESSAGE,
            lastMessageSenderId = ME,
            lastMessageKind = MessageKindDto.TEXT,
            lastMessageBody = "my group message",
            lastMessageCreatedAt = SENT_AT,
            conversationKind = "group",
            conversationTitle = "Friends",
        )
        conversations.upsert(listOf(groupRows.newest.toDomain().toEntity()))
        return OfflineFirstGroupRepository(
            remote = groupRows,
            media = FakeMediaRemoteDataSource(),
            files = FakeLocalFileStore(),
            imageCompressor = PassThroughImageCompressor,
            conversationsRemote = FakeConversationRemote(),
            conversations = conversations,
            messages = FakeMessageDao(),
            outbox = FakeOutboxDao(),
            drafts = FakeComposerDraftDao(),
            pendingReads = FakePendingReadDao(),
            pagingStates = FakePagingStateDao(),
            transactions = ImmediateTransactions,
            owner = owner,
            network = network,
            applicationScope = backgroundScope,
        )
    }

    @Test
    fun ownMessageIsShownInTheOfflineGroupList() = runTest {
        val repository = fixture()

        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository.observeGroups().first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data

        assertEquals("my group message", page.items.single().lastMessage?.text)
        assertEquals("my group message", conversations.get(GROUP)?.lastMessageText)
    }

    @Test
    fun groupTitleSearchShowsTheSameNewestMessage() = runTest {
        val repository = fixture()
        network.isOnline.value = true

        val result = repository.searchGroups("Friends", after = null)

        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(result).data
        assertEquals("my group message", page.items.single().lastMessage?.text)
        assertEquals("my group message", conversations.get(GROUP)?.lastMessageText)
    }

    private companion object {
        const val GROUP = "11111111-1111-1111-1111-111111111111"
        const val ME = "22222222-2222-2222-2222-222222222222"
        const val MESSAGE = "44444444-4444-4444-4444-444444444444"
        val SENT_AT: Instant = Instant.parse("2026-11-05T10:00:00Z")
    }
}
