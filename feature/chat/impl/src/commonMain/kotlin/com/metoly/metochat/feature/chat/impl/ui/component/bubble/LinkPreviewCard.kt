@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_link_open_action
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PRESSED_CARD_SCALE = 0.985f
private const val DESCRIPTION_MAX_LINES_WITH_HERO = 2
private const val DESCRIPTION_MAX_LINES_COMPACT = 3
private const val LANDSCAPE_HERO_ASPECT_THRESHOLD = 1.25f
private const val MIN_INTRINSIC_IMAGE_PX = 48f
private const val MAX_LAYOUT_CACHE_ENTRIES = 256
private val AccentStripeWidth = MetoSpacing.xxs
private val HeaderGlyphSize = MetoSpacing.md

/**
 * Adaptive image slot layout selected from server-verified or decoded intrinsic dimensions:
 * - [HeroBanner]: full-width `140.dp` banner for landscape media (`aspectRatio >= 1.25f`, e.g.
 *   16:9 YouTube HD, 1.91:1 Open Graph social cards, 2:1 article banners).
 * - [CompactThumbnail]: crisp side-by-side `60.dp` rounded square thumbnail for `1:1` or portrait
 *   art (`aspectRatio < 1.25f`, e.g. Spotify album art, GitHub avatars, portrait clips).
 * - [Hidden]: omitted cleanly when absent, failed, or smaller than `48×48` px.
 */
internal enum class LinkPreviewImageLayout {
    Hidden,
    HeroBanner,
    CompactThumbnail,
}

/**
 * Session-wide cache of resolved [LinkPreviewImageLayout]s keyed by `imageUrl` so even legacy
 * messages without stored `imageWidth`/`imageHeight` preserve their exact Frame-0 height across
 * `LazyColumn` virtualization without layout shifts or entrance animation replays (R-MOT-3).
 */
private object PreviewImageLayoutCache {
    private val entries = LinkedHashMap<String, LinkPreviewImageLayout>(64)

    fun get(url: String): LinkPreviewImageLayout? = entries[url]

    fun put(url: String, layout: LinkPreviewImageLayout) {
        if (entries[url] == layout) return
        if (entries.size >= MAX_LAYOUT_CACHE_ENTRIES && url !in entries) {
            entries.keys.firstOrNull()?.let(entries::remove)
        }
        entries[url] = layout
    }
}

/**
 * Rich adaptive bubble card for a server-unfurled Open Graph / oEmbed preview (ADR 0045).
 *
 * Performance & motion guarantees (`R-MOT-3`, `R-MOT-4`, `R-PERF-8`):
 * - **Zero scroll animation replay:** never uses internal `AnimatedVisibility` or Coil crossfade;
 *   resolves exact [LinkPreviewImageLayout] synchronously on Frame 0 from server `imageWidth` /
 *   `imageHeight` (or [PreviewImageLayoutCache]), drawing cached bitmaps immediately in one pass.
 * - **Anti-spoofing domain eyebrow:** [LinkPreviewUi.domain] (derived from the actual verified URL
 *   host) is always drawn first without yielding space to [LinkPreviewUi.siteName].
 * - **Expressive tactile feedback:** shares one [MutableInteractionSource] driving both Material 3
 *   bounded ripple ([LocalIndication]) and spring press scale in `graphicsLayer` only.
 */
@Composable
internal fun LinkPreviewCard(
    preview: LinkPreviewUi,
    enabled: Boolean,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(MetoSpacing.lg),
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) PRESSED_CARD_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "linkCardScale",
    )
    val openLabel = stringResource(Res.string.chat_link_open_action)
    val (verifiedDomain, secondarySiteName) = remember(preview.domain, preview.siteName) {
        formatLinkPreviewHeader(preview.domain, preview.siteName)
    }

    val cleanImageUrl = preview.imageUrl?.takeIf { it.isNotBlank() }
    val initialLayout = initialPreviewImageLayout(
        imageUrl = cleanImageUrl,
        imageWidth = preview.imageWidth,
        imageHeight = preview.imageHeight,
    )
    var resolvedLayout by remember(cleanImageUrl, preview.imageWidth, preview.imageHeight) {
        mutableStateOf(initialLayout)
    }
    val showHeroBanner = cleanImageUrl != null && resolvedLayout == LinkPreviewImageLayout.HeroBanner

    Column(
        modifier = modifier
            .widthIn(max = MediaBubbleWidth)
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .mediaContentOutline(shape)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .defaultMinSize(minHeight = MetoSpacing.touchTarget)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                onClickLabel = openLabel,
                role = Role.Button,
                onClick = { onOpen(preview.url) },
            ),
    ) {
        if (cleanImageUrl != null && resolvedLayout == LinkPreviewImageLayout.HeroBanner) {
            PreviewThumbnailSlot(
                imageUrl = cleanImageUrl,
                hasServerDimensions = preview.imageWidth != null && preview.imageHeight != null,
                onResolvedLayout = { next ->
                    PreviewImageLayoutCache.put(cleanImageUrl, next)
                    if (resolvedLayout != next) resolvedLayout = next
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MetoSpacing.messageLinkPreviewImageHeight)
                    .background(colors.surfaceContainerHighest),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(AccentStripeWidth)
                    .fillMaxHeight()
                    .background(colors.primary),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
            ) {
                LinkDomainRow(domain = verifiedDomain, siteName = secondarySiteName)
                preview.title?.takeIf { it.isNotBlank() }?.let { title ->
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                preview.description?.takeIf { it.isNotBlank() }?.let { description ->
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = if (showHeroBanner) {
                            DESCRIPTION_MAX_LINES_WITH_HERO
                        } else {
                            DESCRIPTION_MAX_LINES_COMPACT
                        },
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (cleanImageUrl != null && resolvedLayout == LinkPreviewImageLayout.CompactThumbnail) {
                PreviewThumbnailSlot(
                    imageUrl = cleanImageUrl,
                    hasServerDimensions = preview.imageWidth != null && preview.imageHeight != null,
                    onResolvedLayout = { next ->
                        PreviewImageLayoutCache.put(cleanImageUrl, next)
                        if (resolvedLayout != next) resolvedLayout = next
                    },
                    modifier = Modifier
                        .padding(end = MetoSpacing.sm, top = MetoSpacing.sm, bottom = MetoSpacing.sm)
                        .size(MetoSpacing.messageLinkPreviewThumbnailSize)
                        .clip(MaterialTheme.shapes.medium)
                        .background(colors.surfaceContainerHighest),
                )
            }
        }
    }
}

@Composable
private fun PreviewThumbnailSlot(
    imageUrl: String,
    hasServerDimensions: Boolean,
    onResolvedLayout: (LinkPreviewImageLayout) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        AsyncImage(
            model = imageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { success ->
                if (!hasServerDimensions) {
                    val intrinsic = success.painter.intrinsicSize
                    if (intrinsic.isSpecified) {
                        onResolvedLayout(resolveLinkPreviewImageLayout(intrinsic.width, intrinsic.height))
                    }
                }
            },
            onError = {
                onResolvedLayout(LinkPreviewImageLayout.Hidden)
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun LinkDomainRow(
    domain: String,
    siteName: String?,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Icon(
            painter = painterResource(MetoIcons.Link),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(HeaderGlyphSize),
        )
        Text(
            text = domain,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (siteName != null) {
            Text(
                text = "· $siteName",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(modifier = Modifier.weight(1f))
        }
        Icon(
            painter = painterResource(MetoIcons.OpenInNew),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(HeaderGlyphSize),
        )
    }
}

internal fun initialPreviewImageLayout(
    imageUrl: String?,
    imageWidth: Int?,
    imageHeight: Int?,
): LinkPreviewImageLayout {
    if (imageUrl.isNullOrBlank()) return LinkPreviewImageLayout.Hidden
    PreviewImageLayoutCache.get(imageUrl)?.let { cached ->
        // Error overrides even server dimensions if the asset is unreachable.
        if (cached == LinkPreviewImageLayout.Hidden) return LinkPreviewImageLayout.Hidden
        if (imageWidth == null || imageHeight == null) return cached
    }
    if (imageWidth != null && imageHeight != null && imageWidth > 0 && imageHeight > 0) {
        return resolveLinkPreviewImageLayout(imageWidth.toFloat(), imageHeight.toFloat())
    }
    return LinkPreviewImageLayout.HeroBanner
}

/**
 * Pure aspect-ratio classifier for adaptive link preview thumbnails (R-COMP-39):
 * drops sub-48px tracking pixels, keeps `1:1` / portrait art in a crisp `60.dp` thumbnail, and
 * promotes landscape banners (`>= 1.25:1`) to full-bleed hero banners.
 */
internal fun resolveLinkPreviewImageLayout(
    widthPx: Float,
    heightPx: Float,
): LinkPreviewImageLayout {
    if (widthPx <= 0f || heightPx <= 0f) return LinkPreviewImageLayout.Hidden
    if (widthPx < MIN_INTRINSIC_IMAGE_PX && heightPx < MIN_INTRINSIC_IMAGE_PX) {
        return LinkPreviewImageLayout.Hidden
    }
    return if (widthPx / heightPx >= LANDSCAPE_HERO_ASPECT_THRESHOLD) {
        LinkPreviewImageLayout.HeroBanner
    } else {
        LinkPreviewImageLayout.CompactThumbnail
    }
}

/**
 * Pure anti-spoofing header formatter (R-COMP-39): always keeps [domain] first and omits
 * [siteName] when blank or identical to [domain].
 */
internal fun formatLinkPreviewHeader(
    domain: String,
    siteName: String?,
): Pair<String, String?> {
    val normalizedDomain = domain.trim().lowercase()
    val cleanSite = siteName?.trim()?.takeIf { it.isNotEmpty() && !it.equals(normalizedDomain, ignoreCase = true) }
    return normalizedDomain to cleanSite
}
