@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.invite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserInviteLinkTest {

    @Test
    fun buildProducesTheCanonicalLink() {
        assertEquals("metochat://user/janedoe", UserInviteLink.build("@JaneDoe"))
        assertEquals("metochat://user/jane_doe", UserInviteLink.build(" jane_doe "))
    }

    @Test
    fun buildRefusesAnInvalidHandle() {
        assertNull(UserInviteLink.build(""))
        assertNull(UserInviteLink.build("ab"))
        assertNull(UserInviteLink.build("john doe"))
        assertNull(UserInviteLink.build("a".repeat(21)))
    }

    @Test
    fun buildAndParseRoundTrip() {
        val handle = "metoly_42"
        assertEquals(handle, UserInviteLink.build(handle)?.let(UserInviteLink::parse))
    }

    @Test
    fun parseAcceptsCaseInsensitiveSchemeHostAndAtPrefix() {
        assertEquals("jane_doe", UserInviteLink.parse("METOCHAT://USER/@Jane_Doe"))
    }

    @Test
    fun parseDecodesOneLevelOfPercentEncoding() {
        assertEquals("jane", UserInviteLink.parse("metochat://user/%6Aane"))
        assertEquals("jane", UserInviteLink.parse("metochat://user/%40jane"))
    }

    @Test
    fun parseIgnoresQueryAndFragmentButNotExtraPathSegments() {
        assertEquals("jane", UserInviteLink.parse("metochat://user/jane?ref=qr#scan"))
        assertEquals("jane", UserInviteLink.parse("metochat://user/jane/"))
        assertNull(UserInviteLink.parse("metochat://user/jane/extra"))
        assertNull(UserInviteLink.parse("metochat://user/"))
    }

    @Test
    fun parseAcceptsABareHandleForTheInviteField() {
        assertEquals("jane", UserInviteLink.parse("  @Jane  "))
        assertEquals("jane", UserInviteLink.parse("jane"))
        assertNull(UserInviteLink.parse("john doe"))
        assertNull(UserInviteLink.parse("ab"))
        assertNull(UserInviteLink.parse(""))
    }

    @Test
    fun malformedEscapesAndNonAsciiAreRejected() {
        assertNull(UserInviteLink.parse("metochat://user/%ZZ"))
        assertNull(UserInviteLink.parse("metochat://user/%2"))
        assertNull(UserInviteLink.parse("metochat://user/%252F"))
        assertNull(UserInviteLink.parse("metochat://user/j%C3%B6hn"))
        assertNull(UserInviteLink.parse("metochat://user/jöhn"))
    }

    @Test
    fun otherSchemesAndHostsAreNotInvites() {
        assertNull(UserInviteLink.parse("https://example.com/user/jane"))
        assertNull(UserInviteLink.parse("metochat://chat/abc"))
        assertNull(UserInviteLink.parse("metochat://auth-callback#access_token=secret"))
        assertFalse(UserInviteLink.isUserLink("https://example.com/user/jane"))
    }

    @Test
    fun isUserLinkAlsoMatchesAMalformedInvite() {
        assertTrue(UserInviteLink.isUserLink("metochat://user/not-a-handle"))
        assertTrue(UserInviteLink.isUserLink("metochat://user/"))
        assertFalse(UserInviteLink.isUserLink("metochat://friend-requests"))
    }

    @Test
    fun absurdlyLongUrlsAreIgnored() {
        val url = "metochat://user/" + "a".repeat(UserInviteLink.MAX_LENGTH)
        assertNull(UserInviteLink.parse(url))
        // Still consumed by navigation, which shows Invalid instead of forwarding it to auth.
        assertTrue(UserInviteLink.isUserLink(url))
    }
}
