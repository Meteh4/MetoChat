package com.metoly.metochat.feature.chat.impl.ui.media

/**
 * Content constraints, not device orientation. Large text raises the minimum readable width;
 * short/narrow windows fall back to the vertically scrollable single-column player.
 */
internal fun useWideAudioLayout(widthDp: Float, heightDp: Float, fontScale: Float): Boolean =
    widthDp.isFinite() && heightDp.isFinite() && fontScale.isFinite() &&
        widthDp > heightDp && heightDp > 0f &&
        widthDp >= WideAudioMinWidthDp * fontScale.coerceAtLeast(1f)

private const val WideAudioMinWidthDp = 520f
