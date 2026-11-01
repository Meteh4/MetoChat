@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.group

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

    /** No encrypted group-title, membership and native MLS lifecycle can be committed yet. */
    @Serializable
    public data object EncryptionUnavailable : GroupError

    @Serializable
    public data object Unknown : GroupError
}
