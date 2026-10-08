package com.metoly.metochat.core.network.di

import com.metoly.metochat.core.network.OAuthClientIds
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.SupabaseConversationRemoteDataSource
import com.metoly.metochat.core.network.createMetoSupabaseClient
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource
import com.metoly.metochat.core.network.friend.SupabaseFriendRemoteDataSource
import com.metoly.metochat.core.network.oAuthClientIdsFromBuildConfig
import com.metoly.metochat.core.network.presence.PresenceRemoteDataSource
import com.metoly.metochat.core.network.presence.SupabasePresenceRemoteDataSource
import com.metoly.metochat.core.network.user.SupabaseUserRemoteDataSource
import com.metoly.metochat.core.network.user.UserRemoteDataSource
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

public val networkModule: Module = module {
    single<SupabaseClient> { createMetoSupabaseClient() }
    single<Auth> { get<SupabaseClient>().auth }
    single<OAuthClientIds> { oAuthClientIdsFromBuildConfig() }

    singleOf(::SupabaseUserRemoteDataSource) { bind<UserRemoteDataSource>() }
    singleOf(::SupabaseFriendRemoteDataSource) { bind<FriendRemoteDataSource>() }
    singleOf(::SupabaseConversationRemoteDataSource) { bind<ConversationRemoteDataSource>() }
    singleOf(::SupabasePresenceRemoteDataSource) { bind<PresenceRemoteDataSource>() }
}
