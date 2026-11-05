@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.auth.ExternalAuthErrorBus
import com.metoly.metochat.core.data.auth.SupabaseAuthCallbackHandler
import com.metoly.metochat.core.data.auth.SupabaseAuthRepository
import com.metoly.metochat.core.data.common.deviceLanguageTag
import com.metoly.metochat.core.data.connectivity.NetworkConnectivityRepository
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.connectivity.RealtimeLiveUpdatesRepository
import com.metoly.metochat.core.data.conversation.MlsNativePreviewOpener
import com.metoly.metochat.core.data.conversation.OfflineFirstConversationRepository
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupEncryptionGate
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.e2ee.GroupSenderKeyDistributor
import com.metoly.metochat.core.data.e2ee.MetadataCryptoKeyStore
import com.metoly.metochat.core.data.e2ee.MlsApplicationDelivery
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.MlsApplicationRuntime
import com.metoly.metochat.core.data.e2ee.MlsHistoryArchiveCoordinator
import com.metoly.metochat.core.data.e2ee.MlsBootstrapIntentStore
import com.metoly.metochat.core.data.e2ee.MlsConversationProvisioner
import com.metoly.metochat.core.data.e2ee.MlsDirectBirthIntentStore
import com.metoly.metochat.core.data.e2ee.MlsDeviceAutoReconciler
import com.metoly.metochat.core.data.e2ee.MlsDeviceEnrollment
import com.metoly.metochat.core.data.e2ee.MlsDeviceOnboarding
import com.metoly.metochat.core.data.e2ee.MlsEpochWelcomeReceiver
import com.metoly.metochat.core.data.e2ee.MlsNativeEpochWelcomeStore
import com.metoly.metochat.core.data.e2ee.MlsRegisteredDeviceSetup
import com.metoly.metochat.core.data.e2ee.MlsInitialActivation
import com.metoly.metochat.core.data.e2ee.MlsInitialGroupCreator
import com.metoly.metochat.core.data.e2ee.MlsInitialWelcomeReceiver
import com.metoly.metochat.core.data.e2ee.MlsWelcomeLifecycle
import com.metoly.metochat.core.data.e2ee.MlsNativeSessionStore
import com.metoly.metochat.core.data.e2ee.MlsNamedGroupCreation
import com.metoly.metochat.core.data.e2ee.MlsPendingEpochCommitReceiver
import com.metoly.metochat.core.data.e2ee.MlsTextSendOutcome
import com.metoly.metochat.core.data.e2ee.MlsTitleReadbackOutcome
import com.metoly.metochat.core.data.e2ee.pushGroupTitleOrNull
import com.metoly.metochat.core.data.e2ee.MlsProtectedMediaIndex
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsSendPolicy
import com.metoly.metochat.core.data.e2ee.PersistentGroupKeySessionStore
import com.metoly.metochat.core.data.e2ee.PersistentGroupMemberKeyPins
import com.metoly.metochat.core.data.e2ee.RoomMlsBootstrapIntentStore
import com.metoly.metochat.core.data.e2ee.RoomMlsDirectBirthIntentStore
import com.metoly.metochat.core.data.friend.BlockedUsersRepositoryImpl
import com.metoly.metochat.core.data.friend.OfflineFirstFriendRepository
import com.metoly.metochat.core.data.group.OfflineFirstGroupRepository
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.NativeSessionEraser
import com.metoly.metochat.core.data.local.SessionLocalDataOwner
import com.metoly.metochat.core.data.location.OsmLocationRepository
import com.metoly.metochat.core.data.media.FileKitDeviceMediaSaver
import com.metoly.metochat.core.data.media.FileKitImageCompressor
import com.metoly.metochat.core.data.media.FileKitLocalFileStore
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.MlsMediaLocks
import com.metoly.metochat.core.data.media.PersistentMediaFileRepository
import com.metoly.metochat.core.data.media.SupabaseMediaRepository
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.data.message.MessagePreparer
import com.metoly.metochat.core.data.message.OfflineFirstComposerDraftRepository
import com.metoly.metochat.core.data.message.OfflineFirstMessageRepository
import com.metoly.metochat.core.data.message.OutboxWriter
import com.metoly.metochat.core.data.message.RetentionJobRepositoryImpl
import com.metoly.metochat.core.data.message.SupabaseTypingRepository
import com.metoly.metochat.core.data.notification.DefaultPushRegistrationRepository
import com.metoly.metochat.core.data.notification.InAppNotificationDecider
import com.metoly.metochat.core.data.notification.MlsPushConversationPolicy
import com.metoly.metochat.core.data.notification.NativeMlsNotificationActions
import com.metoly.metochat.core.data.notification.NativeMlsPushPreview
import com.metoly.metochat.core.data.notification.OfflineFirstNotificationRepository
import com.metoly.metochat.core.data.notification.OfflineFirstPushMessageAccess
import com.metoly.metochat.core.data.notification.OfflineFirstRichPushPreview
import com.metoly.metochat.core.data.notification.PushMessageAccess
import com.metoly.metochat.core.data.notification.RealtimeInAppNotificationCenter
import com.metoly.metochat.core.data.presence.SupabasePresenceRepository
import com.metoly.metochat.core.data.settings.DefaultThemePreferencesRepository
import com.metoly.metochat.core.data.sticker.OfflineFirstStickerLibraryRepository
import com.metoly.metochat.core.data.sticker.StickerAnimationNormalizer
import com.metoly.metochat.core.data.sticker.StickerFileImporter
import com.metoly.metochat.core.data.sticker.StickerLibraryBackupSynchronizer
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.data.user.OfflineFirstProfileRepository
import com.metoly.metochat.core.data.user.OfflineFirstUserRepository
import com.metoly.metochat.core.data.user.SupabaseDataExportRepository
import com.metoly.metochat.core.data.user.SupabaseDeviceSessionRepository
import com.metoly.metochat.core.data.widget.DefaultPendingMessageJump
import com.metoly.metochat.core.data.widget.NativeMlsWidgetMetadataSource
import com.metoly.metochat.core.data.widget.RoomWidgetDataSources
import com.metoly.metochat.core.data.widget.WidgetAvatarLoader
import com.metoly.metochat.core.data.widget.WidgetAvatarProvider
import com.metoly.metochat.core.data.widget.WidgetDataSources
import com.metoly.metochat.core.data.widget.WidgetSnapshotPublisher
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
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
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.domain.message.repository.RetentionJobRepository
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.domain.notification.MlsNotificationActions
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener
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
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.di.networkModule
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupRemoteDataSource
import com.metoly.metochat.core.data.e2ee.MlsHistoryArchiveKeyStore
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.notification.MlsPushConversationPolicyRemoteDataSource
import com.metoly.metochat.core.network.sticker.StickerLibraryBackupRemoteDataSource
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
            files = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            nativeEraser = getOrNull<NativeSessionEraser>(),
        )
    }
    // E2EE (ADR 0048): the device key lives in the local database, so it is erased with the
    // account it belongs to; the manager publishes it and pins conversation peer keys.
    single<CryptoKeyStore> { MetadataCryptoKeyStore(metadata = get()) }
    // Only public bootstrap retry IDs and direct-peer routing UUIDs live in Room. No native
    // MLS key, ratchet, title, message or Welcome is stored in these reservations.
    single<MlsBootstrapIntentStore> {
        RoomMlsBootstrapIntentStore(metadata = get(), transactions = get(), owner = get())
    }
    // A direct MLS birth can commit before its reply supplies a conversation ID. Persist ONLY
    // its routing peer UUID so the same installation can resume it after a restart; MLS secrets
    // and the prepared Welcome still belong exclusively in the native owner-bound vault.
    single<MlsDirectBirthIntentStore> {
        RoomMlsDirectBirthIntentStore(metadata = get(), transactions = get(), owner = get())
    }
    // MLS-from-birth must not be routed through the old sender even BEFORE the first Welcome.
    single { MlsRoutingGate(remote = get(), owner = get()) }
    // A recipient opening a chat and the foreground inbox use the SAME owner-bound Welcome
    // receiver. A joined group wakes the timeline and reprojects list/header previews from
    // native history; it never bypasses the native read or live-roster send gate. Resolve the
    // runtime lazily after a durable native join.
    single {
        MlsInitialWelcomeReceiver(remote = get(), native = get<MlsNativeSessionStore>(), owner = get(),
            onNativeGroupJoined = { ownerId, conversationId ->
                get<MlsApplicationRuntime>().messages?.nativeGroupJoined(ownerId, conversationId)
            })
    }
    // The chosen group name is reserved in the SAME SQLCipher vault as initial Welcome and
    // application outbox. A missing native provider cannot call the born-MLS RPC or old group API.
    single {
        val native = getOrNull<MlsNativeSessionStore>()
        val owner = get<LocalDataOwner>()
        val groupRemote = get<GroupRemoteDataSource>()
        val sender = get<MlsApplicationRuntime>().messages
        MlsNamedGroupCreation(
            creation = get(), native = native,
            creator = native?.let { MlsInitialGroupCreator(
                directory = get(), welcome = get(), native = it, intents = get(), owner = owner,
            ) },
            activation = native?.let { MlsInitialActivation(
                welcome = get(), application = get(), native = it, owner = owner,
            ) },
            intents = get(), owner = owner, identity = get(), ioDispatcher = get(named(IO_DISPATCHER)),
            isCurrentAdmin = { userId, id ->
                owner.userId.value == userId && groupRemote.fetchGroup(id)?.let { group ->
                    group.conversationId == id && group.conversationKind == ConversationKind.Group.value &&
                        group.currentUserRole == ConversationRole.Admin.value
                } == true && owner.userId.value == userId
            },
            confirmTitle = { intent, userId ->
                sender?.confirmGroupTitle(intent, userId)
                    ?: MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown)
            },
            sendTitle = { intent, userId ->
                sender?.sendGroupTitle(intent.conversationId, intent.title, userId, intent.clientId)
                    ?: MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            },
        )
    }
    // New chat creation, Welcome publication and text send use the SAME native device database.
    // Start the foreground/reconnect retry loop at app startup: it must not depend on opening
    // the new-chat screen after a crash with a pending direct birth, group title or Welcome.
    // Android/iOS/Desktop each register an owner-bound OS-vault provider. Initial device pins
    // remain first-observed, NOT independently verified. Missing native/remote state never calls
    // legacy RPCs. Desktop still needs audited/signed native artifacts before release.
    single(createdAtStart = true) {
        val native = getOrNull<MlsNativeSessionStore>()
        val activation = native?.let { store ->
            MlsInitialActivation(welcome = get(), application = get(), native = store, owner = get())
        }
        // The open timeline, explicit direct birth and foreground inbox accept through one
        // owner-bound native Welcome receiver; no acknowledgement is invented on a failed join.
        val pendingMessages = native?.let { get<MlsApplicationRuntime>().messages }
        val initialReceiver = native?.let { get<MlsInitialWelcomeReceiver>() }
        val provisioner = MlsConversationProvisioner(
            creation = get(),
            native = native,
            creator = native?.let { store ->
                MlsInitialGroupCreator(directory = get(), welcome = get(), native = store,
                    intents = get(), owner = get())
            },
            activation = activation,
            intents = get(), owner = get(), identity = get(),
            ioDispatcher = get(named(IO_DISPATCHER)), directBirths = get(),
            registeredDevice = getOrNull<MlsRegisteredDeviceSetup>(),
            application = native?.let { get<MlsApplicationRemoteDataSource>() },
            incoming = initialReceiver,
        )
        if (native != null && activation != null) {
            // Share the exact per-chat receiver/lock with the open timeline. A closed chat can
            // ACK a durable native Commit; the author retries activation on every foreground
            // tick. New device-only Commits use the same protected outbox and membership guard.
            val autoDevices = pendingMessages?.let { messages ->
                // Opening a chat from a notification/deep link can bypass a paginated list;
                // the foreground worker must still reconcile its owner-bound local group.
                val openChat = get<InAppNotificationCenter>().activeConversation
                val identity = get<DeviceIdentity>()
                val backup = get<MlsHistoryArchiveCoordinator>()
                val backupScope = get<CoroutineScope>(named(APPLICATION_SCOPE))
                val backupDispatcher = get<CoroutineDispatcher>(named(IO_DISPATCHER))
                val leave = get<com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource>()
                MlsDeviceAutoReconciler(
                    owner = get(), conversations = get(), groups = get(),
                    hasLocalGroup = native::hasLocalGroup,
                    reconcileDevices = messages::reconcileDevices, clock = get(),
                    activeConversationId = { openChat.value?.value },
                    backupHistory = { conversationId ->
                        backupScope.launch(backupDispatcher) {
                            try { backup.backfill(conversationId) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) {
                                co.touchlab.kermit.Logger.withTag("MlsHistoryBackup").w {
                                    "Encrypted MLS history backup unavailable; a later foreground pass will retry"
                                }
                            }
                        }
                    },
                    nextLeave = { conversationId ->
                        leave.next(identity.deviceInfo().deviceId, conversationId)
                    },
                    completeLeave = messages::removeGroupMember,
                    pendingDepartures = { conversationId ->
                        leave.pendingDepartures(identity.deviceInfo().deviceId, conversationId)
                    },
                    completeDepartures = messages::rekeyDepartedGroupMembers,
                    finishOwnLeave = { conversationId ->
                        leave.finishExisting(identity.deviceInfo().deviceId, conversationId) ==
                            com.metoly.metochat.core.network.e2ee.MlsLeaveStatus.Left
                    },
                )
            }
            MlsWelcomeLifecycle(
                native = native,
                receiver = requireNotNull(initialReceiver),
                activation = activation, intents = get(), owner = get(), identity = get(),
                network = get(), liveUpdates = get(), ioDispatcher = get(named(IO_DISPATCHER)),
                namedGroups = get<MlsNamedGroupCreation>(), directChats = provisioner,
                packageSupply = get<MlsDeviceEnrollment>(), clock = get(),
                pendingMessages = pendingMessages, autoDevices = autoDevices,
                pendingCommits = pendingMessages?.let { receiver ->
                    MlsPendingEpochCommitReceiver(remote = get(), messages = receiver, owner = get())
                },
                epochReceiver = get<MlsApplicationRuntime>().epochWelcomeReceiver,
            ).start(get(named(APPLICATION_SCOPE)))
        }
        provisioner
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
    // The chat list shows what a sealed message says without the server reading it: the newest
    // message's ciphertext is opened here, in memory, with the same primitive the timeline uses.
    single { SealedPreviewOpener(crypto = get(), e2ee = get(), owner = get(), groupSession = get()) }
    // Read only completed native history; the opened last-message preview is never put in Room.
    single {
        MlsNativePreviewOpener(
            native = getOrNull<MlsNativeSessionStore>(), owner = get(), sealed = get(),
            network = get(), routing = get(),
            catchUp = get<MlsApplicationRuntime>().messages?.let { receiver -> receiver::syncForPreview },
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
            mlsOnboarding = getOrNull<MlsDeviceOnboarding>(),
        )
    } binds arrayOf(MlsRegisteredDeviceSetup::class)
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
            messageRepository = get<MessageRepository>(),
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
            mlsProvisioner = get(),
            nativePreviews = get(),
            mlsReadCommitListener = getOrNull<MlsReadCommitListener>(),
            mlsMessages = get<MlsApplicationRuntime>().messages,
        )
    }
    single<GroupRepository> {
        val identity = get<DeviceIdentity>()
        OfflineFirstGroupRepository(
            remote = get(),
            media = get(),
            files = get(),
            conversationsRemote = get(),
            conversations = get(),
            pagingStates = get(),
            transactions = get(),
            owner = get(),
            network = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            mlsRouting = get(),
            nativeGroups = getOrNull<MlsNativeSessionStore>(),
            nativePreviews = get(),
            mlsMessages = get<MlsApplicationRuntime>().messages,
            namedGroupCreation = get<MlsNamedGroupCreation>()::create,
            namedGroupResume = get<MlsNamedGroupCreation>()::resume,
            mlsLeave = get<com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource>(),
            installationId = { identity.deviceInfo().deviceId },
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
    // Both cache users resolve the same locks; MLS scratch/target files must not race.
    single { MlsMediaLocks() }
    single<MediaRepository> {
        SupabaseMediaRepository(
            remote = get(),
            files = get(),
            clock = get(),
            crypto = get(),
            ioDispatcher = get(named(IO_DISPATCHER)),
            owner = get(),
            mlsLocks = get(),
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
            owner = get(),
            mlsLocks = get(),
            protectedMedia = getOrNull<MlsNativeSessionStore>() as? MlsProtectedMediaIndex,
        )
    }
    single<LocationRepository> {
        OsmLocationRepository(device = get(), geocoding = get(), languageTag = ::deviceLanguageTag)
    }
    single { OutboxWriter(outbox = get(), owner = get(), scope = get(named(APPLICATION_SCOPE))) }
    // An OS-synchronised HISTORY key is separate from this installation's native MLS/SQLCipher
    // signer. No provider on Android/Windows/Linux may turn a local key into automatic recovery.
    single {
        val identity = get<DeviceIdentity>()
        MlsHistoryArchiveCoordinator(
            native = get<MlsNativeSessionStore>(), remote = get<MlsHistoryBackupRemoteDataSource>(),
            keys = get<MlsHistoryArchiveKeyStore>(), owner = get(),
            deviceId = { identity.deviceInfo().deviceId },
        )
    }
    // A single receiver/lock/cursor serves both the open chat and inbox preview catch-up. Never
    // create a second ratchet for list rows; a missing native vault remains unavailable.
    single {
        val native = getOrNull<MlsNativeSessionStore>()
        native?.let { store ->
            val remote = get<com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource>()
            val identity = get<DeviceIdentity>()
            val owner = get<LocalDataOwner>()
            // This callback fires only after construction and a durable native join. It wakes
            // the one protected timeline; foreground and chat never use competing receivers.
            var messages: MlsApplicationMessages? = null
            val epochReceiver = (store as? MlsNativeEpochWelcomeStore)?.let { welcomeStore ->
                MlsEpochWelcomeReceiver(remote = get(), native = welcomeStore, owner = owner,
                    onNativeGroupJoined = { ownerId, conversationId ->
                        messages?.nativeGroupJoined(ownerId, conversationId)
                    })
            }
            val policy = MlsSendPolicy(store, remote, owner)
            messages = MlsApplicationMessages(
                native = store,
                remote = remote,
                delivery = MlsApplicationDelivery(store, remote, owner, policy::canSend),
                owner = owner,
                applicationScope = get(named(APPLICATION_SCOPE)),
                verifiedForSend = policy::canSend,
                verifiedAgainstState = policy::matchesLiveState,
                hasLocalVault = { ownerId -> store.isEnrolled(ownerId, identity.deviceInfo().deviceId) },
                epochRemote = get<com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource>(),
                installationId = { identity.deviceInfo().deviceId },
                epochNative = store as? com.metoly.metochat.core.data.e2ee.MlsNativeEpochStore,
                membershipNative = store as? com.metoly.metochat.core.data.e2ee.MlsNativeMembershipStore,
                directoryRemote = get<com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource>(),
                groupRemovalRemote = get<com.metoly.metochat.core.network.e2ee.MlsGroupRemovalRemoteDataSource>(),
                groupLeaveRemote = get<com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource>(),
                groupAdditionRemote = get<com.metoly.metochat.core.network.e2ee.MlsGroupAdditionRemoteDataSource>(),
                groupRoleRemote = get<com.metoly.metochat.core.network.e2ee.MlsGroupRoleRemoteDataSource>(),
                archive = get<MlsHistoryArchiveCoordinator>(),
                initialReceiver = get<MlsInitialWelcomeReceiver>(),
                epochWelcomeReceiver = epochReceiver,
            )
            MlsApplicationRuntime(messages, epochReceiver)
        } ?: MlsApplicationRuntime(null)
    }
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
            owner = get(),
            network = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
            clock = get(),
            groupSession = get(),
            groupGate = get(),
            mlsRouting = get(),
            // The inbox uses exactly this native receiver; no parallel MLS ratchet or Room send.
            mlsMessages = get<MlsApplicationRuntime>().messages,
            // No first-release product path may re-enable the historical fake-remote transport.
            legacyWriteFixturesEnabled = false,
        )
    }
    // The composer's unsent text (ADR 0034): device-local, written when typing pauses.
    single<RetentionJobRepository> { RetentionJobRepositoryImpl(supabase = get()) }
    single<ComposerDraftRepository> {
        OfflineFirstComposerDraftRepository(
            drafts = get(), owner = get(), clock = get(), mlsRouting = get(),
            native = getOrNull<MlsNativeSessionStore>(),
            legacyWriteFixturesEnabled = false,
        )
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
    single<MlsNotificationActions> {
        val messages = get<MessageRepository>()
        val native = get<MlsApplicationRuntime>().messages
        val remote = get<ConversationRemoteDataSource>()
        NativeMlsNotificationActions(
            owner = get(),
            enqueueMls = { conversation, ownerId, text ->
                messages.queueMlsNotificationReply(conversation, ownerId, text)
            },
            nativeBoundary = { conversation, message, ownerId, order ->
                native?.notificationReadBoundary(conversation, message, ownerId, order)
                    ?: MlsReadBoundary.Unavailable
            },
            markMlsRemote = remote::markMlsAsRead,
            readCommitted = getOrNull<MlsReadCommitListener>(),
        )
    }
    single<MlsPushPreview> {
        val nativeMessages = get<MlsApplicationRuntime>().messages
        val nativeStore = getOrNull<MlsNativeSessionStore>()
        val pushPolicy = get<MlsPushConversationPolicyRemoteDataSource>()
        val owner = get<LocalDataOwner>()
        NativeMlsPushPreview(
            owner = owner, preferences = get(), network = get(),
            conversationPolicy = { chatId ->
                val userId = owner.userId.value
                if (userId == null) null else {
                    pushPolicy.fetch(chatId, userId)?.takeIf { owner.userId.value == userId }
                        ?.let { MlsPushConversationPolicy(it.isGroup, it.mutedUntil) }
                }
            },
            authenticatedGroupTitle = { chatId, userId ->
                nativeStore?.indexedGroupTitle(userId, chatId)
                    ?.pushGroupTitleOrNull(chatId)
                    ?.takeIf { owner.userId.value == userId }
            },
            authenticatedMessage = { chatId, messageId, recipientId, order, allowSync ->
                nativeMessages?.authenticatedPushMessage(chatId, messageId, recipientId,
                    order, allowSync)
            },
        )
    }
    single<InAppNotificationCenter>(createdAtStart = true) {
        // Resolve the shared receiver once, before the callback runs outside the Koin scope.
        // It refuses unknown MLS routes instead of falling back to a legacy/server preview.
        val nativePreviews = get<MlsNativePreviewOpener>()
        RealtimeInAppNotificationCenter(
            remote = get(),
            groups = get(),
            owner = get(),
            network = get(),
            liveUpdates = get(),
            preferences = get(),
            decider = get(),
            openPreview = { preview -> nativePreviews.open(preview) },
            clock = get(),
            messaging = get(),
            applicationScope = get(named(APPLICATION_SCOPE)),
        )
    }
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
            mlsMetadata = getOrNull<MlsNativeSessionStore>()?.let { store ->
                NativeMlsWidgetMetadataSource(store, get<LocalDataOwner>())
            },
            mlsRouting = get<MlsRoutingGate>(),
            network = get<NetworkMonitor>(),
        )
    }
}
