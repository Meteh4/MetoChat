package com.metoly.metochat.core.data.media

/** Reads the length of a picked audio file before it is uploaded. Platform specific. */
internal fun interface AudioInspector {

    /** Never throws: `null` when the length cannot be read (the bubble then shows it once played). */
    suspend fun durationMillis(uri: String): Long?
}

/** Platforms without an audio toolkit: the file is still sent, without a length. */
internal object NoAudioInspector : AudioInspector {
    override suspend fun durationMillis(uri: String): Long? = null
}
