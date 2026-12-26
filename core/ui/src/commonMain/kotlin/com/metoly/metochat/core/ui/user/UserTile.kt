@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.user

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.avatar.MetoAvatar

/**
 * A person as one tile of a list (R-COMP-47). It uses the app's settings tile with the avatar
 * where the lit icon disc would be, so friends to pick, members of a group, and found users read
 * as the same list as the settings around them. The [title] is the name the app shows for people
 * (the display name, else the handle) and [supportingText] the quieter second line (the handle,
 * say).
 *
 * A tile with an [onClick] is a button. One that is a choice ([selected] not `null`) is a radio
 * button or a checkbox by [role], and the chosen one is lit faintly; put the matching control in
 * [trailing] with no click of its own so the tile answers the tap.
 *
 * @param isOnline Shows the presence dot on the avatar; `null` hides it.
 * @param avatarSource Where the avatar comes from when it is not a plain URL (a local file).
 */
@Composable
public fun UserTile(
    title: String,
    avatarUrl: String?,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    isOnline: Boolean? = null,
    avatarSource: MediaSource? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
    role: Role = Role.Button,
    trailing: (@Composable () -> Unit)? = null,
    userId: String? = null,
) {
    MetoSettingTile(
        title = title,
        modifier = modifier,
        onClick = onClick,
        supportingText = supportingText,
        enabled = enabled,
        trailing = trailing,
        leading = {
            MetoAvatar(
                imageUrl = avatarUrl,
                contentDescription = null,
                size = MetoSpacing.touchTarget,
                isOnline = isOnline,
                imageSource = avatarSource,
                userId = userId,
            )
        },
        selected = selected,
        role = role,
    )
}

/** The shimmering stand-in for a [UserTile] while the people load: the same tile, nobody in it yet. */
@Composable
public fun UserTilePlaceholder(modifier: Modifier = Modifier) {
    MetoGlassSurface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        UserListItemPlaceholder(modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xs))
    }
}
