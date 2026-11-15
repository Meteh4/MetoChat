@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.message.DeliveryUnknownException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException

class MlsFailureDiagnosticsTest {

    @Test
    fun cancellationIsAStableCode() {
        assertEquals(
            MlsFailureCode.Cancelled,
            CancellationException("secret request details").mlsFailureCode(),
        )
    }

    @Test
    fun unknownDeliveryHasItsOwnStableCode() {
        assertEquals(MlsFailureCode.DeliveryUnknown, DeliveryUnknownException(RuntimeException()).mlsFailureCode())
    }

    @Test
    fun arbitraryThrowableNeverBecomesClassNameOrMessage() {
        assertEquals(
            MlsFailureCode.UnexpectedFailure,
            RuntimeException("plaintext, private key, and recovery secret must stay out of logs")
                .mlsFailureCode(),
        )
        assertEquals(
            MlsFailureCode.InvalidInput,
            IllegalArgumentException("serialized group state bytes").mlsFailureCode(),
        )
    }

    @Test
    fun groupRefusalsMapToStableCodesWithoutPayloads() {
        assertEquals(MlsFailureCode.StaleEpoch, GroupMessageRefusal.STALE_EPOCH.mlsFailureCode())
        assertEquals(MlsFailureCode.NotAMember, GroupMessageRefusal.NOT_A_MEMBER.mlsFailureCode())
        assertEquals(
            MlsFailureCode.MemberKeyUnavailable,
            GroupMessageRefusal.MEMBER_KEY_UNAVAILABLE.mlsFailureCode(),
        )
        assertEquals(MlsFailureCode.AlreadyExists, GroupMessageRefusal.ALREADY_PUBLISHED.mlsFailureCode())
        assertEquals(MlsFailureCode.MessageInvalid, GroupMessageRefusal.INVALID.mlsFailureCode())
        assertEquals(MlsFailureCode.SealFailed, GroupMessageRefusal.FAILED.mlsFailureCode())
    }

    @Test
    fun storageRefusalsMapToStableCodesWithoutTheirPayloads() {
        assertEquals(
            MlsFailureCode.StorageCorrupt,
            MlsStorageRefusal.UnknownSchemaGeneration(actual = 987).mlsFailureCode(),
        )
        assertEquals(
            MlsFailureCode.StorageUnavailable,
            MlsStorageRefusal.Vault(VaultState.Unavailable).mlsFailureCode(),
        )
        assertEquals(
            MlsFailureCode.StorageInvalidInput,
            MlsStorageRefusal.InvalidAddress.mlsFailureCode(),
        )
    }

    @Test
    fun atomicRefusalUsesPartAndTypedReasonOnly() {
        assertEquals(
            MlsFailureCode.ConstraintViolation,
            MlsAtomicCommitRefusal.Write(
                part = MlsAtomicCommitPart.Outbox,
                reason = MlsAtomicCommitWriteRefusal.ConstraintViolation,
            ).mlsFailureCode(),
        )
        assertEquals(
            MlsFailureCode.StorageCorrupt,
            MlsAtomicCommitRefusal.GroupState(
                MlsStorageRefusal.UnknownSchemaGeneration(actual = 42),
            ).mlsFailureCode(),
        )
    }

    @Test
    fun everyDiagnosticCodeIsAStableLowercaseToken() {
        MlsFailureCode.entries.forEach { code ->
            assertTrue(code.value.matches(Regex("[a-z][a-z0-9_]*")), code.value)
        }
    }
}
