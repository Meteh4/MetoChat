@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.metoly.metochat.core.designsystem.motion.LocalMetoSharedElements
import com.metoly.metochat.core.designsystem.motion.LocalMetoSharedTransition
import com.metoly.metochat.core.designsystem.motion.MetoSharedElements
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.core.navigation.SceneMetadata
import com.metoly.metochat.core.domain.widget.PendingMessageJump
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.feature.chat.api.ChatSearchRoute
import com.metoly.metochat.feature.chat.api.StickerPickerRoute
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchDestination
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.chat.api.ContactInfoRoute
import com.metoly.metochat.feature.chat.api.ConversationMediaRoute
import com.metoly.metochat.feature.chat.api.ForwardMessageRoute
import com.metoly.metochat.feature.chat.api.LocationPickerRoute
import com.metoly.metochat.feature.chat.api.LocationViewerRoute
import com.metoly.metochat.feature.chat.api.MediaViewerRoute
import com.metoly.metochat.feature.chat.api.StarredMessagesRoute
import com.metoly.metochat.feature.groups.api.GroupInfoRoute
import com.metoly.metochat.feature.chat.impl.ui.ChatDestination
import com.metoly.metochat.feature.chat.impl.ui.ChatNavigation
import com.metoly.metochat.feature.chat.impl.ui.ChatOpenIntents
import com.metoly.metochat.feature.chat.impl.ui.sticker.picker.StickerPickerDestination
import com.metoly.metochat.feature.chat.impl.ui.contact.ContactInfoDestination
import com.metoly.metochat.feature.chat.impl.ui.contact.ContactInfoNavigation
import com.metoly.metochat.feature.chat.impl.ui.forward.ForwardMessagesDestination
import com.metoly.metochat.feature.chat.impl.ui.location.LocationPickerDestination
import com.metoly.metochat.feature.chat.impl.ui.location.LocationViewerScreen
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerDestination
import com.metoly.metochat.feature.chat.impl.ui.media.gallery.ConversationMediaDestination
import com.metoly.metochat.feature.chat.impl.ui.starred.StarredMessagesDestination
import kotlin.time.Clock
import kotlinx.coroutines.flow.collect

/**
 * @param chatOpenIntents the app-wide holder the chat's view model reads "jump to this message"
 *   requests from; a widget deep link hands its message id through it (ADR 0049 §5).
 * @param pendingJump the ephemeral handoff from the deep-link parser to the chat that is opening.
 */
internal class ChatEntryProviderInstaller(
    private val chatOpenIntents: ChatOpenIntents,
    private val pendingJump: PendingMessageJump,
    private val clock: Clock,
) : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        val goBack: () -> Unit = { navigator.goBack() }
        // Back to a chat already in the stack, or on to it: never a second copy of the same chat.
        val showConversation: (String) -> Unit = { conversationId ->
            if (!navigator.popUpTo(ChatRoute(conversationId))) navigator.navigate(ChatRoute(conversationId))
        }

        entry<ChatRoute> { route ->
            // Remembered so the chat screen is not recomposed by a new (unequal) instance.
            val navigation = remember(route.conversationId) {
                ChatNavigation(
                    onBack = goBack,
                    onOpenMedia = { clientId, position ->
                        navigator.navigate(MediaViewerRoute(route.conversationId, clientId, position))
                    },
                    onOpenLocation = navigator::navigate,
                    onPickLocation = { navigator.navigate(LocationPickerRoute(route.conversationId)) },
                    onOpenSearch = { navigator.navigate(ChatSearchRoute(route.conversationId)) },
                    onOpenStickerPicker = { packId, saved ->
                        navigator.navigate(StickerPickerRoute(route.conversationId, packId, saved))
                    },
                    onOpenStarred = { navigator.navigate(StarredMessagesRoute) },
                    onOpenContact = { userId -> navigator.navigate(ContactInfoRoute(userId, route.conversationId)) },
                    onOpenGroup = { navigator.navigate(GroupInfoRoute(route.conversationId)) },
                    onForwardMessage = { messageId -> navigator.navigate(ForwardMessageRoute(messageId)) },
                )
            }
            ChatSharedElements {
                ChatDestination(conversationId = route.conversationId, navigation = navigation)
            }
            // A widget opened this chat at one specific message (ADR 0049 §5). The message id is
            // deliberately NOT part of the route: routes are saved in the back stack, so a restored
            // app would replay a stale jump. The ephemeral handoff is taken once here and passed to
            // the view model through ChatOpenIntents — the same path a starred message or a search
            // result uses to scroll to and highlight a message.
            LaunchedEffect(route.conversationId) {
                pendingJump.observe(route.conversationId).collect { messageId ->
                    chatOpenIntents.requestJumpToMessage(
                        conversationId = ConversationId(route.conversationId),
                        messageId = messageId,
                        now = clock.now(),
                    )
                    pendingJump.consume(route.conversationId)
                }
            }
        }
        entry<ContactInfoRoute> { route ->
            val navigation = remember(route) { contactInfoNavigation(navigator, showConversation) }
            ContactInfoDestination(
                userId = route.userId,
                conversationId = route.conversationId,
                navigation = navigation,
            )
        }
        entry<ConversationMediaRoute> { route ->
            ConversationMediaDestination(
                conversationId = route.conversationId,
                onBack = goBack,
                onOpenItem = { clientId, position ->
                    navigator.navigate(MediaViewerRoute(route.conversationId, clientId, position))
                },
            )
        }
        entry<ChatSearchRoute> { route ->
            ChatSearchDestination(
                conversationId = route.conversationId,
                onBack = goBack,
                onOpenResult = { messageId ->
                    chatOpenIntents.requestJumpToMessage(ConversationId(route.conversationId), messageId, clock.now())
                    showConversation(route.conversationId)
                },
            )
        }
        entry<StickerPickerRoute>(metadata = SceneMetadata.bottomSheet()) { route ->
            StickerPickerDestination(
                conversationId = route.conversationId,
                initialPackId = route.initialPackId,
                showSavedToast = route.stickerSaved,
                onBack = goBack,
            )
        }
        entry<StarredMessagesRoute> {
            StarredMessagesDestination(onBack = goBack, onOpenConversation = showConversation)
        }
        entry<MediaViewerRoute> { route ->
            ChatSharedElements {
                MediaViewerDestination(route = route, onClose = goBack)
            }
        }
        entry<LocationPickerRoute> { route ->
            LocationPickerDestination(conversationId = route.conversationId, onClose = goBack)
        }
        entry<LocationViewerRoute> { route ->
            LocationViewerScreen(route = route, onClose = goBack)
        }
        // A sheet over the chat, which stays composed under it: swiping it away pops the entry,
        // and a forward that landed pops it by code (ADR 0005 §8). The confirmation outlives the
        // sheet in the app-wide toaster, which is where the way to the target chat is offered.
        entry<ForwardMessageRoute>(metadata = SceneMetadata.bottomSheet()) { route ->
            ForwardMessagesDestination(
                sourceMessageId = route.sourceMessageId,
                onClose = goBack,
                onOpenConversation = showConversation,
            )
        }
    }

    /**
     * Gives a destination the shell's shared element scopes (P5): the photo in a bubble and the
     * viewer it opens then move as one element. A host without a `SharedTransitionLayout` — a
     * preview, a test, a screen drawn on its own — draws the destination unchanged.
     */
    @Composable
    private fun ChatSharedElements(content: @Composable () -> Unit) {
        val transition = LocalMetoSharedTransition.current ?: run {
            content()
            return
        }
        // Only inside a NavEntry: it throws outside one, so it is read after the scope check.
        val visibility = LocalNavAnimatedContentScope.current
        CompositionLocalProvider(
            LocalMetoSharedElements provides MetoSharedElements(transition, visibility),
        ) {
            content()
        }
    }

    private fun contactInfoNavigation(navigator: Navigator, showConversation: (String) -> Unit) = ContactInfoNavigation(
        onBack = { navigator.goBack() },
        onOpenConversation = showConversation,
        onSearchConversation = { navigator.navigate(ChatSearchRoute(it)) },
        onConversationDeleted = { conversationId ->
            // The chat under this screen is gone with its messages: both are left (without the
            // chat in the stack, only this screen is).
            navigator.popUpTo(ChatRoute(conversationId))
            navigator.goBack()
        },
        onOpenMedia = { conversationId -> navigator.navigate(ConversationMediaRoute(conversationId)) },
        onOpenMediaItem = { conversationId, clientId, position ->
            navigator.navigate(MediaViewerRoute(conversationId, clientId, position))
        },
        onOpenStarred = { navigator.navigate(StarredMessagesRoute) },
    )
}
