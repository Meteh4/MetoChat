@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/**
 * One reaction on its way from the emoji that was tapped to the chip that will carry it.
 *
 * The picker is its own window on Android and the chip's row clips its content, so the flight
 * cannot be the chip itself: a ghost chip is drawn over the list, in window coordinates, and the
 * real chip stays invisible until the ghost arrives (R-MOT-9). The chip tells the flight where it
 * landed; the flight tells the chip when it may appear — and gives up on its own if either half
 * never happens, so a reaction can never be swallowed by a broken handoff.
 */
@Stable
internal class ReactionFlight(
    val id: Long,
    val emoji: String,
    /** Where the emoji that was tapped sat, in window coordinates. */
    val from: Offset,
) {
    /** Where the chip carrying this reaction was laid out, in window coordinates. */
    var to by mutableStateOf<Offset?>(null)
        private set

    /** True once the flight is over — landed, or given up — so a waiting chip shows itself. */
    var landed by mutableStateOf(false)
        private set

    private val startedAt = TimeSource.Monotonic.markNow()
    private var claimed = false

    /** How long ago the emoji was tapped; a flight that nobody took is stale by then. */
    val age get() = startedAt.elapsedNow()

    /** The chip takes the flight; only the first chip to ask gets it. */
    fun take(): Boolean {
        if (claimed) return false
        claimed = true
        return true
    }

    /**
     * The chip reports where it stands. Every report is kept: the chip settles onto its row while
     * the ghost is already in the air, and the ghost has to end up on the chip, not on the frame
     * the chip happened to be laid out in first.
     */
    fun aim(at: Offset) {
        to = at
    }

    /** Ends the flight wherever it is; a chip waiting for it stops waiting. */
    fun release() {
        landed = true
    }
}

/**
 * The flights in the air, shared by the picker (which launches one when an emoji is tapped), the
 * chips (which claim one and report where they landed) and the layer (which draws the ghost).
 *
 * Plain state, like [MessageBursts]: the list changes when a flight starts or ends, and the poses
 * are read in the layer phase.
 */
@Stable
internal class ReactionFlights {
    /** Flights the layer should draw, oldest first. */
    val active = mutableStateListOf<ReactionFlight>()

    private var nextId = 0L

    /** Starts a flight from the tapped emoji, in window coordinates. */
    fun launch(emoji: String, from: Offset) {
        // A flight nobody claimed in the last few seconds is stale; never let them pile up.
        active.removeAll { it.age > STALE_FLIGHT }
        active += ReactionFlight(nextId++, emoji, from)
    }

    /** The newest unclaimed flight for [emoji], if there is one. */
    fun take(emoji: String): ReactionFlight? {
        val flight = active.lastOrNull { it.emoji == emoji && it.age <= STALE_FLIGHT } ?: return null
        return if (flight.take()) flight else null
    }

    /** Drops a finished (or abandoned) flight. */
    fun retire(flight: ReactionFlight) {
        active.remove(flight)
    }
}

/** The flights in the air for the current subtree; `null` where reactions are not animated. */
internal val LocalReactionFlights = staticCompositionLocalOf<ReactionFlights?> { null }

/** A flight that nobody claimed by now is not going to be: the chip it belonged to is gone. */
private val STALE_FLIGHT = 3.seconds

/** How long the layer waits for the chip to appear and report where it landed. */
private const val TARGET_WAIT_MILLIS = 400L

/** The most a chip may stay invisible waiting for its ghost: cover both waits and the flight. */
internal const val FLIGHT_HOLD_MILLIS = 700L

/** How high the ghost arcs over the message it is landing on. */
private val GhostArc = MetoSpacing.xl

/** The stretch of the flight over which the ghost comes out from under the picker. */
private const val GhostFadeStart = 0.04f

/** …and by here it is fully drawn. */
private const val GhostFadeEnd = 0.3f

/**
 * Draws the ghost chips that carry a reaction from the picker to its bubble.
 *
 * The layer lives with the rows, in window coordinates, and paints over them: the ghost is a chip of
 * the same size that lifts off the emoji, arcs over the message and settles exactly where the real
 * chip is laid out. It never takes a pointer event, and once the flight is over the real chip (which
 * has been waiting, invisible) fades in on the same spot.
 *
 * With reduce motion on, nothing flies: the chip is released immediately and appears on its own.
 */
@Composable
internal fun ReactionFlightLayer(flights: ReactionFlights, modifier: Modifier = Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val reduceMotion = rememberMetoReduceMotion()
    // Read here, in composition: a spec built from the theme cannot be built inside a coroutine.
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val active = flights.active
    Box(
        modifier
            .clipToBounds()
            .onGloballyPositioned { coordinates -> origin = coordinates.boundsInWindow().topLeft },
    ) {
        active.forEach { flight ->
            key(flight.id) {
                // Only the fact that the chip has reported is read in composition; where it
                // reported is read in the layer phase, so a flight is not recomposed per scroll
                // pixel (R-MOT-4).
                val hasTarget by remember(flight) { derivedStateOf { flight.to != null } }
                if (reduceMotion) {
                    // Nothing is flown: the chip is told it may show itself at once, and the
                    // reaction is simply there (R-MOT-8).
                    LaunchedEffect(flight.id) {
                        flight.release()
                        flights.retire(flight)
                    }
                } else if (!hasTarget) {
                    // The chip has not been laid out yet — and may never be, if the message is not
                    // on screen. Nobody is coming to land, so let the chip go.
                    LaunchedEffect(flight.id) {
                        delay(TARGET_WAIT_MILLIS.milliseconds)
                        if (flight.to == null) {
                            flight.release()
                            flights.retire(flight)
                        }
                    }
                } else {
                    val progress = remember { Animatable(0f) }
                    // Keyed on the flight alone: the target keeps moving as the chip settles, and
                    // a re-keyed animation would restart from the emoji.
                    LaunchedEffect(flight.id) {
                        progress.animateTo(1f, spec)
                        flight.release()
                        flights.retire(flight)
                    }
                    GhostChip(
                        emoji = flight.emoji,
                        from = flight.from,
                        to = { flight.to ?: flight.from },
                        origin = origin,
                        progress = { progress.value },
                    )
                }
            }
        }
    }
}

/**
 * The chip in the air: the real chip's shape, drawn at the interpolated point between the tap and
 * the slot, with a shallow arc so it reads as being carried over the message rather than sliding
 * along it. Everything is read in the layer phase (R-MOT-4).
 */
@Composable
private fun GhostChip(
    emoji: String,
    from: Offset,
    to: () -> Offset,
    origin: Offset,
    progress: () -> Float,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .graphicsLayer {
                val flown = progress()
                val target = to()
                val x = from.x + (target.x - from.x) * flown
                val y = from.y + (target.y - from.y) * flown - sin(flown * PI.toFloat()) * GhostArc.toPx()
                translationX = x - origin.x - size.width / 2f
                translationY = y - origin.y - size.height / 2f
                // The first stretch of the arc is behind the sheet (its own window on Android, and
                // the scrim over this one everywhere else), so the chip fades in as it comes out.
                alpha = ((flown - GhostFadeStart) / (GhostFadeEnd - GhostFadeStart)).coerceIn(0f, 1f)
            }
            .clip(RoundedCornerShape(percent = 50))
            .background(colors.surfaceContainerHighest)
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
    ) {
        Text(
            text = emoji,
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
        )
    }
}
