@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_loading
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.stringResource

/**
 * Full-width filled button for the main action of a screen, with a built-in loading state and
 * an optional leading [icon] (the profile's "Log out" shows the logout glyph, as the secondary
 * button can). When [isDestructive] is `true`, uses the theme's `error` container and `onError`
 * content colors for irreversible actions such as account deletion (ADR 0036).
 */
@Composable
public fun MetoPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    isDestructive: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
) {
    val loadingDescription = stringResource(Res.string.designsystem_loading)
    val colors = if (isDestructive) {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        )
    } else {
        ButtonDefaults.buttonColors()
    }
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = MaterialTheme.shapes.large,
        colors = colors,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MetoSpacing.buttonHeight)
            .semantics { if (loading) stateDescription = loadingDescription },
    ) {
        MetoButtonContent(text = text, loading = loading, icon = icon)
    }
}
