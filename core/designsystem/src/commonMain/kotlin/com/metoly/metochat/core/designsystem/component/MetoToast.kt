package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** What a toast reports; it sets the icon, how long it stays and the haptic (PROJECT_RULES §11.7). */
public enum class MetoToastKind {
    /** Neutral information: no icon, no haptic. */
    Info,

    /** An explicit action succeeded (saved, copied, request sent): a check and a success haptic. */
    Success,

    /** Something failed: an error icon, an error haptic, and it stays longer to be read. */
    Error,
}

/**
 * Short, non-interactive feedback message (toast) shown by [MetoToastHost].
 * Works inside modal bottom sheets, where a screen-level snackbar would be hidden by the sheet.
 */
@Stable
public class MetoToastState {

    internal var current: MetoToastMessage? by mutableStateOf(null)
        private set

    private val mutex = Mutex()
    private var nextId = 0L

    /**
     * Shows [message] for [duration] (longer for errors). Calls are queued, so rapid messages are
     * shown one after another.
     */
    public suspend fun show(
        message: String,
        kind: MetoToastKind = MetoToastKind.Info,
        duration: Duration = if (kind == MetoToastKind.Error) ERROR_DURATION else DEFAULT_DURATION,
    ) {
        mutex.withLock {
            val toast = MetoToastMessage(id = nextId++, text = message, kind = kind)
            current = toast
            try {
                delay(duration)
            } finally {
                if (current === toast) current = null
            }
        }
    }

    private companion object {
        val DEFAULT_DURATION: Duration = 2_500.milliseconds
        val ERROR_DURATION: Duration = 4_000.milliseconds
    }
}

/** A message currently displayed by [MetoToastState]. Identity-based on purpose: equal texts are distinct toasts. */
internal class MetoToastMessage(val id: Long, val text: String, val kind: MetoToastKind)

@Composable
public fun rememberMetoToastState(): MetoToastState = remember { MetoToastState() }

/**
 * Displays the toasts of [state] as a glass pill. Place it where the toast should appear (usually
 * bottom-center), as the last child of its layer: a toast is feedback on everything else, so
 * nothing should be drawn over it.
 *
 * The pill blurs the backdrop of the layer that hosts it ([LocalMetoBackdropState]): the content
 * the toast floats over, captured by the host's layer as a sibling drawn *before* the host
 * (R-COMP-42/43). A host inside a screen never gets the graph's own capture
 * ([LocalMetoOverlayBackdropState]): the toast is drawn inside that source, which glass cannot
 * consume, and the pill would be nothing but its text. Only a host in its own window — a modal
 * sheet — falls back to it. The pill is tinted like the other glass chrome that carries text, so
 * it stays readable over bright or busy content; with no backdrop at all it is an opaque pill.
 * Success and error toasts play their haptic as they appear.
 */
@Composable
public fun MetoToastHost(
    state: MetoToastState,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val current = state.current
    LaunchedEffect(current) {
        when (current?.kind) {
            MetoToastKind.Success -> haptics.success()
            MetoToastKind.Error -> haptics.error()
            MetoToastKind.Info, null -> Unit
        }
    }
    AnimatedContent(
        targetState = state.current,
        modifier = modifier,
        transitionSpec = {
            (fadeIn() + slideInVertically { height -> height / 2 }) togetherWith
                (fadeOut() + slideOutVertically { height -> height / 2 })
        },
        contentAlignment = Alignment.BottomCenter,
        contentKey = { it?.id },
        label = "MetoToast",
    ) { toast ->
        if (toast != null) {
            MetoToastPill(text = toast.text, kind = toast.kind)
        } else {
            Box(Modifier)
        }
    }
}

/**
 * The pill a toast is drawn in: glass over whatever the toast floats above, tinted like the other
 * glass chrome that carries text so the message stays readable over bright or busy content.
 *
 * Internal so a preview can show one still — [MetoToastHost] only draws a pill while a message is
 * queued, which a static preview never reaches.
 */
@Composable
internal fun MetoToastPill(
    text: String,
    kind: MetoToastKind,
    modifier: Modifier = Modifier,
) {
    // The hosting layer's own backdrop first (see MetoToastHost): the graph's capture is only
    // consumable from another window, and inside the graph it would leave the pill transparent.
    val backdrop = LocalMetoBackdropState.current ?: LocalMetoOverlayBackdropState.current
    CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
        MetoToastGlass(text = text, kind = kind, modifier = modifier)
    }
}

@Composable
private fun MetoToastGlass(
    text: String,
    kind: MetoToastKind,
    modifier: Modifier = Modifier,
) {
    MetoGlassSurface(
        modifier = modifier
            .widthIn(max = MetoSpacing.formMaxWidth)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = CircleShape,
        tint = MetoGlassDefaults.chromeTint,
        // Text over content that can be anything: blur all of it, like the message field.
        fullyBlurred = true,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = kind.icon()
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(ToastIconSize),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = if (icon == null) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

private val ToastIconSize = 20.dp

private fun MetoToastKind.icon(): DrawableResource? = when (this) {
    MetoToastKind.Info -> null
    MetoToastKind.Success -> MetoIcons.CheckCircle
    MetoToastKind.Error -> MetoIcons.Error
}
