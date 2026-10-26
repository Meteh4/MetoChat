@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.conversation.toConversationError
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.network.notification.NotificationRemoteDataSource
import com.metoly.metochat.core.network.notification.dto.NotificationPreferencesDto
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Notification preferences and the mute state of a conversation.
 *
 * Preferences are the server's (it decides what it sends): the last answer is kept per account and
 * refreshed whenever the connection appears, while a change goes to the server first and is only
 * then mirrored — an offline change reports a network error instead of pretending to be saved.
 *
 * Muting is the same for everyone in the conversation, but not for the conversation: it is stored
 * per participant, so the chat list of the muted user carries the state and `set_conversation_muted`
 * writes it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstNotificationRepository(
    private val remote: NotificationRemoteDataSource,
    private val conversations: ConversationDao,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    applicationScope: CoroutineScope,
) : NotificationRepository {

    private val log = Logger.withTag("NotificationRepository")

    /** The values the server confirmed last, per account; a fresh one starts with the defaults. */
    private val stored = PerUser { _ -> MutableStateFlow(NotificationPreferences.Default) }

    init {
        applicationScope.launch {
            // Refreshed at startup and whenever the connection returns (the app may have been
            // running while the preferences were changed on another device).
            owner.userId
                .flatMapLatest { userId -> if (userId == null) emptyFlow() else network.isOnline.filter { it }.map { userId } }
                .collect { userId -> refresh(userId) }
        }
    }

    override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                stored[userId].map { AppResult.Success(it) }
            }
        }

    /**
     * The server's **current** answer, fetched now (ADR 0050, R-PUSH-3). A push can arrive hours
     * after the last refresh, and previews may have been switched off on another device in the
     * meantime, so the cached mirror is not authoritative for a decision that reveals plaintext.
     * The answer also refreshes [stored] for the settings screen. `null` when signed out, offline
     * or the request failed — the caller then keeps the server's generic wording.
     */
    override suspend fun confirmedPreferences(): NotificationPreferences? {
        val userId = owner.userId.value ?: return null
        if (!network.isOnline.value) return null
        return suspendRunCatching { remote.fetchPreferences() }
            .onSuccess { preferences -> stored[userId].value = preferences.toDomain() }
            .onFailure { error -> log.w(error) { "Refreshing the notification preferences for a push failed" } }
            .getOrNull()
            ?.toDomain()
    }

    override suspend fun updatePreferences(preferences: NotificationPreferences): EmptyResult<NotificationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(NotificationError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(NotificationError.Network)
        return suspendRunCatching { remote.updatePreferences(preferences.toDto()) }
            .fold(
                onSuccess = { saved ->
                    stored[userId].value = saved.toDomain()
                    AppResult.Success(Unit)
                },
                onFailure = { error ->
                    log.w(error) { "Storing the notification preferences failed" }
                    AppResult.Failure(error.toNotificationError())
                },
            )
    }

    override suspend fun setConversationMuted(
        conversationId: ConversationId,
        mutedUntil: Instant?,
    ): EmptyResult<ConversationError> {
        if (owner.userId.value == null) return AppResult.Failure(ConversationError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)

        val previous = conversations.mutedUntil(conversationId.value)
        return suspendRunCatching {
            // The chat list shows the change while the request is on its way.
            conversations.setMutedUntil(conversationId.value, mutedUntil?.toEpochMicros())
            remote.setConversationMuted(conversationId.value, mutedUntil)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Muting the conversation failed" }
                // Nothing was stored on the server: put the stored row back.
                suspendRunCatching { conversations.setMutedUntil(conversationId.value, previous) }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    private suspend fun refresh(userId: String) {
        suspendRunCatching { remote.fetchPreferences() }
            .onSuccess { preferences -> stored[userId].value = preferences.toDomain() }
            .onFailure { error ->
                // The last known values stay: they are better than defaults the server never sent.
                log.w(error) { "Refreshing the notification preferences failed" }
            }
    }
}

private fun NotificationPreferences.toDto(): NotificationPreferencesDto = NotificationPreferencesDto(
    messagesEnabled = messagesEnabled,
    groupsEnabled = groupsEnabled,
    friendRequestsEnabled = friendRequestsEnabled,
    previewEnabled = previewEnabled,
    mentionsEnabled = mentionsEnabled,
)

private fun NotificationPreferencesDto.toDomain(): NotificationPreferences = NotificationPreferences(
    messagesEnabled = messagesEnabled,
    groupsEnabled = groupsEnabled,
    friendRequestsEnabled = friendRequestsEnabled,
    previewEnabled = previewEnabled,
    mentionsEnabled = mentionsEnabled,
)
