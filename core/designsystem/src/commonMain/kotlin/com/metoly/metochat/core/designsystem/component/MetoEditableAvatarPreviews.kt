@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoEditableAvatarLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoEditableAvatarPreviewContent()
    }
}

@Preview
@Composable
private fun MetoEditableAvatarDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoEditableAvatarPreviewContent()
    }
}

/** Idle and busy, over a stand-in "photo" (a gradient disc with initials) since previews load no images. */
@Composable
private fun MetoEditableAvatarPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier) {
        Row(
            modifier = Modifier.padding(MetoSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xl),
        ) {
            MetoEditableAvatar(onEditClick = {}, editContentDescription = "Change profile photo") {
                PreviewPhoto(size = it)
            }
            MetoEditableAvatar(onEditClick = {}, editContentDescription = "Change profile photo", isBusy = true) {
                PreviewPhoto(size = it)
            }
        }
    }
}

@Composable
private fun PreviewPhoto(size: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = "MK", style = MaterialTheme.typography.displaySmall, color = colors.onPrimary)
    }
}
