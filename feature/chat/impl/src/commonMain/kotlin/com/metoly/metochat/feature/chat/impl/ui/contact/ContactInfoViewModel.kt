@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.friend.FriendshipState
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.core.ui.time.presenceStatusFlow
import com.metoly.metochat.feature.chat.impl.ui.ChatOpenIntents
import kotlin.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The contact info of [userId] (ADR 0029). The profile is the chat's peer while a chat is known
 * (the freshest copy this device has) and the server's otherwise; the relationship, the online
 * state, the chat's media and the groups in common are live. Actions that change the
 * relationship show their result at once and are confirmed by the server's next relationship
 * reading; a chat deleted here is left, with the chat screen under this one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ContactInfoViewModel(
    private val userId: UserId,
    initialConversationId: ConversationId?,
    private val useCases: ContactInfoUseCases,
    private val clock: Clock,
    private val chatIntents: ChatOpenIntents,
) : ViewModel() {

    private val _effects = Channel<ContactInfoEffect>(Channel.BUFFERED)
    val effects: Flow<ContactInfoEffect> = _effects.receiveAsFlow()

    private val conversationId = MutableStateFlow(initialConversationId)
    private val loadedProfile = MutableStateFlow<LoadedContactProfile?>(null)
    private val relationship = MutableStateFlow<UserRelationship?>(null)
    private val local = MutableStateFlow(ContactLocalState())

    private val conversation: Flow<ConversationPreview?> = conversationId.flatMapLatest { id ->
        if (id == null) flowOf(null) else useCases.observeConversation(id).map { (it as? AppResult.Success)?.data }
    }

    private val media: Flow<ContactMediaUi> = conversationId.flatMapLatest { id ->
        if (id == null) {
            flowOf(ContactMediaUi())
        } else {
            useCases.observeConversationMedia(id).map { result ->
                (result as? AppResult.Success)?.data?.toContactMediaUi() ?: ContactMediaUi()
            }
        }
    }

    private val presenceStatus: Flow<PresenceStatusLabel?> = useCases.observeUserPresence(userId)
        .flatMapLatest { presence ->
            presenceStatusFlow(presence = presence, clock = clock)
        }
        .distinctUntilChanged()

    private val surroundings = combine(
        media,
        useCases.observeGroups().map { result ->
            (result as? AppResult.Success)?.data?.items.orEmpty().inCommonWith(userId)
        },
        presenceStatus,
        useCases.observePresenceVisibility(),
    ) { media, groups, presence, ownVisibility ->
        ContactSurroundings(
            media = media,
            groups = groups,
            isOnline = presence is PresenceStatusLabel.Online,
            presenceStatus = presence,
            ownVisibility = ownVisibility,
        )
    }

    val state: StateFlow<ContactInfoUi> = combine(
        loadedProfile,
        conversation,
        relationship,
        surroundings,
        local,
    ) { loaded, preview, relation, around, screen ->
        val profile = preview?.peer ?: loaded?.profile
        val relationshipUi = relation?.friendship?.toUi() ?: RelationshipUi.Unknown
        val blockedByMe = relation?.isBlockedByMe == true
        ContactInfoUi(
            profile = profile?.toContactProfileUi(),
            isUnavailable = profile == null && loaded != null,
            isOnline = around.isOnline,
            presenceStatus = around.presenceStatus,
            ownPresenceRestriction = resolveOwnPresenceRestriction(
                ownVisibility = around.ownVisibility,
                relationship = relationshipUi,
                isBlockedByMe = blockedByMe,
            ),
            conversationId = preview?.id?.value,
            muteEnd = preview?.mutedUntil?.toMuteEndUi(clock.now()),
            relationship = relationshipUi,
            isBlockedByMe = blockedByMe,
            media = around.media,
            groupsInCommon = around.groups,
            dialog = screen.dialog,
            busy = screen.busy,
            isAvatarOpen = screen.isAvatarOpen,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ContactInfoUi())

    init {
        viewModelScope.launch {
            val result = useCases.getUserProfile(userId)
            loadedProfile.value = LoadedContactProfile((result as? AppResult.Success)?.data)
        }
        viewModelScope.launch {
            useCases.observeRelationship(userId).collect { result ->
                (result as? AppResult.Success)?.data?.let { relationship.value = it }
            }
        }
        if (initialConversationId == null) findConversation()
    }

    /** Opened without a chat: the direct chat with the user among the stored conversations, if any. */
    private fun findConversation() {
        viewModelScope.launch {
            useCases.observeConversations().collect { result ->
                val items = (result as? AppResult.Success)?.data?.items ?: return@collect
                val found = items.firstOrNull { it.kind == ConversationKind.Direct && it.peer?.id == userId }
                if (found != null && conversationId.value == null) conversationId.value = found.id
            }
        }
    }

    fun onAction(action: ContactInfoAction) {
        when (action) {
            ContactInfoAction.OpenAvatar -> local.update { it.copy(isAvatarOpen = true) }
            ContactInfoAction.CloseAvatar -> local.update { it.copy(isAvatarOpen = false) }
            ContactInfoAction.Message -> message()
            ContactInfoAction.SearchInChat -> searchInChat()
            is ContactInfoAction.SetMuted -> when {
                action.muted -> openDialog(ContactDialog.MuteDuration)
                else -> setMuted(null)
            }
            is ContactInfoAction.MuteFor -> setMuted(action.duration)
            ContactInfoAction.AddFriend -> addFriend()
            is ContactInfoAction.AnswerRequest -> answerRequest(action.accept)
            ContactInfoAction.RemoveFriend -> openDialog(ContactDialog.ConfirmRemoveFriend)
            ContactInfoAction.Block -> openDialog(ContactDialog.ConfirmBlock)
            ContactInfoAction.Unblock -> openDialog(ContactDialog.ConfirmUnblock)
            ContactInfoAction.Report -> openDialog(ContactDialog.Report)
            is ContactInfoAction.SubmitReport -> report(action.reason, action.details)
            ContactInfoAction.DeleteChat -> openDialog(ContactDialog.ConfirmDeleteChat)
            ContactInfoAction.Confirm -> confirm()
            ContactInfoAction.DismissDialog -> local.update { it.copy(dialog = null) }
            ContactInfoAction.CopyUsername -> state.value.profile?.let { profile ->
                emit(ContactInfoEffect.CopyText(profile.handle))
            }
        }
    }

    /** Hands the chat back with its search open: the chat's view model takes the request (ChatOpenIntents). */
    private fun searchInChat() {
        val id = conversationId.value ?: return
        chatIntents.requestSearch(id, clock.now())
        emit(ContactInfoEffect.SearchConversation(id.value))
    }

    private fun openDialog(dialog: ContactDialog) {
        if (local.value.busy == null) local.update { it.copy(dialog = dialog) }
    }

    private fun confirm() {
        when (local.value.dialog) {
            ContactDialog.ConfirmBlock -> setBlocked(true)
            ContactDialog.ConfirmUnblock -> setBlocked(false)
            ContactDialog.ConfirmRemoveFriend -> removeFriend()
            ContactDialog.ConfirmDeleteChat -> deleteChat()
            ContactDialog.MuteDuration, ContactDialog.Report, null -> Unit
        }
    }

    /** Opens the chat; starts it when the two have none yet (friends only, the server checks too). */
    private fun message() {
        conversationId.value?.let { id ->
            emit(ContactInfoEffect.OpenConversation(id.value))
            return
        }
        perform(ContactBusy.Message) {
            when (val result = useCases.createDirectConversation(userId)) {
                is AppResult.Success -> {
                    conversationId.value = result.data
                    emit(ContactInfoEffect.OpenConversation(result.data.value))
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowConversationError(result.error))
            }
        }
    }

    private fun setMuted(duration: MuteDuration?) {
        val id = conversationId.value ?: return
        local.update { it.copy(dialog = null) }
        perform(ContactBusy.Mute) {
            when (val result = useCases.setConversationMuted(id, duration?.endsAt(clock.now()))) {
                is AppResult.Success -> emit(ContactInfoEffect.MuteChanged(isMuted = duration != null))
                is AppResult.Failure -> emit(ContactInfoEffect.ShowConversationError(result.error))
            }
        }
    }

    private fun addFriend() {
        perform(ContactBusy.Friendship) {
            when (val result = useCases.sendFriendRequest(userId)) {
                is AppResult.Success -> {
                    val now = when (result.data) {
                        FriendRequestOutcome.RequestSent -> FriendshipState.RequestSent
                        FriendRequestOutcome.BecameFriends -> FriendshipState.Friends
                    }
                    relationship.update { (it ?: UserRelationship.None).copy(friendship = now) }
                    if (now == FriendshipState.RequestSent) emit(ContactInfoEffect.FriendRequestSent)
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowFriendError(result.error))
            }
        }
    }

    private fun answerRequest(accept: Boolean) {
        val requestId = (relationship.value?.friendship as? FriendshipState.RequestReceived)?.requestId ?: return
        perform(ContactBusy.Friendship) {
            when (val result = useCases.respondToFriendRequest(requestId, accept)) {
                is AppResult.Success -> {
                    val now = if (accept) FriendshipState.Friends else FriendshipState.None
                    relationship.update { (it ?: UserRelationship.None).copy(friendship = now) }
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowFriendError(result.error))
            }
        }
    }

    private fun removeFriend() {
        local.update { it.copy(dialog = null) }
        perform(ContactBusy.Friendship) {
            when (val result = useCases.removeFriend(userId)) {
                is AppResult.Success -> {
                    relationship.update { (it ?: UserRelationship.None).copy(friendship = FriendshipState.None) }
                    emit(ContactInfoEffect.FriendRemoved)
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowFriendError(result.error))
            }
        }
    }

    private fun setBlocked(blocked: Boolean) {
        local.update { it.copy(dialog = null) }
        perform(ContactBusy.Block) {
            when (val result = useCases.blockUser(userId, blocked)) {
                is AppResult.Success -> {
                    relationship.update { (it ?: UserRelationship.None).copy(isBlockedByMe = blocked) }
                    emit(ContactInfoEffect.Blocked(blocked))
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowFriendError(result.error))
            }
        }
    }

    private fun report(reason: ReportReason, details: String) {
        perform(ContactBusy.Report) {
            when (val result = useCases.reportUser(userId, reason, details, conversationId.value)) {
                is AppResult.Success -> {
                    local.update { it.copy(dialog = null) }
                    emit(ContactInfoEffect.Reported)
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowFriendError(result.error))
            }
        }
    }

    private fun deleteChat() {
        val id = conversationId.value ?: return
        local.update { it.copy(dialog = null) }
        perform(ContactBusy.DeleteChat) {
            when (val result = useCases.deleteConversation(id)) {
                is AppResult.Success -> {
                    conversationId.value = null
                    emit(ContactInfoEffect.ChatDeleted(id.value))
                }
                is AppResult.Failure -> emit(ContactInfoEffect.ShowConversationError(result.error))
            }
        }
    }

    /** Runs one action at a time, with its control showing it. */
    private fun perform(busy: ContactBusy, block: suspend () -> Unit) {
        if (local.value.busy != null) return
        local.update { it.copy(busy = busy) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                local.update { it.copy(busy = null) }
            }
        }
    }

    private fun emit(effect: ContactInfoEffect) {
        _effects.trySend(effect)
    }
}
