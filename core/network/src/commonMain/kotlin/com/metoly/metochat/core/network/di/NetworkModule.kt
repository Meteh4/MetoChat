package com.metoly.metochat.core.network.di

import com.metoly.metochat.core.network.OAuthClientIds
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.SupabaseConversationRemoteDataSource
import com.metoly.metochat.core.network.createMetoSupabaseClient
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource
import com.metoly.metochat.core.network.friend.SupabaseFriendRemoteDataSource
import com.metoly.metochat.core.network.giphy.GiphyHttpRemoteDataSource
import com.metoly.metochat.core.network.giphy.GiphyRemoteDataSource
import com.metoly.metochat.core.network.giphy.giphyApiKeyFromBuildConfig
import com.metoly.metochat.core.network.location.GeocodingRemoteDataSource
import com.metoly.metochat.core.network.location.NominatimGeocodingRemoteDataSource
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.media.SupabaseMediaRemoteDataSource
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.SupabaseMessageRemoteDataSource
import com.metoly.metochat.core.network.message.SupabaseTypingRemoteDataSource
import com.metoly.metochat.core.network.message.TypingRemoteDataSource
import com.metoly.metochat.core.network.oAuthClientIdsFromBuildConfig
import com.metoly.metochat.core.network.presence.PresenceRemoteDataSource
import com.metoly.metochat.core.network.presence.SupabasePresenceRemoteDataSource
import com.metoly.metochat.core.network.realtime.RealtimeChannelSupervisor
import com.metoly.metochat.core.network.realtime.RealtimeConnection
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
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

    single { RealtimeChannelSupervisor(supabase = get()) }
    single<RealtimeConnection> { get<RealtimeChannelSupervisor>() }
    single { SharedRealtimeChannels(supervisor = get()) }

    singleOf(::SupabaseUserRemoteDataSource) { bind<UserRemoteDataSource>() }
    singleOf(::SupabaseFriendRemoteDataSource) { bind<FriendRemoteDataSource>() }
    singleOf(::SupabaseConversationRemoteDataSource) { bind<ConversationRemoteDataSource>() }
    singleOf(::SupabasePresenceRemoteDataSource) { bind<PresenceRemoteDataSource>() }
    singleOf(::SupabaseMessageRemoteDataSource) { bind<MessageRemoteDataSource>() }
    singleOf(::SupabaseTypingRemoteDataSource) { bind<TypingRemoteDataSource>() }
    singleOf(::SupabaseMediaRemoteDataSource) { bind<MediaRemoteDataSource>() }
    single<GeocodingRemoteDataSource> { NominatimGeocodingRemoteDataSource() }
    single<GiphyRemoteDataSource> { GiphyHttpRemoteDataSource(apiKey = giphyApiKeyFromBuildConfig()) }
}
