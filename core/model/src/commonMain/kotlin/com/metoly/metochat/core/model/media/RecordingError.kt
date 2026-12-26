@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Errors of recording a voice message. */
@Serializable
public sealed interface RecordingError {

    /** The user has not allowed microphone access. */
    @Serializable
    public data object PermissionDenied : RecordingError

    /** This device cannot record (no microphone, or the platform is not supported). */
    @Serializable
    public data object Unsupported : RecordingError

    /** Shorter than the minimum length; nothing is sent. */
    @Serializable
    public data object TooShort : RecordingError

    /** The recorder failed (e.g. the microphone is used by another app). */
    @Serializable
    public data object Failed : RecordingError
}
