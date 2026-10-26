@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

/**
 * One avatar the widget snapshot refers to. A [Public] avatar is a fully-qualified URL of the
 * public `avatars` bucket (or an OAuth provider picture); a [Private] avatar is an object path in
 * the private `chat-media` bucket (a group photo), which the app downloads with its session.
 *
 * [fileName] is a stable, content-addressed-by-key name, so the same avatar keeps the same file
 * across republishes and the two platforms never disagree about a key.
 */
internal sealed interface WidgetAvatarRef {

    val key: String

    val fileName: String
        get() = "avatar_" + key.hashCode().toUInt().toString(16) + ".img"

    /** A fully-qualified HTTP(S) URL of a public profile photo. */
    data class Public(val url: String) : WidgetAvatarRef {
        override val key: String get() = "u:$url"
    }

    /** An object path inside the private `chat-media` bucket (group photo). */
    data class Private(val path: String) : WidgetAvatarRef {
        override val key: String get() = "p:$path"
    }
}
