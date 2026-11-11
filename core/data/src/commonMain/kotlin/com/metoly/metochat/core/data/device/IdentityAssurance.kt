@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * What this app can honestly say about the key it is encrypting to (P02-022).
 *
 * The vocabulary has five members because "verified" and "unverified" are not enough: first contact, an unreviewed change and a rollback are three different kinds of
 * *unverified*, and a screen that shows them as one word is telling the person less than it knows.
 */
internal enum class IdentityAssurance {
    /** First contact (TOFU): a key was pinned, nobody compared it. Never presented as authentication. */
    FirstContact,

    /** The pinned key is still the key in the directory, and nobody compared it either. */
    Pinned,

    /** The directory is presenting a key nobody approved. */
    ChangeUnreviewed,

    /** The directory moved backwards. Not a change to review — a warning. */
    RollbackDetected,

    /** A person compared this exact version's fingerprint. The only member that may be called verified. */
    Verified,
}

/**
 * What the chat surface shows, as stable keys rather than sentences: the text belongs to the presentation layer and its translations, and a security string invented in
 * `:core:data` would be the one label nobody could change without a release (P02-022).
 */
internal data class SecurityBanner(
    val assurance: IdentityAssurance,
    /** Stable resource key for the label. There is deliberately no user-visible English or Turkish text here. */
    val labelKey: String,
    /** Whether new sensitive content may be sent to this device right now. */
    val maySendSensitive: Boolean,
    /** Whether the person can act on this from the banner. A rollback is reported, not "fixed" by a tap. */
    val isActionable: Boolean,
)

internal object ChatSecurityPresenter {

    /**
     * Picks the banner from two inputs that answer different questions: what a person decided ([verified]) and what the directory is doing now ([change]).
     *
     * A verified device whose key is being replaced does **not** show "verified": the review comes first, because the decision was about a fingerprint and the
     * fingerprint is no longer the one on offer.
     */
    fun banner(verified: Boolean, change: KeyChangeClass?): SecurityBanner = when {
        change is KeyChangeClass.Rollback -> SecurityBanner(
            assurance = IdentityAssurance.RollbackDetected,
            labelKey = "security.banner.rollback_detected",
            maySendSensitive = false,
            isActionable = false,
        )
        change != null -> SecurityBanner(
            assurance = IdentityAssurance.ChangeUnreviewed,
            labelKey = "security.banner.change_unreviewed",
            maySendSensitive = false,
            isActionable = true,
        )
        verified -> SecurityBanner(
            assurance = IdentityAssurance.Verified,
            labelKey = "security.banner.verified",
            maySendSensitive = true,
            isActionable = false,
        )
        else -> SecurityBanner(
            assurance = IdentityAssurance.Pinned,
            labelKey = "security.banner.unverified",
            maySendSensitive = true,
            isActionable = true,
        )
    }

    /** The first-contact banner for a device just pinned, so the copy can differ from "still unverified after weeks". */
    fun firstContactBanner(): SecurityBanner = SecurityBanner(
        assurance = IdentityAssurance.FirstContact,
        labelKey = "security.banner.first_contact",
        maySendSensitive = true,
        isActionable = true,
    )
}
