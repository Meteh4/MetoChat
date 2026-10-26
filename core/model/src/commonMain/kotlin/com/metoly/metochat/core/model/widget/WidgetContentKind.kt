@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.widget

import kotlinx.serialization.Serializable

/**
 * The category of a message, so a native widget can show its own localised "Photo", "Voice
 * message", "New message" label when there is no text to show or the user turned previews off
 * (R-LANG-3: UI strings stay in the native resource bundles, never in this device-file payload).
 * Mirrors `MessageKind`; kept as a tiny standalone enum so the widget payload has no dependency on
 * the rest of the domain model.
 */
@Serializable
public enum class WidgetContentKind {
    /** A conversation with no messages yet: the widget says "No messages yet". */
    None,
    Text,
    Photo,
    Photos,
    Video,
    Voice,
    Audio,
    Document,
    Location,
    Poll,
    Sticker,
    Encrypted,
    Unsupported,
}
