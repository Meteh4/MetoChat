@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth

/**
 * Redirect target for OAuth and email links. Must be added to
 * Supabase Dashboard > Authentication > URL Configuration > Redirect URLs.
 */
public object AuthDeepLink {
    public const val SCHEME: String = "metochat"
    public const val HOST: String = "auth-callback"
    public const val URL: String = "$SCHEME://$HOST"
}
