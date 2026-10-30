@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactInfoScreen(
    state: ContactInfoUi,
    toastState: MetoToastState,
    onAction: (ContactInfoAction) -> Unit,
    navigation: ContactInfoNavigation,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.chat_contact_title)) },
                navigationIcon = {
                    IconButton(onClick = navigation.onBack) {
                        Icon(
                            painter = painterResource(MetoIcons.ArrowBack),
                            contentDescription = stringResource(Res.string.chat_navigate_back),
                        )
                    }
                },
                actions = { if (state.profile != null) ContactOptionsMenu(state, onAction) },
            )
        },
    ) { innerPadding ->
        val backdrop = rememberMetoBackdropState()
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ContactInfoPage(
                state = state,
                onAction = onAction,
                navigation = navigation,
                modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop),
            )
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = MetoSpacing.md)
                        .padding(horizontal = MetoSpacing.lg),
                )
            }
        }
    }
    ContactInfoOverlays(state = state, onAction = onAction)
}

/** The overflow menu: copy the handle, report. */
@Composable
private fun ContactOptionsMenu(state: ContactInfoUi, onAction: (ContactInfoAction) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    // Resolved here: the menu's content is not composable.
    val reportLabel = stringResource(Res.string.chat_contact_report, state.profile?.handle.orEmpty())
    Box {
        IconButton(onClick = { isOpen = true }) {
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
            else -> ContactInfoSections(state, onAction, navigation)
        }
    }
}

@Composable
private fun ContactInfoSections(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    navigation: ContactInfoNavigation,
) {
    val conversationId = state.conversationId
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MetoSpacing.xl)
            .padding(top = MetoSpacing.lg, bottom = MetoSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xl),
        ) {
            ContactHeader(
                profile = state.profile,
                isOnline = state.isOnline,
                presenceStatus = state.presenceStatus,
                ownPresenceRestriction = state.ownPresenceRestriction,
                onOpenAvatar = { onAction(ContactInfoAction.OpenAvatar) },
            )
            ContactQuickActions(state = state, onAction = onAction)
            if (conversationId != null) {
                ContactSharedSection(
                    media = state.media,
                    onOpenMedia = { navigation.onOpenMedia(conversationId) },
                    onOpenMediaItem = { item ->
                        navigation.onOpenMediaItem(conversationId, item.clientId, item.position)
                    },
                    onOpenStarred = navigation.onOpenStarred,
                )
                ContactNotificationsTile(
                    muteEnd = state.muteEnd,
                    enabled = state.busy == null,
                    onUnmute = { onAction(ContactInfoAction.Unmute) },
                    onMuteFor = { duration -> onAction(ContactInfoAction.MuteFor(duration)) },
                )
            }
            ContactGroupsSection(groups = state.groupsInCommon, onOpenGroup = navigation.onOpenConversation)
            ContactFriendshipSection(state = state, onAction = onAction)
            ContactPrivacySection(state = state, onAction = onAction)
            Spacer(Modifier.height(MetoSpacing.sm))
        }
    }
}
