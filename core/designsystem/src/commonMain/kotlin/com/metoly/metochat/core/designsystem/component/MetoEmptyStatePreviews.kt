@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_preview_empty_action
import com.metoly.metochat.core.designsystem.resources.designsystem_preview_empty_after_action
import com.metoly.metochat.core.designsystem.resources.designsystem_preview_empty_body
import com.metoly.metochat.core.designsystem.resources.designsystem_preview_empty_caption
import com.metoly.metochat.core.designsystem.resources.designsystem_preview_empty_title
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.stringResource

@Preview(name = "Welcome empty state — light")
@Composable
private fun WelcomeEmptyLightPreview() {
    EmptyStatePreview(darkTheme = false, variant = MetoEmptyStateVariant.Welcome)
}

@Preview(name = "Welcome empty state — dark")
@Composable
private fun WelcomeEmptyDarkPreview() {
    EmptyStatePreview(darkTheme = true, variant = MetoEmptyStateVariant.Welcome)
}

@Preview(name = "Welcome empty state — compact", widthDp = 320, heightDp = 480)
@Composable
private fun WelcomeEmptyCompactPreview() {
    EmptyStatePreview(darkTheme = false, variant = MetoEmptyStateVariant.Welcome)
}

@Preview(name = "Standard empty state — light")
@Composable
private fun StandardEmptyLightPreview() {
    EmptyStatePreview(darkTheme = false, variant = MetoEmptyStateVariant.Standard)
}

@Preview(name = "Standard empty state — dark")
@Composable
private fun StandardEmptyDarkPreview() {
    EmptyStatePreview(darkTheme = true, variant = MetoEmptyStateVariant.Standard)
}

@Composable
private fun EmptyStatePreview(darkTheme: Boolean, variant: MetoEmptyStateVariant) {
    var actionClicked by remember { mutableStateOf(false) }
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize().padding(MetoSpacing.lg), contentAlignment = Alignment.Center) {
                MetoEmptyState(
                    icon = MetoIcons.ChatBubble,
                    title = stringResource(
                        if (actionClicked) Res.string.designsystem_preview_empty_after_action
                        else Res.string.designsystem_preview_empty_title,
                    ),
                    body = stringResource(Res.string.designsystem_preview_empty_body),
                    variant = variant,
                    caption = if (variant == MetoEmptyStateVariant.Welcome) {
                        stringResource(Res.string.designsystem_preview_empty_caption)
                    } else {
                        null
                    },
                    modifier = if (variant == MetoEmptyStateVariant.Welcome) Modifier.fillMaxSize() else Modifier,
                    action = {
                        MetoPrimaryButton(text = stringResource(Res.string.designsystem_preview_empty_action), onClick = { actionClicked = !actionClicked })
                    },
                )
            }
        }
    }
}
