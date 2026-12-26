@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * What the user did to a staged photo in the media editor (ADR 0024). Everything is kept in the
 * photo's own frame, normalized to the picked photo as it was decoded (`0..1` on both axes). The
 * same edits therefore draw the same on a thumbnail, the editor's canvas and the rendered copy,
 * and turning the photo never has to rewrite them.
 *
 * @property quarterTurns clockwise quarter turns, then a horizontal mirror when [mirrored]
 *   (the sticker editor's orientation rules).
 * @property crop the part that is kept, in the photo's frame.
 * @property strokes drawn lines, oldest first.
 * @property texts placed texts, oldest first; the last one is drawn on top.
 */
@Immutable
@Serializable
internal data class ImageEditsUi(
    val quarterTurns: Int = 0,
    val mirrored: Boolean = false,
    val crop: EditRectUi = EditRectUi.Full,
    val strokes: ImmutableList<StrokeUi> = persistentListOf(),
    val texts: ImmutableList<TextOverlayUi> = persistentListOf(),
) {
    /** Nothing was changed: the picked photo is sent as it is. */
    val isIdentity: Boolean
        get() = quarterTurns == 0 && !mirrored && crop.isFull && strokes.isEmpty() && texts.isEmpty()

    /** Whether the photo is shown sideways (its width and height swap). */
    val swapsAxes: Boolean get() = quarterTurns % 2 == 1
}

/** A rectangle normalized to the photo's frame, `0..1` on both axes. */
@Immutable
@Serializable
internal data class EditRectUi(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f

    companion object {
        val Full: EditRectUi = EditRectUi()
    }
}

/** The two brushes; the eraser is not a brush, it removes strokes. */
@Serializable
internal enum class DrawToolUi {
    /** An opaque line. */
    Pen,

    /** A wide, translucent line, like a highlighter. */
    Marker,
}

/** How a placed text is drawn. */
@Serializable
internal enum class TextStyleUi {
    Plain,

    /** On a rounded strip of the contrasting color, like a caption. */
    Pill,

    /** With a thin contrasting outline, so it reads on any photo. */
    Outline,
}

/**
 * One drawn line.
 *
 * @property color ARGB.
 * @property width the line's width as a fraction of the photo's shorter side.
 * @property points `x0, y0, x1, y1, …` in the photo's frame.
 */
@Immutable
@Serializable
internal class StrokeUi(
    val tool: DrawToolUi,
    val color: Int,
    val width: Float,
    val points: FloatArray,
) {
    override fun equals(other: Any?): Boolean = other is StrokeUi &&
        other.tool == tool && other.color == color && other.width == width && other.points.contentEquals(points)

    override fun hashCode(): Int {
        var result = tool.hashCode()
        result = 31 * result + color
        result = 31 * result + width.hashCode()
        result = 31 * result + points.contentHashCode()
        return result
    }
}

/**
 * One placed text.
 *
 * @property color ARGB.
 * @property x the center, in the photo's frame.
 * @property y the center, in the photo's frame.
 * @property scale the font size as a fraction of the photo's shorter side.
 * @property rotation clockwise degrees in the photo's frame (before the photo's own turns).
 */
@Immutable
@Serializable
internal data class TextOverlayUi(
    val id: String,
    val text: String,
    val color: Int,
    val style: TextStyleUi,
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotation: Float,
)
