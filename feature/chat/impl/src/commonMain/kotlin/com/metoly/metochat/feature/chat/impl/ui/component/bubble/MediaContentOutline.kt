@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

private const val MEDIA_OUTLINE_ALPHA = 0.32f
private val MediaOutlineWidth = MetoSpacing.xxs

/** A subtle theme-aware boundary around media embedded inside a chat bubble. */
@Composable
internal fun Modifier.mediaContentOutline(shape: Shape): Modifier = border(
    width = MediaOutlineWidth,
    color = MaterialTheme.colorScheme.outline.copy(alpha = MEDIA_OUTLINE_ALPHA),
    shape = shape,
)
