package com.metoly.metochat.feature.chat.impl.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenAwakeLeasesTest {
    @Test
    fun overlappingPlayersRestoreOnlyWhenLastLeaseEnds() {
        var flag = false
        val writes = mutableListOf<Boolean>()
        val leases = ScreenAwakeLeases(read = { flag }, write = { flag = it; writes += it })
        val first = Any()
        val second = Any()
        leases.acquire(first)
        leases.acquire(first) // Duplicate mounts for the same owner do not increase the count.
        leases.acquire(second)
        assertTrue(flag)
        leases.release(first)
        assertTrue(flag)
        leases.release(first)
        assertTrue(flag)
        leases.release(second)
        assertFalse(flag)
        assertTrue(leases.isEmpty)
        assertEquals(listOf(true, false), writes)
    }

    @Test
    fun restoresAnAlreadyEnabledFlagAndCapturesItAgainForANewSession() {
        var flag = true
        val leases = ScreenAwakeLeases(read = { flag }, write = { flag = it })
        val owner = Any()
        leases.acquire(owner)
        leases.release(owner)
        assertTrue(flag)
        flag = false
        leases.acquire(owner)
        assertTrue(flag)
        leases.release(owner)
        assertFalse(flag)
    }
}
