@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoSettingTileLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoSettingTilePreviewContent()
    }
}

@Preview
@Composable
private fun MetoSettingTileDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoSettingTilePreviewContent()
    }
}

/**
 * The tiles a settings sheet is made of: one that switches, one that informs, one that acts, and
 * two that are choices of a list (the chosen one lit).
 */
@Composable
private fun MetoSettingTilePreviewContent(modifier: Modifier = Modifier) {
    var notificationsOn by remember { mutableStateOf(true) }
    var choice by remember { mutableStateOf(0) }
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            MetoSettingTile(
                title = "Notifications",
                onClick = { notificationsOn = !notificationsOn },
                icon = MetoIcons.Notifications,
                tint = MetoSettingColors.Notifications,
                supportingText = if (notificationsOn) "On" else "Muted",
                trailing = {
                    MetoGlassToggle(checked = notificationsOn, onCheckedChange = { notificationsOn = it })
                },
            )
            MetoSettingTile(
                title = "Members",
                icon = MetoIcons.Groups,
                tint = MetoSettingColors.Members,
                supportingText = "8 members · 2 administrators",
            )
            MetoSettingTile(
                title = "Leave group",
                onClick = {},
                icon = MetoIcons.Logout,
                tint = MaterialTheme.colorScheme.error,
                titleColor = MaterialTheme.colorScheme.error,
            )
            repeat(2) { index ->
                MetoSettingTile(
                    title = if (index == 0) "Alex Rivera" else "Sam Lee",
                    onClick = { choice = index },
                    icon = MetoIcons.Person,
                    tint = MetoSettingColors.Members,
                    supportingText = if (index == 0) "@alexrivera" else "@samlee",
                    trailing = { MetoRadioButton(selected = choice == index, onClick = null) },
                    selected = choice == index,
                    role = Role.RadioButton,
                )
            }
            MetoSettingTile(
                title = "Storage preference",
                onClick = { choice = 2 },
                icon = MetoIcons.Storage,
                tint = MetoSettingColors.Storage,
                selected = choice == 2,
                selectedColor = MetoSettingColors.Storage,
                role = Role.RadioButton,
                trailing = {
                    MetoRadioButton(
                        selected = choice == 2,
                        onClick = null,
                        colors = MetoRadioButtonDefaults.colors(selectedColor = MetoSettingColors.Storage),
                    )
                },
            )
        }
    }
}
