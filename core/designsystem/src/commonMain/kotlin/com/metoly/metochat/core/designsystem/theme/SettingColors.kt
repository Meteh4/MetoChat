@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Reusable accents for settings subjects — the disc of a `MetoSettingTile` — the way
 * [MetoAttachmentColors] colors the attachment menu. They stay vivid in both themes. When a page
 * groups several subjects under one accent (Account, Security and App on the Profile tab), each
 * destination keeps the color of its entry row. Error/success colors keep their meaning, while a
 * labeled data chart may distinguish its categories using shades of the section's own accent.
 */
public object MetoSettingColors {
    /** An identity: who the user is (names, username), or what a group is called. */
    public val Profile: Color = Color(0xFF7C5CFF)

    /** What the user says about themselves. */
    public val Bio: Color = Color(0xFF00B8D4)

    public val Notifications: Color = Color(0xFFFF8A1F)

    /** What this device keeps. */
    public val Storage: Color = Color(0xFF3D8BFF)

    /** How this device paints the app (System / Light / Dark). */
    public val Appearance: Color = Color(0xFFFF4F7B)

    /** The people of a group. */
    public val Members: Color = Color(0xFF1FB36B)

    /** Personal data archive & portability (ADR 0037). */
    public val DataExport: Color = Color(0xFF0EA5E9)

    /** Signed-in devices & sessions (ADR 0038). */
    public val Sessions: Color = Color(0xFF64748B)

    /** Audience visibility & presence privacy controls (ADR 0039). */
    public val Privacy: Color = Color(0xFF14B8A6)
}
