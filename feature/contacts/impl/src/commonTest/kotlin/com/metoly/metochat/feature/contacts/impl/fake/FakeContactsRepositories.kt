@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

const val MY_USER_ID: String = "me"

fun profile(id: String, username: String = id): UserProfile =
    UserProfile(id = UserId(id), username = username, displayName = username.replaceFirstChar { it.uppercase() })

fun friendRequest(id: String, requester: UserProfile): FriendRequest =
    FriendRequest(id = FriendRequestId(id), requester = requester, sentAt = Instant.fromEpochSeconds(0))

class FakeSessionRepository(signedInUserId: String = MY_USER_ID) : SessionRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedIn(AuthUser(id = signedInUserId)))
    override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)
    override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
}

class FakeUserRepository(
    private val users: List<UserProfile> = emptyList(),
    private val currentProfile: UserProfile? = null,
    private val findResult: AppResult<UserProfile?, FriendError>? = null,
) : UserRepository {
    override fun observeCurrentUserProfile(): Flow<UserProfile?> = flowOf(currentProfile)
    override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> =
        findResult ?: AppResult.Success(users.firstOrNull { it.username == username })
    override suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError> =
        AppResult.Success(users.firstOrNull { it.id == userId })
}

fun <T> loaded(vararg items: T, hasMore: Boolean = false): AppResult.Success<PagedList<T>> =
    AppResult.Success(PagedList(items = items.toList(), hasMore = hasMore, isLoaded = true))

@Suppress("unused")
class FakeFriendRepository : FriendRepository {
    val incomingRequests = MutableStateFlow<AppResult<PagedList<FriendRequest>, FriendError>>(loaded())
    val friends = MutableStateFlow<AppResult<PagedList<UserProfile>, FriendError>>(loaded())
    var loadMoreResult: EmptyResult<FriendError> = AppResult.Success(Unit)
    var searchResult: AppResult<SearchPage<UserProfile, FriendCursor>, FriendError> =
        AppResult.Success(SearchPage(items = emptyList()))
    val searchQueries = mutableListOf<String>()
    var friendPageLoads = 0
        private set
    var requestPageLoads = 0
        private set
    var sendResult: AppResult<FriendRequestOutcome, FriendError> = AppResult.Success(FriendRequestOutcome.RequestSent)
    var respondResult: EmptyResult<FriendError> = AppResult.Success(Unit)
    val sentTo = mutableListOf<UserId>()
    val responses = mutableListOf<Pair<FriendRequestId, Boolean>>()

    override fun observeIncomingRequests(): Flow<AppResult<PagedList<FriendRequest>, FriendError>> = incomingRequests
    override fun observeFriends(): Flow<AppResult<PagedList<UserProfile>, FriendError>> = friends

    override suspend fun loadMoreIncomingRequests(): EmptyResult<FriendError> {
        requestPageLoads++
        return loadMoreResult
    }

    override suspend fun loadMoreFriends(): EmptyResult<FriendError> {
        friendPageLoads++
        return loadMoreResult
    }

    override suspend fun searchFriends(
        query: String,
        after: FriendCursor?,
    ): AppResult<SearchPage<UserProfile, FriendCursor>, FriendError> {
        searchQueries += query
        return searchResult
    }

    override suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError> {
        sentTo += userId
        return sendResult
    }

    override suspend fun respondToFriendRequest(requestId: FriendRequestId, accept: Boolean): EmptyResult<FriendError> {
        responses += requestId to accept
        return respondResult
    }

    val relationship = MutableStateFlow<AppResult<UserRelationship, FriendError>>(
        AppResult.Success(UserRelationship.None),
    )
    val removedFriends = mutableListOf<UserId>()
    val blockedUsers = mutableListOf<UserId>()
    val unblockedUsers = mutableListOf<UserId>()
    val reports = mutableListOf<Triple<UserId, ReportReason, String?>>()

    override fun observeRelationship(userId: UserId): Flow<AppResult<UserRelationship, FriendError>> = relationship

    override suspend fun removeFriend(userId: UserId): EmptyResult<FriendError> {
        removedFriends += userId
        return AppResult.Success(Unit)
    }

    override suspend fun blockUser(userId: UserId): EmptyResult<FriendError> {
        blockedUsers += userId
        return AppResult.Success(Unit)
    }

    override suspend fun unblockUser(userId: UserId): EmptyResult<FriendError> {
        unblockedUsers += userId
        return AppResult.Success(Unit)
    }

    override suspend fun reportUser(
        userId: UserId,
        reason: ReportReason,
        details: String?,
        conversationId: ConversationId?,
    ): EmptyResult<FriendError> {
        reports += Triple(userId, reason, details)
        return AppResult.Success(Unit)
    }
}

@Suppress("unused")
class FakeConversationRepository : ConversationRepository {
    var createResult: AppResult<ConversationId, ConversationError> = AppResult.Success(ConversationId("conversation-1"))
    val createdWith = mutableListOf<UserId>()

    override fun observeConversations(
        list: ConversationList,
    ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> =
        flowOf(AppResult.Success(PagedList(isLoaded = true)))

    override fun observeArchivedUnreadCount(): Flow<Int> = flowOf(0)

    override suspend fun loadMoreConversations(list: ConversationList): EmptyResult<ConversationError> = AppResult.Success(Unit)

    override suspend fun searchConversations(
        query: String,
        after: ConversationCursor?,
        list: ConversationList,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> =
        AppResult.Success(SearchPage(items = emptyList()))

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        flowOf(AppResult.Success(null))

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> {
        createdWith += friendId
        return createResult
    }

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> =
        AppResult.Success(Unit)

    override suspend fun setConversationPinned(conversationId: ConversationId, pinned: Boolean): EmptyResult<ConversationError> =
        AppResult.Success(Unit)

    override suspend fun setConversationArchived(conversationId: ConversationId, archived: Boolean): EmptyResult<ConversationError> =
        AppResult.Success(Unit)

    override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> = AppResult.Success(Unit)
}

class FakePresenceRepository : PresenceRepository {
    val onlineUserIds = MutableStateFlow<Set<UserId>>(emptySet())
    override fun observeOnlineUserIds(): Flow<Set<UserId>> = onlineUserIds
}
