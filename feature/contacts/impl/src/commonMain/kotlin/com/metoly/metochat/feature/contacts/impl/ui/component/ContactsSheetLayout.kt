package com.metoly.metochat.feature.contacts.impl.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

private const val SHEET_HEIGHT_FRACTION = 0.8f

/**
 * Common frame of the contacts bottom sheets: 80 % height, 16 dp padding, a title, and a toast
 * host inside the sheet (a screen-level toast would be hidden behind the modal sheet).
 */
@Composable
internal fun ContactsSheetLayout(
    title: String,
    toastState: MetoToastState,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth().fillMaxHeight(SHEET_HEIGHT_FRACTION)) {
        Column(modifier = Modifier.fillMaxSize().padding(MetoSpacing.lg)) {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            content()
        }
        MetoToastHost(
            state = toastState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        )
    }
}
