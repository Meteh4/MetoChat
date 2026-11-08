@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_message_add_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_message_add_to_pack
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_message_included
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_message_no_packs
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_message_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_new
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_sticker_count
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_uploaded
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSheetHeader
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.picker.PackNameDialog
import com.metoly.metochat.feature.chat.impl.ui.sticker.picker.PackNameRequest
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A tapped sticker message: the sticker large, playing if it is animated, and the user's packs
 * as tiles to keep it in — the way a professional messenger lets a received sticker be saved.
 * The app's own stickers only say where they already live.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StickerMessageSheet(
    sticker: StickerUi,
    asset: StickerAssetUi?,
    packs: ImmutableList<StickerPackUi>,
    onAddToPack: (packId: String) -> Unit,
    onCreatePack: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var isNamingPack by remember { mutableStateOf(false) }
    val canKeep = sticker is StickerUi.Uploaded
    MetoGlassModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ChatSheetHeader(
                title = stringResource(Res.string.chat_sticker_message_title),
                subtitle = stringResource(
                    when {
                        !canKeep -> Res.string.chat_sticker_message_included
                        packs.isEmpty() -> Res.string.chat_sticker_message_no_packs
                        else -> Res.string.chat_sticker_message_add_hint
                    },
                ),
            )
            Box(
                modifier = Modifier.align(Alignment.CenterHorizontally).size(PreviewSize).padding(MetoSpacing.sm),
                contentAlignment = Alignment.Center,
            ) {
                StickerPreview(sticker = sticker, asset = asset)
            }
            if (canKeep) PackChoices(packs = packs, onAddToPack = onAddToPack, onNewPack = { isNamingPack = true })
            Spacer(modifier = Modifier.height(MetoSpacing.lg))
        }
    }
    if (isNamingPack) {
        PackNameDialog(
            request = PackNameRequest.Create,
            onDismiss = { isNamingPack = false },
            onConfirm = { name ->
                isNamingPack = false
                onCreatePack(name)
            },
        )
    }
}

/** The packs the sticker can be kept in, each a tile, and a tile that starts a new one. */
@Composable
private fun PackChoices(
    packs: ImmutableList<StickerPackUi>,
    onAddToPack: (packId: String) -> Unit,
    onNewPack: () -> Unit,
) {
    MetoSectionCaption(title = stringResource(Res.string.chat_sticker_message_add_to_pack))
    packs.forEach { pack ->
        MetoSettingTile(
            title = pack.name,
            onClick = { onAddToPack(pack.id) },
            icon = MetoIcons.Collections,
            tint = MetoAttachmentColors.Gallery,
            supportingText = pluralStringResource(
                Res.plurals.chat_sticker_pack_sticker_count,
                pack.stickers.size,
                pack.stickers.size,
            ),
        )
    }
    MetoSettingTile(title = stringResource(Res.string.chat_sticker_pack_new), onClick = onNewPack, icon = MetoIcons.Add)
}

/** The sticker from the loaded bytes when the bubble has them (so a GIF plays), else as a still. */
@Composable
private fun StickerPreview(sticker: StickerUi, asset: StickerAssetUi?) {
    when (sticker) {
        is StickerUi.Bundled -> {
            val bundled = BundledStickers.find(sticker.id)
            if (bundled == null) {
                Text(stringResource(Res.string.chat_message_unsupported), style = MaterialTheme.typography.bodyMedium)
            } else {
                Image(
                    painter = painterResource(bundled.drawable),
                    contentDescription = stringResource(bundled.label),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        is StickerUi.Uploaded -> {
            val description = stringResource(Res.string.chat_sticker_uploaded)
            val bytes = asset?.mediaBytes?.takeIf { asset.source == sticker.image.source }
            val still: @Composable () -> Unit = {
                AsyncImage(
                    model = sticker.image.source,
                    contentDescription = description,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (bytes == null) {
                still()
            } else {
                AnimatedStickerImage(
                    source = sticker.image.source,
                    mediaBytes = bytes,
                    isScrolling = { false },
                    contentDescription = description,
                    modifier = Modifier.fillMaxSize(),
                    onDecodeFailed = {},
                    fallback = { still() },
                )
            }
        }
    }
}

/** Larger than the bubble's sticker, so the cutout and any animation can be judged. */
private val PreviewSize = 200.dp
