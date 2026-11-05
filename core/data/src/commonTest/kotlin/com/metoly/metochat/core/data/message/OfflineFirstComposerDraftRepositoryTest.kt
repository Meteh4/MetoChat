@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest

/**
 * The drafts of the composer on the device (ADR 0034): the text comes back with the reply it
 * quotes, an empty composer keeps no row, an unreadable quote never takes the text with it, and
 * nothing is read or written for an account the database does not belong to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstComposerDraftRepositoryTest {

    private val conversationId = ConversationId("conversation")
    private val drafts = FakeComposerDraftDao()
    private val owner = FakeLocalDataOwner(USER_ID)
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(UPDATED_AT_SECONDS)
    }
    private val repository = OfflineFirstComposerDraftRepository(drafts = drafts, owner = owner, clock = clock)

    private val quote = ReplyPreview(
        messageId = MessageId("message"),
        senderId = UserId("jane"),
        kind = MessageKind.Text,
        text = "See you at six",
    )

    @Test
    fun aDraftComesBackWithTheReplyItQuotes() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way", replyTo = quote))

        assertEquals(ComposerDraft(text = "On my way", replyTo = quote), repository.readDraft(conversationId))
        assertEquals(UPDATED_AT_SECONDS * 1_000_000, drafts.rows.value[conversationId.value]?.updatedAtMicros)
    }

    @Test
    fun anEmptyDraftKeepsNoRow() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way"))
        repository.saveDraft(conversationId, ComposerDraft(text = "   "))

        assertNull(repository.readDraft(conversationId))
        assertTrue(drafts.rows.value.isEmpty())
    }

    @Test
    fun aQuoteThisVersionCannotReadKeepsTheText() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way", replyTo = quote))
        drafts.rows.value = drafts.rows.value.mapValues { (_, row) -> row.copy(replyJson = "{not json") }

        val stored = repository.readDraft(conversationId)

        assertNotNull(stored)
        assertEquals("On my way", stored.text)
        assertNull(stored.replyTo)
    }

    @Test
    fun withoutTheAccountNothingIsReadOrWritten() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way"))
        owner.userId.value = null

        assertNull(repository.readDraft(conversationId))
        repository.saveDraft(conversationId, ComposerDraft(text = "Another thought"))
        assertEquals("On my way", drafts.rows.value[conversationId.value]?.text)
    }

    private companion object {
        const val USER_ID = "me"
        const val UPDATED_AT_SECONDS = 1_793_000_000L
    }
}
