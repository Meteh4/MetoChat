@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import com.metoly.metochat.core.domain.message.MessageActionPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReactionEmojiCatalogTest {

    @Test
    fun allCatalogEntriesAreUniqueNonEmptyAndMatchServerCheckConstraint() {
        val entries = ReactionEmojiCatalog.allEntries
        assertTrue(entries.size >= 250, "Expected 250+ curated RGI emojis across all categories")

        val unique = entries.map(ReactionEmojiEntry::emoji).toSet()
        assertEquals(entries.size, unique.size, "Duplicate emoji strings would crash LazyVerticalGrid keys")

        for (entry in entries) {
            assertEquals(
                entry.emoji,
                MessageActionPolicy.canonicalizeReactionEmoji(entry.emoji),
                "Catalog entry ${entry.emoji} (${entry.name}) must already be in canonical RGI form",
            )
            assertTrue(
                MessageActionPolicy.isValidReactionEmoji(entry.emoji),
                "Emoji ${entry.emoji} (${entry.name}) violates message_reactions_emoji_check",
            )
            assertTrue(entry.name.isNotBlank())
        }
    }

    @Test
    fun quickReactionsMatchCatalogSequencesVerbatim() {
        val catalogSet = ReactionEmojiCatalog.allEntries.map(ReactionEmojiEntry::emoji).toSet()
        for (quick in MessageActionPolicy.QUICK_REACTIONS) {
            assertTrue(quick in catalogSet, "Quick reaction $quick must match catalog sequence verbatim")
        }
    }

    @Test
    fun accessibilityLabelsPairGlyphWithEnglishNameAndFallbackGracefully() {
        assertEquals("🔥, Fire", ReactionEmojiCatalog.accessibilityLabel("🔥"))
        assertEquals("❤️, Red heart", ReactionEmojiCatalog.accessibilityLabel("❤"))
        assertEquals("🧑🏽‍🚀", ReactionEmojiCatalog.accessibilityLabel("🧑🏽‍🚀"))
    }

    @Test
    fun initialCategoryAndVisibleTabsAdaptToRecentReactions() {
        assertEquals(ReactionEmojiCategory.Smileys, ReactionEmojiCatalog.initialCategory(emptyList()))
        assertFalse(ReactionEmojiCategory.Recent in ReactionEmojiCatalog.visibleCategories(emptyList()))

        val recents = listOf("❤", "🔥", "🎉")
        assertEquals(ReactionEmojiCategory.Recent, ReactionEmojiCatalog.initialCategory(recents))
        assertEquals(ReactionEmojiCategory.Recent, ReactionEmojiCatalog.visibleCategories(recents).first())
        assertEquals(listOf("❤️", "🔥", "🎉"), ReactionEmojiCatalog.entriesFor(ReactionEmojiCategory.Recent, recents))
    }

    @Test
    fun searchFindsKeywordsSynonymsAndMultiWordQueriesAcrossAllCategories() {
        val fireMatches = ReactionEmojiCatalog.resolve(
            query = "lit",
            category = ReactionEmojiCategory.Flags,
            recentReactions = emptyList(),
        )
        assertTrue("🔥" in fireMatches)

        val partyPopper = ReactionEmojiCatalog.resolve(
            query = "party popper",
            category = ReactionEmojiCategory.Smileys,
            recentReactions = emptyList(),
        )
        assertEquals("🎉", partyPopper.first())

        val flagMatches = ReactionEmojiCatalog.resolve(
            query = "turkiye",
            category = ReactionEmojiCategory.Smileys,
            recentReactions = emptyList(),
        )
        assertEquals("🇹🇷", flagMatches.first())
    }

    @Test
    fun singleEmojiPassesThroughMultiEmojiSplitsIntoDistinctTilesAndPlainWordsDoNotSmuggle() {
        val skinTonedAstronaut = "🧑🏽‍🚀"
        assertEquals(skinTonedAstronaut, ReactionEmojiCatalog.customEmojiQueryCandidate(skinTonedAstronaut))
        assertEquals(
            skinTonedAstronaut,
            ReactionEmojiCatalog.resolve(
                query = skinTonedAstronaut,
                category = ReactionEmojiCategory.Smileys,
                recentReactions = emptyList(),
            ).first(),
        )

        // Multi-emoji input splits cleanly into individual single-emoji candidates instead of a combined string.
        assertNull(ReactionEmojiCatalog.customEmojiQueryCandidate("🔥🔥"))
        assertEquals(
            listOf("🇹🇷", "🇦🇿"),
            ReactionEmojiCatalog.resolve(
                query = "🇹🇷🇦🇿",
                category = ReactionEmojiCategory.Smileys,
                recentReactions = emptyList(),
            ).take(2),
        )

        assertNull(ReactionEmojiCatalog.customEmojiQueryCandidate("lol"))
        assertNull(ReactionEmojiCatalog.customEmojiQueryCandidate("100"))
        assertNull(ReactionEmojiCatalog.customEmojiQueryCandidate("xyznonexistent"))
    }
}
