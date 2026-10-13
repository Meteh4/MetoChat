package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import org.jetbrains.compose.resources.painterResource

private val ButtonBoxSize = MetoSpacing.touchTarget
private val ProgressStroke = MetoSpacing.xxs
private const val TRACK_ALPHA = 0.18f
private const val ICON_ENTER_SCALE = 0.7f

/** What the states of the control say out loud; a voice message and an audio file word them apart. */
@Immutable
internal class AudioControlWords(val download: String, val play: String, val pause: String)

private enum class AudioControlKind { Upload, Busy, Downloading, Download, Play }

/**
 * The leading control of an audio bubble — the circle the user presses to hear the message. It only
 * becomes that circle once the file is on this device: until then it offers the download, and while
 * the file arrives it fills with the download's progress, turning without a fraction when the size
 * is unknown. A refusal turns it to the error colours and offers the download again.
 *
 * A message still on its way out has the first claim on it: [uploadProgress] fills the circle while
 * it uploads, and [isBusy] — sending, or a player still preparing — turns it.
 *
 * [isOwn] skips the download altogether: a recording the user made is theirs to play, and it plays
 * from the network when this device no longer holds the file it sent, exactly as it always did.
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
    uploadProgress: Float? = null,
    isBusy: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val kind = when {
        uploadProgress != null -> AudioControlKind.Upload
        isBusy -> AudioControlKind.Busy
        download is MediaDownloadUi.Downloading -> AudioControlKind.Downloading
        download is MediaDownloadUi.Downloaded || isOwn -> AudioControlKind.Play
        else -> AudioControlKind.Download
    }

    Box(modifier = modifier.size(ButtonBoxSize), contentAlignment = Alignment.Center) {
        AnimatedContent(
            targetState = kind,
            transitionSpec = {
                (scaleIn(motion.fastSpatialSpec(), initialScale = ICON_ENTER_SCALE) + fadeIn(motion.fastEffectsSpec()))
                    .togetherWith(fadeOut(motion.fastEffectsSpec()))
            },
            label = "audioControl",
        ) { shown ->
            when (shown) {
                AudioControlKind.Upload -> ControlRing(progress = uploadProgress, size = ButtonBoxSize)

                AudioControlKind.Busy -> ControlRing(progress = null, size = ButtonBoxSize / 2)

                AudioControlKind.Downloading -> ControlRing(
                    progress = (download as? MediaDownloadUi.Downloading)?.progress,
                    size = ButtonBoxSize,
                )

                AudioControlKind.Download -> {
                    val failed = download is MediaDownloadUi.Failed
                    FilledIconButton(
                        onClick = onDownload,
                        enabled = enabled,
                        modifier = Modifier.size(ButtonBoxSize),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (failed) colors.errorContainer else colors.primary,
                            contentColor = if (failed) colors.onErrorContainer else colors.onPrimary,
                        ),
                    ) {
                        Icon(painter = painterResource(MetoIcons.Download), contentDescription = words.download)
                    }
                }

                AudioControlKind.Play -> FilledIconButton(
                    onClick = onPlay,
                    enabled = enabled,
                    modifier = Modifier.size(ButtonBoxSize),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                ) {
                    AnimatedContent(
                        targetState = isPlaying,
                        transitionSpec = {
                            (scaleIn(motion.fastSpatialSpec(), initialScale = ICON_ENTER_SCALE) + fadeIn(motion.fastEffectsSpec()))
                                .togetherWith(fadeOut(motion.fastEffectsSpec()))
                        },
                        label = "audioPlaybackIcon",
                    ) { playing ->
                        Icon(
                            painter = painterResource(if (playing) MetoIcons.Pause else MetoIcons.PlayArrow),
                            contentDescription = if (playing) words.pause else words.play,
                        )
                    }
                }
            }
        }
    }
}

/** A ring that fills while its fraction is known and turns while it is not. */
@Composable
private fun ControlRing(progress: Float?, size: Dp) {
    val accent = MaterialTheme.colorScheme.primary
    val track = accent.copy(alpha = TRACK_ALPHA)

    if (progress == null) {
        CircularProgressIndicator(
            color = accent,
            trackColor = track,
            strokeWidth = ProgressStroke,
            modifier = Modifier.size(size),
        )
    } else {
        CircularProgressIndicator(
            progress = { progress },
            color = accent,
            trackColor = track,
            strokeWidth = ProgressStroke,
            modifier = Modifier.size(size),
        )
    }
}
