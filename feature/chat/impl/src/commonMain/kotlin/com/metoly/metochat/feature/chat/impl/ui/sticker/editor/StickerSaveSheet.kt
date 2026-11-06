@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_name
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_name_counter
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_preview
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save_title
import com.metoly.metochat.feature.chat.impl.ui.StickerEditorUi
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSheetHeader
import com.metoly.metochat.feature.chat.impl.ui.sticker.encodeEditedStickerWithOverlaysPng
import com.metoly.metochat.feature.chat.impl.ui.sticker.renderEditedStickerWithOverlays
import com.metoly.metochat.feature.chat.impl.ui.sticker.toComposeImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The last step: the finished sticker as it will be saved, the white outline switch, the name
 * and the save button — a glass sheet in the house style over the editor. The preview is
 * rendered by the same code that saves, so what is shown is what is kept.
 *
 * @param toastState the editor's toast state, hosted here while the sheet is up because a toast
 *   under a modal sheet is hidden; the editor stops hosting it meanwhile.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StickerSaveSheet(
    state: StickerEditorState,
    editor: StickerEditorUi,
    toastState: MetoToastState,
    onSave: (name: String, pngBytes: ByteArray) -> Unit,
    onDismiss: () -> Unit,
) {
    val nameState = rememberTextFieldState(editor.name.take(MAX_STICKER_NAME_LENGTH))
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    var isEncoding by remember { mutableStateOf(false) }
    val textMeasurer = rememberTextMeasurer()
    val locked = editor.isSaving || isEncoding
    val canSave = !locked && nameState.text.isNotBlank()
    val preview by rememberStickerPreview(state, textMeasurer)
    val save = {
        if (canSave) {
            dismissKeyboard()
            isEncoding = true
            scope.launch {
                val bytes = encodeOrNull(state, textMeasurer)
                isEncoding = false
                if (bytes == null) {
                    toastState.show(getString(Res.string.chat_sticker_editor_save_failed), MetoToastKind.Error)
                } else {
                    onSave(nameState.text.toString().trim(), bytes)
                }
            }
        }
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!locked) onDismiss() },
        sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            SaveSheetForm(
                state = state,
                nameState = nameState,
                preview = preview,
                locked = locked,
                canSave = canSave,
                onSave = save,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            MetoToastHost(
                state = toastState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(MetoSpacing.lg),
            )
        }
    }
}

@Composable
private fun SaveSheetForm(
    state: StickerEditorState,
    nameState: TextFieldState,
    preview: ImageBitmap?,
    locked: Boolean,
    canSave: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(max = MetoSpacing.formMaxWidth)
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MetoSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        ChatSheetHeader(
            title = stringResource(Res.string.chat_sticker_editor_save_title),
            subtitle = stringResource(Res.string.chat_sticker_editor_save_subtitle),
        )
        StickerPreviewTile(preview = preview, modifier = Modifier.align(Alignment.CenterHorizontally))
        OutlineSwitchRow(state = state, enabled = !locked)
        MetoTextField(
            state = nameState,
            label = stringResource(Res.string.chat_sticker_editor_name),
            enabled = !locked,
            supportingText = stringResource(
                Res.string.chat_sticker_editor_name_counter,
                nameState.text.length,
                MAX_STICKER_NAME_LENGTH,
            ),
            leadingIcon = MetoIcons.Mood,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { onSave() },
            inputTransformation = NameInputTransformation,
        )
        MetoPrimaryButton(
            text = stringResource(Res.string.chat_sticker_editor_save),
            onClick = onSave,
            enabled = canSave,
            loading = locked,
            modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.lg),
        )
    }
}

/** The finished sticker at chat size on a checkerboard, so transparency is seen for what it is. */
@Composable
private fun StickerPreviewTile(preview: ImageBitmap?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val light = colors.surfaceContainerLow
    val dark = colors.surfaceContainerHigh
    val description = stringResource(Res.string.chat_sticker_editor_preview)
    Box(
        modifier = modifier
            .padding(vertical = MetoSpacing.sm)
            .size(PreviewTileSize)
            .clip(MaterialTheme.shapes.large)
            .drawBehind { drawCheckerboard(light, dark) },
        contentAlignment = Alignment.Center,
    ) {
        if (preview == null) {
            CircularProgressIndicator()
        } else {
            Image(
                bitmap = preview,
                contentDescription = description,
                modifier = Modifier.size(MetoSpacing.messageStickerSize),
            )
        }
    }
}

/** Renders the sticker as it will be saved whenever an edit or the outline changes. */
@Composable
private fun rememberStickerPreview(
    state: StickerEditorState,
    textMeasurer: TextMeasurer,
) = produceState<ImageBitmap?>(
    initialValue = null,
    state.crop,
    state.mask,
    state.orientation,
    state.outline,
    state.overlays,
) {
    value = withContext(Dispatchers.Default) {
        try {
            renderEditedStickerWithOverlays(
                state.source,
                state.crop,
                state.mask,
                state.orientation,
                state.outline,
                state.overlays,
                textMeasurer,
            ).toComposeImageBitmap()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }
}

private suspend fun encodeOrNull(
    state: StickerEditorState,
    textMeasurer: TextMeasurer,
): ByteArray? = withContext(Dispatchers.Default) {
    try {
        encodeEditedStickerWithOverlaysPng(
            state.source,
            state.crop,
            state.mask,
            state.orientation,
            state.outline,
            state.overlays,
            textMeasurer,
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
}

private val PreviewTileSize = 200.dp
private const val MAX_STICKER_NAME_LENGTH = 96
private val NameInputTransformation: InputTransformation = InputTransformation.maxLength(MAX_STICKER_NAME_LENGTH)
