@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.keyboard.DismissKeyboardOnDispose
import com.metoly.metochat.core.designsystem.theme.LocalThemeTransitionController
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.MetoThemeTransitionPlane
import com.metoly.metochat.core.designsystem.theme.SystemBarsEffect
import org.jetbrains.compose.resources.DrawableResource

/**
 * One button of a [MetoAlertDialog].
 *
 * @property loading The action runs: the button shows a spinner in place of its label, and the
 *   dialog can neither be dismissed nor asked again until it ends (R-FB-6).
 * @property isDestructive The action takes something away: the button is drawn in the error
 *   color, as the tiles of such actions are.
 */
@Immutable
public class MetoDialogAction(
    public val text: String,
    public val onClick: () -> Unit,
    public val enabled: Boolean = true,
    public val loading: Boolean = false,
    public val isDestructive: Boolean = false,
)

/**
 * The app's dialog (R-COMP-52): a glass card over the screen — Material 3 liquid glass of the
 * whole graph's capture, as the modal sheets and menus in their own windows wear it, frosted
 * where that cannot be drawn, opaque without a backdrop — never Material's `AlertDialog`. In
 * the card, the subject's [icon] sits in its lit disc ([MetoIconDisc], in [tint]: the error color
 * for something taken away, or a subject's own color otherwise) above the question as the [title],
 * what it means as the [body], and whatever the dialog asks for ([content]: a field or choices).
 * Below that, the answers are the app's full-width buttons stacked: the [confirm] filled (in
 * [tint]'s family, or error when destructive), [alternatives] tonal, and [dismiss] quiet and last,
 * so the safe way out is always the same button in the same place.
 *
 * The card grows out of the center on the motion scheme's spatial spring when it appears
 * (R-COMP-24). A tap outside the card and the back gesture dismiss it; both are refused while an
 * action [MetoDialogAction.loading] runs. The dialog is another window over the layer that opened
 * it, so it hosts that layer's toasts ([LocalMetoToastState]) over its bottom edge, as the modal
 * sheet does (R-COMP-43), and its content is one toast layer deeper.
 *
 * @param tint The subject's color: the disc's light and, when [confirm] is not destructive, the
 *   confirm button's.
 * @param confirm The action the dialog is for; `null` for a dialog whose choices are its [content].
 * @param alternatives Further answers between [confirm] and [dismiss] (a second way to delete).
 * @param dismiss The way out, named ("Cancel", "Keep editing"); it also answers a tap outside.
 */
@Composable
public fun MetoAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: DrawableResource? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    confirm: MetoDialogAction? = null,
    alternatives: List<MetoDialogAction> = emptyList(),
    dismiss: MetoDialogAction? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val isBusy = confirm?.loading == true || dismiss?.loading == true || alternatives.any { it.loading }
    val dismissIfAllowed = { if (!isBusy) onDismissRequest() }
    // Read where the dialog is opened: the toasts of the layer it covers, and how deep that layer is.
    val coveredToasts = LocalMetoToastState.current
    val layer = LocalMetoToastLayer.current + 1
    Dialog(
        onDismissRequest = dismissIfAllowed,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val transitionController = LocalThemeTransitionController.current
        val targetBarsDark = MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE
        SystemBarsEffect(darkTheme = transitionController?.barsDarkTheme ?: targetBarsDark)
        // The dialog's field takes focus with it when the card goes; the keyboard would stay over
        // the screen underneath (a tap outside, a back gesture) unless it is dismissed here.
        DismissKeyboardOnDispose()
        CompositionLocalProvider(LocalMetoToastLayer provides layer) {
            Box(
                // A tap outside the card dismisses (no semantics of its own: the card has them).
                modifier = Modifier.fillMaxSize().pointerInput(isBusy) { detectTapGestures { dismissIfAllowed() } },
                contentAlignment = Alignment.Center,
            ) {
                MetoAlertDialogCard(
                    title = title,
                    body = body,
                    icon = icon,
                    tint = tint,
                    confirm = confirm,
                    alternatives = alternatives,
                    dismiss = dismiss,
                    content = content,
                    modifier = modifier,
                )
                if (coveredToasts != null) {
                    // Over the scrim, not the card: the card is small and its buttons must stay clear.
                    CompositionLocalProvider(LocalMetoBackdropState provides null) {
                        MetoToastHost(
                            state = coveredToasts,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The card as it stands in the window, without the window: internal so a preview can show it
 * (R-COMP-40) — a dialog's own window never renders in a preview.
 */
@Composable
internal fun MetoAlertDialogCard(
    title: String,
    body: String?,
    icon: DrawableResource?,
    tint: Color,
    confirm: MetoDialogAction?,
    alternatives: List<MetoDialogAction>,
    dismiss: MetoDialogAction?,
    content: (@Composable ColumnScope.() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val isBusy = confirm?.loading == true || dismiss?.loading == true || alternatives.any { it.loading }
    DialogCard(title = title, modifier = modifier) {
        DialogBody(
            title = title,
            body = body,
            icon = icon,
            tint = tint,
            confirm = confirm,
            alternatives = alternatives,
            dismiss = dismiss,
            isBusy = isBusy,
            content = content,
        )
    }
}

/** The glass card, grown out of the center as it appears; taps on it stay on it. */
@Composable
private fun DialogCard(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { isShown = true }
    val appearance by animateFloatAsState(
        targetValue = if (isShown) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "dialogAppearance",
    )
    val cardShape = MaterialTheme.shapes.extraLarge
    MetoThemeTransitionPlane(
        modifier = modifier
            .padding(horizontal = MetoSpacing.xl, vertical = MetoSpacing.xl)
            .imePadding()
            .widthIn(max = DialogMaxWidth)
            .fillMaxWidth()
            .graphicsLayer {
                val scale = lerp(APPEARANCE_START_SCALE, 1f, appearance)
                scaleX = scale
                scaleY = scale
                alpha = appearance
            },
        clipShape = cardShape,
    ) {
        MetoGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = title },
            shape = cardShape,
            tint = MetoGlassDefaults.chromeTint,
            fullyBlurred = true,
            useOverlayBackdrop = true,
        ) {
            content()
        }
    }
}

/** The disc, the texts, the content and the buttons, in one scrolling column. */
@Composable
private fun DialogBody(
    title: String,
    body: String?,
    icon: DrawableResource?,
    tint: Color,
    confirm: MetoDialogAction?,
    alternatives: List<MetoDialogAction>,
    dismiss: MetoDialogAction?,
    isBusy: Boolean,
    content: (@Composable ColumnScope.() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(MetoSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (icon != null) {
            MetoIconDisc(icon = icon, tint = tint, size = DialogDiscSize)
            Spacer(Modifier.height(MetoSpacing.xs))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (body != null) {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (content != null) {
            Spacer(Modifier.height(MetoSpacing.xs))
            content()
        }
        if (confirm != null || alternatives.isNotEmpty() || dismiss != null) {
            Spacer(Modifier.height(MetoSpacing.md))
            DialogButtons(confirm, alternatives, dismiss, tint, isBusy)
        }
    }
}

/** A dialog is narrower than a form: a question, not a page. */
private val DialogMaxWidth: Dp = 360.dp

/** The header disc: larger than a tile's, as the Profile header's avatar is larger than a row's. */
private val DialogDiscSize: Dp = 56.dp

/** The card starts a little smaller than it ends, growing out of the center. */
private const val APPEARANCE_START_SCALE = 0.92f
