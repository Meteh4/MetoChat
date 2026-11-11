@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-015: a draft opens under the account and the conversation it was written for, and under nothing else.
 *
 * This is the acceptance in the box, taken literally: the same sealed row is opened with a swapped owner and with a swapped conversation, and both must fail.
 */
class ComposerDraftProtectorTest {

    private val store = RecordTestVault.store()
    private val crypto = CryptoPlatform()
    private val protector = draftProtector(store)

    private fun draftProtector(store: RecordTestVault.MapBackedCiphertextStore): ComposerDraftProtector =
        ComposerDraftProtector(ProtectedRecordStore(WrappingKeyVault(VaultForTest(store), store), crypto))

    @Test
    fun aDraftComesBackWithItsQuote() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CONVERSATION, "On my way", REPLY_JSON))

        val opened = assertIs<DraftOpen.Sealed>(protector.open(OWNER, CONVERSATION, sealed))
        assertEquals("On my way", opened.text)
        assertEquals(REPLY_JSON, opened.replyJson)
    }

    @Test
    fun theStoredRowIsNotTheSentenceThatWasTyped() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CONVERSATION, "On my way", REPLY_JSON))

        assertTrue(sealed.startsWith("sealed1:"))
        assertTrue(!sealed.contains("On my way"), "the draft text must not survive in the stored string: $sealed")
        assertTrue(!sealed.contains("See you at six"), "nor the quoted message")
    }

    @Test
    fun anotherOwnersDraftDoesNotOpen() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CONVERSATION, "On my way", null))

        assertIs<DraftOpen.Refused>(protector.open("someone-else", CONVERSATION, sealed))
    }

    @Test
    fun theSameOwnerInAnotherConversationDoesNotOpenIt() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CONVERSATION, "On my way", null))

        assertIs<DraftOpen.Refused>(protector.open(OWNER, "another-conversation", sealed))
    }

    @Test
    fun aTamperedRowDoesNotOpen() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CONVERSATION, "On my way", null))
        val tampered = sealed.dropLast(2) + "AA"

        assertIs<DraftOpen.Refused>(protector.open(OWNER, CONVERSATION, tampered))
    }

    @Test
    fun aRowWrittenBeforeSealingIsReadAsItIs() = runTest {
        val opened = assertIs<DraftOpen.Legacy>(protector.open(OWNER, CONVERSATION, "On my way"))

        assertEquals("On my way", opened.text)
        assertNull(opened.replyJson, "a legacy row keeps its quote in the neighbouring column, which the repository still reads")
    }

    @Test
    fun aLockedVaultSavesNothingAndSaysWhy() = runTest {
        val locked = RecordTestVault.store()
        locked.lock()
        val protectorOverLockedVault = draftProtector(locked)

        assertNull(protectorOverLockedVault.seal(OWNER, CONVERSATION, "On my way", null))
        assertEquals(VaultState.Locked, protectorOverLockedVault.lastState)
    }

    private companion object {
        const val OWNER = "user-1"
        const val CONVERSATION = "conversation-1"
        const val REPLY_JSON = "{\"messageId\":\"m1\"}"
    }
}
