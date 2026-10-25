@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_error_network
import com.metoly.metochat.feature.profile.impl.resources.profile_error_session_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_error_unknown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The two pure wording choices of the sheet: error copy and how a person is named. */
class BlockedUsersCopyTest {

    @Test
    fun aBlockRefusalStillReadsLikeAnUnknownFailure() {
        // ADR 0029 §3: even on the blocker's own screen the reason has no sentence of its own.
        assertEquals(Res.string.profile_error_unknown, FriendError.Blocked.message())
        assertEquals(FriendError.Unknown.message(), FriendError.Blocked.message())
    }

    @Test
    fun actionableErrorsKeepTheirOwnCopy() {
        assertEquals(Res.string.profile_error_network, FriendError.Network.message())
        assertEquals(Res.string.profile_error_session_expired, FriendError.SessionExpired.message())
    }

    @Test
    fun aPersonIsNamedByDisplayNameElseHandle() {
        val named = BlockedUser(UserId("u1"), "elif", "Elif Yilmaz", null, epoch)
        val handleOnly = BlockedUser(UserId("u2"), "bot", "  ", null, epoch)

        assertEquals("Elif Yilmaz", named.toUi().name)
        assertEquals("@elif", named.toUi().handle)
        assertEquals("@bot", handleOnly.toUi().name)
        assertEquals("@bot", handleOnly.toUi().handle)
    }

    private val epoch = Instant.parse("2026-10-25T03:00:00Z")
}
