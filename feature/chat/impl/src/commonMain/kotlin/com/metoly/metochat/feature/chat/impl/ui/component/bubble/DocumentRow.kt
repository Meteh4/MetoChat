@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_document_open
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val IconBoxSize = MetoSpacing.touchTarget
private val DocumentIconSize = MetoSpacing.lg
private val ProgressSize = MetoSpacing.lg
private val ProgressStroke = MetoSpacing.xxs
private const val PROGRESS_TRACK_ALPHA = 0.18f

/**
 * A compact file card with a type icon, filename, metadata and an open affordance. The existing
 * [onOpen] path remains responsible for opening the document; busy and upload states stay in place.
 */
@Composable
internal fun DocumentRow(
    document: MessageBodyUi.Document,
    isBusy: Boolean,
    uploadProgress: Float?,
    enabled: Boolean,
    onOpen: () -> Unit,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = LocalContentColor.current
    Row(
        modifier = modifier
            .width(MediaBubbleWidth)
            .mediaContentOutline(shape)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .clickable(
                enabled = enabled && !isBusy,
                onClickLabel = stringResource(Res.string.chat_document_open),
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(IconBoxSize)
                .clip(MaterialTheme.shapes.medium)
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Description),
                contentDescription = null,
                tint = colors.onPrimaryContainer,
                modifier = Modifier.size(DocumentIconSize),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(
                text = document.fileName,
                style = MaterialTheme.typography.titleSmall,
                // Keeps the extension visible: "Quarterly…report.pdf".
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (document.details.isNotEmpty()) {
                Text(
                    text = document.details,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(modifier = Modifier.size(IconBoxSize), contentAlignment = Alignment.Center) {
            when {
                uploadProgress != null -> CircularProgressIndicator(
                    progress = { uploadProgress },
                    color = colors.primary,
                    trackColor = colors.primary.copy(alpha = PROGRESS_TRACK_ALPHA),
                    strokeWidth = ProgressStroke,
                    modifier = Modifier.size(ProgressSize),
                )

                isBusy -> CircularProgressIndicator(
                    color = colors.primary,
                    trackColor = colors.primary.copy(alpha = PROGRESS_TRACK_ALPHA),
                    strokeWidth = ProgressStroke,
                    modifier = Modifier.size(ProgressSize),
                )

                else -> Icon(
                    painter = painterResource(MetoIcons.OpenInNew),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(MetoSpacing.md),
                )
            }
        }
    }
}
