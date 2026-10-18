@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val TAB_ICON_SIZE: Dp = 18.dp
private val TAB_LABEL_FONT_SIZE = 10.sp
private val ICON_TEXT_GAP: Dp = 2.dp

/**
 * One destination of a [MetoGlassNavigationBar].
 *
 * Shows an icon above a label. The bar paints the item twice (unselected, and in the primary
 * colour under the lens), so the item only lays out and describes itself: its colour comes from
 * the bar. It has no pointer input; the bar handles taps and drags. Its semantics expose it to
 * accessibility services as a tab that can be selected through [onSelect].
 *
 * @param selected Whether this tab is the selected one.
 * @param onSelect Selects this tab, from an accessibility service.
 */
@Composable
public fun RowScope.MetoGlassNavigationBarItem(
    selected: Boolean,
    onSelect: () -> Unit,
    icon: DrawableResource,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .weight(1f)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected
                onClick(label = label) {
                    onSelect()
                    true
                }
            }
            .padding(vertical = MetoSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        TabIconAndLabel(icon = icon, label = label)
    }
}

/** The icon above the label; both take the colour of the layer that draws them. */
@Composable
private fun TabIconAndLabel(icon: DrawableResource, label: String) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        modifier = Modifier.size(TAB_ICON_SIZE),
    )
    Spacer(modifier = Modifier.height(ICON_TEXT_GAP))
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = TAB_LABEL_FONT_SIZE,
            fontWeight = FontWeight.SemiBold,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
