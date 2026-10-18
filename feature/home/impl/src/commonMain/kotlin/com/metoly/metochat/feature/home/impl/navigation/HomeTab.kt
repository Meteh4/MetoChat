@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.navigation

import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.conversations.api.ConversationsRoute
import com.metoly.metochat.feature.groups.api.GroupsRoute
import com.metoly.metochat.feature.home.impl.resources.Res
import com.metoly.metochat.feature.home.impl.resources.home_tab_chats
import com.metoly.metochat.feature.home.impl.resources.home_tab_groups
import com.metoly.metochat.feature.home.impl.resources.home_tab_profile
import com.metoly.metochat.feature.profile.api.ProfileRoute
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

/**
 * Tabs of Home, in bottom bar order. The order also drives the slide direction.
 *
 * @property route root destination rendered inside the tab.
 */
internal enum class HomeTab(
    val route: NavKey,
    val icon: DrawableResource,
    val label: StringResource,
) {
    Chats(ConversationsRoute, MetoIcons.ChatBubble, Res.string.home_tab_chats),
    Groups(GroupsRoute, MetoIcons.Groups, Res.string.home_tab_groups),
    Profile(ProfileRoute, MetoIcons.AccountCircle, Res.string.home_tab_profile),
    ;

    companion object {
        /** First tab shown; system back from any other tab returns here. */
        val Start: HomeTab = Chats
    }
}
