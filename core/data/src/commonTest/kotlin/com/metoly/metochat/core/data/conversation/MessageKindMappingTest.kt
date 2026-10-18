@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import kotlin.test.Test
import kotlin.test.assertEquals

class MessageKindMappingTest {

    @Test
    fun everyServerKindIsKnown() {
        assertEquals(
            listOf(
                MessageKind.Text,
                MessageKind.Image,
                MessageKind.MultiImage,
                MessageKind.Video,
                MessageKind.Audio,
                MessageKind.AudioFile,
                MessageKind.Document,
                MessageKind.Location,
                MessageKind.Sticker,
                MessageKind.Poll,
            ),
            listOf(
                MessageKindDto.TEXT,
                MessageKindDto.IMAGE,
                MessageKindDto.MULTI_IMAGE,
                MessageKindDto.VIDEO,
                MessageKindDto.AUDIO,
                MessageKindDto.AUDIO_FILE,
                MessageKindDto.DOCUMENT,
                MessageKindDto.LOCATION,
                MessageKindDto.STICKER,
                MessageKindDto.POLL,
            ).map(::messageKindOf),
        )
    }

    @Test
    fun missingKindMeansTextAndNewKindsAreUnsupported() {
        assertEquals(MessageKind.Text, messageKindOf(null))
        assertEquals(MessageKind.Unsupported, messageKindOf("future_kind"))
    }
}
