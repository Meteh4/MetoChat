package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.data.auth.ExternalAuthErrorBus
import com.metoly.metochat.core.data.auth.SupabaseAuthCallbackHandler
import com.metoly.metochat.core.data.auth.SupabaseAuthRepository
import com.metoly.metochat.core.data.conversation.SupabaseConversationRepository
import com.metoly.metochat.core.data.common.deviceLanguageTag
import com.metoly.metochat.core.data.friend.SupabaseFriendRepository
import com.metoly.metochat.core.data.location.OsmLocationRepository
import com.metoly.metochat.core.data.media.FileKitImageCompressor
import com.metoly.metochat.core.data.media.FileKitLocalFileStore
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.SupabaseMediaRepository
import com.metoly.metochat.core.data.message.MessagePreparer
import com.metoly.metochat.core.data.message.SupabaseMessageRepository
import com.metoly.metochat.core.data.message.SupabaseTypingRepository
import com.metoly.metochat.core.data.presence.SupabasePresenceRepository
import com.metoly.metochat.core.data.user.SupabaseUserRepository
import com.metoly.metochat.core.domain.auth.AuthCallbackHandler
import com.metoly.metochat.core.domain.auth.repository.EmailAuthRepository
import com.metoly.metochat.core.domain.auth.repository.PasswordRecoveryRepository
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.repository.SocialAuthRepository
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.network.di.networkModule
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.core.qualifier.named
import org.koin.dsl.binds
import org.koin.dsl.module

public val dataModule: Module = module {
    includes(networkModule, platformDataModule)

    single<CoroutineScope>(named(APPLICATION_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single<Clock> { Clock.System }

    single { ExternalAuthErrorBus() }

    single {
        SupabaseAuthRepository(
            auth = get(),
            externalErrorBus = get(),
            nativeIdTokenSource = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    } binds arrayOf(
        SessionRepository::class,
        EmailAuthRepository::class,
        SocialAuthRepository::class,
        PasswordRecoveryRepository::class,
    )

    single<AuthCallbackHandler> { SupabaseAuthCallbackHandler(auth = get(), externalErrorBus = get()) }

    singleOf(::SupabaseUserRepository) { bind<UserRepository>() }
    singleOf(::SupabaseFriendRepository) { bind<FriendRepository>() }
    singleOf(::SupabaseConversationRepository) { bind<ConversationRepository>() }
    single<PresenceRepository> {
        SupabasePresenceRepository(
            remote = get(),
            sessionRepository = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    single<LocalFileStore> { FileKitLocalFileStore() }
    single<ImageCompressor> { FileKitImageCompressor() }
    single {
        MessagePreparer(
            files = get(),
            imageCompressor = get(),
            videoInspector = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single<MediaRepository> {
        SupabaseMediaRepository(remote = get(), files = get(), clock = get(), ioDispatcher = get(named(IO_DISPATCHER)))
    }
    single<LocationRepository> {
        OsmLocationRepository(device = get(), geocoding = get(), languageTag = ::deviceLanguageTag)
    }
    single<MessageRepository> {
        SupabaseMessageRepository(
            remote = get(),
            media = get(),
            preparer = get(),
            files = get(),
            sessionRepository = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            clock = get(),
        )
    }
    single<TypingRepository> { SupabaseTypingRepository(remote = get(), sessionRepository = get()) }
}
