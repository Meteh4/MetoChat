@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.media.StorageBuckets
import com.metoly.metochat.core.network.user.dto.ProfileDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.PostgrestUpdate
import io.github.jan.supabase.storage.BucketApi
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal class SupabaseUserRemoteDataSource(private val supabase: SupabaseClient) : UserRemoteDataSource {

    private val avatars: BucketApi get() = supabase.storage.from(StorageBuckets.AVATARS)

    override suspend fun fetchProfile(userId: String): ProfileDto? = selectSingleProfile(column = "id", value = userId)

    override suspend fun findByUsername(username: String): ProfileDto? =
        selectSingleProfile(column = "username", value = username)

    override suspend fun updateDetails(
        userId: String,
        firstName: String,
        lastName: String?,
        displayName: String,
        username: String,
    ): ProfileDto = updateOwnRow(userId) {
        set("first_name", firstName)
        set("last_name", lastName)
        set("display_name", displayName)
        set("username", username)
    }

    override suspend fun updateBio(userId: String, bio: String?): ProfileDto =
        updateOwnRow(userId) { set("bio", bio) }

    override suspend fun updateAvatarUrl(userId: String, avatarUrl: String?): ProfileDto =
        updateOwnRow(userId) { set("avatar_url", avatarUrl) }

    override suspend fun uploadAvatar(path: String, bytes: ByteArray, contentType: String): String {
        avatars.upload(path, bytes) {
            this.contentType = ContentType.parse(contentType)
            upsert = false
        }
        return avatars.publicUrl(path)
    }

    override suspend fun deleteAvatars(paths: List<String>) {
        if (paths.isNotEmpty()) avatars.delete(paths)
    }

    override suspend fun deleteAccount(email: String, code: String) {
        supabase.postgrest.rpc(
            function = DELETE_ACCOUNT_RPC,
            parameters = DeleteAccountParams(email = email, code = code),
        )
    }

    @Serializable
    private data class DeleteAccountParams(
        @SerialName("p_email") val email: String,
        @SerialName("p_code") val code: String,
    )

    private suspend fun selectSingleProfile(column: String, value: String): ProfileDto? =
        supabase.postgrest.from(PROFILES_TABLE)
            .select(Columns.list(*ProfileDto.COLUMNS)) {
                filter { eq(column, value) }
                limit(1)
            }
            .decodeSingleOrNull<ProfileDto>()

    /**
     * Nulls are sent explicitly (the client serializer otherwise omits them), so a cleared field is
     * really cleared; the stored row comes back so the device copy is exactly the server's.
     */
    private suspend fun updateOwnRow(userId: String, update: PostgrestUpdate.() -> Unit): ProfileDto =
        supabase.postgrest.from(PROFILES_TABLE)
            .update(update) {
                select(Columns.list(*ProfileDto.COLUMNS))
                filter { eq("id", userId) }
            }
            .decodeSingle<ProfileDto>()

    private companion object {
        const val PROFILES_TABLE = "profiles"
        const val DELETE_ACCOUNT_RPC = "delete_account"
    }
}
