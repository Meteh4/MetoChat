package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Fixed colors of the attachment choices in the chat composer panel, so each kind is
 * recognized at a glance in both themes. Icon circles use [IconOutline], with [OnAttachment] icons.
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
    public val IconOutline: Color = Color(0xFFD3D3D3)
}
