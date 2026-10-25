@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.invite

import com.metoly.metochat.core.domain.validation.UsernameValidator

/**
 * The one definition of a friend invite link: `metochat://user/<handle>`.
 *
 * The QR code, the system share sheet, the clipboard, the "use an invite link" field and the OS
 * deep link all go through this object, so a code written on iOS is opened by the same parser on
 * Android and Desktop. Handles are the app's usernames (3–20 lower-case letters, digits or
 * underscores); a leading `@` is accepted for people who copied it from a profile.
 *
 * A URL is untrusted input. Parsing is deliberately stricter than the OS intent filter: it caps
 * the length, decodes a single level of percent-encoding and validates the resulting handle
 * against [UsernameValidator] before any repository call or navigation sees it.
 */
public object UserInviteLink {

    /** Must match the scheme in `AndroidManifest.xml`, `Info.plist` and `DeepLinkRoutes`. */
    public const val SCHEME: String = "metochat"

    /** Host of a user invite, e.g. `metochat://user/janedoe`. */
    public const val HOST: String = "user"

    /** Long enough for a real invite, short enough that a malicious URL cannot allocate a lot. */
    public const val MAX_LENGTH: Int = 512

    private val PREFIX: String = "$SCHEME://"

    /**
     * Builds the canonical link for [handle], or `null` when the handle is not a valid username.
     * The result is lower-case, has no `@`, and contains no query or fragment.
     */
    public fun build(handle: String): String? {
        val normalized = UsernameValidator.normalize(handle)
        if (UsernameValidator.validate(normalized) != null) return null
        return "$PREFIX$HOST/$normalized"
    }

    /**
     * `true` when [url] addresses the invite host, **even when the handle is malformed**.
     * `DeepLinkRoutes` uses this to keep a broken `metochat://user/...` URL away from the auth
     * callback handler and show the invalid-link state instead of doing nothing.
     */
    public fun isUserLink(url: String): Boolean {
        if (url.length <= PREFIX.length || !url.regionMatches(0, PREFIX, 0, PREFIX.length, ignoreCase = true)) {
            return false
        }
        val hostStart = PREFIX.length
        if (!url.regionMatches(hostStart, HOST, 0, HOST.length, ignoreCase = true)) return false
        val delimiter = hostStart + HOST.length
        return delimiter == url.length || url[delimiter] == '/' || url[delimiter] == '?' || url[delimiter] == '#'
    }

    /**
     * The normalized handle carried by [input], or `null` when it is not a usable invite.
     *
     * Accepts a full URL (`metochat://user/@Jane`, percent-encoded, with an optional query or
     * fragment) and a bare handle (`@jane`), which is what people paste into the invite field.
     * Anything else — another scheme, an extra path segment, an invalid username — is refused.
     */
    public fun parse(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_LENGTH) return null
        val afterScheme = afterScheme(trimmed)
        if (afterScheme != null) {
            if (!afterScheme.substringBefore('/').equals(HOST, ignoreCase = true)) return null
            val path = afterScheme.substringAfter('/', missingDelimiterValue = "")
                .substringBefore('?')
                .substringBefore('#')
                .removeSuffix("/")
            // One segment only: one conventional trailing slash is accepted, no other slash is.
            if (path.contains('/')) return null
            val decoded = percentDecode(path) ?: return null
            return validHandle(decoded)
        }
        return validHandle(trimmed)
    }

    private fun afterScheme(url: String): String? =
        if (url.length > PREFIX.length && url.substring(0, PREFIX.length).equals(PREFIX, ignoreCase = true)) {
            url.substring(PREFIX.length)
        } else {
            null
        }

    private fun validHandle(value: String): String? {
        val normalized = UsernameValidator.normalize(value)
        return normalized.takeIf { UsernameValidator.validate(it) == null }
    }

    /** Decodes `%HH` once; rejects malformed escapes, non-ASCII bytes and double-encoded tricks. */
    private fun percentDecode(value: String): String? {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '%') {
                if (index + 2 >= value.length) return null
                val high = hexDigit(value[index + 1])
                val low = hexDigit(value[index + 2])
                if (high < 0 || low < 0) return null
                val code = (high shl 4) or low
                if (code > 0x7F || code.toChar() == '%') return null
                result.append(code.toChar())
                index += 3
            } else {
                if (char.code > 0x7F) return null
                result.append(char)
                index++
            }
        }
        return result.toString()
    }

    private fun hexDigit(char: Char): Int = when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        else -> -1
    }
}
