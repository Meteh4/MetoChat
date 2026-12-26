@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * A finished voice recording.
 *
 * @property waveform loudness over time, 0..100 per bar (see `VoiceMessageLimits.WAVEFORM_BARS`).
 */
@Serializable
public data class RecordedAudio(
    val file: LocalFile,
    val durationMillis: Long,
    val waveform: List<Int>,
)
