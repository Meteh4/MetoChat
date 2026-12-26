@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * A message deletion the list may animate after the delete operation is confirmed.
 *
 * The request is staged before the operation starts so a fast timeline update cannot outrun the
 * list. [isCommitted] becomes true only after the delete operation succeeds; the list removes it
 * with an acknowledgement after it has either played the burst or established that no bubble is
 * available to animate.
 */
@Immutable
@Serializable
internal data class MessageDeletionAnimationUi(
    val id: Long,
    val key: String,
    val isCommitted: Boolean = false,
)
