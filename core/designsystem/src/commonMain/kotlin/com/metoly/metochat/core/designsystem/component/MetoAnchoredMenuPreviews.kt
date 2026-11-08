@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview(name = "Anchored menu card — Light")
@Composable
private fun MetoAnchoredMenuCardLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoAnchoredMenuCardPreviewContent()
    }
}

@Preview(name = "Anchored menu card — Dark")
@Composable
private fun MetoAnchoredMenuCardDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoAnchoredMenuCardPreviewContent()
    }
}

/** A header, a divider and two rows: the shape a menu built on the card has. */
@Composable
private fun MetoAnchoredMenuCardPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(modifier = Modifier.padding(MetoSpacing.lg)) {
            MetoAnchoredMenuCard(modifier = Modifier.width(300.dp)) {
                MetoSectionCaption(title = "Quick reactions", modifier = Modifier.padding(MetoSpacing.md))
                HorizontalDivider(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs))
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    Text("Reply", style = MaterialTheme.typography.labelLarge)
                    Text("Copy", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "Delete",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
