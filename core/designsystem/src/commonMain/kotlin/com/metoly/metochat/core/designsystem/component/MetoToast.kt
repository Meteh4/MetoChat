@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
 * What a toast offers besides its news: one short action, such as the way back from something the
 * user just did ("Undo"). It is nullable on purpose — most toasts only report, and a toast that
 * carries an action stays long enough to be tapped (see [MetoToastState.show]).
 *
 * @param label the action's text, from `composeResources` like every other string (R-LANG-3).
 * @param onAction what the tap does. The toast closes as it runs, so the action is never taken twice.
 */
@Immutable
public class MetoToastAction(
    public val label: String,
    public val onAction: () -> Unit,
)

/**
 * Short, non-interactive feedback message (toast) shown by [MetoToastHost].
 *
 * One state may be hosted on several layers at once — a screen and the modal sheet open over it
 * (see [LocalMetoToastState]) — and only the **topmost** host draws and plays its toasts. A toast
 * is never hidden under a sheet, and its haptic plays once. The topmost host is the one on the
 * deepest layer ([LocalMetoToastLayer]); on one layer, the host composed last, which is drawn over
 * the others.
 */
@Stable
public class MetoToastState {

    internal var current: MetoToastMessage? by mutableStateOf(null)
        private set

    private val mutex = Mutex()
    private var nextId = 0L

    /** The hosts showing this state, in the order they appeared. */
    private val hosts = mutableStateListOf<MetoToastHostHandle>()

    internal fun attach(host: MetoToastHostHandle) {
        hosts += host
    }

    internal fun detach(host: MetoToastHostHandle) {
        hosts -= host
    }

    /** Whether [host] is the one that draws this state's toasts now. */
    internal fun isTopmost(host: MetoToastHostHandle): Boolean {
        var topmost: MetoToastHostHandle? = null
        for (candidate in hosts) {
            if (topmost == null || candidate.layer >= topmost.layer) topmost = candidate
        }
        return topmost === host
    }

    /**
     * Shows [message] for [duration] (longer for errors, and longer still when it carries an
     * [action], which the user has to be able to reach). Calls are queued, so rapid messages are
     * shown one after another.
     */
    public suspend fun show(
        message: String,
        kind: MetoToastKind = MetoToastKind.Info,
        action: MetoToastAction? = null,
        duration: Duration = when {
            kind == MetoToastKind.Error -> ERROR_DURATION
            action != null -> ACTION_DURATION
            else -> DEFAULT_DURATION
        },
    ) {
        mutex.withLock {
            val toast = MetoToastMessage(id = nextId++, text = message, kind = kind, action = action)
            current = toast
            try {
                delay(duration)
            } finally {
                if (current === toast) current = null
            }
        }
    }

    /** Closes the toast without waiting for its duration (the action was taken). */
    internal fun dismiss() {
        current = null
    }

    private companion object {
        val DEFAULT_DURATION: Duration = 2_500.milliseconds
        val ERROR_DURATION: Duration = 4_000.milliseconds

        /** Long enough to read and reach the action with a thumb, short enough to stay a toast. */
        val ACTION_DURATION: Duration = 5_000.milliseconds
    }
}

/** A message currently displayed by [MetoToastState]. Identity-based on purpose: equal texts are distinct toasts. */
internal class MetoToastMessage(
    val id: Long,
    val text: String,
    val kind: MetoToastKind,
    val action: MetoToastAction? = null,
)

/** One [MetoToastHost] of a state and the layer it is on; identity is the host's. */
internal class MetoToastHostHandle(val layer: Int)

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
 *
 * When [state] is hosted on several layers, only the topmost host shows it (see [MetoToastState]):
 * a host under an open modal sheet stays empty while the sheet hosts the same state, and takes the
 * toast back when the sheet closes.
 */
@Composable
public fun MetoToastHost(
    state: MetoToastState,
    modifier: Modifier = Modifier,
) {
    val layer = LocalMetoToastLayer.current
    val handle = remember(layer) { MetoToastHostHandle(layer) }
    DisposableEffect(state, handle) {
        state.attach(handle)
        onDispose { state.detach(handle) }
    }
    val isTopmost by remember(state, handle) { derivedStateOf { state.isTopmost(handle) } }
    val haptics = rememberMetoHaptics()
    val current = state.current
    LaunchedEffect(current) {
        // The host on top when the toast appears plays it; a host taking it over later does not.
        if (!isTopmost) return@LaunchedEffect
        when (current?.kind) {
            MetoToastKind.Success -> haptics.success()
            MetoToastKind.Error -> haptics.error()
            MetoToastKind.Info, null -> Unit
        }
    }
    AnimatedContent(
        targetState = if (isTopmost) current else null,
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
            MetoToastPill(
                text = toast.text,
                kind = toast.kind,
                action = toast.action,
                onAction = {
                    state.dismiss()
                    toast.action?.onAction?.invoke()
                },
            )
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
    action: MetoToastAction? = null,
    onAction: () -> Unit = {},
) {
    // The hosting layer's own backdrop first (see MetoToastHost): the graph's capture is only
    // consumable from another window, and inside the graph it would leave the pill transparent.
    val backdrop = LocalMetoBackdropState.current ?: LocalMetoOverlayBackdropState.current
    CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
        MetoToastGlass(text = text, kind = kind, action = action, onAction = onAction, modifier = modifier)
    }
}

@Composable
private fun MetoToastGlass(
    text: String,
    kind: MetoToastKind,
    action: MetoToastAction?,
    onAction: () -> Unit,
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
            // The action is the toast's last word: text beside the message on the same line, so the
            // pill stays the size it always was and the tap is where the thumb already is.
            action?.let { toastAction ->
                TextButton(
                    onClick = onAction,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                    contentPadding = PaddingValues(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
                    modifier = Modifier.heightIn(min = MetoSpacing.touchTarget),
                ) {
                    Text(text = toastAction.label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private val ToastIconSize = 20.dp

private fun MetoToastKind.icon(): DrawableResource? = when (this) {
    MetoToastKind.Info -> null
    MetoToastKind.Success -> MetoIcons.CheckCircle
    MetoToastKind.Error -> MetoIcons.Error
}
