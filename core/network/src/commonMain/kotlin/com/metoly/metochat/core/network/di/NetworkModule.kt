@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.di

import com.metoly.metochat.core.network.FirebaseAndroidConfig
import com.metoly.metochat.core.network.OAuthClientIds
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.SupabaseConversationRemoteDataSource
import com.metoly.metochat.core.network.createMetoSupabaseClient
import com.metoly.metochat.core.network.e2ee.DeviceKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.DeviceLinkRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.KeyBackupRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupAdditionRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupRemovalRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupRoleRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsGroupAdditionRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsGroupRemovalRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsGroupSelfLeaveRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsGroupRoleRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsInitialWelcomeRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsRoutingRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsRoutingRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseMlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseDeviceKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseDeviceLinkRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseGroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.SupabaseKeyBackupRemoteDataSource
import com.metoly.metochat.core.network.firebaseAndroidConfigFromBuildConfig
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource
import com.metoly.metochat.core.network.friend.SupabaseFriendRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.group.SupabaseGroupRemoteDataSource
import com.metoly.metochat.core.network.location.GeocodingRemoteDataSource
import com.metoly.metochat.core.network.location.NominatimGeocodingRemoteDataSource
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.media.SupabaseMediaRemoteDataSource
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.SupabaseMessageRemoteDataSource
import com.metoly.metochat.core.network.message.SupabaseTypingRemoteDataSource
import com.metoly.metochat.core.network.message.TypingRemoteDataSource
import com.metoly.metochat.core.network.notification.MlsPushConversationPolicyRemoteDataSource
import com.metoly.metochat.core.network.notification.NotificationRemoteDataSource
import com.metoly.metochat.core.network.notification.SupabaseMlsPushConversationPolicyRemoteDataSource
import com.metoly.metochat.core.network.notification.SupabaseNotificationRemoteDataSource
import com.metoly.metochat.core.network.oAuthClientIdsFromBuildConfig
import com.metoly.metochat.core.network.presence.PresenceRemoteDataSource
import com.metoly.metochat.core.network.presence.SupabasePresenceRemoteDataSource
import com.metoly.metochat.core.network.sticker.StickerLibraryBackupRemoteDataSource
import com.metoly.metochat.core.network.sticker.SupabaseStickerLibraryBackupRemoteDataSource
import com.metoly.metochat.core.network.realtime.RealtimeChannelSupervisor
import com.metoly.metochat.core.network.realtime.RealtimeConnection
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import com.metoly.metochat.core.network.user.DeviceSessionRemoteDataSource
import com.metoly.metochat.core.network.user.SupabaseDeviceSessionRemoteDataSource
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
    single<FirebaseAndroidConfig> { firebaseAndroidConfigFromBuildConfig() }

    single { RealtimeChannelSupervisor(supabase = get()) }
    single<RealtimeConnection> { get<RealtimeChannelSupervisor>() }
    single { SharedRealtimeChannels(supervisor = get()) }

    // E2EE directory, encrypted link relay and password backup (ADR 0048/0052).
    singleOf(::SupabaseDeviceKeyRemoteDataSource) { bind<DeviceKeyRemoteDataSource>() }
    singleOf(::SupabaseGroupKeyRemoteDataSource) { bind<GroupKeyRemoteDataSource>() }
    singleOf(::SupabaseDeviceLinkRemoteDataSource) { bind<DeviceLinkRemoteDataSource>() }
    singleOf(::SupabaseKeyBackupRemoteDataSource) { bind<KeyBackupRemoteDataSource>() }
    // MLS directory and opaque message relay are transport only. The shipping message repository
    // must not consume them before native trust, transactional ratchet/outbox and receive exist.
    singleOf(::SupabaseMlsKeyPackageRemoteDataSource) { bind<MlsKeyPackageRemoteDataSource>() }
    singleOf(::SupabaseMlsConversationCreationRemoteDataSource) { bind<MlsConversationCreationRemoteDataSource>() }
    singleOf(::SupabaseMlsInitialWelcomeRemoteDataSource) { bind<MlsInitialWelcomeRemoteDataSource>() }
    singleOf(::SupabaseMlsEpochCommitRemoteDataSource) { bind<MlsEpochCommitRemoteDataSource>() }
    singleOf(::SupabaseMlsGroupRemovalRemoteDataSource) { bind<MlsGroupRemovalRemoteDataSource>() }
    singleOf(::SupabaseMlsGroupSelfLeaveRemoteDataSource) { bind<MlsGroupSelfLeaveRemoteDataSource>() }
    singleOf(::SupabaseMlsGroupAdditionRemoteDataSource) { bind<MlsGroupAdditionRemoteDataSource>() }
    singleOf(::SupabaseMlsGroupRoleRemoteDataSource) { bind<MlsGroupRoleRemoteDataSource>() }
    singleOf(::SupabaseMlsApplicationRemoteDataSource) { bind<MlsApplicationRemoteDataSource>() }
    singleOf(::SupabaseMlsRoutingRemoteDataSource) { bind<MlsRoutingRemoteDataSource>() }

    singleOf(::SupabaseUserRemoteDataSource) { bind<UserRemoteDataSource>() }
    singleOf(::SupabaseDeviceSessionRemoteDataSource) { bind<DeviceSessionRemoteDataSource>() }
    singleOf(::SupabaseFriendRemoteDataSource) { bind<FriendRemoteDataSource>() }
    singleOf(::SupabaseConversationRemoteDataSource) { bind<ConversationRemoteDataSource>() }
    singleOf(::SupabaseGroupRemoteDataSource) { bind<GroupRemoteDataSource>() }
    singleOf(::SupabasePresenceRemoteDataSource) { bind<PresenceRemoteDataSource>() }
    singleOf(::SupabaseMessageRemoteDataSource) { bind<MessageRemoteDataSource>() }
    singleOf(::SupabaseTypingRemoteDataSource) { bind<TypingRemoteDataSource>() }
    singleOf(::SupabaseMediaRemoteDataSource) { bind<MediaRemoteDataSource>() }
    singleOf(::SupabaseNotificationRemoteDataSource) { bind<NotificationRemoteDataSource>() }
    singleOf(::SupabaseMlsPushConversationPolicyRemoteDataSource) {
        bind<MlsPushConversationPolicyRemoteDataSource>()
    }
    singleOf(::SupabaseStickerLibraryBackupRemoteDataSource) { bind<StickerLibraryBackupRemoteDataSource>() }
    single<GeocodingRemoteDataSource> { NominatimGeocodingRemoteDataSource() }
}
