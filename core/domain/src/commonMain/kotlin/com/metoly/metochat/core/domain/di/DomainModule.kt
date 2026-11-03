@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.di

import com.metoly.metochat.core.domain.auth.usecase.CancelPasswordRecoveryUseCase
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.ObserveExternalAuthErrorsUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResendSignUpCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.ResetPasswordUseCase
import com.metoly.metochat.core.domain.auth.usecase.SendPasswordResetCodeUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithEmailUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignInWithProviderUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignUpWithEmailUseCase
import com.metoly.metochat.core.domain.auth.usecase.VerifySignUpCodeUseCase
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.connectivity.usecase.SetAppInForegroundUseCase
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.MarkConversationReadUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveArchivedUnreadCountUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationArchivedUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationPinnedUseCase
import com.metoly.metochat.core.domain.friend.usecase.BlockUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadBlockedUsersPageUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveUserRelationshipUseCase
import com.metoly.metochat.core.domain.friend.usecase.RemoveFriendUseCase
import com.metoly.metochat.core.domain.friend.usecase.ReportUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SetBlockedUserUseCase
import com.metoly.metochat.core.domain.group.usecase.AddGroupMembersUseCase
import com.metoly.metochat.core.domain.group.usecase.CreateGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.LeaveGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.GetGroupLeaveStatusUseCase
import com.metoly.metochat.core.domain.group.usecase.LoadMoreGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.ObserveGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.SearchGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.RemoveGroupMemberUseCase
import com.metoly.metochat.core.domain.group.usecase.RemoveGroupPhotoUseCase
import com.metoly.metochat.core.domain.group.usecase.RenameGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.UpdateGroupMemberRoleUseCase
import com.metoly.metochat.core.domain.group.usecase.UpdateGroupPhotoUseCase
import com.metoly.metochat.core.domain.location.usecase.DescribeLocationUseCase
import com.metoly.metochat.core.domain.location.usecase.GetCurrentLocationUseCase
import com.metoly.metochat.core.domain.location.usecase.SearchPlacesUseCase
import com.metoly.metochat.core.domain.media.usecase.CancelVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.CompressVideoUseCase
import com.metoly.metochat.core.domain.media.usecase.DeleteAllStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.DeleteStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.GetOpenableFileUseCase
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.domain.media.usecase.LoadImageBytesUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.PreviewVideoUseCase
import com.metoly.metochat.core.domain.media.usecase.SaveMediaToDeviceUseCase
import com.metoly.metochat.core.domain.media.usecase.SendVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.StartVoiceRecordingUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObserveInAppNotificationsUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObserveNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushChannelUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushPermissionUseCase
import com.metoly.metochat.core.domain.notification.usecase.RemovePushRegistrationUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetActiveConversationUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.notification.usecase.SyncPushRegistrationUseCase
import com.metoly.metochat.core.domain.notification.usecase.UpdateNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.message.usecase.BackupKeysUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteKeyBackupUseCase
import com.metoly.metochat.core.domain.message.usecase.DeviceLinkUseCase
import com.metoly.metochat.core.domain.message.usecase.KeyBackupStatusUseCase
import com.metoly.metochat.core.domain.message.usecase.ClearComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.DeviceTrustUseCase
import com.metoly.metochat.core.domain.message.usecase.DiscardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.RestoreKeysUseCase
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.core.domain.message.usecase.EditMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.ExportLocalMlsTranscriptUseCase
import com.metoly.metochat.core.domain.message.usecase.ForwardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadStarredMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveConversationMediaUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveRecentReactionsUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveTypingUsersUseCase
import com.metoly.metochat.core.domain.message.usecase.ReadComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveRetentionRunsUseCase
import com.metoly.metochat.core.domain.message.usecase.RunRetentionJobUseCase
import com.metoly.metochat.core.domain.message.usecase.RetryMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SaveComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.IsSealedConversationUseCase
import com.metoly.metochat.core.domain.message.usecase.SearchMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageReactionUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.domain.message.usecase.SetTypingUseCase
import com.metoly.metochat.core.domain.message.usecase.UnfurlLinkUseCase
import com.metoly.metochat.core.domain.message.usecase.VoteOnPollUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObservePresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveUserPresenceUseCase
import com.metoly.metochat.core.domain.presence.usecase.RefreshPresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.SetPresenceVisibilityUseCase
import com.metoly.metochat.core.domain.settings.usecase.ObserveThemePreferenceUseCase
import com.metoly.metochat.core.domain.settings.usecase.SetThemePreferenceUseCase
import com.metoly.metochat.core.domain.sticker.CreateStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.DeleteStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.ImportStickerFilesUseCase
import com.metoly.metochat.core.domain.sticker.LoadStickerPhotoUseCase
import com.metoly.metochat.core.domain.sticker.ObserveRecentStickersUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerBackupStatusUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerPacksUseCase
import com.metoly.metochat.core.domain.sticker.RecordStickerUseUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerBackgroundUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerUseCase
import com.metoly.metochat.core.domain.sticker.RenameStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.RequestStickerBackupUseCase
import com.metoly.metochat.core.domain.sticker.SaveStickerUseCase
import com.metoly.metochat.core.domain.user.usecase.CheckUsernameAvailabilityUseCase
import com.metoly.metochat.core.domain.user.usecase.DeleteAccountUseCase
import com.metoly.metochat.core.domain.user.usecase.DownloadDataExportArchiveUseCase
import com.metoly.metochat.core.domain.user.usecase.GetUserProfileUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveLatestDataExportJobUseCase
import com.metoly.metochat.core.domain.user.usecase.RefreshDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.RefreshLatestDataExportJobUseCase
import com.metoly.metochat.core.domain.user.usecase.RemoveAvatarUseCase
import com.metoly.metochat.core.domain.user.usecase.RequestDataExportUseCase
import com.metoly.metochat.core.domain.user.usecase.RevokeDeviceSessionUseCase
import com.metoly.metochat.core.domain.user.usecase.RevokeOtherDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
import com.metoly.metochat.core.domain.user.usecase.SendAccountDeletionCodeUseCase
import com.metoly.metochat.core.domain.user.usecase.UpdateAvatarUseCase
import com.metoly.metochat.core.domain.user.usecase.UpdateBioUseCase
import com.metoly.metochat.core.domain.user.usecase.UpdateProfileDetailsUseCase
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.module

public val domainModule: Module = module {
    factoryOf(::ObserveAuthStateUseCase)
    factoryOf(::SignOutUseCase)
    factoryOf(::SignInWithEmailUseCase)
    factoryOf(::SignUpWithEmailUseCase)
    factoryOf(::VerifySignUpCodeUseCase)
    factoryOf(::ResendSignUpCodeUseCase)
    factoryOf(::SignInWithProviderUseCase)
    factoryOf(::ObserveExternalAuthErrorsUseCase)
    factoryOf(::SendPasswordResetCodeUseCase)
    factoryOf(::ResetPasswordUseCase)
    factoryOf(::CancelPasswordRecoveryUseCase)

    factoryOf(::ObserveCurrentUserProfileUseCase)
    factoryOf(::SearchUserByUsernameUseCase)
    factoryOf(::GetUserProfileUseCase)
    factoryOf(::UpdateProfileDetailsUseCase)
    factoryOf(::UpdateBioUseCase)
    factoryOf(::UpdateAvatarUseCase)
    factoryOf(::RemoveAvatarUseCase)
    factoryOf(::CheckUsernameAvailabilityUseCase)
    factoryOf(::SendAccountDeletionCodeUseCase)
    factoryOf(::DeleteAccountUseCase)
    factoryOf(::ObserveDeviceSessionsUseCase)
    factoryOf(::RefreshDeviceSessionsUseCase)
    factoryOf(::RevokeDeviceSessionUseCase)
    factoryOf(::RevokeOtherDeviceSessionsUseCase)
    factoryOf(::ObserveLatestDataExportJobUseCase)
    factoryOf(::RefreshLatestDataExportJobUseCase)
    factoryOf(::RequestDataExportUseCase)
    factoryOf(::DownloadDataExportArchiveUseCase)
    factoryOf(::ObserveIncomingFriendRequestsUseCase)
    factoryOf(::LoadMoreIncomingFriendRequestsUseCase)
    factoryOf(::ObserveFriendsUseCase)
    factoryOf(::LoadMoreFriendsUseCase)
    factoryOf(::SearchFriendsUseCase)
    factoryOf(::SendFriendRequestUseCase)
    factoryOf(::ObserveUserRelationshipUseCase)
    factoryOf(::RemoveFriendUseCase)
    factoryOf(::BlockUserUseCase)
    factoryOf(::LoadBlockedUsersPageUseCase)
    factoryOf(::SetBlockedUserUseCase)
    factoryOf(::ReportUserUseCase)
    factoryOf(::RespondToFriendRequestUseCase)
    factoryOf(::ObserveGroupsUseCase)
    factoryOf(::SearchGroupsUseCase)
    factoryOf(::LoadMoreGroupsUseCase)
    factoryOf(::CreateGroupUseCase)
    factoryOf(::RenameGroupUseCase)
    factoryOf(::AddGroupMembersUseCase)
    factoryOf(::RemoveGroupMemberUseCase)
    factoryOf(::UpdateGroupMemberRoleUseCase)
    factoryOf(::UpdateGroupPhotoUseCase)
    factoryOf(::RemoveGroupPhotoUseCase)
    factoryOf(::LeaveGroupUseCase)
    factoryOf(::GetGroupLeaveStatusUseCase)
    factoryOf(::ObserveConversationsUseCase)
    factoryOf(::LoadMoreConversationsUseCase)
    factoryOf(::SearchConversationsUseCase)
    factoryOf(::ObserveArchivedUnreadCountUseCase)
    factoryOf(::CreateDirectConversationUseCase)
    factoryOf(::ObserveOnlineUsersUseCase)
    factoryOf(::ObserveUserPresenceUseCase)
    factoryOf(::ObservePresenceVisibilityUseCase)
    factoryOf(::RefreshPresenceVisibilityUseCase)
    factoryOf(::SetPresenceVisibilityUseCase)
    factoryOf(::ObserveConnectivityUseCase)
    factoryOf(::SetAppInForegroundUseCase)

    factoryOf(::ObserveConversationUseCase)
    factoryOf(::MarkConversationReadUseCase)
    factoryOf(::ObserveMessagesUseCase)
    factoryOf(::LoadOlderMessagesUseCase)
    factoryOf(::ExportLocalMlsTranscriptUseCase)
    factoryOf(::ObserveConversationMediaUseCase)
    factoryOf(::SendMessageUseCase)
    factoryOf(::RetryMessageUseCase)
    factoryOf(::DiscardMessageUseCase)
    factoryOf(::EditMessageUseCase)
    factoryOf(::DeleteMessageForEveryoneUseCase)
    factoryOf(::DeleteMessagesForMeUseCase)
    factoryOf(::SetMessageReactionUseCase)
    factoryOf(::ObserveRecentReactionsUseCase)
    factoryOf(::SetMessageStarUseCase)
    factoryOf(::UnfurlLinkUseCase)
    factoryOf(::VoteOnPollUseCase)
    factoryOf(::LoadStarredMessagesUseCase)
    factoryOf(::SearchMessagesUseCase)
    factoryOf(::IsSealedConversationUseCase)
    factoryOf(::ForwardMessageUseCase)
    factoryOf(::DeleteConversationUseCase)
    factoryOf(::SetConversationPinnedUseCase)
    factoryOf(::SetConversationArchivedUseCase)
    factoryOf(::ObserveTypingUsersUseCase)
    factoryOf(::SetTypingUseCase)
    factoryOf(::ReadComposerDraftUseCase)
    factoryOf(::SaveComposerDraftUseCase)
    factoryOf(::ClearComposerDraftUseCase)
    // Spelled out: `factoryOf` resolves every constructor parameter, which would try to look up
    // the CoroutineDispatcher that has a default in common code.
    factory { DecryptMessageUseCase(crypto = get(), repository = get()) }
    factoryOf(::DeviceTrustUseCase)
    factoryOf(::ConversationSecurityUseCase)
    factoryOf(::BackupKeysUseCase)
    factoryOf(::RestoreKeysUseCase)
    factoryOf(::KeyBackupStatusUseCase)
    factoryOf(::DeleteKeyBackupUseCase)
    factoryOf(::DeviceLinkUseCase)
    factoryOf(::VerifySafetyNumberUseCase)

    factoryOf(::DownloadMediaUseCase)
    factoryOf(::GetPlayableUrlUseCase)
    factoryOf(::LoadImageBytesUseCase)
    factoryOf(::GetOpenableFileUseCase)
    factoryOf(::ObserveStoredMediaUseCase)
    factoryOf(::DeleteStoredMediaUseCase)
    factoryOf(::DeleteAllStoredMediaUseCase)
    factoryOf(::SaveMediaToDeviceUseCase)
    factoryOf(::StartVoiceRecordingUseCase)
    factoryOf(::SendVoiceRecordingUseCase)
    factoryOf(::CancelVoiceRecordingUseCase)
    factoryOf(::PreviewVideoUseCase)
    factoryOf(::CompressVideoUseCase)
    factoryOf(::GetCurrentLocationUseCase)
    factoryOf(::DescribeLocationUseCase)
    factoryOf(::SearchPlacesUseCase)

    factoryOf(::ObserveStickerPacksUseCase)
    factoryOf(::CreateStickerPackUseCase)
    factoryOf(::DeleteStickerPackUseCase)
    factoryOf(::ImportStickerFilesUseCase)
    factoryOf(::LoadStickerPhotoUseCase)
    factoryOf(::SaveStickerUseCase)
    factoryOf(::RemoveStickerUseCase)
    factoryOf(::RemoveStickerBackgroundUseCase)
    factoryOf(::RenameStickerPackUseCase)
    factoryOf(::ObserveRecentStickersUseCase)
    factoryOf(::RecordStickerUseUseCase)
    factoryOf(::ObserveStickerBackupStatusUseCase)
    factoryOf(::RequestStickerBackupUseCase)

    factoryOf(::ObserveNotificationPreferencesUseCase)
    factoryOf(::UpdateNotificationPreferencesUseCase)
    factoryOf(::SetConversationMutedUseCase)
    factoryOf(::ObserveInAppNotificationsUseCase)
    factoryOf(::SetActiveConversationUseCase)
    factoryOf(::ObservePushPermissionUseCase)
    factoryOf(::ObservePushChannelUseCase)
    factoryOf(::SyncPushRegistrationUseCase)
    factoryOf(::RemovePushRegistrationUseCase)

    factoryOf(::ObserveThemePreferenceUseCase)
    factoryOf(::SetThemePreferenceUseCase)

    factoryOf(::RunRetentionJobUseCase)
    factoryOf(::ObserveRetentionRunsUseCase)
}
