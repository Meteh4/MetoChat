package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    /** Shows [message] for [duration]. Calls are queued, so rapid messages are shown one after another. */
    public suspend fun show(message: String, duration: Duration = DEFAULT_DURATION) {
        mutex.withLock {
            val toast = MetoToastMessage(id = nextId++, text = message)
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
    }
}

/** A message currently displayed by [MetoToastState]. Identity-based on purpose: equal texts are distinct toasts. */
internal class MetoToastMessage(val id: Long, val text: String)

@Composable
public fun rememberMetoToastState(): MetoToastState = remember { MetoToastState() }

/** Displays the toasts of [state]. Place it where the toast should appear (usually bottom-center). */
@Composable
public fun MetoToastHost(
    state: MetoToastState,
    modifier: Modifier = Modifier,
) {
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
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = MetoSpacing.xs,
                modifier = Modifier
                    .widthIn(max = MetoSpacing.formMaxWidth)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    text = toast.text,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.md),
                )
            }
        } else {
            Box(Modifier)
        }
    }
}
