@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.model.user.AccountDeletionError
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileErrorMapperTest {

    @Test
    fun `maps MC022 to EmailMismatch and MC023 to InvalidOrExpiredCode`() {
        assertEquals(
            AccountDeletionError.EmailMismatch,
            RemoteFailure.Domain(RemoteErrorCodes.ACCOUNT_DELETION_EMAIL_MISMATCH).toAccountDeletionError(),
        )
        assertEquals(
            AccountDeletionError.InvalidOrExpiredCode,
            RemoteFailure.Domain(RemoteErrorCodes.ACCOUNT_DELETION_INVALID_CODE).toAccountDeletionError(),
        )
        assertEquals(
            AccountDeletionError.Unknown,
            RemoteFailure.Domain(RemoteErrorCodes.INVALID_MESSAGE).toAccountDeletionError(),
        )
    }

    @Test
    fun `maps infrastructure failures and unknown throwables to AccountDeletionError`() {
        assertEquals(
            AccountDeletionError.SessionExpired,
            RemoteFailure.SessionExpired.toAccountDeletionError(),
        )
        assertEquals(
            AccountDeletionError.Network,
            RemoteFailure.Network.toAccountDeletionError(),
        )
        assertEquals(
            AccountDeletionError.Unknown,
            IllegalStateException("unexpected").toAccountDeletionError(),
        )
    }
}
