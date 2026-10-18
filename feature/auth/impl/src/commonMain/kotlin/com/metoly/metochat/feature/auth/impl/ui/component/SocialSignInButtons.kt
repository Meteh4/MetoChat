@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.auth.SocialProvider
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_continue_apple
import com.metoly.metochat.feature.auth.impl.resources.auth_action_continue_google
import com.metoly.metochat.feature.auth.impl.resources.ic_apple
import com.metoly.metochat.feature.auth.impl.resources.ic_google
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * "Continue with Google / Apple" buttons following each provider's branding guidelines:
 * Google keeps its multi-color mark on a light secondary button; Apple uses a high-contrast
 * filled button (black in light theme, white in dark theme).
 */
@Composable
internal fun SocialSignInButtons(
    inProgress: SocialProvider?,
    enabled: Boolean,
    onClick: (SocialProvider) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.md)) {
        MetoSecondaryButton(
            text = stringResource(Res.string.auth_action_continue_google),
            onClick = { onClick(SocialProvider.Google) },
            enabled = enabled,
            loading = inProgress == SocialProvider.Google,
            icon = {
                Icon(
                    painter = painterResource(Res.drawable.ic_google),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(20.dp),
                )
            },
        )
        AppleSignInButton(
            loading = inProgress == SocialProvider.Apple,
            enabled = enabled,
            onClick = { onClick(SocialProvider.Apple) },
        )
    }
}

@Composable
private fun AppleSignInButton(
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().heightIn(min = MetoSpacing.buttonHeight),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.alpha(if (loading) 0f else 1f),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_apple),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(MetoSpacing.md))
                Text(text = stringResource(Res.string.auth_action_continue_apple))
            }
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current,
                )
            }
        }
    }
}
