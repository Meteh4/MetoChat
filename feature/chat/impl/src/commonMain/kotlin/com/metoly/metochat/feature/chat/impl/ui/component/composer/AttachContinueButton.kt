package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_continue
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource

/**
 * The round primary button in the attachment panel's corner once photos are picked from the
 * recent strip: it opens the media editor on them, with how many are picked as a badge.
 */
@Composable
internal fun AttachContinueButton(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = count > 0,
        enter = scaleIn(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = scaleOut(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
        modifier = modifier,
    ) {
        Box {
            MetoGlassFab(
                onClick = onClick,
                shape = CircleShape,
                size = ButtonSize,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(
                    painter = painterResource(MetoIcons.ArrowForward),
                    contentDescription = pluralStringResource(Res.plurals.chat_attach_continue, count, count),
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = BadgeSize, minHeight = BadgeSize)
                        .padding(horizontal = MetoSpacing.xs),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = count.toString(), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private val ButtonSize = 56.dp
private val BadgeSize = 22.dp
