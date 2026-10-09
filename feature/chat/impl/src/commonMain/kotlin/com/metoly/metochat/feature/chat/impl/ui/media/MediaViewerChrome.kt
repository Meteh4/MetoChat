package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_back
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_delete
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_more
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_reply_placeholder
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_reply_send
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_rotate
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_save
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_sent_at
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_share
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_you
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Darkens the photo behind the chrome just enough for white text, like other viewers. */
private const val SCRIM_ALPHA = 0.6f

private val ReplyInputTransformation: InputTransformation = InputTransformation.maxLength(MessageValidator.MAX_LENGTH)

/**
 * Back, who sent the current page and when ("Aynur", "3 October, 16:57"), and the options:
 * save, share, rotate (not for sound) and delete. Reads [page] itself so swiping only recomposes this bar.
 */
@Composable
internal fun MediaViewerTopBar(
    page: () -> MediaPageUi?,
    peerName: String,
    busyKeys: ImmutableList<String>,
    canShare: Boolean,
    onBack: () -> Unit,
    onSave: (key: String) -> Unit,
    onShare: (key: String) -> Unit,
    onRotate: (key: String) -> Unit,
    onDelete: (key: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = page()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = SCRIM_ALPHA), Color.Transparent)))
            .statusBarsPadding()
            .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painter = painterResource(MetoIcons.ArrowBack),
                contentDescription = stringResource(Res.string.media_viewer_back),
                tint = Color.White,
            )
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.xs)) {
            if (current != null) {
                Text(
                    text = if (current.isMine) stringResource(Res.string.media_viewer_you) else peerName,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(Res.string.media_viewer_sent_at, current.sentDay.asString(), current.sentTime),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                )
            }
        }
        if (current != null) {
            MediaOptionsMenu(
                page = current,
                isBusy = current.key in busyKeys,
                canShare = canShare,
                onSave = onSave,
                onShare = onShare,
                onRotate = onRotate,
                onDelete = onDelete,
            )
        }
    }
}

@Composable
private fun MediaOptionsMenu(
    page: MediaPageUi,
    isBusy: Boolean,
    canShare: Boolean,
    onSave: (key: String) -> Unit,
    onShare: (key: String) -> Unit,
    onRotate: (key: String) -> Unit,
    onDelete: (key: String) -> Unit,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }) {
            Icon(
                painter = painterResource(MetoIcons.MoreVert),
                contentDescription = stringResource(Res.string.media_viewer_more),
                tint = Color.White,
            )
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            val choose: (onClick: (String) -> Unit) -> Unit = { onClick ->
                isOpen = false
                onClick(page.key)
            }
            MenuItem(MetoIcons.Download, Res.string.media_viewer_save, enabled = !isBusy) { choose(onSave) }
            if (canShare) {
                MenuItem(MetoIcons.Share, Res.string.media_viewer_share, enabled = !isBusy) { choose(onShare) }
            }
            // Sound has nothing to turn.
            if (page.content !is MediaContentUi.Audio) {
                MenuItem(MetoIcons.RotateRight, Res.string.media_viewer_rotate) { choose(onRotate) }
            }
            if (page.canDelete) {
                MenuItem(MetoIcons.Delete, Res.string.media_viewer_delete, isDestructive = true) { choose(onDelete) }
            }
        }
    }
}

@Composable
private fun MenuItem(
    icon: DrawableResource,
    label: StringResource,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem(
        text = { Text(stringResource(label), color = if (isDestructive) color else Color.Unspecified) },
        leadingIcon = {
            Icon(painter = painterResource(icon), contentDescription = null, tint = if (isDestructive) color else Color.Unspecified)
        },
        enabled = enabled,
        onClick = onClick,
    )
}

/** The chat's message field and send button, floating above the photo, the navigation bar and the keyboard. */
@Composable
internal fun MediaReplyBar(
    state: TextFieldState,
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotBlank() } }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = SCRIM_ALPHA))))
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.sm),
        verticalAlignment = Alignment.Bottom,
    ) {
        MetoMessageField(
            state = state,
            placeholder = stringResource(Res.string.media_viewer_reply_placeholder),
            inputTransformation = ReplyInputTransformation,
            modifier = Modifier.weight(1f),
        )
        FilledIconButton(
            onClick = {
                onSend(state.text.toString())
                state.clearText()
            },
            enabled = hasText,
            // Centers the button on the single-line field while the field grows upwards.
            modifier = Modifier.padding(start = MetoSpacing.sm, bottom = MetoSpacing.sm),
        ) {
            Icon(
                painter = painterResource(MetoIcons.Send),
                contentDescription = stringResource(Res.string.media_viewer_reply_send),
            )
        }
    }
}
