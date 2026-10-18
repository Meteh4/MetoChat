@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_load_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_render_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_title
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The photo editor of the media editor (ADR 0024): one staged photo over a black backdrop with
 * the glass chrome of the sticker editor. Cancel, title and history sit at the top, and the tool
 * card sits at the bottom. Edits are kept as [ImageEditsUi] and rendered into a new file on Done;
 * a photo whose edits are all undone goes back to its original through [onClear]. Back asks before
 * changes are thrown away.
 */
@Composable
internal fun ImageEditScreen(
    attachment: StagedAttachmentUi,
    initialTool: ImageEditTool,
    toastState: MetoToastState,
    onApply: (edits: ImageEditsUi, rendered: LocalFile) -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalPlatformContext.current
    val request = remember(attachment.source.uri) {
        ImageRequest.Builder(context)
            .data(MediaSource.Local(attachment.source.uri))
            .size(MessageLimits.MAX_IMAGE_DIMENSION)
            .build()
    }
    val painter = rememberAsyncImagePainter(request)
    val painterState by painter.state.collectAsStateWithLifecycle()
    val title = stringResource(Res.string.chat_media_editor_title)
    Box(modifier = modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = title }) {
        when (val loaded = painterState) {
            is AsyncImagePainter.State.Success -> ImageEditContent(
                attachment = attachment,
                painter = loaded.painter,
                initialTool = initialTool,
                toastState = toastState,
                onApply = onApply,
                onClear = onClear,
                onCancel = onCancel,
            )
            is AsyncImagePainter.State.Error -> {
                Text(
                    text = stringResource(Res.string.chat_media_editor_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = MetoSpacing.xl),
                )
                FloatingTopBar(onBack = onCancel) {}
            }
            else -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                FloatingTopBar(onBack = onCancel) {}
            }
        }
    }
}

@Composable
private fun ImageEditContent(
    attachment: StagedAttachmentUi,
    painter: Painter,
    initialTool: ImageEditTool,
    toastState: MetoToastState,
    onApply: (edits: ImageEditsUi, rendered: LocalFile) -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
) {
    val intrinsic = painter.intrinsicSize
    val source = IntSize(intrinsic.width.roundToInt().coerceAtLeast(1), intrinsic.height.roundToInt().coerceAtLeast(1))
    val state = rememberImageEditState(attachment.key, attachment.edits ?: ImageEditsUi(), source, initialTool)
    val haptics = rememberMetoHaptics()
    var isRendering by remember { mutableStateOf(false) }
    var isDiscardDialogVisible by rememberSaveable { mutableStateOf(false) }
    var textEntry by remember { mutableStateOf<TextEntry?>(null) }
    val requestCancel = { if (state.hasChanges) isDiscardDialogVisible = true else onCancel() }
    val render = rememberRenderAction(attachment.source, toastState, onApply) { isRendering = it }

    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = !isDiscardDialogVisible && textEntry == null,
        onBackCompleted = requestCancel,
    )
    ImageEditLayout(
        state = state,
        painter = painter,
        toastState = toastState,
        enabled = !isRendering,
        isRendering = isRendering,
        hiddenTextId = textEntry?.id,
        onEditText = { id -> textEntry = TextEntry(id, state.edits.texts.first { it.id == id }.text) },
        onAddText = { textEntry = TextEntry(id = null, initialText = "") },
        onDone = { if (state.edits.isIdentity) onClear() else if (!isRendering) render(state.edits) },
        onCancel = requestCancel,
    )
    textEntry?.let { entry -> TextEntryHost(entry = entry, state = state, onDismiss = { textEntry = null }) }
    if (isDiscardDialogVisible) {
        DiscardImageEditsDialog(
            onKeepEditing = { isDiscardDialogVisible = false },
            onDiscard = {
                isDiscardDialogVisible = false
                haptics.discarded()
                onCancel()
            },
        )
    }
}

/**
 * Done for a photo that has edits: renders them into a new file off the main thread, then hands
 * both to [onApply]. A failure is told in a toast and the editor stays open with the edits.
 */
@Composable
private fun rememberRenderAction(
    source: LocalFile,
    toastState: MetoToastState,
    onApply: (edits: ImageEditsUi, rendered: LocalFile) -> Unit,
    onRendering: (Boolean) -> Unit,
): (ImageEditsUi) -> Unit {
    val context = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer()
    val renderFailed = stringResource(Res.string.chat_media_editor_render_failed)
    return { edits ->
        scope.launch {
            onRendering(true)
            val rendered = renderEditedPhoto(context, source, edits, textMeasurer)
            onRendering(false)
            if (rendered != null) onApply(edits, rendered) else toastState.show(renderFailed, MetoToastKind.Error)
        }
    }
}

/** The text entry for a new text or [entry]'s existing one, in that text's color and style. */
@Composable
private fun TextEntryHost(entry: TextEntry, state: ImageEditState, onDismiss: () -> Unit) {
    val haptics = rememberMetoHaptics()
    val editing = entry.id?.let { id -> state.edits.texts.firstOrNull { it.id == id } }
    TextOverlayEntry(
        entry = entry,
        color = editing?.color ?: state.textColor,
        style = editing?.style ?: state.textStyle,
        onDone = { text ->
            onDismiss()
            state.commitText(entry.id, text)
            haptics.selectionChanged()
        },
        onCancel = onDismiss,
    )
}

/** A typed text lands on the photo: a new one in the middle, an edited one where it was; empty removes it. */
private fun ImageEditState.commitText(id: String?, text: String) {
    when {
        text.isEmpty() -> id?.let(::removeText)
        id == null -> addText(text)
        else -> updateText(id) { it.copy(text = text) }
    }
}

/** The canvas as the backdrop, the glass chrome over it; the canvas keeps clear of the chrome. */
@Composable
private fun ImageEditLayout(
    state: ImageEditState,
    painter: Painter,
    toastState: MetoToastState,
    enabled: Boolean,
    isRendering: Boolean,
    hiddenTextId: String?,
    onEditText: (id: String) -> Unit,
    onAddText: () -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val haptics = rememberMetoHaptics()
    val backdrop = rememberMetoBackdropState()
    val density = LocalDensity.current
    var topHeightPx by remember { mutableIntStateOf(0) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val cardHeight = with(density) { cardHeightPx.toDp() }
    Box(modifier = Modifier.fillMaxSize()) {
        // The canvas is the backdrop of all the glass over it, so the glass is a sibling, never a child.
        Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
            ImageEditCanvas(
                state = state,
                painter = painter,
                enabled = enabled,
                hiddenTextId = hiddenTextId,
                onEditText = onEditText,
                onCommitted = { haptics.selectionChanged() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = with(density) { topHeightPx.toDp() }, bottom = cardHeight),
            )
        }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            ImageEditTopBar(
                state = state,
                enabled = enabled,
                onCancel = onCancel,
                modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topHeightPx = it.height },
            )
            Column(modifier = Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.End) {
                if (state.viewport.zoom != 1f) {
                    FitToScreenButton(
                        onClick = state::fitToCanvas,
                        modifier = Modifier.padding(end = MetoSpacing.md, bottom = MetoSpacing.md),
                    )
                }
                ImageEditCard(
                    state = state,
                    enabled = enabled,
                    isRendering = isRendering,
                    onAddText = onAddText,
                    onDone = onDone,
                    modifier = Modifier.onSizeChanged { cardHeightPx = it.height },
                )
            }
            MetoToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = cardHeight + MetoSpacing.lg),
            )
        }
    }
}
