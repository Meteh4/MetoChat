@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.share

import androidx.compose.runtime.Composable

/**
 * A launcher for the platform's text share sheet, or `null` where the platform has none (Desktop).
 *
 * Used by the invite QR sheet to send `metochat://user/<handle>` through any app the user already
 * trusts. Copying the link is always available as the permission-free fallback (R-PERM-4).
 */
@Composable
public expect fun rememberShareText(): ((String) -> Unit)?
