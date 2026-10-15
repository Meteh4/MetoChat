package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.media.LocalFile

/** What the groups screen remembers on its own: which dialog is open and what was typed or picked in it. */
internal data class GroupsLocalState(val dialog: GroupsLocalDialog? = null)

internal sealed interface GroupsLocalDialog {
    data class Create(
        val title: String = "",
        val selectedFriends: Map<String, GroupFriendUi> = emptyMap(),
        val isCreating: Boolean = false,
        val photo: LocalFile? = null,
    ) : GroupsLocalDialog

    data class Manage(
        val groupId: String,
        val page: GroupSettingsPage = GroupSettingsPage.Overview,
        val selectedFriends: Map<String, GroupFriendUi> = emptyMap(),
        val isAddingMembers: Boolean = false,
        val isSavingTitle: Boolean = false,
        val isSavingMembers: Boolean = false,
        val isSavingPhoto: Boolean = false,
        val isSavingMute: Boolean = false,
        val pendingRemovalId: String? = null,
        val isLeaveConfirmationVisible: Boolean = false,
        val isLeaving: Boolean = false,
    ) : GroupsLocalDialog {
        val isBusy: Boolean
            get() = isSavingTitle || isSavingMembers || isSavingPhoto || isSavingMute || isLeaving
    }
}
