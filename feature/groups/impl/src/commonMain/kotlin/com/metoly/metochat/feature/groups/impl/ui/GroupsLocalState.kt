@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.LocalFile
import kotlinx.serialization.Serializable

/** What the groups screen remembers on its own: which dialog is open and what was typed or picked in it. */
@Serializable
internal data class GroupsLocalState(val dialog: GroupsLocalDialog? = null)

@Serializable
internal sealed interface GroupsLocalDialog {
    @Serializable
    data class Create(
        val title: String = "",
        val selectedFriends: Map<String, GroupFriendUi> = emptyMap(),
        val isCreating: Boolean = false,
        val photo: LocalFile? = null,
        /** One client-bound native photo attempt; never rotate this ID after an uncertain send. */
        val photoClientId: String? = null,
        /** Same native draft on every retry; cleared only after its exact title ACK. */
        val pendingId: ConversationId? = null,
        /** Title confirmed, group ready; only the ORIGINAL selected photo still needs its ACK. */
        val photoPendingId: ConversationId? = null,
    ) : GroupsLocalDialog

    @Serializable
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
        val leavePending: Boolean = false,
    ) : GroupsLocalDialog {
        val isBusy: Boolean
            get() = isSavingTitle || isSavingMembers || isSavingPhoto || isSavingMute || isLeaving
    }
}
