@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_friend_search
import com.metoly.metochat.feature.groups.impl.resources.groups_search_clear
import com.metoly.metochat.feature.groups.impl.resources.groups_selected_count
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The parts the group sheets share: headers, feedback, the friend search box and the name rules. */

/** How much of the screen a sheet with a list takes: nearly all, leaving the page visible above. */
internal const val SHEET_CONTENT_HEIGHT = 0.92f

/** The longest a group name may be (the server enforces the same). */
internal const val MAX_GROUP_NAME_LENGTH = 64

internal val GroupNameInputTransformation: InputTransformation = InputTransformation.maxLength(MAX_GROUP_NAME_LENGTH)

internal val GroupNameKeyboardOptions: KeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.Words,
    imeAction = ImeAction.Done,
)

/**
 * A sheet's feedback, inside the sheet. A modal sheet covers the screen's toast host. An error
 * while a sheet is open (a photo that cannot be uploaded, a name that cannot be saved) is
 * therefore drawn over the bottom edge of the sheet it belongs to. Only the sheet on top hosts
 * [state], so the haptic tick of a toast plays once.
 */
@Composable
internal fun BoxScope.GroupSheetToast(state: MetoToastState) {
    MetoToastHost(
        state = state,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
    )
}

/**
 * Reports what a friend search box settled on; the keystrokes stay in the field (R-PERF-10) and the
 * ViewModel hears one query per pause — that query is what the server searches for.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun FriendQueryEffect(state: TextFieldState, onAction: (GroupsAction) -> Unit) {
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .map(MetoUserSearch::normalize)
            .distinctUntilChanged()
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS.milliseconds)
            .collect { query -> onAction(GroupsAction.FriendQueryChanged(query)) }
    }
}

@Composable
internal fun FriendSearchField(state: TextFieldState, enabled: Boolean) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    MetoTextField(
        state = state,
        label = stringResource(Res.string.groups_friend_search),
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        leadingIcon = MetoIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { dismissKeyboard() },
        trailingIcon = if (hasText) {
            {
                IconButton(onClick = { state.clearText() }) {
                    Icon(
                        painter = painterResource(MetoIcons.Cancel),
                        contentDescription = stringResource(Res.string.groups_search_clear),
                    )
                }
            }
        } else {
            null
        },
    )
}

/** The quiet caption over the friend tiles (as over every group of tiles), with the count of picks in a pill. */
@Composable
internal fun FriendPickerHeader(title: String, selectedCount: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                text = stringResource(Res.string.groups_selected_count, selectedCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            )
        }
    }
}

@Composable
internal fun GroupSheetHeader(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
