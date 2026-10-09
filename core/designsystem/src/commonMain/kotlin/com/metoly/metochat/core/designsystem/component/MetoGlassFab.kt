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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill

/**
 * A small floating action button made of colored glass: it keeps [containerColor] (a strong
 * glass tint) while the content under it shows through, blurred. It blurs the nearest
 * [LocalMetoBackdropState]; without one it is an ordinary opaque button.
 */
@Composable
public fun MetoGlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = contentColorFor(containerColor),
    content: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    val interactionSource = remember { MutableInteractionSource() }
    val fill = glassFill(
        backdrop = LocalMetoBackdropState.current,
        shape = shape as? RoundedCornerShape,
        opaqueColor = containerColor,
        containerColor = containerColor,
        tint = containerColor.copy(alpha = GLASS_TINT_ALPHA),
        interactionSource = interactionSource,
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(FabSize)
                .clip(shape)
                .then(fill.modifier)
                .clickable(
                    interactionSource = interactionSource,
                    // Liquid glass answers a press itself (light and a slight squeeze).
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
private val FabSize = 48.dp
