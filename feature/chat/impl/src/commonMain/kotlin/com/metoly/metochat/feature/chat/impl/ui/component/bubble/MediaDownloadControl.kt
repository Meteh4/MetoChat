@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_cancel_download
import com.metoly.metochat.feature.chat.impl.resources.chat_media_download
import com.metoly.metochat.feature.chat.impl.resources.chat_media_download_again
import com.metoly.metochat.feature.chat.impl.resources.chat_media_downloading
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ControlSize = MetoSpacing.touchTarget
private val RingSize = MetoSpacing.xl
private val RingStroke = MetoSpacing.xxs
private const val TRACK_ALPHA = 0.25f
private val PROGRESS_RANGE = 0f..1f

/**
 * A picture with a glass control above it. The picture is drawn first and captured as a backdrop,
 * and the control is drawn after it as a sibling so the glass blurs the picture it covers
 * (R-COMP-22). That is the only arrangement in which glass shows what lies behind it, and the one
 * the media viewer's chrome uses over its photos.
 *
 * With [hasControl] false nothing is captured and nothing is drawn above, so a picture that needs
 * no control costs no layer and looks as it did before.
 *
 * @param modifier has to size the box (an aspect ratio, a fill): the picture fills it.
 */
@Composable
internal fun PictureWithGlassControl(
    hasControl: Boolean,
    modifier: Modifier = Modifier,
    picture: @Composable () -> Unit,
    control: @Composable () -> Unit,
) {
    // Only a picture with a control pays for a backdrop: most of a list is photos that are already here.
    val backdrop = if (hasControl) rememberMetoBackdropState() else null

    Box(modifier = modifier) {
        Box(modifier = Modifier.fillMaxSize().then(backdrop?.let { Modifier.metoBackdropSource(it) } ?: Modifier)) {
            picture()
        }
        if (backdrop != null) {
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                Box(modifier = Modifier.matchParentSize(), contentAlignment = Alignment.Center) { control() }
            }
        }
    }
}

/**
 * The control a picture carries until its file is on this device. It shows a glass download
 * button, and while the file arrives it shows the same glass with a ring that fills so waiting has
 * a shape and, when the message knows how big its file is, a visible fraction of it. A refusal
 * turns the icon to the error color and offers the download again. A file that is here needs no
 * control and draws none.
 */
@Composable
internal fun MediaDownloadControl(
    state: MediaDownloadUi,
    enabled: Boolean,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    /** Offered while a download runs: a ring the user can stop (ADR 0065 §4). */
    onCancel: (() -> Unit)? = null,
) {
    when (state) {
        is MediaDownloadUi.Downloading -> DownloadingControl(
            progress = state.progress,
            onCancel = onCancel.takeIf { enabled },
            modifier = modifier,
        )

        is MediaDownloadUi.Downloaded -> Unit

        else -> {
            val failed = state is MediaDownloadUi.Failed
            MetoGlassIconButton(
                onClick = onDownload,
                modifier = modifier,
                tint = MetoGlassDefaults.chromeTint,
                enabled = enabled,
            ) {
                Icon(
                    painter = painterResource(MetoIcons.Download),
                    contentDescription = stringResource(
                        if (failed) Res.string.chat_media_download_again else Res.string.chat_media_download,
                    ),
                    tint = if (failed) MaterialTheme.colorScheme.error else LocalContentColor.current,
                )
            }
        }
    }
}

/**
 * The ring inside its glass: filling when the size is known, turning without one when it is not.
 *
 * With [onCancel] the ring is also the way out of a download the user no longer wants — the glass
 * answers a tap, and says so to a screen reader, instead of being a surface that ignores it.
 */
@Composable
private fun DownloadingControl(progress: Float?, onCancel: (() -> Unit)?, modifier: Modifier = Modifier) {
    val label = stringResource(
        if (onCancel != null) Res.string.chat_media_cancel_download else Res.string.chat_media_downloading,
    )

    MetoGlassSurface(
        modifier = modifier
            .size(ControlSize)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = onCancel != null,
                role = Role.Button,
                onClick = { onCancel?.invoke() },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = label
                progressBarRangeInfo = progress
                    ?.let { ProgressBarRangeInfo(it, PROGRESS_RANGE) }
                    ?: ProgressBarRangeInfo.Indeterminate
            },
        shape = CircleShape,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val contentColor = LocalContentColor.current
            val trackColor = contentColor.copy(alpha = TRACK_ALPHA)
            if (progress == null) {
                CircularProgressIndicator(
                    color = contentColor,
                    trackColor = trackColor,
                    strokeWidth = RingStroke,
                    modifier = Modifier.size(RingSize),
                )
            } else {
                CircularProgressIndicator(
                    progress = { progress },
                    color = contentColor,
                    trackColor = trackColor,
                    strokeWidth = RingStroke,
                    modifier = Modifier.size(RingSize),
                )
            }
        }
    }
}
