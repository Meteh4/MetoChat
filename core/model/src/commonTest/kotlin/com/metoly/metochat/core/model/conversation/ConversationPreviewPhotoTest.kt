@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.serialization.json.Json

internal class ConversationPreviewPhotoTest {
    @Test
    fun nativeGroupPhotoIsNeverSerializedWithACachedOrSavedPreview() {
        val preview = ConversationPreview(
            id = ConversationId("33333333-3333-3333-3333-333333333333"),
            peer = null, kind = ConversationKind.Group,
            lastActivityAt = Instant.parse("2026-12-08T12:00:00Z"),
            groupPhotoInline = "data:image/png;base64,private-group-photo",
        )
        val encoded = Json.encodeToString(ConversationPreview.serializer(), preview)
        assertFalse(encoded.contains("groupPhotoInline"))
        assertFalse(encoded.contains("private-group-photo"))
        assertNull(Json.decodeFromString(ConversationPreview.serializer(), encoded).groupPhotoInline)
        assertEquals("data:image/png;base64,private-group-photo", preview.groupPhotoInline)
    }
}
