@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.serialization.Serializable

/**
 * A locally read notification preview. Never include this in a push payload or log it: it carries
 * the message text read on this device, which the server must not receive from the app.
 */
@Serializable
public data class RichPushContent(
    val text: String? = null,
    val picture: MediaSource.Remote? = null,
)
