package com.metoly.metochat.feature.conversations.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.conversations.api.ConversationsRoute
import com.metoly.metochat.feature.conversations.impl.ui.ConversationsDestination

internal class ConversationsEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<ConversationsRoute> {
            ConversationsDestination()
        }
    }
}
