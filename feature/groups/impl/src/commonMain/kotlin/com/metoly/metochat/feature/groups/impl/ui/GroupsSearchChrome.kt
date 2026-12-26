@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoGlassTitlePill
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.MetoUserSearch
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_search_clear
import com.metoly.metochat.feature.groups.impl.resources.groups_search_close
import com.metoly.metochat.feature.groups.impl.resources.groups_search_open
import com.metoly.metochat.feature.groups.impl.resources.groups_search_placeholder
import com.metoly.metochat.feature.groups.impl.resources.groups_title
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@OptIn(FlowPreview::class)
@Composable
internal fun GroupsSearchChrome(
    isSearching: Boolean,
    field: TextFieldState,
    focusRequester: FocusRequester,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnQuery by rememberUpdatedState(onQuery)
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }
            .debounce(MetoUserSearch.DEBOUNCE_MILLIS.milliseconds)
            .distinctUntilChanged()
            .collect { currentOnQuery(it) }
    }
    LaunchedEffect(isSearching) { if (isSearching) focusRequester.requestFocus() }
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = isSearching,
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        transitionSpec = {
            (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec())) togetherWith
                (fadeOut(motion.defaultEffectsSpec()) + scaleOut(motion.defaultSpatialSpec()))
        },
        label = "groupsSearchChrome",
    ) { searching ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!searching) {
                MetoGlassTitlePill(
                    title = stringResource(Res.string.groups_title),
                    modifier = Modifier.weight(1f).padding(end = MetoSpacing.sm),
                )
                MetoGlassIconButton(onClick = onOpen, tint = MetoGlassDefaults.chromeTint) {
                    Icon(painterResource(MetoIcons.Search), contentDescription = stringResource(Res.string.groups_search_open))
                }
            } else {
                MetoGlassIconButton(onClick = onClose, tint = MetoGlassDefaults.chromeTint) {
                    Icon(painterResource(MetoIcons.Close), contentDescription = stringResource(Res.string.groups_search_close))
                }
                val keyboard = LocalSoftwareKeyboardController.current
                val dismissKeyboard = rememberKeyboardDismisser()
                MetoGlassSurface(
                    modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.sm),
                    shape = CircleShape,
                    tint = MetoGlassDefaults.chromeTint,
                    fullyBlurred = true,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = MetoSpacing.touchTarget)
                            .padding(start = MetoSpacing.md, end = MetoSpacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(MetoIcons.Search), contentDescription = null, modifier = Modifier.size(20.dp))
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (field.text.isEmpty()) {
                                Text(stringResource(Res.string.groups_search_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            BasicTextField(
                                state = field,
                                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                lineLimits = TextFieldLineLimits.SingleLine,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                onKeyboardAction = { dismissKeyboard() },
                            )
                        }
                        AnimatedVisibility(
                            visible = field.text.isNotEmpty(),
                            enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                            exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
                        ) {
                            IconButton(onClick = { field.clearText() }) {
                                Icon(painterResource(MetoIcons.Cancel), contentDescription = stringResource(Res.string.groups_search_clear))
                            }
                        }
                    }
                }
            }
        }
    }
}
