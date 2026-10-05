package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_close
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Shared container for every auth destination: a frosted-glass sheet floating over the app
 * backdrop.
 *
 * - Compact width: anchored to the bottom edge with rounded top corners; the glass extends under
 *   the navigation bar and keyboard while the content is padded above them.
 * - Medium width and up (tablets / desktop windows): a centered, width-limited card with all corners rounded.
 *
 * Content scrolls when it does not fit (small screens, open keyboard).
 *
 * @param onClose When set, a close button is shown next to the title (secondary sheets).
 */
@Composable
internal fun AuthSheet(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClose: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isWideWindow = currentWindowAdaptiveInfo().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    Box(modifier = modifier.fillMaxSize()) {
        if (isWideWindow) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(MetoSpacing.xl),
                contentAlignment = Alignment.Center,
            ) {
                MetoGlassSurface(
                    modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                ) {
                    SheetContent(
                        title = title,
                        subtitle = subtitle,
                        onClose = onClose,
                        insetsModifier = Modifier,
                        content = content,
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top = MetoSpacing.xxxl),
                contentAlignment = Alignment.BottomCenter,
            ) {
                MetoGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large.copy(
                        bottomStart = CornerSize(0.dp),
                        bottomEnd = CornerSize(0.dp),
                    ),
                ) {
                    SheetContent(
                        title = title,
                        subtitle = subtitle,
                        onClose = onClose,
                        insetsModifier = Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ),
                        content = content,
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetContent(
    title: String,
    subtitle: String?,
    onClose: (() -> Unit)?,
    insetsModifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .then(insetsModifier)
            .padding(MetoSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
    ) {
        SheetHeader(title = title, subtitle = subtitle, onClose = onClose)
        content()
    }
}

@Composable
private fun SheetHeader(
    title: String,
    subtitle: String?,
    onClose: (() -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(
                        painter = painterResource(MetoIcons.Close),
                        contentDescription = stringResource(Res.string.auth_action_close),
                    )
                }
            }
        }
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
