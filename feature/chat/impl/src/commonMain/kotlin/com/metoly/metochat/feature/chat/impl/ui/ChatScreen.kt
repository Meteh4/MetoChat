@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.designsystem.component.LocalMetoToastState
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoHideKeyboardButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.HapticOnNewValue
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.designsystem.keyboard.softwareKeyboardCanDismiss
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.chat.api.LocationViewerRoute
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.MediaEditorScreen
import com.metoly.metochat.feature.chat.impl.ui.attachment.rememberAttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.audio.AudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.audio.rememberAudioPlayback
import com.metoly.metochat.feature.chat.impl.ui.component.ArchivedChatBanner
import com.metoly.metochat.feature.chat.impl.ui.component.ChatTopBar
import com.metoly.metochat.feature.chat.impl.ui.component.LocalReactionFlights
import com.metoly.metochat.feature.chat.impl.ui.component.MessageCallbacks
import com.metoly.metochat.feature.chat.impl.ui.component.MessageList
import com.metoly.metochat.feature.chat.impl.ui.component.MessageListFollowState
import com.metoly.metochat.feature.chat.impl.ui.component.MessageListPlaceholder
import com.metoly.metochat.feature.chat.impl.ui.component.MessageSelectionTopBar
import com.metoly.metochat.feature.chat.impl.ui.component.ReactionFlights
import com.metoly.metochat.feature.chat.impl.ui.component.SeenBySheet
import com.metoly.metochat.feature.chat.impl.ui.component.unseenMessageCount
import com.metoly.metochat.feature.chat.impl.ui.component.actions.ChatDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MessageActionsSheet
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MessageDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MuteConversationDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.SelectedMessagesDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.composer.BlockedPeerBar
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ChatComposer
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ComposerActions
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ComposerFloatingAction
import com.metoly.metochat.feature.chat.impl.ui.component.composer.composerFloatingAction
import com.metoly.metochat.feature.chat.impl.ui.component.rememberMessageListFollowState
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.poll.CreatePollSheet
import com.metoly.metochat.feature.chat.impl.ui.sticker.ChatStickerSheets
import com.metoly.metochat.feature.chat.impl.ui.sticker.OpenedSticker
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerEditorScreen
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_scroll_to_bottom
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_unblocked
import com.metoly.metochat.feature.chat.impl.resources.chat_copied
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_changed_warning
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_first_key_pending
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_identity_warning
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_mismatch_warning
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_scan_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_scan_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_scan_title
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_scan_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_error_key_untrusted
import com.metoly.metochat.feature.chat.impl.resources.chat_error_media_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_no_app_for_file
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_permission
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_too_short
import com.metoly.metochat.feature.chat.impl.resources.chat_error_recording_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_menu_security
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_notifications_muted
import com.metoly.metochat.feature.chat.impl.resources.chat_notifications_unmuted
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_original_not_loaded
import com.metoly.metochat.feature.chat.impl.resources.chat_scroll_to_bottom_unread
import com.metoly.metochat.feature.chat.impl.resources.chat_search_result_missing
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_animation_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_cutout_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_file_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_file_unreadable
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_invalid_pack_name
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_pack_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_processing_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_sticker_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_storage_failure
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_unsupported_file
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_added_to_pack
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_import_skipped
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_imported
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_removed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_saved
import com.metoly.metochat.feature.chat.impl.resources.chat_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_unread_badge_overflow
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.openFileWithDefaultApplication
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Shows the scroll-to-bottom button once the newest rows are this far out of view. */
private const val SCROLL_TO_BOTTOM_THRESHOLD = 3

/** How long a message stays tinted after jumping to it from a quote. */
// Long enough for the jump's two tint pulses (P8), not long enough to sit on the message.
private const val HIGHLIGHT_MILLIS = 700L

/**
 * Row lookups for the current timeline: O(1) selection, quote/search jump, unread-anchor and
 * seen-by lookups once an index has been asked for (R-PERF-8). Creating one is O(1) too — the two
 * maps are built only when a lookup actually needs them. A reaction, read cursor, upload percentage,
 * typing or presence tick rewrites `state.items` on almost every frame, while a quote jump, a
 * selection or the seen-by sheet is a rare user action: eagerly building two N-entry HashMaps for
 * lookups nobody made was O(N) main-thread work on each of those frames (F09/F10).
 *
 * Both lookups happen on the UI thread (composition, click handlers and `LaunchedEffect`), so the
 * caches need no synchronization. [ChatItemIndexCache] keeps one instance while the facts behind
 * those two maps are unchanged, so the maps survive a timeline rebuilt for a reaction or upload.
 */
internal class ChatItemIndex(private val items: List<ChatItemUi>) {
    private var byKeyCache: Map<String, Int>? = null
    private var byMessageIdCache: Map<String, Int>? = null

    fun indexOfKey(key: String): Int? = byKey()[key]

    fun indexOfMessageId(messageId: String): Int? = byMessageId()[messageId]

    private fun byKey(): Map<String, Int> = byKeyCache ?: HashMap<String, Int>(items.size).also { map ->
        items.forEachIndexed { index, item -> map[item.key] = index }
        byKeyCache = map
    }

    private fun byMessageId(): Map<String, Int> = byMessageIdCache ?: HashMap<String, Int>().also { map ->
        items.forEachIndexed { index, item ->
            if (item is MessageItemUi) {
                val messageId = item.messageId
                if (messageId != null && messageId !in map) map[messageId] = index
            }
        }
        byMessageIdCache = map
    }
}

/**
 * Keeps one [ChatItemIndex] while the facts it indexes are unchanged (F03/F09/F11).
 * `remember(state.items)` paid an O(N) deep data-class equality pass on every screen recomposition;
 * worse, a reaction, read cursor or upload tick rebuilds every [ChatItemUi], so the deep comparison
 * failed and dropped an index whose two lazy N-entry HashMaps had already been filled by a quote
 * jump, a selection or the seen-by sheet. The next lookup then walked the whole loaded history again.
 *
 * Only three facts can change those maps: each row's key, whether it is a [MessageItemUi], and its
 * server `messageId`. The last one is why `messageId` is compared explicitly — an optimistic outbox
 * row gaining its server id must invalidate the index or quote jumps would still point at `-1`.
 * Comparing them costs N cheap reads, allocates nothing, and lets every unrelated frame keep both
 * maps and skip the deep equality entirely.
 */
internal class ChatItemIndexCache {
    private var items: List<ChatItemUi>? = null
    private var index: ChatItemIndex? = null

    /** The same index instance while its key and server-id maps would still be identical. */
    fun of(items: List<ChatItemUi>): ChatItemIndex {
        val previous = this.items
        val cached = index
        if (cached != null) {
            if (items === previous) return cached
            if (previous != null && itemsHaveSameIndexFacts(items, previous)) {
                this.items = items
                return cached
            }
        }
        val next = ChatItemIndex(items)
        this.items = items
        index = next
        return next
    }
}

/** Whether both timelines would build exactly the same two lookup maps, without allocating. */
internal fun itemsHaveSameIndexFacts(
    items: List<ChatItemUi>,
    previous: List<ChatItemUi>,
): Boolean {
    if (items.size != previous.size) return false
    for (index in items.indices) {
        val item = items[index]
        val old = previous[index]
        if (item.key != old.key) return false
        if ((item is MessageItemUi) != (old is MessageItemUi)) return false
        val messageId = (item as? MessageItemUi)?.messageId
        if (messageId != (old as? MessageItemUi)?.messageId) return false
    }
    return true
}

/**
 * The message keys a selection may legally point at. Nothing is selected in almost every frame,
 * while the timeline is rebuilt on every reaction, read cursor and upload tick; building an
 * N-entry set for a selection that cannot exist was O(N) main-thread work for no caller (F09/F10).
 * The empty [ImmutableSet] is a singleton, so unrelated state changes cannot hand [MessageList] a
 * fresh set instance either.
 */
internal fun selectableMessageKeys(items: List<ChatItemUi>, hasSelection: Boolean): ImmutableSet<String> =
    if (!hasSelection) {
        persistentSetOf<String>()
    } else {
        // filterIsInstance {}.map {} allocated two throw-away ArrayLists before the immutable copy.
        // One presized builder keeps the same order, de-duplication and key set.
        items.mapNotNullTo(ArrayList<String>(items.size)) {
            (it as? MessageItemUi)?.key
        }.toImmutableSet()
    }

/**
 * Keeps one [ImmutableSet] instance while the message keys a selection can point at are unchanged.
 * A reaction, read cursor or upload tick rebuilds every [ChatItemUi] but not a single key; handing
 * `MessageList` a fresh set for those frames would defeat strong skipping (R-PERF-3, F09/F10/F11).
 */
internal class SelectableKeys {
    private var keys: ImmutableSet<String> = persistentSetOf<String>()
    private var selecting = false
    private var items: List<ChatItemUi>? = null

    /** The shared empty singleton outside selection mode, otherwise a content-stable set. */
    fun of(items: List<ChatItemUi>, hasSelection: Boolean): ImmutableSet<String> {
        if (!hasSelection) {
            selecting = false
            this.items = items
            keys = persistentSetOf<String>()
            return keys
        }
        // The caller invokes this on every screen recomposition (no `remember(state.items, ...)`
        // in front of it): that outer key paid an O(N) deep data-class equality pass just to decide
        // whether to call a cache that already compares the keys far more cheaply. Identical frames
        // are now O(1), so dropping that second guard is strictly cheaper.
        if (selecting && items === this.items) return keys
        if (selecting && itemsHaveSameSelectableKeys(items, keys)) {
            this.items = items
            return keys
        }
        val next = selectableMessageKeys(items, hasSelection = true)
        keys = next
        this.items = items
        selecting = true
        return next
    }
}

/** Whether [items] still describes exactly [keys], without allocating a single collection. */
internal fun itemsHaveSameSelectableKeys(items: List<ChatItemUi>, keys: ImmutableSet<String>): Boolean {
    var count = 0
    for (item in items) {
        val key = (item as? MessageItemUi)?.key ?: continue
        if (key !in keys) return false
        count++
    }
    // A repeated key (malformed data) is de-duplicated by toImmutableSet, so it forces a rebuild
    // rather than a false match.
    return count == keys.size
}

/**
 * The selected rows in timeline order, without the throw-away collections of a
 * `mapNotNull {}.sorted().mapNotNull {}` chain (F09/F10).
 *
 * Nothing is selected in almost every frame, but the timeline is rebuilt for each reaction, read
 * cursor and upload tick; the chain still allocated three empty lists for a selection that cannot
 * exist. Worse, its fresh empty `ArrayList` invalidated every `remember(selectedMessages)` derived
 * value on those frames. `emptyList()` is a shared singleton, so the deletable keys, star candidates
 * and copy text all skip when there is nothing selected. With a real selection, one presized
 * position list and one presized result list replace the chain, preserving the index order and
 * the rule that non-message rows are silently dropped.
 */
internal fun selectedMessagesOf(
    items: List<ChatItemUi>,
    selectedKeys: Set<String>,
    index: ChatItemIndex,
): List<MessageItemUi> {
    if (selectedKeys.isEmpty()) return emptyList()
    val positions = ArrayList<Int>(selectedKeys.size)
    for (key in selectedKeys) {
        val position = index.indexOfKey(key)
        if (position != null) positions.add(position)
    }
    positions.sort()
    val selected = ArrayList<MessageItemUi>(positions.size)
    for (position in positions) {
        val row = items[position] as? MessageItemUi
        if (row != null) selected.add(row)
    }
    return selected
}

/**
 * One pass over the selected rows replaces three separate derivations (F09/F11).
 *
 * `selectedDeletableKeys` filtered and mapped, `starCandidates` filtered again, `areAllStarred`
 * walked that list once more and `selectedCopyText` reversed the rows into a `mapNotNull` chain;
 * each was a separate `remember(selectedMessages)` with its own intermediate lists. This walks the
 * rows once in reverse (the order copy text needs), then restores the two key lists in place.
 *
 * All selectors are injected so the pure helper is testable without real [MessageItemUi] rows.
 */
internal data class SelectionSummary(
    val deletableKeys: List<String>,
    val starKeys: List<String>,
    val copyText: String,
    val canDelete: Boolean,
    val canStar: Boolean,
    val areAllStarred: Boolean,
)

internal fun <T> selectionSummaryOf(
    selected: List<T>,
    keyOf: (T) -> String,
    isDeletable: (T) -> Boolean,
    hasMessageId: (T) -> Boolean,
    isStarred: (T) -> Boolean,
    copyTextOf: (T) -> String?,
): SelectionSummary {
    if (selected.isEmpty()) {
        return SelectionSummary(emptyList(), emptyList(), "", false, false, false)
    }
    val size = selected.size
    val deletableKeys = ArrayList<String>(size)
    val starKeys = ArrayList<String>(size)
    val copyLines = ArrayList<String>(size)
    var allDeletable = true
    var allHaveIds = true
    var allStarred = true
    for (index in size - 1 downTo 0) {
        val row = selected[index]
        val key = keyOf(row)
        if (isDeletable(row)) deletableKeys.add(key) else allDeletable = false
        if (hasMessageId(row)) {
            starKeys.add(key)
            if (!isStarred(row)) allStarred = false
        } else {
            allHaveIds = false
        }
        val text = copyTextOf(row)
        if (text != null && text.isNotBlank()) copyLines.add(text)
    }
    deletableKeys.reverse()
    starKeys.reverse()
    return SelectionSummary(
        deletableKeys = deletableKeys,
        starKeys = starKeys,
        copyText = copyLines.joinToString(separator = "\n"),
        canDelete = allDeletable,
        canStar = allHaveIds,
        areAllStarred = allHaveIds && allStarred,
    )
}

/**
 * Memoises the "N new messages" badge without a deep equality pass over the timeline (F09/F11).
 * [unseenMessageCount] is pure and reads only three inputs: the row list, the scroll flag and the
 * anchor key. `remember(state.items, isScrolledUp, seenNewestKey)` used `equals` on those items, so
 * every screen recomposition — a typing tick, presence change, toast, keyboard inset — first walked
 * all N [ChatItemUi] data classes (and their nested bodies, reactions and receipts) just to decide
 * whether to re-run a function that normally stops after a handful of rows.
 *
 * Identity is enough here: [ChatItemUi] is immutable and the row list is rebuilt, never mutated in
 * place, so a brand-new equal list still produces the same count. A new list therefore costs one
 * cheap O(k) walk up to the anchor instead of an O(N) deep comparison, while an unchanged frame
 * stays O(1). No collection is allocated and no intermediate state is published.
 */
internal class UnseenCountCache {
    private var items: List<ChatItemUi>? = null
    private var isScrolledUp = false
    private var anchorKey: String? = null
    private var count = 0

    /** The cached count only when all three inputs are exactly the ones it was computed from. */
    fun of(items: List<ChatItemUi>, isScrolledUp: Boolean, anchorKey: String?): Int {
        if (items === this.items &&
            isScrolledUp == this.isScrolledUp &&
            anchorKey == this.anchorKey
        ) return count

        val next = unseenMessageCount(items, isScrolledUp, anchorKey)
        this.items = items
        this.isScrolledUp = isScrolledUp
        this.anchorKey = anchorKey
        count = next
        return next
    }
}

/** Where the chat screen leads. */
@Immutable
internal class ChatNavigation(
    val onBack: () -> Unit,
    /** The media viewer at file `position` of message `clientId`. */
    val onOpenMedia: (clientId: String, position: Int) -> Unit,
    val onOpenLocation: (LocationViewerRoute) -> Unit,
    val onPickLocation: () -> Unit,
    val onOpenStarred: () -> Unit,
    val onOpenSearch: () -> Unit = {},
    /** Open the sticker library in a bottom sheet over this chat. */
    val onOpenStickerPicker: (packId: String?, stickerSaved: Boolean) -> Unit = { _, _ -> },
    /** The contact info of the peer of a direct chat (ADR 0029). */
    val onOpenContact: (userId: String) -> Unit,
    /** The info of a group chat: its photo, name, members, notifications (ADR 0029). */
    val onOpenGroup: () -> Unit,
    /** Pick the conversation to forward a message into (ADR 0005 §8). */
    val onForwardMessage: (sourceMessageId: String) -> Unit = {},
)

@Composable
internal fun ChatDestination(
    conversationId: String,
    navigation: ChatNavigation,
    viewModel: ChatViewModel = koinViewModel { parametersOf(conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Read by the recording bar only (ten updates per second).
    val recording = viewModel.recording.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    // The sticker editor and picker cover the chat and its toasts; sticker feedback goes to a
    // host of their own, which each of them shows.
    val stickerToastState = rememberMetoToastState()
    // The media editor covers the chat too; what goes wrong with the staged files is shown on it.
    val mediaToastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val playback = rememberAudioPlayback()
    val onAction: (ChatAction) -> Unit = remember(viewModel) { viewModel::onAction }
    val pickers = rememberAttachmentPickers { picked, source ->
        onAction(ChatAction.AttachFiles(picked.files, source, picked.unreadableCount))
    }
    val requestMicrophone = rememberPermissionRequest(AppPermission.Microphone) { granted ->
        onAction(if (granted) ChatAction.StartRecording else ChatAction.MicrophonePermissionDenied)
    }
    val composerState = rememberTextFieldState()
    val composerFocus = remember { FocusRequester() }

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ChatEffect.PlayAudio -> playback.start(effect.key, effect.uri)
            is ChatEffect.AudioUnavailable -> {
                playback.cancelPreparing(effect.key)
                scope.launch { toastState.show(effect.error.message(), MetoToastKind.Error) }
            }
            is ChatEffect.OpenFile -> if (!openWithDefaultApp(effect.path)) onAction(ChatAction.DocumentNotOpenable)
            is ChatEffect.FillComposer -> {
                composerState.setTextAndPlaceCursorAtEnd(effect.text)
                if (effect.text.isNotEmpty()) composerFocus.requestFocusSafely()
            }
            // A draft is back where it was left: the field waits, without taking the keyboard.
            is ChatEffect.RestoreComposerDraft -> composerState.setTextAndPlaceCursorAtEnd(effect.text)
            is ChatEffect.ConversationMuteChanged -> scope.launch {
                // Worded from the effect: the data of the chat list, the text of the screen (R-LANG-3).
                val confirmations = if (effect.isMuted) {
                    Res.string.chat_notifications_muted
                } else {
                    Res.string.chat_notifications_unmuted
                }
                toastState.show(getString(confirmations))
            }
            is ChatEffect.RequestForward -> navigation.onForwardMessage(effect.messageId)
            ChatEffect.OpenSearch -> navigation.onOpenSearch()
            ChatEffect.ChatDeleted -> navigation.onBack()
            ChatEffect.PeerUnblocked -> scope.launch {
                toastState.show(getString(Res.string.chat_contact_toast_unblocked), MetoToastKind.Success)
            }
            is ChatEffect.ShowStickerLibraryError -> scope.launch {
                val host = if (state.stickerEditor != null) stickerToastState else toastState
                host.show(effect.message(), MetoToastKind.Error)
            }
            is ChatEffect.StickerSaved -> navigation.onOpenStickerPicker(effect.packId, true)
            is ChatEffect.StickerAddedToPack -> scope.launch {
                val text = getString(Res.string.chat_sticker_toast_added_to_pack, effect.packName)
                toastState.show(text, MetoToastKind.Success)
            }
            is ChatEffect.StickersImported -> scope.launch {
                stickerToastState.show(effect.text(), MetoToastKind.Success)
            }
            ChatEffect.StickerRemoved -> scope.launch {
                stickerToastState.show(getString(Res.string.chat_sticker_toast_removed), MetoToastKind.Success)
            }
            // A missing first key is a retryable preparation issue, not a verification task.
            ChatEffect.EncryptionKeyPending -> scope.launch {
                toastState.show(getString(Res.string.chat_e2ee_first_key_pending), MetoToastKind.Info)
            }
            // E2EE: explain missing preparation separately from a mismatched or unusable key.
            is ChatEffect.ShowDecryptionError -> scope.launch {
                val kind = if (effect.reason == MessageError.KeyUnavailable) MetoToastKind.Info else MetoToastKind.Error
                toastState.show(messageErrorText(effect.reason), kind)
            }
            is ChatEffect.KeyUntrusted -> scope.launch {
                toastState.show(getString(Res.string.chat_error_key_untrusted), MetoToastKind.Info)
            }
            // Every other effect reports a failure.
            else -> scope.launch {
                val host = if (state.mediaEditor != null) mediaToastState else toastState
                host.show(effect.message(), MetoToastKind.Error)
            }
        }
    }
    LifecycleResumeEffect(viewModel) {
        onAction(ChatAction.VisibilityChanged(isVisible = true))
        onPauseOrDispose {
            playback.pause()
            onAction(ChatAction.VisibilityChanged(isVisible = false))
        }
    }

    // The screen's toasts: a failure reported while one of its sheets is open is shown on the sheet.
    CompositionLocalProvider(LocalMetoToastState provides toastState) {
        ChatScreen(
            state = state,
            recording = { recording.value },
            toastState = toastState,
            stickerToastState = stickerToastState,
            mediaToastState = mediaToastState,
            playback = playback,
            downloads = viewModel.downloads,
            pickers = pickers,
            requestMicrophone = requestMicrophone,
            onAction = onAction,
            navigation = navigation,
            composerState = composerState,
            composerFocus = composerFocus,
        )
    }
}

/**
 * One conversation: live messages of every kind, typing indicator, read receipts, and the
 * composer with attachments and voice recording.
 *
 * Messages are long-pressed for reactions, reply, copy, edit and delete, and swiped to reply. The
 * attachment menu opens in the composer's header; back closes it first.
 */
@Composable
internal fun ChatScreen(
    state: ChatUiState,
    recording: () -> RecordingUi?,
    toastState: MetoToastState,
    stickerToastState: MetoToastState,
    mediaToastState: MetoToastState,
    playback: AudioPlayback,
    downloads: MediaDownloads,
    pickers: AttachmentPickers,
    requestMicrophone: () -> Unit,
    onAction: (ChatAction) -> Unit,
    navigation: ChatNavigation,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    followState: MessageListFollowState = rememberMessageListFollowState(),
    composerState: TextFieldState = rememberTextFieldState(),
    composerFocus: FocusRequester = remember { FocusRequester() },
) {
    val scope = rememberCoroutineScope()
    val dismissKeyboard = rememberKeyboardDismisser()
    val focusManager = LocalFocusManager.current
    val haptics = rememberMetoHaptics()
    val isRecording by remember(recording) { derivedStateOf { recording() != null } }
    // Recording starts after the permission prompt, so it is felt when it really begins.
    HapticOnNewValue(isRecording.takeIf { it }) { started() }
    var isAttachMenuOpen by rememberSaveable { mutableStateOf(false) }
    // Whether the message field holds focus (the software keyboard is up with it).
    var isComposerFocused by remember { mutableStateOf(false) }
    // Reactions travel from the picker to their bubble: one holder per screen, shared by the sheet
    // that launches a flight and the list that lands it (R-MOT-9).
    val reactionFlights = remember { ReactionFlights() }
    var isPollSheetOpen by rememberSaveable { mutableStateOf(false) }
    var openedSticker by remember { mutableStateOf<OpenedSticker?>(null) }
    var highlightedKey by remember { mutableStateOf<String?>(null) }
    val currentItems by rememberUpdatedState(state.items)
    val currentStickerAssets by rememberUpdatedState(state.stickerAssets)
    val currentScreenVisible by rememberUpdatedState(state.isScreenVisible)
    val currentVotingPollIds by rememberUpdatedState(state.votingPollIds)
    val itemIndexCache = remember { ChatItemIndexCache() }
    val itemIndex = itemIndexCache.of(state.items)
    val currentItemIndex by rememberUpdatedState(itemIndex)
    val peerName = state.peer?.title.orEmpty()
    val selectedMessageKeysState = remember { mutableStateOf<Set<String>>(emptySet()) }
    val onToggleMessageSelection = remember {
        { key: String ->
            val selected = selectedMessageKeysState.value
            selectedMessageKeysState.value = if (key in selected) selected - key else selected + key
        }
    }
    val selection = selectedMessageKeysState.value
    // SelectableKeys already returns one stable instance while the message keys are unchanged;
    // a `remember(state.items, ...)` in front of it only added a redundant deep equality pass.
    val selectableKeys = remember { SelectableKeys() }
    val availableMessageKeys = selectableKeys.of(state.items, hasSelection = selection.isNotEmpty())
    LaunchedEffect(availableMessageKeys) {
        selectedMessageKeysState.value = selectedMessageKeysState.value.intersect(availableMessageKeys)
    }
    // A stable empty ImmutableSet keeps MessageList skippable: an unrelated state change (typing,
    // presence, offline banner) must not hand the list a brand-new Set instance (R-PERF-3).
    val selectedMessageKeys: ImmutableSet<String> = remember(selectedMessageKeysState.value, availableMessageKeys) {
        val selected = selectedMessageKeysState.value.intersect(availableMessageKeys)
        if (selected.isEmpty()) persistentSetOf<String>() else selected.toImmutableSet()
    }
    // Resolve only selected rows; `remember(state.items, ...)` added deep timeline equality on list replacement.
    // The shared empty result keeps the no-selection path allocation-free; active selection reads current rows.
    val selectedMessages = selectedMessagesOf(state.items, selectedMessageKeys, itemIndex)
    val isSelectionMode = selectedMessageKeys.isNotEmpty()
    var isSelectedDeletionDialogVisible by remember { mutableStateOf(false) }
    // The tint of a message the chat jumped to goes away by itself; a new jump restarts it.
    LaunchedEffect(highlightedKey) {
        val jumped = highlightedKey ?: return@LaunchedEffect
        delay(HIGHLIGHT_MILLIS.milliseconds)
        if (highlightedKey == jumped) highlightedKey = null
    }
    // A picked search result: scroll the timeline to that message, paging back until it is there.
    LaunchedEffect(
        state.pendingJumpMessageId,
        state.items,
        state.canLoadOlder,
        state.loadOlderStatus,
    ) {
        val messageId = state.pendingJumpMessageId ?: return@LaunchedEffect
        val index = currentItemIndex.indexOfMessageId(messageId) ?: -1
        when {
            index >= 0 -> {
                listState.animateScrollToItem(index)
                highlightedKey = currentItems.getOrNull(index)?.key
                onAction(ChatAction.SearchJumpHandled)
            }
            // Not loaded yet: page back until it is (automatic loading stops after a failure).
            state.canLoadOlder && state.loadOlderStatus != LoadMoreStatus.Failed -> {
                onAction(ChatAction.LoadOlderMessages)
            }
            else -> {
                toastState.show(getString(Res.string.chat_search_result_missing))
                onAction(ChatAction.SearchJumpHandled)
            }
        }
    }
    val clipboard = LocalClipboard.current
    val uriHandler = LocalUriHandler.current
    // The message whose "Seen by" list is open (ADR 0046); a screen-only state, kept across rotation.
    val seenByState = rememberSaveable { mutableStateOf<String?>(null) }

    // Stable callbacks: created once per onAction (R-PERF-9), so list rows can skip.
    val onLoadOlder = remember(onAction) { { onAction(ChatAction.LoadOlderMessages) } }
    val onRetryLoadOlder = remember(onAction) { { onAction(ChatAction.RetryLoadOlderMessages) } }
    val onMessageDeletionAnimationConsumed = remember(onAction) {
        { id: Long -> onAction(ChatAction.MessageDeletionAnimationConsumed(id)) }
    }
    val callbacks = remember(onAction, navigation, scope, listState, toastState, composerFocus, onToggleMessageSelection, uriHandler, seenByState) {
        MessageCallbacks(
            onRetry = { clientId -> onAction(ChatAction.RetryMessage(clientId)) },
            onDelete = { clientId -> onAction(ChatAction.DeleteMessage(clientId)) },
            onOpenMedia = navigation.onOpenMedia,
            onOpenDocument = { key, source, fileName -> onAction(ChatAction.OpenDocument(key, source, fileName)) },
            onOpenLocation = { latitude, longitude, label ->
                navigation.onOpenLocation(LocationViewerRoute(latitude, longitude, label))
            },
            onPrepareAudio = { key, source -> onAction(ChatAction.PrepareAudio(key, source)) },
            onDownloadMedia = { source, file, isAutomatic ->
                onAction(ChatAction.DownloadMedia(source = source, file = file, isAutomatic = isAutomatic))
            },
            onToggleSelection = onToggleMessageSelection,
            onReply = { key ->
                onAction(ChatAction.StartReply(key))
                composerFocus.requestFocusSafely()
            },
            onOpenQuote = { messageId ->
                val index = currentItemIndex.indexOfMessageId(messageId) ?: -1
                scope.launch {
                    if (index < 0) {
                        toastState.show(getString(Res.string.chat_reply_original_not_loaded))
                    } else {
                        listState.animateScrollToItem(index)
                        highlightedKey = currentItems.getOrNull(index)?.key
                        delay(HIGHLIGHT_MILLIS.milliseconds)
                        highlightedKey = null
                    }
                }
            },
            onToggleReaction = { messageId, emoji -> onAction(ChatAction.ToggleReaction(messageId, emoji)) },
            onOpenSeenBy = { key -> seenByState.value = key },
            onVotePoll = { messageId, optionIds -> onAction(ChatAction.VoteOnPoll(messageId, optionIds)) },
            isVotingOnPoll = { messageId -> messageId in currentVotingPollIds },
            stickerAssetForMessage = { key -> currentStickerAssets.firstOrNull { it.messageKey == key } },
            isScreenVisible = { currentScreenVisible },
            onLoadStickerAsset = { key, source -> onAction(ChatAction.LoadStickerAsset(key, source)) },
            onUnloadStickerAsset = { key -> onAction(ChatAction.UnloadStickerAsset(key)) },
            onOpenSticker = { key, sticker -> openedSticker = OpenedSticker(key, sticker) },
            onOpenLink = { rawUrl ->
                MessageLinks.sanitizeOpenableUrl(rawUrl)?.let { safeUrl ->
                    runCatching { uriHandler.openUri(safeUrl) }
                        .onFailure { error -> Logger.withTag("ChatScreen").w(error) { "Opening an external link failed" } }
                }
            },
        )
    }
    val selection = remember(selectedMessages) {
        selectionSummaryOf(
            selected = selectedMessages,
            keyOf = { it.key },
            isDeletable = { it.messageId != null || it.status == MessageStatusUi.Failed },
            hasMessageId = { it.messageId != null },
            isStarred = { it.isStarred },
            copyTextOf = { it.copyableText() },
        )
    }
    val canDeleteSelected = selection.canDelete
    val canStarSelected = selection.canStar
    val areAllSelectedStarred = selection.areAllStarred
    val onCopySelected = {
        if (selection.copyText.isNotEmpty()) {
            scope.launch {
                clipboard.setClipEntry(plainTextClipEntry(selection.copyText))
                selectedMessageKeysState.value = emptySet()
                if (showsSystemCopyConfirmation) {
                    haptics.success()
                } else {
                    toastState.show(getString(Res.string.chat_copied), MetoToastKind.Success)
                }
            }
        }
    }
    val onToggleSelectedStars = {
        if (canStarSelected) {
            onAction(
                ChatAction.ToggleSelectedStars(
                    keys = selection.starKeys,
                    starred = !areAllSelectedStarred,
                ),
            )
            selectedMessageKeysState.value = emptySet()
        }
    }
    val onOpenSelectedActions: () -> Unit = {
        selectedMessages.singleOrNull()?.let { selected ->
            selectedMessageKeysState.value = emptySet()
            onAction(ChatAction.OpenMessageActions(selected.key))
        }
    }
    val onDeleteSelected = { if (canDeleteSelected) isSelectedDeletionDialogVisible = true }
    LaunchedEffect(canDeleteSelected) {
        if (!canDeleteSelected) isSelectedDeletionDialogVisible = false
    }

    val directSecurity = state.security
    // Identity warnings need a resolved direct-chat contact; an absent peer during the opening
    // load is not evidence that its pinned key belongs to someone else.
    val securityAttention = if (state.isEncrypted && state.peer?.isGroup == false) {
        directSecurity?.attention()
    } else null
    val sendIsBlocked = (state.isEncrypted || directSecurity != null) && state.peer?.isGroup != true &&
        (directSecurity == null || directSecurity.isRejected || !directSecurity.isPeerIdentified ||
            directSecurity.changedSafetyNumber != null || directSecurity.isMismatch || directSecurity.isKeyChangeMismatch)
    val composerActions = remember(onAction, requestMicrophone, playback, haptics, pickers, navigation, sendIsBlocked) {
        ComposerActions(
            onSend = { text ->
                onAction(ChatAction.SendMessage(text))
                !sendIsBlocked
            },
            onTextChanged = { text -> onAction(ChatAction.InputChanged(text)) },
            onRemoveAttachment = { key -> onAction(ChatAction.RemoveAttachment(key)) },
            onOpenAttachment = { key -> onAction(ChatAction.OpenMediaEditor(key)) },
            onRecordRequested = {
                // Recording and playback never overlap.
                playback.pause()
                isAttachMenuOpen = false
                requestMicrophone()
            },
            onStopRecording = { send ->
                if (!send) haptics.discarded()
                onAction(ChatAction.StopRecording(send))
            },
            onPickMedia = {
                isAttachMenuOpen = false
                pickers.pickMedia()
            },
            onTakePhoto = {
                isAttachMenuOpen = false
                pickers.takePhoto?.invoke()
            },
            onPickDocuments = {
                isAttachMenuOpen = false
                pickers.pickDocuments()
            },
            onPickAudio = {
                isAttachMenuOpen = false
                pickers.pickAudio()
            },
            onPickLocation = {
                isAttachMenuOpen = false
                navigation.onPickLocation()
            },
            onPickSticker = {
                isAttachMenuOpen = false
                dismissKeyboard()
                navigation.onOpenStickerPicker(state.activeStickerPackId, false)
            },
            onPickPoll = {
                isAttachMenuOpen = false
                isPollSheetOpen = true
            },
            onToggleAttachMenu = { isAttachMenuOpen = !isAttachMenuOpen },
            onFieldFocusChanged = { focused ->
                isComposerFocused = focused
                // Typing is what the user turned to: the choices get out of the way.
                if (focused) isAttachMenuOpen = false
            },
            onCancelMode = { onAction(ChatAction.CancelComposerMode) },
            onDismissLinkPreview = { onAction(ChatAction.DismissComposerLinkPreview) },
        )
    }
    val onDeleteChat = remember(onAction) { { onAction(ChatAction.RequestChatDeletion) } }

    // Back closes the attachment menu before it leaves the chat.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = isAttachMenuOpen && state.isScreenVisible,
        onBackCompleted = { isAttachMenuOpen = false },
    )
    // Back during a recording discards it (as the cancel button does) instead of leaving the chat
    // with the microphone still on.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = isRecording && state.isScreenVisible,
        onBackCompleted = { composerActions.onStopRecording(false) },
    )
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = state.isScreenVisible && isSelectionMode && !isRecording && !isAttachMenuOpen &&
            !isSelectedDeletionDialogVisible && !isPollSheetOpen,
        onBackCompleted = { selectedMessageKeysState.value = emptySet() },
    )

    Box(modifier = modifier) {
        Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
            ) {
                OfflineBanner(isOffline = state.isOffline)
                // Where the chat is, when it is not in the chat list (ADR 0033): a new message does
                // not bring an archived chat back, so the way out stays in sight.
                ArchivedChatBanner(
                    isArchived = state.isArchived,
                    onUnarchive = { onAction(ChatAction.UnarchiveConversation) },
                )
                // The list runs underneath the floating glass top bar and composer, which blur it; its
                // padding follows their heights in the layout phase only.
                val chatBackdrop = rememberMetoBackdropState()
                var topBarHeight by remember { mutableIntStateOf(0) }
                var composerHeight by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val topBarInset = remember(density) { { with(density) { topBarHeight.toDp() } } }
                val composerInset = remember(density) { { with(density) { composerHeight.toDp() } } }
                // Derived: recomposes only when visibility flips, not on every scroll pixel
                // (R-PERF-6).
                val isScrolledUp by remember(listState) {
                    derivedStateOf { listState.firstVisibleItemIndex > SCROLL_TO_BOTTOM_THRESHOLD }
                }
                // The newest row the reader last had at the bottom: everything above it arrived
                // while they were reading further up, and both the jump-to-latest button and the
                // line in the list count from it. The anchor follows the list while they are at the
                // newest edge, so the auto-scroll that follows a new message never leaves a count —
                // or a line — behind.
                val newestKey = state.items.firstOrNull()?.key
                var seenNewestKey by rememberSaveable { mutableStateOf<String?>(null) }
                LaunchedEffect(newestKey, isScrolledUp) {
                    if (!isScrolledUp) seenNewestKey = newestKey
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxSize().metoBackdropSource(chatBackdrop)) {
                        when {
                            state.isUnavailable -> CenteredMessage(stringResource(Res.string.chat_unavailable))
                            state.isLoading -> MessageListPlaceholder(
                                topInset = topBarInset,
                                bottomInset = composerInset,
                            )
                            else -> {
                                CompositionLocalProvider(LocalReactionFlights provides reactionFlights) {
                                    MessageList(
                                        items = state.items,
                                        isPeerTyping = state.isPeerTyping,
                                        canLoadOlder = state.canLoadOlder,
                                        loadOlderStatus = state.loadOlderStatus,
                                        listState = listState,
                                        followState = followState,
                                        onLoadOlder = onLoadOlder,
                                        onRetryLoadOlder = onRetryLoadOlder,
                                        callbacks = callbacks,
                                        playback = playback,
                                        downloads = downloads,
                                        messageDeletionAnimations = state.messageDeletionAnimations,
                                        onMessageDeletionAnimationConsumed = onMessageDeletionAnimationConsumed,
                                        openingDocumentKey = state.openingDocumentKey,
                                        peerName = peerName,
                                        // The message whose overflow sheet is open stays tinted.
                                        highlightedKey = highlightedKey ?: state.messageActions?.key,
                                        selectedMessageKeys = selectedMessageKeys,
                                        jumpedKey = highlightedKey,
                                        unreadAnchorKey = seenNewestKey,
                                        showUnreadDivider = isScrolledUp,
                                        topInset = topBarInset,
                                        bottomInset = composerInset,
                                    )
                                }
                                if (state.items.isEmpty() && !state.isPeerTyping) {
                                    CenteredMessage(stringResource(Res.string.chat_empty))
                                }
                            }
                        }
                    }
                    CompositionLocalProvider(LocalMetoBackdropState provides chatBackdrop) {
                        val topBarModifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { size -> topBarHeight = size.height }
                        if (isSelectionMode) {
                            MessageSelectionTopBar(
                                selectedCount = selectedMessages.size,
                                canCopy = selection.copyText.isNotEmpty(),
                                canDelete = canDeleteSelected,
                                canStar = canStarSelected,
                                areAllStarred = areAllSelectedStarred,
                                canOpenActions = selectedMessages.size == 1,
                                onExit = { selectedMessageKeysState.value = emptySet() },
                                onCopy = onCopySelected,
                                onDelete = onDeleteSelected,
                                onToggleStar = onToggleSelectedStars,
                                onOpenActions = onOpenSelectedActions,
                                modifier = topBarModifier,
                            )
                        } else {
                            ChatTopBar(
                                peer = state.peer,
                                isPeerOnline = state.isPeerOnline,
                                peerPresenceStatus = state.peerPresenceStatus,
                                isPeerTyping = state.isPeerTyping,
                                isMuted = state.isMuted,
                                onBack = navigation.onBack,
                                onOpenPeer = state.peer?.let { peer ->
                                    val userId = peer.userId
                                    when {
                                        peer.isGroup -> navigation.onOpenGroup
                                        userId != null -> { { navigation.onOpenContact(userId) } }
                                        else -> null
                                    }
                                },
                                onOpenSearch = { onAction(ChatAction.OpenSearch) },
                                onOpenStarred = navigation.onOpenStarred,
                                onOpenMuteDialog = { onAction(ChatAction.OpenMuteDialog) },
                                onUnmute = { onAction(ChatAction.UnmuteConversation) },
                                onDeleteChat = onDeleteChat,
                                modifier = topBarModifier,
                                isEncrypted = state.isEncrypted,
                                onOpenSecurity = if (state.isEncrypted && state.peer?.isGroup != true) {
                                    { onAction(ChatAction.OpenSecurityDialog) }
                                } else null,
                            )
                        }
                        Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                // One floating action over the list: the keyboard's own dismissal
                                // while the field is being typed in (iOS), the jump to the latest
                                // message otherwise (composerFloatingAction keeps them exclusive).
                                if (!state.isUnavailable && !state.isLoading) {
                                    // A handful of rows, counted on recomposition rather than
                                    // stored: the list is the only source of truth for what is new.
                                    // Unchanged frames are O(1); a typing tick must not rescan the
                                    // timeline, and a reaction tick must not deep-compare it either.
                                    val unseenCountCache = remember { UnseenCountCache() }
                                    val unseenCount = unseenCountCache.of(state.items, isScrolledUp, seenNewestKey)
                                    val floatingAction = composerFloatingAction(
                                        isFieldFocused = isComposerFocused && !isRecording,
                                        canHideKeyboard = softwareKeyboardCanDismiss,
                                        isScrolledUp = isScrolledUp,
                                    )
                                    HideKeyboardButton(
                                        visible = floatingAction == ComposerFloatingAction.HideKeyboard,
                                        keyboardIsOpen = isComposerFocused && !isRecording,
                                        onHide = {
                                            focusManager.clearFocus()
                                            dismissKeyboard()
                                        },
                                        modifier = Modifier.align(Alignment.BottomEnd),
                                    )
                                    ScrollToBottomButton(
                                        listState = listState,
                                        isVisible = floatingAction == ComposerFloatingAction.ScrollToBottom,
                                        newMessageCount = unseenCount,
                                        modifier = Modifier.align(Alignment.BottomEnd),
                                    )
                                }
                                // Feedback on the whole screen, so it is drawn last: nothing covers a toast.
                                MetoToastHost(
                                    state = toastState,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(MetoSpacing.md),
                                )
                            }
                            if (state.isPeerBlocked && !state.isUnavailable) {
                                BlockedPeerBar(
                                    peerName = peerName,
                                    onUnblock = { onAction(ChatAction.UnblockPeer) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged { size -> composerHeight = size.height },
                                )
                            } else if (!state.isUnavailable) {
                                if (securityAttention != null) {
                                    // Only a changed/rejected/misattributed key interrupts an
                                    // encrypted chat. An untouched TOFU key never asks for codes.
                                    Text(
                                        text = stringResource(
                                            when (securityAttention) {
                                                ChatSecurityAttention.KeyChanged -> Res.string.chat_e2ee_changed_warning
                                                ChatSecurityAttention.NumberRejected -> Res.string.chat_e2ee_mismatch_warning
                                                ChatSecurityAttention.PeerMismatch -> Res.string.chat_e2ee_identity_warning
                                            },
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.fillMaxWidth()
                                            .clickable(
                                                role = Role.Button,
                                                onClickLabel = stringResource(Res.string.chat_menu_security),
                                            ) { onAction(ChatAction.OpenSecurityDialog) }
                                            .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xs),
                                    )
                                }
                                ChatComposer(
                                    state = composerState,
                                    attachments = state.attachments,
                                    videoPreviews = state.videoPreviews,
                                    canRecordVoice = state.canRecordVoice,
                                    hasUnsendableVideo = state.hasUnsendableVideo,
                                    recording = recording,
                                    mode = state.composerMode,
                                    peerName = peerName,
                                    mentionCandidates = state.mentionCandidates,
                                    isAttachMenuOpen = isAttachMenuOpen,
                                    pickers = pickers,
                                    focusRequester = composerFocus,
                                    actions = composerActions,
                                    isOffline = state.isOffline,
                                    composerLinkPreview = state.composerLinkPreview,
                                    canPoll = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged { size -> composerHeight = size.height },
                                )
                            }
                        }
                    }
                }
            }
        }
        // The editors cover the chat, as the map screens do, with their own back handling.
        state.stickerEditor?.let { editor ->
            StickerEditorScreen(
                editor = editor,
                toastState = stickerToastState,
                onAutoCutout = { onAction(ChatAction.RemoveStickerBackground) },
                onSave = { packId, name, pngBytes -> onAction(ChatAction.SaveStickerEdits(packId, name, pngBytes)) },
                onClose = { onAction(ChatAction.CancelStickerEditor) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        state.mediaEditor?.let { editor ->
            MediaEditorScreen(
                editor = editor,
                attachments = state.attachments,
                videoPreviews = state.videoPreviews,
                canEditVideos = state.canEditVideos,
                canCompressVideos = state.canCompressVideos,
                captionState = composerState,
                isSendBlocked = sendIsBlocked,
                toastState = mediaToastState,
                onAction = onAction,
                onAddMore = pickers.pickMedia,
                onClose = { onAction(ChatAction.CloseMediaEditor) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    // The media editor takes over the screen: the keyboard and the attachment menu go.
    LaunchedEffect(state.isScreenVisible) {
        if (!state.isScreenVisible) dismissKeyboard()
    }
    val isMediaEditorOpen = state.mediaEditor != null
    LaunchedEffect(isMediaEditorOpen) {
        if (isMediaEditorOpen) {
            focusManager.clearFocus()
            isAttachMenuOpen = false
        }
    }

    ChatStickerSheets(
        state = state,
        openedSticker = openedSticker,
        onCloseOpenedSticker = { openedSticker = null },
        onAction = onAction,
    )

    if (isPollSheetOpen) {
        CreatePollSheet(
            onSend = { question, options, multiple ->
                if (!sendIsBlocked) isPollSheetOpen = false
                onAction(ChatAction.SendPoll(MessageDraft.Poll(question, options, multiple)))
            },
            onDismiss = { isPollSheetOpen = false },
        )
    }

    if (isSelectedDeletionDialogVisible && canDeleteSelected) {
        SelectedMessagesDeletionDialog(
            count = selection.deletableKeys.size,
            onDelete = {
                isSelectedDeletionDialogVisible = false
                selectedMessageKeysState.value = emptySet()
                onAction(ChatAction.DeleteSelectedMessages(selection.deletableKeys))
            },
            onDismiss = { isSelectedDeletionDialogVisible = false },
        )
    }

    // Looked up from the list so the sheet follows the message; it closes if the message is gone.
    val seenByKey = seenByState.value
    val seenByReceipt = seenByKey?.let { key ->
        itemIndex.indexOfKey(key)?.let { index -> (state.items[index] as? MessageItemUi)?.groupReceipt }
    }
    seenByReceipt?.let { receipt ->
        SeenBySheet(receipt = receipt, onDismiss = { seenByState.value = null })
    }
    state.messageActions?.let { actions ->
        CompositionLocalProvider(LocalReactionFlights provides reactionFlights) {
            MessageActionsSheet(
                actions = actions,
                onAction = onAction,
                onCopied = {
                    // Android 13+ confirms copies itself; a second message would only repeat it.
                    if (showsSystemCopyConfirmation) {
                        haptics.success()
                    } else {
                        scope.launch { toastState.show(getString(Res.string.chat_copied), MetoToastKind.Success) }
                    }
                },
                onOpenInViewer = { clientId ->
                    // The viewer plays it itself; two players at once would talk over each other.
                    playback.pause()
                    navigation.onOpenMedia(clientId, 0)
                },
                isOffline = state.isOffline,
            )
        }
    }
    state.messageDeletion?.let { deletion ->
        MessageDeletionDialog(
            deletion = deletion,
            onDelete = { forEveryone -> onAction(ChatAction.ConfirmMessageDeletion(forEveryone)) },
            onDismiss = { onAction(ChatAction.DismissMessageDeletion) },
            isOffline = state.isOffline,
        )
    }
    if (state.isMuteDialogVisible) {
        MuteConversationDialog(
            onSelect = { duration -> onAction(ChatAction.MuteConversation(duration)) },
            onDismiss = { onAction(ChatAction.DismissMuteDialog) },
        )
    }
    // The native camera sheet lives outside Compose: resolve its copy before opening either
    // safety-number dialog, and carry the number shown when the scan started for key changes.
    val accentArgb = MaterialTheme.colorScheme.primary.toArgb().toLong()
    val scanTitle = stringResource(Res.string.chat_e2ee_scan_title)
    val scanSubtitle = stringResource(Res.string.chat_e2ee_scan_subtitle)
    val scanCancel = stringResource(Res.string.chat_e2ee_scan_cancel)
    val onScanSafetyNumber = remember(accentArgb, scanTitle, scanSubtitle, scanCancel, onAction) {
        { changedKeyNumber: String? ->
            onAction(
                ChatAction.ScanSafetyNumber(
                    accentArgb = accentArgb,
                    title = scanTitle,
                    subtitle = scanSubtitle,
                    cancelLabel = scanCancel,
                    changedKeyNumber = changedKeyNumber,
                ),
            )
        }
    }
    state.security?.takeIf { security -> security.isDialogVisible && security.changedSafetyNumber == null }
        ?.let { security ->
            SafetyNumberVerificationDialog(
                safetyNumber = security.safetyNumber,
                isMismatch = security.isMismatch,
                isVerified = security.isVerified,
                isPeerIdentified = security.isPeerIdentified,
                onCompared = { shown -> onAction(ChatAction.RecordManualComparison(shown)) },
                onPeerNumber = { entered -> onAction(ChatAction.VerifySafetyNumber(entered)) },
                onDismiss = { onAction(ChatAction.DismissSecurityDialog) },
                onMismatch = { onAction(ChatAction.ReportSafetyNumberMismatch) },
                canScan = security.canScanSafetyNumber,
                onScan = { onScanSafetyNumber(null) },
            )
        }
    // A reinstall, restore or directory substitution: a different key stays pending until the
    // number on the peer's screen is entered/scanned, not merely accepted with a tap.
    state.security?.takeIf { security -> security.isKeyChangeDialogVisible }?.let { security ->
        security.changedSafetyNumber?.let { changedSafetyNumber ->
            PeerKeyChangedDialog(
                newSafetyNumber = changedSafetyNumber,
                isMismatch = security.isKeyChangeMismatch,
                onAccept = { entered -> onAction(ChatAction.AcceptPeerKeyChange(entered, changedSafetyNumber)) },
                onDismiss = { onAction(ChatAction.DismissPeerKeyChange) },
                onMismatch = { onAction(ChatAction.ReportSafetyNumberMismatch) },
                canScan = security.canScanSafetyNumber,
                onScan = { onScanSafetyNumber(changedSafetyNumber) },
            )
        }
    }
    if (state.isDeleteChatDialogVisible) {
        ChatDeletionDialog(
            peerName = peerName,
            isDeleting = state.isDeletingChat,
            onConfirm = { onAction(ChatAction.ConfirmChatDeletion) },
            onDismiss = { onAction(ChatAction.DismissChatDeletion) },
        )
    }
}

private fun MessageItemUi.copyableText(): String? = when (val messageBody = body) {
    is MessageBodyUi.Text -> messageBody.text
    is MessageBodyUi.Images -> messageBody.caption
    is MessageBodyUi.Video -> messageBody.caption
    is MessageBodyUi.AudioFile -> messageBody.caption
    is MessageBodyUi.Document -> messageBody.caption
    is MessageBodyUi.Location -> messageBody.label
    is MessageBodyUi.Audio, is MessageBodyUi.Sticker, is MessageBodyUi.Poll, is MessageBodyUi.System,
    MessageBodyUi.Unsupported, MessageBodyUi.Deleted, MessageBodyUi.Encrypted,
    -> null
}

/** Focuses the field; does nothing while it is not shown (e.g. during a voice recording). */
private fun FocusRequester.requestFocusSafely() {
    try {
        requestFocus()
    } catch (e: IllegalStateException) {
        Logger.withTag("ChatScreen").d(e) { "The message field is not shown; focus skipped" }
    }
}

/**
 * The round glass button that scrolls the message list to the latest message. [isVisible] is the
 * [composerFloatingAction] decision: the keyboard's hide button takes the slot while the field is
 * being typed in.
 *
 * When messages arrived while the reader was further up, the button wears their count on its
 * corner and says it aloud ([newMessageCount]). The list itself is silent about what is above the
 * viewport, so this is the one place in the chat that is allowed to pull — and the count rolls over
 * as more arrive (R-MOT-2). Under reduce motion the badge and the rolling number are fades
 * (R-MOT-8).
 */
@Composable
private fun ScrollToBottomButton(
    listState: LazyListState,
    isVisible: Boolean,
    modifier: Modifier = Modifier,
    newMessageCount: Int = 0,
) {
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val reduceMotion = rememberMetoReduceMotion()
    val showsCount = newMessageCount > 0
    val description = if (showsCount) {
        pluralStringResource(Res.plurals.chat_scroll_to_bottom_unread, newMessageCount, newMessageCount)
    } else {
        stringResource(Res.string.chat_action_scroll_to_bottom)
    }
    Box(modifier = modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm)) {
        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec()),
            exit = fadeOut(motion.defaultEffectsSpec()) + scaleOut(motion.defaultSpatialSpec()),
        ) {
            // Round colored glass: the messages scrolling under it show through.
            MetoGlassFab(onClick = { scope.launch { listState.animateScrollToItem(0) } }, shape = CircleShape) {
                Icon(
                    painter = painterResource(MetoIcons.KeyboardArrowDown),
                    contentDescription = description,
                )
            }
        }
        AnimatedVisibility(
            visible = isVisible && showsCount,
            enter = if (reduceMotion) {
                fadeIn(motion.fastEffectsSpec())
            } else {
                scaleIn(motion.fastSpatialSpec(), initialScale = NEW_MESSAGE_BADGE_ENTER_SCALE) +
                    fadeIn(motion.fastEffectsSpec())
            },
            exit = if (reduceMotion) {
                fadeOut(motion.fastEffectsSpec())
            } else {
                scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec())
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = NewMessageBadgeOverhang, y = -NewMessageBadgeOverhang),
        ) {
            NewMessageBadge(count = newMessageCount)
        }
    }
}

/**
 * The count the jump-to-latest button wears: a small disc on its corner, with the number rolling
 * over as more messages arrive (R-MOT-2). It says nothing on its own — the button underneath
 * carries the description — so it is not read twice.
 */
@Composable
private fun NewMessageBadge(count: Int, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    val reduceMotion = rememberMetoReduceMotion()
    val colors = MaterialTheme.colorScheme
    val shown = count.coerceAtMost(NEW_MESSAGE_BADGE_MAX)
    Box(
        modifier = modifier
            .heightIn(min = NewMessageBadgeSize)
            .widthIn(min = NewMessageBadgeSize)
            .clip(CircleShape)
            .background(colors.primary)
            // A hairline of the surface separates the disc from the glass it sits on.
            .border(MetoBorder.width, colors.surfaceContainerHigh, CircleShape)
            .padding(horizontal = MetoSpacing.xs)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                } else {
                    // The new number rises from below as the old one leaves upwards: the count is
                    // going up, and the movement says so.
                    (slideInVertically(motion.fastSpatialSpec()) { height -> height } + fadeIn(motion.fastEffectsSpec()))
                        .togetherWith(
                            slideOutVertically(motion.fastSpatialSpec()) { height -> -height } + fadeOut(motion.fastEffectsSpec()),
                        )
                }
            },
            label = "newMessageCount",
        ) { number ->
            Text(
                text = if (count > NEW_MESSAGE_BADGE_MAX) {
                    stringResource(Res.string.chat_unread_badge_overflow)
                } else {
                    number.toString()
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.onPrimary,
            )
        }
    }
}

/** How many messages the badge spells out before it says "99+". */
private const val NEW_MESSAGE_BADGE_MAX = 99

/** Small enough to sit on the 48dp button's corner, big enough to hold two digits. */
private val NewMessageBadgeSize = 20.dp

/** How far the badge overhangs the button's corner — enough to read as pinned to it, not floating. */
private val NewMessageBadgeOverhang = 2.dp

/** How small the badge starts before it settles onto the corner. */
private const val NEW_MESSAGE_BADGE_ENTER_SCALE = 0.4f

/**
 * The chat's slot for the shared [MetoHideKeyboardButton]: it appears while the message field holds
 * focus (iOS, [softwareKeyboardCanDismiss]), telling the button when the field took focus, and its
 * tap is the same dismissal the back gesture runs. It shares the slot above the composer with
 * [ScrollToBottomButton] through [composerFloatingAction].
 */
@Composable
private fun HideKeyboardButton(
    visible: Boolean,
    keyboardIsOpen: Boolean,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MetoHideKeyboardButton(
        modifier = modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
        keyboardIsOpen = keyboardIsOpen,
        onDismiss = onHide,
    )
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(MetoSpacing.xl), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Opens a local file in the app the system picks; `false` when no app can open it. */
private fun openWithDefaultApp(path: String): Boolean = try {
    FileKit.openFileWithDefaultApplication(PlatformFile(path))
    true
} catch (e: Exception) {
    Logger.withTag("ChatScreen").w(e) { "No app opened the document" }
    false
}

private suspend fun ChatEffect.message(): String = when (this) {
    is ChatEffect.ShowMessageError -> messageErrorText(error)
    is ChatEffect.ShowConversationError -> getString(error.chatErrorResource())
    is ChatEffect.ShowRecordingError -> when (error) {
        RecordingError.PermissionDenied -> getString(Res.string.chat_error_recording_permission)
        RecordingError.Unsupported -> getString(Res.string.chat_error_recording_unsupported)
        RecordingError.TooShort -> getString(Res.string.chat_error_recording_too_short)
        RecordingError.Failed -> getString(Res.string.chat_error_recording_failed)
    }
    is ChatEffect.ShowMediaError -> error.message()
    is ChatEffect.AudioUnavailable -> error.message()
    ChatEffect.ShowNoAppForDocument -> getString(Res.string.chat_error_no_app_for_file)
    is ChatEffect.ShowStickerLibraryError -> when (error) {
        StickerLibraryError.InvalidPackName -> getString(Res.string.chat_sticker_error_invalid_pack_name)
        StickerLibraryError.PackNotFound -> getString(Res.string.chat_sticker_error_pack_not_found)
        StickerLibraryError.StickerNotFound -> getString(Res.string.chat_sticker_error_sticker_not_found)
        StickerLibraryError.UnsupportedFile -> getString(Res.string.chat_sticker_error_unsupported_file)
        StickerLibraryError.FileTooLarge -> getString(Res.string.chat_sticker_error_file_too_large)
        StickerLibraryError.FileUnreadable -> getString(Res.string.chat_sticker_error_file_unreadable)
        StickerLibraryError.BackgroundRemovalUnavailable -> getString(Res.string.chat_sticker_error_cutout_unavailable)
        StickerLibraryError.ProcessingFailed -> getString(Res.string.chat_sticker_error_processing_failed)
        StickerLibraryError.StorageFailure -> getString(Res.string.chat_sticker_error_storage_failure)
        StickerLibraryError.AnimationTooLong -> getString(Res.string.chat_sticker_error_animation_too_long)
    }
    // Camera failures still allow an optional manual comparison or exception-only peer entry.
    ChatEffect.SafetyNumberScanUnavailable -> getString(Res.string.chat_e2ee_scan_unavailable)
    // Handled by the screen, never shown as text.
    is ChatEffect.PlayAudio, is ChatEffect.OpenFile, is ChatEffect.FillComposer,
    is ChatEffect.RestoreComposerDraft, ChatEffect.ChatDeleted, is ChatEffect.ConversationMuteChanged,
    is ChatEffect.StickerSaved, is ChatEffect.StickerAddedToPack, is ChatEffect.StickersImported,
    ChatEffect.StickerRemoved, ChatEffect.PeerUnblocked, is ChatEffect.RequestForward, ChatEffect.OpenSearch,
    // The E2EE effects are toasted by the screen (see the handler above), not reported as text.
    is ChatEffect.ShowDecryptionError, is ChatEffect.KeyUntrusted, ChatEffect.EncryptionKeyPending,
    -> ""
}

/** "3 stickers added", or with how many files could not be read when some were skipped. */
private suspend fun ChatEffect.StickersImported.text(): String = if (skipped == 0) {
    getPluralString(Res.plurals.chat_sticker_toast_imported, count, count)
} else {
    getString(Res.string.chat_sticker_toast_import_skipped, count, skipped)
}

private suspend fun MediaError.message(): String = when (this) {
    MediaError.NotFound -> getString(Res.string.chat_error_media_not_found)
    MediaError.SessionExpired -> getString(Res.string.chat_error_session_expired)
    MediaError.Network -> getString(Res.string.chat_error_network)
    MediaError.Unknown -> getString(Res.string.chat_error_unknown)
}
