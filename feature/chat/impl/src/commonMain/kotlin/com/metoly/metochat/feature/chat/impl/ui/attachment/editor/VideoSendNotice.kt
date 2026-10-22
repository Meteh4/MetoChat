@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_as_picked
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_as_picked_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_video_too_large_to_send
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** What the editor says about a staged video before it is sent (ADR 0044). */
internal enum class VideoSendState {

    /** The video goes out exactly as picked, and fits: it is not reduced on this device. */
    AsPicked,

    /** The video goes out as picked, but it is larger than one message may carry. */
    AsPickedTooLarge,

    /** The video is reduced when the message is sent, but even then it is too large. */
    TooLarge,
}

/**
 * The line the media editor shows under the video (ADR 0044): which of [VideoSendState]s holds,
 * how large the outgoing video is and the most one file may be.
 */
@Immutable
internal data class VideoSendNotice(
    val state: VideoSendState,
    val sizeBytes: Long,
    val maxBytes: Long,
) {
    /** Something the sender must act on, as opposed to a fact said out loud. */
    val isWarning: Boolean get() = state != VideoSendState.AsPicked
}

/**
 * The notice of [attachment] while the editor shows it, or `null` when there is nothing to say:
 * a photo, or a video that is reduced when it is sent and fits afterwards.
 *
 * Where the device cannot reduce videos at all, the size of the picked file is what is sent — and
 * that is said even when it fits, because "sent as picked" is the fact the sender cannot see
 * anywhere else.
 *
 * Nothing is said while the video is still being read: the only number available then is the
 * picked file's, and a warning raised on it would be withdrawn a second later (ADR 0044 §4).
 */
internal fun videoSendNotice(
    attachment: StagedAttachmentUi,
    preview: VideoPreviewUi?,
    canCompressVideos: Boolean,
): VideoSendNotice? {
    if (attachment.kind != AttachmentKind.Video) return null
    if (canCompressVideos && preview?.isLoading == true) return null
    val maxBytes = MessageLimits.MAX_FILE_BYTES
    val sizeBytes = if (canCompressVideos) {
        attachment.estimatedSentBytes(preview) ?: attachment.file.sizeBytes
    } else {
        attachment.file.sizeBytes
    }
    return when {
        sizeBytes > maxBytes -> VideoSendNotice(
            state = if (canCompressVideos) VideoSendState.TooLarge else VideoSendState.AsPickedTooLarge,
            sizeBytes = sizeBytes,
            maxBytes = maxBytes,
        )
        canCompressVideos -> null
        else -> VideoSendNotice(VideoSendState.AsPicked, sizeBytes, maxBytes)
    }
}

/**
 * The notice as a line of glass over the player: quiet while it is a fact, in the error color with
 * the error glyph while it is a warning. A live region, so a warning reaches a screen reader when
 * it appears (it appears when a trim or the quality button changes the estimate).
 */
@Composable
internal fun VideoSendNoticeLine(notice: VideoSendNotice, modifier: Modifier = Modifier) {
    val size = MediaFormatter.fileSize(notice.sizeBytes)
    val limit = MediaFormatter.fileSize(notice.maxBytes)
    val text = when (notice.state) {
        VideoSendState.AsPicked -> stringResource(Res.string.chat_media_editor_video_as_picked, size)
        VideoSendState.AsPickedTooLarge ->
            stringResource(Res.string.chat_media_editor_video_as_picked_too_large, size, limit)
        VideoSendState.TooLarge -> stringResource(Res.string.chat_media_editor_video_too_large_to_send, size, limit)
    }
    val scheme = MaterialTheme.colorScheme
    val contentColor by animateColorAsState(
        targetValue = if (notice.isWarning) scheme.error else scheme.onSurfaceVariant,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "videoSendNoticeColor",
    )
    MetoGlassSurface(
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        tint = if (notice.isWarning) scheme.errorContainer.copy(alpha = WARNING_TINT_ALPHA) else null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Icon(
                painter = painterResource(if (notice.isWarning) MetoIcons.Error else MetoIcons.Videocam),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(GlyphSize),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
        }
    }
}

private val GlyphSize = 18.dp

/** Enough of the error color to read as a warning, little enough to keep the glass a glass. */
private const val WARNING_TINT_ALPHA = 0.22f
