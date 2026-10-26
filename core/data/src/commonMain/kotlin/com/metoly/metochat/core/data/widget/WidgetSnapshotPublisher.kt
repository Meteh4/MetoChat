@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The single producer of the home-screen widget payload (ADR 0049 §2). Eager, application-scoped
 * and owner-aware: it observes the offline Room cache — the app's single source of truth (R-OFF-1)
 * — rebuilds a [WidgetSnapshot] whenever conversations, incoming messages or notification
 * preferences change, and hands it to the platform [WidgetSnapshotSink].
 *
 * On sign-out every widget file is removed and only a signed-in session whose data is already
 * owned on this device is ever published (R-OFF-6), so no other account's name, avatar or message
 * can linger on the home screen. Session restore and password recovery leave the snapshot alone.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class WidgetSnapshotPublisher(
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val notifications: NotificationRepository,
    private val sessions: SessionRepository,
    private val owner: LocalDataOwner,
    private val sink: WidgetSnapshotSink,
    private val avatarLoader: WidgetAvatarLoader,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
    applicationScope: CoroutineScope,
) {

    private val log = Logger.withTag("WidgetSnapshotPublisher")

    init {
        widgetInput()
            .debounce(WRITE_DEBOUNCE_MILLIS)
            .distinctUntilChanged()
            .onEach { input ->
                // A failed publish must never take down the application scope that also carries
                // live updates; log it and try again on the next change (Kermit, no PII in the line).
                suspendRunCatching {
                    when (input) {
                        WidgetInput.SignedOut -> {
                            avatarLoader.clear()
                            sink.clear()
                        }
                        is WidgetInput.Data -> publish(input)
                    }
                }.onFailure { error -> log.w(error) { "Publishing the widget snapshot failed" } }
            }
            .launchIn(applicationScope)
    }

    /**
     * Only publishes while the session is signed in **and** the Room database belongs to that very
     * account ([LocalDataOwner]). A `null` owner id alone cannot distinguish "session restoring"
     * from "signed out" (R-OFF-6): during session loading and password recovery we emit nothing, so
     * the last good snapshot stays on the home screen instead of being wiped on every cold start.
     */
    private fun widgetInput(): Flow<WidgetInput> =
        combine(sessions.authState, owner.userId) { state, ownerId -> state to ownerId }
            .flatMapLatest { (state, ownerId) ->
                when {
                    state is AuthState.SignedOut -> flowOf<WidgetInput>(WidgetInput.SignedOut)
                    state is AuthState.SignedIn && ownerId != null && ownerId == state.user.id ->
                        combine(
                            conversations.observeWidgetConversations(),
                            messages.observeRecentIncoming(ownerId, WidgetContract.MAX_MESSAGES * MESSAGE_OVERFETCH),
                            notifications.observePreferences(),
                        ) { chats, recent, preferences ->
                            WidgetInput.Data(
                                viewerId = ownerId,
                                conversations = chats,
                                messages = recent,
                                showPreviews = preferences.getOrNull()?.previewEnabled
                                    ?: NotificationPreferences.Default.previewEnabled,
                            )
                        }
                    else -> emptyFlow()
                }
            }

    private suspend fun publish(input: WidgetInput.Data) {
        val draft = withContext(ioDispatcher) {
            buildWidgetDraft(
                viewerId = input.viewerId,
                conversations = input.conversations,
                messages = input.messages,
                showPreviews = input.showPreviews,
                nowEpochMillis = clock.now().toEpochMilliseconds(),
            )
        }
        // Standard Base64 text keeps the platform sinks to plain-text file writes; the native
        // widgets decode the bytes into bitmaps (ADR 0049 §3).
        val avatars = avatarLoader.load(draft.avatarRefs)
        val json = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot)
        sink.publish(json, avatars)
    }

    private sealed interface WidgetInput {
        data object SignedOut : WidgetInput

        data class Data(
            val viewerId: String,
            val conversations: List<ConversationEntity>,
            val messages: List<MessageEntity>,
            val showPreviews: Boolean,
        ) : WidgetInput
    }

    private companion object {
        const val WRITE_DEBOUNCE_MILLIS: Long = 250
        const val MESSAGE_OVERFETCH: Int = 3
    }
}

/** Explicit defaults so the native `Codable`/JSON readers see every key, including `null`s. */
internal val WidgetSnapshotJson: Json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}
