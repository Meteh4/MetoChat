package com.metoly.metochat.core.network.di

import com.metoly.metochat.core.network.OAuthClientIds
import com.metoly.metochat.core.network.createMetoSupabaseClient
import com.metoly.metochat.core.network.oAuthClientIdsFromBuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import org.koin.core.module.Module
import org.koin.dsl.module

public val networkModule: Module = module {
    single<SupabaseClient> { createMetoSupabaseClient() }
    single<Auth> { get<SupabaseClient>().auth }
    single<OAuthClientIds> { oAuthClientIdsFromBuildConfig() }
}
