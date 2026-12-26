@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update

/** Records the mutes a screen asks for; [result] decides whether the server accepted them. */
class FakeNotificationRepository : NotificationRepository {

    /** Conversation id to the instant it was muted until (`null` for "notifications back on"). */
    val mutes = mutableListOf<Pair<ConversationId, Instant?>>()
    var result: EmptyResult<ConversationError> = AppResult.Success(Unit)

    override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> = emptyFlow()

    override suspend fun updatePreferences(preferences: NotificationPreferences): EmptyResult<NotificationError> =
        AppResult.Success(Unit)

    override suspend fun setConversationMuted(conversationId: ConversationId, mutedUntil: Instant?): EmptyResult<ConversationError> {
        mutes += conversationId to mutedUntil
        return result
    }
}

/** Records which conversation a screen reported as the one on screen. */
class FakeInAppNotificationCenter : InAppNotificationCenter {

    override val activeConversation: MutableStateFlow<ConversationId?> = MutableStateFlow(null)

    override fun observeNotifications(): Flow<InAppNotification> = emptyFlow()

    override fun setActiveConversation(conversationId: ConversationId?) {
        activeConversation.update { conversationId }
    }
}
