package com.metoly.metochat.feature.chat.impl.navigation

import androidx.compose.runtime.remember
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.chat.api.LocationPickerRoute
import com.metoly.metochat.feature.chat.api.LocationViewerRoute
import com.metoly.metochat.feature.chat.api.MediaViewerRoute
import com.metoly.metochat.feature.chat.api.StarredMessagesRoute
import com.metoly.metochat.feature.chat.impl.ui.ChatDestination
import com.metoly.metochat.feature.chat.impl.ui.ChatNavigation
import com.metoly.metochat.feature.chat.impl.ui.location.LocationPickerDestination
import com.metoly.metochat.feature.chat.impl.ui.location.LocationViewerScreen
import com.metoly.metochat.feature.chat.impl.ui.media.MediaViewerDestination
import com.metoly.metochat.feature.chat.impl.ui.starred.StarredMessagesDestination

internal class ChatEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        val goBack: () -> Unit = { navigator.goBack() }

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
                )
            }
            ChatDestination(conversationId = route.conversationId, navigation = navigation)
        }
        entry<StarredMessagesRoute> {
            StarredMessagesDestination(
                onBack = goBack,
                onOpenConversation = { conversationId -> navigator.navigate(ChatRoute(conversationId)) },
            )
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
    }
}
