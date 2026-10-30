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
import androidx.compose.ui.graphics.Brush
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
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A deleted bubble does not fade — it **pops** (R-MOT-7).
 *
 * The row leaves the list, and this layer paints what the row was for the next few hundred
 * milliseconds: the bubble itself swells a little, flashes and comes apart into the pieces of its
 * own shell — angular shards that spin away, shrink and dissolve, a shockwave ring, a fine spray of
 * droplets and dust. Everything is deterministic in the message key, so the same deletion always
 * comes apart the same way, and every pose is pure math over one animated progress, read in the
 * draw phase (R-MOT-4).
 *
 * The pieces are not a decoration drawn *near* the bubble: the shards tile the bubble's own rounded
 * rectangle exactly, so at the instant of the pop the layer is pixel-for-pixel the bubble that just
 * disappeared, and the burst is the bubble breaking rather than a firework beside it.
 */

/** One piece of the bubble's shell: a polygon that flies, spins, shrinks and dissolves. */
internal data class BurstShard(
    /** The piece at rest, in list coordinates, before the burst moves it. */
    val points: List<Offset>,
    /** The piece's own centre: it spins around this point, never around the bubble's. */
    val pivot: Offset,
    val travelX: Float,
    val travelY: Float,
    /** Radians the piece turns through during the burst (signed: pieces tumble both ways). */
    val spin: Float,
    /** Pixels the piece falls once it is loose, so the spray settles instead of drifting up. */
    val gravity: Float,
    /** Fraction of the burst this piece waits out (0..0.14), so the bubble comes apart in waves. */
    val delay: Float,
    /** −1 (shaded, bottom right) .. 1 (lit, top left): the bubble's own light, kept on the shards. */
    val tint: Float,
    /** Whether this is a rim piece: it keeps a fine bright edge so the shell still reads as glass. */
    val isShell: Boolean,
) {
    /**
     * The piece's outline. Built once, on its first frame: a burst moves and turns the canvas over
     * this path instead of rebuilding a polygon for every piece on every frame (R-PERF-5).
     */
    internal val path: Path by lazy {
        Path().apply {
            points.forEachIndexed { index, point ->
                if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
            }
            close()
        }
    }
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
)

/** A droplet's pose at one moment of the burst. */
internal class BurstDropPose(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/** A speck's pose at one moment of the burst. */
internal class BurstSpeckPose(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/**
 * The swelling bubble before it pops: its scale, its own opacity, the flash across it and how much
 * of the glass rim it has picked up (0 at rest, so the first frame is the bubble and nothing else).
 */
internal class BurstGhostPose(val scale: Float, val alpha: Float, val flash: Float, val rim: Float)

/** The ring the pop throws off as it expands and fades. */
internal class BurstShockwavePose(val expansion: Float, val alpha: Float)

/** The piece's pose at [progress] (0 at the bubble, 1 when the burst has fully dissolved). */
internal fun BurstShard.pose(progress: Float): BurstShardPose {
    val t = phaseBetween(progress, SHARD_START + delay, SHARD_END)
    if (t <= 0f) {
        return BurstShardPose(0f, 0f, rotation = 0f, scale = 1f, alpha = 1f, tint = tint, loose = 0f)
    }
    // Fast out, then a long tail: the pieces leave the bubble quickly and drift once they are
    // loose, which is what makes the break read as an impact rather than a slide.
    val ease = 1f - (1f - t) * (1f - t) * (1f - t)
    return BurstShardPose(
        translateX = travelX * ease,
        translateY = travelY * ease + gravity * t * t,
        rotation = spin * ease,
        scale = 1f - 0.72f * t * t,
        alpha = (1f - t) * (1f - 0.3f * t),
        tint = tint,
        loose = t,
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

/** The droplet's pose at [progress]. */
internal fun BurstDrop.pose(progress: Float): BurstDropPose {
    val t = phaseBetween(progress, DROP_START + delay, DROP_END)
    val ease = 1f - (1f - t) * (1f - t) * (1f - t)
    return BurstDropPose(
        x = originX + travelX * ease,
        y = originY + travelY * ease + gravity * t * t,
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
 * The bubble warming up to the pop: a small swell and a flash across its face, both finished before
 * the shards leave, so the eye reads "it could not hold it" instead of "it vanished".
 */
internal fun ghostPose(progress: Float): BurstGhostPose {
    val swell = (progress / GHOST_SWELL_END).coerceIn(0f, 1f)
    val fade = phaseBetween(progress, GHOST_SWELL_END, GHOST_GONE)
    val eased = 1f - (1f - swell) * (1f - swell)
    return BurstGhostPose(
        scale = 1f + GHOST_SWELL * eased + GHOST_BURST_GROWTH * fade,
        alpha = (1f - fade * fade) * (1f - 0.05f * eased),
        flash = if (progress < GHOST_SWELL_END) GHOST_FLASH * eased else GHOST_FLASH * (1f - fade),
        rim = eased,
    )
}

/** The shockwave ring's pose at [progress]. */
internal fun shockwavePose(progress: Float): BurstShockwavePose {
    val t = phaseBetween(progress, SHOCK_START, SHOCK_END)
    return BurstShockwavePose(
        expansion = 1f + SHOCK_EXPANSION * (1f - (1f - t) * (1f - t)),
        alpha = SHOCK_ALPHA * min(t * 5f, 1f) * (1f - t) * (1f - t),
    )
}

/** How many sectors a bubble of [bounds] comes apart into: more pieces for bigger bubbles. */
internal fun burstPieceCount(bounds: IntRect): Int {
    val span = min(bounds.width, bounds.height).toFloat()
    return (BURST_MIN_PIECES + (span / 52f).toInt()).coerceIn(BURST_MIN_PIECES, BURST_MAX_PIECES)
}

/**
 * The pieces of a bubble of [bounds] with [cornerRadius], cut so that they tile the bubble exactly.
 *
 * Each sector of the bubble becomes two pieces — a rim piece from its edge inwards and a core piece
 * under it — and both keep their share of the bubble's own shading ([BurstShard.tint]), so the
 * shell looks like the bubble that was there a frame ago rather than a set of identical dots.
 */
internal fun burstShards(key: String, bounds: IntRect, cornerRadius: Float): List<BurstShard> {
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    if (width < 2f || height < 2f) return emptyList()
    val die = BurstDie(dieOf(key))
    val halfWidth = width / 2f
    val halfHeight = height / 2f
    val centerX = bounds.left + halfWidth
    val centerY = bounds.top + halfHeight
    val corner = cornerRadius.coerceIn(0f, min(halfWidth, halfHeight))
    val sectors = burstPieceCount(bounds)
    val sector = (2.0 * PI / sectors).toFloat()
    val angles = FloatArray(sectors) { index -> index * sector + die.range(-0.32f, 0.32f) * sector }
    val distances = FloatArray(sectors) { index ->
        boundaryDistance(angles[index], halfWidth, halfHeight, corner)
    }

    fun pointAt(angle: Float, distance: Float, fraction: Float): Offset =
        Offset(centerX + cos(angle) * distance * fraction, centerY + sin(angle) * distance * fraction)

    val shards = ArrayList<BurstShard>(sectors * 2)
    for (index in 0 until sectors) {
        val next = (index + 1) % sectors
        val start = angles[index]
        val end = if (next == 0) angles[0] + 2f * PI.toFloat() else angles[next]
        val inner = die.range(0.34f, 0.58f)
        val outerEdge = (inner + die.range(0.16f, 0.3f)).coerceAtMost(0.94f)
        val pieces = listOf(
            // Rim: the visible skin of the bubble, from its edge inwards.
            listOf(
                pointAt(start, distances[index], outerEdge),
                pointAt(start, distances[index], 1f),
                pointAt(end, distances[next], 1f),
                pointAt(end, distances[next], outerEdge),
            ) to true,
            // Core: the body under the skin, wedged down to the bubble's centre.
            listOf(
                Offset(centerX, centerY),
                pointAt(start, distances[index], outerEdge),
                pointAt(end, distances[next], outerEdge),
            ) to false,
        )
        for ((points, isShell) in pieces) {
            val pivot = centroid(points)
            val outwardX = pivot.x - centerX
            val outwardY = pivot.y - centerY
            val length = max(sqrt(outwardX * outwardX + outwardY * outwardY), 1f)
            val reach = max(width, height) * die.range(0.2f, 0.52f) * if (isShell) 1.18f else 0.92f
            val spread = die.range(-0.34f, 0.34f)
            val cos = cos(spread)
            val sin = sin(spread)
            val dirX = (outwardX / length) * cos - (outwardY / length) * sin
            val dirY = (outwardX / length) * sin + (outwardY / length) * cos
            shards += BurstShard(
                points = points,
                pivot = pivot,
                travelX = dirX * reach + die.range(-4f, 4f),
                travelY = dirY * reach - die.range(0f, height * 0.12f),
                spin = die.range(-2.1f, 2.1f),
                gravity = height * die.range(0.28f, 0.62f),
                delay = if (isShell) die.range(0f, 0.09f) else die.range(0.02f, 0.14f),
                tint = tintOf(pivot, bounds),
                isShell = isShell,
            )
        }
    }
    return shards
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
            gravity = height * die.range(0.4f, 0.85f),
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

/** A row the burst layer may pop when it is deleted: still a bubble, and whose message it is. */
internal class BurstRow(val key: String, val poppable: Boolean, val isMine: Boolean)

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

/**
 * One-shot bookkeeping for bubbles burst by deletion. Rows keep their last bounds as the list
 * lays out and scrolls; a message row that vanishes from [update] — or whose bubble turns into a
 * tombstone — bursts at those bounds exactly once. Like [MessageArrivals] the key bookkeeping is plain state — but [active] is snapshot
 * state on purpose: a burst starts *after* the row is gone, so the layer must recompose to host
 * its animation (arrivals are read in the same frame they are marked and never recompose).
 *
 * [boundsInRoot] are window coordinates, not the list's: the layer that draws them lives in a
 * different coordinate space than a row inside a scrolled `LazyColumn`, and taking the row's
 * position relative to its parent is what used to paint the pieces somewhere else on the screen.
 */
@Stable
internal class MessageBursts(
    /** The bubble's corner radius in pixels, so the pieces tile the bubble the row drew. */
    private val cornerRadiusPx: Float = 0f,
) {
    /** Live bursts for the layer to draw; entries leave when their animation settles. */
    val active = mutableStateListOf<ActiveBurst>()

    private val bounds = mutableMapOf<String, IntRect>()
    private var previous: List<BurstRow> = emptyList()
    private var spawns = 0

    /** Records where a row last laid out, in root (window) coordinates. */
    fun track(key: String, rect: IntRect) {
        bounds[key] = rect
    }

    /** Where [key] last laid out, if it is still known — used by tests and previews. */
    fun boundsOf(key: String): IntRect? = bounds[key]

    /**
     * Spawns a burst for every poppable row that vanished since the last [update] — and for a row
     * whose bubble was just replaced by a tombstone: deleting a message for everyone keeps the row
     * and swaps its body, which is the same event as far as the list is concerned (R-MOT-7).
     */
    fun update(rows: List<BurstRow>) {
        val previous = this.previous
        this.previous = rows
        if (previous.isEmpty()) return
        val currentKeys = rows.mapTo(mutableSetOf()) { it.key }
        val current = rows.associateBy { it.key }
        var stagger = 0
        for (row in previous) {
            if (!row.poppable) continue
            // Still a bubble: nothing to pop yet.
            if (current[row.key]?.poppable == true) continue
            val at = bounds[row.key] ?: continue
            val shards = burstShards(row.key, at, cornerRadiusPx)
            if (shards.isEmpty()) continue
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
        // Bounds of rows that are gone are of no use to a later burst, and a long scroll must not
        // grow this map for the whole session.
        bounds.keys.retainAll(currentKeys)
    }

    /** Removes a settled burst; called once its animation has run. */
    fun retire(id: String) {
        active.removeAll { it.id == id }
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
            for (burst in active) {
                key(burst.id) {
                    val progress = remember { Animatable(0f) }
                    val colors = MaterialTheme.colorScheme
                    val body = if (burst.isMine) colors.primaryContainer else colors.surfaceContainerHigh
                    LaunchedEffect(burst.id) {
                        if (burst.staggerMs > 0) delay(burst.staggerMs)
                        progress.animateTo(1f, motion.defaultSpatialSpec<Float>())
                        bursts.retire(burst.id)
                    }
                    Spacer(
                        Modifier
                            .matchParentSize()
                            .drawBehind {
                                translate(-origin.x, -origin.y) {
                                    drawBurst(burst, body, progress.value)
                                }
                            },
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawBurst(burst: ActiveBurst, body: Color, progress: Float) {
    val viewport = IntRect(
        left = burst.bounds.left - 1,
        top = burst.bounds.top - 1,
        right = burst.bounds.right + 1,
        bottom = burst.bounds.bottom + 1,
    )
    if (!viewport.overlaps(IntRect(0, 0, size.width.roundToInt(), size.height.roundToInt()))) return

    val center = Offset(
        burst.bounds.left + burst.bounds.width / 2f,
        burst.bounds.top + burst.bounds.height / 2f,
    )
    val ripple = shockwavePose(progress)
    if (ripple.alpha > 0.01f) {
        drawBubbleRipple(burst, body, center, ripple)
    }

    val edge = max(0.9f, burst.bounds.height * 0.018f)
    val ghost = ghostPose(progress)
    if (ghost.alpha > 0.01f) {
        drawBubbleGhost(burst, body, center, ghost)
    }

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

/** The swelling bubble, its flash and the soft halo the pop leaves on its face. */
private fun DrawScope.drawBubbleGhost(
    burst: ActiveBurst,
    body: Color,
    center: Offset,
    pose: BurstGhostPose,
) {
    val path = roundedRectPath(burst, center, pose.scale)
    drawPath(path, body.copy(alpha = pose.alpha))
    // A glass edge: the bubble that is about to break has to look like the one the row drew. It
    // fades in as the bubble swells, so the frame the row leaves is still the plain bubble.
    drawPath(
        path,
        lerp(body, Color.White, 0.55f).copy(alpha = 0.45f * pose.rim * pose.alpha),
        style = Stroke(width = max(1f, burst.bounds.height * 0.012f)),
    )
    if (pose.flash > 0.01f) {
        drawPath(path, Color.White.copy(alpha = 0.42f * pose.flash * pose.alpha))
        val halo = max(burst.bounds.width, burst.bounds.height) * 0.72f * pose.scale
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.30f * pose.flash * pose.alpha),
                    Color.Transparent,
                ),
                center = center,
                radius = halo,
            ),
            radius = halo,
            center = center,
        )
    }
}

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
            width = (burst.bounds.height * 0.03f * (1f - (pose.expansion - 1f) * 2f)).coerceAtLeast(0.8f),
        ),
    )
}

private fun DrawScope.drawShard(shard: BurstShard, pose: BurstShardPose, body: Color, edge: Float) {
    // The bubble's own light survives the break: a piece from its top-left is lighter than one from
    // its bottom-right, which is what makes the shards read as the same object coming apart. The
    // shading only appears once a piece is loose — at rest the shards have to look like one bubble,
    // not like a mosaic.
    val tint = pose.tint * pose.loose
    val fill = if (tint >= 0f) {
        lerp(body, Color.White, tint * 0.34f)
    } else {
        lerp(body, Color.Black, -tint * 0.22f)
    }
    withTransform({
        translate(pose.translateX, pose.translateY)
        if (pose.rotation != 0f) rotate(degrees = pose.rotation * DEGREES_PER_RADIAN, pivot = shard.pivot)
        if (pose.scale != 1f) scale(pose.scale, pose.scale, shard.pivot)
    }) {
        drawPath(shard.path, fill.copy(alpha = pose.alpha))
        if (shard.isShell) {
            drawPath(
                shard.path,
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
    val covered = shards.sumOf { shard -> polygonArea(shard.points) }
    return (covered / area).toFloat().coerceIn(0f, 1f)
}

private fun polygonArea(points: List<Offset>): Double {
    if (points.size < 3) return 0.0
    var sum = 0.0
    for (index in points.indices) {
        val a = points[index]
        val b = points[(index + 1) % points.size]
        sum += a.x.toDouble() * b.y - b.x.toDouble() * a.y
    }
    return kotlin.math.abs(sum) / 2.0
}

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

/**
 * How far the rounded rectangle's boundary is from its centre along [angle].
 *
 * The bubble's outline is convex, so a short binary search on the inside test is exact enough to
 * cut pieces that tile it without gaps — and it is evaluated once per piece when the burst is
 * created, never per frame.
 */
private fun boundaryDistance(angle: Float, halfWidth: Float, halfHeight: Float, corner: Float): Float {
    var low = 0f
    var high = sqrt(halfWidth * halfWidth + halfHeight * halfHeight) + 1f
    val cos = cos(angle)
    val sin = sin(angle)
    repeat(BOUNDARY_STEPS) {
        val middle = (low + high) / 2f
        if (insideRoundedRect(cos * middle, sin * middle, halfWidth, halfHeight, corner)) {
            low = middle
        } else {
            high = middle
        }
    }
    return low
}

private fun insideRoundedRect(x: Float, y: Float, halfWidth: Float, halfHeight: Float, corner: Float): Boolean {
    if (abs(x) > halfWidth || abs(y) > halfHeight) return false
    val innerX = abs(x) - (halfWidth - corner)
    val innerY = abs(y) - (halfHeight - corner)
    if (innerX <= 0f || innerY <= 0f) return true
    return innerX * innerX + innerY * innerY <= corner * corner
}

/** Progress of [progress] through the window [start]..[end], clamped to 0..1. */
private fun phaseBetween(progress: Float, start: Float, end: Float, from: Float = 0f): Float {
    if (end <= start) return if (progress >= end) 1f else 0f
    return ((progress - start) / (end - start)).coerceIn(from, 1f)
}

private const val BURST_MIN_PIECES = 8
private const val BURST_MAX_PIECES = 14
private const val BURST_MAX_DROPS = 14
private const val BURST_SPECKS = 12
private const val BURST_STAGGER_MS = 35L

/** The window the bubble swells in, and the moment it is gone and the pieces are loose. */
private const val GHOST_SWELL_END = 0.11f
private const val GHOST_GONE = 0.19f
private const val GHOST_SWELL = 0.14f
private const val GHOST_BURST_GROWTH = 0.06f
private const val GHOST_FLASH = 0.55f

/** The pieces: they start just after the swell, and the last dust settles at the very end. */
private const val SHARD_START = 0.08f
private const val SHARD_END = 0.94f
private const val DROP_START = 0.1f
private const val DROP_END = 0.86f
private const val SPECK_START = 0.14f
private const val SPECK_END = 1f

private const val SHOCK_START = 0.1f
private const val SHOCK_END = 0.52f
private const val SHOCK_EXPANSION = 0.42f
private const val SHOCK_ALPHA = 0.5f

private const val BOUNDARY_STEPS = 16
private const val DEGREES_PER_RADIAN = 180f / PI.toFloat()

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
