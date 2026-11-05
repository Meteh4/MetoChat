@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.serialization.Serializable

/**
 * An authenticated, locally opened notification preview. Never include this in a push payload or
 * log it: the picture source contains its file-decryption key, which the server must not receive.
 */
@Serializable
public data class RichPushContent(
    val text: String? = null,
    val picture: MediaSource.Remote? = null,
)
