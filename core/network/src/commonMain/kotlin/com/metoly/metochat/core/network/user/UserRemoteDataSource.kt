@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.user.dto.DataExportJobDto
import com.metoly.metochat.core.network.user.dto.ProfileDto
import kotlinx.coroutines.flow.Flow
import kotlinx.io.RawSink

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
     * Deletes the signed-in user's account and its relational data via `delete_account` after
     * verifying [email] and the reauthentication OTP [code] (ADR 0036).
     *
     * The RPC also deletes `storage.objects` catalog rows directly, which orphans the physical
     * files instead of removing them (INC-002). Media erasure is not achieved by this call.
     */
    public suspend fun deleteAccount(email: String, code: String)

    /**
     * Returns the signed-in user's most recent DSAR personal data export job via
     * `get_latest_data_export_job` (`null` when the user has never requested one, ADR 0037).
     */
    public suspend fun getLatestDataExportJob(): DataExportJobDto?

    /**
     * Enqueues a new DSAR personal data export job (`in_app` or `email`) via `request_data_export`
     * and returns the created job snapshot (ADR 0037).
     */
    public suspend fun requestDataExport(deliveryMethod: String): DataExportJobDto

    /**
     * Best-effort nudge of the `export-user-data` Edge Function for [jobId] using the signed-in
     * user's bearer token so environments without `pg_net` Vault secrets still execute immediately.
     */
    public suspend fun triggerDataExportWorker(jobId: String)

    /**
     * Streams the `.zip` archive at [storagePath] from the private `dsar-exports` bucket into
     * [destination] (ADR 0037).
     */
    public suspend fun downloadDataExportArchive(storagePath: String, destination: RawSink)

    /**
     * Emits whenever the database broadcasts `data_export_changed` on `inbox:<userId>`, and once
     * whenever the channel (re)subscribes so missed transitions while offline are reconciled.
     */
    public fun observeDataExportSignals(userId: String): Flow<Unit>
}
