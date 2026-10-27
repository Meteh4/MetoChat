@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.domain.widget.WidgetReloader
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The single producer of the home-screen widget payload (ADR 0049 §2). Eager, application-scoped
 * and owner-aware: it observes the offline Room cache — the app's single source of truth (R-OFF-1)
 * — rebuilds a [WidgetSnapshot] whenever conversations, incoming messages, notification or theme
 * preferences change, and hands it to the platform [WidgetSnapshotSink].
 *
 * State machine:
 * - **Signed out** → writes an explicit `signedIn = false` snapshot and deletes every cached
 *   avatar. A missing file is NOT the same state: an app that was never opened must not show "open
 *   the app to sign in" before it has ever had a chance to publish anything.
 * - **Loading / password recovery / owner mismatch** → emits nothing, so a cold start or an
 *   account switch never wipes the last good snapshot (R-OFF-6).
 * - **Signed in with owned data** → publishes. Preferences start with their defaults so a
 *   repository whose owner is not ready yet can never leave `combine` waiting forever (K1).
 *
 * A failed write is retried with a short backoff instead of being forgotten until the next chat
 * change; [WidgetReloader] asks the OS to redraw only after the files were written successfully.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class WidgetSnapshotPublisher(
    private val dataSources: WidgetDataSources,
    private val notifications: NotificationRepository,
    private val themePreferences: ThemePreferencesRepository,
    private val sessions: SessionRepository,
    private val owner: LocalDataOwner,
    private val sink: WidgetSnapshotSink,
    private val avatars: WidgetAvatarProvider,
    private val reloader: WidgetReloader,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
    applicationScope: CoroutineScope,
) {

    private val log = Logger.withTag("WidgetSnapshotPublisher")
    private val signedOutJson = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), WidgetSnapshot.SignedOut)

    init {
        widgetInput()
            .debounce(WRITE_DEBOUNCE_MILLIS)
            .distinctUntilChanged()
            .onEach { input -> publishWithRetry(input) }
            .launchIn(applicationScope)
    }

    /** Re-attempts a failed write a few times; cancellation is never swallowed (R-* / Y5). */
    private suspend fun publishWithRetry(input: WidgetInput) {
        repeat(MAX_ATTEMPTS) { attempt ->
            suspendRunCatching { write(input) }.onSuccess { return }
                .onFailure { error -> log.w(error) { "Publishing the widget snapshot failed" } }
            if (attempt < MAX_ATTEMPTS - 1) delay(RETRY_BACKOFF_MILLIS * (attempt + 1))
        }
    }

    private suspend fun write(input: WidgetInput) = when (input) {
        WidgetInput.SignedOut -> {
            avatars.clear()
            sink.publishSignedOut(signedOutJson)
        }
        is WidgetInput.Data -> {
            val draft = withContext(ioDispatcher) {
                buildWidgetDraft(
                    viewerId = input.viewerId,
                    conversations = input.conversations,
                    messages = input.messages,
                    showPreviews = input.showPreviews,
                    darkTheme = input.darkTheme,
                    nowEpochMillis = clock.now().toEpochMilliseconds(),
                )
            }
            // Standard Base64 text keeps the platform sinks to plain-text file writes; the native
            // widgets decode the bytes into bitmaps (ADR 0049 §3).
            val avatarFiles = avatars.load(draft.avatarRefs)
            val json = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot)
            sink.publish(json, avatarFiles)
        }
    }.also { reloader.reload() }

    /**
     * Only publishes while the session is signed in **and** the Room database belongs to that very
     * account ([LocalDataOwner]). A `null` owner id alone cannot distinguish "session restoring"
     * from "signed out" (R-OFF-6): during session loading and password recovery we emit nothing.
     */
    private fun widgetInput(): Flow<WidgetInput> =
        combine(sessions.authState, owner.userId) { state, ownerId -> state to ownerId }
            .flatMapLatest { (state, ownerId) ->
                when {
                    state is AuthState.SignedOut -> flowOf<WidgetInput>(WidgetInput.SignedOut)
                    state is AuthState.SignedIn && ownerId != null && ownerId == state.user.id -> signedInInput(ownerId)
                    // Loading, password recovery, or the database still belongs to someone else.
                    else -> emptyFlow()
                }
            }

    private fun signedInInput(viewerId: String): Flow<WidgetInput> = combine(
        dataSources.conversations(),
        dataSources.recentMessages(
            viewerId = viewerId,
            perChat = WidgetContract.PER_CHAT_CAP,
            limit = WidgetContract.MAX_MESSAGES * WidgetContract.MESSAGE_OVERFETCH,
        ),
        // K1: observePreferences() flatMaps the owner id and emits NOTHING while it is null. A
        // `combine` would then wait forever for its first value, so the widget never appears after
        // a cold start. Seed the flow with the documented default; the real value replaces it as
        // soon as the repository is ready (and it is a StateFlow, so that happens immediately).
        preferenceFlow(),
        themePreferences.themePreference.map { it.toWidgetDarkTheme() },
    ) { chats, recent, showPreviews, darkTheme ->
        WidgetInput.Data(
            viewerId = viewerId,
            conversations = chats,
            messages = recent,
            showPreviews = showPreviews,
            darkTheme = darkTheme,
        )
    }

    private fun preferenceFlow(): Flow<Boolean> = notifications.observePreferences()
        .onStart { emit(AppResult.Success(NotificationPreferences.Default)) }
        .map { result -> result.getOrNull()?.previewEnabled ?: NotificationPreferences.Default.previewEnabled }
        .distinctUntilChanged()

    private fun ThemePreference.toWidgetDarkTheme(): Boolean? = when (this) {
        ThemePreference.System -> null
        ThemePreference.Light -> false
        ThemePreference.Dark -> true
    }

    private sealed interface WidgetInput {
        data object SignedOut : WidgetInput

        data class Data(
            val viewerId: String,
            val conversations: List<ConversationEntity>,
            val messages: List<MessageEntity>,
            val showPreviews: Boolean,
            val darkTheme: Boolean?,
        ) : WidgetInput
    }

    private companion object {
        const val WRITE_DEBOUNCE_MILLIS: Long = 250
        const val MAX_ATTEMPTS: Int = 3
        const val RETRY_BACKOFF_MILLIS: Long = 500
    }
}

/** Explicit defaults so the native `Codable`/JSON readers see every key, including `null`s. */
internal val WidgetSnapshotJson: Json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}
