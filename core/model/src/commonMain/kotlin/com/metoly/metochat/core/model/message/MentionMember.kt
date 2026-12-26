@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * One member a composer can address with `@` (ADR 0040): enough of a public profile to show the
 * row of the picker and to turn what is typed into a mention.
 *
 * @property displayName the full name shown in the picker; `null` when the user never set one.
 * @property username the unique handle, shown as "@handle" and used when two members share a name.
 */
@Serializable
public data class MentionMember(
    val id: UserId,
    val displayName: String? = null,
    val username: String,
) {

    /**
     * What `@` is followed by when this member is mentioned: the display name, unless another
     * member of the same group has it too — then the unique handle, so one `@` never means two
     * people.
     */
    public fun mentionName(displayNameCount: Int): String {
        val name = displayName?.trim().orEmpty()
        return if (name.isNotEmpty() && displayNameCount <= 1) name else username
    }
}
