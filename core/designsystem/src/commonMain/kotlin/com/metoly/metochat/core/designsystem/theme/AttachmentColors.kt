@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Fixed colors for attachment-choice icon tints, so each kind is recognized at a glance in both
 * themes. One color per kind serves the whole button: it paints the icon and lights its disc
 * (`MetoLabeledIconButton`), while the ring stays the shared neutral one (`MetoBorder`).
 */
public object MetoAttachmentColors {
    public val Gallery: Color = Color(0xFF7C5CFF)
    public val Camera: Color = Color(0xFFFF4F7B)
    public val Document: Color = Color(0xFF3D8BFF)
    public val Audio: Color = Color(0xFFFF8A1F)
    public val Location: Color = Color(0xFF1FB36B)
    public val Sticker: Color = Color(0xFF00B8D4)
    public val Poll: Color = Color(0xFF26A69A)
}
