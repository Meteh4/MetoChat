@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntRect
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionAnimationUi
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A deleted bubble does not fade — it **pops** (R-MOT-7).
 *
 * The row leaves the list, and this layer paints what the row was for the next few hundred
 * milliseconds: the bubble lights up, and comes apart into the pieces of its own shell — round
 * pebbles that spin away, fall and dissolve, a shockwave ring, a fine spray of droplets and dust.
 * Everything is deterministic in the message key, so the same deletion always comes apart the same
 * way, and every pose is pure math over one animated progress, read in the draw phase (R-MOT-4).
 *
 * The pieces are not a decoration drawn *near* the bubble: the shards tile the bubble's own rounded
 * rectangle exactly, so at the instant of the pop the layer is pixel-for-pixel the bubble that just
 * disappeared, and the burst is the bubble breaking rather than a firework beside it.
 */

/** One piece of the bubble's shell: a polygon that flies, spins, shrinks and dissolves. */
internal data class BurstShard(
    /** The piece at rest, in root coordinates, before the burst moves it. */
    val points: List<Offset>,
    /** The piece's own centre: it spins around this point, never around the bubble's. */
    val pivot: Offset,
    /** Where the piece is thrown, relative to where it starts: the shell opens outwards. */
    val travelX: Float,
    val travelY: Float,
    /** Radians the piece turns through during the burst (signed: pieces tumble both ways). */
    val spin: Float,
    /** Pixels per second². The pieces of a shell fall like anything else that is dropped. */
    val gravity: Float,
    /** How fast the piece slows down (1/s): the throw is spent quickly and the fall takes over. */
    val drag: Float,
    /** Fraction of the burst this piece waits out (0..0.12), so the bubble comes apart in waves. */
    val delay: Float,
    /** −1 (shaded, bottom right) .. 1 (lit, top left): the bubble's own light, kept on the shards. */
    val tint: Float,
    /**
     * The edges of the piece that were the bubble's own outline, as polylines: they keep a fine
     * bright edge, so the shards read as pieces of glass rather than as flat blobs. A break inside
     * the bubble gets no edge — only the surface that used to be there.
     */
    val rims: List<List<Offset>>,
    /**
     * What rounding the piece's cut corners took away: the little triangles between a corner and the
     * arc that replaced it. They are drawn while the piece is still part of the bubble and fade as it
     * comes loose, so the first frame of the burst is the bubble exactly and a loose piece is round.
     */
    val corners: List<List<Offset>>,
) {
    /**
     * The piece's outline. Built once, on its first frame: a burst moves and turns the canvas over
     * this path instead of rebuilding a polygon for every piece on every frame (R-PERF-5).
     */
    internal val path: Path by lazy { points.toPath(closed = true) }

    /** The corners the outline lost, as one path of their own. */
    internal val cornerPath: Path? by lazy {
        if (corners.isEmpty()) {
            null
        } else {
            Path().apply { corners.forEach { addPath(it.toPath(closed = true), Offset.Zero) } }
        }
    }

    /** The bubble's edge on this piece. */
    internal val rimPath: Path? by lazy {
        if (rims.isEmpty()) null else Path().apply { rims.forEach { addPath(it.toPath(closed = false), Offset.Zero) } }
    }
}

private fun List<Offset>.toPath(closed: Boolean): Path = Path().apply {
    forEachIndexed { index, point ->
        if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
    }
    if (closed) close()
}

/** A round droplet thrown out of the bubble. */
internal data class BurstDrop(
    val originX: Float,
    val originY: Float,
    val travelX: Float,
    val travelY: Float,
    val radius: Float,
    val delay: Float,
    val gravity: Float,
    val drag: Float,
)

/** A speck of dust the pop leaves behind. */
internal data class BurstSpeck(
    val originX: Float,
    val originY: Float,
    val travelX: Float,
    val travelY: Float,
    val radius: Float,
    val delay: Float,
)

/** A shard's pose at one moment of the burst: where it is, how far it turned and how big it is. */
internal class BurstShardPose(
    val translateX: Float,
    val translateY: Float,
    /** Radians the piece has turned through so far. */
    val rotation: Float,
    val scale: Float,
    val alpha: Float,
    val tint: Float,
    /** 0 while the piece is still part of the bubble, 1 when it is fully loose. */
    val loose: Float,
    /** 1 while the piece still has the bubble's corners, 0 once it is round. */
    val corners: Float,
    /** How much light the bubble is giving off at this moment: the flash, on the piece's own face. */
    val flash: Float,
)

/** A droplet's pose at one moment of the burst. */
internal class BurstDropPose(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/** A speck's pose at one moment of the burst. */
internal class BurstSpeckPose(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/**
 * The light across the bubble's face as it gives way. It is painted on the pieces, because they are
 * the only surface the layer draws: they still carry the bubble's own corners until they move, so
 * the bubble is whole until they part, and a copy of it drawn behind them would only show as a halo
 * around the gaps.
 */
internal class BurstFlashPose(val flash: Float)

/** The ring the pop throws off as it expands and fades. */
internal class BurstShockwavePose(val expansion: Float, val alpha: Float)

/**
 * Where something thrown out of the bubble has got to [seconds] after it was let go: its travel is
 * spent by [drag], and gravity keeps pulling it down for the whole flight. One model for every
 * piece of the burst, so the shards and the droplets fall together.
 */
private class BurstThrow(val x: Float, val y: Float)

private fun throwPose(seconds: Float, travelX: Float, travelY: Float, gravity: Float, drag: Float): BurstThrow {
    // 1 − e^(−drag·s): how much of the throw is covered, out of the distance it would reach if
    // nothing slowed it down.
    val spent = 1f - exp(-drag * seconds)
    // ∫ (s − τ) e^(−drag·τ) dτ over 0..s: how much gravity has had to act, at the same decay.
    val fallen = (seconds - spent / drag) / drag
    return BurstThrow(travelX * spent, travelY * spent + gravity * fallen)
}

/**
 * How much of the bubble's cut corners a piece still carries: all of them while it has not moved,
 * none once it is [CORNER_RELEASE_PX] away or the release window has closed.
 */
private fun cornerRelease(progress: Float, moved: Float): Float {
    val byDistance = moved / CORNER_RELEASE_PX
    val byTime = phaseBetween(progress, SHARD_START, CORNER_RELEASE_END)
    return 1f - min(1f, max(byDistance, byTime))
}

/** The piece's pose at [progress] (0 at the bubble, 1 when the burst has fully dissolved). */
internal fun BurstShard.pose(progress: Float): BurstShardPose {
    val t = phaseBetween(progress, SHARD_START + delay, SHARD_END)
    val flash = flashPose(progress).flash
    if (t <= 0f) {
        return BurstShardPose(
            translateX = 0f,
            translateY = 0f,
            rotation = 0f,
            scale = 1f,
            alpha = 1f,
            tint = tint,
            loose = 0f,
            corners = cornerRelease(progress, 0f),
            flash = flash,
        )
    }
    // The throw is spent almost at once and the fall carries on: a piece leaves the bubble fast,
    // slows like something moving through air, and then drops — the two together are what make a
    // shard read as broken glass instead of as a shape sliding to a stop.
    val seconds = t * SHARD_SECONDS
    val thrown = throwPose(seconds, travelX, travelY, gravity, drag)
    // The corners the bubble had are handed back as soon as the piece actually moves: the surface
    // stays exact until the pieces part, and every piece that leaves is a pebble. Time closes the
    // window too, so a piece that barely travels does not keep a cut corner while it floats.
    val corners = cornerRelease(progress, hypot(thrown.x, thrown.y))
    return BurstShardPose(
        translateX = thrown.x,
        translateY = thrown.y,
        rotation = spin * (1f - exp(-drag * seconds)),
        // A piece holds its size and its opacity for most of the flight and goes at the very end:
        // a shard that fades out linearly is gone before the eye has followed it, which is what
        // made the old burst look like a flash of dots rather than something coming apart.
        scale = 1f - 0.6f * t * t,
        alpha = (1f - t * t) * (1f - 0.15f * t),
        tint = tint,
        loose = t,
        corners = corners,
        flash = flash,
    )
}

/**
 * The piece's polygon at [pose] — the same result the canvas transform produces. Tests (and any
 * preview that wants real coordinates) use it; the burst itself draws through the transform.
 */
internal fun BurstShardPose.pointsOf(shard: BurstShard): List<Offset> {
    // A piece that has not moved yet is exactly the piece that was drawn: returning it whole keeps
    // the first frame bit-identical to the bubble (no rounding drift from a round trip through
    // pivot-relative coordinates).
    if (translateX == 0f && translateY == 0f && rotation == 0f && scale == 1f) return shard.points
    val angle = rotation
    val cos = cos(angle)
    val sin = sin(angle)
    return shard.points.map { point ->
        val x = (point.x - shard.pivot.x) * scale
        val y = (point.y - shard.pivot.y) * scale
        Offset(
            shard.pivot.x + x * cos - y * sin + translateX,
            shard.pivot.y + x * sin + y * cos + translateY,
        )
    }
}

/** The droplet's pose at [progress]: thrown out of the bubble like the shards, and heavier. */
internal fun BurstDrop.pose(progress: Float): BurstDropPose {
    val t = phaseBetween(progress, DROP_START + delay, DROP_END)
    val thrown = throwPose(t * DROP_SECONDS, travelX, travelY, gravity, drag)
    return BurstDropPose(
        x = originX + thrown.x,
        y = originY + thrown.y,
        radius = radius * (1f - 0.55f * t),
        // Nothing is visible before the pop: a droplet waiting for its wave must not float inside
        // the bubble that has not broken yet.
        alpha = (1f - t * t) * min(t * 8f, 1f),
    )
}

/** The speck's pose at [progress]. */
internal fun BurstSpeck.pose(progress: Float): BurstSpeckPose {
    val t = phaseBetween(progress, SPECK_START + delay, SPECK_END)
    return BurstSpeckPose(
        x = originX + travelX * t,
        y = originY + travelY * t,
        radius = radius * (1f - 0.4f * t),
        alpha = (1f - t) * 0.7f * min(t * 8f, 1f),
    )
}

/**
 * The flash the bubble lights up with before it breaks: it comes up as the pieces start to move and
 * is gone by the time they are clear of each other.
 */
internal fun flashPose(progress: Float): BurstFlashPose {
    val rise = phaseBetween(progress, FLASH_START, FLASH_PEAK)
    val fall = phaseBetween(progress, FLASH_PEAK, FLASH_END)
    val strength = if (progress < FLASH_PEAK) rise else 1f - fall
    return BurstFlashPose(flash = FLASH_STRENGTH * strength * strength)
}

/** The shockwave ring's pose at [progress]. */
internal fun shockwavePose(progress: Float): BurstShockwavePose {
    val t = phaseBetween(progress, SHOCK_START, SHOCK_END)
    return BurstShockwavePose(
        expansion = 1f + SHOCK_EXPANSION * (1f - (1f - t) * (1f - t)),
        // It has to be gone by the time the pieces are clear of the bubble: a ring still drawn around
        // them reads as a box around the scatter, not as the shock the pop threw off.
        alpha = SHOCK_ALPHA * min(t * 6f, 1f) * (1f - t) * (1f - t) * (1f - t),
    )
}

/** How many pieces a bubble of [bounds] comes apart into: more pieces for bigger bubbles. */
internal fun burstPieceCount(bounds: IntRect): Int {
    val area = bounds.width.toLong() * bounds.height.toLong()
    return (area / BURST_AREA_PER_PIECE).toInt().coerceIn(BURST_MIN_PIECES, BURST_MAX_PIECES)
}

/**
 * The pieces of a bubble of [bounds] with [cornerRadius], cut so that they tile the bubble exactly.
 *
 * The bubble is a pane of glass, not a pie: the pieces are the cells of a jittered scatter of seed
 * points (a Voronoi diagram), each with its cut corners rounded off (so a loose piece is a pebble,
 * not a shard with a spike) and clipped against the bubble's own rounded rectangle.
 * Their union is therefore the bubble itself — its corners, its straight edges, its own outline — so
 * the first frame of the burst is the row that just left, and the break happens *in* the bubble
 * rather than next to it. Each piece keeps its share of the bubble's light ([BurstShard.tint]), and
 * the edges the outline cut keep a bright rim ([BurstShard.rims]), so the shards keep the glass edge
 * where the surface used to be and the cuts inside it stay flat.
 *
 * Everything is decided here, once, from the message key: the layer only moves the pieces.
 */
internal fun burstShards(key: String, bounds: IntRect, cornerRadius: Float): List<BurstShard> {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    if (width < 2f || height < 2f) return emptyList()
    val die = BurstDie(dieOf(key))
    val centerX = bounds.left + width / 2f
    val centerY = bounds.top + height / 2f
    val corner = cornerRadius.coerceIn(0f, min(width, height) / 2f)
    val outline = roundedRectOutline(bounds, corner)
    val seeds = burstSeeds(die, bounds, burstPieceCount(bounds))
    val shards = ArrayList<BurstShard>(seeds.size)
    for (index in seeds.indices) {
        val seed = seeds[index]
        // The seed's cell: the bubble minus every other seed's half of the plane between the two.
        var cell = bubblePolygon(bounds)
        for (other in seeds.indices) {
            if (other == index) continue
            val neighbour = seeds[other]
            val nx = neighbour.x - seed.x
            val ny = neighbour.y - seed.y
            val middleX = (seed.x + neighbour.x) / 2f
            val middleY = (seed.y + neighbour.y) / 2f
            cell = clipPolygon(cell, nx, ny, middleX * nx + middleY * ny)
            if (cell.size < 3) break
        }
        if (cell.size < 3) continue
        // The cuts inside the bubble are rounded off, so a loose piece is a pebble rather than a
        // shard; the bubble's own rounded rectangle is what cuts the cell into the piece that was
        // actually on screen.
        val rounded = cell.roundedCorners()
        val piece = clipToPolygon(rounded.outline, outline)
        if (piece.size < 3) continue
        val pivot = centroid(piece)
        val outwardX = pivot.x - centerX
        val outwardY = pivot.y - centerY
        val length = max(sqrt(outwardX * outwardX + outwardY * outwardY), 1f)
        // Pieces leave along their own radius, with a little spread, so the burst opens outwards
        // from the middle of the bubble instead of sliding off one side.
        val reach = max(width, height) * die.range(0.3f, 0.8f)
        val spread = die.range(-0.3f, 0.3f)
        val cos = cos(spread)
        val sin = sin(spread)
        val dirX = (outwardX / length) * cos - (outwardY / length) * sin
        val dirY = (outwardX / length) * sin + (outwardY / length) * cos
        shards += BurstShard(
            points = piece,
            pivot = pivot,
            travelX = dirX * reach + die.range(-4f, 4f),
            travelY = dirY * reach - die.range(0f, height * 0.1f),
            spin = die.range(-2.4f, 2.4f),
            gravity = height * die.range(5.5f, 9f),
            drag = die.range(4.5f, 8f),
            delay = die.range(0f, 0.12f),
            tint = tintOf(pivot, bounds),
            // Only the edges that were the bubble's own skin keep a rim; the cuts inside it do not.
            rims = piece.rimRuns(bounds, corner),
            corners = rounded.caps.mapNotNull { cap -> clipToPolygon(cap, outline).takeIf { it.size >= 3 } },
        )
    }
    return shards
}

/**
 * The cell with its cut corners rounded off: [outline] is what is drawn once the piece is loose, and
 * [caps] is what the rounding took away — the little wedge between each corner and the arc that
 * replaced it, drawn while the piece is still part of the bubble so the bubble stays whole.
 *
 * Every corner is rounded, the ones that sit on the bubble's own skin included: a piece that only
 * had its inner corners rounded still read as a shard, while a pebble with no corners at all reads
 * as the bubble coming apart. The wedges the rounding cuts away are painted back while the piece is
 * still on the bubble, so the surface stays exact until the pieces actually part.
 */
private class RoundedCell(val outline: List<Offset>, val caps: List<List<Offset>>)

private fun List<Offset>.roundedCorners(): RoundedCell {
    if (size < 3) return RoundedCell(this, emptyList())
    val points = if (signedArea(this) >= 0.0) this else reversed()
    val radius = min(CORNER_RADIUS, inradius(points) * CORNER_FRACTION)
    if (radius < CORNER_MIN_RADIUS) return RoundedCell(points, emptyList())
    val outline = ArrayList<Offset>(points.size * (FILLET_STEPS + 1))
    val caps = ArrayList<List<Offset>>(points.size)
    for (index in points.indices) {
        val previous = points[(index - 1 + points.size) % points.size]
        val vertex = points[index]
        val next = points[(index + 1) % points.size]
        val back = normalize(previous - vertex)
        val forward = normalize(next - vertex)
        val inner = acos((back.x * forward.x + back.y * forward.y).coerceIn(-1f, 1f))
        if (inner < MIN_CORNER_ANGLE || inner > PI.toFloat() - MIN_CORNER_ANGLE) {
            outline += vertex
            continue
        }
        // The arc has to fit inside both edges, so its tangent points never cross a neighbour.
        val half = inner / 2f
        val tangent = min(
            radius / tan(half),
            FILLET_EDGE_FRACTION * min((vertex - previous).getDistance(), (next - vertex).getDistance()),
        )
        val arcRadius = tangent * tan(half)
        if (arcRadius < CORNER_MIN_RADIUS) {
            outline += vertex
            continue
        }
        val start = vertex + back * tangent
        val end = vertex + forward * tangent
        val center = vertex + normalize(back + forward) * (arcRadius / sin(half))
        val from = atan2(start.y - center.y, start.x - center.x)
        val to = atan2(end.y - center.y, end.x - center.x)
        var sweep = to - from
        while (sweep > PI.toFloat()) sweep -= 2f * PI.toFloat()
        while (sweep < -PI.toFloat()) sweep += 2f * PI.toFloat()
        val arc = List(FILLET_STEPS + 1) { step ->
            val angle = from + sweep * step / FILLET_STEPS
            Offset(center.x + cos(angle) * arcRadius, center.y + sin(angle) * arcRadius)
        }
        outline += arc
        // The cap is walked the other way round the arc — corner, then back along the curve — so it
        // is the corner's own wedge and not a bow tie.
        caps += listOf(start, vertex, end) + arc.subList(1, arc.size - 1).reversed()
    }
    return RoundedCell(outline, caps)
}

private fun normalize(vector: Offset): Offset {
    val length = vector.getDistance()
    return if (length < 1e-4f) Offset.Zero else vector / length
}

/** The radius of the largest circle that fits inside a convex polygon. */
private fun inradius(points: List<Offset>): Float {
    val center = centroid(points)
    var best = Float.MAX_VALUE
    for (index in points.indices) {
        val a = points[index]
        val b = points[(index + 1) % points.size]
        val edge = b - a
        val length = edge.getDistance()
        if (length < 1e-3f) continue
        val distance = abs(edge.x * (center.y - a.y) - edge.y * (center.x - a.x)) / length
        best = min(best, distance)
    }
    return if (best == Float.MAX_VALUE) 0f else best
}

/**
 * Distance from [point] to the bubble's rounded outline: negative inside, ~0 on it — the signed
 * distance field of a rounded rectangle. It tells which edges of a piece were the bubble's own skin
 * and which are cuts that were made inside it.
 */
internal fun outlineDistanceOf(point: Offset, bounds: IntRect, cornerRadius: Float): Float {
    val corner = cornerRadius.coerceIn(0f, min(bounds.width, bounds.height) / 2f)
    val halfWidth = bounds.width / 2f
    val halfHeight = bounds.height / 2f
    val x = abs(point.x - (bounds.left + halfWidth)) - (halfWidth - corner)
    val y = abs(point.y - (bounds.top + halfHeight)) - (halfHeight - corner)
    val outside = sqrt(max(x, 0f) * max(x, 0f) + max(y, 0f) * max(y, 0f))
    return outside + min(max(x, y), 0f) - corner
}

/**
 * The runs of [this] polygon that lie on the bubble's outline, as polylines. A run that wraps the
 * last vertex to the first is joined, so a piece cut from a corner keeps one continuous rim.
 */
private fun List<Offset>.rimRuns(bounds: IntRect, corner: Float): List<List<Offset>> {
    if (isEmpty()) return emptyList()
    val onEdge = map { outlineDistanceOf(it, bounds, corner) > -RIM_TOLERANCE }
    if (onEdge.none { it }) return emptyList()
    if (onEdge.all { it }) return listOf(this + first())
    val runs = ArrayList<List<Offset>>(2)
    var current = ArrayList<Offset>()
    // Start just after a vertex that is not on the edge, so a wrapped run is walked in one piece.
    val start = onEdge.indexOfFirst { !it }
    for (step in 1..size) {
        val index = (start + step) % size
        if (onEdge[index]) {
            current += this[index]
        } else if (current.isNotEmpty()) {
            runs += current
            current = ArrayList()
        }
    }
    if (current.isNotEmpty()) runs += current
    return runs.filter { it.size >= 2 }
}

/**
 * Where the pieces start from: a jittered grid over the bubble. A grid rather than pure random
 * points, so no two pieces are the same sliver and none of them is a stray dot; the jitter is what
 * makes the cells look broken instead of ruled.
 */
private fun burstSeeds(die: BurstDie, bounds: IntRect, count: Int): List<Offset> {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    // Roughly square cells: as many columns as the bubble's aspect ratio deserves, and as many rows
    // as it takes to fit every seed. The last rows are packed to the same count, so no row ends up
    // with a single enormous piece.
    val columns = sqrt(count * width / height).roundToInt().coerceIn(1, count)
    val rows = max(1, ceil(count.toFloat() / columns).toInt())
    val cellHeight = height / rows
    val seeds = ArrayList<Offset>(count)
    var placed = 0
    for (row in 0 until rows) {
        val remainingRows = rows - row
        val inRow = ceil((count - placed).toFloat() / remainingRows).toInt()
        val cellWidth = width / inRow
        for (column in 0 until inRow) {
            seeds += Offset(
                bounds.left + (column + die.range(SEED_INSET, 1f - SEED_INSET)) * cellWidth,
                bounds.top + (row + die.range(SEED_INSET, 1f - SEED_INSET)) * cellHeight,
            )
        }
        placed += inRow
    }
    return seeds
}

/** The bubble as an axis-aligned rectangle, the area the pieces are cut out of. */
private fun bubblePolygon(bounds: IntRect): List<Offset> = listOf(
    Offset(bounds.left.toFloat(), bounds.top.toFloat()),
    Offset(bounds.right.toFloat(), bounds.top.toFloat()),
    Offset(bounds.right.toFloat(), bounds.bottom.toFloat()),
    Offset(bounds.left.toFloat(), bounds.bottom.toFloat()),
)

/**
 * The bubble's rounded rectangle as a convex polygon, wound the way [clipToPolygon] expects (the
 * inside is on the left of every edge). The corners are eight-sided, close enough that the first
 * frame of the burst is the bubble to the pixel.
 */
private fun roundedRectOutline(bounds: IntRect, corner: Float): List<Offset> {
    val left = bounds.left.toFloat()
    val top = bounds.top.toFloat()
    val right = bounds.right.toFloat()
    val bottom = bounds.bottom.toFloat()
    val r = corner.coerceAtMost(min(bounds.width, bounds.height) / 2f)
    val points = ArrayList<Offset>(CORNER_STEPS * 4 + 4)
    fun arc(centerX: Float, centerY: Float, from: Float, to: Float) {
        for (step in 0..CORNER_STEPS) {
            val angle = from + (to - from) * step / CORNER_STEPS
            points += Offset(centerX + cos(angle) * r, centerY + sin(angle) * r)
        }
    }
    arc(left + r, top + r, PI.toFloat(), 1.5f * PI.toFloat())
    arc(right - r, top + r, 1.5f * PI.toFloat(), 2f * PI.toFloat())
    arc(right - r, bottom - r, 0f, 0.5f * PI.toFloat())
    arc(left + r, bottom - r, 0.5f * PI.toFloat(), PI.toFloat())
    return if (signedArea(points) >= 0.0) points else points.reversed()
}

/** Clips [subject] to the convex [clip] polygon (Sutherland–Hodgman, one edge at a time). */
private fun clipToPolygon(subject: List<Offset>, clip: List<Offset>): List<Offset> {
    var result = subject
    for (index in clip.indices) {
        if (result.size < 3) return emptyList()
        val from = clip[index]
        val to = clip[(index + 1) % clip.size]
        val edgeX = to.x - from.x
        val edgeY = to.y - from.y
        // "Left of the edge" of a positively wound polygon: edgeX * y - edgeY * x >= edgeX * ay …
        result = clipPolygon(
            points = result,
            nx = edgeY,
            ny = -edgeX,
            limit = edgeY * from.x - edgeX * from.y,
        )
    }
    return result
}

/**
 * Keeps the part of [points] where `nx * x + ny * y <= limit` — one half-plane of a clip, with the
 * crossing points interpolated so the cut edge is exact (this is what makes neighbouring pieces
 * share an edge instead of leaving a seam).
 */
private fun clipPolygon(points: List<Offset>, nx: Float, ny: Float, limit: Float): List<Offset> {
    if (points.size < 3) return emptyList()
    val clipped = ArrayList<Offset>(points.size + 2)
    var previous = points.last()
    var previousDistance = previous.x * nx + previous.y * ny - limit
    for (point in points) {
        val distance = point.x * nx + point.y * ny - limit
        val inside = distance <= 0f
        if (inside != (previousDistance <= 0f)) {
            val t = previousDistance / (previousDistance - distance)
            clipped += Offset(
                previous.x + (point.x - previous.x) * t,
                previous.y + (point.y - previous.y) * t,
            )
        }
        if (inside) clipped += point
        previous = point
        previousDistance = distance
    }
    return clipped
}

/** The droplets the pop throws out of the bubble's body. */
internal fun burstDrops(key: String, bounds: IntRect): List<BurstDrop> {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    if (width < 2f || height < 2f) return emptyList()
    val die = BurstDie(dieOf(key) xor DROP_SEED)
    val centerX = bounds.left + width / 2f
    val centerY = bounds.top + height / 2f
    val span = min(width, height)
    val count = (burstPieceCount(bounds) + 2).coerceAtMost(BURST_MAX_DROPS)
    return List(count) {
        val originX = bounds.left + die.range(0.18f, 0.82f) * width
        val originY = bounds.top + die.range(0.2f, 0.8f) * height
        val angle = atan2(originY - centerY, originX - centerX) + die.range(-0.6f, 0.6f)
        val reach = max(width, height) * die.range(0.28f, 0.72f)
        BurstDrop(
            originX = originX,
            originY = originY,
            travelX = cos(angle) * reach,
            travelY = sin(angle) * reach,
            radius = span * die.range(0.018f, 0.045f),
            delay = die.range(0f, 0.08f),
            gravity = height * die.range(12f, 20f),
            drag = die.range(5f, 8f),
        )
    }
}

/** The dust the pop leaves hanging for a moment. */
internal fun burstSpecks(key: String, bounds: IntRect): List<BurstSpeck> {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    if (width < 2f || height < 2f) return emptyList()
    val die = BurstDie(dieOf(key) xor SPECK_SEED)
    return List(BURST_SPECKS) {
        BurstSpeck(
            originX = bounds.left + die.range(0.1f, 0.9f) * width,
            originY = bounds.top + die.range(0.15f, 0.85f) * height,
            travelX = die.range(-0.5f, 0.5f) * width,
            travelY = die.range(-0.25f, 0.45f) * height,
            radius = (min(width, height) * die.range(0.008f, 0.02f)).coerceIn(0.6f, 2.4f),
            delay = die.range(0f, 0.1f),
        )
    }
}

/**
 * The animation-relevant facts about a message row. [isDeleted] is explicit domain state: replacing
 * a bubble with a tombstone is a real delete, while a missing key alone may be paging or a reset.
 * [sending] still distinguishes a single cancelled send from a deleted message (P7).
 */
internal class BurstRow(
    val key: String,
    val poppable: Boolean,
    val isMine: Boolean,
    val sending: Boolean = false,
    val isDeleted: Boolean = false,
)

/** The five facts the burst bookkeeping reads; [BurstRow] is deliberately not a data class. */
internal fun sameBurstRow(a: BurstRow?, b: BurstRow?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return a.key == b.key &&
        a.poppable == b.poppable &&
        a.isMine == b.isMine &&
        a.isDeleted == b.isDeleted &&
        a.sending == b.sending
}

/** A cancelled send on its way back to the composer: the bubble's last rectangle, in root coordinates. */
internal class ActiveRecall(val id: String, val bounds: IntRect)

/** A bubble mid-burst: its last bounds, its pieces and the colour they are drawn in. */
internal class ActiveBurst(
    val id: String,
    val isMine: Boolean,
    val bounds: IntRect,
    val cornerRadius: Float,
    val shards: List<BurstShard>,
    val drops: List<BurstDrop>,
    val specks: List<BurstSpeck>,
    /** Multi-deletions pop one bubble after another (R-MOT-5). */
    val staggerMs: Long,
)

/** Geometry for the most recent bubbles only; a long scroll must not grow the cache indefinitely. */
private const val MAX_TRACKED_BUBBLES = 128

/**
 * One-shot bookkeeping for deletion bursts. A missing key is not a deletion reason: paging,
 * refreshes and list resets can all remove rows. A row that turns into a tombstone is explicit
 * domain evidence; a row removed for this user needs a committed request from [MessageDeletionAnimationUi].
 *
 * Each visible bubble reports its own rectangle, not the row's. Recent bubble data is retained in a
 * bounded cache so a successful delete can still animate if its timeline update reaches the list
 * first; the cache cannot grow with a long scroll through history.
 *
 * Like [MessageArrivals], key bookkeeping is plain state — but [active] is snapshot state on
 * purpose: a burst starts *after* the row is gone, so the layer must recompose to host its
 * animation. Rectangles are in root coordinates, matching the layer rather than the scrolled list.
 */
@Stable
internal class MessageBursts(
    /** The bubble's corner radius in pixels, so the pieces tile the bubble the row drew. */
    private val cornerRadiusPx: Float = 0f,
) {
    /** Live bursts for the layer to draw; entries leave when their animation settles. */
    val active = mutableStateListOf<ActiveBurst>()

    /** Cancelled sends on their way back to the composer (P7); entries leave when they land. */
    val recalls = mutableStateListOf<ActiveRecall>()

    private data class TrackedBubble(val bounds: IntRect?, val row: BurstRow?)

    private val trackedBubbles = linkedMapOf<String, TrackedBubble>()
    private var previous: List<BurstRow> = emptyList()
    private var spawns = 0

    /**
     * Whether [rect] differs from the rectangle already recorded for [key]. A timeline tick (a
     * reaction, a read cursor, an upload percentage) re-places every visible bubble with the very
     * same coordinates; asking this first lets the caller skip building a [BurstRow] at all (F08/F11).
     * Row facts are not compared here: [update] refreshes them through `rememberRow` on every real
     * change, so this is only about geometry.
     */
    fun needsBoundsRefresh(key: String, rect: IntRect): Boolean = trackedBubbles[key]?.bounds != rect

    /** Records where a bubble last laid out, in root coordinates. */
    fun track(key: String, rect: IntRect, row: BurstRow? = null) {
        val existing = trackedBubbles[key]
        if (existing != null && existing.bounds == rect && (row == null || sameBurstRow(existing.row, row))) {
            // Nothing moved and the row facts still agree: keep the very same entry instead of
            // allocating a fresh TrackedBubble for every re-placement of an idle list.
            touch(key)
            return
        }
        trackedBubbles.remove(key)
        trackedBubbles[key] = TrackedBubble(bounds = rect, row = row ?: existing?.row)
        trimTrackedBubbles()
    }

    /** Refreshes the recent-geometry order of an unchanged bubble without rebuilding its entry. */
    fun touch(key: String) {
        val existing = trackedBubbles[key] ?: return
        trackedBubbles.remove(key)
        trackedBubbles[key] = existing
    }

    /** Where [key] last laid out, if still in the small recent cache — used by tests and previews. */
    fun boundsOf(key: String): IntRect? = trackedBubbles[key]?.bounds

    /**
     * Updates animation bookkeeping. Only a tombstone transition or a committed, explicit deletion
     * may burst a bubble; ordinary disappearance is deliberately inert. Returns request ids the
     * list can acknowledge once their transition is handled.
     */
    fun update(
        rows: List<BurstRow>,
        deletionAnimations: List<MessageDeletionAnimationUi> = emptyList(),
    ): List<Long> {
        val previous = this.previous
        val current = rows.associateBy { it.key }
        val consumed = linkedSetOf<Long>()
        val toBurst = linkedMapOf<String, BurstRow>()
        val toRecall = linkedMapOf<String, BurstRow>()

        // A lone sending bubble leaving is the existing cancel-and-recall behavior. A multi-row
        // removal is a list reset, not a swarm of recalls.
        val exitingBubbles = previous.filter { it.poppable && current[it.key]?.poppable != true }
        val cancelledKey = exitingBubbles.singleOrNull()?.takeIf { it.sending }?.key

        fun queueBurst(row: BurstRow) {
            toBurst.getOrPut(row.key) { row }
        }

        fun consumeRequests(key: String, includeUncommitted: Boolean = false) {
            deletionAnimations
                .filter { it.key == key && (includeUncommitted || it.isCommitted) }
                .forEach { consumed += it.id }
        }

        for (row in previous) {
            if (!row.poppable) continue
            val next = current[row.key]
            when {
                next?.poppable == true -> Unit
                next?.isDeleted == true -> {
                    // The tombstone is the explicit "for everyone" deletion signal.
                    queueBurst(row)
                    consumeRequests(row.key, includeUncommitted = true)
                }
                next == null -> {
                    // An explicit committed delete wins over the cancel fallback if both state
                    // updates meet in one frame (for example, a failed outbox row being discarded).
                    val committed = deletionAnimations.filter { it.key == row.key && it.isCommitted }
                    if (committed.isNotEmpty()) {
                        queueBurst(row)
                        consumed += committed.map { it.id }
                    } else if (row.key == cancelledKey) {
                        toRecall.getOrPut(row.key) { row }
                    }
                }
                else -> Unit // A sticker has no shell to pop.
            }
        }

        // The delete may finish after the list has already observed the row's disappearance. Keep
        // its recent bubble rectangle until the committed one-shot request arrives, then consume it.
        for (request in deletionAnimations) {
            if (!request.isCommitted || request.id in consumed) continue
            when (val next = current[request.key]) {
                null -> {
                    trackedBubbles[request.key]?.row?.let(::queueBurst)
                    consumed += request.id
                }
                else -> when {
                    next.poppable -> Unit // Wait for the successful local removal.
                    next.isDeleted -> {
                        trackedBubbles[request.key]?.row?.let(::queueBurst)
                        consumed += request.id
                    }
                    // A non-poppable sticker is still a live row; its ordinary removal fades out.
                    else -> Unit
                }
            }
        }

        // Remember current bubbles, preserve a bubble only through an explicit tombstone, and forget
        // content such as stickers that never had a bubble to pop.
        rows.forEach(::rememberRow)

        var stagger = 0
        for (row in toBurst.values) {
            val at = trackedBubbles[row.key]?.bounds
            if (at != null) {
                val shards = burstShards(row.key, at, cornerRadiusPx)
                if (shards.isNotEmpty()) {
                    active += ActiveBurst(
                        id = "${row.key}#${spawns++}",
                        isMine = row.isMine,
                        bounds = at,
                        cornerRadius = cornerRadiusPx,
                        shards = shards,
                        drops = burstDrops(row.key, at),
                        specks = burstSpecks(row.key, at),
                        staggerMs = stagger * BURST_STAGGER_MS,
                    )
                    stagger++
                }
            }
            trackedBubbles.remove(row.key)
        }
        for (row in toRecall.values) {
            trackedBubbles[row.key]?.bounds?.let { at ->
                recalls += ActiveRecall(id = "${row.key}#${spawns++}", bounds = at)
            }
            trackedBubbles.remove(row.key)
        }

        // An acknowledgement also retires geometry when the row was not visible or could not pop.
        deletionAnimations
            .filter { it.id in consumed }
            .map { it.key }
            .filter { current[it]?.poppable != true }
            .forEach { trackedBubbles.remove(it) }

        this.previous = rows
        trimTrackedBubbles()
        return consumed.toList()
    }

    private fun rememberRow(row: BurstRow) {
        val previous = trackedBubbles.remove(row.key) ?: return
        when {
            row.poppable -> trackedBubbles[row.key] = TrackedBubble(previous.bounds, row)
            row.isDeleted -> trackedBubbles[row.key] = previous
            else -> Unit // A sticker has no poppable bubble to retain.
        }
    }

    private fun trimTrackedBubbles() {
        while (trackedBubbles.size > MAX_TRACKED_BUBBLES) {
            val oldest = trackedBubbles.keys.firstOrNull() ?: return
            trackedBubbles.remove(oldest)
        }
    }

    /** Removes a settled burst; called once its animation has run. */
    fun retire(id: String) {
        active.removeAll { it.id == id }
    }

    /** Removes a recall that reached the composer; called once its animation has run. */
    fun retireRecall(id: String) {
        recalls.removeAll { it.id == id }
    }
}

/**
 * The layer that paints popping bubbles over the list (R-MOT-7): one `Animatable` per burst is the
 * whole choreography (the motion scheme's spatial spec), and every pose is read in the draw phase
 * (R-MOT-4). The layer is a plain drawing canvas: it never touches the rows and never takes a
 * pointer event.
 *
 * Pieces are drawn in root coordinates, translated by the layer's own position, so a bubble pops
 * exactly where the row was even while the list is scrolled or the list has content padding.
 */
@Composable
internal fun MessageBurstLayer(bursts: MessageBursts, modifier: Modifier = Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val active = bursts.active
    Box(
        modifier
            .clipToBounds()
            .onGloballyPositioned { coordinates -> origin = coordinates.boundsInRoot().topLeft },
    ) {
        if (active.isNotEmpty()) {
            val motion = MaterialTheme.motionScheme
            // The burst is the loudest movement in the app, so it is the first thing reduce motion
            // takes away: the bubble still leaves at the moment it is deleted, it just dissolves
            // instead of coming apart (R-MOT-8).
            val reduceMotion = rememberMetoReduceMotion()
            val spec = if (reduceMotion) motion.fastEffectsSpec<Float>() else motion.defaultSpatialSpec<Float>()
            for (burst in active) {
                key(burst.id) {
                    val progress = remember { Animatable(0f) }
                    val colors = MaterialTheme.colorScheme
                    val body = if (burst.isMine) colors.primaryContainer else colors.surfaceContainerHigh
                    LaunchedEffect(burst.id) {
                        if (burst.staggerMs > 0) delay(burst.staggerMs)
                        progress.animateTo(1f, spec)
                        bursts.retire(burst.id)
                    }
                    Spacer(
                        Modifier
                            .matchParentSize()
                            .drawBehind {
                                translate(-origin.x, -origin.y) {
                                    drawBurst(burst, body, progress.value, reduceMotion)
                                }
                            },
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawBurst(
    burst: ActiveBurst,
    body: Color,
    progress: Float,
    reduceMotion: Boolean,
) {
    // The pieces and the splash travel outwards, so a bubble just off screen still paints into it:
    // the burst is culled only once the whole spray is out of view. A dissolve stays where the
    // bubble was, so it needs no room around it.
    val margin = max(burst.bounds.width, burst.bounds.height) * BURST_CULL_MARGIN
    val viewport = IntRect(
        left = (burst.bounds.left - margin).roundToInt(),
        top = (burst.bounds.top - margin).roundToInt(),
        right = (burst.bounds.right + margin).roundToInt(),
        bottom = (burst.bounds.bottom + margin).roundToInt(),
    )
    if (!viewport.overlaps(IntRect(0, 0, size.width.roundToInt(), size.height.roundToInt()))) return

    val center = Offset(
        burst.bounds.left + burst.bounds.width / 2f,
        burst.bounds.top + burst.bounds.height / 2f,
    )
    if (reduceMotion) {
        // No pieces, no ring, no droplets: the bubble's own outline fades where it stood, which is
        // the most a vestibular-sensitive reader can be asked to see on a deletion.
        drawPath(
            roundedRectPath(burst, center, 1f),
            body.copy(alpha = burstDissolveAlpha(progress)),
        )
        return
    }
    // The bubble does not have to be drawn under the pieces: they still hold its own corners until
    // they move, and the light it gives off before it breaks is painted on their own faces. The ring
    // is the only thing that lives between them.
    val ripple = shockwavePose(progress)
    if (ripple.alpha > 0.01f) {
        drawBubbleRipple(burst, body, center, ripple)
    }

    val edge = max(0.9f, burst.bounds.height * 0.018f)
    for (shard in burst.shards) {
        val pose = shard.pose(progress)
        if (pose.alpha <= 0.01f) continue
        drawShard(shard, pose, body, edge)
    }
    for (drop in burst.drops) {
        val pose = drop.pose(progress)
        if (pose.alpha <= 0.01f || pose.radius <= 0.4f) continue
        drawCircle(
            color = lerp(body, Color.White, 0.18f).copy(alpha = pose.alpha * 0.85f),
            radius = pose.radius,
            center = Offset(pose.x, pose.y),
        )
    }
    for (speck in burst.specks) {
        val pose = speck.pose(progress)
        if (pose.alpha <= 0.01f || pose.radius <= 0.3f) continue
        drawCircle(
            color = lerp(body, Color.White, 0.32f).copy(alpha = pose.alpha),
            radius = pose.radius,
            center = Offset(pose.x, pose.y),
        )
    }
}

/**
 * How opaque the bubble is while it dissolves under reduce motion: it starts as the bubble the row
 * drew and is gone at the end of one fast effects spec. Kept as pure math (and in the tests) for
 * the same reason the pops are — the first frame has to be the bubble, not a hole.
 */
internal fun burstDissolveAlpha(progress: Float): Float = 1f - progress.coerceIn(0f, 1f)

/** The ring the pop throws off, drawn as the bubble's own rounded outline growing away. */
private fun DrawScope.drawBubbleRipple(
    burst: ActiveBurst,
    body: Color,
    center: Offset,
    pose: BurstShockwavePose,
) {
    val path = roundedRectPath(burst, center, pose.expansion)
    drawPath(
        path,
        lerp(body, Color.White, 0.3f).copy(alpha = pose.alpha),
        style = Stroke(
            width = (burst.bounds.height * 0.022f * (1f - (pose.expansion - 1f) * 2f)).coerceAtLeast(0.8f),
        ),
    )
}

private fun DrawScope.drawShard(shard: BurstShard, pose: BurstShardPose, body: Color, edge: Float) {
    // The bubble's own light survives the break: a piece from its top-left is lighter than one from
    // its bottom-right, which is what makes the shards read as the same object coming apart. The
    // shading only appears once a piece is loose — at rest the shards have to look like one bubble,
    // not like a mosaic.
    val tint = pose.tint * pose.loose
    val shaded = if (tint >= 0f) {
        lerp(body, Color.White, tint * 0.34f)
    } else {
        lerp(body, Color.Black, -tint * 0.22f)
    }
    // The bubble lights up before it breaks, and the light is on the pieces — the only surface there
    // is. A wash drawn over the whole bubble instead would paint the gaps between the pieces too.
    val fill = if (pose.flash > 0.01f) lerp(shaded, Color.White, FLASH_ALPHA * pose.flash) else shaded
    withTransform({
        translate(pose.translateX, pose.translateY)
        if (pose.rotation != 0f) rotate(degrees = pose.rotation * DEGREES_PER_RADIAN, pivot = shard.pivot)
        if (pose.scale != 1f) scale(pose.scale, pose.scale, shard.pivot)
    }) {
        val paint = fill.copy(alpha = pose.alpha)
        drawPath(shard.path, paint)
        // The corners the outline rounded off, while the piece is still the bubble. They fade as the
        // pieces part, which is when the cuts between them open up.
        if (pose.corners > 0.01f) {
            shard.cornerPath?.let { corner ->
                val cornerPaint = paint.copy(alpha = paint.alpha * pose.corners)
                drawPath(corner, cornerPaint)
                drawPath(corner, cornerPaint, style = Stroke(width = SHARD_SEAM))
            }
        }
        // The pieces share their edges exactly, and two antialiased polygons that meet leave a
        // hairline of the background between them. Stroking each piece with its own fill closes the
        // seam, so the bubble at rest is one surface and only reads as pieces once they part.
        drawPath(shard.path, paint, style = Stroke(width = SHARD_SEAM))
        shard.rimPath?.let { rim ->
            drawPath(
                rim,
                lerp(body, Color.White, 0.6f).copy(alpha = 0.45f * pose.loose * pose.alpha),
                style = Stroke(width = edge),
            )
        }
    }
}

/**
 * The bubble's rounded rectangle as a path, scaled about [center] for the ghost and the ripple.
 *
 * The path is rebuilt instead of transformed so that the ghost, the ripple and the shards all work
 * in the same absolute coordinates: nothing depends on the canvas transform left behind by the
 * previous burst.
 */
private fun roundedRectPath(burst: ActiveBurst, center: Offset, scale: Float): Path {
    val halfWidth = burst.bounds.width / 2f * scale
    val halfHeight = burst.bounds.height / 2f * scale
    val corner = burst.cornerRadius.coerceIn(0f, min(halfWidth, halfHeight))
    return Path().apply {
        addRoundRect(
            RoundRect(
                rect = Rect(
                    left = center.x - halfWidth,
                    top = center.y - halfHeight,
                    right = center.x + halfWidth,
                    bottom = center.y + halfHeight,
                ),
                cornerRadius = CornerRadius(corner, corner),
            ),
        )
    }
}

/**
 * How much of the bubble the pieces cover — 1 when they tile its rounded rectangle exactly, which
 * is what makes the first frame of the burst indistinguishable from the row that just left.
 */
internal fun burstCoverage(shards: List<BurstShard>, bounds: IntRect, cornerRadius: Float): Float {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    if (width <= 0f || height <= 0f) return 0f
    val corner = cornerRadius.coerceIn(0f, min(width, height) / 2f).toDouble()
    val area = width * height - (4.0 - PI) * corner * corner
    if (area <= 0.0) return 0f
    // The corners are part of the first frame: rounding them away is only allowed because they are
    // painted back while the piece is still on the bubble.
    val covered = shards.sumOf { shard -> polygonArea(shard.points) + shard.corners.sumOf { polygonArea(it) } }
    return (covered / area).toFloat().coerceIn(0f, 1f)
}

/** The shoelace area of [points]: positive for one winding, negative for the other. */
private fun signedArea(points: List<Offset>): Double {
    if (points.size < 3) return 0.0
    var sum = 0.0
    for (index in points.indices) {
        val a = points[index]
        val b = points[(index + 1) % points.size]
        sum += a.x.toDouble() * b.y - b.x.toDouble() * a.y
    }
    return sum / 2.0
}

private fun polygonArea(points: List<Offset>): Double = abs(signedArea(points))

private fun centroid(points: List<Offset>): Offset {
    var x = 0f
    var y = 0f
    for (point in points) {
        x += point.x
        y += point.y
    }
    return Offset(x / points.size, y / points.size)
}

/** −1 (bottom right, shaded) .. 1 (top left, lit): the bubble's light, mapped by position. */
private fun tintOf(point: Offset, bounds: IntRect): Float {
    val x = ((point.x - bounds.left) / bounds.width.toFloat()).coerceIn(0f, 1f)
    val y = ((point.y - bounds.top) / bounds.height.toFloat()).coerceIn(0f, 1f)
    val light = (1f - y) * 0.62f + (1f - x) * 0.24f
    return (light - 0.42f).coerceIn(-1f, 1f)
}


/** Progress of [progress] through the window [start]..[end], clamped to 0..1. */
private fun phaseBetween(progress: Float, start: Float, end: Float, from: Float = 0f): Float {
    if (end <= start) return if (progress >= end) 1f else 0f
    return ((progress - start) / (end - start)).coerceIn(from, 1f)
}

private const val BURST_MIN_PIECES = 9
private const val BURST_MAX_PIECES = 26

/** One piece per this much bubble, so a one-word bubble breaks into a handful and a photo into many. */
private const val BURST_AREA_PER_PIECE = 1150L
private const val BURST_MAX_DROPS = 14
private const val BURST_SPECKS = 12
private const val BURST_STAGGER_MS = 35L

/** How long a piece's flight lasts, in seconds: the length of [SHARD_START]..[SHARD_END]. */
private const val SHARD_SECONDS = 0.45f

/** The droplets are on screen a little longer than the shards. */
private const val DROP_SECONDS = 0.5f

/** When the bubble lights up: rising before the pieces move, gone as they come apart. */
private const val FLASH_START = 0.02f
private const val FLASH_PEAK = 0.09f
private const val FLASH_END = 0.2f
private const val FLASH_STRENGTH = 0.85f
private const val FLASH_ALPHA = 0.3f

/** A piece sheds the bubble's cut corners once it has travelled this far, or by this progress. */
private const val CORNER_RELEASE_PX = 3f
private const val CORNER_RELEASE_END = 0.2f

/** The pieces: they start just after the flash peaks, and the last dust settles at the very end. */
private const val SHARD_START = 0.075f
private const val SHARD_END = 0.92f
private const val DROP_START = 0.1f
private const val DROP_END = 0.86f
private const val SPECK_START = 0.14f
private const val SPECK_END = 1f

private const val SHOCK_START = 0.1f
private const val SHOCK_END = 0.44f
private const val SHOCK_EXPANSION = 0.32f
private const val SHOCK_ALPHA = 0.4f

private const val DEGREES_PER_RADIAN = 180f / PI.toFloat()

/** Corner segments of the outline the pieces are cut against, and the jitter of the seed grid. */
private const val CORNER_STEPS = 8

/** How far past a bubble its own spray can reach, for the layer's cull. */
private const val BURST_CULL_MARGIN = 1.4f

/** How round a piece gets: a share of the largest circle that fits in it, up to a ceiling. */
private const val CORNER_FRACTION = 1f
private const val CORNER_RADIUS = 20f
private const val CORNER_MIN_RADIUS = 1.5f
private const val FILLET_STEPS = 7
private const val FILLET_EDGE_FRACTION = 0.45f
private const val MIN_CORNER_ANGLE = 0.12f

/** The hairline an antialiased seam shows through; a stroke of the piece's own fill hides it. */
private const val SHARD_SEAM = 1f

/** How close to the bubble's outline an edge has to be to count as the bubble's own skin. */
private const val RIM_TOLERANCE = 0.75f
private const val SEED_INSET = 0.14f

private const val DROP_SEED = 0x5f356495
private const val SPECK_SEED = 0x27d4eb2d

/** The FNV-1a hash of [key]; the seed every burst of that message is drawn from. */
private fun dieOf(key: String): Int {
    var hash = 0x811c9dc5.toInt()
    for (ch in key) {
        hash = hash xor ch.code
        hash *= 16777619
    }
    return hash
}

/** A tiny xorshift die: a burst's scatter is a pure function of the message key (testable). */
private class BurstDie(seed: Int) {
    private var state = seed or 1

    /** Uniform in [0, 1). */
    fun next(): Float {
        var x = state
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        state = x
        return (x and 0xFFFFFF) / 16777216f
    }

    fun range(from: Float, to: Float): Float = from + (to - from) * next()
}
