@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

private const val TITLE_WIDTH_FRACTION = 0.45f
private const val SUBTITLE_WIDTH_FRACTION = 0.7f

/** Shimmering stand-in for a [UserListItem] while data loads. */
@Composable
public fun UserListItemPlaceholder(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoShimmer(modifier = Modifier.size(48.dp), shape = CircleShape)
        Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            MetoShimmer(
                modifier = Modifier.fillMaxWidth(TITLE_WIDTH_FRACTION).height(14.dp),
                shape = MaterialTheme.shapes.small,
            )
            MetoShimmer(
                modifier = Modifier.fillMaxWidth(SUBTITLE_WIDTH_FRACTION).height(12.dp),
                shape = MaterialTheme.shapes.small,
            )
        }
    }
}
