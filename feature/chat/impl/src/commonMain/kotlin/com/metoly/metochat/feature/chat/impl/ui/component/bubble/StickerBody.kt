package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_uploaded
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledStickers
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StickerSize = 140.dp

/** A sticker: its image without a bubble, then time and state below it. [overlay] shows the upload progress. */
@Composable
internal fun StickerBody(
    message: MessageItemUi,
    sticker: StickerUi,
    contentColor: Color,
    overlay: (@Composable () -> Unit)?,
) {
    Column(modifier = Modifier.padding(horizontal = MetoSpacing.xs)) {
        Box(modifier = Modifier.size(StickerSize), contentAlignment = Alignment.Center) {
            when (sticker) {
                is StickerUi.Uploaded -> AsyncImage(
                    model = sticker.image.source,
                    contentDescription = stringResource(Res.string.chat_sticker_uploaded),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                is StickerUi.Bundled -> BundledStickerImage(sticker.id)
            }
            overlay?.invoke()
        }
        MessageMeta(
            time = message.time,
            status = message.status,
            isEdited = false,
            color = contentColor,
            modifier = Modifier.align(Alignment.End),
            isStarred = message.isStarred,
        )
    }
}

@Composable
private fun BundledStickerImage(id: String) {
    val sticker = BundledStickers.find(id)
    if (sticker == null) {
        Text(
            text = stringResource(Res.string.chat_message_unsupported),
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
        )
    } else {
        Image(
            painter = painterResource(sticker.drawable),
            contentDescription = stringResource(sticker.label),
            modifier = Modifier.fillMaxSize(),
        )
    }
}
