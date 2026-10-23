@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.LinkPreview
import kotlinx.serialization.Serializable

/**
 * Character span `[start, end)` of an `http://` or `https://` URL detected inside a text message,
 * together with its validated target [url] ready for safe browser opening (ADR 0045).
 */
@Serializable
public data class MessageLinkSpan(
    val start: Int,
    val end: Int,
    val url: String,
)

/**
 * Pure multiplatform URL span detection, anti-spoofing sanitization, and preview validation
 * (ADR 0045).
 *
 * Security invariants (`security-appsec-engineer`):
 * - **Zero client HTML fetching:** every method here operates purely on strings in memory; clients
 *   never connect to third-party web pages.
 * - **Scheme allowlist:** only `http://` and `https://` may be opened in a browser, and only
 *   `https://` subresources are accepted for [LinkPreview.imageUrl].
 * - **Anti-phishing host verification:** URLs containing embedded userinfo credentials
 *   (`https://bank.example@evil.xyz`), whitespace/control characters, or Unicode directional
 *   overrides (`U+202A..U+202E`, `U+2066..U+2069`) are rejected or sanitized, and
 *   [LinkPreview.domain] is always recomputed directly from the verified destination host of
 *   [LinkPreview.url].
 */
public object MessageLinks {

    public const val MAX_URL_LENGTH: Int = 2_048
    public const val MAX_TITLE_LENGTH: Int = 200
    public const val MAX_DESCRIPTION_LENGTH: Int = 400
    public const val MAX_SITE_NAME_LENGTH: Int = 80
    public const val MAX_DOMAIN_LENGTH: Int = 253
    private const val MAX_IMAGE_DIMENSION: Int = 16_384

    private val CANDIDATE_REGEX = Regex("""(?i)(?:^|(?<![\p{L}\p{N}]))(https?://[^\s<>"]+)""")
    private val TRAILING_PUNCTUATION = setOf('.', ',', '!', '?', ';', ':', '\'', '`', ']', '}', '>')
    private val BLOCKED_HOST_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".internal",
        ".home.arpa",
        ".lan",
        ".corp",
        ".intranet",
        ".onion",
        ".invalid",
    )
    private val NUMERIC_OR_HEX_HOST = Regex("""^(?:0x[0-9a-f]+|[0-9]+|[0-9x.]+)$""", RegexOption.IGNORE_CASE)
    private val VALID_HOST_LABEL = Regex("""^[\p{L}\p{N}](?:[\p{L}\p{N}\p{M}-]{0,61}[\p{L}\p{N}\p{M}])?$""")
    private val VALID_TLD = Regex("""^(?:[\p{L}]{2,63}|xn--[a-z0-9-]{2,59})$""")

    /**
     * Extracts all valid `http://` and `https://` link spans in [text], preserving balanced
     * parentheses (such as Wikipedia URLs) while stripping trailing sentence punctuation.
     */
    public fun extractLinks(text: String): List<MessageLinkSpan> {
        if (text.isEmpty() || !text.contains("://")) return emptyList()
        val results = ArrayList<MessageLinkSpan>(2)
        for (match in CANDIDATE_REGEX.findAll(text)) {
            val group = match.groups[1] ?: continue
            val trimmed = trimTrailingSentencePunctuation(group.value)
            val safeUrl = sanitizeOpenableUrl(trimmed) ?: continue
            val end = group.range.first + trimmed.length
            if (group.range.first < end) {
                results += MessageLinkSpan(start = group.range.first, end = end, url = safeUrl)
            }
        }
        return results
    }

    /**
     * First public web URL in [text] eligible for server-side `unfurl-link` preview generation, or
     * `null` if [text] contains no previewable public web link (e.g. `localhost`, raw IP literals,
     * private suffixes, non-standard ports, or userinfo credentials).
     */
    public fun firstPreviewableUrl(text: String): String? {
        if (text.isEmpty() || !text.contains("://")) return null
        for (span in extractLinks(text)) {
            if (isPreviewablePublicWebUrl(span.url, requireHttps = false)) {
                return span.url
            }
        }
        return null
    }

    /**
     * Validates [rawUrl] before opening it via `UriHandler.openUri`: permits strictly `http://` and
     * `https://` URLs without userinfo credentials, control characters, or bidi overrides.
     */
    public fun sanitizeOpenableUrl(rawUrl: String): String? {
        val cleaned = rawUrl.trim()
        if (cleaned.length < 8 || cleaned.length > MAX_URL_LENGTH) return null
        if (cleaned.any { it.isWhitespace() || isControlOrBidiOverride(it) }) return null

        val parts = parseHttpAuthority(cleaned) ?: return null
        if (parts.host.isEmpty() || parts.host.length > MAX_DOMAIN_LENGTH) return null
        return cleaned
    }

    /**
     * Derives the canonical human-readable domain strictly from the host component of [rawUrl]
     * (lowercased, trailing dots stripped, leading `www.` removed). Returns `null` if invalid.
     */
    public fun extractDisplayDomain(rawUrl: String): String? {
        val parts = parseHttpAuthority(rawUrl.trim()) ?: return null
        val normalized = parts.host.lowercase().trimEnd('.')
        if (normalized.isEmpty() || normalized.length > MAX_DOMAIN_LENGTH) return null
        return if (normalized.startsWith("www.") && normalized.length > 4) {
            normalized.substring(4)
        } else {
            normalized
        }
    }

    /**
     * Defense-in-depth client-side sanitization of [LinkPreview] payloads received from JSON/Room:
     * enforces `http(s)` target URL, recomputes [LinkPreview.domain] from the verified target host,
     * enforces `https://` public-host rules on [LinkPreview.imageUrl], strips bidi/control chars,
     * and drops completely empty cards.
     */
    public fun sanitizePreview(preview: LinkPreview): LinkPreview? {
        val validUrl = sanitizeOpenableUrl(preview.url) ?: return null
        val verifiedDomain = extractDisplayDomain(validUrl) ?: return null

        val cleanTitle = cleanMetadataText(preview.title, MAX_TITLE_LENGTH)
        val cleanDescription = cleanMetadataText(preview.description, MAX_DESCRIPTION_LENGTH)
        val rawSiteName = cleanMetadataText(preview.siteName, MAX_SITE_NAME_LENGTH)
        val cleanSiteName = rawSiteName?.takeUnless { it.equals(verifiedDomain, ignoreCase = true) }
        val cleanImageUrl = preview.imageUrl
            ?.trim()
            ?.takeIf { isPreviewablePublicWebUrl(it, requireHttps = true) }
        val cleanImageWidth = preview.imageWidth?.takeIf { cleanImageUrl != null && it in 1..MAX_IMAGE_DIMENSION }
        val cleanImageHeight = preview.imageHeight?.takeIf { cleanImageUrl != null && it in 1..MAX_IMAGE_DIMENSION }

        if (cleanTitle == null && cleanDescription == null && cleanImageUrl == null) {
            return null
        }

        return LinkPreview(
            url = validUrl,
            domain = verifiedDomain,
            title = cleanTitle,
            description = cleanDescription,
            siteName = cleanSiteName,
            imageUrl = cleanImageUrl,
            imageWidth = cleanImageWidth,
            imageHeight = cleanImageHeight,
        )
    }

    /** Checks the same host/port/scheme allowlist invariants enforced by `unfurl-link` preflight. */
    public fun isPreviewablePublicWebUrl(rawUrl: String, requireHttps: Boolean = false): Boolean {
        val valid = sanitizeOpenableUrl(rawUrl) ?: return false
        val parts = parseHttpAuthority(valid) ?: return false
        if (requireHttps && parts.scheme != "https") return false
        if (parts.port != null) {
            val defaultPort = if (parts.scheme == "https") 443 else 80
            if (parts.port != defaultPort) return false
        }
        val host = parts.host.lowercase().trimEnd('.')
        if (!host.contains('.')) return false
        if (host.startsWith('[') || host.endsWith(']')) return false
        if (NUMERIC_OR_HEX_HOST.matches(host)) return false
        if (host == "localhost" || host == "metadata.google.internal") return false
        if (BLOCKED_HOST_SUFFIXES.any { host.endsWith(it) }) return false

        val labels = host.split('.')
        val tld = labels.lastOrNull() ?: return false
        if (!VALID_TLD.matches(tld)) return false
        return labels.all { VALID_HOST_LABEL.matches(it) }
    }

    @Serializable
    private data class AuthorityParts(
        val scheme: String,
        val host: String,
        val port: Int?,
    )

    private fun parseHttpAuthority(url: String): AuthorityParts? {
        val scheme = when {
            url.startsWith("https://", ignoreCase = true) -> "https"
            url.startsWith("http://", ignoreCase = true) -> "http"
            else -> return null
        }
        val afterScheme = url.substring(scheme.length + 3)
        val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
            if (it < 0) afterScheme.length else it
        }
        val authority = afterScheme.substring(0, authorityEnd)
        if (authority.isEmpty() || authority.contains('@') || authority.contains('\\')) return null

        if (authority.startsWith('[')) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket <= 1) return null
            val ipv6Host = authority.substring(0, closeBracket + 1)
            val rest = authority.substring(closeBracket + 1)
            val port = when {
                rest.isEmpty() -> null
                rest.startsWith(':') -> parsePort(rest.substring(1)) ?: return null
                else -> return null
            }
            return AuthorityParts(scheme = scheme, host = ipv6Host, port = port)
        }

        val colonIndex = authority.indexOf(':')
        if (colonIndex < 0) {
            return AuthorityParts(scheme = scheme, host = authority, port = null)
        }
        val host = authority.substring(0, colonIndex)
        val portPart = authority.substring(colonIndex + 1)
        if (host.isEmpty()) return null
        val port = parsePort(portPart) ?: return null
        return AuthorityParts(scheme = scheme, host = host, port = port)
    }

    private fun parsePort(raw: String): Int? {
        if (raw.isEmpty() || raw.length > 5 || !raw.all { it.isDigit() }) return null
        val port = raw.toIntOrNull() ?: return null
        return port.takeIf { it in 1..65_535 }
    }

    private fun trimTrailingSentencePunctuation(candidate: String): String {
        var end = candidate.length
        while (end > 0) {
            val last = candidate[end - 1]
            if (last in TRAILING_PUNCTUATION) {
                end--
                continue
            }
            if (last == ')') {
                var opens = 0
                var closes = 0
                for (i in 0 until end) {
                    when (candidate[i]) {
                        '(' -> opens++
                        ')' -> closes++
                    }
                }
                if (closes > opens) {
                    end--
                    continue
                }
            }
            break
        }
        return candidate.substring(0, end)
    }

    private fun cleanMetadataText(raw: String?, maxLength: Int): String? {
        if (raw.isNullOrBlank()) return null
        val sb = StringBuilder(raw.length.coerceAtMost(maxLength + 16))
        var previousWasSpace = true
        for (ch in raw) {
            when {
                isBidiOrZeroWidth(ch) -> Unit
                ch.isWhitespace() -> if (!previousWasSpace) {
                    sb.append(' ')
                    previousWasSpace = true
                }
                ch.code < 0x20 || ch.code in 0x7F..0x9F -> Unit
                else -> {
                    sb.append(ch)
                    previousWasSpace = false
                }
            }
        }
        val collapsed = sb.toString().trim()
        if (collapsed.isEmpty()) return null
        return if (collapsed.length <= maxLength) {
            collapsed
        } else {
            collapsed.substring(0, maxLength - 1).trimEnd() + "…"
        }
    }

    private fun isControlOrBidiOverride(ch: Char): Boolean =
        ch.code <= 0x1F || ch.code in 0x7F..0x9F || isBidiOrZeroWidth(ch) || isConfusableUrlDelimiter(ch)

    private fun isBidiOrZeroWidth(ch: Char): Boolean =
        ch.code in 0x200B..0x200F || ch.code in 0x202A..0x202E || ch.code in 0x2066..0x2069 || ch == '\uFEFF'

    /** Rejects fullwidth/CJK dot, colon, slash, and `@` lookalikes used in IDN authority confusion. */
    private fun isConfusableUrlDelimiter(ch: Char): Boolean =
        ch == '\u3002' || ch == '\uFF0E' || ch == '\uFF61' || ch == '\uFF0F' ||
            ch == '\uFF20' || ch == '\uFF1A' || ch == '\u2044' || ch == '\u2215'
}
