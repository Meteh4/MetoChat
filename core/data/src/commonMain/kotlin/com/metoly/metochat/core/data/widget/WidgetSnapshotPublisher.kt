@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingMode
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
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
 * - **Loading / password recovery** → emits nothing while the session is being resolved.
 * - **Signed in but owner mismatch** → clears the previous account's snapshot and avatars
 *   immediately; never expose its chat names or messages to the new account.
 * - **Signed in with owned data** → publishes. Preferences start with their defaults so a
 *   repository whose owner is not ready yet can never leave `combine` waiting forever (K1).
 *
 * A failed write is retried with a short backoff instead of being forgotten until the next chat
 * change; [WidgetReloader] asks the OS to redraw only after the files were written successfully.
 */
@OptIn(ExperimentalCoroutinesApi::class)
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
    private val mlsMetadata: MlsWidgetMetadataSource? = null,
    private val mlsRouting: MlsRoutingGate? = null,
    private val network: NetworkMonitor? = null,
) {

    private val log = Logger.withTag("WidgetSnapshotPublisher")
    private val signedOutJson = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), WidgetSnapshot.SignedOut)

    init {
        widgetInput()
            .transformLatest { input ->
                // Never debounce revocation of a snapshot owned by a different account.
                if (input is WidgetInput.Data) delay(WRITE_DEBOUNCE_MILLIS)
                emit(input)
            }
            .distinctUntilChanged()
            .onEach { input -> publishWithRetry(input) }
            .launchIn(applicationScope)
    }

    /** Re-attempts a failed write a few times; cancellation is never swallowed (R-* / Y5). */
    private suspend fun publishWithRetry(input: WidgetInput) {
        repeat(MAX_ATTEMPTS) { attempt ->
            suspendRunCatching { write(input) }.onSuccess { return }
                .onFailure { error -> log.w(error) { "Publishing the widget snapshot failed" } }
            if (!isCurrent(input)) return
            if (attempt < MAX_ATTEMPTS - 1) {
                // A failed old-account write must not hold up erasing its snapshot for the whole
                // backoff. End the wait immediately when the signed-in identity/owner changes.
                withTimeoutOrNull(RETRY_BACKOFF_MILLIS * (attempt + 1)) {
                    combine(sessions.authState, owner.userId) { state, ownerId ->
                        !isCurrent(input, state, ownerId)
                    }.first { it }
                }
            }
        }
    }

    private suspend fun write(input: WidgetInput) {
        if (!isCurrent(input)) return
        when (input) {
            WidgetInput.SignedOut -> {
                avatars.clear()
                if (!isCurrent(input)) return
                sink.publishSignedOut(signedOutJson)
            }
            is WidgetInput.Data -> {
                val draft = withContext(ioDispatcher) {
                    // The widget never opens a remote wire or puts MLS plaintext in its snapshot.
                    // Native metadata is read only while this installation owns its vault; each
                    // source failure suppresses legacy fallback for that protected conversation.
                    val listed = input.conversations.filter { it.archivedAtMicros == null }
                    val listedIds = listed.map { it.id }.toSet()
                    // Include EVERY Room message candidate as well as the first native chats: a
                    // selected older chat must not get a plaintext widget fallback just because
                    // it is beyond the first page. The Room feed is capped at 160 candidates.
                    val ids = (listed.take(WidgetContract.MAX_MESSAGES).map { it.id } +
                        input.messages.map { it.conversationId }.filter { it in listedIds }).distinct()
                    // An unjoined MLS conversation has no local group to inspect. Only a fresh,
                    // complete batch answer may allow the old Room body/title for that ID. On an
                    // offline/failed/missing result hide it without ever sending a plaintext
                    // preview to the widget process. Native history may still supply generic IDs.
                    val modes = if (!input.online) emptyMap() else withTimeoutOrNull(SOURCE_TIMEOUT_MILLIS) {
                        mlsRouting?.modes(ids)
                    }
                    val protectedIds = if (mlsRouting == null) emptySet() else ids.filterTo(mutableSetOf()) {
                        modes?.get(it) != MlsRoutingMode.Legacy
                    }
                    val native = try {
                        withTimeoutOrNull(SOURCE_TIMEOUT_MILLIS) {
                            mlsMetadata?.recent(input.viewerId, ids, WidgetContract.PER_CHAT_CAP)
                                .orEmpty().filter { it.conversationId in ids }
                        } ?: ids.map { MlsWidgetHistory(it, newest = null, incoming = emptyList()) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // A whole-source vault failure is not evidence of legacy for any row,
                        // even if the routing RPC returned false for a cached conversation.
                        ids.map { MlsWidgetHistory(it, newest = null, incoming = emptyList()) }
                    }
                    val byNativeId = native.associateBy { it.conversationId }
                    val protectedHistories = protectedIds.map { id ->
                        byNativeId[id] ?: MlsWidgetHistory(id, newest = null, incoming = emptyList())
                    } + native.filterNot { it.conversationId in protectedIds }
                    if (!isCurrent(input)) return@withContext null
                    buildWidgetDraft(
                        viewerId = input.viewerId,
                        conversations = input.conversations,
                        messages = input.messages,
                        showPreviews = input.showPreviews,
                        darkTheme = input.darkTheme,
                        nowEpochMillis = clock.now().toEpochMilliseconds(),
                        nativeHistories = protectedHistories,
                    )
                } ?: return
                // An owner can change while a widget draft or an avatar is being read.
                if (!isCurrent(input)) return
                val avatarFiles = avatars.load(draft.avatarRefs)
                if (!isCurrent(input)) return
                val json = WidgetSnapshotJson.encodeToString(WidgetSnapshot.serializer(), draft.snapshot)
                sink.publish(json, avatarFiles)
            }
        }
        reloader.reload()
    }

    private fun isCurrent(
        input: WidgetInput,
        state: AuthState = sessions.authState.value,
        ownerId: String? = owner.userId.value,
    ): Boolean = when (input) {
        WidgetInput.SignedOut -> state is AuthState.SignedOut ||
            state is AuthState.SignedIn && ownerId != state.user.id
        is WidgetInput.Data -> state is AuthState.SignedIn &&
            state.user.id == input.viewerId && ownerId == input.viewerId &&
            input.online == (network?.isOnline?.value ?: true)
    }

    /**
     * Only publishes while the session is signed in **and** the Room database belongs to that very
     * account ([LocalDataOwner]). A `null` owner id alone cannot distinguish "session restoring"
     * from "signed out" (R-OFF-6): during loading and password recovery we emit nothing. Once a
     * different signed-in identity is known, however, the previous owner's snapshot must be erased.
     */
    private fun widgetInput(): Flow<WidgetInput> =
        combine(sessions.authState, owner.userId) { state, ownerId -> state to ownerId }
            .flatMapLatest { (state, ownerId) ->
                when {
                    state is AuthState.SignedOut -> flowOf<WidgetInput>(WidgetInput.SignedOut)
                    state is AuthState.SignedIn && ownerId != null && ownerId == state.user.id -> signedInInput(ownerId)
                    state is AuthState.SignedIn -> flowOf<WidgetInput>(WidgetInput.SignedOut)
                    // Loading or password recovery has no trusted current owner yet.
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
        // A returning connection must reclassify rows hidden while offline even if Room has
        // not changed. A lost connection must promptly replace any earlier plaintext draft.
        network?.isOnline ?: flowOf(true),
    ) { chats, recent, showPreviews, darkTheme, online ->
        WidgetInput.Data(
            viewerId = viewerId,
            conversations = chats,
            messages = recent,
            showPreviews = showPreviews,
            darkTheme = darkTheme,
            online = online,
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
            val online: Boolean,
        ) : WidgetInput
    }

    private companion object {
        const val WRITE_DEBOUNCE_MILLIS: Long = 250
        const val SOURCE_TIMEOUT_MILLIS: Long = 5_000
        const val MAX_ATTEMPTS: Int = 3
        const val RETRY_BACKOFF_MILLIS: Long = 500
    }
}

/** Explicit defaults so the native `Codable`/JSON readers see every key, including `null`s. */
internal val WidgetSnapshotJson: Json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}
