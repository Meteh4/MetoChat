package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerAssetUi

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
    /** Long press: the actions sheet of message [key]. */
    val onOpenActions: (key: String) -> Unit,
    /** Swipe to reply. */
    val onReply: (key: String) -> Unit,
    /** Tap on a quote: show the quoted message. */
    val onOpenQuote: (messageId: String) -> Unit,
    val onToggleReaction: (messageId: String, emoji: String) -> Unit,
    /** Votes on a poll: the chosen option ids replace the earlier choices (empty withdraws the vote). */
    val onVotePoll: (messageId: String, optionIds: List<String>) -> Unit,
    val giphyStickerAssetForMessage: (messageKey: String) -> GiphyStickerAssetUi?,
    val isScreenVisible: () -> Boolean,
    val onLoadGiphyStickerAsset: (messageKey: String, id: String) -> Unit,
    val onFallbackGiphyStickerAsset: (messageKey: String, id: String) -> Unit,
    val onUnloadGiphyStickerAsset: (messageKey: String) -> Unit,
)
