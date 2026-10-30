@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.invite.UserInviteLink
import com.metoly.metochat.core.model.validation.UsernameValidationError
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_clear
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_load_more
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_error_nickname_blank
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_error_nickname_invalid
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_field_nickname
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_empty
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_empty_hint
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_more_hint
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_incoming_title
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_me_hint
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_search_hint
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** A bare handle or a complete invite link; the parser applies the stricter username limit. */
private val NicknameInputTransformation: InputTransformation =
    InputTransformation.maxLength(UserInviteLink.MAX_LENGTH)

/**
 * The signed-in user as a tile titled with their username — the thing friends find them by — that
 * copies it to the clipboard when tapped. The copy glyph at its end only says so: the whole tile is
 * the button (a button inside it would take the width the hint needs and answer presses on its
 * own, unlike the tile).
 */
@Composable
internal fun MyUsernameTile(me: ContactUi, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    UserTile(
        title = me.nickname,
        avatarUrl = me.avatarUrl,
        userId = me.id,
        modifier = modifier,
        supportingText = stringResource(Res.string.add_friend_me_hint),
        onClick = onCopy,
        trailing = {
            Icon(
                painter = painterResource(MetoIcons.ContentCopy),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = MetoSpacing.xs),
            )
        },
    )
}

/** The username to look for: ASCII only, no capitals or autocorrect, and the keyboard's search key submits. */
@Composable
internal fun UsernameSearchField(
    state: TextFieldState,
    error: UsernameValidationError?,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MetoTextField(
        state = state,
        label = stringResource(Res.string.add_friend_field_nickname),
        modifier = modifier,
        supportingText = stringResource(Res.string.add_friend_search_hint),
        errorText = error?.let { stringResource(it.message()) },
        leadingIcon = MetoIcons.AlternateEmail,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Search,
        ),
        onKeyboardAction = { onSearch() },
        inputTransformation = NicknameInputTransformation,
        trailingIcon = { ClearTextButton(state) },
    )
}

/** Cancel button that pops in while the field has text. */
@Composable
private fun ClearTextButton(state: TextFieldState) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = hasText,
        enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
        exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
    ) {
        MetoGlassIconButton(onClick = { state.clearText() }, size = MetoSpacing.xxl) {
            Icon(
                painter = painterResource(MetoIcons.Cancel),
                contentDescription = stringResource(Res.string.add_friend_action_clear),
            )
        }
    }
}

/** Nobody is waiting for an answer: the word, and the pager's button if an older page may still hold some. */
@Composable
internal fun EmptyIncomingRequests(
    loadMoreStatus: LoadMoreStatus,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mayHaveMore = canLoadMore || loadMoreStatus != LoadMoreStatus.Idle
    MetoGlassSurface(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            MetoIconDisc(icon = MetoIcons.PersonAdd, tint = MaterialTheme.colorScheme.primary)
            Text(
                text = stringResource(if (mayHaveMore) Res.string.add_friend_incoming_title else Res.string.add_friend_incoming_empty),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(if (mayHaveMore) Res.string.add_friend_incoming_more_hint else Res.string.add_friend_incoming_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (loadMoreStatus != LoadMoreStatus.Idle) {
                LoadMoreFooter(status = loadMoreStatus, onRetry = onRetry)
            } else if (canLoadMore) {
                MetoSecondaryButton(text = stringResource(Res.string.add_friend_action_load_more), onClick = onLoadMore)
            }
        }
    }
}

private fun UsernameValidationError.message(): StringResource = when (this) {
    UsernameValidationError.Blank -> Res.string.add_friend_error_nickname_blank
    UsernameValidationError.Invalid -> Res.string.add_friend_error_nickname_invalid
}
