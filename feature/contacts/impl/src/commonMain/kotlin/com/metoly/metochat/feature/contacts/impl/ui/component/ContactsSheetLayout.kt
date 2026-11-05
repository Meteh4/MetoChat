@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource

/** How much of the screen a contacts sheet takes: nearly all, leaving the page visible above. */
private const val SHEET_HEIGHT_FRACTION = 0.92f

/**
 * The frame the contacts sheets share, the same as the group sheets': a title with a quieter
 * subtitle, the content as a column of parts `sm` apart (tiles, fields, captions), kept to the
 * form width on wide screens, and a toast host inside the sheet — a screen-level toast would be
 * hidden behind the modal.
 */
@Composable
internal fun ContactsSheetLayout(
    toastState: MetoToastState,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth().fillMaxHeight(SHEET_HEIGHT_FRACTION)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            if (title != null) {
                ContactsSheetHeader(title = title, subtitle = subtitle)
            }
            content()
        }
        MetoToastHost(
            state = toastState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        )
    }
}

/**
 * The subject of a contact sheet, shared by Add friend and New chat: a lit disc, title and quiet
 * subtitle. It is part of the scrolling content, so it does not steal room from longer lists.
 */
@Composable
internal fun ContactsSheetIntro(icon: DrawableResource, title: String, subtitle: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs, bottom = MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoIconDisc(
            icon = icon,
            tint = MaterialTheme.colorScheme.primary,
            size = MetoSpacing.floatingActionButtonSize,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun ContactsSheetHeader(title: String, subtitle: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        Text(text = title, style = MaterialTheme.typography.titleLarge)
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
