@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_bolt
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_cloud
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_heart
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_moon
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_star
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_sun
import com.metoly.metochat.feature.chat.impl.resources.sticker_bolt
import com.metoly.metochat.feature.chat.impl.resources.sticker_cloud
import com.metoly.metochat.feature.chat.impl.resources.sticker_heart
import com.metoly.metochat.feature.chat.impl.resources.sticker_moon
import com.metoly.metochat.feature.chat.impl.resources.sticker_star
import com.metoly.metochat.feature.chat.impl.resources.sticker_sun
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

/** A sticker shipped with the app. [id] is what a bundled sticker message carries in its body. */
internal data class BundledSticker(
    val id: String,
    val drawable: DrawableResource,
    val label: StringResource,
)

/** The bundled sticker pack. Ids are part of the message format: never rename one. */
internal object BundledStickers {
    val all: ImmutableList<BundledSticker> = persistentListOf(
        BundledSticker("heart", Res.drawable.sticker_heart, Res.string.chat_sticker_heart),
        BundledSticker("star", Res.drawable.sticker_star, Res.string.chat_sticker_star),
        BundledSticker("sun", Res.drawable.sticker_sun, Res.string.chat_sticker_sun),
        BundledSticker("cloud", Res.drawable.sticker_cloud, Res.string.chat_sticker_cloud),
        BundledSticker("moon", Res.drawable.sticker_moon, Res.string.chat_sticker_moon),
        BundledSticker("bolt", Res.drawable.sticker_bolt, Res.string.chat_sticker_bolt),
    )

    private val byId: Map<String, BundledSticker> = all.associateBy(BundledSticker::id)

    /** The sticker with [id], `null` for an id this version does not ship (sent by a newer app). */
    fun find(id: String): BundledSticker? = byId[id]
}
