@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

/** Reads the length of a picked audio file before it is uploaded. Platform specific. */
internal fun interface AudioInspector {

    /** Never throws: `null` when the length cannot be read (the bubble then shows it once played). */
    @Suppress("unused") // Used by platform implementations in androidMain, iosMain, and jvmMain.
    suspend fun durationMillis(uri: String): Long?
}

