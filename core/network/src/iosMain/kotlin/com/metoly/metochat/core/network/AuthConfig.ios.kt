@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

import io.github.jan.supabase.auth.AuthConfig

internal actual fun AuthConfig.applyPlatformDefaults() {
    // iOS opens OAuth in Safari and returns through the `metochat://auth-callback` URL scheme.
}
