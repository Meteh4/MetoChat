@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * The colour each settings subject is lit in — the disc of a `MetoSettingTile` — the way
 * [MetoAttachmentColors] colours the attachment menu: one vivid colour per subject, the same in both
 * themes, so a subject keeps its colour wherever the app names it (the profile tab, a group's
 * settings, a sheet's header).
 */
public object MetoSettingColors {
    /** An identity: who the user is (names, username), or what a group is called. */
    public val Profile: Color = Color(0xFF7C5CFF)

    /** What the user says about themselves. */
    public val Bio: Color = Color(0xFF00B8D4)

    public val Notifications: Color = Color(0xFFFF8A1F)

    /** What this device keeps. */
    public val Storage: Color = Color(0xFF3D8BFF)

    /** The people of a group. */
    public val Members: Color = Color(0xFF1FB36B)
}
