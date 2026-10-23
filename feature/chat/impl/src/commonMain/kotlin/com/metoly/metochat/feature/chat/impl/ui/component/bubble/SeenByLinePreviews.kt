@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.ui.model.GroupReaderUi
import com.metoly.metochat.feature.chat.impl.ui.model.GroupReceiptUi
import kotlinx.collections.immutable.persistentListOf

private val SampleSeenBy = GroupReceiptUi(
    seen = persistentListOf(
        GroupReaderUi(userId = "ada", name = "Ada Lovelace", avatarUrl = null),
        GroupReaderUi(userId = "grace", name = "Grace Hopper", avatarUrl = null),
        GroupReaderUi(userId = "linus", name = "Linus", avatarUrl = null),
    ),
    notSeen = persistentListOf(GroupReaderUi(userId = "ken", name = "Ken", avatarUrl = null)),
)

@Preview(name = "Seen by line — Light")
@Composable
private fun SeenByLineLightPreview() {
    SeenByLinePreviewContent(darkTheme = false)
}

@Preview(name = "Seen by line — Dark")
@Composable
private fun SeenByLineDarkPreview() {
    SeenByLinePreviewContent(darkTheme = true)
}

@Composable
private fun SeenByLinePreviewContent(darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                SeenByLine(receipt = SampleSeenBy, onClick = {})
            }
        }
    }
}
