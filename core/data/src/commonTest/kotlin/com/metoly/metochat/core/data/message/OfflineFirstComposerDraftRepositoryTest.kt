@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.ComposerDraftProtector
import com.metoly.metochat.core.data.e2ee.RecordTestVault
import com.metoly.metochat.core.data.e2ee.ProtectedRecordStore
import com.metoly.metochat.core.data.e2ee.VaultForTest
import com.metoly.metochat.core.data.e2ee.WrappingKeyVault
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
 * The drafts of the composer on the device (ADR 0034, P01-015): the text comes back with the reply it quotes,
 * the row itself holds neither of them in the clear, a row that does not authenticate shows no draft at all,
 * an empty composer keeps no row, and nothing is read or written for an account the database does not belong to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstComposerDraftRepositoryTest {

    private val conversationId = ConversationId("conversation")
    private val drafts = FakeComposerDraftDao()
    private val owner = FakeLocalDataOwner(USER_ID)
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(UPDATED_AT_SECONDS)
    }
    private val vaultStore = RecordTestVault.store()
    private val protector = ComposerDraftProtector(
        ProtectedRecordStore(WrappingKeyVault(VaultForTest(vaultStore), vaultStore), CryptoPlatform()),
    )
    private val repository = OfflineFirstComposerDraftRepository(drafts = drafts, owner = owner, clock = clock, protector = protector)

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
    fun aDraftThatDoesNotOpenShowsNothingRatherThanAFragment() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way", replyTo = quote))
        // A truncated or edited row: the sealed payload no longer authenticates.
        drafts.rows.value = drafts.rows.value.mapValues { (_, row) -> row.copy(text = row.text.dropLast(4)) }

        assertNull(repository.readDraft(conversationId), "half a draft is not a draft")
    }

    @Test
    fun withoutTheAccountNothingIsReadOrWritten() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way"))
        owner.userId.value = null

        assertNull(repository.readDraft(conversationId))
        val before = drafts.rows.value.getValue(conversationId.value)
        repository.saveDraft(conversationId, ComposerDraft(text = "Another thought"))

        assertEquals(before, drafts.rows.value.getValue(conversationId.value), "a signed-out save changes nothing")
    }

    @Test
    fun theStoredRowNeverHoldsTheSentenceThatWasTyped() = runTest {
        repository.saveDraft(conversationId, ComposerDraft(text = "On my way", replyTo = quote))

        val row = drafts.rows.value.getValue(conversationId.value)

        assertTrue(!row.text.contains("On my way"), "the draft must be sealed at rest: ${row.text}")
        assertNull(row.replyJson, "the quote travels inside the sealed payload, not beside it")
        assertEquals(ComposerDraft(text = "On my way", replyTo = quote), repository.readDraft(conversationId))
    }

    private companion object {
        const val USER_ID = "me"
        const val UPDATED_AT_SECONDS = 1_793_000_000L
    }
}
