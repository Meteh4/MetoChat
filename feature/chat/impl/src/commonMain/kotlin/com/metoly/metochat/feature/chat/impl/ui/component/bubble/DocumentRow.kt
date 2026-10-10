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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_document_open
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val IconBoxSize = 44.dp
private val ProgressStroke = 2.dp
private const val ICON_BOX_ALPHA = 0.15f

/**
 * A file: type icon, name and details ("PDF · 1.2 MB"). Tapping opens it in another app; while it
 * downloads for that ([isBusy]), or while an own file uploads ([uploadProgress]), the icon turns
 * into progress.
 */
@Composable
internal fun DocumentRow(
    document: MessageBodyUi.Document,
    isBusy: Boolean,
    uploadProgress: Float?,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = LocalContentColor.current
    Row(
        modifier = modifier
            .width(MediaBubbleWidth)
            .clickable(
                enabled = enabled && !isBusy,
                onClickLabel = stringResource(Res.string.chat_document_open),
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(IconBoxSize)
                .background(contentColor.copy(alpha = ICON_BOX_ALPHA), MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            when {
                uploadProgress != null -> CircularProgressIndicator(
                    progress = { uploadProgress },
                    color = contentColor,
                    strokeWidth = ProgressStroke,
                )
                isBusy -> CircularProgressIndicator(color = contentColor, strokeWidth = ProgressStroke)
                else -> Icon(painter = painterResource(MetoIcons.Description), contentDescription = null)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = document.fileName,
                style = MaterialTheme.typography.bodyMedium,
                // Keeps the extension visible: "Quarterly…report.pdf".
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (document.details.isNotEmpty()) {
                Text(
                    text = document.details,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                )
            }
        }
    }
}
