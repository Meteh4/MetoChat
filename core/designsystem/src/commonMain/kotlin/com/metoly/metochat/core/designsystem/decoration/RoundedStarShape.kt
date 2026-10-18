@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.decoration

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * The MetoChat brand "rounded star": an eight-lobed cookie shape defined by SVG path data and
 * scaled to fill the requested size.
 *
 * Uses the multiplatform Compose [PathParser] (not Android's `PathParser`/`android.graphics.Matrix`),
 * so it works in `commonMain` on every target. The path is parsed once and normalised to the
 * origin; each outline only copies and scales it.
 */
@Immutable
public object RoundedStarShape : Shape {

    private val normalizedPath: Path by lazy {
        val parsed = PathParser().parsePathString(PATH_DATA).toPath()
        val bounds = parsed.getBounds()
        parsed.apply { translate(Offset(-bounds.left, -bounds.top)) }
    }

    private val pathSize: Size by lazy { normalizedPath.getBounds().size }

    @Suppress("unused") // Shape contract requires layoutDirection and density.
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val scale = Matrix().apply {
            scale(x = size.width / pathSize.width, y = size.height / pathSize.height)
        }
        val path = Path().apply {
            addPath(normalizedPath)
            transform(scale)
        }
        return Outline.Generic(path)
    }

    private const val PATH_DATA =
        "M128.56,16.37C151.23,-5.14 186.77,-5.14 209.44,16.37V16.37C219.97,26.36 233.82,32.1 " +
            "248.33,32.48V32.48C279.57,33.3 304.7,58.43 305.52,89.67V89.67C305.9,104.18 311.64,118.03 " +
            "321.63,128.56V128.56C343.14,151.23 343.14,186.77 321.63,209.44V209.44C311.64,219.97 " +
            "305.9,233.82 305.52,248.33V248.33C304.7,279.57 279.57,304.7 248.33,305.52V305.52" +
            "C233.82,305.9 219.97,311.64 209.44,321.63V321.63C186.77,343.14 151.23,343.14 " +
            "128.56,321.63V321.63C118.03,311.64 104.18,305.9 89.67,305.52V305.52C58.43,304.7 " +
            "33.3,279.57 32.48,248.33V248.33C32.1,233.82 26.36,219.97 16.37,209.44V209.44" +
            "C-5.14,186.77 -5.14,151.23 16.37,128.56V128.56C26.36,118.03 32.1,104.18 32.48,89.67" +
            "V89.67C33.3,58.43 58.43,33.3 89.67,32.48V32.48C104.18,32.1 118.03,26.36 128.56,16.37" +
            "V16.37Z"
}
