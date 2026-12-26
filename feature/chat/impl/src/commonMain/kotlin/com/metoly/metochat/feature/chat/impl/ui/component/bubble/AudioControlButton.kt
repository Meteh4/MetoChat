@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoIconDiscDefaults
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_download_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_downloading
import com.metoly.metochat.feature.chat.impl.resources.chat_audio_finishing_download
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val ButtonBoxSize = MetoSpacing.touchTarget
private const val PRESSED_SCALE = 0.9f
private const val CLICK_POP_SCALE = 1.12f
private const val DISABLED_ALPHA = 0.38f
private const val ACTIVE_RING_ALPHA = 0.72f
private const val PROGRESS_TRACK_ALPHA = 0.22f
private const val ICON_ENTER_SCALE = 0.72f
private const val SPIN_DURATION_MILLIS = 1_100
private const val BREATH_DURATION_MILLIS = 1_600
private const val PLAYING_BREATH_MIN = 0.78f
private const val INDETERMINATE_SWEEP = 105f
private const val FULL_CIRCLE_DEGREES = 360f
private const val TOP_START_ANGLE = -90f

/** What the states of the control say out loud; a voice message and an audio file word them apart. */
@Immutable
internal class AudioControlWords(val download: String, val play: String, val pause: String)

private enum class AudioControlKind { Upload, Busy, Downloading, Download, Play }

/**
 * The leading control of a voice or audio bubble, built in the app's lit-disc language
 * ([MetoIconDisc], R-COMP-24, R-COMP-49, R-COMP-50): a circular disc lit from the center outward in
 * its subject [tint], shrinking on press and popping on activation without a Material ripple.
 */
@Composable
internal fun AudioControlButton(
    download: MediaDownloadUi,
    isPlaying: Boolean,
    enabled: Boolean,
    words: AudioControlWords,
    onDownload: () -> Unit,
    onPlay: () -> Unit,
    isOwn: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = ButtonBoxSize,
    uploadProgress: Float? = null,
    isBusy: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val kind = resolveControlKind(download, isOwn, uploadProgress, isBusy)
    val isFailed = kind == AudioControlKind.Download && download is MediaDownloadUi.Failed
    val isSpinning = kind == AudioControlKind.Upload || kind == AudioControlKind.Busy || kind == AudioControlKind.Downloading
    val canClick = enabled && (kind == AudioControlKind.Play || kind == AudioControlKind.Download)
    val effectiveTint by animateColorAsState(
        targetValue = if (isFailed) colors.error else tint,
        animationSpec = motion.defaultEffectsSpec(),
        label = "audioControlTint",
    )
    val baseIntensity by animateFloatAsState(
        targetValue = if ((isPressed && canClick) || isPlaying) MetoIconDiscDefaults.PRESSED_LIGHT else MetoIconDiscDefaults.IDLE_LIGHT,
        animationSpec = motion.fastEffectsSpec(),
        label = "audioControlLight",
    )
    val playingBreath = rememberPlayingBreath(active = isPlaying || isSpinning)
    val downloadProgress = (download as? MediaDownloadUi.Downloading)?.progress
    val ringDownloadProgress = audioDownloadRingProgress(downloadProgress)
    val downloadStatus = when {
        kind == AudioControlKind.Downloading && downloadProgress != null && downloadProgress >= 1f ->
            stringResource(Res.string.chat_audio_finishing_download)
        kind == AudioControlKind.Downloading && ringDownloadProgress == null ->
            stringResource(Res.string.chat_audio_downloading)
        isFailed -> stringResource(Res.string.chat_audio_download_failed)
        else -> null
    }
    val rawProgress = when (kind) {
        AudioControlKind.Upload -> uploadProgress
        AudioControlKind.Downloading -> ringDownloadProgress
        else -> null
    }
    Box(
        modifier = modifier
            .size(size)
            .audioControlPressClick(interactionSource, isPressed, enabled, canClick) {
                if (kind == AudioControlKind.Download) onDownload() else onPlay()
            }
            .audioControlProgressRing(isSpinning, isPlaying, rawProgress, effectiveTint)
            .audioControlSemantics(kind, isPlaying, isSpinning, rawProgress, words, downloadStatus),
        contentAlignment = Alignment.Center,
    ) {
        AudioControlDiscContent(kind, isPlaying, effectiveTint, size) { baseIntensity * playingBreath() }
    }
}

@Composable
private fun AudioControlDiscContent(
    kind: AudioControlKind,
    isPlaying: Boolean,
    tint: Color,
    size: Dp,
    lightIntensity: () -> Float,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = Pair(kind, isPlaying),
        transitionSpec = {
            (scaleIn(motion.fastSpatialSpec(), initialScale = ICON_ENTER_SCALE) + fadeIn(motion.fastEffectsSpec()))
                .togetherWith(fadeOut(motion.fastEffectsSpec()))
        },
        label = "audioControlDisc",
    ) { (shownKind, playing) ->
        val icon = when (shownKind) {
            AudioControlKind.Download, AudioControlKind.Downloading -> MetoIcons.Download
            else -> if (playing) MetoIcons.Pause else MetoIcons.PlayArrow
        }
        MetoIconDisc(icon = icon, tint = tint, size = size, lightIntensity = lightIntensity)
    }
}

private fun Modifier.audioControlSemantics(
    kind: AudioControlKind,
    isPlaying: Boolean,
    isSpinning: Boolean,
    rawProgress: Float?,
    words: AudioControlWords,
    downloadStatus: String?,
): Modifier = semantics(mergeDescendants = true) {
    contentDescription = when (kind) {
        AudioControlKind.Download, AudioControlKind.Downloading -> words.download
        else -> if (isPlaying) words.pause else words.play
    }
    if (downloadStatus != null) stateDescription = downloadStatus
    if (isSpinning) {
        progressBarRangeInfo = rawProgress
            ?.let { ProgressBarRangeInfo(it.coerceIn(0f, 1f), 0f..1f) }
            ?: ProgressBarRangeInfo.Indeterminate
    }
}

/** The reported fraction measures network bytes, not the final file preparation. A zero-byte
 * initial report must not replace the visible spinner with an empty arc; after the last byte the
 * spinner remains until the repository publishes the playable file. */
internal fun audioDownloadRingProgress(progress: Float?): Float? =
    progress?.takeIf { it.isFinite() && it > 0f && it < 1f }

private fun resolveControlKind(
    download: MediaDownloadUi,
    isOwn: Boolean,
    uploadProgress: Float?,
    isBusy: Boolean,
): AudioControlKind = when {
    uploadProgress != null -> AudioControlKind.Upload
    isBusy -> AudioControlKind.Busy
    download is MediaDownloadUi.Downloading -> AudioControlKind.Downloading
    download is MediaDownloadUi.Downloaded || isOwn -> AudioControlKind.Play
    else -> AudioControlKind.Download
}

@Composable
private fun Modifier.audioControlPressClick(
    interactionSource: MutableInteractionSource,
    isPressed: Boolean,
    enabled: Boolean,
    canClick: Boolean,
    onActivate: () -> Unit,
): Modifier {
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    val clickScope = rememberCoroutineScope()
    val clickPop = remember { Animatable(1f) }
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && canClick) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "audioControlPressScale",
    )
    return graphicsLayer {
        val scale = pressScale * clickPop.value
        scaleX = scale
        scaleY = scale
        if (!enabled) alpha = DISABLED_ALPHA
    }.clip(CircleShape).clickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = canClick,
        role = Role.Button,
        onClick = {
            haptics.selectionChanged()
            clickScope.launch {
                clickPop.animateTo(CLICK_POP_SCALE, motion.fastSpatialSpec())
                clickPop.animateTo(1f, motion.fastSpatialSpec())
            }
            onActivate()
        },
    )
}

@Composable
private fun rememberPlayingBreath(active: Boolean): () -> Float {
    if (!active) return { 1f }
    val transition = rememberInfiniteTransition(label = "audioDiscBreath")
    val breath = transition.animateFloat(
        initialValue = PLAYING_BREATH_MIN,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(BREATH_DURATION_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "audioDiscBreathFactor",
    )
    return { breath.value }
}

@Composable
private fun Modifier.audioControlProgressRing(
    active: Boolean,
    isPlaying: Boolean,
    progress: Float?,
    tint: Color,
): Modifier {
    val motion = MaterialTheme.motionScheme
    val animatedProgress by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = motion.defaultSpatialSpec(),
        label = "audioControlDeterminateArc",
    )
    val spinAngle = if (active && progress == null) {
        rememberInfiniteTransition(label = "audioControlSpin").animateFloat(
            initialValue = 0f,
            targetValue = FULL_CIRCLE_DEGREES,
            animationSpec = infiniteRepeatable(tween(SPIN_DURATION_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "audioControlSpinAngle",
        )
    } else {
        null
    }
    return drawWithContent {
        drawContent()
        drawDiscPerimeterRing(active, isPlaying, progress != null, animatedProgress, spinAngle?.value ?: 0f, tint)
    }
}

private fun DrawScope.drawDiscPerimeterRing(
    active: Boolean,
    isPlaying: Boolean,
    hasDeterminateProgress: Boolean,
    determinateProgress: Float,
    spinAngle: Float,
    tint: Color,
) {
    val strokePx = MetoBorder.width.toPx()
    val inset = strokePx / 2f
    val arcSize = Size(size.width - strokePx, size.height - strokePx)
    val topLeft = Offset(inset, inset)
    if (active) {
        drawArc(
            color = tint.copy(alpha = PROGRESS_TRACK_ALPHA),
            startAngle = 0f,
            sweepAngle = FULL_CIRCLE_DEGREES,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx),
        )
        drawArc(
            color = tint,
            startAngle = if (hasDeterminateProgress) TOP_START_ANGLE else spinAngle,
            sweepAngle = if (hasDeterminateProgress) determinateProgress * FULL_CIRCLE_DEGREES else INDETERMINATE_SWEEP,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    } else if (isPlaying) {
        drawArc(
            color = tint.copy(alpha = ACTIVE_RING_ALPHA),
            startAngle = 0f,
            sweepAngle = FULL_CIRCLE_DEGREES,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx),
        )
    }
}
