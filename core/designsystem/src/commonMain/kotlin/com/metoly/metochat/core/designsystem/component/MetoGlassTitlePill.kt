@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/** A floating title, matching the glass controls alongside it. */
@Composable
public fun MetoGlassTitlePill(title: String, modifier: Modifier = Modifier) {
    MetoGlassSurface(
        modifier = modifier,
        shape = CircleShape,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MetoSpacing.touchTarget)
                .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
