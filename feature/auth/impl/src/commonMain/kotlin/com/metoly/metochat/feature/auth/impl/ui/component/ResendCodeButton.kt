@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_action_resend_code
import com.metoly.metochat.feature.auth.impl.resources.auth_action_resend_code_in
import org.jetbrains.compose.resources.stringResource

/** "Resend code" with a visible cooldown to respect Supabase email rate limits. */
@Composable
internal fun ResendCodeButton(
    cooldownSeconds: Int,
    isResending: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled && cooldownSeconds == 0 && !isResending,
        modifier = modifier,
    ) {
        when {
            isResending -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            cooldownSeconds > 0 -> Text(stringResource(Res.string.auth_action_resend_code_in, cooldownSeconds))
            else -> Text(stringResource(Res.string.auth_action_resend_code))
        }
    }
}
