package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
 * Google keeps its multi-color mark on a neutral outlined button; Apple uses a high-contrast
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
        OutlinedButton(
            onClick = { onClick(SocialProvider.Google) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = MetoSpacing.buttonHeight),
        ) {
            ButtonContent(
                label = stringResource(Res.string.auth_action_continue_google),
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
        }
        Button(
            onClick = { onClick(SocialProvider.Apple) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = MetoSpacing.buttonHeight),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ),
        ) {
            ButtonContent(
                label = stringResource(Res.string.auth_action_continue_apple),
                loading = inProgress == SocialProvider.Apple,
                icon = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_apple),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun ButtonContent(
    label: String,
    loading: Boolean,
    icon: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = LocalContentColor.current,
            )
        } else {
            icon()
        }
        Spacer(Modifier.width(MetoSpacing.md))
        Text(text = label)
    }
}
