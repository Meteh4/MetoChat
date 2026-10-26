@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.navigation

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.core.navigation.SceneMetadata
import com.metoly.metochat.core.model.conversation.ConversationId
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
import com.metoly.metochat.feature.chat.impl.ui.contact.ContactInfoDestination
import com.metoly.metochat.feature.chat.impl.ui.contact.ContactInfoNavigation
import com.metoly.metochat.feature.chat.impl.ui.forward.ForwardMessagesDestination
import com.metoly.metochat.feature.chat.impl.ui.location.LocationPickerDestination
import com.metoly.metochat.feature.chat.impl.ui.location.LocationViewerScreen
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerDestination
import com.metoly.metochat.feature.chat.impl.ui.media.gallery.ConversationMediaDestination
import com.metoly.metochat.feature.chat.impl.ui.starred.StarredMessagesDestination
import kotlin.time.Clock

/**
 * @param chatOpenIntents the app-wide holder the chat's view model reads "jump to this message"
 *   requests from; a widget deep link hands its message id through it (ADR 0049 §5).
 */
internal class ChatEntryProviderInstaller(
    private val chatOpenIntents: ChatOpenIntents,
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
                    onOpenStarred = { navigator.navigate(StarredMessagesRoute) },
                    onOpenContact = { userId -> navigator.navigate(ContactInfoRoute(userId, route.conversationId)) },
                    onOpenGroup = { navigator.navigate(GroupInfoRoute(route.conversationId)) },
                    onForwardMessage = { messageId -> navigator.navigate(ForwardMessageRoute(messageId)) },
                )
            }
            ChatDestination(conversationId = route.conversationId, navigation = navigation)
            // A widget opened this chat at one specific message. The chat's view model takes the
            // request once it is composed (ChatOpenIntents), scrolls to the message and highlights
            // it — the same path a starred message or a search result uses.
            route.targetMessageId?.let { messageId ->
                LaunchedEffect(route.conversationId, messageId) {
                    chatOpenIntents.requestJumpToMessage(
                        conversationId = ConversationId(route.conversationId),
                        messageId = messageId,
                        now = clock.now(),
                    )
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
        entry<StarredMessagesRoute> {
            StarredMessagesDestination(onBack = goBack, onOpenConversation = showConversation)
        }
        entry<MediaViewerRoute> { route ->
            MediaViewerDestination(route = route, onClose = goBack)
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

    private fun contactInfoNavigation(navigator: Navigator, showConversation: (String) -> Unit) = ContactInfoNavigation(
        onBack = { navigator.goBack() },
        onOpenConversation = showConversation,
        onSearchConversation = showConversation,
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
