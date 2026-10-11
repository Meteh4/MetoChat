package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The app's modal bottom sheet, with a liquid-glass surface over the screen beneath it.
 *
 * Uses the whole-screen overlay backdrop so the glass remains connected when Material presents
 * the sheet in a separate window. Android versions without runtime glass shaders use the same
 * frosted-blur fallback as the other glass surfaces; without a backdrop it falls back to a solid
 * theme surface for legibility. The drag handle is drawn inside the glass surface to keep the
 * treatment continuous across the top edge.
 *
 * @param onDismissRequest Called when the user dismisses the sheet.
 * @param modifier Modifier applied to the Material bottom sheet.
 * @param sheetState Controls the sheet's expansion and dismissal.
 * @param content Sheet content, laid out in Material's [ColumnScope].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun MetoGlassModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = BottomSheetDefaults.ExpandedShape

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
        MetoGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            tint = MetoGlassDefaults.chromeTint,
            fullyBlurred = true,
            useOverlayBackdrop = true,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    BottomSheetDefaults.DragHandle()
                }
                content()
            }
        }
    }
}
