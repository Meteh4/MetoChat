@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.collections.immutable.persistentListOf

class MentionDraftTest {

    private val ada = MentionCandidateUi(
        userId = "ada",
        name = "Ada Lovelace",
        handle = "@ada",
        insertName = "Ada Lovelace",
    )
    private val grace = MentionCandidateUi(
        userId = "grace",
        name = "Grace",
        handle = "@grace",
        insertName = "Grace",
    )
    private val candidates = persistentListOf(ada, grace)

    @Test
    fun `an at at the start lists everyone`() {
        val draft = mentionDraftAt("@", cursor = 1, candidates = candidates)

        assertNotNull(draft)
        assertEquals(0, draft.start)
        assertEquals("", draft.query)
        assertEquals(listOf("ada", "grace"), draft.matches.map { it.userId })
    }

    @Test
    fun `typing narrows the list by name, handle or a later word`() {
        assertEquals(listOf("grace"), mentionDraftAt("@Gra", 4, candidates)?.matches?.map { it.userId })
        assertEquals(listOf("grace"), mentionDraftAt("@gra", 4, candidates)?.matches?.map { it.userId })
        assertEquals(listOf("ada"), mentionDraftAt("@Lov", 4, candidates)?.matches?.map { it.userId })
    }

    @Test
    fun `a name with a space stays one query`() {
        val text = "Hi @Ada Lov"
        val draft = mentionDraftAt(text, cursor = text.length, candidates = candidates)

        assertNotNull(draft)
        assertEquals(3, draft.start)
        assertEquals("Ada Lov", draft.query)
        assertEquals(listOf("ada"), draft.matches.map { it.userId })
    }

    @Test
    fun `a complete name followed by a space closes the list`() {
        val text = "@Ada Lovelace "
        assertNull(mentionDraftAt(text, cursor = text.length, candidates = candidates))
    }

    @Test
    fun `an address never opens the list`() {
        val text = "write me@ada"
        assertNull(mentionDraftAt(text, cursor = text.length, candidates = candidates))
        assertNull(mentionDraftAt("a@b".trim(), cursor = 3, candidates = candidates))
    }

    @Test
    fun `a caret in the middle of a word still finds the mention in front of it`() {
        val text = "@Grace and @Ada Lovelace"
        val draft = mentionDraftAt(text, cursor = text.indexOf(" Lovelace") + 4, candidates = candidates)

        assertNotNull(draft)
        assertEquals(text.indexOf('@', startIndex = 1), draft.start)
        assertEquals("Ada Lov", draft.query)
    }

    @Test
    fun `nothing matches nothing`() {
        assertNull(mentionDraftAt("@zzz", cursor = 4, candidates = candidates))
    }

    @Test
    fun `the fragment closed with escape does not reopen`() {
        assertNull(mentionDraftAt("@Ada", cursor = 4, candidates = candidates, dismissed = "Ada"))
        assertNotNull(mentionDraftAt("@Ad", cursor = 3, candidates = candidates, dismissed = "Ada"))
    }

    @Test
    fun `a direct chat with no candidates never shows the list`() {
        assertNull(mentionDraftAt("@", cursor = 1, candidates = persistentListOf()))
    }

    @Test
    fun `an absurdly long fragment is a sentence, not a mention`() {
        val text = "@" + "a".repeat(40)
        assertNull(mentionDraftAt(text, cursor = text.length, candidates = candidates))
    }

    @Test
    fun `picking writes the name and a space`() {
        assertEquals("@Ada Lovelace ", ada.token())
    }
}
