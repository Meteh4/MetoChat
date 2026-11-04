@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

public class MlsHistoryArchiveCipherTest {
    private val owner = "11111111-1111-1111-1111-111111111111"
    private val otherOwner = "22222222-2222-2222-2222-222222222222"
    private val chat = "33333333-3333-3333-3333-333333333333"
    private val otherChat = "44444444-4444-4444-4444-444444444444"
    private val message = "55555555-5555-5555-5555-555555555555"
    private val otherMessage = "66666666-6666-6666-6666-666666666666"

    @Test
    public fun archiveIsOwnerChatAndMessageBoundAndNeverReusesSealedBytes(): Unit {
        val cipher = MlsHistoryArchiveCipher()
        val key = cipher.newKey()
        val plaintext = "opened native MLS history".encodeToByteArray()
        val record = cipher.seal(key, owner, chat, message, plaintext)
        assertEquals(cipher.keyId(key), record.keyId)
        assertContentEquals(plaintext, cipher.open(key, owner, chat, message, record))
        assertNull(cipher.open(cipher.newKey(), owner, chat, message, record))
        assertNull(cipher.open(key, otherOwner, chat, message, record))
        assertNull(cipher.open(key, owner, otherChat, message, record))
        assertNull(cipher.open(key, owner, chat, otherMessage, record))
        assertNull(cipher.open(key, owner, chat, message, record.copy(keyId = "b".repeat(64))))
        assertNull(cipher.open(key, owner, chat, message, record.copy(nonce = "x".repeat(16))))
        assertNull(cipher.open(key, owner, chat, message, record.copy(ciphertext = "x".repeat(48))))
        assertNotEquals(record.nonce, cipher.seal(key, owner, chat, message, plaintext).nonce)
        assertNotNull(record.ciphertext)
    }

    @Test
    public fun malformedOrOversizedRecordFailsClosed(): Unit {
        val cipher = MlsHistoryArchiveCipher()
        val key = cipher.newKey()
        val record = cipher.seal(key, owner, chat, message, byteArrayOf(42))
        assertNull(cipher.open(key, owner, chat, message, record.copy(nonce = "!".repeat(16))))
        assertNull(cipher.open(key, owner, chat, message, record.copy(ciphertext = "x".repeat(349549))))
        assertNull(cipher.open(key, owner, chat, message, record.copy(ciphertext = "noncanonical==")))
        assertNull(cipher.open(ByteArray(31), owner, chat, message, record))
        assertNull(cipher.open(key, "invalid", chat, message, record))
        assertFailsWith<IllegalArgumentException> { cipher.seal(ByteArray(31), owner, chat, message, byteArrayOf(42)) }
        assertFailsWith<IllegalArgumentException> { cipher.seal(key, owner, chat, message, byteArrayOf()) }
        assertFailsWith<IllegalArgumentException> {
            cipher.seal(key, owner, chat, message, ByteArray(256 * 1024 + 1))
        }
        assertFailsWith<IllegalArgumentException> { cipher.seal(key, owner, chat, "bad id", byteArrayOf(42)) }
    }
}
