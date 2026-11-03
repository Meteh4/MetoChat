@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.groups.impl.navigation.GroupsEntryProviderInstaller
import com.metoly.metochat.feature.groups.impl.ui.GroupsViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val groupsFeatureModule: Module = module {
    // The tab passes no parameter; the group info screen passes the group it shows (ADR 0029).
    viewModel { parameters ->
        GroupsViewModel(
            observeGroups = get(),
            loadMoreGroups = get(),
            observeFriends = get(),
            loadMoreFriends = get(),
            searchFriends = get(),
            searchGroups = get(),
            observeConnectivity = get(),
            observeOnlineUsers = get(),
            observeCurrentUserProfile = get(),
            createGroup = get(),
            renameGroup = get(),
            addGroupMembers = get(),
            removeGroupMember = get(),
            updateGroupMemberRole = get(),
            updateGroupPhoto = get(),
            removeGroupPhoto = get(),
            leaveGroup = get(),
            getLeaveStatus = get(),
            setConversationMuted = get(),
            clock = get(),
            observeConversation = get(),
            pinnedGroupId = parameters.getOrNull<String>(),
        )
    }
    single<EntryProviderInstaller>(named("groups")) { GroupsEntryProviderInstaller() }
}
