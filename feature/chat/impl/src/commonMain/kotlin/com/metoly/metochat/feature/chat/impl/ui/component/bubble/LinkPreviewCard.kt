@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_link_open_action
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PRESSED_CARD_SCALE = 0.985f
private const val DESCRIPTION_MAX_LINES_WITH_IMAGE = 2
private const val DESCRIPTION_MAX_LINES_TEXT_ONLY = 3
private val AccentStripeWidth = MetoSpacing.xxs
private val HeaderGlyphSize = MetoSpacing.md

/**
 * Rich bubble card for a server-unfurled Open Graph / HTML preview (ADR 0045).
 *
 * Visual & security properties:
 * - **Zero client HTML fetching:** renders strictly pre-validated `link_preview` JSON fields
 *   stored by the `unfurl-link` Edge Function.
 * - **Anti-spoofing domain eyebrow:** [LinkPreviewUi.domain] (derived from the actual verified URL
 *   host) is always drawn first without yielding space to [LinkPreviewUi.siteName], so an attacker
 *   cannot hide a phishing domain behind a long `og:site_name`.
 * - **Resilient hero image:** loads `https://` preview images at fixed height
 *   [MetoSpacing.messageLinkPreviewImageHeight] with [MetoShimmer] and collapses cleanly via
 *   [AnimatedVisibility] if the remote image fails to load.
 * - **Expressive tactile feedback:** shares one [MutableInteractionSource] whose press scale is
 *   applied strictly in `graphicsLayer` (R-COMP-17, R-COMP-24, R-MOT-4).
 *
 * @param preview immutable server-unfurled metadata to display.
 * @param enabled whether tapping the card opens the link in the browser (disabled while selecting
 *   messages or when an outgoing message failed).
 * @param onOpen invoked with the validated URL when the user taps the card.
 * @param modifier optional outer layout modifier applied once to the root container (R-COMP-9).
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
    val hasImage = !preview.imageUrl.isNullOrBlank()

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
                indication = null,
                enabled = enabled,
                onClickLabel = openLabel,
                role = Role.Button,
                onClick = { onOpen(preview.url) },
            ),
    ) {
        preview.imageUrl?.takeIf { it.isNotBlank() }?.let { imageUrl ->
            LinkPreviewHeroImage(imageUrl = imageUrl)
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
                        maxLines = if (hasImage) DESCRIPTION_MAX_LINES_WITH_IMAGE else DESCRIPTION_MAX_LINES_TEXT_ONLY,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkPreviewHeroImage(imageUrl: String) {
    val context = LocalPlatformContext.current
    val motion = MaterialTheme.motionScheme
    val request = remember(context, imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(true)
            .build()
    }
    val painter = rememberAsyncImagePainter(request)
    val state by painter.state.collectAsStateWithLifecycle()

    AnimatedVisibility(
        visible = state !is AsyncImagePainter.State.Error,
        enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
        exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(MetoSpacing.messageLinkPreviewImageHeight)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            when (val current = state) {
                is AsyncImagePainter.State.Success -> Image(
                    painter = current.painter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                is AsyncImagePainter.State.Loading,
                AsyncImagePainter.State.Empty,
                is AsyncImagePainter.State.Error,
                -> MetoShimmer(modifier = Modifier.fillMaxSize())
            }
        }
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
