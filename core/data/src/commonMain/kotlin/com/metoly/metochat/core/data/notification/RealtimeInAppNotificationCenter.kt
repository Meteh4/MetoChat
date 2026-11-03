@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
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
 * conversation changed — and refetches recent direct and group conversations whenever it rings.
 * An announcement uses the SAME native MLS preview opener as the lists: server metadata alone is
 * never a decrypted message or proof of a signer. No second realtime channel is needed. On mobile
 * nothing is fetched while the app is in the background (the OS
 * push covers that); on desktop, which has no OS push channel, the center keeps listening so the
 * shell can post a native notification.
 *
 * [InAppNotificationDecider] holds the decision of what is an announcement; this class only feeds it
 * with fresh data and the state of the app (foreground, active conversation, preferences).
 */
internal class RealtimeInAppNotificationCenter(
    private val remote: ConversationRemoteDataSource,
    private val groups: GroupRemoteDataSource,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val liveUpdates: LiveUpdatesRepository,
    preferences: NotificationRepository,
    private val decider: InAppNotificationDecider,
    /** Use the same owner-bound native MLS/explicit-legacy route as the chat lists. A locked
     * vault or an unknown route must NEVER turn a server-supplied preview into a banner. */
    private val openPreview: suspend (ConversationPreview) -> ConversationPreview,
    private val clock: Clock,
    private val messaging: PushMessaging,
    applicationScope: CoroutineScope,
) : InAppNotificationCenter {

    private val log = Logger.withTag("InAppNotifications")

    private val activeConversationId = MutableStateFlow<ConversationId?>(null)
    private val currentPreferences = MutableStateFlow(NotificationPreferences.Default)
    private val announcements = MutableSharedFlow<InAppNotification>(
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
        applicationScope.launch {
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
    }

    override fun observeNotifications(): Flow<InAppNotification> = announcements.asSharedFlow()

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
        val fresh = snapshotFor(userId) ?: return
        if (owner.userId.value != userId) return
        val announcements = decider.decide(
            snapshot = fresh,
            userId = userId,
            activeConversationId = activeConversationId.value?.value,
            preferences = currentPreferences.value,
            now = clock.now(),
        )
        for (announcement in announcements) {
            if (owner.userId.value != userId) return
            this.announcements.emit(announcement)
        }
    }

    /** A server list is only a routing hint. Both list types use the same owner-bound native
     * history opener as their screens, so an MLS body/title cannot come from the relay.
     * One unopenable chat cannot prevent the others from announcing their newest message. */
    internal suspend fun snapshotFor(userId: String): List<ConversationPreview>? {
        if (owner.userId.value != userId) return null
        val directs = suspendRunCatching { remote.fetchMyConversations(before = null, limit = SNAPSHOT_SIZE) }
            .onFailure { log.w { "Fetching direct notification candidates failed" } }
            .getOrNull()
        if (owner.userId.value != userId) return null
        val groupRows = suspendRunCatching { groups.fetchMyGroups(before = null, limit = SNAPSHOT_SIZE) }
            .onFailure { log.w { "Fetching group notification candidates failed" } }
            .getOrNull()
        if (owner.userId.value != userId || directs == null && groupRows == null) return null
        val seen = mutableSetOf<String>()
        val opened = mutableListOf<ConversationPreview>()
        val now = clock.now()
        for (row in directs.orEmpty() + groupRows.orEmpty()) {
            if (owner.userId.value != userId) return null
            if (!seen.add(row.conversationId)) continue
            // Old list rows cannot announce themselves even if they have local history. Avoid
            // a remote MLS catch-up for every old chat on every signal; this is NOT content proof.
            if (!decider.mayHaveFreshMessage(row.lastMessageAt ?: row.createdAt, now)) continue
            val preview = suspendRunCatching { openPreview(row.toDomain()) }
                .onFailure { log.w { "Opening a notification preview failed" } }
                .getOrNull() ?: continue
            if (owner.userId.value != userId) return null
            opened += preview
        }
        return opened
    }

    private companion object {
        /** Each list keeps its own most recent page, including MLS-only chats with no legacy row. */
        const val SNAPSHOT_SIZE: Int = 30

        const val ANNOUNCEMENT_BUFFER: Int = 8
    }
}
