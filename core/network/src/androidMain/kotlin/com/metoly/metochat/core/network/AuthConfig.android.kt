package com.metoly.metochat.core.network

import io.github.jan.supabase.auth.AuthConfig
import io.github.jan.supabase.auth.ExternalAuthAction

internal actual fun AuthConfig.applyPlatformDefaults() {
    defaultExternalAuthAction = ExternalAuthAction.CustomTabs()
}
