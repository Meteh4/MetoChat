@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar

/**
 * A user row: avatar (with optional online dot), nickname and full name, plus optional trailing
 * actions. Callers provide the container (background, shape, click handling).
 *
 * @param nickname shown as the title, e.g. "@jane".
 * @param fullName optional second line.
 * @param isOnline `null` hides the status dot.
 * @param supportingContent replaces the [fullName] line, e.g. with a message preview.
 */
@Composable
public fun UserListItem(
    nickname: String,
    fullName: String?,
    avatarUrl: String?,
    modifier: Modifier = Modifier,
    isOnline: Boolean? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    avatar: (@Composable () -> Unit)? = null,
    userId: String? = null,
) {
    Row(
        modifier = modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (avatar != null) {
            avatar()
        } else {
            MetoAvatar(imageUrl = avatarUrl, contentDescription = null, isOnline = isOnline, userId = userId)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = nickname,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (supportingContent != null) {
                supportingContent()
            } else if (fullName != null) {
                Text(
                    text = fullName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent?.invoke(this)
    }
}
