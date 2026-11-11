@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P02-022: only a comparison by a person may be called verified, and the three kinds of "not verified" must not read the same.
 */
class IdentityAssuranceTest {

    @Test
    fun firstContactIsNotVerificationAndSaysSo() {
        val banner = ChatSecurityPresenter.firstContactBanner()

        assertEquals(IdentityAssurance.FirstContact, banner.assurance)
        assertNotEquals("security.banner.verified", banner.labelKey)
        // TOFU may send; that is a usability decision, not an authentication claim.
        assertTrue(banner.maySendSensitive)
    }

    @Test
    fun aPinnedButUncomparedKeyIsNotVerified() {
        val banner = ChatSecurityPresenter.banner(verified = false, change = null)

        assertEquals(IdentityAssurance.Pinned, banner.assurance)
        assertNotEquals(IdentityAssurance.Verified, banner.assurance)
        assertTrue(banner.maySendSensitive)
    }

    @Test
    fun aComparedKeyIsTheOnlyVerifiedBanner() {
        val banner = ChatSecurityPresenter.banner(verified = true, change = null)

        assertEquals(IdentityAssurance.Verified, banner.assurance)
        assertEquals("security.banner.verified", banner.labelKey)
        assertTrue(banner.maySendSensitive)
        assertFalse(banner.isActionable)
    }

    @Test
    fun aVerifiedDeviceWhoseKeyIsBeingReplacedStopsShowingVerified() {
        // The decision was about a fingerprint; that fingerprint is no longer the one on offer.
        val banner = ChatSecurityPresenter.banner(verified = true, change = KeyChangeClass.Unexplained(1, "SHA256:OLD"))

        assertEquals(IdentityAssurance.ChangeUnreviewed, banner.assurance)
        assertFalse(banner.maySendSensitive)
        assertTrue(banner.isActionable)
    }

    @Test
    fun aRollbackIsAReportNotAQuestion() {
        val banner = ChatSecurityPresenter.banner(verified = true, change = KeyChangeClass.Rollback(3, 1))

        assertEquals(IdentityAssurance.RollbackDetected, banner.assurance)
        assertFalse(banner.maySendSensitive)
        assertFalse(banner.isActionable, "there is nothing to approve about history moving backwards")
    }

    @Test
    fun everyAssuranceHasItsOwnLabelAndOnlyOneIsVerified() {
        val all = listOf(
            ChatSecurityPresenter.firstContactBanner(),
            ChatSecurityPresenter.banner(verified = false, change = null),
            ChatSecurityPresenter.banner(verified = true, change = null),
            ChatSecurityPresenter.banner(verified = false, change = KeyChangeClass.Unexplained(1, "SHA256:A")),
            ChatSecurityPresenter.banner(verified = false, change = KeyChangeClass.Rollback(2, 1)),
        )

        assertEquals(all.size, all.map { it.labelKey }.toSet().size, "two states sharing a label is how a warning becomes invisible")
        assertEquals(1, all.count { it.assurance == IdentityAssurance.Verified })
    }

    @Test
    fun theVocabularyIsClosedAndHoldsNoPerAccountJudgement() {
        // A closed set beats a word-blacklist: my first version of this test looked for "contact" and failed on "firstcontact", which is the wrong lesson from the right
        // idea. If somebody adds "trustedFriend" to this enum, this test fails and they have to say why.
        val names = IdentityAssurance.values().map { it.name.lowercase() }.toSet()

        assertEquals(
            setOf("firstcontact", "pinned", "changeunreviewed", "rollbackdetected", "verified"),
            names,
            "the assurance vocabulary describes key material, never a relationship between accounts",
        )
    }
}
