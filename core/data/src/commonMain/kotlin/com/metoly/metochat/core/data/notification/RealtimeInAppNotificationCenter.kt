@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.RestartableWork
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/**
 * Announces new messages inside the running app.
 *
 * It follows the **same inbox signal** the chat list does — the database tells the client that a
 * conversation changed — and refetches the newest conversations whenever it rings. An announcement
 * therefore never needs a second realtime channel and can never disagree with the list the user
 * sees behind the banner. On mobile nothing is fetched while the app is in the background (the OS
 * push covers that); on desktop, which has no OS push channel, the center keeps listening so the
 * shell can post a native notification.
 *
 * [InAppNotificationDecider] holds the decision of what is an announcement; this class only feeds it
 * with fresh data and the state of the app (foreground, active conversation, preferences).
 */
internal class RealtimeInAppNotificationCenter(
    private val remote: ConversationRemoteDataSource,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val liveUpdates: LiveUpdatesRepository,
    preferences: NotificationRepository,
    private val decider: InAppNotificationDecider,
    /**
     * Opens the newest message of an E2EE conversation (ADR 0048 §2.10). The server holds only
     * ciphertext, so without this the banner and the desktop notification would be the one place
     * in the app where a sealed message has no text — while the chat list right behind it does.
     */
    private val sealedPreviews: SealedPreviewOpener,
    private val clock: Clock,
    private val messaging: PushMessaging,
    applicationScope: CoroutineScope,
) : InAppNotificationCenter {

    private val log = Logger.withTag("InAppNotifications")

    private val activeConversationId = MutableStateFlow<ConversationId?>(null)
    private val currentPreferences = MutableStateFlow(NotificationPreferences.Default)
    private val announcements = MutableSharedFlow<OwnedAnnouncement>(
        extraBufferCapacity = ANNOUNCEMENT_BUFFER,
        // A banner nobody collects (no UI: a background service process) is not worth waiting for.
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    init {
        applicationScope.launch {
            preferences.observePreferences().collect { result ->
                if (result is AppResult.Success) currentPreferences.value = result.data
            }
        }
        // P01-028: the owner-driven half is registered, not launched and forgotten — an erase stops it before the previous account's data is deleted and
        // `restartAll()` starts it again for the next owner.
        owner.work.trackRestartable(RestartableWork { watchAnnouncements(applicationScope) })
    }

    /** Watches the owner, the foreground state and the subscribers, and listens for announcements for the current account (P01-028). */
    private fun watchAnnouncements(applicationScope: CoroutineScope) = applicationScope.launch {
            combine(
                owner.userId,
                liveUpdates.isAppInForeground,
                announcements.subscriptionCount.map { it > 0 }.distinctUntilChanged(),
            ) { userId, isInForeground, hasSubscribers ->
                Triple(userId, isInForeground, hasSubscribers)
            }
                .distinctUntilChanged()
                .collectLatest { (userId, isInForeground, hasSubscribers) ->
                    // A new baseline: whatever happened while the app was away was pushed by the OS.
                    decider.reset()
                    // Desktop has no OS push channel, so it keeps listening in the background and the
                    // shell shows a native notification instead of the in-app banner (ADR 0042).
                    val shouldListen = shouldListenForAnnouncements(
                        platform = messaging.platform,
                        userId = userId,
                        isAppInForeground = isInForeground,
                        hasSubscribers = hasSubscribers,
                    )
                    if (!shouldListen) return@collectLatest
                    // The gate above already rejected a session-less call; this narrows the type the
                    // compiler sees before the user id is handed to `listen`.
                    val signedInUserId = userId ?: return@collectLatest
                    listen(signedInUserId)
                }
        }

    // P01-031: an announcement is delivered only to the account it was decided for, compared at collection time, so the previous account's pending work
    // cannot be drawn over the next person's chat list.
    override fun observeNotifications(): Flow<InAppNotification> =
        announcements.asSharedFlow().forCurrentOwner { owner.userId.value }

    override fun setActiveConversation(conversationId: ConversationId?) {
        activeConversationId.value = conversationId
    }

    override val activeConversation: StateFlow<ConversationId?> = activeConversationId.asStateFlow()

    private suspend fun listen(userId: String) {
        network.isOnline.collectLatest { online ->
            if (!online) return@collectLatest
            remote.conversationChanges(userId)
                .keepListening(log, description = "the in-app notifications")
                .onStart { emit(Unit) }
                .collectLatest { announce(userId) }
        }
    }

    private suspend fun announce(userId: String) {
        val snapshot = suspendRunCatching { remote.fetchMyConversations(before = null, limit = SNAPSHOT_SIZE) }
            .onFailure { error -> log.w(error) { "Fetching the chats for an in-app notification failed" } }
            .getOrNull()
            ?: return
        val fresh = snapshot.map { row -> sealedPreviews.open(row.toDomain()) }
        val announcements = decider.decide(
            snapshot = fresh,
            userId = userId,
            activeConversationId = activeConversationId.value?.value,
            preferences = currentPreferences.value,
            now = clock.now(),
        )
        // The fetch that produced these may have outlived the session it was started for; emitting them would put the previous account's message in the
        // buffer under the next account's session (P01-031).
        if (owner.userId.value != userId) return
        announcements.forEach { announcement -> this.announcements.emit(OwnedAnnouncement(userId, announcement)) }
    }

    private companion object {
        /** Only the top of the chat list can hold a message that just arrived. */
        const val SNAPSHOT_SIZE: Int = 30

        const val ANNOUNCEMENT_BUFFER: Int = 8
    }
}
