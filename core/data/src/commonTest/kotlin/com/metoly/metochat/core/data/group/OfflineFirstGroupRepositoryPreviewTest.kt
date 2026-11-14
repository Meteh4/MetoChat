@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.conversation.toEntity
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.e2ee.GroupMessageSeal
import com.metoly.metochat.core.data.e2ee.GroupSenderKeyDistributor
import com.metoly.metochat.core.data.e2ee.PersistentGroupKeySessionStore
import com.metoly.metochat.core.data.e2ee.PersistentGroupMemberKeyPins
import com.metoly.metochat.core.data.e2ee.MlsReceiveAdmission
import com.metoly.metochat.core.data.fake.FakeComposerDraftDao
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageDao
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.fake.FakePagingStateDao
import com.metoly.metochat.core.data.fake.FakePendingReadDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.data.message.PassThroughImageCompressor
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopeCodec
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** The Groups tab must open a signed newest message even when its sender is this device. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineFirstGroupRepositoryPreviewTest {

    private val conversations = FakeConversationDao()
    private val metadata = FakeMetadataDao()
    private val owner = FakeLocalDataOwner(ME)
    private val network = FakeNetworkMonitor(isOnline = false)
    private val crypto = CryptoPlatform()
    private val keys = GroupKeys()
    private val groupRows = object : GroupRemoteDataSource by NoGroupRemote() {
        lateinit var newest: ConversationPreviewDto

        override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
            listOf(newest)

        override suspend fun searchMyGroups(query: String, before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
            listOf(newest)
    }

    private suspend fun TestScope.fixture(): OfflineFirstGroupRepository {
        metadata.put(MetadataEntity(E2eeKeyManager.IDENTITY_OWNER_KEY, ME))
        val identity = crypto.ensureIdentity()
        keys.snapshot = listOf(GroupKeySnapshotMemberDto(EPOCH, ME, identity.publicKey))
        val groupSession = GroupMessageCipherSession(
            distributor = GroupSenderKeyDistributor(
                crypto = crypto,
                remote = keys,
                store = PersistentGroupKeySessionStore(InMemoryCryptoKeyStore()),
                pins = PersistentGroupMemberKeyPins(InMemoryCryptoKeyStore()),
                envelopes = GroupSenderKeyEnvelopeCodec(crypto),
                selfUserId = { ME },
            ),
            selfUserId = { ME },
        )
        val sealed = assertIs<GroupMessageSeal.Sealed>(groupSession.seal(
            GROUP,
            CLIENT,
            SealedContent.encode(MessageContent.Text("my group message"), SealedContent.Context(GROUP, CLIENT)),
        ))
        groupRows.newest = ConversationPreviewDto(
            conversationId = GROUP,
            createdAt = SENT_AT,
            lastMessageAt = SENT_AT,
            lastMessageId = MESSAGE,
            lastMessageSenderId = ME,
            lastMessageKind = MessageKindDto.TEXT,
            lastMessageCreatedAt = SENT_AT,
            lastMessageIsEncrypted = true,
            lastMessageCiphertext = sealed.message.ciphertext,
            lastMessageNonce = sealed.message.nonce,
            lastMessageSenderKeyId = sealed.senderKeyId,
            lastMessageClientId = CLIENT,
            lastMessageSignature = sealed.message.signature,
            lastMessageGroupEpoch = sealed.epoch.toInt(),
            conversationKind = "group",
            conversationTitle = "Friends",
        )
        // Room receives only the ciphertext; a list emission may open it, but must not persist it.
        conversations.upsert(listOf(groupRows.newest.toDomain().toEntity()))
        val e2ee = E2eeKeyManager(
            crypto = crypto,
            deviceKeys = FakeDeviceKeyRemoteDataSource(),
            conversationOf = conversations::get,
            metadata = metadata,
            owner = owner,
            applicationScope = backgroundScope,
        )
        return OfflineFirstGroupRepository(
            remote = groupRows,
            e2ee = e2ee,
            sealedPreviews = SealedPreviewOpener(
                crypto = crypto,
                e2ee = e2ee,
                owner = owner,
                groupSession = groupSession,
                mlsReceiveAdmission = object : MlsReceiveAdmission {
                    override suspend fun <T> withReadyReceive(operation: suspend () -> T): T? = operation()
                },
                dispatcher = UnconfinedTestDispatcher(testScheduler),
            ),
            media = FakeMediaRemoteDataSource(),
            files = FakeLocalFileStore(),
            imageCompressor = PassThroughImageCompressor,
            conversationsRemote = FakeConversationRemote(),
            conversations = conversations,
            messages = FakeMessageDao(),
            outbox = FakeOutboxDao(),
            drafts = FakeComposerDraftDao(),
            pendingReads = FakePendingReadDao(),
            pagingStates = FakePagingStateDao(),
            transactions = ImmediateTransactions,
            owner = owner,
            network = network,
            applicationScope = backgroundScope,
        )
    }

    @Test
    fun ownSealedMessageIsShownInTheOfflineGroupListWithoutStoringPlaintext() = runTest {
        val repository = fixture()

        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository.observeGroups().first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data

        assertEquals("my group message", page.items.single().lastMessage?.text)
        assertEquals("", conversations.get(GROUP)?.lastMessageText)
        assertEquals(groupRows.newest.lastMessageCiphertext, conversations.get(GROUP)?.lastMessageCiphertext)
    }

    @Test
    fun aModifiedSignatureCannotBecomeAGroupPreview() = runTest {
        val repository = fixture()
        conversations.upsert(listOf(
            groupRows.newest.copy(lastMessageSignature = "AAAA").toDomain().toEntity(),
        ))

        val page = assertIs<AppResult.Success<PagedList<ConversationPreview>>>(
            repository.observeGroups().first { it is AppResult.Success && it.data.items.isNotEmpty() },
        ).data

        assertEquals("", page.items.single().lastMessage?.text)
    }

    @Test
    fun groupTitleSearchOpensTheSameSealedNewestMessage() = runTest {
        val repository = fixture()
        network.isOnline.value = true

        val result = repository.searchGroups("Friends", after = null)

        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(result).data
        assertEquals("my group message", page.items.single().lastMessage?.text)
        assertEquals("", conversations.get(GROUP)?.lastMessageText)
    }

    @Test
    fun aGroupCiphertextLabelledAsADirectChatIsNotShown() = runTest {
        val repository = fixture()
        groupRows.newest = groupRows.newest.copy(conversationKind = "direct")
        network.isOnline.value = true

        val result = repository.searchGroups("Friends", after = null)

        val page = assertIs<AppResult.Success<SearchPage<ConversationPreview, ConversationCursor>>>(result).data
        assertEquals("", page.items.single().lastMessage?.text)
    }

    private class GroupKeys : GroupKeyRemoteDataSource {
        var snapshot: List<GroupKeySnapshotMemberDto> = emptyList()

        override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> = snapshot

        override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) = Unit

        override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> = emptyList()

        override suspend fun fetchState(groupId: String): GroupEncryptionStateDto =
            GroupEncryptionStateDto(enabled = true, epoch = EPOCH)
    }

    private companion object {
        const val GROUP = "11111111-1111-1111-1111-111111111111"
        const val ME = "22222222-2222-2222-2222-222222222222"
        const val CLIENT = "33333333-3333-3333-3333-333333333333"
        const val MESSAGE = "44444444-4444-4444-4444-444444444444"
        const val EPOCH = 5
        val SENT_AT: Instant = Instant.parse("2026-11-05T10:00:00Z")
    }
}
