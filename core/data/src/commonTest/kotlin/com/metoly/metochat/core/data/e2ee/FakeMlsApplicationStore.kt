@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.time.Instant

/** Orchestration fixtures only. No encryption, authentication, SQLCipher or native code lives
 * here; these are never bound into an app or used to assert MLS cryptographic security. */
internal class FakeMlsApplicationStore(
    private val userId: String,
    private val deviceId: String,
    val groupId: String,
) : MlsNativeApplicationStore, MlsNativeIdentityStore {
    var identityCodes: List<MlsNativeIdentityCode> = emptyList()
    var localSnapshot: MlsNativeComparisonSnapshot? = null
    val comparedIdentities = mutableListOf<Pair<String, String>>()
    val revokedIdentities = mutableListOf<Pair<String, String>>()
    override suspend fun ownDeviceCode(ownerId: String): MlsNativeIdentityCode =
        identityCodes.single { ownerId == userId && it.isCurrentInstallation }
    override suspend fun groupDeviceCodes(ownerId: String, conversationId: String): List<MlsNativeIdentityCode> {
        check(hasLocalGroup(ownerId, conversationId))
        return identityCodes
    }
    override suspend fun localComparisonSnapshot(ownerId: String, conversationId: String): MlsNativeComparisonSnapshot {
        check(hasLocalGroup(ownerId, conversationId))
        return checkNotNull(localSnapshot) { "Native comparison snapshot is unavailable" }
    }
    override suspend fun compareGroupDeviceCode(ownerId: String, conversationId: String,
        userId: String, deviceId: String, code: String): Boolean {
        check(hasLocalGroup(ownerId, conversationId))
        val current = identityCodes.single { it.userId == userId && it.deviceId == deviceId &&
            !it.isCurrentInstallation }
        comparedIdentities += userId to deviceId
        val matched = current.comparisonCode.filter(Char::isDigit) == code.filter(Char::isDigit)
        identityCodes = identityCodes.map { if (it.userId == userId && it.deviceId == deviceId)
            it.copy(independentlyChecked = matched) else it }
        localSnapshot = localSnapshot?.let { snapshot -> snapshot.copy(checked = snapshot.checked.mapIndexed { index, checked ->
            if (snapshot.roster[index].userId == userId && snapshot.roster[index].deviceId == deviceId)
                matched else checked
        }) }
        return matched
    }
    override suspend fun revokeGroupDeviceCode(ownerId: String, conversationId: String,
        userId: String, deviceId: String) {
        check(hasLocalGroup(ownerId, conversationId))
        revokedIdentities += userId to deviceId
        identityCodes = identityCodes.map { if (it.userId == userId && it.deviceId == deviceId)
            it.copy(independentlyChecked = false) else it }
        localSnapshot = localSnapshot?.let { snapshot -> snapshot.copy(checked = snapshot.checked.mapIndexed { index, checked ->
            if (snapshot.roster[index].userId == userId && snapshot.roster[index].deviceId == deviceId)
                false else checked
        }) }
    }
    private val prepared = mutableMapOf<String, MlsProtectedAttempt>()
    private val content = mutableMapOf<String, ByteArray>()
    private val history = mutableMapOf<String, MlsOpenedApplicationMessage>()
    private val staged = mutableMapOf<String, MlsOpenedApplicationMessage>()
    private val cursors = mutableMapOf<String, MlsReceiveCursor>()
    val incomingContent = mutableMapOf<String, ByteArray>()
    val authenticatedSenders = mutableMapOf<String, String>()
    val received = mutableListOf<String>()
    val completed = mutableListOf<String>()
    var orderedHistoryReads = 0
        private set
    var localGroup = true
    /** When set, model an installation with both native MLS and unrelated legacy chats. */
    var groupConversations: Set<String>? = null
    var localGroupError = false
    var authenticatedRecordError = false
    var failNextStage = false
    var loadError = false
    var prepareCalls = 0

    override suspend fun hasLocalGroup(ownerId: String, conversationId: String): Boolean {
        if (localGroupError) error("test protected store unavailable")
        return ownerId == userId && localGroup && (groupConversations?.contains(conversationId) ?: true)
    }

    override suspend fun preparedForContent(
        ownerId: String, conversationId: String, clientId: String, content: ByteArray,
    ): MlsProtectedAttempt? {
        if (loadError) error("test store locked")
        val attempt = prepared[clientId] ?: return null
        check(ownerId == userId && attempt.prepared.conversationId == conversationId &&
            this.content[clientId]?.contentEquals(content) == true
        )
        return attempt
    }

    override suspend fun prepareContent(
        ownerId: String, conversationId: String, clientId: String, content: ByteArray,
        state: MlsConversationStateDto,
    ): MlsProtectedAttempt {
        check(ownerId == userId && localGroup && state.enabled && state.groupId == groupId)
        check(clientId !in prepared)
        prepareCalls++
        val attempt = MlsProtectedAttempt(userId, MlsPreparedWireDto(
            conversationId, clientId, deviceId, groupId, state.epoch, state.membershipRevision, 1,
            state.roster,
            "fake-mls-wire-$clientId",
        ))
        prepared[clientId] = attempt
        this.content[clientId] = content.copyOf()
        return attempt
    }

    override suspend fun load(clientId: String): MlsProtectedAttempt? {
        if (loadError) error("test store locked")
        return prepared[clientId]
    }

    override suspend fun acknowledge(clientId: String, messageId: String, createdAt: Instant,
        deliveryOrder: Long, senderWasGroupAdmin: Boolean) {
        check(deliveryOrder > 0)
        val attempt = prepared.getValue(clientId)
        val wire = attempt.prepared
        history[messageId] = MlsOpenedApplicationMessage(
            messageId, wire.conversationId, clientId, userId, deviceId,
            groupId, wire.epoch, createdAt, content.getValue(clientId).copyOf(),
            deliveryOrder = deliveryOrder, senderWasGroupAdmin = senderWasGroupAdmin,
        )
    }

    override suspend fun receiveCursor(ownerId: String, conversationId: String): MlsReceiveCursor? {
        check(ownerId == userId)
        return cursors[conversationId]
    }

    /** Only the fake epoch coordinator uses this. It does not authenticate a real MLS Commit. */
    fun advanceRotationForTest(conversationId: String, commitId: String, order: Long) {
        check(cursors[conversationId]?.deliveryOrder?.let { order > it } ?: (order > 0))
        cursors[conversationId] = MlsReceiveCursor(order, commitId)
    }

    override suspend fun stage(ownerId: String, row: MlsApplicationMessageDto): MlsOpenedApplicationMessage {
        check(ownerId == userId && localGroup)
        if (failNextStage) {
            failNextStage = false
            error("simulated native ratchet refusal")
        }
        received += row.id
        val opened = MlsOpenedApplicationMessage(
            row.id, row.conversationId, row.clientId,
            authenticatedSenders[row.id] ?: row.senderId, row.senderDeviceId,
            row.groupId, row.epoch, row.createdAt,
            (incomingContent[row.id] ?: content[row.clientId] ?: error("no test plaintext")).copyOf(),
            deliveryOrder = row.deliveryOrder, senderWasGroupAdmin = row.senderWasGroupAdmin,
        )
        staged[row.id] = opened
        return opened
    }

    override suspend fun complete(ownerId: String, row: MlsApplicationMessageDto): MlsOpenedApplicationMessage {
        check(ownerId == userId)
        val opened = staged.getValue(row.id)
        val old = cursors[row.conversationId]
        check(old == null || row.deliveryOrder > old.deliveryOrder)
        val already = history[row.id]
        check(already == null || already.content.contentEquals(opened.content))
        history[row.id] = opened.copy(
            isStarred = already?.isStarred ?: false, isHidden = already?.isHidden ?: false,
        )
        cursors[row.conversationId] = MlsReceiveCursor(row.deliveryOrder, row.id)
        completed += row.id
        return opened
    }

    override suspend fun history(
        ownerId: String, conversationId: String, before: MlsHistoryCursor?, limit: Int,
    ): List<MlsOpenedApplicationMessage> {
        check(hasLocalGroup(ownerId, conversationId) && limit in 1..100)
        return history.values.asSequence().filter { it.conversationId == conversationId && !it.isHidden }
            .filter { before == null || it.createdAt < before.createdAt ||
                it.createdAt == before.createdAt && it.messageId < before.messageId }
            .sortedWith(compareByDescending<MlsOpenedApplicationMessage> { it.createdAt }
                .thenByDescending { it.messageId })
            .take(limit).toList()
    }

    fun simulatePreOrderAck(messageId: String) {
        history[messageId] = history.getValue(messageId).copy(deliveryOrder = null)
    }

    fun restoreOrderForTest(messageId: String, order: Long) {
        check(order > 0)
        history[messageId] = history.getValue(messageId).copy(deliveryOrder = order)
    }

    override suspend fun hasCompleteDeliveryOrder(ownerId: String, conversationId: String): Boolean {
        check(hasLocalGroup(ownerId, conversationId))
        return history.values.filter { it.conversationId == conversationId }.all { it.deliveryOrder != null }
    }

    override suspend fun historyByDeliveryOrder(
        ownerId: String, conversationId: String, beforeOrder: Long?, limit: Int,
    ): List<MlsOpenedApplicationMessage> {
        check(hasLocalGroup(ownerId, conversationId) && limit in 1..100)
        check(hasCompleteDeliveryOrder(ownerId, conversationId))
        orderedHistoryReads++
        return history.values.asSequence().filter { it.conversationId == conversationId && !it.isHidden }
            .filter { beforeOrder == null || checkNotNull(it.deliveryOrder) < beforeOrder }
            .sortedByDescending { checkNotNull(it.deliveryOrder) }
            .take(limit).toList()
    }

    override suspend fun authenticatedRecord(
        ownerId: String, conversationId: String, messageId: String,
    ): MlsOpenedApplicationMessage? {
        if (authenticatedRecordError) error("test native exact history unavailable")
        check(ownerId == userId && localGroup)
        return history[messageId]?.takeIf { it.conversationId == conversationId }
    }

    override suspend fun indexedGroupTitle(ownerId: String, conversationId: String): MlsOpenedApplicationMessage? {
        check(hasLocalGroup(ownerId, conversationId))
        if (authenticatedRecordError) error("test native index unavailable")
        return history.values.asSequence()
            .filter { it.conversationId == conversationId && !it.isHidden && it.senderWasGroupAdmin }
            .filter { row ->
                val content = runCatching { row.toVisibleMessage(conversationId)?.content }.getOrNull()
                (content as? MessageContent.System)?.event?.kind == GroupMembershipEvent.Kind.TitleChanged
            }
            .sortedWith(compareByDescending<MlsOpenedApplicationMessage> { it.createdAt }
                .thenByDescending { it.messageId })
            .firstOrNull()
    }

    override suspend fun hideForMe(ownerId: String, conversationId: String, messageIds: List<String>) {
        check(ownerId == userId && localGroup && messageIds.size in 1..100 &&
            messageIds.distinct().size == messageIds.size &&
            messageIds.all { history[it]?.conversationId == conversationId })
        messageIds.forEach { id -> history[id] = history.getValue(id).copy(isHidden = true, isStarred = false) }
    }

    override suspend fun setStarred(ownerId: String, conversationId: String, messageId: String, starred: Boolean) {
        check(ownerId == userId && localGroup)
        val opened = history.getValue(messageId)
        check(opened.conversationId == conversationId && !opened.isHidden)
        history[messageId] = opened.copy(isStarred = starred)
    }

    override suspend fun starred(ownerId: String, before: MlsHistoryCursor?, limit: Int): List<MlsOpenedApplicationMessage> {
        check(ownerId == userId)
        return history.values.asSequence().filter { it.isStarred && !it.isHidden }
            .filter { before == null || it.createdAt < before.createdAt ||
                it.createdAt == before.createdAt && it.messageId < before.messageId }
            .sortedWith(compareByDescending<MlsOpenedApplicationMessage> { it.createdAt }
                .thenByDescending { it.messageId })
            .take(limit).toList()
    }

    override suspend fun pending(ownerId: String): List<MlsProtectedAttempt> {
        check(ownerId == userId)
        return prepared.values.filter { attempt -> history.values.none { it.clientId == attempt.prepared.clientId } }
    }
}

internal class FakeMlsApplicationRemote(
    private val userId: String,
    private val groupId: String,
) : MlsApplicationRemoteDataSource {
    var current: MlsConversationStateDto? = MlsConversationStateDto(true, groupId, 1, 1,
        listOf(MlsWireRecipientDto(userId, 1, "alice-phone-01", "pinned-test-key", "test")))
    var onState: () -> Unit = {}
    var onFetch: () -> Unit = {}
    var onSend: () -> Unit = {}
    var senderWasGroupAdmin = false
    val rows = mutableListOf<MlsApplicationMessageDto>()
    val sent = mutableListOf<MlsPreparedWireDto>()
    val fetchCursors = mutableListOf<Long?>()

    fun row(
        id: String, clientId: String, conversationId: String, senderId: String,
        senderDeviceId: String = "peer-phone-01", wire: String = "encrypted-test-wire-$id",
        createdAt: Instant = Instant.parse("2026-12-08T12:00:00Z"),
        deliveryOrder: Long = (rows.size + 1).toLong(),
        senderWasGroupAdmin: Boolean = this.senderWasGroupAdmin,
    ): MlsApplicationMessageDto = MlsApplicationMessageDto(
        id, conversationId, senderId, senderDeviceId, clientId, groupId, 1, 1, 1, wire,
        listOf(MlsWireRecipientDto(senderId, 1, senderDeviceId, "test-key", "test")), createdAt,
        deliveryOrder, senderWasGroupAdmin,
    )

    override suspend fun state(conversationId: String): MlsConversationStateDto? = current.also { onState() }

    override suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto {
        sent += prepared
        onSend()
        return rows.firstOrNull { it.clientId == prepared.clientId && it.senderId == userId }
            ?: row(
                id = "99999999-9999-9999-9999-${(rows.size + 1).toString().padStart(12, '0')}",
                clientId = prepared.clientId,
                conversationId = prepared.conversationId,
                senderId = userId,
                senderDeviceId = prepared.senderDeviceId,
                wire = prepared.wire,
            ).copy(roster = prepared.roster, epoch = prepared.epoch,
                membershipRevision = prepared.membershipRevision, wireVersion = prepared.wireVersion,
            ).also { rows += it }
    }

    override suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto? =
        rows.firstOrNull { it.conversationId == conversationId && it.clientId == clientId && it.senderId == userId }

    override suspend fun fetch(
        conversationId: String, beforeCreatedAt: Instant?, beforeId: String?, limit: Int,
    ): List<MlsApplicationMessageDto> = rows.filter { it.conversationId == conversationId }
        .filter { beforeCreatedAt == null || it.createdAt < beforeCreatedAt ||
            it.createdAt == beforeCreatedAt && (beforeId == null || it.id < beforeId) }
        .sortedWith(compareByDescending<MlsApplicationMessageDto> { it.createdAt }.thenByDescending { it.id })
        .take(limit)

    override suspend fun fetchAfter(
        conversationId: String, afterDeliveryOrder: Long?, limit: Int,
    ): List<MlsApplicationMessageDto> {
        fetchCursors += afterDeliveryOrder
        onFetch()
        return rows.filter { it.conversationId == conversationId }
            .filter { afterDeliveryOrder == null || it.deliveryOrder > afterDeliveryOrder }
            .sortedBy { it.deliveryOrder }
            .take(limit)
    }
}
