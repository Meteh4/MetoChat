@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * The media editor open over the chat (ADR 0024): the staged photos and videos large, with
 * their edits and the caption. The staged list itself is the screen state's `attachments`.
 *
 * @property focusKey the staged file the editor shows (scrolls to): the one it was opened on,
 *   then the first of every batch added while it is open.
 * @property focusRevision changes with every new focus, so the same key can be focused again.
 */
@Immutable
@Serializable
internal data class MediaEditorUi(val focusKey: String, val focusRevision: Int = 0) {

    fun focusing(key: String): MediaEditorUi = MediaEditorUi(focusKey = key, focusRevision = focusRevision + 1)
}
