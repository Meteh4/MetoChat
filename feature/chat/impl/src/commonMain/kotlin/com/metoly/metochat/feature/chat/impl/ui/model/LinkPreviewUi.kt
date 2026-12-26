@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.message.LinkPreview
import kotlinx.serialization.Serializable

/**
 * Presentation model of a server-unfurled link preview card shown inside a message bubble, starred
 * message card, or composer header (ADR 0045).
 *
 * @property url validated `http://` or `https://` target opened when tapped.
 * @property domain verified hostname derived strictly from [url] (never page markup).
 * @property siteName optional publisher label (`og:site_name`) shown secondary to [domain] so a
 *   long untrusted site name can never push [domain] out of view.
 * @property title sanitized headline (`og:title` / `<title>`).
 * @property description sanitized summary (`og:description` / `<meta name="description">`).
 * @property imageUrl optional `https://`-only preview thumbnail URL.
 */
@Immutable
@Serializable
internal data class LinkPreviewUi(
    val url: String,
    val domain: String,
    val siteName: String? = null,
    val title: String? = null,
    val description: String? = null,
    val imageUrl: String? = null,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
)

/**
 * Character range `[start, end)` of an inline clickable URL inside [MessageBodyUi.Text.text],
 * precomputed off the UI thread (R-PERF-8).
 */
@Immutable
@Serializable
internal data class TextLinkUi(
    val start: Int,
    val end: Int,
    val url: String,
)

/** Live link preview state displayed above [com.metoly.metochat.feature.chat.impl.ui.component.composer.ChatComposer]. */
@Immutable
@Serializable
internal sealed interface ComposerLinkPreviewUi {

    val url: String

    @Immutable
    @Serializable
    data class Loading(
        override val url: String,
        val domain: String,
    ) : ComposerLinkPreviewUi

    @Immutable
    @Serializable
    data class Loaded(
        override val url: String,
        val preview: LinkPreviewUi,
    ) : ComposerLinkPreviewUi
}

internal fun LinkPreview.toLinkPreviewUi(): LinkPreviewUi = LinkPreviewUi(
    url = url,
    domain = domain,
    siteName = siteName,
    title = title,
    description = description,
    imageUrl = imageUrl,
    imageWidth = imageWidth,
    imageHeight = imageHeight,
)

internal fun LinkPreviewUi.toDomain(): LinkPreview = LinkPreview(
    url = url,
    domain = domain,
    title = title,
    description = description,
    siteName = siteName,
    imageUrl = imageUrl,
    imageWidth = imageWidth,
    imageHeight = imageHeight,
)
