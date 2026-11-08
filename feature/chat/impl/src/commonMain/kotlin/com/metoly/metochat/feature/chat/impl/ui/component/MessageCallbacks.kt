@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.StateFlow

/**
 * What a tap inside a message does. One instance per screen (created with `remember`), so
 * bubbles receive a single stable parameter instead of many lambdas (R-PERF-9).
 */
@Immutable
internal class MessageCallbacks(
    val onRetry: (clientId: String) -> Unit,
    val onDelete: (clientId: String) -> Unit,
    /** Opens the media viewer at file [position] of message [clientId]. */
    val onOpenMedia: (clientId: String, position: Int) -> Unit,
    val onOpenDocument: (key: String, source: MediaSource, fileName: String) -> Unit,
    val onOpenLocation: (latitude: Double, longitude: Double, label: String?) -> Unit,
    val onPrepareAudio: (key: String, source: MediaSource) -> Unit,
    /**
     * Fetches a message's file onto this device; [isAutomatic] marks a photo asking for itself
     * because it is on screen. Its progress is read from `MediaDownloads`, not returned here.
     */
    val onDownloadMedia: (source: MediaSource, file: MediaFileUi, isAutomatic: Boolean) -> Unit,
    /** Long press, or tap while selecting: toggles message [key] in the selection. */
    val onToggleSelection: (key: String) -> Unit,
    /** Swipe to reply. */
    val onReply: (key: String) -> Unit,
    /** Tap on a quote: show the quoted message. */
    val onOpenQuote: (messageId: String) -> Unit,
    val onToggleReaction: (messageId: String, emoji: String) -> Unit,
    /** Votes on a poll: the chosen option ids replace the earlier choices (empty withdraws the vote). */
    val onVotePoll: (messageId: String, optionIds: ImmutableList<String>) -> Unit,
    /** Poll rows' in-flight vote ids, isolated from aggregate chat state. */
    val votingPollIds: StateFlow<ImmutableList<String>>,
    /** The message key whose document is currently being downloaded/opened, if any. */
    val openingDocumentKey: StateFlow<String?>,
    /** The visible sticker rows' separately observed original bytes. */
    val stickerAssets: StateFlow<ImmutableList<StickerAssetUi>>,
    /** Whether the chat destination is currently resumed. */
    val isScreenVisible: () -> Boolean,
    /** Loads original sticker bytes while the bubble is visible and the list is idle. */
    val onLoadStickerAsset: (messageKey: String, source: MediaSource) -> Unit,
    /** Releases the visible UI reference; the bounded byte cache may retain a copy for reuse. */
    val onUnloadStickerAsset: (messageKey: String) -> Unit,
    /** Tap on a sticker: shows it large, with the user's packs to keep it in. */
    val onOpenSticker: (messageKey: String, sticker: StickerUi) -> Unit,
    /** Tap on "Seen by …" under a group message: lists who has seen it (ADR 0046). */
    val onOpenSeenBy: (key: String) -> Unit,
    /**
     * A long press on message [key]: shows that message's menu. It is a channel of its own because
     * it must not end the selection the same gesture has just started — a menu that opens and a
     * selection that closes would leave nothing to keep selecting (ADR 0005 §7).
     */
    val onOpenMessageActions: (key: String) -> Unit,
    /**
     * The bubble menu's channel: the row the user chose is applied by the screen (R-NAV-16), and
     * because the row was chosen for that one message the screen also ends the selection with it.
     */
    val onChatAction: (ChatAction) -> Unit,
    /**
     * A menu row that only needs the clipboard: [text] is copied by the screen, which confirms it
     * (Android 13+ confirms copies itself) and closes the menu.
     */
    val onCopyText: (text: String) -> Unit,
    /** "Open in full screen" from the menu: a voice note or audio file plays in the viewer. */
    val onOpenInViewer: (clientId: String) -> Unit,
    /** "More reactions" (`+`) in the menu: the searchable picker opens for message [key]. */
    val onOpenReactionPicker: (key: String) -> Unit,
    /** Tap on an inline link or server-unfurled link preview card: opens the validated URL. */
    val onOpenLink: (url: String) -> Unit = {},
)
