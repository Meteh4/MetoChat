@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * A settings tile that leads somewhere — a sheet or a screen: a [MetoSettingTile] ending in a
 * chevron that mirrors in right-to-left layouts. The tile is a separate rounded surface, stacked by
 * the caller [MetoSpacing.sm] apart, with the subject's [icon] in a disc lit in the subject's
 * color ([tint], one of [MetoSettingColors]), the [title], and an optional quieter second line
 * ([supportingText]: what lies behind the tile, or its current value). It is one button named by
 * its title (icon and chevron decorative) and shrinks under the finger instead of rippling
 * (R-COMP-47).
 */
@Composable
public fun MetoDisclosureRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: DrawableResource? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    supportingText: String? = null,
    enabled: Boolean = true,
) {
    val mirrorChevron = LocalLayoutDirection.current == LayoutDirection.Rtl
    MetoSettingTile(
        title = title,
        modifier = modifier,
        onClick = onClick,
        icon = icon,
        tint = tint,
        titleColor = titleColor,
        supportingText = supportingText,
        enabled = enabled,
        trailing = {
            Icon(
                painter = painterResource(MetoIcons.ChevronRight),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(MetoSpacing.xl)
                    .graphicsLayer { if (mirrorChevron) scaleX = -1f },
            )
        },
    )
}
