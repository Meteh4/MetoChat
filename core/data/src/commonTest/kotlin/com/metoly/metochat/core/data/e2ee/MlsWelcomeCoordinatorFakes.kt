@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsDeviceDirectoryRowDto
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsInitialWelcomeRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageWriteDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsReceivedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsWelcomeRecipientDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.time.Instant
import kotlin.uuid.Uuid

internal object MlsWelcomeTestFixture {
    const val conversation = "11111111-1111-1111-1111-111111111111"
    const val bootstrap = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    const val alice = "33333333-3333-3333-3333-333333333333"
    const val bob = "44444444-4444-4444-4444-444444444444"
    const val aliceDevice = "alice-phone-01"
    const val tablet = "alice-tablet-02"
    const val bobDevice = "bob-phone-01"
    const val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    val createdAt = Instant.parse("2026-12-04T12:00:00Z")
    val rows = listOf(
        row(alice, aliceDevice, 2), row(alice, tablet, 2), row(bob, bobDevice, 1),
    )

    fun row(userId: String, deviceId: String, revision: Long): MlsDeviceDirectoryRowDto =
        MlsDeviceDirectoryRowDto(
            userId = userId, revision = revision, deviceId = deviceId,
            signatureKey = "signature-$deviceId",
            credentialIdentity = "metochat:mls:v1:$userId:$deviceId",
            membershipRevision = 4,
        )

    fun received(prepared: MlsPreparedWelcomeDto, recipient: MlsWelcomeRecipientDto): MlsReceivedWelcomeDto =
        MlsReceivedWelcomeDto(
            conversationId = prepared.conversationId, bootstrapId = prepared.bootstrapId,
            senderId = alice, senderDeviceId = prepared.senderDeviceId,
            groupId = prepared.groupId, epoch = 1, membershipRevision = prepared.membershipRevision,
            roster = prepared.roster, recipients = prepared.recipients,
            welcomeWire = prepared.welcomeWire, wireVersion = prepared.wireVersion,
            packageRef = recipient.packageRef, createdAt = createdAt,
        )

    fun prepared(): MlsPreparedWelcomeDto = MlsPreparedWelcomeDto(
        conversationId = conversation, bootstrapId = bootstrap, senderDeviceId = aliceDevice,
        groupId = groupId, membershipRevision = 4,
        roster = rows.map { MlsWireRecipientDto(
            it.userId, it.revision, it.deviceId, it.signatureKey, it.credentialIdentity,
        ) },
        recipients = listOf(
            MlsWelcomeRecipientDto(alice, tablet, "ref-tablet"),
            MlsWelcomeRecipientDto(bob, bobDevice, "ref-bob"),
        ),
        welcomeWire = "authenticated-MLS-Welcome-fixture",
    )
}

internal class FakeMlsBootstrapIntentStore : MlsBootstrapIntentStore {
    private val attempts = linkedMapOf<String, MlsBootstrapIntent>()
    private var issuedIds = 0
    // Single-attempt tests can still inject a committed Room row; the real store is per-chat.
    var saved: MlsBootstrapIntent?
        get() = attempts.values.firstOrNull()
        set(value) {
            val conversation = reservedConversation ?: MlsWelcomeTestFixture.conversation
            attempts.clear()
            if (value != null) attempts[conversation] = value
        }
    var unavailable = false
    var reservations = 0
    val reservedConversation: String? get() = attempts.keys.firstOrNull()

    override suspend fun reserve(
        ownerId: String, conversationId: String, senderDeviceId: String,
        preparedBootstrapId: String?,
    ): String? {
        reservations++
        if (unavailable) error("Bootstrap intent storage unavailable")
        attempts[conversationId]?.let { existing ->
            if (existing.ownerId != ownerId || existing.senderDeviceId != senderDeviceId ||
                preparedBootstrapId != null && existing.bootstrapId != preparedBootstrapId
            ) return null
            return existing.bootstrapId
        }
        val id = preparedBootstrapId ?: if (issuedIds++ == 0) MlsWelcomeTestFixture.bootstrap
            else Uuid.random().toString()
        attempts[conversationId] = MlsBootstrapIntent(ownerId, senderDeviceId, id)
        return id
    }

    override suspend fun pending(ownerId: String, senderDeviceId: String): List<MlsPendingBootstrap> =
        attempts.mapNotNull { (conversation, intent) ->
            if (intent.ownerId == ownerId && intent.senderDeviceId == senderDeviceId) {
                MlsPendingBootstrap(conversation, intent.bootstrapId)
            } else null
        }

    override suspend fun complete(
        ownerId: String, conversationId: String, senderDeviceId: String, bootstrapId: String,
    ): Boolean {
        val attempt = attempts[conversationId] ?: return true
        if (attempt != MlsBootstrapIntent(ownerId, senderDeviceId, bootstrapId)) return false
        attempts.remove(conversationId)
        return true
    }
}

internal class FakeMlsDirectory : MlsKeyPackageRemoteDataSource {
    var rows = MlsWelcomeTestFixture.rows
    var fetches = 0
    override suspend fun registerDevice(deviceId: String, signatureKey: String): Long = error("unused")
    override suspend fun fetchDirectory(conversationId: String): List<MlsDeviceDirectoryRowDto> {
        fetches++
        return rows
    }
    override suspend fun publishPackages(deviceId: String, packages: List<MlsKeyPackageWriteDto>): Unit = error("unused")
    override suspend fun availablePackageCount(deviceId: String): Int = error("unused")
    override suspend fun confirmPublished(deviceId: String, packages: List<MlsKeyPackageWriteDto>): List<String> =
        error("unused")
    override suspend fun claimPackage(
        senderDeviceId: String, conversationId: String, recipientUserId: String,
        recipientDeviceId: String, expectedRevision: Long, expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto = error("use bound Welcome claims")
    override suspend fun revokeDevice(deviceId: String): Long = error("unused")
}

internal class FakeMlsNativeStore : MlsNativeInitialGroupStore {
    var trusted = true
    var joined = true
    private val preparedByConversation = mutableMapOf<String, MlsProtectedWelcome>()
    var existing: MlsProtectedWelcome? = null
        set(value) {
            field = value
            if (value == null) preparedByConversation.clear()
            else preparedByConversation[value.prepared.conversationId] = value
        }
    var verifyCalls = 0
    var loadCalls = 0
    var prepareCalls = 0
    var acceptCalls = 0
    var onAccept: () -> Unit = {}
    override suspend fun verifyDirectory(
        ownerId: String, conversationId: String, senderDeviceId: String,
        roster: List<MlsWireRecipientDto>,
    ): Boolean {
        verifyCalls++
        return trusted
    }
    override suspend fun prepareInitial(
        ownerId: String, conversationId: String, bootstrapId: String, senderDeviceId: String,
        membershipRevision: Int, roster: List<MlsWireRecipientDto>,
        claimed: List<MlsClaimedKeyPackageDto>,
    ): MlsProtectedWelcome {
        prepareCalls++
        val recipients = roster.filterNot { it.userId == ownerId && it.deviceId == senderDeviceId }
            .mapIndexed { index, row ->
                MlsWelcomeRecipientDto(row.userId, row.deviceId.orEmpty(), claimed[index].packageRef)
            }
        val attempt = MlsProtectedWelcome(ownerId, MlsPreparedWelcomeDto(
            conversationId, bootstrapId, senderDeviceId, MlsWelcomeTestFixture.groupId,
            membershipRevision, roster, recipients, "authenticated-MLS-Welcome-fixture",
        ))
        existing = attempt
        return attempt
    }
    override suspend fun loadPrepared(ownerId: String, conversationId: String): MlsProtectedWelcome? {
        loadCalls++
        return preparedByConversation[conversationId]
    }
    override suspend fun acceptInitial(ownerId: String, recipientDeviceId: String, welcome: MlsReceivedWelcomeDto): Boolean {
        acceptCalls++
        onAccept()
        return joined
    }
}

internal class FakeMlsSessionStore(
    initial: MlsNativeInitialGroupStore,
    application: MlsNativeApplicationStore,
    private val ownerId: String = MlsWelcomeTestFixture.alice,
    private val deviceId: String = MlsWelcomeTestFixture.aliceDevice,
) : MlsNativeSessionStore,
    MlsNativeInitialGroupStore by initial,
    MlsNativeApplicationStore by application {
    var enrolled = true
    var verified = false
    var comparisonSnapshot: MlsNativeComparisonSnapshot? = null
    var onEnrollment: () -> Unit = {}
    val draftRows = mutableMapOf<Pair<String, String>, ComposerDraft>()
    override suspend fun localComparisonSnapshot(ownerId: String, conversationId: String): MlsNativeComparisonSnapshot {
        check(enrolled && ownerId == this.ownerId && conversationId.isNotBlank())
        return requireNotNull(comparisonSnapshot)
    }
    override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray? = error("unused")
    override suspend fun unpublishedPackages(
        ownerId: String, deviceId: String, now: Instant,
    ): List<MlsLocallyPreparedPackage> = error("unused")
    override suspend fun createPackages(
        ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant,
    ): Unit = error("unused")
    override suspend fun markPublished(
        ownerId: String, deviceId: String, references: List<ByteArray>,
    ): Boolean = error("unused")
    override suspend fun isEnrolled(ownerId: String, deviceId: String): Boolean {
        onEnrollment()
        return enrolled && ownerId == this.ownerId && deviceId == this.deviceId
    }
    override suspend fun isVerifiedForSend(ownerId: String, conversationId: String): Boolean =
        enrolled && verified && ownerId == this.ownerId && conversationId.isNotBlank()

    override suspend fun readDraft(ownerId: String, conversationId: String): ComposerDraft? {
        check(enrolled && ownerId == this.ownerId)
        return draftRows[ownerId to conversationId]
    }
    override suspend fun saveDraft(ownerId: String, conversationId: String, draft: ComposerDraft) {
        check(enrolled && ownerId == this.ownerId)
        draftRows[ownerId to conversationId] = draft
    }
    override suspend fun clearDraft(ownerId: String, conversationId: String) {
        check(enrolled && ownerId == this.ownerId)
        draftRows.remove(ownerId to conversationId)
    }
}

internal class FakeMlsWelcomeRemote : MlsInitialWelcomeRemoteDataSource {
    val claims = mutableListOf<String>()
    val claimBootstrapIds = mutableListOf<String>()
    val claimBatches = mutableListOf<List<MlsWireRecipientDto>>()
    val claimBatchBootstrapIds = mutableListOf<String>()
    var failClaimDevice: String? = null
    var reorderBatchResponse = false
    val published = mutableListOf<MlsPreparedWelcomeDto>()
    var failPublish = false
    var onPublish: () -> Unit = {}
    var changedPackage = false
    var confirmed: MlsInitialWelcomeDto? = null
    var fetched: MlsReceivedWelcomeDto? = null
    var inbox = emptyList<MlsReceivedWelcomeDto>()
    var acknowledgements = mutableListOf<String>()
    private val acknowledgedConversations = mutableSetOf<String>()
    var rejectAck = false
    var activated = mutableListOf<String>()
    var rejectActivation = false
    var onActivate: () -> Unit = {}
    val revisionRepairs = mutableListOf<Triple<String, String, String>>()
    var rejectRevisionRepair = false
    var onRevisionRepair: () -> Unit = {}

    override suspend fun claimInitialPackage(
        senderDeviceId: String, conversationId: String, bootstrapId: String,
        recipientUserId: String,
        recipientDeviceId: String, expectedRevision: Long, expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto {
        claims += recipientDeviceId
        claimBootstrapIds += bootstrapId
        if (failClaimDevice == recipientDeviceId) error("Lost KeyPackage claim response")
        return claimedRow(recipientUserId, recipientDeviceId, expectedRevision, expectedSignatureKey)
    }

    override suspend fun claimInitialPackages(senderDeviceId: String, conversationId: String,
        bootstrapId: String, targets: List<MlsWireRecipientDto>): List<MlsClaimedKeyPackageDto> {
        claimBatches += targets
        claimBatchBootstrapIds += bootstrapId
        // Fake one transaction: on a later failure, record NO consumed packages.
        if (targets.any { it.deviceId == failClaimDevice }) error("Missing batch KeyPackage")
        val rows = targets.map { recipient ->
            val deviceId = requireNotNull(recipient.deviceId)
            claims += deviceId
            claimBootstrapIds += bootstrapId
            claimedRow(recipient.userId, deviceId, recipient.revision,
                requireNotNull(recipient.signatureKey))
        }
        return if (reorderBatchResponse) rows.reversed() else rows
    }

    private fun claimedRow(recipientUserId: String, recipientDeviceId: String,
        expectedRevision: Long, expectedSignatureKey: String): MlsClaimedKeyPackageDto =
        MlsClaimedKeyPackageDto(
            packageRef = "ref-$recipientDeviceId", keyPackage = "key-package-$recipientDeviceId",
            expiresAt = "2027-01-01T00:00:00Z",
            signatureKey = if (changedPackage) "different-signature" else expectedSignatureKey,
            credentialIdentity = "metochat:mls:v1:$recipientUserId:$recipientDeviceId",
            revision = expectedRevision,
        )

    override suspend fun publish(prepared: MlsPreparedWelcomeDto): MlsInitialWelcomeDto {
        published += prepared
        onPublish()
        if (failPublish) error("lost server response")
        return row(prepared)
    }
    override suspend fun confirm(conversationId: String, bootstrapId: String): MlsInitialWelcomeDto? = confirmed
    override suspend fun fetch(conversationId: String, recipientDeviceId: String): MlsReceivedWelcomeDto? = fetched
    override suspend fun fetchInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant?, beforeConversationId: String?, limit: Int,
    ): List<MlsReceivedWelcomeDto> = inbox.filter { row ->
        row.conversationId !in acknowledgedConversations &&
            (beforeCreatedAt == null || row.createdAt < beforeCreatedAt ||
                row.createdAt == beforeCreatedAt && row.conversationId < beforeConversationId.orEmpty())
    }.take(limit)
    override suspend fun acknowledge(conversationId: String, bootstrapId: String, recipientDeviceId: String): Boolean {
        acknowledgements += recipientDeviceId
        if (!rejectAck) acknowledgedConversations += conversationId
        return !rejectAck
    }
    override suspend fun repairInitialGroupRevision(
        conversationId: String, bootstrapId: String, senderDeviceId: String,
    ): Boolean {
        revisionRepairs += Triple(conversationId, bootstrapId, senderDeviceId)
        onRevisionRepair()
        return !rejectRevisionRepair
    }
    override suspend fun activate(conversationId: String, bootstrapId: String, senderDeviceId: String): Boolean {
        activated += senderDeviceId
        onActivate()
        return !rejectActivation
    }

    fun row(prepared: MlsPreparedWelcomeDto): MlsInitialWelcomeDto = MlsInitialWelcomeDto(
        conversationId = prepared.conversationId, bootstrapId = prepared.bootstrapId,
        senderId = MlsWelcomeTestFixture.alice, senderDeviceId = prepared.senderDeviceId,
        groupId = prepared.groupId, epoch = 1, membershipRevision = prepared.membershipRevision,
        roster = prepared.roster, recipients = prepared.recipients,
        welcomeWire = prepared.welcomeWire, wireVersion = prepared.wireVersion,
        createdAt = MlsWelcomeTestFixture.createdAt,
    )
}
