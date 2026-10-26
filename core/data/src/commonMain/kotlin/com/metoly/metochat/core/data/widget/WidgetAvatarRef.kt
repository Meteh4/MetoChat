@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

/**
 * One avatar the widget snapshot refers to. A [Public] avatar is a fully-qualified HTTPS URL of the
 * public `avatars` bucket (or an OAuth provider picture); a [Private] avatar is an object path in
 * the private `chat-media` bucket (a group photo), which the app downloads with its session.
 *
 * [fileName] is a stable, content-addressed-by-key name, so the same avatar keeps the same file
 * across republishes and both platforms never disagree about a key. The name is `avatar_<hex>.img`
 * only — the native readers reject anything else, so a crafted snapshot cannot make them read an
 * arbitrary path (see `WidgetSnapshotReader` / `WidgetSnapshotStore`).
 */
internal sealed interface WidgetAvatarRef {

    val key: String

    val fileName: String
        get() = FILE_PREFIX + key.hashCode().toUInt().toString(16) + FILE_SUFFIX

    /** A fully-qualified, validated HTTPS URL of a public profile photo. */
    data class Public(val url: String) : WidgetAvatarRef {
        override val key: String get() = "u:$url"
    }

    /** An object path inside the private `chat-media` bucket (group photo). */
    data class Private(val path: String) : WidgetAvatarRef {
        override val key: String get() = "p:$path"
    }

    companion object {
        const val FILE_PREFIX: String = "avatar_"
        const val FILE_SUFFIX: String = ".img"

        /**
         * Only public HTTPS URLs without credentials are ever fetched with the plain Ktor client.
         * This is not an authorization boundary — the widget has no session — but it stops a
         * malformed profile row from turning the app into an HTTP client for `file://`, `http://`,
         * loopback or link-local addresses (SSRF / cleartext traffic, R-IMG-1).
         */
        fun publicOrNull(raw: String?): Public? {
            val url = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (!url.startsWith(HTTPS_PREFIX, ignoreCase = true)) return null
            val authority = url.substringAfter(HTTPS_PREFIX)
                .substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
            if (authority.isEmpty() || '@' in authority || '[' in authority) return null
            val host = authority.substringBefore(':')
            if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost")) return null
            if (PRIVATE_HOSTS.any { host == it || host.endsWith(it) }) return null
            if (host.all { it.isDigit() || it == '.' }) return null // IPv4 literal
            return Public(url)
        }

        /** Object paths of the private bucket never contain a traversal segment. */
        fun privateOrNull(raw: String?): Private? = raw?.trim()
            ?.takeIf { it.isNotEmpty() && !it.contains("..") && !it.startsWith("/") }
            ?.let(::Private)

        private const val HTTPS_PREFIX: String = "https://"
        private val PRIVATE_HOSTS = listOf(".local", ".internal", ".localdomain")
    }
}
