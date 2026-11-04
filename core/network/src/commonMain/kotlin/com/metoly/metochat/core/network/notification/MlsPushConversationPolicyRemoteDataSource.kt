@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.notification

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Current member-scoped metadata, NOT a message preview or permission to decrypt a relay wire.
 * Fetch independently of the chat-list RPCs: those also load unread counts, read receipts and
 * legacy message columns, exhausting FCM's short background window before native MLS can catch up.
 * A missing/failed response is unknown, never an unmuted/default-policy answer. */
public interface MlsPushConversationPolicyRemoteDataSource {
    public suspend fun fetch(conversationId: String, ownerId: String): MlsPushPolicyDto?
}

@Serializable
public data class MlsPushPolicyDto(
    val isGroup: Boolean,
    @Serializable(with = InstantIso8601Serializer::class)
    val mutedUntil: Instant?,
)

internal class SupabaseMlsPushConversationPolicyRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsPushConversationPolicyRemoteDataSource {
    override suspend fun fetch(conversationId: String, ownerId: String): MlsPushPolicyDto? = coroutineScope {
        // Both tables have authenticated SELECT RLS. The member filter is also explicit: a
        // participant who left, an account switch, or an old/legacy conversation must not reveal
        // a preview. Neither query reads plaintext, group title, wire or another user's mute.
        val conversation = async {
            supabase.postgrest.from("conversations")
                .select(Columns.list("id", "kind", "mls_from_creation")) {
                    filter { eq("id", conversationId) }
                    limit(1)
                }.decodeSingleOrNull<MlsPushConversationRow>()
        }
        val membership = async {
            supabase.postgrest.from("conversation_participants")
                .select(Columns.list("conversation_id", "user_id", "muted_until")) {
                    filter { eq("conversation_id", conversationId); eq("user_id", ownerId) }
                    limit(1)
                }.decodeSingleOrNull<MlsPushMembershipRow>()
        }
        resolveMlsPushPolicy(conversationId, ownerId, conversation.await(), membership.await())
    }
}

internal fun resolveMlsPushPolicy(
    conversationId: String, ownerId: String,
    chat: MlsPushConversationRow?, member: MlsPushMembershipRow?,
): MlsPushPolicyDto? {
    if (chat == null || member == null || chat.id != conversationId || !chat.mlsFromCreation ||
        member.conversationId != conversationId || member.userId != ownerId ||
        chat.kind != "direct" && chat.kind != "group"
    ) return null
    return MlsPushPolicyDto(isGroup = chat.kind == "group", mutedUntil = member.mutedUntil)
}

@Serializable
internal data class MlsPushConversationRow(
    val id: String,
    val kind: String,
    @SerialName("mls_from_creation") val mlsFromCreation: Boolean,
)

@Serializable
internal data class MlsPushMembershipRow(
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("user_id") val userId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("muted_until") val mutedUntil: Instant?,
)
