@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi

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
    /**
     * Stops a download of a message's file: what a tap on a running download's ring asks for. The
     * file is offered again and no automatic fetch takes the decision back (ADR 0065 §4).
     */
    val onCancelDownloadMedia: (source: MediaSource) -> Unit,
    /** Long press, or tap while selecting: toggles message [key] in the selection. */
    val onToggleSelection: (key: String) -> Unit,
    /** Swipe to reply. */
    val onReply: (key: String) -> Unit,
    /** Tap on a quote: show the quoted message. */
    val onOpenQuote: (messageId: String) -> Unit,
    val onToggleReaction: (messageId: String, emoji: String) -> Unit,
    /** Votes on a poll: the chosen option ids replace the earlier choices (empty withdraws the vote). */
    val onVotePoll: (messageId: String, optionIds: List<String>) -> Unit,
    /** Whether a vote on poll [messageId] is still on its way to the server (its answer already shows). */
    val isVotingOnPoll: (messageId: String) -> Boolean,
    /** The loaded original bytes for [messageKey], if its sticker is visible. */
    val stickerAssetForMessage: (messageKey: String) -> StickerAssetUi?,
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
    /** Tap on an inline link or server-unfurled link preview card: opens the validated URL. */
    val onOpenLink: (url: String) -> Unit = {},
)
