@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * A file on this device that the user picked, captured or recorded.
 *
 * @property uri absolute path or platform URI (see [MediaSource.Local]).
 * @property name display name including the extension, e.g. "report.pdf".
 * @property mimeType `null` when the platform cannot tell.
 */
@Serializable
public data class LocalFile(
    val uri: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String?,
)
