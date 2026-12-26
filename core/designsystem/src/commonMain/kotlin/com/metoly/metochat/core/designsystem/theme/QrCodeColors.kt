@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * **Deliberately not theme-dependent.** A QR code is read by another device's camera, not by the
 * app's theme: dark modules must sit on a light, opaque background with a high, constant contrast
 * in both light and dark mode. These two named tokens are the documented machine-readable-media
 * exception to theme colors: like [MetoAttachmentColors], they are semantic tokens rather than raw
 * values in a feature screen.
 */
public object MetoQrCodeColors {
    public val Background: Color = Color(0xFFFFFFFF)
    public val Foreground: Color = Color(0xFF101014)
}
