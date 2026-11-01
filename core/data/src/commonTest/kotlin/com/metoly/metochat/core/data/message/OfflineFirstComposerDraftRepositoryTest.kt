@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsNativeDraftStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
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
    private val routingRemote = FakeMlsRoutingRemoteDataSource()
    private val protectedDrafts = mutableMapOf<String, ComposerDraft>()
    private val native = object : MlsNativeDraftStore {
        override suspend fun readDraft(ownerId: String, conversationId: String): ComposerDraft? =
            protectedDrafts["$ownerId/$conversationId"]
        override suspend fun saveDraft(ownerId: String, conversationId: String, draft: ComposerDraft) {
            protectedDrafts["$ownerId/$conversationId"] = draft
        }
        override suspend fun clearDraft(ownerId: String, conversationId: String) {
            protectedDrafts.remove("$ownerId/$conversationId")
        }
    }
    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochSeconds(UPDATED_AT_SECONDS)
    }
    private val repository = OfflineFirstComposerDraftRepository(
        drafts = drafts, owner = owner, clock = clock,
        mlsRouting = MlsRoutingGate(routingRemote, owner), native = native,
        legacyWriteFixturesEnabled = true, // Historical Room-draft tests exercise the old path.
    )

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
    fun firstReleaseDoesNotReadOrWriteRoomDraftsForAnExplicitLegacyChat() = runTest {
        val release = OfflineFirstComposerDraftRepository(
            drafts, owner, clock, MlsRoutingGate(routingRemote, owner), native,
        )
        release.saveDraft(conversationId, ComposerDraft(text = "unsendable plaintext", replyTo = quote))
        assertTrue(drafts.rows.value.isEmpty())
        assertNull(release.readDraft(conversationId))
        // Read/erasure of historical user data remains possible via the dedicated clear action.
        repository.saveDraft(conversationId, ComposerDraft("historical row"))
        assertNull(release.readDraft(conversationId))
        release.clearDraft(conversationId)
        assertTrue(drafts.rows.value.isEmpty())
        routingRemote.protectedConversations += conversationId.value
        release.saveDraft(conversationId, ComposerDraft("native only"))
        assertEquals("native only", release.readDraft(conversationId)?.text)
        assertTrue(drafts.rows.value.isEmpty())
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
    fun mlsDraftsUseNativeProtectedStoreAndEraseStaleRoomPlaintext() = runTest {
        repository.saveDraft(conversationId, ComposerDraft("Stale plaintext"))
        routingRemote.protectedConversations += conversationId.value
        val protected = ComposerDraft("Only in native", quote)
        repository.saveDraft(conversationId, protected)
        assertTrue(drafts.rows.value.isEmpty())
        assertEquals(protected, repository.readDraft(conversationId))
        assertEquals(protected, protectedDrafts["$USER_ID/${conversationId.value}"])
        repository.clearDraft(conversationId)
        assertTrue(protectedDrafts.isEmpty())
    }

    @Test
    fun localMlsGroupOverridesServerLegacyAnswerForPrivateComposerDrafts() = runTest {
        val groups = FakeMlsApplicationStore(USER_ID, "test-device", "test-group")
        val privateRepository = OfflineFirstComposerDraftRepository(
            drafts, owner, clock, MlsRoutingGate(routingRemote, owner), native, groups,
        )
        privateRepository.saveDraft(conversationId, ComposerDraft("Encrypted at rest", quote))
        assertTrue(drafts.rows.value.isEmpty())
        assertEquals("Encrypted at rest", privateRepository.readDraft(conversationId)?.text)
        assertEquals("Encrypted at rest", protectedDrafts["$USER_ID/${conversationId.value}"]?.text)

        routingRemote.failure = IllegalStateException("offline")
        assertEquals("Encrypted at rest", privateRepository.readDraft(conversationId)?.text)
        groups.localGroupError = true
        privateRepository.saveDraft(conversationId, ComposerDraft("Do not use plaintext fallback"))
        assertTrue(drafts.rows.value.isEmpty(), "A locked native vault cannot authorize a Room draft")
        assertNull(privateRepository.readDraft(conversationId))
    }

    @Test
    fun unknownRoutingNeverWritesPlaintextAndDoesNotReadAStaleDraft() = runTest {
        repository.saveDraft(conversationId, ComposerDraft("Stale plaintext"))
        routingRemote.failure = IllegalStateException("offline")
        repository.saveDraft(conversationId, ComposerDraft("Sensitive pending text"))
        assertEquals("Stale plaintext", drafts.rows.value[conversationId.value]?.text)
        assertNull(repository.readDraft(conversationId))
        assertTrue(protectedDrafts.isEmpty())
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
