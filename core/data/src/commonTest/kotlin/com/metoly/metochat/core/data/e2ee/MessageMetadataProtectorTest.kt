@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.database.entity.MessageEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-018, first half: the quote and the link preview beside a sealed message's ciphertext are content, and they are sealed with it.
 *
 * `anotherMessageIdDoesNotOpenTheQuote` and `anotherOwnerDoesNotOpenTheQuote` are the acceptance stated as a test — the payload is bound to both, so a row moved or a
 * database copied shows no quotes at all.
 */
class MessageMetadataProtectorTest {

    private val store = RecordTestVault.store()
    private val protector = MessageMetadataProtector(
        ProtectedRecordStore(WrappingKeyVault(VaultForTest(store), store), CryptoPlatform()),
    )

    @Test
    fun aQuoteBesideACiphertextIsSealedAndComesBack() = runTest {
        val sealed = protector.sealEntity(OWNER, sealedRow())

        val stored = assertNotNull(sealed.replyJson)
        assertTrue(stored.startsWith("sealed1:"))
        assertTrue(!stored.contains("see you at six"), "the quoted sentence must not survive at rest: $stored")
        assertNull(sealed.linkPreviewJson, "the preview travels inside the payload")

        val opened = protector.openEntity(OWNER, sealed)
        assertEquals(REPLY_JSON, opened.replyJson)
        assertEquals(PREVIEW_JSON, opened.linkPreviewJson)
    }

    @Test
    fun aPlaintextConversationKeepsItsColumns() = runTest {
        val plain = sealedRow().copy(isEncrypted = false, ciphertext = null, nonce = null, senderKeyId = null)

        assertEquals(plain, protector.sealEntity(OWNER, plain))
    }

    @Test
    fun aRowWithNothingBesideItIsLeftAlone() = runTest {
        val bare = sealedRow().copy(replyJson = null, linkPreviewJson = null)

        assertEquals(bare, protector.sealEntity(OWNER, bare))
    }

    @Test
    fun anotherMessageIdDoesNotOpenTheQuote() = runTest {
        val sealed = protector.sealEntity(OWNER, sealedRow())

        val opened = protector.openEntity(OWNER, sealed.copy(id = "another-message"))

        assertNull(opened.replyJson, "a quote moved onto another message must not open")
        assertNull(opened.linkPreviewJson)
    }

    @Test
    fun anotherOwnerDoesNotOpenTheQuote() = runTest {
        val sealed = protector.sealEntity(OWNER, sealedRow())

        val opened = protector.openEntity("someone-else", sealed)

        assertNull(opened.replyJson)
    }

    @Test
    fun aLockedVaultLeavesTheRowAsItWasRatherThanDroppingTheQuote() = runTest {
        val locked = RecordTestVault.store()
        locked.lock()
        val overLocked = MessageMetadataProtector(
            ProtectedRecordStore(WrappingKeyVault(VaultForTest(locked), locked), CryptoPlatform()),
        )

        val row = sealedRow()
        assertEquals(row, overLocked.sealEntity(OWNER, row), "an unsealable row is stored as it was, not with its quote deleted")
    }

    @Test
    fun aRowWrittenBeforeThisChangeIsReadAsItIs() = runTest {
        // Every row written before P01-018 has its quote and preview in these columns as plain JSON.
        val legacy = sealedRow()

        val opened = protector.openEntity(OWNER, legacy)

        assertEquals(legacy, opened, "a legacy row is readable without a migration step")
    }

    @Test
    fun aLegacyRowIsSealedOnItsNextWrite() = runTest {
        val legacy = sealedRow()

        val sealed = protector.sealEntity(OWNER, protector.openEntity(OWNER, legacy))

        assertTrue(assertNotNull(sealed.replyJson).startsWith("sealed1:"), "the next write moves it, so the migration needs no pass over the table")
    }

    private fun sealedRow() = MessageEntity(
        id = MESSAGE_ID,
        conversationId = "conversation-1",
        senderId = "alice",
        clientId = "client-1",
        sentAtMicros = 1_793_000_000_000_000,
        contentJson = MESSAGE_CONTENT,
        replyJson = REPLY_JSON,
        linkPreviewJson = PREVIEW_JSON,
        ciphertext = "ciphertext",
        nonce = "nonce",
        senderKeyId = "key-1",
        isEncrypted = true,
    )

    private companion object {
        const val OWNER = "user-1"
        const val MESSAGE_ID = "message-1"
        const val MESSAGE_CONTENT = "{\"type\":\"encrypted\"}"
        const val REPLY_JSON = "{\"messageId\":\"m1\",\"text\":\"see you at six\"}"
        const val PREVIEW_JSON = "{\"url\":\"https://example.com/a\",\"title\":\"A page\"}"
    }
}
