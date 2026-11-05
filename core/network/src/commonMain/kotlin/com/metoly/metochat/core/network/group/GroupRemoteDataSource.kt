@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.group

import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto

/** Group-conversation RPCs. Methods throw Supabase/Ktor exceptions; `core:data` maps them to domain errors. */
public interface GroupRemoteDataSource {

    /** A page of groups the signed-in user belongs to, most recent activity first. */
    public suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto>

    /** Search group titles using the same keyset order as the list. */
    public suspend fun searchMyGroups(query: String, before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
        throw UnsupportedOperationException("Group search is not implemented")

    /** The group and its participants, or `null` when the user is no longer a member. */
    public suspend fun fetchGroup(conversationId: String): ConversationPreviewDto?

    /** Creates a group with the signed-in user as administrator. */
    public suspend fun createGroup(title: String, memberIds: List<String>): String

    public suspend fun renameGroup(conversationId: String, title: String)

    /** Saves an uploaded private Storage path as the group's photo. Only administrators may do this. */
    public suspend fun setGroupPhoto(conversationId: String, photoPath: String)

    /** Clears the group's photo. Only an administrator may do this. */
    public suspend fun removeGroupPhoto(conversationId: String)

    public suspend fun addMembers(conversationId: String, memberIds: List<String>)

    public suspend fun removeMember(conversationId: String, memberId: String)

    public suspend fun updateMemberRole(conversationId: String, memberId: String, role: String)

    public suspend fun leaveGroup(conversationId: String)
}
