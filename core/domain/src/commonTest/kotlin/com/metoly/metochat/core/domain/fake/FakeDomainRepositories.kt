@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.ProfileDetails
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.model.user.UsernameAvailability
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

class FakeSessionRepository(
    signedInUserId: String?,
    var reauthenticationResult: EmptyResult<AuthError> = AppResult.Success(Unit),
) : SessionRepository {

    var signOutCalls: Int = 0
        private set
    var sendReauthenticationCodeCalls: Int = 0
        private set

    override val authState: StateFlow<AuthState> = MutableStateFlow(
        if (signedInUserId == null) AuthState.SignedOut else AuthState.SignedIn(AuthUser(id = signedInUserId)),
    )

    override suspend fun signOut(): EmptyResult<AuthError> {
        signOutCalls++
        return AppResult.Success(Unit)
    }

    override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> {
        sendReauthenticationCodeCalls++
        return reauthenticationResult
    }
}

class FakeUserRepository(
    private val findResult: AppResult<UserProfile?, FriendError> = AppResult.Success(null),
) : UserRepository {

    val searchedUsernames: MutableList<String> = mutableListOf()

    override fun observeCurrentUserProfile(): Flow<UserProfile?> = flowOf(null)

    override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> {
        searchedUsernames += username
        return findResult
    }

    override suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError> =
        if (userId.value.isEmpty()) AppResult.Success(null) else findResult
}

class FakeProfileRepository(
    private val detailsResult: EmptyResult<ProfileError> = AppResult.Success(Unit),
    private val availability: AppResult<UsernameAvailability, ProfileError> = AppResult.Success(UsernameAvailability.Available),
    private val deleteAccountResult: EmptyResult<AccountDeletionError> = AppResult.Success(Unit),
) : ProfileRepository {

    val savedDetails: MutableList<ProfileDetails> = mutableListOf()
    val savedBios: MutableList<String?> = mutableListOf()
    val uploadedPhotos: MutableList<LocalFile> = mutableListOf()
    val checkedUsernames: MutableList<String> = mutableListOf()
    val deletedAccounts: MutableList<Pair<String, String>> = mutableListOf()
    var removedAvatars: Int = 0

    override suspend fun updateDetails(details: ProfileDetails): EmptyResult<ProfileError> {
        savedDetails += details
        return detailsResult
    }

    override suspend fun updateBio(bio: String?): EmptyResult<ProfileError> {
        savedBios += bio
        return AppResult.Success(Unit)
    }

    override suspend fun updateAvatar(photo: LocalFile): EmptyResult<ProfileError> {
        uploadedPhotos += photo
        return AppResult.Success(Unit)
    }

    override suspend fun removeAvatar(): EmptyResult<ProfileError> {
        removedAvatars++
        return AppResult.Success(Unit)
    }

    override suspend fun checkUsernameAvailability(username: String): AppResult<UsernameAvailability, ProfileError> {
        checkedUsernames += username
        return availability
    }

    override suspend fun deleteAccount(email: String, code: String): EmptyResult<AccountDeletionError> {
        deletedAccounts += email to code
        return deleteAccountResult
    }
}

internal class FakeThemePreferencesRepository(
    initial: ThemePreference = ThemePreference.Default,
) : ThemePreferencesRepository {
    private val state = MutableStateFlow(initial)
    val savedPreferences = mutableListOf<ThemePreference>()

    override val themePreference: StateFlow<ThemePreference> = state

    override suspend fun setThemePreference(theme: ThemePreference) {
        savedPreferences += theme
        state.value = theme
    }
}

