@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GroupKeyRecipientsTest {
    private val alice = GroupMemberIdentity("alice", "alice-key", "alice-key")
    private val bob = GroupMemberIdentity("bob", "bob-key", "bob-key")
    private val members = listOf("alice", "bob")

    @Test
    fun requiresEveryMemberAndPinBeforeDistributing() {
        val result = assertNotNull(groupKeyRecipients("group", 2, "alice", members, listOf(bob, alice)))
        assertEquals(listOf(alice, bob), result.recipients)
        assertNull(groupKeyRecipients("group", 2, "alice", members, listOf(alice)))
        assertNull(groupKeyRecipients("group", 2, "alice", members, listOf(alice, bob.copy(pinnedKey = null))))
        assertNull(groupKeyRecipients("group", 2, "alice", members, listOf(alice, bob.copy(directoryKey = "new-key"))))
        assertNull(groupKeyRecipients("group", 2, "alice", members, listOf(alice, bob.copy(directoryKey = null))))
        assertNull(groupKeyRecipients("group", 2, "alice", members, listOf(alice, bob.copy(userId = "mallory"))))
    }

    @Test
    fun refusesDuplicateMembershipOrReusedKeys() {
        assertNull(groupKeyRecipients("group", 1, "alice", listOf("alice", "alice"), listOf(alice, alice)))
        assertNull(groupKeyRecipients("group", 1, "alice", members, listOf(alice, bob.copy(directoryKey = "alice-key", pinnedKey = "alice-key"))))
        assertNull(groupKeyRecipients("group", 0, "alice", members, listOf(alice, bob)))
        assertNull(groupKeyRecipients("group", 1, "mallory", members, listOf(alice, bob)))
        assertNull(groupKeyRecipients("group", 1, "alice", List(101) { "member-$it" }, emptyList()))
    }
}
