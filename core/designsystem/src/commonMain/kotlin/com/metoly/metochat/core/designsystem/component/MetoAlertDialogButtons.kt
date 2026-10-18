@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/** The answers, stacked: the confirmation filled, the alternatives tonal, the way out quiet and last. */
@Composable
internal fun DialogButtons(
    confirm: MetoDialogAction?,
    alternatives: List<MetoDialogAction>,
    dismiss: MetoDialogAction?,
    tint: Color,
    isBusy: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        confirm?.let { action ->
            val container = if (action.isDestructive) colors.error else tint
            val content = when {
                action.isDestructive -> colors.onError
                else -> colors.contentColorFor(tint).takeOrElse { colors.onPrimary }
            }
            DialogButton(
                action = action,
                isBusy = isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
            )
        }
        alternatives.forEach { action ->
            val container = if (action.isDestructive) colors.errorContainer else colors.secondaryContainer
            val content = if (action.isDestructive) colors.onErrorContainer else colors.onSecondaryContainer
            DialogButton(
                action = action,
                isBusy = isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
            )
        }
        dismiss?.let { action ->
            TextButton(
                onClick = action.onClick,
                enabled = action.enabled && !isBusy,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().heightIn(min = MetoSpacing.buttonHeight),
            ) {
                MetoButtonContent(text = action.text, loading = action.loading)
            }
        }
    }
}

/** A filled or tonal answer; while any action runs every button waits, the running one with its spinner. */
@Composable
private fun DialogButton(action: MetoDialogAction, isBusy: Boolean, colors: ButtonColors) {
    Button(
        onClick = action.onClick,
        enabled = action.enabled && !isBusy,
        shape = MaterialTheme.shapes.large,
        colors = colors,
        modifier = Modifier.fillMaxWidth().heightIn(min = MetoSpacing.buttonHeight),
    ) {
        MetoButtonContent(text = action.text, loading = action.loading)
    }
}
