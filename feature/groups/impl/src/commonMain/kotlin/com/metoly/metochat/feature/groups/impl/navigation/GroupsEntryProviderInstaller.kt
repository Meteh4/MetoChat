@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.navigation

import androidx.compose.runtime.remember
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.chat.api.ContactInfoRoute
import com.metoly.metochat.feature.groups.api.GroupInfoRoute
import com.metoly.metochat.feature.groups.api.GroupsRoute
import com.metoly.metochat.feature.groups.impl.ui.GroupInfoDestination
import com.metoly.metochat.feature.groups.impl.ui.GroupInfoNavigation
import com.metoly.metochat.feature.groups.impl.ui.GroupsDestination

internal class GroupsEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<GroupsRoute> {
            GroupsDestination(
                onOpenChat = { conversationId -> navigator.navigate(ChatRoute(conversationId)) },
                onOpenContact = { userId -> navigator.navigate(ContactInfoRoute(userId)) },
            )
        }
        entry<GroupInfoRoute> { route ->
            val navigation = remember(route) {
                GroupInfoNavigation(
                    onBack = { navigator.goBack() },
                    onLeft = { conversationId ->
                        // The chat under this screen is gone with the group: both are left.
                        navigator.popUpTo(ChatRoute(conversationId))
                        navigator.goBack()
                    },
                    onOpenContact = { userId -> navigator.navigate(ContactInfoRoute(userId)) },
                )
            }
            GroupInfoDestination(conversationId = route.conversationId, navigation = navigation)
        }
    }
}
