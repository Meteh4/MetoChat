@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_already_saved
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
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The viewer is always dark, so this is a light black: white icons stay legible over bright photos. */
private val ChromeGlassTint: Color
    @Composable
    @ReadOnlyComposable
    get() = MetoGlassDefaults.chromeTint

/** As tall as the round glass buttons beside it. */
private val SenderPillMinHeight = 48.dp

private val ReplyInputTransformation: InputTransformation = InputTransformation.maxLength(MessageValidator.MAX_LENGTH)

/**
 * Back, who sent the current page and when ("Aynur", "3 October, 16:57"), and the options:
 * save, share, rotate (not for sound) and delete. Reads [page] itself so swiping only recomposes this bar.
 *
 * Floating tinted glass, like iOS: round back and options buttons and a sender pill, all blurring
 * the photo of the nearest backdrop (`LocalMetoBackdropState`).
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
            .statusBarsPadding()
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = ChromeGlassTint) {
            Icon(
                painter = painterResource(MetoIcons.ArrowBack),
                contentDescription = stringResource(Res.string.media_viewer_back),
            )
        }
        // Takes the room between the buttons; the pill itself is only as wide as its text.
        Box(
            modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.sm),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (current != null) {
                SenderPill(
                    sender = if (current.isMine) {
                        stringResource(Res.string.media_viewer_you)
                    } else {
                        current.senderName ?: peerName
                    },
                    sentAt = stringResource(Res.string.media_viewer_sent_at, current.sentDay.asString(), current.sentTime),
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

/** Who sent the page and when, in a tinted glass pill. */
@Composable
private fun SenderPill(sender: String, sentAt: String) {
    MetoGlassSurface(shape = CircleShape, tint = ChromeGlassTint, fullyBlurred = true) {
        Column(
            modifier = Modifier
                .heightIn(min = SenderPillMinHeight)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xs),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = sender,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sentAt,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
        MetoGlassIconButton(onClick = { isOpen = true }, tint = ChromeGlassTint) {
            Icon(
                painter = painterResource(MetoIcons.MoreVert),
                contentDescription = stringResource(Res.string.media_viewer_more),
            )
        }
        MetoDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            val key = page.key
            // A file this device already holds in its gallery is not offered again (ADR 0014).
            if (page.isSavedToDevice) {
                item(Res.string.media_viewer_already_saved, icon = MetoIcons.CheckCircle, enabled = false) {}
            } else {
                item(Res.string.media_viewer_save, icon = MetoIcons.Download, enabled = !isBusy) { onSave(key) }
            }
            if (canShare) {
                item(Res.string.media_viewer_share, icon = MetoIcons.Share, enabled = !isBusy) { onShare(key) }
            }
            // Sound has nothing to turn.
            if (page.content !is MediaContentUi.Audio) {
                item(Res.string.media_viewer_rotate, icon = MetoIcons.RotateRight) { onRotate(key) }
            }
            if (page.canDelete) {
                item(Res.string.media_viewer_delete, icon = MetoIcons.Delete, isDestructive = true) { onDelete(key) }
            }
        }
    }
}

/**
 * The chat's message field and send button, floating above the photo, the navigation bar and the
 * keyboard; tinted glass like the top bar.
 *
 * The way out of the keyboard is a tap on the photo (`rememberTapToDismissKeyboard` in the pager),
 * not a control over the picture, so the field is told to keep its own control off.
 */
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
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.sm),
        verticalAlignment = Alignment.Bottom,
    ) {
        MetoMessageField(
            state = state,
            placeholder = stringResource(Res.string.media_viewer_reply_placeholder),
            inputTransformation = ReplyInputTransformation,
            action = {
                FilledIconButton(
                    onClick = {
                        onSend(state.text.toString())
                        state.clearText()
                    },
                    enabled = hasText,
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Send),
                        contentDescription = stringResource(Res.string.media_viewer_reply_send),
                    )
                }
            },
            glassTint = ChromeGlassTint,
            hideKeyboardButton = false,
            modifier = Modifier.weight(1f),
        )
    }
}
