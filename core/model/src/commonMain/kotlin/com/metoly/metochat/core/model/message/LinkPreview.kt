@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/**
 * Server-unfurled Open Graph / HTML preview metadata for the primary link of a text message
 * (ADR 0045).
 *
 * Clients never fetch third-party HTML themselves; every field originates from the server's
 * SSRF-allowlisted `unfurl-link` worker and is re-validated in the domain layer before display.
 *
 * @property url canonical `http://` or `https://` target URL opened when the card is tapped.
 * @property domain verified hostname derived directly from [url] (with leading `www.` stripped),
 *   never from page-supplied markup, so phishing pages cannot spoof another brand's host.
 * @property title sanitized page title (`og:title` / `twitter:title` / `<title>`).
 * @property description sanitized page summary (`og:description` / `twitter:description` / meta description).
 * @property siteName optional publisher name (`og:site_name`) when distinct from [domain].
 * @property imageUrl optional `https://`-only preview thumbnail URL.
 */
@Serializable
public data class LinkPreview(
    val url: String,
    val domain: String,
    val title: String? = null,
    val description: String? = null,
    val siteName: String? = null,
    val imageUrl: String? = null,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
) {
    /** Whether the preview carries at least one piece of rich summary content worth rendering. */
    public val hasSummary: Boolean
        get() = !title.isNullOrBlank() || !description.isNullOrBlank() || !imageUrl.isNullOrBlank()
}
