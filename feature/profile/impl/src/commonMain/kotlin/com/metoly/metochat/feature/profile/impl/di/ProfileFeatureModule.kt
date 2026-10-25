@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.profile.impl.navigation.ProfileEntryProviderInstaller
import com.metoly.metochat.feature.profile.impl.ui.ProfileViewModel
import com.metoly.metochat.feature.profile.impl.ui.blocked.BlockedUsersViewModel
import com.metoly.metochat.feature.profile.impl.ui.devices.DevicesViewModel
import com.metoly.metochat.feature.profile.impl.ui.RetentionViewModel
import com.metoly.metochat.feature.profile.impl.ui.storage.StorageViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module

val profileFeatureModule: Module = module {
    // Spelled out rather than `viewModelOf(::ProfileViewModel)`: Koin generates that overload only
    // up to 22 constructor parameters, and this view model takes 28 (see review R-13). An explicit
    // definition is the honest form of the same thing and says which collaborator is which.
    viewModel {
        ProfileViewModel(
            observeAuthState = get(),
            observeCurrentUserProfile = get(),
            observeNotificationPreferences = get(),
            updateNotificationPreferences = get(),
            observePushPermission = get(),
            observePushChannel = get(),
            syncPushRegistration = get(),
            observeThemePreference = get(),
            setThemePreference = get(),
            updateProfileDetails = get(),
            updateBio = get(),
            updateAvatar = get(),
            removeAvatar = get(),
            checkUsernameAvailability = get(),
            signOut = get(),
            observeStickerBackupStatus = get(),
            requestStickerBackup = get(),
            sendAccountDeletionCode = get(),
            deleteAccount = get(),
            observeLatestDataExportJob = get(),
            refreshLatestDataExportJob = get(),
            requestDataExport = get(),
            downloadDataExportArchive = get(),
            observeDeviceSessions = get(),
            refreshDeviceSessions = get(),
            observePresenceVisibility = get(),
            refreshPresenceVisibility = get(),
            setPresenceVisibility = get(),
        )
    }
    // Spelled out: the view model's time zone is a default of its own, not something Koin resolves.
    viewModel {
        StorageViewModel(
            observeStoredMedia = get(),
            deleteStoredMedia = get(),
            deleteAllStoredMedia = get(),
            clock = get(),
        )
    }
    // Like StorageViewModel: the time zone is a default parameter, not a Koin definition.
    viewModel {
        DevicesViewModel(
            observeDeviceSessions = get(),
            refreshDeviceSessions = get(),
            revokeDeviceSession = get(),
            revokeOtherDeviceSessions = get(),
            clock = get(),
        )
    }
    viewModel {
        RetentionViewModel(
            runRetentionJob = get(),
            observeRetentionRuns = get(),
        )
    }
    viewModel {
        BlockedUsersViewModel(
            loadPage = get(),
            setBlocked = get(),
        )
    }
    single<EntryProviderInstaller>(named("profile")) { ProfileEntryProviderInstaller() }
}
