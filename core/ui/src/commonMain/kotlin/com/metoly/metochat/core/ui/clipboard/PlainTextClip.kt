@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.clipboard

import androidx.compose.ui.platform.ClipEntry

/**
 * A clipboard entry holding [text], for `LocalClipboard.current.setClipEntry(...)`. Compose has
 * no common factory for plain text yet, so each platform builds its native entry.
 */
public expect fun plainTextClipEntry(text: String): ClipEntry

/**
 * Whether the system itself confirms a copy (Android 13+ shows a clipboard preview). Screens then
 * skip their own "Copied" message and only play the success haptic.
 */
public expect val showsSystemCopyConfirmation: Boolean
