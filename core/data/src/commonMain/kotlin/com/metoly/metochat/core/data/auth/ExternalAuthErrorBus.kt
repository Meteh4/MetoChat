@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthError
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Carries errors from the deep-link handler to whichever screen is currently observing. */
internal class ExternalAuthErrorBus {
    private val events = MutableSharedFlow<AuthError>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val errors: SharedFlow<AuthError> = events.asSharedFlow()

    fun emit(error: AuthError) {
        events.tryEmit(error)
    }
}
