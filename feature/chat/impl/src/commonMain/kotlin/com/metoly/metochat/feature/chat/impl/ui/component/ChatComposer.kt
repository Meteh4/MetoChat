package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoMessageField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_send
import com.metoly.metochat.feature.chat.impl.resources.chat_input_placeholder
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val MessageInputTransformation: InputTransformation = InputTransformation.maxLength(MessageValidator.MAX_LENGTH)

/**
 * Message field and send button. The text stays in [state] (R-PERF-10): typing recomposes only
 * this composable, and [onHasTextChanged] reports edits (for the typing indicator) without
 * putting the text into the ViewModel state.
 */
@Composable
internal fun ChatComposer(
    state: TextFieldState,
    onSend: (text: String) -> Unit,
    onHasTextChanged: (hasText: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canSend by remember(state) { derivedStateOf { state.text.isNotBlank() } }
    val currentOnHasTextChanged by rememberUpdatedState(onHasTextChanged)

    LaunchedEffect(state) {
        // Every edit counts (typing heartbeat), not only blank/non-blank switches.
        snapshotFlow { state.text.toString() }
            .distinctUntilChanged()
            .drop(1)
            .collect { text -> currentOnHasTextChanged(text.isNotBlank()) }
    }

    Row(
        modifier = modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.Bottom,
    ) {
        MetoMessageField(
            state = state,
            placeholder = stringResource(Res.string.chat_input_placeholder),
            inputTransformation = MessageInputTransformation,
            modifier = Modifier.weight(1f),
        )
        FilledIconButton(
            onClick = {
                onSend(state.text.toString())
                state.clearText()
            },
            enabled = canSend,
            // Centers the 40dp button on the 56dp single-line field while the field grows upwards.
            modifier = Modifier.padding(bottom = MetoSpacing.sm),
        ) {
            Icon(painter = painterResource(MetoIcons.Send), contentDescription = stringResource(Res.string.chat_action_send))
        }
    }
}
