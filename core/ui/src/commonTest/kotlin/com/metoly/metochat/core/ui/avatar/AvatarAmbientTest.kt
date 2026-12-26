package com.metoly.metochat.core.ui.avatar

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AvatarAmbientTest {
    private fun solid(color: Color): ImageBitmap = ImageBitmap(24, 24).also { image ->
        Canvas(image).drawRect(0f, 0f, 24f, 24f, Paint().apply { this.color = color })
    }

    @Test
    fun derivesLightFromPhotoColor() {
        val red = assertNotNull(avatarAmbientColor(solid(Color.Red)))
        val blue = assertNotNull(avatarAmbientColor(solid(Color.Blue)))
        assertTrue(red.red > red.blue)
        assertTrue(blue.blue > blue.red)
    }

    @Test
    fun grayscalePhotosCastNeutralLightAndTransparentImagesFallBack() {
        val gray = assertNotNull(avatarAmbientColor(solid(Color.Gray)))
        assertEquals(gray.red, gray.green, 0.01f)
        assertEquals(gray.green, gray.blue, 0.01f)
        assertNull(avatarAmbientColor(solid(Color.Transparent)))
    }

    @Test
    fun placeholderLightMatchesIdentityPalette() {
        assertEquals(avatarPaletteColor("person-1"), avatarPlaceholderColor("person-1", null))
        assertEquals(avatarPaletteColor("group-1"), avatarPlaceholderColor(null, "group-1"))
        assertNull(avatarPlaceholderColor(null, null))
    }
}
