@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.Serializable

/** Browseable sections of the custom reaction emoji picker. */
@Immutable
@Serializable
internal enum class ReactionEmojiCategory {
    Recent,
    Smileys,
    People,
    Hearts,
    Animals,
    Food,
    Activities,
    Travel,
    Flags,
}

/** One searchable emoji in [ReactionEmojiCatalog]. */
@Immutable
internal data class ReactionEmojiEntry(
    val emoji: String,
    val name: String,
    val keywords: ImmutableList<String>,
    val category: ReactionEmojiCategory,
)

/**
 * Device-local RGI emoji catalog and keyword search for message reactions.
 *
 * Searching runs across every category plus UAX #29 emoji clusters entered from the platform
 * emoji keyboard, splitting multi-emoji pastes into distinct single-emoji candidates so every
 * reaction sent to the server remains strictly one canonical emoji (`1..16` code points).
 */
internal object ReactionEmojiCatalog {

    val allEntries: ImmutableList<ReactionEmojiEntry> = buildList {
        addAll(ReactionEmojiSmileysAndPeople)
        addAll(ReactionEmojiHeartsAnimalsFood)
        addAll(ReactionEmojiActivitiesTravelFlags)
    }.distinctBy(ReactionEmojiEntry::emoji).toImmutableList()

    private val namesByEmoji: Map<String, String> =
        allEntries.associate { it.emoji to it.name }

    private val entriesByCategory: Map<ReactionEmojiCategory, ImmutableList<String>> =
        ReactionEmojiCategory.entries
            .filterNot { it == ReactionEmojiCategory.Recent }
            .associateWith { category ->
                allEntries
                    .filter { it.category == category }
                    .map(ReactionEmojiEntry::emoji)
                    .toImmutableList()
            }

    /** Spoken label pairing the glyph with its English name when known (`R-COMP-28`). */
    fun accessibilityLabel(emoji: String): String {
        val canonical = MessageActionPolicy.canonicalizeReactionEmoji(emoji)
        val name = namesByEmoji[canonical]
        return if (name != null) "$canonical, $name" else canonical
    }

    /** Opens on `Recent` when the user has history, matching the sticker picker's shelf behavior. */
    fun initialCategory(recentReactions: List<String>): ReactionEmojiCategory =
        if (recentReactions.any(MessageActionPolicy::isValidReactionEmoji)) {
            ReactionEmojiCategory.Recent
        } else {
            ReactionEmojiCategory.Smileys
        }

    /** Categories visible in the filter strip (`Recent` appears only once there is history). */
    fun visibleCategories(recentReactions: List<String>): ImmutableList<ReactionEmojiCategory> =
        if (recentReactions.any(MessageActionPolicy::isValidReactionEmoji)) {
            AllCategories
        } else {
            CategoriesWithoutRecent
        }

    /** Emojis belonging to a single browseable [category]. */
    fun entriesFor(
        category: ReactionEmojiCategory,
        recentReactions: List<String>,
    ): ImmutableList<String> = when (category) {
        ReactionEmojiCategory.Recent -> recentReactions
            .map(MessageActionPolicy::canonicalizeReactionEmoji)
            .filter(MessageActionPolicy::isValidReactionEmoji)
            .distinct()
            .toImmutableList()
        else -> entriesByCategory[category] ?: persistentListOf()
    }

    /** Resolves visible emojis for the current search [query] or selected [category]. */
    fun resolve(
        query: String,
        category: ReactionEmojiCategory,
        recentReactions: List<String>,
    ): ImmutableList<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return entriesFor(category, recentReactions)

        val directClusters = MessageActionPolicy.splitEmojiGraphemes(trimmed).distinct()
        val canonicalQuery = MessageActionPolicy.canonicalizeReactionEmoji(trimmed)
        val tokens = trimmed.lowercase().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        val ranked = allEntries.mapNotNull { entry ->
            val score = matchScore(entry = entry, canonicalQuery = canonicalQuery, tokens = tokens)
            if (score == null) null else RankedEmoji(emoji = entry.emoji, score = score)
        }.sortedBy(RankedEmoji::score)

        return buildList {
            addAll(directClusters)
            for (item in ranked) {
                if (item.emoji !in directClusters) add(item.emoji)
            }
        }.toImmutableList()
    }

    /** Returns the single canonical emoji if [rawQuery] represents exactly one emoji cluster. */
    internal fun customEmojiQueryCandidate(rawQuery: String): String? =
        MessageActionPolicy.splitEmojiGraphemes(rawQuery).singleOrNull()

    private fun matchScore(
        entry: ReactionEmojiEntry,
        canonicalQuery: String,
        tokens: List<String>,
    ): Int? {
        if (entry.emoji == canonicalQuery) return SCORE_EXACT_EMOJI
        if (tokens.isEmpty()) return null
        val nameLower = entry.name.lowercase()
        val nameWords = nameLower.split(WHITESPACE_REGEX)
        var worstTokenRank = SCORE_EXACT_WORD
        for (token in tokens) {
            val rank = tokenRank(token = token, nameLower = nameLower, nameWords = nameWords, keywords = entry.keywords)
                ?: return null
            if (rank > worstTokenRank) worstTokenRank = rank
        }
        return worstTokenRank
    }

    private fun tokenRank(
        token: String,
        nameLower: String,
        nameWords: List<String>,
        keywords: List<String>,
    ): Int? = when {
        nameWords.any { it == token } || keywords.any { it == token } -> SCORE_EXACT_WORD
        nameWords.any { it.startsWith(token) } -> SCORE_NAME_PREFIX
        keywords.any { it.startsWith(token) } -> SCORE_KEYWORD_PREFIX
        nameLower.contains(token) || keywords.any { it.contains(token) } -> SCORE_SUBSTRING
        else -> null
    }

    private data class RankedEmoji(val emoji: String, val score: Int)

    private val AllCategories: ImmutableList<ReactionEmojiCategory> =
        ReactionEmojiCategory.entries.toImmutableList()
    private val CategoriesWithoutRecent: ImmutableList<ReactionEmojiCategory> =
        ReactionEmojiCategory.entries.filterNot { it == ReactionEmojiCategory.Recent }.toImmutableList()

    private val WHITESPACE_REGEX = Regex("\\s+")
    private const val SCORE_EXACT_EMOJI = 0
    private const val SCORE_EXACT_WORD = 1
    private const val SCORE_NAME_PREFIX = 2
    private const val SCORE_KEYWORD_PREFIX = 3
    private const val SCORE_SUBSTRING = 4
}
