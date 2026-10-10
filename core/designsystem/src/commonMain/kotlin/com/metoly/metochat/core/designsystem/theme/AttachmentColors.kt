package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Fixed colours of the attachment choices in the chat composer panel, so each kind is
 * recognised at a glance in both themes. Icons on them are [OnAttachment].
 */
public object MetoAttachmentColors {
    public val Gallery: Color = Color(0xFF7C5CFF)
    public val Camera: Color = Color(0xFFFF4F7B)
    public val Document: Color = Color(0xFF3D8BFF)
    public val Audio: Color = Color(0xFFFF8A1F)
    public val Location: Color = Color(0xFF1FB36B)
    public val Sticker: Color = Color(0xFF00B8D4)
    public val Poll: Color = Color(0xFF26A69A)
    public val OnAttachment: Color = Color.White
}
