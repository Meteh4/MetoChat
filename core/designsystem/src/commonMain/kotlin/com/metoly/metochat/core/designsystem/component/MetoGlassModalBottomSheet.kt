@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.keyboard.DismissKeyboardOnDispose
import com.metoly.metochat.core.designsystem.theme.LocalThemeTransitionController
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.MetoThemeTransitionPlane
import com.metoly.metochat.core.designsystem.theme.SystemBarsEffect

/**
 * The app's modal bottom sheet, with a liquid-glass surface over the screen beneath it.
 *
 * Uses the whole-screen overlay backdrop so the glass remains connected when Material presents
 * the sheet in a separate window. Android versions without runtime glass shaders use the same
 * frosted-blur fallback as the other glass surfaces; without a backdrop it falls back to a solid
 * theme surface for legibility. The drag handle is drawn inside the glass surface to keep the
 * treatment continuous across the top edge.
 *
 * The sheet covers the layer under it, toasts included, so it hosts that layer's
 * [LocalMetoToastState] itself, over its bottom edge (R-COMP-43): a failure reported while the
 * sheet is open is seen on the sheet, and the layer takes its toasts back when the sheet closes.
 * The sheet's content is the backdrop of that pill (R-COMP-42). Content inside the sheet is one
 * modal layer deeper ([LocalMetoToastLayer]), so a host of its own in the sheet wins over the
 * screen's.
 *
 * @param onDismissRequest Called when the user dismisses the sheet.
 * @param modifier Modifier applied to the Material bottom sheet.
 * @param sheetState Controls the sheet's expansion and dismissal.
 * @param content Sheet content, laid out in Material's [ColumnScope].
 */
/**
 * Remembers a [SheetState] for [MetoGlassModalBottomSheet].
 */
// Material 3 1.12-alpha03 deprecates rememberModalBottomSheetState while ModalBottomSheet still expects this state.
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("DEPRECATION")
@Composable
public fun rememberMetoModalBottomSheetState(
    skipPartiallyExpanded: Boolean = false,
    confirmValueChange: (SheetValue) -> Boolean = { true },
): SheetState = rememberModalBottomSheetState(
    skipPartiallyExpanded = skipPartiallyExpanded,
    confirmValueChange = confirmValueChange,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun MetoGlassModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberMetoModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = BottomSheetDefaults.ExpandedShape
    // Read where the sheet is opened: the toasts of the layer it covers, and how deep that layer is.
    val coveredToasts = LocalMetoToastState.current
    val layer = LocalMetoToastLayer.current + 1

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = shape,
        containerColor = Color.Transparent,
        contentColor = colors.onSurface,
        tonalElevation = 0.dp,
        dragHandle = null,
    ) {
        // Dragged away, tapped away or closed from its own button: a field that was being typed in
        // goes with the sheet, and so does its keyboard (C4).
        DismissKeyboardOnDispose()
        val transitionController = LocalThemeTransitionController.current
        val targetBarsDark = colors.surface.luminance() < DARK_SURFACE_LUMINANCE
        SystemBarsEffect(darkTheme = transitionController?.barsDarkTheme ?: targetBarsDark)
        MetoThemeTransitionPlane(
            modifier = Modifier.fillMaxWidth(),
            clipShape = shape,
        ) {
            MetoGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = shape,
                tint = MetoGlassDefaults.chromeTint,
                fullyBlurred = true,
                useOverlayBackdrop = true,
            ) {
                CompositionLocalProvider(LocalMetoToastLayer provides layer) {
                    SheetBody(coveredToasts = coveredToasts, content = content)
                }
            }
        }
    }
}

/** The drag handle and the content in a column, with the covered layer's toasts over its bottom edge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetBody(
    coveredToasts: MetoToastState?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val contentBackdrop = rememberMetoBackdropState()
    Box(modifier = Modifier.fillMaxWidth()) {
        // The content is captured for the toast's glass only while a toast is shown over it.
        Column(modifier = Modifier.fillMaxWidth().metoBackdropSource(contentBackdrop)) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                BottomSheetDefaults.DragHandle()
            }
            content()
        }
        if (coveredToasts != null) {
            CompositionLocalProvider(LocalMetoBackdropState provides contentBackdrop) {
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
