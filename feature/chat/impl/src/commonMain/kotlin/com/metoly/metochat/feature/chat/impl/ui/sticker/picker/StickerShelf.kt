@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_new
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_section_included
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_section_recent
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The strip of covers along the top of the picker: Recent, Included, the user's packs with
 * their first sticker as the cover, and the pack-creating disc at the end. Each cover is the
 * attachment panel's lit disc with a caption, so the sheet reads as a sibling of that panel.
 */
@Composable
internal fun StickerShelf(
    packs: ImmutableList<StickerPackUi>,
    selected: StickerSection,
    onSelect: (StickerSection) -> Unit,
    onCreatePack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(selected, packs.size) {
        // Keep the open section's cover in view, also when a new pack is appended and opened.
        val index = shelfIndexOf(selected, packs) ?: return@LaunchedEffect
        if (!listState.isItemFullyVisible(index)) listState.animateScrollToItem(index)
    }
    LazyRow(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = MetoSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        item(key = StickerSection.Recent.key) {
            MetoLabeledIconButton(
                icon = MetoIcons.History,
                label = stringResource(Res.string.chat_sticker_section_recent),
                tint = MetoAttachmentColors.Audio,
                onClick = { onSelect(StickerSection.Recent) },
                modifier = Modifier.width(ShelfItemWidth),
                selected = selected == StickerSection.Recent,
            )
        }
        item(key = StickerSection.Included.key) {
            MetoLabeledIconButton(
                icon = MetoIcons.Mood,
                label = stringResource(Res.string.chat_sticker_section_included),
                tint = MetoAttachmentColors.Sticker,
                onClick = { onSelect(StickerSection.Included) },
                modifier = Modifier.width(ShelfItemWidth),
                selected = selected == StickerSection.Included,
            )
        }
        items(packs, key = { it.id }) { pack ->
            PackCover(
                pack = pack,
                isSelected = (selected as? StickerSection.Pack)?.packId == pack.id,
                onClick = { onSelect(StickerSection.Pack(pack.id)) },
                modifier = Modifier.width(ShelfItemWidth),
            )
        }
        item(key = NEW_PACK_KEY) {
            MetoLabeledIconButton(
                icon = MetoIcons.Add,
                label = stringResource(Res.string.chat_sticker_pack_new),
                tint = MaterialTheme.colorScheme.primary,
                onClick = onCreatePack,
                modifier = Modifier.width(ShelfItemWidth),
            )
        }
    }
}

/**
 * A pack on the shelf: its first sticker in the disc (an empty pack shows the collection
 * glyph), ringed in the pack colour while open, captioned with its name. Pressing shrinks the
 * disc as the lit discs do; there is no Material ripple anywhere on the sheet.
 */
@Composable
private fun PackCover(pack: StickerPackUi, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    val source = remember { MutableInteractionSource() }
    val isPressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "stickerPackCoverPress",
    )
    val tint = MetoAttachmentColors.Gallery
    val ringColor by animateColorAsState(
        targetValue = if (isSelected) tint.copy(alpha = SELECTED_RING_ALPHA) else MetoBorder.color,
        animationSpec = motion.fastEffectsSpec(),
        label = "stickerPackCoverRing",
    )
    val fill by animateColorAsState(
        targetValue = if (isSelected) tint.copy(alpha = SELECTED_FILL_ALPHA) else Color.Transparent,
        animationSpec = motion.fastEffectsSpec(),
        label = "stickerPackCoverFill",
    )
    Column(
        modifier = modifier
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(vertical = MetoSpacing.xs)
            .semantics { selected = isSelected },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Box(
            modifier = Modifier
                .size(MetoSpacing.touchTarget)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(CircleShape)
                .background(fill)
                .border(width = MetoBorder.width, color = ringColor, shape = CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            CoverImage(uri = pack.stickers.firstOrNull()?.uri, tint = tint)
        }
        Text(
            text = pack.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (isSelected) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CoverImage(uri: String?, tint: Color) {
    if (uri == null) {
        Icon(painter = painterResource(MetoIcons.Collections), contentDescription = null, tint = tint)
    } else {
        AsyncImage(
            model = uri,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(CoverInset),
        )
    }
}

private fun shelfIndexOf(section: StickerSection, packs: List<StickerPackUi>): Int? = when (section) {
    StickerSection.Recent -> 0
    StickerSection.Included -> 1
    is StickerSection.Pack -> packs.indexOfFirst { it.id == section.packId }.takeIf { it >= 0 }?.plus(FIXED_ITEMS)
}

private fun LazyListState.isItemFullyVisible(index: Int): Boolean = layoutInfo.visibleItemsInfo.any { info ->
    info.index == index && info.offset >= 0 && info.offset + info.size <= layoutInfo.viewportEndOffset
}

private const val NEW_PACK_KEY = "new-pack"

/** Recent and Included sit before the packs in the strip. */
private const val FIXED_ITEMS = 2

/** Wide enough for a short pack name under the 48dp disc; names longer than that are cut. */
private val ShelfItemWidth = 72.dp

/** The cover sticker keeps clear of the ring, as the icons in the lit discs do. */
private val CoverInset = 6.dp

private const val PRESSED_SCALE = 0.9f
private const val SELECTED_RING_ALPHA = 0.7f
private const val SELECTED_FILL_ALPHA = 0.12f
