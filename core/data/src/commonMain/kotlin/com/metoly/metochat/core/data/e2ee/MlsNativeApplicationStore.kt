@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** Committed server order, not the timeline timestamp or the MLS sender generation. */
@Serializable
internal data class MlsReceiveCursor(val deliveryOrder: Long, val messageId: String)

/** Display/history pagination only; it MUST NOT be used as the ratchet receive cursor. */
@Serializable
internal data class MlsHistoryCursor(
    @Serializable(with = InstantIso8601Serializer::class) val createdAt: Instant,
    val messageId: String,
)

/**
 * Native-authenticated, locally protected content. The sender identity MUST come from the
 * verified MLS credential and the locally pinned signer, not from a Supabase row. The native
 * store binds the server ID/time only after checking the exact wire and its inner context.
 */
@Serializable
internal data class MlsOpenedApplicationMessage(
    val messageId: String,
    val conversationId: String,
    val clientId: String,
    val senderId: String,
    val senderDeviceId: String,
    val groupId: String,
    val epoch: Long,
    @Serializable(with = InstantIso8601Serializer::class) val createdAt: Instant,
    val content: ByteArray,
    /** Native-confirmed relay order. A pre-v13 sender ACK may have no order until an exact echo. */
    val deliveryOrder: Long? = null,
    /** Personal SQLCipher-only state, never sent with the MLS application wire. */
    val isStarred: Boolean = false,
    /** Hidden rows are returned only by the authenticated-record/hidden-history APIs,
     * never the visible history or search pages. */
    val isHidden: Boolean = false,
    /** Server-frozen at insertion; the MLS credential still authenticates the sender separately. */
    val senderWasGroupAdmin: Boolean = false,
)

/**
 * Owner-bound SQLCipher/OpenMLS boundary for the *application* send and receive path. These
 * operations must be performed by the SAME native transactional store as initial Welcome and
 * group ratchets. Do not implement it using Room JSON, a test in-memory group or the experimental
 * plaintext SQLite provider. Its OS key must not be saved beside the database.
 *
 * A missing implementation is an unavailable MLS conversation, never a reason to use legacy
 * message, upload, preview, or system-event RPCs. Owner binding, signed roster, live epoch,
 * pending-transition and protected-outbox checks are mandatory in the application DI graph.
 * First-observed identities are not independently authenticated by those checks.
 */
internal interface MlsNativeApplicationStore : MlsProtectedOutbox {
    /** Reopen an owner-bound, pinned native group for an offline cold start. A missing, corrupt or
     * wrong-owner store cannot authorize a legacy conversation or display cached plaintext. */
    suspend fun hasLocalGroup(ownerId: String, conversationId: String): Boolean

    /** Existing committed attempt only. Compare this plaintext against protected sent history;
     * a different draft using the same client ID must fail, not return an unrelated wire. */
    suspend fun preparedForContent(
        ownerId: String, conversationId: String, clientId: String, content: ByteArray,
    ): MlsProtectedAttempt?

    /** Atomically persist the MLS send ratchet, exact wire/outbox, and locally sealed history.
     * Check the owner's installation, authenticated member pins, group/epoch, and [state]. Refuse
     * a NEW client ID while any earlier attempt for this group is unconfirmed, in the SAME native
     * transaction: a Kotlin precheck alone cannot enforce generation order across processes.
     * A failure after commit must be recoverable via [preparedForContent], never re-encrypted. */
    suspend fun prepareContent(
        ownerId: String, conversationId: String, clientId: String, content: ByteArray,
        state: MlsConversationStateDto,
    ): MlsProtectedAttempt

    /** Last committed server order COMPLETED by [complete] (positive deliveryOrder). Own send
     * acknowledgments MUST NOT advance it: peer wires may still be waiting for the ratchet. */
    suspend fun receiveCursor(ownerId: String, conversationId: String): MlsReceiveCursor?

    /** Verify and durably stage the exact opaque row with the native ratchet and sealed local
     * history in one transaction. Return native-authenticated sender/inner content, including on
     * an exact repeat after a crash. Never return an untrusted server-claimed identity. Own-device
     * echoes use the exact sealed *sent* history instead of processing one's own MLS ciphertext. */
    suspend fun stage(ownerId: String, row: MlsApplicationMessageDto): MlsOpenedApplicationMessage

    /** After Kotlin checks the strict bound v2 content and the claimed row identity, bind the
     * server metadata to the staged exact wire and advance the contiguous cursor atomically.
     * A conflict, changed owner, or skipped tuple MUST fail; never silently skip an invalid row. */
    suspend fun complete(ownerId: String, row: MlsApplicationMessageDto): MlsOpenedApplicationMessage

    /** Only COMPLETED and authenticated records, decrypted from owner-bound protected history;
     * no message plaintext or local MLS key may be copied into the Room message/outbox tables. */
    suspend fun history(
        ownerId: String, conversationId: String, before: MlsHistoryCursor?, limit: Int,
    ): List<MlsOpenedApplicationMessage>

    /** Owner-bound, authenticated locally hidden completed rows. Descending (time, ID) keyset;
     * used to retry archive tombstones after offline hides, never to display local history. */
    suspend fun hiddenHistory(
        ownerId: String, conversationId: String, before: MlsHistoryCursor?, limit: Int,
    ): List<MlsOpenedApplicationMessage>

    /** True only when every visible completed sender row has a known relay order (v12 sends
     * may still await an exact echo/readback). Never infer order from createdAt or a UUID. */
    suspend fun hasCompleteDeliveryOrder(ownerId: String, conversationId: String): Boolean

    /** Native-authenticated completed history in descending relay delivery order, with a
     * strictly exclusive keyset. Mutation projection uses this, not the timeline timestamp. */
    suspend fun historyByDeliveryOrder(
        ownerId: String, conversationId: String, beforeOrder: Long?, limit: Int,
    ): List<MlsOpenedApplicationMessage>

    /** Exact ID lookup includes locally hidden rows for read-boundary/replay authentication.
     * It MUST use completed history/current pins, not a server row or a plaintext Room cache. */
    suspend fun authenticatedRecord(
        ownerId: String, conversationId: String, messageId: String,
    ): MlsOpenedApplicationMessage?

    /** Latest visible, authorized MLS title from a SQLCipher-only reference index. Native MUST
     * reopen the exact authenticated history and current pinned group; a missing/corrupt index
     * must never fall back to relay, Room, or an arbitrary plaintext title. */
    suspend fun indexedGroupTitle(ownerId: String, conversationId: String): MlsOpenedApplicationMessage?

    /** Atomic local-only hide for a single native chat. The SQLCipher history and receive cursor
     * remain available for authenticated reads/replay, while visible pages exclude these IDs. */
    suspend fun hideForMe(ownerId: String, conversationId: String, messageIds: List<String>)

    /** Only an authenticated, confirmed local message can be starred. This personal preference
     * stays in SQLCipher on this installation: no server star RPC, Room row or MLS wire event. */
    suspend fun setStarred(ownerId: String, conversationId: String, messageId: String, starred: Boolean)

    /** Global personal star page, strictly before the (time, ID) cursor. Each row is validated
     * against the current native group and owner, including rows sharing the boundary timestamp. */
    suspend fun starred(ownerId: String, before: MlsHistoryCursor?, limit: Int): List<MlsOpenedApplicationMessage>

    /** Committed native attempts awaiting exact server confirmation after an app restart. */
    suspend fun pending(ownerId: String): List<MlsProtectedAttempt>
}
