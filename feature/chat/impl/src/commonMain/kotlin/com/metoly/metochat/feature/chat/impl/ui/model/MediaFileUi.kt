@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaFileKind
import kotlinx.serialization.Serializable

/**
 * What downloading a message's file needs, carried by the body that shows it, so a bubble can ask
 * for its own file without the screen knowing anything about it.
 *
 * @property fileName the name the copy on this device keeps: the name the file was sent with when
 *   the message has one (an audio file, a document), otherwise the name the sending device gave it
 *   in Storage. It is what the storage list shows and what an app that opens the file sees.
 * @property kind what the file is, so the storage list can label it.
 * @property mimeType the type the message reported, `null` when it did not.
 * @property sizeBytes the size the message reported, `null` when the sending device never measured
 *   it — then a download cannot report a fraction and its ring stays indeterminate rather than
 *   showing a percentage nobody knows.
 */
@Immutable
@Serializable
internal data class MediaFileUi(
    val fileName: String,
    val kind: MediaFileKind,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
)
