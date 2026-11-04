@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.group.GroupLeaveStatus
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/**
 * Group conversations and their membership controls.
 *
 * The list is offline first: groups already loaded are read from the local database and refreshed
 * from Supabase while online. Group mutations require a connection because the server authorizes
 * each change against current membership and roles.
 */
public interface GroupRepository {

    /** Group conversations, most recent first, page by page; live-updated while collected. */
    public fun observeGroups(): Flow<AppResult<PagedList<ConversationPreview>, GroupError>>

    /** Adds the next page to [observeGroups]. */
    public suspend fun loadMoreGroups(): EmptyResult<GroupError>

    /** Searches titles after they are opened on this device, walking membership-scoped pages
     * without ever sending the term to the server (including when a title is MLS-protected). */
    public suspend fun searchGroups(query: String, after: ConversationCursor?): AppResult<SearchPage<ConversationPreview, ConversationCursor>, GroupError> =
        AppResult.Failure(GroupError.Unknown)

    /** Creates a group with the signed-in user as an administrator and the selected friends as members. */
    public suspend fun createGroup(title: String, memberIds: List<UserId>): AppResult<ConversationId, GroupError>

    /** Continue ONLY a group creation previously returned as [GroupError.CreationPending].
     * The original native title, membership and exact conversation ID must still match;
     * an absent or changed draft is never a reason to reserve a new group. */
    public suspend fun resumeGroupCreation(
        conversationId: ConversationId, title: String, memberIds: List<UserId>,
    ): AppResult<ConversationId, GroupError> = AppResult.Failure(GroupError.EncryptionUnavailable)

    /** Renames a group. Only an administrator may do this. */
    public suspend fun renameGroup(conversationId: ConversationId, title: String): EmptyResult<GroupError>

    /** Saves a group's photo as an encrypted MLS event, consuming the picked temporary copy.
     * Only an administrator may do this. */
    public suspend fun updateGroupPhoto(conversationId: ConversationId, photo: LocalFile): EmptyResult<GroupError>

    /** Retry the INITIAL picked photo using the SAME client ID and exact native outbox wire.
     * Retain the picker-owned copy on failure so the create sheet can retry without silently
     * discarding the user's selection. On success consume the copy; dismissing the sheet must
     * explicitly discard it. Other group photo edits keep their existing cleanup behavior. */
    public suspend fun updateGroupCreationPhoto(
        conversationId: ConversationId, photo: LocalFile, clientId: String,
    ): EmptyResult<GroupError> = AppResult.Failure(GroupError.EncryptionUnavailable)

    /** Removes a group's photo, deleting the stored file. Only an administrator may do this. */
    public suspend fun removeGroupPhoto(conversationId: ConversationId): EmptyResult<GroupError>

    /** Adds accepted friends to a group. Only an administrator may do this. */
    public suspend fun addMembers(conversationId: ConversationId, memberIds: List<UserId>): EmptyResult<GroupError>

    /** Removes a regular member. Administrators cannot remove another administrator. */
    public suspend fun removeMember(conversationId: ConversationId, memberId: UserId): EmptyResult<GroupError>

    /** Changes a participant between administrator and member. */
    public suspend fun updateMemberRole(
        conversationId: ConversationId,
        memberId: UserId,
        role: ConversationRole,
    ): EmptyResult<GroupError>

    /** Read-only leave progress. Opening settings must never itself request to leave. */
    public suspend fun leaveStatus(conversationId: ConversationId): AppResult<GroupLeaveStatus, GroupError> =
        AppResult.Failure(GroupError.EncryptionUnavailable)

    /** Explicitly ends this account's server membership now. Other devices rekey the signed
     * MLS group later; old-epoch sends stay blocked until their Commit activates. A competing
     * membership transition fails closed instead of pretending that a local hide is an exit. */
    public suspend fun leaveGroup(conversationId: ConversationId): EmptyResult<GroupError>
}
