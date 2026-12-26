@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Forces or forbids motion for the subtree, independent of the device setting — previews, tests and
 * a future in-app "reduce motion" preference all flip this instead of the operating system.
 *
 * Defaults to `false`, so a subtree outside a provider (a preview, a bare test) follows the device
 * through [rememberMetoReduceMotion] alone.
 */
public val LocalReduceMotion: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * Whether the app should draw its reduced form of a movement (PROJECT_RULES §11.4, R-MOT-8): the
 * user asked the operating system to remove motion (Android's "Remove animations", iOS's
 * "Reduce Motion", the desktop's animation preference) or a host set [LocalReduceMotion].
 *
 * A reduced form is always *less movement, never less information*: slides, spins, scale pops and
 * the burst's pieces become a fade of at most the fast effects spec, while a filling progress ring
 * keeps filling. Screens read this once, at the top of the composable that animates, and choose the
 * spec — not per frame, and not inside a draw block.
 */
@Composable
public fun rememberMetoReduceMotion(): Boolean =
    LocalReduceMotion.current || rememberPlatformReduceMotion()
