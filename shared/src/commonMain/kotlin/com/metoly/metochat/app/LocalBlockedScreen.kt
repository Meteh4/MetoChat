@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.data.local.BlockedReason
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.shared.generated.resources.Res
import com.metoly.metochat.shared.generated.resources.local_blocked_erase_unfinished
import com.metoly.metochat.shared.generated.resources.local_blocked_incompatible
import com.metoly.metochat.shared.generated.resources.local_blocked_retry
import com.metoly.metochat.shared.generated.resources.local_blocked_title
import com.metoly.metochat.shared.generated.resources.local_blocked_unreadable
import org.jetbrains.compose.resources.stringResource

/**
 * The app's only non-dismissible screen (P01-037).
 *
 * It is full screen rather than a dialog because of what it reports: while the local store's state is unknown the app must not be usable, and a dismissible dialog would
 * let a person into a database whose contents nobody has verified. It offers **retry** and never "delete everything" — deleting to get past a screen is the behaviour
 * P01-036 removed from the code, and a button must not put it back.
 */
@Composable
internal fun LocalBlockedScreen(
    reason: BlockedReason,
    retrying: Boolean,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.local_blocked_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            text = when (reason) {
                is BlockedReason.SchemaIncompatible ->
                    stringResource(Res.string.local_blocked_incompatible, reason.storedVersion, reason.supportedVersion)
                is BlockedReason.StorageUnreadable -> stringResource(Res.string.local_blocked_unreadable)
                is BlockedReason.EraseUnfinished -> stringResource(Res.string.local_blocked_erase_unfinished)
            },
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
        )
        // Only an unfinished erase is retryable from here: an incompatible or unreadable file is not something this build can fix by trying again.
        if (reason is BlockedReason.EraseUnfinished) {
            MetoPrimaryButton(
                text = stringResource(Res.string.local_blocked_retry),
                enabled = !retrying,
                onClick = onRetry,
            )
        }
    }
}
