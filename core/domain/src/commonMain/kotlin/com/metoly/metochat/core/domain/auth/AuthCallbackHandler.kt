@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth

/** Handles auth redirect URLs (`metochat://auth-callback?...`) delivered by the platform. */
public interface AuthCallbackHandler {

    /** @return `true` if the URL was an auth callback and has been consumed. */
    public suspend fun handle(url: String): Boolean
}
