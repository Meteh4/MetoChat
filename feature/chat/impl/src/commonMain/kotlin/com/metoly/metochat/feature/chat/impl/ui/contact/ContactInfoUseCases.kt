@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.friend.usecase.BlockUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveUserRelationshipUseCase
import com.metoly.metochat.core.domain.friend.usecase.RemoveFriendUseCase
import com.metoly.metochat.core.domain.friend.usecase.ReportUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.group.usecase.ObserveGroupsUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveConversationMediaUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObservePresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveUserPresenceUseCase
import com.metoly.metochat.core.domain.user.usecase.GetUserProfileUseCase

/** What the contact info screen needs, grouped to keep the view model's constructor readable. */
internal class ContactInfoUseCases(
    val getUserProfile: GetUserProfileUseCase,
    val observeConversation: ObserveConversationUseCase,
    val observeConversations: ObserveConversationsUseCase,
    val observeOnlineUsers: ObserveOnlineUsersUseCase,
    val observeUserPresence: ObserveUserPresenceUseCase,
    val observePresenceVisibility: ObservePresenceVisibilityUseCase,
    val observeRelationship: ObserveUserRelationshipUseCase,
    val sendFriendRequest: SendFriendRequestUseCase,
    val respondToFriendRequest: RespondToFriendRequestUseCase,
    val removeFriend: RemoveFriendUseCase,
    val blockUser: BlockUserUseCase,
    val reportUser: ReportUserUseCase,
    val observeConversationMedia: ObserveConversationMediaUseCase,
    val observeGroups: ObserveGroupsUseCase,
    val setConversationMuted: SetConversationMutedUseCase,
    val deleteConversation: DeleteConversationUseCase,
    val createDirectConversation: CreateDirectConversationUseCase,
)
