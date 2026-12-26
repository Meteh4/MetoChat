@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_blocked_bar_action
import com.metoly.metochat.feature.chat.impl.resources.chat_blocked_bar_text
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Stands where the composer would while the signed-in user has blocked the peer (ADR 0029): the
 * same glass bar, saying so, with the one thing to do about it. Nothing can be typed or sent
 * until the block is lifted (the server refuses it anyway).
 */
@Composable
internal fun BlockedPeerBar(peerName: String, onUnblock: () -> Unit, modifier: Modifier = Modifier) {
    MetoGlassSurface(
        modifier = modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm).navigationBarsPadding(),
        shape = MaterialTheme.shapes.extraLarge,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = BarHeight)
                .padding(start = MetoSpacing.lg, end = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Block),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Text(
                text = stringResource(Res.string.chat_blocked_bar_text, peerName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUnblock) { Text(stringResource(Res.string.chat_blocked_bar_action)) }
        }
    }
}

private val BarHeight = 56.dp
