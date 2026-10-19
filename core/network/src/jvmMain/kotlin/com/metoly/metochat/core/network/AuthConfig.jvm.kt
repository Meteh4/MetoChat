@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

import io.github.jan.supabase.auth.AuthConfig

internal actual fun AuthConfig.applyPlatformDefaults() {
    // Desktop OAuth uses a temporary localhost callback server (redirect URL must stay null).
    httpCallbackConfig {
        htmlTitle = "MetoChat"
    }
}
