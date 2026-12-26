@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.tapToDismissKeyboardOn
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_close
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Content of one auth destination. The glass sheet itself is persistent and owned by the app
 * shell (it hosts the auth `NavDisplay`), so destinations only provide a header and a form; the
 * sheet resizes and the content animates when the user navigates.
 *
 * The content wraps its height and scrolls when it does not fit (small screens, open keyboard). A
 * tap on the sheet's own body (not on a field or a button) puts the keyboard away: the numbers of a
 * verification code have no return key to press.
 *
 * @param onClose When set, a close button is shown next to the title (secondary destinations).
 */
@Composable
internal fun AuthSheetContent(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClose: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            // The sheet's own body is the tap-outside surface: a number pad has no return key, and
            // the auth graph has no drag to dismiss with (this column scrolls first). A tap on a
            // field still lands on the field.
            .tapToDismissKeyboardOn()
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
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.displayLarge,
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
