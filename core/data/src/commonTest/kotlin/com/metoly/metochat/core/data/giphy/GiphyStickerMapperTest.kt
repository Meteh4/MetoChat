package com.metoly.metochat.core.data.giphy

import com.metoly.metochat.core.network.giphy.dto.GiphyRenditionDto
import com.metoly.metochat.core.network.giphy.dto.GiphyStickerAnalyticsDto
import com.metoly.metochat.core.network.giphy.dto.GiphyAnalyticsActionDto
import com.metoly.metochat.core.network.giphy.dto.GiphyStickerDto
import com.metoly.metochat.core.network.giphy.dto.GiphyStickerImagesDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GiphyStickerMapperTest {

    @Test
    fun usesTransparentFixedSizeWebpInPickerAndOriginalWebpForSelectedSticker() {
        val dto = GiphyStickerDto(
            id = "YsTs5ltWtEhnq",
            title = "hello",
            images = GiphyStickerImagesDto(
                fixedWidthStill = GiphyRenditionDto(url = "https://media.giphy.com/fixed-still.gif"),
                fixedWidth = GiphyRenditionDto(
                    url = "https://media.giphy.com/fixed.gif",
                    webp = "https://media.giphy.com/fixed_width.webp",
                ),
                fixedHeight = GiphyRenditionDto(webp = "https://media.giphy.com/fixed_height.webp"),
                downsizedLarge = GiphyRenditionDto(webp = "https://media.giphy.com/downsized_large.webp"),
                original = GiphyRenditionDto(webp = "https://media.giphy.com/original.webp"),
            ),
            analytics = GiphyStickerAnalyticsDto(
                onload = GiphyAnalyticsActionDto("https://giphy-analytics.giphy.com/on-load"),
            ),
        )

        val sticker = dto.toDomain()

        assertEquals("https://media.giphy.com/fixed_width.webp", sticker.previewUrl)
        assertEquals("https://media.giphy.com/fixed_height.webp", sticker.previewFallbackUrl)
        assertEquals("https://media.giphy.com/original.webp", sticker.mediaUrl)
        assertEquals(
            listOf(
                "https://media.giphy.com/downsized_large.webp",
                "https://media.giphy.com/fixed_width.webp",
                "https://media.giphy.com/fixed_height.webp",
            ),
            sticker.fallbackMediaUrls,
        )
        assertEquals("https://giphy-analytics.giphy.com/on-load", sticker.analytics?.onLoadUrl)
    }

    @Test
    fun neverUsesNonWebpRenditions() {
        val sticker = GiphyStickerDto(
            id = "Abc",
            images = GiphyStickerImagesDto(
                fixedWidthStill = GiphyRenditionDto(url = "https://media.giphy.com/still.gif"),
                original = GiphyRenditionDto(url = "https://media.giphy.com/original.gif"),
            ),
        ).toDomain()

        assertNull(sticker.previewUrl)
        assertNull(sticker.previewFallbackUrl)
        assertNull(sticker.mediaUrl)
        assertEquals(emptyList(), sticker.fallbackMediaUrls)
    }
}
