package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassPressScale

/**
 * A round glass icon button, like the iOS glass buttons floating over photos: fully blurred
 * liquid glass over the nearest [LocalMetoBackdropState], optionally [tint]ed, that swells and
 * lights up under the finger. Without a backdrop it is an opaque round surface.
 *
 * @param tint A color laid over the glass, e.g. a dark tint that keeps the icon legible over
 *   bright photos.
 * @param content The icon; it gets the theme's on-surface color.
 */
@Composable
public fun MetoGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val fill = glassFill(
        backdrop = LocalMetoBackdropState.current,
        shape = CircleShape,
        opaqueColor = colors.surfaceContainerHigh,
        tint = tint,
        fullyBlurred = true,
        interactionSource = interactionSource,
    )
    val pressScale = glassPressScale(interactionSource, pressedScale = ICON_BUTTON_PRESSED_SCALE)
    // Liquid glass draws its own lit rim.
    val rim = if (fill.kind == GlassKind.Liquid) {
        Modifier
    } else {
        Modifier.border(width = Dp.Hairline, color = colors.outlineVariant, shape = CircleShape)
    }

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Box(
            modifier = modifier
                .size(IconButtonSize)
                .graphicsLayer {
                    scaleX = pressScale.value
                    scaleY = pressScale.value
                }
                .clip(CircleShape)
                .then(fill.modifier)
                .then(rim)
                .clickable(
                    interactionSource = interactionSource,
                    // Liquid glass answers a press itself: light under the finger, and it swells.
                    indication = if (fill.kind == GlassKind.Liquid) null else LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/** Small controls swell more, as on iOS. */
private const val ICON_BUTTON_PRESSED_SCALE = 1.12f
private val IconButtonSize = 48.dp
