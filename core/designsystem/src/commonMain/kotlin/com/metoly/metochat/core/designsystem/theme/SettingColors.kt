package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * The colour each settings subject is lit in — the disc of a `MetoDisclosureRow` — the way
 * [MetoAttachmentColors] colours the attach menu: one vivid colour per subject, the same in both
 * themes, so a subject keeps its colour wherever the app names it (the profile tab, a sheet's
 * header, a notification about it).
 */
public object MetoSettingColors {
    /** Who the user is: names, username, the public profile. */
    public val Profile: Color = Color(0xFF7C5CFF)

    /** What the user says about themselves. */
    public val Bio: Color = Color(0xFF00B8D4)

    public val Notifications: Color = Color(0xFFFF8A1F)

    /** What this device keeps. */
    public val Storage: Color = Color(0xFF3D8BFF)
}
