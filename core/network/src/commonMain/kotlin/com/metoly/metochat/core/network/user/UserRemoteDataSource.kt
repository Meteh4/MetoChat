@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.user.dto.ProfileDto

/**
 * Reads `public.profiles`, and writes the signed-in user's own row and profile photo (RLS lets a
 * user update only their row and write only inside their folder of the public `avatars` bucket).
 * Methods throw Supabase/Ktor exceptions; `core:data` maps them.
 */
public interface UserRemoteDataSource {

    public suspend fun fetchProfile(userId: String): ProfileDto?

    public suspend fun findByUsername(username: String): ProfileDto?

    /**
     * Stores the identity fields of the user's own row and returns the row as stored. `displayName`
     * is sent along (the server also derives it from the names, so both agree).
     */
    public suspend fun updateDetails(
        userId: String,
        firstName: String,
        lastName: String?,
        displayName: String,
        username: String,
    ): ProfileDto

    /** Stores the bio of the user's own row; `null` clears it. Returns the row as stored. */
    public suspend fun updateBio(userId: String, bio: String?): ProfileDto

    /** Stores the profile photo URL of the user's own row; `null` clears it. Returns the row as stored. */
    public suspend fun updateAvatarUrl(userId: String, avatarUrl: String?): ProfileDto

    /** Uploads a profile photo to [path] in the public `avatars` bucket and returns its public URL. */
    public suspend fun uploadAvatar(path: String, bytes: ByteArray, contentType: String): String

    /** Deletes profile photos the user uploaded earlier (on a best-effort basis; the caller logs failures). */
    public suspend fun deleteAvatars(paths: List<String>)

    /**
     * Permanently deletes the signed-in user's account and all associated data via `delete_account`
     * after verifying [email] and the reauthentication OTP [code] (ADR 0036).
     */
    public suspend fun deleteAccount(email: String, code: String)
}
