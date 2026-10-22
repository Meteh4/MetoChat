@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.MentionMember
import com.metoly.metochat.core.model.user.UserId

/**
 * Turns the text of a composer into the members it mentions (ADR 0040).
 *
 * The composer inserts a member's name after `@` (the picker does it for you), and this is what
 * reads that back when the message is sent: **only text addresses a member, never a hidden
 * selection** — so a draft, a restored draft and a message typed on another device all mean the
 * same thing, and there is nothing extra to store on the device.
 *
 * Rules, all case-insensitive:
 * - `@` starts a mention only at the start of the text or after anything that is not a letter or
 *   a digit, so an address like `me@metochat.app` mentions nobody;
 * - the longest matching member name wins, so `@Alina` never becomes `@Ali`;
 * - the name must end at a word boundary — `@Alice` is not `@Ali`;
 * - a name that two members share is never used: [MentionMember.mentionName] falls back to the
 *   unique handle for both of them, so the picker can never address two people at once;
 * - a mention of [viewerId] (yourself) is dropped: the server refuses it, and calling yourself by
 *   name is not a notification;
 * - at most [MAX_MENTIONS] mentions, in the order they appear.
 *
 * The server checks every id again (`send_message`): it must be another member of that group, and
 * only a group text message may carry any (MC008 otherwise).
 */
public object MessageMentions {

    /** Mirrors the limit of `send_message`. */
    public const val MAX_MENTIONS: Int = 50

    /** Names shorter than this are not worth the risk of matching a common word. */
    private const val MIN_NAME_LENGTH: Int = 2

    /**
     * The members [text] calls by name, in the order they are mentioned.
     *
     * @param members the group's members (the signed-in user included or not; [viewerId] is always
     *   left out); an empty list — a direct chat, or a chat whose members are not loaded — means
     *   no mentions.
     * @param viewerId the signed-in user, never mentioned.
     */
    public fun mentionedUserIds(
        text: String,
        members: List<MentionMember>,
        viewerId: UserId? = null,
    ): List<UserId> {
        if (text.isEmpty() || members.isEmpty()) return emptyList()

        val names = mentionNames(members)
        val candidates = members.mapNotNull { member ->
            if (member.id == viewerId) return@mapNotNull null
            val name = names.getValue(member.id)
            if (name.length < MIN_NAME_LENGTH) null else Candidate(id = member.id, name = name)
        }.sortedByDescending { it.name.length }
        if (candidates.isEmpty()) return emptyList()

        val found = LinkedHashSet<UserId>()
        var index = 0
        while (index < text.length && found.size < MAX_MENTIONS) {
            val isMentionStart = text[index] == '@' && (index == 0 || !text[index - 1].isLetterOrDigit())
            val candidate = if (isMentionStart) candidates.firstOrNull { it.matchesAt(text, index) } else null
            if (candidate == null) {
                index++
            } else {
                found += candidate.id
                index += candidate.name.length + 1
            }
        }
        return found.toList()
    }

    /**
     * How each member is written after `@`: the display name, unless another member of the same
     * group carries it too — then both fall back to the unique handle, so a name is never
     * ambiguous. A name shorter than [MIN_NAME_LENGTH] falls back to the handle as well: one letter
     * is not worth matching in running text, and the picker must insert something the parser will
     * find again. The picker shows exactly these strings, and the parser looks for exactly these,
     * so a message cannot mention one person while the bubble highlights another.
     *
     * Every string in the result is unique, ignoring case: a display name can be another member's
     * handle ("@ada"), and then `@Ada` would address whichever of the two the participant order
     * puts first. Anyone whose string collides is written as their own handle instead, which is
     * unique by construction.
     */
    public fun mentionNames(members: List<MentionMember>): Map<UserId, String> {
        val counts = members.groupingBy { it.displayName.normalizedName() }.eachCount()
        val byId = members.associateBy { it.id }
        var names = members.associate { member ->
            val name = member.mentionName(counts[member.displayName.normalizedName()] ?: 0)
            member.id to name.takeIf { it.length >= MIN_NAME_LENGTH }.orEmpty().ifEmpty { member.username }
        }
        // Each pass replaces the display names that collide with a handle by that member's own
        // handle, so a collision can only survive one more pass. Handles never collide with each
        // other, so the loop always ends.
        repeat(members.size + 1) {
            val usage = names.values.groupingBy { it.lowercase() }.eachCount()
            val collisions = usage.filterValues { count -> count > 1 }.keys
            if (collisions.isEmpty()) return names
            names = names.mapValues { (id, name) ->
                if (name.lowercase() in collisions) byId.getValue(id).username else name
            }
        }
        return names
    }

    private fun String?.normalizedName(): String = this?.trim()?.lowercase().orEmpty()

    private class Candidate(val id: UserId, val name: String) {

        /** Whether `@` + [name] starts at [at] and ends where the name does. */
        fun matchesAt(text: String, at: Int): Boolean {
            val nameStart = at + 1
            if (nameStart + name.length > text.length) return false
            if (!text.regionMatches(nameStart, name, 0, name.length, ignoreCase = true)) return false
            val end = nameStart + name.length
            return end == text.length || !text[end].isLetterOrDigit()
        }
    }
}
