package com.metoly.metochat.feature.chat.impl.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Normal encrypted chats stay quiet; only an actionable security exception interrupts them. */
class ChatSecurityAttentionTest {
    @Test
    fun firstContactAndOptionalLocalComparisonNeedNoWarning() {
        val firstContact = ChatSecurityUi(safetyNumber = "ABCD", isPeerIdentified = true)
        assertNull(firstContact.attention())
        assertNull(firstContact.copy(isVerified = true).attention())
    }

    @Test
    fun changedRejectedAndMisidentifiedKeysRequireDistinctAttention() {
        val current = ChatSecurityUi(safetyNumber = "ABCD", isPeerIdentified = true)
        assertEquals(
            ChatSecurityAttention.KeyChanged,
            current.copy(changedSafetyNumber = "1234").attention(),
        )
        assertEquals(ChatSecurityAttention.NumberRejected, current.copy(isRejected = true).attention())
        assertEquals(ChatSecurityAttention.NumberRejected, current.copy(isMismatch = true).attention())
        assertEquals(ChatSecurityAttention.PeerMismatch, current.copy(isPeerIdentified = false).attention())
        assertEquals(
            ChatSecurityAttention.KeyChanged,
            current.copy(changedSafetyNumber = "1234", isRejected = true).attention(),
        )
    }
}
