@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_plaintext_notice
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Says of a direct chat what the lock in the top bar says of an encrypted one — from the other side
 * (ADR 0048 §2.2).
 *
 * New chats are end-to-end encrypted and older ones are not, and the two look identical; a user who
 * has learned to read the lock would otherwise have no way of knowing that a particular
 * conversation is still readable by the server. It sits above the composer rather than in a dialog:
 * a fact about the chat, not an interruption, and it is not dismissible — the chat really is
 * readable, and hiding that would be the dishonest choice.
 */
@Composable
internal fun PlaintextNotice(modifier: Modifier = Modifier) {
    MetoGlassSurface(
        modifier = modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xxs).navigationBarsPadding(),
        shape = MaterialTheme.shapes.large,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(MetoIcons.LockOpen),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(Res.string.chat_plaintext_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
