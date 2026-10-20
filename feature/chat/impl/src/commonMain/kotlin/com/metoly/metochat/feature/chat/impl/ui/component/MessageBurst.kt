@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.matchParentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntRect
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One round piece of a bursting bubble: where it starts inside the bubble, how far it flies, and
 * how big it is. [BurstFragment.pose] maps the burst's progress onto the piece, so the whole
 * scatter is plain math over one animated progress (R-MOT-7).
 */
internal data class BurstFragment(
    val originX: Float,
    val originY: Float,
    val travelX: Float,
    val travelY: Float,
    val radius: Float,
    /** Fraction of the burst this piece waits out (0..0.2), so the pop comes in waves. */
    val delay: Float,
    /** Pixels the piece floats up over the burst — round pieces drift like small bubbles. */
    val lift: Float,
    /** The piece's own starting opacity (0.85..1): the spray is never a flat sheet. */
    val alpha: Float,
)

/** A piece's position, size and opacity at one moment of the burst. */
internal class BurstPose(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/** The piece's pose at [progress] (0 at the bubble, 1 when the burst has fully dissolved). */
internal fun BurstFragment.pose(progress: Float): BurstPose {
    val p = if (delay >= 1f) 1f else ((progress - delay) / (1f - delay)).coerceIn(0f, 1f)
    return BurstPose(
        x = originX + travelX * p,
        y = originY + travelY * p - lift * p,
        radius = radius * (1f - p * p),
        alpha = alpha * (1f - p),
    )
}

/** How many pieces a burst breaks into: more for bigger bubbles, within [BURST_MIN_PIECES]. */
internal fun burstPieceCount(bounds: IntRect): Int {
    val span = minOf(bounds.width, bounds.height).toFloat()
    return (BURST_MIN_PIECES + (span / 48f).toInt()).coerceIn(BURST_MIN_PIECES, BURST_MAX_PIECES)
}

/**
 * The pieces a bubble of [bounds] breaks into when it is deleted. Fully deterministic in the
 * message's [key]: the same deletion always bursts the same way, and tests can pin it. Pieces
 * start spread over the bubble's body and fly away from its center with a random spread, so the
 * spray reads as the bubble coming apart rather than a firework drawn over it.
 */
internal fun burstFragments(key: String, bounds: IntRect): List<BurstFragment> {
    val die = BurstDie(dieOf(key))
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    val centerX = bounds.left + width / 2f
    val centerY = bounds.top + height / 2f
    val span = minOf(width, height)
    return List(burstPieceCount(bounds)) {
        val originX = bounds.left + die.range(0.12f, 0.88f) * width
        val originY = bounds.top + die.range(0.15f, 0.85f) * height
        val angle = atan2(originY - centerY, originX - centerX) + die.range(-0.9f, 0.9f)
        val distance = maxOf(width, height) * die.range(0.22f, 0.55f)
        BurstFragment(
            originX = originX,
            originY = originY,
            travelX = cos(angle) * distance,
            travelY = sin(angle) * distance,
            radius = span * die.range(0.055f, 0.125f),
            delay = die.range(0f, 0.18f),
            lift = height * die.range(0.05f, 0.22f),
            alpha = die.range(0.85f, 1f),
        )
    }
}

/** A row the burst layer may pop when it is deleted. */
internal class BurstRow(val key: String, val poppable: Boolean, val isMine: Boolean)

/** A bubble mid-burst: its last bounds, its pieces and the color they are drawn in. */
internal class ActiveBurst(
    val id: String,
    val isMine: Boolean,
    val bounds: IntRect,
    val fragments: List<BurstFragment>,
    /** Multi-deletions pop one bubble after another (R-MOT-5). */
    val staggerMs: Long,
)

/**
 * One-shot bookkeeping for bubbles burst by deletion. Rows keep their last bounds as the list
 * lays out and scrolls; a message row that vanishes from [update] bursts at those bounds exactly
 * once. Like [MessageArrivals] the key bookkeeping is plain state — but [active] is snapshot
 * state on purpose: a burst starts *after* the row is gone, so the layer must recompose to host
 * its animation (arrivals are read in the same frame they are marked and never recompose).
 */
@Stable
internal class MessageBursts {
    /** Live bursts for the layer to draw; entries leave when their animation settles. */
    val active = mutableStateListOf<ActiveBurst>()

    private val bounds = mutableMapOf<String, IntRect>()
    private var previous: List<BurstRow> = emptyList()
    private var spawns = 0

    /** Records where a row last laid out, in the list's coordinates. */
    fun track(key: String, rect: IntRect) {
        bounds[key] = rect
    }

    /** Spawns bursts for poppable rows that vanished since the last [update]. */
    fun update(rows: List<BurstRow>) {
        val previous = this.previous
        this.previous = rows
        if (previous.isEmpty()) return
        val currentKeys = rows.mapTo(mutableSetOf()) { it.key }
        var stagger = 0
        for (row in previous) {
            if (row.key in currentKeys || !row.poppable) continue
            val at = bounds[row.key] ?: continue
            active += ActiveBurst(
                id = "${row.key}#${spawns++}",
                isMine = row.isMine,
                bounds = at,
                fragments = burstFragments(row.key, at),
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
 * The layer that draws bursting bubbles over the list: one `Animatable` per burst is the whole
 * choreography (R-MOT-7), and every pose is read in the draw phase (R-MOT-4). It is a plain
 * drawing canvas — a burst never touches the rows around it.
 */
@Composable
internal fun MessageBurstLayer(bursts: MessageBursts, modifier: Modifier = Modifier) {
    if (bursts.active.isEmpty()) return
    val motion = MaterialTheme.motionScheme
    Box(modifier) {
        bursts.active.forEach { burst ->
            key(burst.id) {
                val progress = remember { Animatable(0f) }
                val color = if (burst.isMine) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                LaunchedEffect(burst.id) {
                    if (burst.staggerMs > 0) delay(burst.staggerMs)
                    progress.animateTo(1f, motion.defaultSpatialSpec<Float>())
                    bursts.retire(burst.id)
                }
                Spacer(
                    Modifier
                        .matchParentSize()
                        .drawBehind { drawBurst(burst, color, progress.value) },
                )
            }
        }
    }
}

private fun DrawScope.drawBurst(burst: ActiveBurst, color: Color, progress: Float) {
    val viewport = IntRect(0, 0, size.width.roundToInt(), size.height.roundToInt())
    if (!burst.bounds.overlaps(viewport)) return
    for (fragment in burst.fragments) {
        val pose = fragment.pose(progress)
        if (pose.alpha <= 0f || pose.radius <= 0.5f) continue
        drawCircle(
            color = color.copy(alpha = color.alpha * pose.alpha),
            radius = pose.radius,
            center = Offset(pose.x, pose.y),
        )
    }
}

private const val BURST_MIN_PIECES = 7
private const val BURST_MAX_PIECES = 14
private const val BURST_STAGGER_MS = 35L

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
