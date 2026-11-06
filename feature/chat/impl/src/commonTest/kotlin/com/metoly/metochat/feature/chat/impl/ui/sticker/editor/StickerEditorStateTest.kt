@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.ui.geometry.Offset
import com.metoly.metochat.feature.chat.impl.ui.model.DrawToolUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class StickerEditorStateTest {

    @Test
    fun selectedTextCanBeRestyledAndRepositionedWithUndo() {
        val state = StickerEditorState(KiteBitmap(20, 20, IntArray(400) { 0xFFFFFFFF.toInt() }))
        val text = assertNotNull(state.addText("hello", Offset(0.5f, 0.5f)))
        val green = 0xFF00FF00.toInt()

        state.chooseTextColor(green)
        state.chooseTextStyle(TextStyleUi.Pill)
        state.moveText(text.id, Offset(0.7f, 0.4f))

        assertEquals(green, state.selectedText?.color)
        assertEquals(TextStyleUi.Pill, state.selectedText?.style)
        assertEquals(0.7f, state.selectedText?.x)
        assertEquals(0.4f, state.selectedText?.y)

        state.undo()
        assertEquals(0.5f, state.overlays.texts.single().x)
        assertEquals(0.5f, state.overlays.texts.single().y)
        state.undo()
        assertEquals(TextStyleUi.Plain, state.overlays.texts.single().style)
        state.undo()
        assertEquals(0xFFFFFFFF.toInt(), state.overlays.texts.single().color)
    }

    @Test
    fun drawingAndTextAreUndoableAndRedoableWithTheStickerDocument() {
        val state = StickerEditorState(KiteBitmap(20, 20, IntArray(400) { 0xFFFFFFFF.toInt() }))
        state.drawTool = DrawToolUi.Pen
        state.addStroke(listOf(Offset(3f, 4f), Offset(8f, 9f)), width = 0.1f)
        val text = assertNotNull(state.addText("hello", Offset(0.5f, 0.5f)))

        assertEquals(1, state.overlays.strokes.size)
        assertEquals("hello", state.overlays.texts.single().text)
        assertTrue(state.hasEdits)

        state.undo()
        assertTrue(state.overlays.texts.isEmpty())
        state.undo()
        assertTrue(state.overlays.strokes.isEmpty())
        assertTrue(!state.hasEdits)

        state.redo()
        assertEquals(1, state.overlays.strokes.size)
        state.redo()
        assertEquals(text.id, state.overlays.texts.single().id)
        assertEquals("hello", state.overlays.texts.single().text)
    }
}
