@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/**
 * Comparing a safety number has to accept exactly the number the other screen shows, and nothing
 * that merely starts like it (ADR 0048 §2.2).
 */
public class VerifySafetyNumberUseCaseTest {

    private val useCase = VerifySafetyNumberUseCase(CryptoPlatform())

    private suspend fun device(): CryptoPlatform = CryptoPlatform().also { it.ensureIdentity() }

    private fun fingerprintOf(number: String): DeviceFingerprint =
        DeviceFingerprint(userId = UserId("peer"), deviceId = "", fingerprint = number)

    @Test
    public fun theNumberOfTheOtherScreenIsAccepted() = runTest {
        val alice = device()
        val bob = device()
        val number = alice.safetyNumberOf(bob.identityOrNull()!!.publicKey)!!

        assertEquals(TrustDecision.Trusted, useCase.verify(fingerprintOf(number), number))
        // Read out loud it comes with spaces, in lower case, in groups.
        val asReadAloud = number.chunked(4).joinToString(" ").lowercase()
        assertEquals(TrustDecision.Trusted, useCase.verify(fingerprintOf(number), asReadAloud))
    }

    /**
     * A prefix is not the number: accepting one would cut what an attacker has to find, and it is
     * how the dialog used to compare (it showed sixteen of thirty-two characters).
     */
    @Test
    public fun aPartOfTheNumberIsNotTheNumber() = runTest {
        val alice = device()
        val bob = device()
        val number = alice.safetyNumberOf(bob.identityOrNull()!!.publicKey)!!

        assertEquals(TrustDecision.Untrusted, useCase.verify(fingerprintOf(number), number.take(16)))
        assertEquals(TrustDecision.Untrusted, useCase.verify(fingerprintOf(number), ""))
    }

    @Test
    public fun anotherDeviceHasAnotherNumber() = runTest {
        val alice = device()
        val bob = device()
        val mallory = device()
        val onAliceScreen = alice.safetyNumberOf(bob.identityOrNull()!!.publicKey)!!
        val mallorysNumber = mallory.safetyNumberOf(alice.identityOrNull()!!.publicKey)!!

        assertEquals(TrustDecision.Untrusted, useCase.verify(fingerprintOf(onAliceScreen), mallorysNumber))
    }
}
