@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview(name = "Profile fields — light")
@Composable
private fun ProfileFieldsLightPreview() {
    MetoChatTheme(darkTheme = false) { ProfileFieldsPreviewContent() }
}

@Preview(name = "Profile fields — dark")
@Composable
private fun ProfileFieldsDarkPreview() {
    MetoChatTheme(darkTheme = true) { ProfileFieldsPreviewContent() }
}

/** Tap into a field to inspect the section-colored border, label, caret and focus glow. */
@Composable
private fun ProfileFieldsPreviewContent() {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Surface {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            MetoTextField(
                state = rememberTextFieldState("Alex"),
                label = "Display name",
                leadingIcon = MetoIcons.Person,
                focusedColor = MetoSettingColors.Profile,
                focusedContentColor = lerp(MetoSettingColors.Profile, onSurface, 0.55f),
            )
            MetoPasswordField(
                state = rememberTextFieldState("correct horse"),
                label = "Backup password",
                focusedColor = MetoSettingColors.Privacy,
                focusedContentColor = lerp(MetoSettingColors.Privacy, onSurface, 0.55f),
            )
            MetoTextField(
                state = rememberTextFieldState(""),
                label = "Required field",
                errorText = "Required",
                focusedColor = MetoSettingColors.Profile,
                focusedContentColor = lerp(MetoSettingColors.Profile, onSurface, 0.55f),
            )
        }
    }
}
