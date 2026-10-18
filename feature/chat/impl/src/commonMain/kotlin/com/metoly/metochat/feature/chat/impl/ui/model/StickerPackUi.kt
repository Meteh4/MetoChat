@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerPackItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Immutable
@Serializable
internal data class StickerPackUi(
    val id: String,
    val name: String,
    val stickers: ImmutableList<StickerPackItemUi>,
)

@Immutable
@Serializable
internal data class StickerPackItemUi(
    val id: String,
    val packId: String,
    val name: String,
    val uri: String,
    val mimeType: String,
    val sizeBytes: Long,
    val position: Int,
) {
    fun toLocalFile(): LocalFile = LocalFile(uri = uri, name = name, sizeBytes = sizeBytes, mimeType = mimeType)
}

internal fun StickerPack.toUi(): StickerPackUi = StickerPackUi(
    id = id,
    name = name,
    stickers = stickers.map(StickerPackItem::toUi).toImmutableList(),
)

private fun StickerPackItem.toUi(): StickerPackItemUi = StickerPackItemUi(
    id = id,
    packId = packId,
    name = name,
    uri = uri,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    position = position,
)
