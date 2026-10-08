package com.metoly.metochat.feature.groups.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.groups.api.GroupsRoute
import com.metoly.metochat.feature.groups.impl.ui.GroupsScreen

internal class GroupsEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<GroupsRoute> {
            GroupsScreen()
        }
    }
}
