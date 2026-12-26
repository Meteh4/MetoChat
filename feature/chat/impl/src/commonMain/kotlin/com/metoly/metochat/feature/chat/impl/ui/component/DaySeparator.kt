@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi

/** A centered date pill such as "Today" or "Monday, 5 October". */
@Composable
internal fun DaySeparator(separator: DaySeparatorUi, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = MetoSpacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(
                text = separator.label.asString(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
            )
        }
    }
}
