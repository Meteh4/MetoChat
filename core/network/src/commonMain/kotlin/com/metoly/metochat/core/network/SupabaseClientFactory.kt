package com.metoly.metochat.core.network

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.auth.AuthDeepLink
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.AuthConfig
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.github.jan.supabase.storage.Storage
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.Json

private val log = Logger.withTag("SupabaseClient")

internal fun createMetoSupabaseClient(): SupabaseClient {
    if (SupabaseCredentials.isConfigured) {
        log.i { "Using Supabase project ${SupabaseCredentials.host}" }
    } else {
        log.w {
            "Supabase credentials are missing. Add SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY " +
                "to local.properties (see local.properties.example) and rebuild."
        }
    }
    return createSupabaseClient(
        supabaseUrl = SupabaseCredentials.url,
        supabaseKey = SupabaseCredentials.publishableKey,
    ) {
        defaultLogLevel = LogLevel.WARNING
        // R-DC-6: tolerate new columns and omit nulls.
        defaultSerializer = KotlinXSerializer(
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            },
        )
        install(Auth) {
            // PKCE: the OAuth redirect carries a short-lived `code` instead of tokens.
            flowType = FlowType.PKCE
            scheme = AuthDeepLink.SCHEME
            host = AuthDeepLink.HOST
            applyPlatformDefaults()
        }
        install(Postgrest)
        install(Realtime) {
            // A channel error only marks the channel unsubscribed; RealtimeChannelSupervisor replaces
            // it. supabase-kt's own rejoin runs inside its message loop and can stall the socket
            // (ADR 0007).
            maxAttempts = 1
        }
        install(Storage) {
            // Up to 50 MB per file on mobile networks (the default is 2 minutes).
            transferTimeout = 10.minutes
        }
    }
}

/** Platform-specific auth configuration (Custom Tabs on Android, local callback page on Desktop). */
internal expect fun AuthConfig.applyPlatformDefaults()
