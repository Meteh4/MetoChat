@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * A URL that is only served with [headers] (e.g. the user's access token). The URL itself never
 * changes for a file, so it is a good cache key.
 */
@Serializable
public data class AuthorizedUrl(
    val url: String,
    val headers: Map<String, String>,
)
