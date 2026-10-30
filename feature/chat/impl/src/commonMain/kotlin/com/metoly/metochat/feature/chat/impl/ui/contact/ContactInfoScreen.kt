@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoGlassTitlePill
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_chat_settings_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_copy_username
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_more_options
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_title
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Where the contact info screen leads. */
internal class ContactInfoNavigation(
    val onBack: () -> Unit,
    val onOpenConversation: (conversationId: String) -> Unit,
    /** Opens the conversation-scoped search destination. */
    val onSearchConversation: (conversationId: String) -> Unit,
    /** The chat was deleted: leaves this screen and the chat under it. */
    val onConversationDeleted: (conversationId: String) -> Unit,
    val onOpenMedia: (conversationId: String) -> Unit,
    val onOpenMediaItem: (conversationId: String, clientId: String, position: Int) -> Unit,
    val onOpenStarred: () -> Unit,
)

@Composable
internal fun ContactInfoDestination(
    userId: String,
    conversationId: String?,
    navigation: ContactInfoNavigation,
    viewModel: ContactInfoViewModel = koinViewModel { parametersOf(userId, conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is ContactInfoEffect.OpenConversation -> navigation.onOpenConversation(effect.conversationId)
            is ContactInfoEffect.SearchConversation -> navigation.onSearchConversation(effect.conversationId)
            is ContactInfoEffect.ChatDeleted -> navigation.onConversationDeleted(effect.conversationId)
            is ContactInfoEffect.CopyText -> scope.launch {
                clipboard.setClipEntry(plainTextClipEntry(effect.text))
                if (showsSystemCopyConfirmation) {
                    haptics.success()
                } else {
                    toastState.show(effect.message(), MetoToastKind.Success)
                }
            }
            is ContactInfoEffect.ShowFriendError, is ContactInfoEffect.ShowConversationError -> scope.launch {
                toastState.show(effect.message(), MetoToastKind.Error)
            }
            else -> scope.launch { toastState.show(effect.message(), MetoToastKind.Success) }
        }
    }
    ContactInfoScreen(
        state = state,
        toastState = toastState,
        onAction = viewModel::onAction,
        navigation = navigation,
    )
}

/**
 * The contact info screen (ADR 0029): the user large at the top with the actions people reach
 * for first, then what the two share, the chat's notifications, the groups in common, the
 * friendship and, last, what keeps the user away — as the app's tiles, in the Profile tab's
 * language. The screen's own toasts show over it; its dialogs and sheets are composed only while
 * open (ADR 0017).
 */
@Composable
internal fun ContactInfoScreen(
    state: ContactInfoUi,
    toastState: MetoToastState,
    onAction: (ContactInfoAction) -> Unit,
    navigation: ContactInfoNavigation,
    modifier: Modifier = Modifier,
) {
    val backdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val topInset = with(density) { topBarHeight.toDp() }
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ContactInfoPage(
                state = state,
                onAction = onAction,
                navigation = navigation,
                topInset = topInset,
                modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop),
            )
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                ContactInfoTopBar(
                    state = state,
                    onAction = onAction,
                    onBack = navigation.onBack,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .widthIn(max = MetoSpacing.formMaxWidth)
                        .onSizeChanged { topBarHeight = it.height },
                )
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = MetoSpacing.md, start = MetoSpacing.lg, end = MetoSpacing.lg),
                )
            }
        }
    }
    ContactInfoOverlays(state = state, onAction = onAction)
}

/** Floating chrome follows the rest of the conversation's detail screens. */
@Composable
private fun ContactInfoTopBar(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = MetoGlassDefaults.chromeTint) {
            Icon(painterResource(MetoIcons.ArrowBack), contentDescription = stringResource(Res.string.chat_navigate_back))
        }
        MetoGlassTitlePill(title = stringResource(Res.string.chat_contact_title), modifier = Modifier.weight(1f))
        if (state.profile != null) ContactOptionsMenu(state, onAction)
    }
}

/** The overflow menu: copy the handle, report. */
@Composable
private fun ContactOptionsMenu(state: ContactInfoUi, onAction: (ContactInfoAction) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    // Resolved here: the menu's content is not composable.
    val reportLabel = stringResource(Res.string.chat_contact_report, state.profile?.handle.orEmpty())
    Box {
        MetoGlassIconButton(onClick = { isOpen = true }, tint = MetoGlassDefaults.chromeTint) {
            Icon(
                painter = painterResource(MetoIcons.MoreVert),
                contentDescription = stringResource(Res.string.chat_contact_more_options),
            )
        }
        MetoDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            item(Res.string.chat_contact_copy_username, icon = MetoIcons.ContentCopy) {
                isOpen = false
                onAction(ContactInfoAction.CopyUsername)
            }
            item(label = reportLabel, icon = MetoIcons.Error, isDestructive = true) {
                isOpen = false
                onAction(ContactInfoAction.Report)
            }
        }
    }
}

/** The scrolling page: the header, the quick actions and the sections, in one form-wide column. */
@Composable
private fun ContactInfoPage(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    navigation: ContactInfoNavigation,
    topInset: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        when {
            state.isLoading -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            state.isUnavailable -> Text(
                text = stringResource(Res.string.chat_contact_unavailable),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.xl),
            )
            else -> ContactInfoSections(state, onAction, navigation, topInset)
        }
    }
}

@Composable
private fun ContactInfoSections(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    navigation: ContactInfoNavigation,
    topInset: Dp,
) {
    val conversationId = state.conversationId
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MetoSpacing.xl)
            .padding(top = topInset + MetoSpacing.lg, bottom = MetoSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xl),
        ) {
            MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.035f)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xl),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
                ) {
                    ContactHeader(
                        profile = state.profile,
                        isOnline = state.isOnline,
                        presenceStatus = state.presenceStatus,
                        ownPresenceRestriction = state.ownPresenceRestriction,
                        onOpenAvatar = { onAction(ContactInfoAction.OpenAvatar) },
                    )
                    if (conversationId != null || state.relationship == RelationshipUi.Friends) {
                        ContactQuickActions(state = state, onAction = onAction)
                    }
                }
            }
            if (conversationId != null) {
                ContactSharedSection(
                    media = state.media,
                    onOpenMedia = { navigation.onOpenMedia(conversationId) },
                    onOpenMediaItem = { item ->
                        navigation.onOpenMediaItem(conversationId, item.clientId, item.position)
                    },
                    onOpenStarred = navigation.onOpenStarred,
                )
                Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                    MetoSectionCaption(stringResource(Res.string.chat_contact_chat_settings_caption))
                    ContactNotificationsTile(
                        muteEnd = state.muteEnd,
                        enabled = state.busy == null,
                        onUnmute = { onAction(ContactInfoAction.Unmute) },
                        onMuteFor = { duration -> onAction(ContactInfoAction.MuteFor(duration)) },
                    )
                }
            }
            ContactGroupsSection(groups = state.groupsInCommon, onOpenGroup = navigation.onOpenConversation)
            ContactFriendshipSection(state = state, onAction = onAction)
            ContactPrivacySection(state = state, onAction = onAction)
            Spacer(Modifier.height(MetoSpacing.sm))
        }
    }
}
