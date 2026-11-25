@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.IDENTITY_KEY_NAME
import com.metoly.metochat.core.crypto.TRUSTED_DEVICES_KEY_NAME
import com.metoly.metochat.core.data.auth.ExternalAuthErrorBus
import com.metoly.metochat.core.data.auth.SupabaseAuthCallbackHandler
import com.metoly.metochat.core.data.auth.SupabaseAuthRepository
import com.metoly.metochat.core.data.common.deviceLanguageTag
import com.metoly.metochat.core.data.connectivity.NetworkConnectivityRepository
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.connectivity.RealtimeLiveUpdatesRepository
import com.metoly.metochat.core.data.conversation.OfflineFirstConversationRepository
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.DefaultDeviceSecurityCenter
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.SupabaseMlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.SupabaseMlsDeviceComparisonRepository
import com.metoly.metochat.core.data.device.KeyHistoryStorage
import com.metoly.metochat.core.data.device.PreferencesKeyHistoryStorage
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupEncryptionGate
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.e2ee.GroupSenderKeyDistributor
import com.metoly.metochat.core.data.e2ee.GROUP_SECRET_PREFIXES
import com.metoly.metochat.core.data.e2ee.MetadataCryptoKeyStore
import com.metoly.metochat.core.data.e2ee.ProtectedRecordStore
import com.metoly.metochat.core.data.e2ee.ComposerDraftProtector
import com.metoly.metochat.core.data.e2ee.MessageMetadataProtector
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitCoordinator
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitStore
import com.metoly.metochat.core.data.e2ee.MlsAtomicOutboxWriter
import com.metoly.metochat.core.data.e2ee.MlsCommitJournalStore
import com.metoly.metochat.core.data.e2ee.MlsCrashRecoveryCoordinator
import com.metoly.metochat.core.data.e2ee.MlsReceiveRecoveryPort
import com.metoly.metochat.core.data.e2ee.MlsReceiveRecoveryStartup
import com.metoly.metochat.core.data.e2ee.MlsIncomingReceivePath
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationReceiver
import com.metoly.metochat.core.data.e2ee.MlsNativeReceiveAdapter
import com.metoly.metochat.core.data.e2ee.MlsNativeOutgoingAdapter
import com.metoly.metochat.core.data.e2ee.MlsOutgoingMessageSender
import com.metoly.metochat.core.data.e2ee.MlsOutgoingLifecycle
import com.metoly.metochat.core.data.e2ee.MlsDeviceLifecycleCoordinator
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateProbe
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateCadenceStore
import com.metoly.metochat.core.data.e2ee.MlsForkRecoveryCoordinator
import com.metoly.metochat.core.data.e2ee.MlsForkRecoveryExecutor
import com.metoly.metochat.core.data.e2ee.MlsForkSuspicionStore
import com.metoly.metochat.core.data.e2ee.NativeMlsForkRecoveryExecutor
import com.metoly.metochat.core.data.e2ee.ProtectedMlsForkSuspicionStore
import com.metoly.metochat.core.data.e2ee.ProtectedMlsSelfUpdateCadenceStore
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateCadenceCoordinator
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateRequest
import com.metoly.metochat.core.data.e2ee.MlsIncomingLifecycle
import com.metoly.metochat.core.data.e2ee.MlsWelcomeAcknowledgementStore
import com.metoly.metochat.core.data.e2ee.RoomMlsWelcomeAcknowledgementStore
import com.metoly.metochat.core.data.e2ee.MlsLeafProcessingStore
import com.metoly.metochat.core.data.e2ee.RoomMlsLeafProcessingStore
import com.metoly.metochat.core.data.e2ee.MlsReceiveAdmission
import com.metoly.metochat.core.data.e2ee.MlsReceiveRecoverySupervisor
import com.metoly.metochat.core.data.e2ee.MlsPastEpochSecretCleanup
import com.metoly.metochat.core.data.e2ee.MlsPastEpochSecretCleanupCoordinator
import com.metoly.metochat.core.data.e2ee.MlsPastEpochSecretMaintenance
import com.metoly.metochat.core.data.e2ee.MlsGroupStateStorage
import com.metoly.metochat.core.data.e2ee.MlsGroupStateDeletionCoordinator
import com.metoly.metochat.core.data.e2ee.MlsStoragePrimitives
import com.metoly.metochat.core.data.e2ee.OutboxPayloadProtector
import com.metoly.metochat.core.data.e2ee.RoomMlsAtomicCommitStore
import com.metoly.metochat.core.data.e2ee.RoomMlsCommitJournalStore
import com.metoly.metochat.core.data.e2ee.MetadataMigrationJournal
import com.metoly.metochat.core.data.e2ee.MetadataSecretCiphertextStore
import com.metoly.metochat.core.data.e2ee.MigrationJournal
import com.metoly.metochat.core.data.e2ee.ManifestVaultEraser
import com.metoly.metochat.core.data.e2ee.ProtectedSecretVault
import com.metoly.metochat.core.data.e2ee.VaultNameRecorder
import com.metoly.metochat.core.data.e2ee.recordVaultName
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.data.e2ee.VaultEraser
import com.metoly.metochat.core.data.e2ee.SecretCiphertextStore
import com.metoly.metochat.core.data.e2ee.VaultCryptoKeyStore
import com.metoly.metochat.core.data.e2ee.WrappingKeyVault
import com.metoly.metochat.core.data.e2ee.PersistentGroupKeySessionStore
import com.metoly.metochat.core.data.e2ee.PersistentGroupMemberKeyPins
import com.metoly.metochat.core.data.e2ee.SupabaseDeviceLinkRepository
import com.metoly.metochat.core.data.e2ee.SupabaseKeyBackupRepository
import com.metoly.metochat.core.data.friend.BlockedUsersRepositoryImpl
import com.metoly.metochat.core.data.friend.OfflineFirstFriendRepository
import com.metoly.metochat.core.data.group.OfflineFirstGroupRepository
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.MlsDeviceComparisonRepository
import com.metoly.metochat.core.data.local.LocalBlockedState
import com.metoly.metochat.core.data.local.SessionLocalDataOwner
import com.metoly.metochat.core.data.location.OsmLocationRepository
import com.metoly.metochat.core.data.media.FileKitDeviceMediaSaver
import com.metoly.metochat.core.data.media.FileKitImageCompressor
import com.metoly.metochat.core.data.media.FileKitLocalFileStore
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.PersistentMediaFileRepository
import com.metoly.metochat.core.data.media.SupabaseMediaRepository
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.message.MessagePreparer
import com.metoly.metochat.core.data.message.MlsIncomingMessageProcessor
import com.metoly.metochat.core.data.message.DefaultMlsIncomingMessageProcessor
import com.metoly.metochat.core.data.message.OfflineFirstComposerDraftRepository
import com.metoly.metochat.core.data.message.OfflineFirstMessageRepository
import com.metoly.metochat.core.data.message.OutboxWriter
import com.metoly.metochat.core.data.message.RetentionJobRepositoryImpl
import com.metoly.metochat.core.data.message.SupabaseTypingRepository
import com.metoly.metochat.core.data.notification.DefaultPushRegistrationRepository
import com.metoly.metochat.core.data.notification.InAppNotificationDecider
import com.metoly.metochat.core.data.notification.OfflineFirstNotificationRepository
import com.metoly.metochat.core.data.notification.OfflineFirstPushMessageAccess
import com.metoly.metochat.core.data.notification.OfflineFirstRichPushPreview
import com.metoly.metochat.core.data.notification.PushMessageAccess
import com.metoly.metochat.core.data.notification.RealtimeInAppNotificationCenter
import com.metoly.metochat.core.data.notification.StoredNotificationPermissionPrompt
import com.metoly.metochat.core.data.presence.SupabasePresenceRepository
import com.metoly.metochat.core.data.settings.DefaultThemePreferencesRepository
import com.metoly.metochat.core.data.sticker.OfflineFirstStickerLibraryRepository
import com.metoly.metochat.core.data.sticker.StickerAnimationNormalizer
import com.metoly.metochat.core.data.sticker.StickerFileImporter
import com.metoly.metochat.core.data.sticker.StickerLibraryBackupSynchronizer
import com.metoly.metochat.core.data.user.OfflineFirstProfileRepository
import com.metoly.metochat.core.data.user.OfflineFirstUserRepository
import com.metoly.metochat.core.data.user.SupabaseDataExportRepository
import com.metoly.metochat.core.data.user.SupabaseDeviceSessionRepository
import com.metoly.metochat.core.data.widget.DefaultPendingMessageJump
import com.metoly.metochat.core.data.widget.RoomWidgetDataSources
import com.metoly.metochat.core.data.widget.TrustedWidgetPreviewOpener
import com.metoly.metochat.core.data.widget.WidgetAvatarLoader
import com.metoly.metochat.core.data.widget.WidgetAvatarProvider
import com.metoly.metochat.core.data.widget.WidgetDataSources
import com.metoly.metochat.core.data.widget.WidgetPreviewOpener
import com.metoly.metochat.core.data.widget.WidgetSnapshotPublisher
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.LocalDatabaseAvailability
import com.metoly.metochat.core.database.RoomSchemaProbe
import com.metoly.metochat.core.database.di.databaseModule
import com.metoly.metochat.core.domain.auth.AuthCallbackHandler
import com.metoly.metochat.core.domain.auth.repository.EmailAuthRepository
import com.metoly.metochat.core.domain.auth.repository.PasswordRecoveryRepository
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.repository.SocialAuthRepository
import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.friend.repository.BlockedUsersRepository
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.domain.group.GroupKeySessionStore
import com.metoly.metochat.core.domain.group.GroupMemberKeyPins
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopeCodec
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopes
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.domain.media.library.DeviceMediaSaver
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.media.video.VideoCompressor
import com.metoly.metochat.core.domain.message.repository.ComposerDraftRepository
import com.metoly.metochat.core.domain.message.repository.DeviceLinkRepository
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.repository.KeyBackupRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.domain.notification.NotificationPermissionPrompt
import com.metoly.metochat.core.domain.notification.RichPushPreview
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.domain.sticker.StickerBackupRepository
import com.metoly.metochat.core.domain.sticker.StickerLibraryRepository
import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.domain.widget.PendingMessageJump
import com.metoly.metochat.core.domain.widget.WidgetReloader
import com.metoly.metochat.core.network.di.networkModule
import com.metoly.metochat.core.network.sticker.StickerLibraryBackupRemoteDataSource
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.binds
import org.koin.dsl.module

public val dataModule: Module = module {
    includes(networkModule, databaseModule, platformDataModule)

    // What this device can do to a video before it is sent — the platform transcoder is the one
    // answer, so the editor's tools and the sender limits can never disagree (ADR 0028, ADR 0044).
    single<VideoCompressor> { get<VideoTranscoder>() }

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

    // Offline first (PROJECT_RULES §8.8): the device database belongs to the signed-in user.
    single<LocalDataOwner>(createdAtStart = true) {
        SessionLocalDataOwner(
            sessionRepository = get(),
            metadata = get(),
            eraser = get(),
            vault = get(),
            files = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    // E2EE (ADR 0048): the device key lives in the local database, so it is erased with the
    // account it belongs to; the manager publishes it and pins conversation peer keys.
    //
    // The vault behind it (ADR 0066, P01-012): the identity and the trust list are sealed with a Keystore-wrapped key, and the legacy
    // `crypto:` rows are migrated the first time a read needs them. Everything else stays plain until its own box moves it.
    single<SecretCiphertextStore> { MetadataSecretCiphertextStore(metadata = get()) }
    single<ProtectedSecretVault> { WrappingKeyVault(provider = get(), store = get()) }
    single<MigrationJournal> { MetadataMigrationJournal(metadata = get()) }

    // P02-021: the verification store. Loaded once at construction so the first frame can say "verified" or "unverified" instead of flickering through both.
    // Reads only: the directory and its history are written by server-side RPCs and triggers, never by a client.
    single<MlsDeviceDirectorySource> { SupabaseMlsDeviceDirectorySource(supabase = get()) }
    single<MlsWelcomeAcknowledgementStore> {
        val owner = get<LocalDataOwner>()
        RoomMlsWelcomeAcknowledgementStore(
            metadata = get(),
            ownerId = { owner.userId.value },
        )
    }
    // P03-046: what this installation's own leaf joined and opened. Reporting only — no encryption,
    // retry, or fallback decision reads it, so a lost ledger can never weaken a send or a receive.
    single<MlsLeafProcessingStore> {
        val owner = get<LocalDataOwner>()
        RoomMlsLeafProcessingStore(
            metadata = get(),
            ownerId = { owner.userId.value },
        )
    }
    single<MlsSelfUpdateCadenceStore> {
        val owner = get<LocalDataOwner>()
        val metadataForManifest = get<MetadataDao>()
        ProtectedMlsSelfUpdateCadenceStore(
            vault = get(),
            ownerId = { owner.userId.value },
            recordName = { ownerId, name ->
                if (owner.userId.value != ownerId) false
                else runCatching {
                    recordVaultName(metadataForManifest, ownerId, name)
                    true
                }.getOrDefault(false)
            },
        )
    }
    // P04-059: the same protected-vault shape for the durable fork verdicts that the recovery
    // coordinator reserves attempts against. The executor binds the native adapter directly:
    // every non-Android target reports `enabled = false`, so `available` collapses the same way
    // the unavailable-executor fallback did.
    single<MlsForkSuspicionStore> {
        val owner = get<LocalDataOwner>()
        val metadataForManifest = get<MetadataDao>()
        ProtectedMlsForkSuspicionStore(
            vault = get(),
            ownerId = { owner.userId.value },
            recordName = { ownerId, name ->
                if (owner.userId.value != ownerId) false
                else runCatching {
                    recordVaultName(metadataForManifest, ownerId, name)
                    true
                }.getOrDefault(false)
            },
        )
    }
    single<MlsForkRecoveryExecutor> {
        NativeMlsForkRecoveryExecutor(native = get(), source = get())
    }
    single { MlsForkRecoveryCoordinator(suspicions = get(), executor = get(), owner = get(), identity = get()) }
    single<MlsDeviceLifecycleCoordinator> {
        MlsDeviceLifecycleCoordinator(
            source = get(),
            native = get<MlsNativeOutgoingAdapter>(),
            owner = get(),
            identity = get(),
            keyHistory = get(),
            acknowledgements = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
            leafProcessing = get(),
            selfUpdateSchedules = get(),
            nowMillis = { get<Clock>().now().toEpochMilliseconds() },
            suspicions = get(),
        )
    }
    single<MlsOutgoingLifecycle> { get<MlsDeviceLifecycleCoordinator>() }
    single<MlsIncomingLifecycle> { get<MlsDeviceLifecycleCoordinator>() }
    single<MlsSelfUpdateProbe> { get<MlsDeviceLifecycleCoordinator>() }
    single<MlsDeviceComparisonRepository> {
        val owner = get<LocalDataOwner>()
        val identity = get<DeviceIdentity>()
        val ioDispatcher = get<CoroutineDispatcher>(named(IO_DISPATCHER))
        SupabaseMlsDeviceComparisonRepository(
            source = get(),
            ownerAccountId = { owner.userId.value },
            currentDeviceId = { withContext(ioDispatcher) { identity.deviceInfo().deviceId } },
            crypto = get(),
            keyHistory = get(),
            groupStateDeletion = get(),
        )
    }
    single<KeyHistoryStorage> { PreferencesKeyHistoryStorage(preferences = get()) }
    single {
        KeyHistoryRepository(storage = get<KeyHistoryStorage>()).also { repository ->
            // Seeding happens before anything can observe: an empty ledger would read as first contact for a device already compared.
            repository.load()
        }
    }
    single<DeviceSecurityCenter> {
        val owner = get<LocalDataOwner>()
        val identity = get<DeviceIdentity>()
        val ioDispatcher = get<CoroutineDispatcher>(named(IO_DISPATCHER))
        DefaultDeviceSecurityCenter(
            source = get(),
            repository = get(),
            accountId = { owner.userId.value },
            // `deviceInfo()` may create and persist this installation's id on first use, so never call it from Compose's main dispatcher.
            currentDeviceId = { withContext(ioDispatcher) { identity.deviceInfo().deviceId } },
            groupStateDeletion = get(),
            selfUpdateRequest = get(),
        )
    }
    // P01-030 / ADR 0082: the account's protected secrets are erased with its tables and files, verified by read-back.
    single<VaultEraser> { ManifestVaultEraser(vault = get(), metadata = get()) }
    // P01-037: the database file's state, measured once at start so a screen can tell "this build is older than the file" from "the file cannot be read" — and
    // offer the retry instead of a crash. Constructed here because the application scope lives in this module; `:core:database` only describes the state.
    single(createdAtStart = true) {
        LocalDatabaseAvailability(
            probe = RoomSchemaProbe(get()),
            scope = get(named(APPLICATION_SCOPE)),
        )
    }
    // The one question the screen asks: may the app be used right now, and if not, why (P01-037).
    single(createdAtStart = true) {
        LocalBlockedState(
            availability = get(),
            owner = get(),
            scope = get(named(APPLICATION_SCOPE)),
        )
    }
    single { ProtectedRecordStore(vault = get(), crypto = get()) }
    single {
        val owner = get<LocalDataOwner>()
        MlsStoragePrimitives(
            records = get(),
            dao = get(),
            transactions = get(),
            ownerId = { owner.userId.value },
        )
    }
    single { MlsGroupStateStorage(primitives = get()) }
    single {
        val owner = get<LocalDataOwner>()
        MlsGroupStateDeletionCoordinator(
            adapter = get<MlsNativeReceiveAdapter>(),
            metadata = get(),
            owner = owner,
            identity = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single<MlsCommitJournalStore> {
        val owner = get<LocalDataOwner>()
        RoomMlsCommitJournalStore(
            dao = get(),
            ownerId = { owner.userId.value },
        )
    }
    single<MlsAtomicCommitStore> {
        val owner = get<LocalDataOwner>()
        RoomMlsAtomicCommitStore(
            incomingEvents = get(),
            dedupeMarkers = get(),
            ownerId = { owner.userId.value },
        )
    }
    single {
        MlsAtomicCommitCoordinator(
            groupState = get(),
            transactions = get(),
            store = get(),
            journal = get(),
            outbox = get(),
        )
    }
    single {
        MlsCrashRecoveryCoordinator(
            journal = get(),
            atomicCommit = get(),
            nowMillis = { get<Clock>().now().toEpochMilliseconds() },
        )
    }
    single {
        MlsOutgoingMessageSender(
            native = get<MlsNativeOutgoingAdapter>(),
            atomicCommit = get(),
            remote = get(),
            owner = get(),
            identity = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
            lifecycle = get<MlsOutgoingLifecycle>(),
        )
    }
    single<MlsReceiveRecoveryPort> {
        val coordinator = get<MlsCrashRecoveryCoordinator>()
        MlsReceiveRecoveryPort { provider -> coordinator.recover(provider) }
    }
    single { MlsReceiveRecoveryStartup(recovery = get()) }
    single<MlsPastEpochSecretCleanup> { get<MlsNativeReceiveAdapter>() }
    single {
        MlsSelfUpdateCadenceCoordinator(
            owner = get(),
            identity = get(),
            leafProcessing = get(),
            schedules = get(),
            startup = get(),
            lifecycle = get<MlsOutgoingLifecycle>(),
            ioDispatcher = get(named(IO_DISPATCHER)),
            nowMillis = { get<Clock>().now().toEpochMilliseconds() },
            forkRecovery = get(),
        )
    }
    single<MlsSelfUpdateRequest> { get<MlsSelfUpdateCadenceCoordinator>() }
    single<MlsPastEpochSecretMaintenance>(createdAtStart = true) {
        MlsPastEpochSecretCleanupCoordinator(
            liveUpdates = get(),
            startup = get(),
            owner = get(),
            identity = get(),
            cleanup = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            ioDispatcher = get(named(IO_DISPATCHER)),
            groupStateDeletion = get(),
            keyPackageTopUp = { get<MlsDeviceLifecycleCoordinator>().replenishKeyPackagesOnForeground() },
            selfUpdateDue = { get<MlsSelfUpdateCadenceCoordinator>().runDue() },
        )
    }
    // The platform module supplies the native state reader where the generated bridge exists; other
    // targets bind an explicitly unavailable factory and therefore remain fail-closed.
    single {
        MlsIncomingReceivePath(
            startup = get(),
            atomicCommit = get(),
            crashRecovery = get(),
            nativeAdapter = get(),
            maintenance = get(),
        )
    } binds arrayOf(MlsReceiveAdmission::class, MlsNativeApplicationReceiver::class)
    single<MlsIncomingMessageProcessor> {
        DefaultMlsIncomingMessageProcessor(
            receiver = get(),
            owner = get(),
            identity = get(),
            identityDispatcher = get(named(IO_DISPATCHER)),
            lifecycle = get<MlsIncomingLifecycle>(),
            leafProcessing = get(),
        )
    }
    single(createdAtStart = true) {
        MlsReceiveRecoverySupervisor(
            owner = get(),
            identity = get(),
            providerFactory = get(),
            startup = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single { ComposerDraftProtector(records = get()) }
    single { OutboxPayloadProtector(records = get()) }
    single { MessageMetadataProtector(records = get()) }
    single<CryptoKeyStore> {
        // P01-030: every sealed name is recorded in the owner's manifest before it is written, so a sign-out can delete it by name and verify it is gone.
        val metadataForManifest = get<MetadataDao>()
        VaultCryptoKeyStore(
            vault = get(),
            sealedNames = setOf(IDENTITY_KEY_NAME, TRUSTED_DEVICES_KEY_NAME),
            plain = MetadataCryptoKeyStore(metadata = get()),
            journal = get(),
            // Group sender keys and member pins are named per group and member, so their class is described by prefix (P01-014).
            sealedPrefixes = GROUP_SECRET_PREFIXES,
            recorded = VaultNameRecorder { name ->
                metadataForManifest.get(MetadataEntity.OWNER_USER_ID)?.let { owner ->
                    recordVaultName(metadataForManifest, owner, name)
                }
            },
        )
    }
    single { CryptoPlatform(keyStore = get()) }
    // Group sender keys (ADR 0057): stored beside the identity key, distributed per member, and
    // used only for a group the server has switched on.
    single<GroupKeySessionStore> { PersistentGroupKeySessionStore(keyStore = get()) }
    single<GroupMemberKeyPins> { PersistentGroupMemberKeyPins(keyStore = get()) }
    single<GroupSenderKeyEnvelopes> { GroupSenderKeyEnvelopeCodec(crypto = get()) }
    single {
        // The owner is resolved here, in the definition, and only read later: a `get()` inside the
        // callback would run outside the module's scope.
        val owner = get<LocalDataOwner>()
        GroupSenderKeyDistributor(
            crypto = get(),
            remote = get(),
            store = get(),
            pins = get(),
            envelopes = get(),
            selfUserId = { owner.userId.value },
        )
    }
    single {
        val owner = get<LocalDataOwner>()
        GroupMessageCipherSession(
            distributor = get(),
            selfUserId = { owner.userId.value },
        )
    }
    single {
        val conversations = get<ConversationDao>()
        GroupEncryptionGate(remote = get(), conversationKind = { id -> conversations.get(id)?.kind })
    }
    single {
        val conversations = get<ConversationDao>()
        E2eeKeyManager(
            crypto = get(),
            deviceKeys = get(),
            conversationOf = conversations::get,
            metadata = get(),
            owner = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    } binds arrayOf(E2eeDeviceKeys::class)
    single<KeyBackupRepository> { SupabaseKeyBackupRepository(remote = get()) }
    single<DeviceLinkRepository> { SupabaseDeviceLinkRepository(remote = get()) }
    // The chat list shows what a sealed message says without the server reading it: the newest
    // message's ciphertext is opened here, in memory, with the same primitive the timeline uses.
    single {
        SealedPreviewOpener(
            crypto = get(),
            e2ee = get(),
            owner = get(),
            groupSession = get(),
            mlsReceiveAdmission = get(),
        )
    }

    single<ConnectivityRepository> { NetworkConnectivityRepository(monitor = get()) }
    single<LiveUpdatesRepository>(createdAtStart = true) {
        RealtimeLiveUpdatesRepository(connection = get(), monitor = get(), scope = get(named(APPLICATION_SCOPE)))
    }

    single<UserRepository> {
        OfflineFirstUserRepository(remote = get(), profiles = get(), owner = get(), network = get())
    }
    single<ProfileRepository> {
        OfflineFirstProfileRepository(
            remote = get(),
            profiles = get(),
            files = get(),
            imageCompressor = get(),
            owner = get(),
            network = get(),
        )
    }
    single<DataExportRepository> {
        SupabaseDataExportRepository(
            remote = get(),
            owner = get(),
            files = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    // Eager: the installation registers itself (and hears about remote sign-outs) from startup.
    single<DeviceSessionRepository>(createdAtStart = true) {
        SupabaseDeviceSessionRepository(
            remote = get(),
            owner = get(),
            identity = get(),
            liveUpdates = get(),
            sessionRepository = get(),
            clock = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    // The Profile tab's blocked-accounts sheet (ADR 0029 §3): a management list read on demand.
    single<BlockedUsersRepository> { BlockedUsersRepositoryImpl(remote = get()) }
    single<FriendRepository> {
        OfflineFirstFriendRepository(
            remote = get(),
            friends = get(),
            requests = get(),
            pagingStates = get(),
            transactions = get(),
            owner = get(),
            network = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    // Eager: stored read receipts are sent as soon as the app runs, without opening a chat.
    single<ConversationRepository>(createdAtStart = true) {
        OfflineFirstConversationRepository(
            remote = get(),
            e2ee = get(),
            sealedPreviews = get(),
            groupRemote = get(),
            conversations = get(),
            messages = get(),
            outbox = get(),
            drafts = get(),
            pendingReads = get(),
            pagingStates = get(),
            transactions = get(),
            owner = get(),
            network = get(),
            clock = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            groupStateDeletion = get(),
        )
    }
    single<GroupRepository> {
        OfflineFirstGroupRepository(
            remote = get(),
            e2ee = get(),
            sealedPreviews = get(),
            media = get(),
            files = get(),
            imageCompressor = get(),
            conversationsRemote = get(),
            conversations = get(),
            messages = get(),
            outbox = get(),
            drafts = get(),
            pendingReads = get(),
            pagingStates = get(),
            transactions = get(),
            owner = get(),
            network = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            groupStateDeletion = get(),
        )
    }
    // Eager: foreground presence heartbeats and clean disconnects run automatically for the signed-in
    // account without waiting for a specific screen to observe peer status (ADR 0039).
    single<PresenceRepository>(createdAtStart = true) {
        SupabasePresenceRepository(
            remote = get(),
            sessionRepository = get(),
            liveUpdates = get(),
            network = get(),
            preferences = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            clock = get(),
        )
    }
    single<LocalFileStore> { FileKitLocalFileStore() }
    single<ImageCompressor> { FileKitImageCompressor() }
    single<DeviceMediaSaver> { FileKitDeviceMediaSaver() }
    // Eager (ADR 0041): the backup reconciles at startup and reports its status to the sign-out
    // guard before any chat has been opened.
    single(createdAtStart = true) {
        StickerLibraryBackupSynchronizer(
            dao = get(),
            files = get(),
            remote = get<StickerLibraryBackupRemoteDataSource>(),
            owner = get(),
            network = get<NetworkMonitor>(),
            liveUpdates = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    } binds arrayOf(StickerBackupRepository::class)
    single { StickerAnimationNormalizer() }
    single { StickerFileImporter(dao = get(), files = get(), clock = get(), normalizer = get()) }
    single<StickerLibraryRepository> {
        OfflineFirstStickerLibraryRepository(
            dao = get(),
            files = get(),
            clock = get(),
            backgroundRemover = get(),
            backup = get(),
            importer = get(),
        )
    }
    single {
        MessagePreparer(
            files = get(),
            imageCompressor = get(),
            videoInspector = get(),
            audioInspector = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
            videoTranscoder = get(),
        )
    }
    single<MediaRepository> {
        SupabaseMediaRepository(
            remote = get(),
            files = get(),
            clock = get(),
            crypto = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single<MediaFileRepository> {
        PersistentMediaFileRepository(
            remote = get(),
            files = get(),
            records = get(),
            clock = get(),
            crypto = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }
    single<LocationRepository> {
        OsmLocationRepository(device = get(), geocoding = get(), languageTag = ::deviceLanguageTag)
    }
    single { OutboxWriter(outbox = get(), owner = get(), protector = get(), scope = get(named(APPLICATION_SCOPE))) }
    single<MlsAtomicOutboxWriter> { get<OutboxWriter>() }
    // Eager: messages left in the outbox by the previous run are sent without opening their chat.
    single<MessageRepository>(createdAtStart = true) {
        OfflineFirstMessageRepository(
            remote = get(),
            media = get(),
            crypto = get(),
            e2ee = get(),
            preparer = get(),
            files = get(),
            messages = get(),
            pagingStates = get(),
            metadata = get(),
            transactions = get(),
            outbox = get(),
            metadataProtector = get(),
            owner = get(),
            network = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            clock = get(),
            groupSession = get(),
            groupGate = get(),
            mlsReceiveAdmission = get(),
            mlsIncomingProcessor = get(),
            mlsLeafProcessing = get(),
            mlsOutgoing = get(),
        )
    }
    // The composer's unsent text (ADR 0034): device-local, written when typing pauses.
    single<RetentionJobRepository> { RetentionJobRepositoryImpl(supabase = get()) }
    single<ComposerDraftRepository> {
        OfflineFirstComposerDraftRepository(drafts = get(), owner = get(), clock = get(), protector = get())
    }
    single<TypingRepository> { SupabaseTypingRepository(remote = get(), sessionRepository = get()) }

    // Notifications (ADR 0013). The in-app center is eager: announcements must work from the first
    // foreground moment, without a screen that happens to collect them.
    single { InAppNotificationDecider() }
    single<NotificationRepository> {
        OfflineFirstNotificationRepository(
            remote = get(),
            conversations = get(),
            owner = get(),
            network = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    // Locally decrypted rich push previews (ADR 0050). The port is common, but only a platform that
    // receives data-only pushes — Android in phase 1 — calls it, before the OS notification is
    // posted. Nothing here is eager: a push-only process resolves it on demand with a short budget.
    single<PushMessageAccess> {
        OfflineFirstPushMessageAccess(messages = get(), decrypt = get())
    }
    single<RichPushPreview> {
        OfflineFirstRichPushPreview(
            access = get(),
            preferences = get(),
            owner = get(),
            network = get(),
        )
    }
    single<InAppNotificationCenter>(createdAtStart = true) {
        RealtimeInAppNotificationCenter(
            remote = get(),
            owner = get(),
            network = get(),
            liveUpdates = get(),
            preferences = get(),
            decider = get(),
            sealedPreviews = get(),
            clock = get(),
            messaging = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
    single<NotificationPermissionPrompt> { StoredNotificationPermissionPrompt(store = get()) }

    // Eager: the registration of this installation is kept in line with the session from startup on.
    single<PushRegistrationRepository>(createdAtStart = true) {
        DefaultPushRegistrationRepository(
            messaging = get(),
            remote = get(),
            owner = get(),
            network = get(),
            liveUpdates = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }

    // Device-local appearance preference (ADR 0035): survives restarts, process death, and sign-out.
    single<ThemePreferencesRepository> {
        DefaultThemePreferencesRepository(
            store = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
        )
    }

    // Home-screen widgets (ADR 0049). Eager and application-scoped: it observes the offline Room
    // cache and re-publishes a snapshot to the native widgets whenever chat data, preview or theme
    // preferences change. Sign-out writes an explicit signed-out snapshot (K2); the platform sink
    // and the OS reloader are bound in `platformDataModule` / the platform entry point.
    single<PendingMessageJump> { DefaultPendingMessageJump() }
    single<WidgetDataSources> {
        RoomWidgetDataSources(
            conversations = get<ConversationDao>(),
            messages = get<MessageDao>(),
        )
    }
    single<WidgetAvatarProvider> { WidgetAvatarLoader(media = get(), ioDispatcher = get(named(IO_DISPATCHER))) }
    single<WidgetPreviewOpener> { TrustedWidgetPreviewOpener(chats = get(), messages = get(), decrypt = get()) }
    single<WidgetSnapshotPublisher>(createdAtStart = true) {
        WidgetSnapshotPublisher(
            dataSources = get(),
            notifications = get<NotificationRepository>(),
            themePreferences = get<ThemePreferencesRepository>(),
            sessions = get<SessionRepository>(),
            owner = get<LocalDataOwner>(),
            sink = get(),
            avatars = get(),
            reloader = get<WidgetReloader>(),
            ioDispatcher = get(named(IO_DISPATCHER)),
            clock = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            previews = get<WidgetPreviewOpener>(),
            network = get<NetworkMonitor>(),
        )
    }
}
