@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.database.dao.ProfileDao
import com.metoly.metochat.core.domain.user.MAX_AVATAR_SOURCE_BYTES
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.ProfileDetails
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.user.UsernameAvailability
import com.metoly.metochat.core.network.media.StorageBuckets
import com.metoly.metochat.core.network.user.UserRemoteDataSource
import com.metoly.metochat.core.network.user.dto.ProfileDto
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/**
 * Edits of the signed-in user's own profile: stored on the server first, then written to the
 * stored profile row so [OfflineFirstUserRepository.observeCurrentUserProfile] shows the change at
 * once. Online-only (R-OFF-10): a change depends on what the server accepts (a free username).
 */
internal class OfflineFirstProfileRepository(
    private val remote: UserRemoteDataSource,
    private val profiles: ProfileDao,
    private val files: LocalFileStore,
    private val imageCompressor: ImageCompressor,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
) : ProfileRepository {

    private val log = Logger.withTag("ProfileRepository")

    override suspend fun updateDetails(details: ProfileDetails): EmptyResult<ProfileError> = mutate { userId ->
        remote.updateDetails(
            userId = userId,
            firstName = details.firstName,
            lastName = details.lastName,
            displayName = details.displayName,
            username = details.username,
        )
    }

    override suspend fun updateBio(bio: String?): EmptyResult<ProfileError> =
        mutate { userId -> remote.updateBio(userId, bio) }

    override suspend fun updateAvatar(photo: LocalFile): EmptyResult<ProfileError> {
        try {
            return mutate { userId -> uploadAvatar(userId, photo) }
        } finally {
            withContext(NonCancellable) {
                suspendRunCatching { files.delete(photo.uri) }
                    .onFailure { log.w(it) { "Deleting the picked profile photo failed" } }
            }
        }
    }

    override suspend fun removeAvatar(): EmptyResult<ProfileError> = mutate { userId ->
        val previous = profiles.observe(userId).firstOrNull()?.avatarUrl
        val stored = remote.updateAvatarUrl(userId, avatarUrl = null)
        deletePreviousAvatar(previous)
        stored
    }

    override suspend fun checkUsernameAvailability(username: String): AppResult<UsernameAvailability, ProfileError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ProfileError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(ProfileError.Network)
        return suspendRunCatching { remote.findByUsername(username) }.fold(
            onSuccess = { holder ->
                AppResult.Success(
                    when (holder?.id) {
                        null -> UsernameAvailability.Available
                        userId -> UsernameAvailability.Yours
                        else -> UsernameAvailability.Taken
                    },
                )
            },
            onFailure = { error ->
                log.w(error) { "Checking a username failed" }
                AppResult.Failure(error.toProfileError())
            },
        )
    }

    override suspend fun deleteAccount(email: String, code: String): EmptyResult<AccountDeletionError> {
        if (owner.userId.value == null) return AppResult.Failure(AccountDeletionError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(AccountDeletionError.Network)
        return suspendRunCatching { remote.deleteAccount(email = email, code = code) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Deleting the account failed" }
                AppResult.Failure(error.toAccountDeletionError())
            },
        )
    }

    /** Runs a change against the server and mirrors the row it returns on the device. */
    private suspend fun mutate(change: suspend (userId: String) -> ProfileDto): EmptyResult<ProfileError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ProfileError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(ProfileError.Network)
        return suspendRunCatching { change(userId) }.fold(
            onSuccess = { stored ->
                profiles.upsert(stored.toEntity())
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                log.w(error) { "Updating the profile failed" }
                AppResult.Failure(error.toProfileError())
            },
        )
    }

    /**
     * Re-encodes the photo (oriented, square-ish fit of [AVATAR_MAX_DIMENSION], metadata stripped),
     * uploads it under a fresh path in the user's folder, points the row at it and only then
     * deletes the previous photo; an upload whose row update fails is deleted again.
     */
    @OptIn(ExperimentalUuidApi::class)
    private suspend fun uploadAvatar(userId: String, photo: LocalFile): ProfileDto {
        val sourceSize = suspendRunCatching { files.size(photo.uri) }.getOrDefault(photo.sizeBytes)
        if (sourceSize > MAX_AVATAR_SOURCE_BYTES) throw ProfileOperationException(ProfileError.PhotoTooLarge)
        val source = suspendRunCatching { files.readBytes(photo.uri) }
            .getOrElse { throw ProfileOperationException(ProfileError.InvalidPhoto, it) }
        if (source.isEmpty()) throw ProfileOperationException(ProfileError.InvalidPhoto)
        if (source.size.toLong() > MAX_AVATAR_SOURCE_BYTES) throw ProfileOperationException(ProfileError.PhotoTooLarge)

        val jpeg = suspendRunCatching {
            imageCompressor.compress(
                bytes = source,
                keepTransparency = false,
                maxDimension = AVATAR_MAX_DIMENSION,
                quality = AVATAR_QUALITY,
            )
        }.getOrElse { throw ProfileOperationException(ProfileError.InvalidPhoto, it) }
        if (jpeg.isEmpty()) throw ProfileOperationException(ProfileError.InvalidPhoto)

        val previous = profiles.observe(userId).firstOrNull()?.avatarUrl
        val path = "$userId/${Uuid.random()}.jpg"
        val url = remote.uploadAvatar(path = path, bytes = jpeg, contentType = JPEG_CONTENT_TYPE)
        val stored = try {
            remote.updateAvatarUrl(userId, url)
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                suspendRunCatching { remote.deleteAvatars(listOf(path)) }
                    .onFailure { log.w(it) { "Deleting an uncommitted profile photo failed" } }
            }
            throw error
        }
        deletePreviousAvatar(previous)
        return stored
    }

    /** Only photos the app uploaded live in the bucket; OAuth avatars are foreign URLs and stay. */
    private suspend fun deletePreviousAvatar(previousUrl: String?) {
        val path = previousUrl?.let(::avatarPathOf) ?: return
        suspendRunCatching { remote.deleteAvatars(listOf(path)) }
            .onFailure { log.w(it) { "Deleting the previous profile photo failed" } }
    }

    private companion object {
        const val AVATAR_MAX_DIMENSION: Int = 512
        const val AVATAR_QUALITY: Int = 86
        const val JPEG_CONTENT_TYPE: String = "image/jpeg"
    }
}

/**
 * The object path inside the `avatars` bucket a public URL points at, or `null` when the URL is
 * not one of ours (e.g. a Google profile picture). Public URLs look like
 * `https://<project>.supabase.co/storage/v1/object/public/avatars/<user_id>/<photo_id>.jpg`.
 */
internal fun avatarPathOf(url: String): String? {
    val marker = "/object/public/${StorageBuckets.AVATARS}/"
    val start = url.indexOf(marker).takeIf { it >= 0 } ?: return null
    return url.substring(start + marker.length).substringBefore('?').takeIf { it.isNotEmpty() }
}
