@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** ID of the signed-in user, or `null` while signed out (or during password recovery). */
internal fun SessionRepository.signedInUserId(): Flow<String?> =
    authState
        .map { state -> (state as? AuthState.SignedIn)?.user?.id }
        .distinctUntilChanged()
