package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassPressScale

/**
 * A small floating action button made of colored glass, like iOS prominent glass buttons: it
 * keeps [containerColor] (a strong glass tint), swells and lights up under the finger, while the content under it shows through, blurred. It blurs the nearest
 * [LocalMetoBackdropState]; without one it is an ordinary opaque button.
 *
 * @param shape A rounded square by default; liquid glass follows it when it is a
 *   [RoundedCornerShape] (`CircleShape` is one).
 */
@Composable
public fun MetoGlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = contentColorFor(containerColor),
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val fill = glassFill(
        backdrop = LocalMetoBackdropState.current,
        shape = shape as? RoundedCornerShape,
        opaqueColor = containerColor,
        containerColor = containerColor,
        tint = containerColor.copy(alpha = GLASS_TINT_ALPHA),
        interactionSource = interactionSource,
    )
    val pressScale = glassPressScale(interactionSource, pressedScale = FAB_PRESSED_SCALE)

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(FabSize)
                .graphicsLayer {
                    scaleX = pressScale.value
                    scaleY = pressScale.value
                }
                .clip(shape)
                .then(fill.modifier)
                .clickable(
                    interactionSource = interactionSource,
                    // Liquid glass answers a press itself: light under the finger, and it swells.
                    indication = if (fill.kind == GlassKind.Liquid) null else LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

private const val GLASS_TINT_ALPHA = 0.6f

/** Small controls swell more, as on iOS. */
private const val FAB_PRESSED_SCALE = 1.12f
private val FabSize = 48.dp
