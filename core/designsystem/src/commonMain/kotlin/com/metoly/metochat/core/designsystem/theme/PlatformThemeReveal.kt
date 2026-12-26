@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color

/**
 * Handle to a native window-level circular reveal overlay on platforms whose GPU backdrop shaders
 * bypass Skia's `GraphicsLayer.toImageBitmap()` readback (iOS Metal / UIKit).
 */
internal interface PlatformWindowRevealHandle {
    val originOnScreenPx: Offset
    val windowBoundsPxWidth: Float
    val windowBoundsPxHeight: Float
    val maxRadiusPx: Float
    fun updateProgress(fraction: Float)
    fun dispose()
}

/** True on platforms where [startPlatformWindowReveal] owns the entire window reveal natively. */
internal expect val usesNativeWindowReveal: Boolean

/**
 * Ensures all active native GPU swapchain layers allow readback (`CAMetalLayer.framebufferOnly = false`
 * on iOS). Returns `true` if at least one layer transitioned from write-only to readable and needs
 * one rendered frame before `drawViewHierarchyInRect` copies its pixels.
 */
internal expect fun primePlatformRevealReadback(): Boolean

/** Captures the active native window before the new theme draws, or returns `null` when unsupported. */
internal expect fun startPlatformWindowReveal(
    tapOriginOnScreenPx: Offset?,
    density: Float,
    rimColor: Color,
): PlatformWindowRevealHandle?
