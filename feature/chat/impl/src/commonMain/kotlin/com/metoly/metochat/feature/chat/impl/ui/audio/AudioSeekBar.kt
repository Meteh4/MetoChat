@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.audio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.component.MetoSlider
import com.metoly.metochat.core.designsystem.component.MetoSliderDefaults
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_backward
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_forward
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_seek_position
import org.jetbrains.compose.resources.stringResource

private const val SEEK_STEP = 0.1f
private const val GLOW_SURFACE_MIX = 0.48f

/**
 * The seek bar of an audio file message or the media viewer's audio page, built on [MetoSlider]
 * (R-COMP-51, ADR 0026) so audio seeking shares the app's liquid-glass track, light-under-glass
 * progress beam, outset [com.metoly.metochat.core.designsystem.theme.MetoBorder], and swelling
 * press-lens thumb.
 *
 * [onScrub] receives the live `0f..1f` position while the user drags the thumb and `null` once the
 * gesture finishes so the parent card can preview the target timestamp in real time.
 */
@Composable
internal fun AudioSeekBar(
    progress: () -> Float,
    activeColor: Color = MetoAttachmentColors.Audio,
    inactiveColor: Color = MaterialTheme.colorScheme.outline,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onScrub: ((Float?) -> Unit)? = null,
) {
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainerLow
    val positionDesc = stringResource(Res.string.chat_audio_seek_position)
    val backwardLabel = stringResource(Res.string.chat_audio_seek_backward)
    val forwardLabel = stringResource(Res.string.chat_audio_seek_forward)

    var scrubFraction by remember { mutableStateOf<Float?>(null) }
    // Keep the 60 Hz playback-state read inside this control, not in its parent message card.
    val displayValue = (scrubFraction ?: progress()).coerceIn(0f, 1f)

    val sliderColors = MetoSliderDefaults.colors(
        coreColor = activeColor,
        glowColor = lerp(activeColor, surfaceContainer, GLOW_SURFACE_MIX),
        thumbColor = inactiveColor,
    )

    MetoSlider(
        value = displayValue,
        onValueChange = { fraction ->
            val clamped = fraction.coerceIn(0f, 1f)
            scrubFraction = clamped
            onScrub?.invoke(clamped)
            onSeek(clamped)
        },
        onValueChangeFinished = {
            val finalFraction = scrubFraction
            scrubFraction = null
            onScrub?.invoke(null)
            if (finalFraction != null) {
                onSeek(finalFraction)
            }
        },
        enabled = enabled,
        colors = sliderColors,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = positionDesc
                if (enabled) {
                    customActions = listOf(
                        CustomAccessibilityAction(backwardLabel) {
                            onSeek((displayValue - SEEK_STEP).coerceIn(0f, 1f))
                            true
                        },
                        CustomAccessibilityAction(forwardLabel) {
                            onSeek((displayValue + SEEK_STEP).coerceIn(0f, 1f))
                            true
                        },
                    )
                }
            },
    )
}
