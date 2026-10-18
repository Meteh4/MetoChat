@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.resources.Res
import com.metoly.metochat.core.ui.resources.ui_paging_load_failed
import com.metoly.metochat.core.ui.resources.ui_paging_retry
import org.jetbrains.compose.resources.stringResource

/**
 * The row after the last item of a paged list: a small spinner while the next page loads, and a
 * retry action after a failure. Shows nothing when [status] is [LoadMoreStatus.Idle].
 */
@Composable
public fun LoadMoreFooter(
    status: LoadMoreStatus,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (status) {
        LoadMoreStatus.Idle -> Unit
        LoadMoreStatus.Loading -> Box(
            modifier = modifier.fillMaxWidth().padding(MetoSpacing.md),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = 2.dp)
        }
        LoadMoreStatus.Failed -> Row(
            modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.ui_paging_load_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry) { Text(stringResource(Res.string.ui_paging_retry)) }
        }
    }
}

private val ProgressSize = 20.dp
