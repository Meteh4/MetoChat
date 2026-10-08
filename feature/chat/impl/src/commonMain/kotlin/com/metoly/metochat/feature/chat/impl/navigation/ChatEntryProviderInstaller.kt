package com.metoly.metochat.feature.chat.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.chat.impl.ui.ChatDestination

internal class ChatEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<ChatRoute> { route ->
            ChatDestination(
                conversationId = route.conversationId,
                onNavigateBack = { navigator.goBack() },
            )
        }
    }
}
