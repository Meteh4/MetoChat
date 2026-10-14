package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * A settings row that leads somewhere: an optional [icon] in a tonal square, a [title] with an
 * optional second line ([supportingText]: what the row holds, or its current value), and a
 * chevron at the end that says a tap opens more — a sheet or a screen. Rows are stacked inside a
 * [MetoGlassSurface] by the caller, divided by `HorizontalDivider`s, so a screen's sections all
 * read the same way (the profile screen's "Profile information", "Bio", "Notifications", "Storage").
 *
 * The chevron mirrors in right-to-left layouts. The whole row is the touch target (at least
 * [MetoSpacing.touchTarget] tall) and is announced as a button with its title; the icon and the
 * chevron are decorative. Disabled rows are muted and do not respond.
 *
 * @param supportingText A second, quieter line under the title; `null` for a one-line row.
 */
@Composable
public fun MetoDisclosureRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: DrawableResource? = null,
    supportingText: String? = null,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val mirrorChevron = LocalLayoutDirection.current == LayoutDirection.Rtl

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MetoSpacing.touchTarget + MetoSpacing.sm)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.md)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(IconContainerSize)
                    .clip(MaterialTheme.shapes.small)
                    .background(colors.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(IconSize),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            painter = painterResource(MetoIcons.ChevronRight),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier
                .size(IconSize)
                .graphicsLayer { if (mirrorChevron) scaleX = -1f },
        )
    }
}

/** The theme's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f
private val IconContainerSize = MetoSpacing.xxl + MetoSpacing.xs
private val IconSize = MetoSpacing.xl
