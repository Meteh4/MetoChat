@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_my_code
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_scan_code
import org.jetbrains.compose.resources.stringResource

/**
 * The two ways to share a handle without typing it: show **my** code, or read somebody else's.
 * Scan is hidden where the platform has no camera scanner (Desktop, missing Play services), so the
 * row never offers an action that cannot work (R-PERM-5).
 */
@Composable
internal fun InviteActionsRow(
    canScan: Boolean,
    onMyCodeClick: () -> Unit,
    onScanClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxl, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Top,
    ) {
        MetoLabeledIconButton(
            icon = MetoIcons.QrCode,
            label = stringResource(Res.string.add_friend_action_my_code),
            tint = MaterialTheme.colorScheme.primary,
            onClick = onMyCodeClick,
        )
        val motion = MaterialTheme.motionScheme
        AnimatedVisibility(
            visible = canScan,
            enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
            exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
        ) {
            MetoLabeledIconButton(
                icon = MetoIcons.QrCodeScanner,
                label = stringResource(Res.string.add_friend_action_scan_code),
                tint = MetoAttachmentColors.Camera,
                onClick = onScanClick,
            )
        }
    }
}
