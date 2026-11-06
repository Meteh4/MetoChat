@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_load_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_title
import com.metoly.metochat.feature.chat.impl.ui.StickerEditorUi
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.TextEntry
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.TextOverlayEntry
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import org.jetbrains.compose.resources.stringResource

/**
 * The sticker editor: a full screen over the chat, in the language of the map screens. The
 * photo on a checkerboard is the backdrop, and everything else is glass floating over it. The
 * top row has the back button, the title and undo/redo. The zoom buttons sit at the right edge
 * above the bottom card, which holds the tool hint, drawing and text controls, the tool row and
 * the button that leads to the save sheet. Back asks before edits are thrown away.
 *
 * The photo is decoded here, once, at the editor's working size. The automatic cutout arrives
 * through [StickerEditorUi.cutout] and is applied as a mask, so it can be undone and refined
 * with the brushes like any other edit.
 */
@Composable
internal fun StickerEditorScreen(
    editor: StickerEditorUi,
    toastState: MetoToastState,
    onAutoCutout: () -> Unit,
    onSave: (packId: String, name: String, pngBytes: ByteArray) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val decoded by rememberDecodedStickerSource(editor.sourceBytes)
    val title = stringResource(Res.string.chat_sticker_editor_title)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .semantics { paneTitle = title },
    ) {
        when (val source = decoded) {
            StickerDecodeState.Loading -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                FloatingTopBar(onBack = onClose) {}
            }
            StickerDecodeState.Failed -> {
                Text(
                    text = stringResource(Res.string.chat_sticker_editor_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = MetoSpacing.xl),
                )
                FloatingTopBar(onBack = onClose) {}
            }
            is StickerDecodeState.Ready -> StickerEditorContent(
                editor = editor,
                source = source,
                toastState = toastState,
                onAutoCutout = onAutoCutout,
                onSave = onSave,
                onClose = onClose,
            )
        }
    }
}

@Composable
private fun StickerEditorContent(
    editor: StickerEditorUi,
    source: StickerDecodeState.Ready,
    toastState: MetoToastState,
    onAutoCutout: () -> Unit,
    onSave: (packId: String, name: String, pngBytes: ByteArray) -> Unit,
    onClose: () -> Unit,
) {
    val state = rememberStickerEditorState(source.bitmap)
    val haptics = rememberMetoHaptics()
    var isSaveSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isDiscardDialogVisible by rememberSaveable { mutableStateOf(false) }
    var textEntry by remember { mutableStateOf<TextEntry?>(null) }
    val requestClose = { if (state.hasEdits) isDiscardDialogVisible = true else onClose() }

    ApplyAutoCutout(cutout = editor.cutout, source = source, state = state, haptics = haptics)
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = textEntry == null && !isSaveSheetOpen && !isDiscardDialogVisible,
        onBackCompleted = requestClose,
    )
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = textEntry != null,
        onBackCompleted = {
            state.selectText(null)
            textEntry = null
        },
    )
    StickerEditorLayout(
        state = state,
        editor = editor,
        // A toast under a modal sheet is hidden, so the sheet hosts it while it is up (never both).
        toastState = toastState.takeUnless { isSaveSheetOpen },
        onAutoCutout = onAutoCutout,
        onContinue = { isSaveSheetOpen = true },
        onBack = requestClose,
        hiddenTextId = textEntry?.id,
        onEditText = { id ->
            state.selectText(id)
            textEntry = TextEntry(id, state.overlays.texts.first { it.id == id }.text)
        },
        onAddText = {
            state.selectText(null)
            textEntry = TextEntry(id = null, initialText = "")
        },
    )
    textEntry?.let { entry ->
        val existing = entry.id?.let { id -> state.overlays.texts.firstOrNull { it.id == id } }
        key(entry.id ?: "new-text") {
            TextOverlayEntry(
                entry = entry,
                color = existing?.color ?: state.textColor,
                style = existing?.style ?: state.textStyle,
                onDone = { text ->
                    if (entry.id == null) {
                        state.selectText(state.addText(text, Offset(0.5f, 0.5f))?.id)
                    } else {
                        state.updateText(entry.id, text)
                        state.selectText(entry.id.takeIf { text.isNotBlank() })
                    }
                    textEntry = null
                },
                onCancel = {
                    state.selectText(null)
                    textEntry = null
                },
            )
        }
    }
    if (isSaveSheetOpen) {
        StickerSaveSheet(
            state = state,
            editor = editor,
            toastState = toastState,
            onSave = { name, pngBytes -> onSave(editor.packId, name, pngBytes) },
            onDismiss = { isSaveSheetOpen = false },
        )
    }
    if (isDiscardDialogVisible) {
        DiscardStickerDialog(
            onKeepEditing = { isDiscardDialogVisible = false },
            onDiscard = {
                isDiscardDialogVisible = false
                haptics.discarded()
                onClose()
            },
        )
    }
}

/** The canvas as the backdrop, the glass chrome over it; the canvas keeps clear of the chrome. */
@Composable
private fun StickerEditorLayout(
    state: StickerEditorState,
    editor: StickerEditorUi,
    toastState: MetoToastState?,
    onAutoCutout: () -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit,
    hiddenTextId: String?,
    onEditText: (id: String) -> Unit,
    onAddText: () -> Unit,
) {
    val haptics = rememberMetoHaptics()
    val backdrop = rememberMetoBackdropState()
    val density = LocalDensity.current
    var topHeightPx by remember { mutableIntStateOf(0) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val cardHeight = with(density) { cardHeightPx.toDp() }
    val locked = editor.isSaving || editor.isCuttingOut

    Box(modifier = Modifier.fillMaxSize()) {
        // The canvas is the backdrop of all the glass over it, so the glass is a sibling, never a child.
        StickerEditorBackdrop(
            state = state,
            backdrop = backdrop,
            enabled = !locked,
            topInset = with(density) { topHeightPx.toDp() },
            bottomInset = cardHeight,
            onStrokeCommitted = { haptics.selectionChanged() },
            hiddenTextId = hiddenTextId,
            onEditText = onEditText,
        )
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            StickerEditorTopBar(
                state = state,
                enabled = !locked,
                onBack = onBack,
                modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topHeightPx = it.height },
            )
            Column(modifier = Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.End) {
                ZoomControls(
                    state = state,
                    enabled = !locked,
                    modifier = Modifier.padding(end = MetoSpacing.md, bottom = MetoSpacing.md),
                )
                StickerEditorCard(
                    state = state,
                    editor = editor,
                    onAutoCutout = onAutoCutout,
                    onContinue = onContinue,
                    onAddText = onAddText,
                    modifier = Modifier.onSizeChanged { cardHeightPx = it.height },
                )
            }
            if (toastState != null) {
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = cardHeight + MetoSpacing.lg),
                )
            }
        }
    }
}

/** The checkerboard edge to edge, recorded as the backdrop, with the canvas kept clear of the chrome. */
@Composable
private fun StickerEditorBackdrop(
    state: StickerEditorState,
    backdrop: MetoBackdropState,
    enabled: Boolean,
    topInset: Dp,
    bottomInset: Dp,
    onStrokeCommitted: () -> Unit,
    hiddenTextId: String?,
    onEditText: (id: String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val checkerLight = colors.surfaceContainerLow
    val checkerDark = colors.surfaceContainerHigh
    Box(
        modifier = Modifier
            .fillMaxSize()
            .metoBackdropSource(backdrop)
            .drawBehind { drawCheckerboard(checkerLight, checkerDark) },
    ) {
        StickerEditorCanvas(
            state = state,
            enabled = enabled,
            onStrokeCommitted = onStrokeCommitted,
            hiddenTextId = hiddenTextId,
            onEditText = onEditText,
            modifier = Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset),
        )
    }
}
