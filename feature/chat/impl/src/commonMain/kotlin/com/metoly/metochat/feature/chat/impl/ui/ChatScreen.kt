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
import androidx.compose.runtime.Stable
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
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.connectivity.OfflineBanner
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.designsystem.keyboard.softwareKeyboardCanDismiss
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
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
import com.metoly.metochat.feature.chat.impl.ui.component.UnreadSummary
import com.metoly.metochat.feature.chat.impl.ui.component.actions.ChatDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MessageDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MuteConversationDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.ReactionPickerSheet
import com.metoly.metochat.feature.chat.impl.ui.component.actions.SelectedMessagesDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.composer.BlockedPeerBar
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ChatComposer
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ComposerActions
import com.metoly.metochat.feature.chat.impl.ui.component.composer.ComposerFloatingAction
import com.metoly.metochat.feature.chat.impl.ui.component.composer.composerFloatingAction
import com.metoly.metochat.feature.chat.impl.ui.component.rememberMessageListFollowState
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaEditorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionAnimationUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import com.metoly.metochat.feature.chat.impl.ui.model.sameChatItemIndexFacts
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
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
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_scan_match
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_scan_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_safety_number_scan_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_safety_number_scan_title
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
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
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
 * seen-by lookups once an index has been asked for (R-PERF-8). Creating one is O(1) too — its
 * key/id maps and unread prefix counts are built only when a lookup needs them. A reaction, read
 * cursor, upload percentage, typing or presence tick can rewrite `state.items` frequently, so
 * eagerly building N-entry lookup structures for unused actions would add avoidable main-thread
 * work on those frames (F09/F10).
 *
 * Both lookups happen on the UI thread (composition, click handlers and `LaunchedEffect`), so the
 * caches need no synchronization. [ChatItemIndexCache] keeps one instance while the facts behind
 * those two maps are unchanged, so the maps survive a timeline rebuilt for a reaction or upload.
 */
@Stable
internal class ChatItemIndex(private var items: List<ChatItemUi>) {
    private var byKeyCache: Map<String, Int>? = null
    private var byMessageIdCache: Map<String, Int>? = null
    private var messageCountsByIndex: IntArray? = null

    /** A same-revision list has identical index facts; retain only its current rows. */
    fun updateItems(items: List<ChatItemUi>) {
        this.items = items
    }

    fun indexOfKey(key: String): Int? = byKey()[key]

    fun indexOfMessageId(messageId: String): Int? = byMessageId()[messageId]

    /** One lazily built prefix count serves unread badges for every anchor on this timeline. */
    fun unreadSummary(anchorKey: String?): UnreadSummary {
        if (anchorKey == null) return UnreadSummary(messageCount = 0, dividerIndex = -1)
        val dividerIndex = indexOfKey(anchorKey) ?: return UnreadSummary(0, -1)
        if (dividerIndex == 0) return UnreadSummary(0, -1)
        val counts = messageCountsByIndex ?: run {
            byKey()
            messageCountsByIndex ?: return UnreadSummary(0, -1)
        }
        return UnreadSummary(messageCount = counts[dividerIndex], dividerIndex = dividerIndex)
    }

    private fun byKey(): Map<String, Int> = byKeyCache ?: HashMap<String, Int>(items.size).also { map ->
        val messageCounts = IntArray(items.size + 1)
        items.forEachIndexed { index, item ->
            map[item.key] = index
            messageCounts[index + 1] = messageCounts[index] + if (item is MessageItemUi) 1 else 0
        }
        messageCountsByIndex = messageCounts
        byKeyCache = map
    }

    private fun byMessageId(): Map<String, Int> = byMessageIdCache ?: HashMap<String, Int>(items.size).also { map ->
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
 * server `messageId`. Production state carries an owner and revision from `ChatItemIdentityCache`,
 * so content-only rebuilt timelines reuse the maps in O(1). The structural comparison remains a
 * fallback for unversioned callers and tests; `messageId` is included because an optimistic outbox
 * row gaining its server id must invalidate quote-jump lookup.
 */
internal class ChatItemIndexCache {
    private var items: List<ChatItemUi>? = null
    private var index: ChatItemIndex? = null
    private var owner: String? = null
    private var itemIndexRevision: Long? = null

    /** Reuses maps in O(1) when a content-only frame carries the same index revision. */
    fun of(
        items: List<ChatItemUi>,
        owner: String = "",
        itemIndexRevision: Long? = null,
    ): ChatItemIndex {
        val previous = this.items
        val cached = index
        if (cached != null) {
            if (items === previous ||
                (itemIndexRevision != null && owner == this.owner && itemIndexRevision == this.itemIndexRevision)
            ) {
                cached.updateItems(items)
                this.items = items
                this.owner = owner
                this.itemIndexRevision = itemIndexRevision
                return cached
            }
            // Keep the structural fallback for callers without a revision token (notably tools/tests).
            if (itemIndexRevision == null && this.itemIndexRevision == null &&
                previous != null && itemsHaveSameIndexFacts(items, previous)
            ) {
                cached.updateItems(items)
                this.items = items
                this.owner = owner
                return cached
            }
        }
        val next = ChatItemIndex(items)
        this.items = items
        this.owner = owner
        this.itemIndexRevision = itemIndexRevision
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
        if (!sameChatItemIndexFacts(item, old)) return false
    }
    return true
}

/**
 * Whether [action], taken from a message's menu, ends the selection the long press started.
 *
 * A row chosen in the menu was chosen for one message, so the selection that opened the menu goes
 * with it. Dismissing the menu is not a choice: the user tapped outside to get back to selecting,
 * so the selection has to survive it (ADR 0005 §7) — anything else would end the multi-select the
 * menu was opened inside of. Opening the menu is not a choice either: it is the same press that
 * started the selection.
 */
internal fun ChatAction.endsMessageSelection(): Boolean = when (this) {
    ChatAction.DismissMessageActions, is ChatAction.OpenMessageActions -> false
    else -> true
}

/**
 * Keeps only still-present message keys from the small active selection. [ChatItemIndex] already
 * indexes every row for quote jumps and selected-message resolution, so checking these keys avoids
 * rebuilding and comparing a second O(N) set on each timeline update (F09/F11).
 *
 * The empty [ImmutableSet] is a singleton; selection-free frames do not read [items] or allocate.
 */
internal fun selectedMessageKeysOf(
    items: List<ChatItemUi>,
    selectedKeys: Set<String>,
    index: ChatItemIndex,
): ImmutableSet<String> {
    if (selectedKeys.isEmpty()) return persistentSetOf<String>()
    val validKeys = ArrayList<String>(selectedKeys.size)
    for (key in selectedKeys) {
        val position = index.indexOfKey(key) ?: continue
        if (items.getOrNull(position) is MessageItemUi) validKeys.add(key)
    }
    return if (validKeys.isEmpty()) persistentSetOf<String>() else validKeys.toImmutableSet()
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
 * `selectedDeletableKeys` filtered and mapped, `starCandidates` filtered again and `areAllStarred`
 * walked that list once more; each was a separate `remember(selectedMessages)` with its own
 * intermediate lists. This walks the rows once, in timeline order, so the key lists stay ordered
 * and nothing has to be reversed afterwards. Copy is the one thing left to the tap: the pass only
 * notes whether the batch has text, so no string is built for a menu that is never opened.
 *
 * All selectors are injected so the pure helper is testable without real [MessageItemUi] rows.
 */
internal data class SelectionSummary(
    val deletableKeys: List<String>,
    val starKeys: List<String>,
    val canCopy: Boolean,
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
        return SelectionSummary(emptyList(), emptyList(), false, false, false, false)
    }
    val size = selected.size
    val deletableKeys = ArrayList<String>(size)
    val starKeys = ArrayList<String>(size)
    var canCopy = false
    var allDeletable = true
    var allHaveIds = true
    var allStarred = true
    for (index in 0 until size) {
        val row = selected[index]
        val key = keyOf(row)
        if (isDeletable(row)) deletableKeys.add(key) else allDeletable = false
        if (hasMessageId(row)) {
            starKeys.add(key)
            if (!isStarred(row)) allStarred = false
        } else {
            allHaveIds = false
        }
        // Only whether there is text to copy: the text itself is joined when Copy is tapped.
        if (!canCopy && copyTextOf(row) != null) canCopy = true
    }
    return SelectionSummary(
        deletableKeys = deletableKeys,
        starKeys = starKeys,
        canCopy = canCopy,
        canDelete = allDeletable,
        canStar = allHaveIds,
        areAllStarred = allHaveIds && allStarred,
    )
}

/**
 * Memoises both unread UI projections by the identity of the cached row index (F09/F11). The
 * index lazily builds the key map and message-count prefix once; the cache then resolves every
 * anchor in O(1), and content-only timeline rebuilds reuse that summary when index facts are stable.
 */
internal class UnreadSummaryCache {
    private var index: ChatItemIndex? = null
    private var isScrolledUp = false
    private var anchorKey: String? = null
    private var measured = UnreadSummary(messageCount = 0, dividerIndex = -1)
    private var summary = measured

    /** Returns the cached count and divider position only for the exact input tuple. */
    fun of(index: ChatItemIndex, isScrolledUp: Boolean, anchorKey: String?): UnreadSummary {
        if (index === this.index && anchorKey == this.anchorKey) {
            if (isScrolledUp == this.isScrolledUp) return summary
            this.isScrolledUp = isScrolledUp
            summary = if (isScrolledUp) measured else measured.copy(messageCount = 0)
            return summary
        }

        // Keep the full count in the cache even while the badge is hidden, so changing only the
        // scroll flag can reuse both values without another pass up to the anchor.
        measured = index.unreadSummary(anchorKey)
        this.index = index
        this.isScrolledUp = isScrolledUp
        this.anchorKey = anchorKey
        summary = if (isScrolledUp) measured else measured.copy(messageCount = 0)
        return summary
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
                val host = if (viewModel.stickerEditor.value != null) stickerToastState else toastState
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
            ChatEffect.MlsSafetyNumberMatched -> scope.launch {
                toastState.show(getString(Res.string.chat_mls_comparison_scan_match), MetoToastKind.Info)
            }
            ChatEffect.MlsSafetyNumberMismatch -> scope.launch {
                toastState.show(getString(Res.string.chat_mls_comparison_scan_mismatch), MetoToastKind.Error)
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
                val host = if (viewModel.mediaEditor.value != null) mediaToastState else toastState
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
            isPeerTyping = viewModel.isPeerTyping,
            peerPresenceStatus = viewModel.peerPresenceStatus,
            peerOnlineMemberCount = viewModel.peerOnlineMemberCount,
            stickerLibrary = viewModel.stickerLibrary,
            stickerAssets = viewModel.stickerAssets,
            votingPollIds = viewModel.votingPollIds,
            pagingState = viewModel.pagingState,
            securityState = viewModel.securityState,
            availabilityState = viewModel.availabilityState,
            openingDocumentKey = viewModel.openingDocumentKey,
            messageDeletion = viewModel.messageDeletion,
            messageActions = viewModel.messageActions,
            messageDeletionAnimations = viewModel.messageDeletionAnimations,
            stickerEditor = viewModel.stickerEditor,
            mediaEditor = viewModel.mediaEditor,
            stagedAttachments = viewModel.stagedAttachments,
            composerMode = viewModel.composerMode,
            deviceCapabilities = viewModel.deviceCapabilities,
            pendingJumpMessageId = viewModel.pendingJumpMessageId,
            composerLinkPreview = viewModel.composerLinkPreview,
            mentionCandidates = viewModel.mentionCandidates,
            isPeerBlocked = viewModel.isPeerBlocked,
            activeStickerPackId = viewModel.activeStickerPackId,
            isMuted = viewModel.isMuted,
            isArchived = viewModel.isArchived,
            isMuteDialogVisible = viewModel.isMuteDialogVisible,
            chatDeletionDialog = viewModel.chatDeletionDialog,
            isOffline = viewModel.isOffline,
            isScreenVisible = viewModel.isScreenVisible,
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

@Composable
private fun SearchResultJumpEffect(
    pendingJumpMessageId: StateFlow<String?>,
    pagingState: StateFlow<ChatPagingUi>,
    items: ImmutableList<ChatItemUi>,
    itemIndex: ChatItemIndex,
    listState: LazyListState,
    toastState: MetoToastState,
    onAction: (ChatAction) -> Unit,
    onHighlight: (String?) -> Unit,
) {
    val messageId by pendingJumpMessageId.collectAsStateWithLifecycle()
    val paging by pagingState.collectAsStateWithLifecycle()
    LaunchedEffect(messageId, items, paging.canLoadOlder, paging.loadOlderStatus) {
        val target = messageId ?: return@LaunchedEffect
        val index = itemIndex.indexOfMessageId(target) ?: -1
        when {
            index >= 0 -> {
                listState.animateScrollToItem(index)
                onHighlight(items.getOrNull(index)?.key)
                onAction(ChatAction.SearchJumpHandled)
            }
            // Not loaded yet: page back until it is (automatic loading stops after a failure).
            paging.canLoadOlder && paging.loadOlderStatus != LoadMoreStatus.Failed -> {
                onAction(ChatAction.LoadOlderMessages)
            }
            else -> {
                toastState.show(getString(Res.string.chat_search_result_missing))
                onAction(ChatAction.SearchJumpHandled)
            }
        }
    }
}

@Composable
private fun ComposerLinkPreviewStateContent(
    composerLinkPreview: StateFlow<ComposerLinkPreviewUi?>,
    content: @Composable (ComposerLinkPreviewUi?) -> Unit,
) {
    val preview by composerLinkPreview.collectAsStateWithLifecycle()
    content(preview)
}

@Composable
private fun MessageActionsStateContent(
    messageActions: StateFlow<MessageActionsUi?>,
    content: @Composable (MessageActionsUi?) -> Unit,
) {
    val actions by messageActions.collectAsStateWithLifecycle()
    content(actions)
}

@Composable
private fun ChatPagingStateContent(
    pagingState: StateFlow<ChatPagingUi>,
    content: @Composable (ChatPagingUi) -> Unit,
) {
    val paging by pagingState.collectAsStateWithLifecycle()
    content(paging)
}

@Composable
private fun MentionCandidatesStateContent(
    mentionCandidates: StateFlow<ImmutableList<MentionCandidateUi>>,
    content: @Composable (ImmutableList<MentionCandidateUi>) -> Unit,
) {
    val candidates by mentionCandidates.collectAsStateWithLifecycle()
    content(candidates)
}

@Composable
private fun ScreenVisibilityStateContent(
    isScreenVisible: StateFlow<Boolean>,
    content: @Composable (Boolean) -> Unit,
) {
    val visible by isScreenVisible.collectAsStateWithLifecycle()
    content(visible)
}

@Composable
private fun DismissKeyboardWhenScreenHidden(
    isScreenVisible: StateFlow<Boolean>,
    dismissKeyboard: () -> Unit,
) {
    val visible by isScreenVisible.collectAsStateWithLifecycle()
    LaunchedEffect(visible) {
        if (!visible) dismissKeyboard()
    }
}

@Composable
private fun ConnectivityStateContent(
    isOffline: StateFlow<Boolean>,
    content: @Composable (isOffline: Boolean) -> Unit,
) {
    val offline by isOffline.collectAsStateWithLifecycle()
    content(offline)
}

@Composable
private fun MessageDeletionDialogStateContent(
    messageDeletion: StateFlow<MessageDeletionUi?>,
    isOffline: StateFlow<Boolean>,
    onDelete: (forEveryone: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val deletion by messageDeletion.collectAsStateWithLifecycle()
    deletion?.let { current ->
        ConnectivityStateContent(isOffline = isOffline) { offline ->
            MessageDeletionDialog(
                deletion = current,
                onDelete = onDelete,
                onDismiss = onDismiss,
                isOffline = offline,
            )
        }
    }
}

@Composable
private fun PeerBlockedStateContent(
    isPeerBlocked: StateFlow<Boolean>,
    content: @Composable (Boolean) -> Unit,
) {
    val isBlocked by isPeerBlocked.collectAsStateWithLifecycle()
    content(isBlocked)
}

@Composable
private fun DeviceCapabilitiesStateContent(
    deviceCapabilities: StateFlow<ChatDeviceCapabilitiesUi>,
    content: @Composable (ChatDeviceCapabilitiesUi) -> Unit,
) {
    val capabilities by deviceCapabilities.collectAsStateWithLifecycle()
    content(capabilities)
}

@Composable
private fun ComposerModeStateContent(
    composerMode: StateFlow<ComposerModeUi>,
    content: @Composable (ComposerModeUi) -> Unit,
) {
    val mode by composerMode.collectAsStateWithLifecycle()
    content(mode)
}

@Composable
private fun StagedAttachmentsStateContent(
    stagedAttachments: StateFlow<ChatStagedAttachmentsUi>,
    content: @Composable (ChatStagedAttachmentsUi) -> Unit,
) {
    val staged by stagedAttachments.collectAsStateWithLifecycle()
    content(staged)
}

@Composable
private fun StickerEditorStateContent(
    stickerEditor: StateFlow<StickerEditorUi?>,
    content: @Composable (StickerEditorUi?) -> Unit,
) {
    val editor by stickerEditor.collectAsStateWithLifecycle()
    content(editor)
}

@Composable
private fun MediaEditorStateContent(
    mediaEditor: StateFlow<MediaEditorUi?>,
    onEditorOpened: () -> Unit,
    content: @Composable (MediaEditorUi?) -> Unit,
) {
    val editor by mediaEditor.collectAsStateWithLifecycle()
    LaunchedEffect(editor != null) {
        if (editor != null) onEditorOpened()
    }
    content(editor)
}

@Composable
private fun TypingStateContent(
    isPeerTyping: StateFlow<Boolean>,
    content: @Composable (isTyping: Boolean) -> Unit,
) {
    val isTyping by isPeerTyping.collectAsStateWithLifecycle()
    content(isTyping)
}

@Composable
private fun ChatTopBarStateContent(
    isPeerTyping: StateFlow<Boolean>,
    peerPresenceStatus: StateFlow<PresenceStatusLabel?>,
    peerOnlineMemberCount: StateFlow<Int>,
    isMuted: StateFlow<Boolean>,
    content: @Composable (isTyping: Boolean, presenceStatus: PresenceStatusLabel?, onlineMemberCount: Int, isMuted: Boolean) -> Unit,
) {
    val isTyping by isPeerTyping.collectAsStateWithLifecycle()
    val presenceStatus by peerPresenceStatus.collectAsStateWithLifecycle()
    val onlineMemberCount by peerOnlineMemberCount.collectAsStateWithLifecycle()
    val muted by isMuted.collectAsStateWithLifecycle()
    content(isTyping, presenceStatus, onlineMemberCount, muted)
}

@Composable
private fun ArchivedChatBannerStateContent(
    isArchived: StateFlow<Boolean>,
    onUnarchive: () -> Unit,
) {
    val archived by isArchived.collectAsStateWithLifecycle()
    ArchivedChatBanner(isArchived = archived, onUnarchive = onUnarchive)
}

@Composable
private fun MuteDialogStateContent(
    isMuteDialogVisible: StateFlow<Boolean>,
    onSelect: (MuteDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    val isVisible by isMuteDialogVisible.collectAsStateWithLifecycle()
    if (isVisible) {
        MuteConversationDialog(onSelect = onSelect, onDismiss = onDismiss)
    }
}

@Composable
private fun ChatDeletionDialogStateContent(
    dialogState: StateFlow<ChatDeletionDialogUi>,
    peerName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by dialogState.collectAsStateWithLifecycle()
    if (state.isVisible) {
        ChatDeletionDialog(
            peerName = peerName,
            isDeleting = state.isDeleting,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

/**
 * One conversation: live messages of every kind, typing indicator, read receipts, and the
 * composer with attachments and voice recording.
 *
 * A long press on a message selects it and opens that message's menu (reactions, reply, forward,
 * copy, star, edit, open in full screen, delete) in a card anchored to its bubble; tapping outside
 * dismisses the menu and leaves the selection, so several messages can still be selected. Swiping
 * a message to the right starts a reply. The attachment menu opens in the composer's header; back
 * closes it first.
 */
@Composable
internal fun ChatScreen(
    state: ChatUiState,
    isPeerTyping: StateFlow<Boolean>,
    peerPresenceStatus: StateFlow<PresenceStatusLabel?>,
    peerOnlineMemberCount: StateFlow<Int>,
    stickerLibrary: StateFlow<ChatStickerLibraryState>,
    stickerAssets: StateFlow<ImmutableList<StickerAssetUi>>,
    votingPollIds: StateFlow<ImmutableList<String>>,
    pagingState: StateFlow<ChatPagingUi>,
    securityState: StateFlow<ChatSecurityStateUi>,
    availabilityState: StateFlow<ChatAvailabilityUi>,
    openingDocumentKey: StateFlow<String?>,
    messageDeletion: StateFlow<MessageDeletionUi?>,
    messageActions: StateFlow<MessageActionsUi?>,
    messageDeletionAnimations: StateFlow<ImmutableList<MessageDeletionAnimationUi>>,
    stickerEditor: StateFlow<StickerEditorUi?>,
    mediaEditor: StateFlow<MediaEditorUi?>,
    stagedAttachments: StateFlow<ChatStagedAttachmentsUi>,
    composerMode: StateFlow<ComposerModeUi>,
    deviceCapabilities: StateFlow<ChatDeviceCapabilitiesUi>,
    pendingJumpMessageId: StateFlow<String?>,
    composerLinkPreview: StateFlow<ComposerLinkPreviewUi?>,
    mentionCandidates: StateFlow<ImmutableList<MentionCandidateUi>>,
    isPeerBlocked: StateFlow<Boolean>,
    activeStickerPackId: StateFlow<String?>,
    isMuted: StateFlow<Boolean>,
    isArchived: StateFlow<Boolean>,
    isMuteDialogVisible: StateFlow<Boolean>,
    chatDeletionDialog: StateFlow<ChatDeletionDialogUi>,
    isOffline: StateFlow<Boolean>,
    isScreenVisible: StateFlow<Boolean>,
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
    val securityUi by securityState.collectAsStateWithLifecycle()
    val availabilityUi by availabilityState.collectAsStateWithLifecycle()
    // The bubble menu needs connectivity while it is open: losing it disables Edit and the
    // reactions in place, with their reasons (R-OFF-10).
    val offline by isOffline.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val haptics = rememberMetoHaptics()
    val isRecording by remember(recording) { derivedStateOf { recording() != null } }
    // Recording starts after the permission prompt, so it is felt when it really begins.
    HapticOnNewValue(isRecording.takeIf { it }) { started() }
    var isAttachMenuOpen by rememberSaveable { mutableStateOf(false) }
    // The message whose full emoji picker is open; the bubble menu and that sheet never share one
    // message, so `+` moves the same actions state from the anchored menu into the sheet.
    var reactionPickerKey by rememberSaveable { mutableStateOf<String?>(null) }
    // Whether the message field holds focus (the software keyboard is up with it).
    var isComposerFocused by remember { mutableStateOf(false) }
    // Reactions travel from the picker to their bubble: one holder per screen, shared by the sheet
    // that launches a flight and the list that lands it (R-MOT-9).
    val reactionFlights = remember { ReactionFlights() }
    var isPollSheetOpen by rememberSaveable { mutableStateOf(false) }
    var openedSticker by remember { mutableStateOf<OpenedSticker?>(null) }
    var highlightedKey by remember { mutableStateOf<String?>(null) }
    val currentItems by rememberUpdatedState(state.items)
    val itemIndexCache = remember { ChatItemIndexCache() }
    val itemIndex = itemIndexCache.of(
        items = state.items,
        owner = state.itemIndexOwner,
        itemIndexRevision = state.itemIndexRevision,
    )
    val currentItemIndex by rememberUpdatedState(itemIndex)
    val peerName = state.peer?.title.orEmpty()
    val selectedMessageKeysState = remember { mutableStateOf<Set<String>>(emptySet()) }
    val onToggleMessageSelection = remember {
        { key: String ->
            val selected = selectedMessageKeysState.value
            selectedMessageKeysState.value = if (key in selected) selected - key else selected + key
        }
    }
    val selectedKeys = selectedMessageKeysState.value
    // Validate only the selected keys against the shared O(1) row index. `remember` uses the index
    // identity, which survives timeline updates that change no row keys or message ids.
    val selectedMessageKeys: ImmutableSet<String> = remember(selectedKeys, itemIndex) {
        selectedMessageKeysOf(state.items, selectedKeys, itemIndex)
    }
    LaunchedEffect(itemIndex, selectedKeys) {
        // selectedMessageKeys is a subset of selectedKeys; a size change means a selected row vanished.
        if (selectedMessageKeys.size != selectedKeys.size) selectedMessageKeysState.value = selectedMessageKeys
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
    SearchResultJumpEffect(
        pendingJumpMessageId = pendingJumpMessageId,
        pagingState = pagingState,
        items = state.items,
        itemIndex = currentItemIndex,
        listState = listState,
        toastState = toastState,
        onAction = onAction,
        onHighlight = { key -> highlightedKey = key },
    )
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
    val callbacks = remember(
        onAction,
        navigation,
        scope,
        listState,
        toastState,
        haptics,
        playback,
        composerFocus,
        onToggleMessageSelection,
        uriHandler,
        seenByState,
        stickerAssets,
        votingPollIds,
        openingDocumentKey,
    ) {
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
            // Opening the menu leaves the selection alone: the long press that opened it selected
            // the message, and that selection is what tapping outside returns the user to.
            onOpenMessageActions = { key -> onAction(ChatAction.OpenMessageActions(key)) },
            onChatAction = { action ->
                // A row chosen in the menu is about that one message, so the selection the long press
                // started ends with it. Dismissing ends nothing: the selection stays, so tapping
                // outside and picking more messages keeps working (ADR 0005 §7).
                if (action.endsMessageSelection()) selectedMessageKeysState.value = emptySet()
                onAction(action)
            },
            onCopyText = { text ->
                scope.launch {
                    clipboard.setClipEntry(plainTextClipEntry(text))
                    selectedMessageKeysState.value = emptySet()
                    // Android 13+ confirms copies itself; a second message would only repeat it.
                    if (showsSystemCopyConfirmation) {
                        haptics.success()
                    } else {
                        toastState.show(getString(Res.string.chat_copied), MetoToastKind.Success)
                    }
                    // The menu is a row of the screen's state: copying finishes and closes it.
                    onAction(ChatAction.DismissMessageActions)
                }
            },
            onOpenInViewer = { clientId ->
                // The viewer plays it itself; two players at once would talk over each other.
                playback.pause()
                navigation.onOpenMedia(clientId, 0)
            },
            onOpenReactionPicker = { key -> reactionPickerKey = key },
            onVotePoll = { messageId, optionIds -> onAction(ChatAction.VoteOnPoll(messageId, optionIds)) },
            votingPollIds = votingPollIds,
            openingDocumentKey = openingDocumentKey,
            stickerAssets = stickerAssets,
            isScreenVisible = { isScreenVisible.value },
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
    val canCopySelected = selection.canCopy
    val canDeleteSelected = selection.canDelete
    val canStarSelected = selection.canStar
    val areAllSelectedStarred = selection.areAllStarred
    val onCopySelected = {
        // Newest first, as a chat transcript reads: the batch is joined only now, for a row the
        // user actually chose. Blank captions leave the clipboard alone rather than empty it.
        val text = selectedMessages.asReversed()
            .mapNotNull { row -> row.copyableText()?.takeIf { line -> line.isNotBlank() } }
            .joinToString(separator = "\n")
        if (canCopySelected && text.isNotEmpty()) {
            scope.launch {
                clipboard.setClipEntry(plainTextClipEntry(text))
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
        // The same menu the long press opens, and the same promise: the selection stays, so
        // dismissing the menu returns the user to it rather than out of it (ADR 0005 §7).
        selectedMessages.singleOrNull()?.let { selected ->
            onAction(ChatAction.OpenMessageActions(selected.key))
        }
    }
    val onDeleteSelected = { if (canDeleteSelected) isSelectedDeletionDialogVisible = true }
    LaunchedEffect(canDeleteSelected) {
        if (!canDeleteSelected) isSelectedDeletionDialogVisible = false
    }

    val directSecurity = securityUi.security
    // Identity warnings need a resolved direct-chat contact; an absent peer during the opening
    // load is not evidence that its pinned key belongs to someone else.
    val securityAttention = if (securityUi.isEncrypted && state.peer?.isGroup == false) {
        directSecurity?.attention()
    } else null
    val sendIsBlocked = (securityUi.isEncrypted || directSecurity != null) && state.peer?.isGroup != true &&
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
                navigation.onOpenStickerPicker(activeStickerPackId.value, false)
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

    ScreenVisibilityStateContent(isScreenVisible = isScreenVisible) { visible ->
        // Back closes the attachment menu before it leaves the chat.
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = isAttachMenuOpen && visible,
            onBackCompleted = { isAttachMenuOpen = false },
        )
        // Back during a recording discards it (as the cancel button does) instead of leaving the chat
        // with the microphone still on.
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = isRecording && visible,
            onBackCompleted = { composerActions.onStopRecording(false) },
        )
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = visible && isSelectionMode && !isRecording && !isAttachMenuOpen &&
                !isSelectedDeletionDialogVisible && !isPollSheetOpen,
            onBackCompleted = { selectedMessageKeysState.value = emptySet() },
        )
    }

    Box(modifier = modifier) {
        Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
            ) {
                ConnectivityStateContent(isOffline = isOffline) { offline ->
                    OfflineBanner(isOffline = offline)
                }
                // Where the chat is, when it is not in the chat list (ADR 0033): a new message does
                // not bring an archived chat back, so the way out stays in sight.
                ArchivedChatBannerStateContent(isArchived = isArchived) {
                    onAction(ChatAction.UnarchiveConversation)
                }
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
                val unreadSummaryCache = remember { UnreadSummaryCache() }
                val unreadSummary = if (availabilityUi.isUnavailable || availabilityUi.isLoading) {
                    UnreadSummary(messageCount = 0, dividerIndex = -1)
                } else {
                    unreadSummaryCache.of(itemIndex, isScrolledUp, seenNewestKey)
                }
                LaunchedEffect(newestKey, isScrolledUp) {
                    if (!isScrolledUp) seenNewestKey = newestKey
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxSize().metoBackdropSource(chatBackdrop)) {
                        when {
                            availabilityUi.isUnavailable -> CenteredMessage(stringResource(Res.string.chat_unavailable))
                            availabilityUi.isLoading -> MessageListPlaceholder(
                                topInset = topBarInset,
                                bottomInset = composerInset,
                            )
                            else -> {
                                TypingStateContent(isPeerTyping) { isTyping ->
                                    ChatPagingStateContent(pagingState = pagingState) { paging ->
                                        MessageActionsStateContent(messageActions = messageActions) { actions ->
                                            CompositionLocalProvider(LocalReactionFlights provides reactionFlights) {
                                                MessageList(
                                                    items = state.items,
                                                    itemIndexOwner = state.itemIndexOwner,
                                                    itemIndexRevision = state.itemIndexRevision,
                                                    burstRevision = state.burstRevision,
                                                    isPeerTyping = isTyping,
                                                    canLoadOlder = paging.canLoadOlder,
                                                    loadOlderStatus = paging.loadOlderStatus,
                                                    listState = listState,
                                                    followState = followState,
                                                    onLoadOlder = onLoadOlder,
                                                    onRetryLoadOlder = onRetryLoadOlder,
                                                    callbacks = callbacks,
                                                    playback = playback,
                                                    downloads = downloads,
                                                    messageDeletionAnimations = messageDeletionAnimations,
                                                    onMessageDeletionAnimationConsumed = onMessageDeletionAnimationConsumed,
                                                    peerName = peerName,
                                                    // The message whose menu is open stays tinted.
                                                    highlightedKey = highlightedKey ?: actions?.key,
                                                    selectedMessageKeys = selectedMessageKeys,
                                                    // The picker sheet shows the same message: its
                                                    // menu waits, so the two never overlap.
                                                    actions = actions?.takeIf { it.key != reactionPickerKey },
                                                    isOffline = offline,
                                                    jumpedKey = highlightedKey,
                                                    unreadDividerIndex = unreadSummary.dividerIndex,
                                                    showUnreadDivider = isScrolledUp,
                                                    topInset = topBarInset,
                                                    bottomInset = composerInset,
                                                )
                                            }
                                        }
                                    }
                                    if (state.items.isEmpty() && !isTyping) {
                                        CenteredMessage(stringResource(Res.string.chat_empty))
                                    }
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
                                canCopy = canCopySelected,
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
                            ChatTopBarStateContent(
                                isPeerTyping = isPeerTyping,
                                peerPresenceStatus = peerPresenceStatus,
                                peerOnlineMemberCount = peerOnlineMemberCount,
                                isMuted = isMuted,
                            ) { isTyping, presenceStatus, onlineMemberCount, muted ->
                                val peer = remember(state.peer, onlineMemberCount) {
                                    state.peer?.copy(onlineMemberCount = onlineMemberCount)
                                }
                                ChatTopBar(
                                    peer = peer,
                                    isPeerOnline = presenceStatus is PresenceStatusLabel.Online,
                                    peerPresenceStatus = presenceStatus,
                                    isPeerTyping = isTyping,
                                    isMuted = muted,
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
                                    isEncrypted = securityUi.isEncrypted,
                                    onOpenSecurity = if (securityUi.isEncrypted && state.peer?.isGroup != true) {
                                        { onAction(ChatAction.OpenSecurityDialog) }
                                    } else null,
                                )
                            }
                        }
                        Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                // One floating action over the list: the keyboard's own dismissal
                                // while the field is being typed in (iOS), the jump to the latest
                                // message otherwise (composerFloatingAction keeps them exclusive).
                                if (!availabilityUi.isUnavailable && !availabilityUi.isLoading) {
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
                                        newMessageCount = unreadSummary.messageCount,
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
                            PeerBlockedStateContent(isPeerBlocked = isPeerBlocked) { peerBlocked ->
                                if (peerBlocked && !availabilityUi.isUnavailable) {
                                    BlockedPeerBar(
                                        peerName = peerName,
                                        onUnblock = { onAction(ChatAction.UnblockPeer) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onSizeChanged { size -> composerHeight = size.height },
                                    )
                                } else if (!availabilityUi.isUnavailable) {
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
                                    ConnectivityStateContent(isOffline = isOffline) { offline ->
                                        ComposerLinkPreviewStateContent(
                                            composerLinkPreview = composerLinkPreview,
                                        ) { preview ->
                                            MentionCandidatesStateContent(
                                                mentionCandidates = mentionCandidates,
                                            ) { candidates ->
                                                StagedAttachmentsStateContent(stagedAttachments = stagedAttachments) { staged ->
                                                    ComposerModeStateContent(composerMode = composerMode) { mode ->
                                                        DeviceCapabilitiesStateContent(deviceCapabilities = deviceCapabilities) { capabilities ->
                                                            ChatComposer(
                                                                state = composerState,
                                                                attachments = staged.attachments,
                                                                videoPreviews = staged.videoPreviews,
                                                                canRecordVoice = capabilities.canRecordVoice,
                                                                hasUnsendableVideo = staged.hasUnsendableVideo,
                                                                recording = recording,
                                                                mode = mode,
                                                                peerName = peerName,
                                                                mentionCandidates = candidates,
                                                                isAttachMenuOpen = isAttachMenuOpen,
                                                                pickers = pickers,
                                                                focusRequester = composerFocus,
                                                                actions = composerActions,
                                                                isOffline = offline,
                                                                composerLinkPreview = preview,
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
                                }
                            }
                        }
                    }
                }
            }
        }
        // The editors cover the chat, as the map screens do, with their own back handling.
        StickerEditorStateContent(stickerEditor = stickerEditor) { editor ->
            editor?.let {
                StickerEditorScreen(
                    editor = it,
                    toastState = stickerToastState,
                    onAutoCutout = { onAction(ChatAction.RemoveStickerBackground) },
                    onSave = { packId, name, pngBytes ->
                        onAction(ChatAction.SaveStickerEdits(packId, name, pngBytes))
                    },
                    onClose = { onAction(ChatAction.CancelStickerEditor) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        MediaEditorStateContent(
            mediaEditor = mediaEditor,
            onEditorOpened = {
                focusManager.clearFocus()
                isAttachMenuOpen = false
            },
        ) { editor ->
            if (editor != null) {
                StagedAttachmentsStateContent(stagedAttachments = stagedAttachments) { staged ->
                    DeviceCapabilitiesStateContent(deviceCapabilities = deviceCapabilities) { capabilities ->
                        MediaEditorScreen(
                            editor = editor,
                            attachments = staged.attachments,
                            videoPreviews = staged.videoPreviews,
                            canEditVideos = capabilities.canEditVideos,
                            canCompressVideos = capabilities.canCompressVideos,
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
            }
        }
    }
    // The media editor takes over the screen: the keyboard and the attachment menu go.
    DismissKeyboardWhenScreenHidden(isScreenVisible = isScreenVisible, dismissKeyboard = dismissKeyboard)
    ChatStickerSheets(
        stickerLibrary = stickerLibrary,
        stickerAssets = stickerAssets,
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
    MessageActionsStateContent(messageActions = messageActions) { actions ->
        // Any other end of the menu (a picked reaction, a deletion) takes the picker with it.
        if (actions == null && reactionPickerKey != null) {
            LaunchedEffect(Unit) { reactionPickerKey = null }
        }
        val pickerActions = actions?.takeIf { it.key == reactionPickerKey }
        if (pickerActions != null) {
            CompositionLocalProvider(LocalReactionFlights provides reactionFlights) {
                ReactionPickerSheet(
                    actions = pickerActions,
                    onAction = onAction,
                    isOffline = offline,
                )
            }
        }
    }
    MessageDeletionDialogStateContent(
        messageDeletion = messageDeletion,
        isOffline = isOffline,
        onDelete = { forEveryone -> onAction(ChatAction.ConfirmMessageDeletion(forEveryone)) },
        onDismiss = { onAction(ChatAction.DismissMessageDeletion) },
    )
    MuteDialogStateContent(
        isMuteDialogVisible = isMuteDialogVisible,
        onSelect = { duration -> onAction(ChatAction.MuteConversation(duration)) },
        onDismiss = { onAction(ChatAction.DismissMuteDialog) },
    )
    // The native camera sheet lives outside Compose: resolve its copy before opening either
    // safety-number dialog, and carry the number shown when the scan started for key changes.
    val accentArgb = MaterialTheme.colorScheme.primary.toArgb().toLong()
    val scanTitle = stringResource(Res.string.chat_e2ee_scan_title)
    val scanSubtitle = stringResource(Res.string.chat_e2ee_scan_subtitle)
    val scanCancel = stringResource(Res.string.chat_e2ee_scan_cancel)
    val mlsScanTitle = stringResource(Res.string.chat_mls_safety_number_scan_title)
    val mlsScanSubtitle = stringResource(Res.string.chat_mls_safety_number_scan_subtitle)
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
    val onScanMlsSafetyNumber = remember(accentArgb, mlsScanTitle, mlsScanSubtitle, scanCancel, onAction) {
        { comparison: MlsDeviceComparisonUi ->
            onAction(
                ChatAction.ScanMlsSafetyNumber(
                    peerDeviceId = comparison.peerDeviceId,
                    peerKeyVersion = comparison.peerKeyVersion,
                    peerFingerprint = comparison.peerFingerprint,
                    safetyNumber = comparison.safetyNumber,
                    accentArgb = accentArgb,
                    title = mlsScanTitle,
                    subtitle = mlsScanSubtitle,
                    cancelLabel = scanCancel,
                ),
            )
        }
    }
    securityUi.security?.takeIf { security -> security.isDialogVisible && security.changedSafetyNumber == null }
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
                onOpenMlsComparisons = { onAction(ChatAction.OpenMlsComparisonDialog) },
            )
        }
    if (securityUi.isMlsComparisonDialogVisible) {
        MlsDeviceComparisonDialog(
            comparisons = securityUi.mlsComparisons,
            isLoading = securityUi.isMlsComparisonsLoading,
            isLoaded = securityUi.isMlsComparisonsLoaded,
            hasError = securityUi.mlsComparisonFailure != null,
            markingPeerDeviceId = securityUi.markingMlsPeerDeviceId,
            canScan = securityUi.security?.canScanSafetyNumber == true,
            onRetry = { onAction(ChatAction.OpenMlsComparisonDialog) },
            onScan = onScanMlsSafetyNumber,
            onMarkCompared = { comparison ->
                onAction(
                    ChatAction.MarkMlsDeviceCompared(
                        peerDeviceId = comparison.peerDeviceId,
                        peerKeyVersion = comparison.peerKeyVersion,
                        peerFingerprint = comparison.peerFingerprint,
                        safetyNumber = comparison.safetyNumber,
                    ),
                )
            },
            onDismiss = { onAction(ChatAction.DismissMlsComparisonDialog) },
        )
    }
    // A reinstall, restore or directory substitution: a different key stays pending until the
    // number on the peer's screen is entered/scanned, not merely accepted with a tap.
    securityUi.security?.takeIf { security -> security.isKeyChangeDialogVisible }?.let { security ->
        security.changedSafetyNumber?.let { changedSafetyNumber ->
            PeerKeyChangedDialog(
                newSafetyNumber = changedSafetyNumber,
                isMismatch = security.isKeyChangeMismatch,
                onAccept = { entered -> onAction(ChatAction.AcceptPeerKeyChange(entered, changedSafetyNumber)) },
                onDismiss = { onAction(ChatAction.DismissPeerKeyChange) },
                onMismatch = { onAction(ChatAction.ReportSafetyNumberMismatch) },
                canScan = security.canScanSafetyNumber,
                onScan = { onScanSafetyNumber(changedSafetyNumber) },
                onOpenMlsComparisons = { onAction(ChatAction.OpenMlsComparisonDialog) },
            )
        }
    }
    ChatDeletionDialogStateContent(
        dialogState = chatDeletionDialog,
        peerName = peerName,
        onConfirm = { onAction(ChatAction.ConfirmChatDeletion) },
        onDismiss = { onAction(ChatAction.DismissChatDeletion) },
    )
}

/** What Copy puts on the clipboard for this row, `null` when it has no text of its own. */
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
    ChatEffect.MlsSafetyNumberMatched, ChatEffect.MlsSafetyNumberMismatch,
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
