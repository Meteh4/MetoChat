package com.metoly.metochat.core.designsystem.decoration

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A star ("cookie") [Shape] with softly rounded tips and valleys, drawn with a pure Compose
 * [Path] so it renders identically on every platform.
 *
 * @param points Number of outer tips (>= 3).
 * @param innerRadiusRatio Valley radius as a fraction of the outer radius, in (0, 1).
 * @param rounding How far along each edge (0..0.5) a corner starts curving; 0 gives sharp corners.
 */
@Immutable
public class RoundedStarShape(
    private val points: Int = 12,
    private val innerRadiusRatio: Float = 0.8f,
    private val rounding: Float = 0.45f,
) : Shape {

    init {
        require(points >= MIN_POINTS) { "points must be >= $MIN_POINTS" }
        require(innerRadiusRatio > 0f && innerRadiusRatio < 1f) { "innerRadiusRatio must be in (0, 1)" }
        require(rounding in 0f..MAX_ROUNDING) { "rounding must be in [0, $MAX_ROUNDING]" }
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(starPath(size))

    private fun starPath(size: Size): Path {
        val center = Offset(size.width / 2f, size.height / 2f)
        val outerRadius = min(size.width, size.height) / 2f
        val innerRadius = outerRadius * innerRadiusRatio
        val vertexCount = points * 2
        // Start at 12 o'clock so the shape looks balanced before any rotation is applied.
        val vertices = List(vertexCount) { index ->
            val angle = -PI / 2 + index * PI / points
            val radius = if (index % 2 == 0) outerRadius else innerRadius
            Offset(
                x = center.x + (radius * cos(angle)).toFloat(),
                y = center.y + (radius * sin(angle)).toFloat(),
            )
        }

        return Path().apply {
            vertices.forEachIndexed { index, vertex ->
                val previous = vertices[(index - 1 + vertexCount) % vertexCount]
                val next = vertices[(index + 1) % vertexCount]
                val curveStart = lerp(vertex, previous, rounding)
                val curveEnd = lerp(vertex, next, rounding)
                if (index == 0) moveTo(curveStart.x, curveStart.y) else lineTo(curveStart.x, curveStart.y)
                quadraticTo(vertex.x, vertex.y, curveEnd.x, curveEnd.y)
            }
            close()
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RoundedStarShape) return false
        return points == other.points &&
            innerRadiusRatio == other.innerRadiusRatio &&
            rounding == other.rounding
    }

    override fun hashCode(): Int {
        var result = points
        result = 31 * result + innerRadiusRatio.hashCode()
        result = 31 * result + rounding.hashCode()
        return result
    }

    private companion object {
        const val MIN_POINTS = 3
        const val MAX_ROUNDING = 0.5f
    }
}
