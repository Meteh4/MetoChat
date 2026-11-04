@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.group

import com.metoly.metochat.core.model.conversation.ConversationId
import kotlinx.serialization.Serializable

/** Errors of group conversations. Infrastructure exceptions are mapped in `core:data`. */
@Serializable
public sealed interface GroupError {

    @Serializable
    public data object NotFound : GroupError

    @Serializable
    public data object PermissionDenied : GroupError

    /** The final administrator cannot be demoted while other group members remain. */
    @Serializable
    public data object LastAdministrator : GroupError

    @Serializable
    public data object InvalidTitle : GroupError

    @Serializable
    public data object InvalidPhoto : GroupError

    @Serializable
    public data object PhotoTooLarge : GroupError

    @Serializable
    public data object MembersMustBeFriends : GroupError

    @Serializable
    public data object MemberRequired : GroupError

    @Serializable
    public data object TooManyMembers : GroupError

    @Serializable
    public data object SessionExpired : GroupError

    @Serializable
    public data object Network : GroupError

    /** A native group title is reserved but not yet acknowledged. This exact ID belongs to the
     * unfinished draft; it is NOT send permission. Retrying by title alone after the foreground
     * worker completes could create a second group, so resume only this ID. */
    @Serializable
    public data class CreationPending(
        val conversationId: ConversationId,
        val reason: GroupError,
    ) : GroupError

    /** The roster change is pending native Commit/Welcome receipts on other installations.
     * The server participant row may already exist; it is NOT an activated MLS epoch. */
    @Serializable
    public data object AwaitingEncryption : GroupError

    /** An older consent or competing epoch mutation has not yet produced an authenticated
     * server-side exit. The member has NOT left; retry their own request after it resolves.
     * A retained peer's MLS rekey is never approval for this account to leave. */
    @Serializable
    public data object LeavePending : GroupError

    /** A new member's installation has no fresh KeyPackage. A native reservation may already
     * exist, so the same selection/Commit must be retried after that device replenishes. */
    @Serializable
    public data object RecipientPackagesUnavailable : GroupError

    /** The native wire was committed; its relay outcome is ambiguous. Never assume it failed. */
    @Serializable
    public data object ConfirmationUnknown : GroupError

    /** Native signed roster or live relay state did not match; no manual code comparison required. */
    @Serializable
    public data object VerificationRequired : GroupError

    /** The required native/metadata operation cannot be performed securely yet. */
    @Serializable
    public data object EncryptionUnavailable : GroupError

    @Serializable
    public data object Unknown : GroupError
}
