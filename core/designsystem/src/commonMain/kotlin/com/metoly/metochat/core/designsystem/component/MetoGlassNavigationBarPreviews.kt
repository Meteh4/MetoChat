@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme

@Preview
@Composable
private fun MetoGlassNavigationBarLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoGlassNavigationBarPreviewContent()
    }
}

@Preview
@Composable
private fun MetoGlassNavigationBarDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoGlassNavigationBarPreviewContent()
    }
}

/** A three-tab bar that changes its selection on tap or drag, for previews. */
@Composable
private fun MetoGlassNavigationBarPreviewContent(modifier: Modifier = Modifier) {
    var selected by remember { mutableIntStateOf(0) }
    Box(modifier = modifier.fillMaxSize()) {
        Text(text = "Selected tab: $selected", modifier = Modifier.align(Alignment.Center))
        MetoGlassNavigationBar(
            selectedIndex = selected,
            itemCount = PREVIEW_ICONS.size,
            onSelect = { index -> selected = index },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            PREVIEW_ICONS.forEachIndexed { index, icon ->
                MetoGlassNavigationBarItem(
                    selected = index == selected,
                    onSelect = { selected = index },
                    icon = icon,
                    label = PREVIEW_LABELS[index],
                )
            }
        }
    }
}

private val PREVIEW_ICONS = listOf(MetoIcons.ChatBubble, MetoIcons.Groups, MetoIcons.AccountCircle)
private val PREVIEW_LABELS = listOf("Chats", "Groups", "Profile")
