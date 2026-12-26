@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.domain.message.MessageMentions
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MentionMember
import com.metoly.metochat.core.model.user.UserId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * One member of a group the composer can call by name (ADR 0040).
 *
 * @property name what the picker shows: the display name, or the handle when there is none.
 * @property handle the unique "@username", shown under the name.
 * @property insertName what follows `@` when this member is picked. Two members who share a
 *   display name both get their handle instead, so one pick never addresses two people.
 */
@Immutable
@Serializable
internal data class MentionCandidateUi(
    val userId: String,
    val name: String,
    val handle: String,
    val insertName: String,
    val avatarUrl: String? = null,
)

/**
 * Where one `@Name` sits in the text of a bubble.
 *
 * @property start index of the `@`; `end` is the index after the name.
 * @property isViewer the mention is of the reader: it gets the stronger highlight.
 */
@Immutable
@Serializable
internal data class MentionUi(
    val start: Int,
    val end: Int,
    val isViewer: Boolean,
)

/**
 * The members this group chat can mention, in the order the picker lists them: the other members,
 * by name. A direct chat — or a group whose members are not loaded yet — has none.
 */
internal fun ConversationPreview.toMentionCandidates(viewerId: UserId?): ImmutableList<MentionCandidateUi> {
    if (kind != ConversationKind.Group) return persistentListOf()
    val members = mentionMembers()
    if (members.isEmpty()) return persistentListOf()
    val names = MessageMentions.mentionNames(members)
    val avatars = participants.associate { participant -> participant.profile.id to participant.profile.avatarUrl }
    return members
        .filter { member -> member.id != viewerId }
        .map { member ->
            MentionCandidateUi(
                userId = member.id.value,
                name = member.displayName?.trim()?.takeIf(String::isNotEmpty) ?: member.username,
                handle = "@${member.username}",
                insertName = names.getValue(member.id),
                avatarUrl = avatars[member.id],
            )
        }
        .sortedBy { candidate -> candidate.name.lowercase() }
        .toImmutableList()
}

/**
 * Memoises [toMentionCandidates] for one conversation preview and viewer (F02/F09/F11).
 *
 * The wide `ChatUiState` combine rebuilds all of its fields on every emission — a typing tick,
 * presence change, upload percentage or poll vote — even though `conversation` is still the exact
 * same immutable [ConversationPreview] instance. Deriving the `@` candidates again walks every
 * group member, builds a name map and an avatar map, allocates one [MentionCandidateUi] per member
 * and sorts them by a lowercase name. Handing the composer a fresh [ImmutableList] each time also
 * invalidates its `LaunchedEffect(state, mentionCandidates)`.
 *
 * Identity is enough for the preview: it is a `StateFlow` value and is immutable. `viewerId` is a
 * value class compared by equality, so an account switch still invalidates the list. `compute` is
 * injected so this cache stays pure and testable without constructing a real conversation.
 */
internal class MentionCandidatesCache<P : Any>(
    private val compute: (P?, UserId?) -> ImmutableList<MentionCandidateUi>,
) {
    private var preview: P? = null
    private var viewerId: UserId? = null
    private var candidates: ImmutableList<MentionCandidateUi> = persistentListOf()
    private var initialized = false

    /** The same list instance until the preview or the signed-in viewer actually changes. */
    fun of(preview: P?, viewerId: UserId?): ImmutableList<MentionCandidateUi> {
        if (initialized && preview === this.preview && viewerId == this.viewerId) return candidates
        val next = compute(preview, viewerId)
        this.preview = preview
        this.viewerId = viewerId
        candidates = next
        initialized = true
        return next
    }
}

/**
 * How each member is written after `@` (ADR 0040), keyed by user id — everyone, the reader
 * included: a message that mentions the reader has to find their name too. A direct chat has
 * nobody to name.
 */
internal fun ConversationPreview.toMentionNames(): Map<String, String> {
    if (kind != ConversationKind.Group) return emptyMap()
    return MessageMentions.mentionNames(mentionMembers()).mapKeys { (id, _) -> id.value }
}

private fun ConversationPreview.mentionMembers(): List<MentionMember> = participants.map { participant ->
    MentionMember(
        id = participant.profile.id,
        displayName = participant.profile.displayName,
        username = participant.profile.username,
    )
}
