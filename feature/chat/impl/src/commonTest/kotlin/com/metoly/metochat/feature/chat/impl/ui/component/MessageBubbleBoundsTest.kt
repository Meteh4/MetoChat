@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

class MessageBubbleBoundsTest {

    /** Every message layout variant, in the same order as the content-type test. */
    private fun bodies(): List<MessageBodyUi> = listOf(
        MessageBodyUi.Text("text"),
        MessageBodyUi.Text(
            "text with preview",
            linkPreview = LinkPreviewUi(url = "https://example.com", domain = "example.com"),
        ),
        MessageBodyUi.Images(persistentListOf(), caption = null),
        MessageBodyUi.Video(
            source = MediaSource.Local("/video.mp4"),
            file = MediaFileUi(fileName = "video.mp4", kind = MediaFileKind.Video),
            thumbnail = null,
            aspectRatio = null,
            durationLabel = null,
            caption = null,
        ),
        MessageBodyUi.Audio(
            source = MediaSource.Local("/voice.ogg"),
            file = MediaFileUi(fileName = "voice.ogg", kind = MediaFileKind.Audio),
            durationMillis = 0L,
            waveform = persistentListOf(),
        ),
        MessageBodyUi.AudioFile(
            source = MediaSource.Local("/audio.mp3"),
            file = MediaFileUi(fileName = "audio.mp3", kind = MediaFileKind.Audio),
            fileName = "audio.mp3",
            durationMillis = null,
            details = "",
            caption = null,
        ),
        MessageBodyUi.Document(MediaSource.Local("/file.pdf"), fileName = "file.pdf", details = "PDF", caption = null),
        MessageBodyUi.Location(latitude = 0.0, longitude = 0.0, label = null),
        MessageBodyUi.Sticker(StickerUi.Bundled("heart")),
        MessageBodyUi.Poll(PollUi(question = "Question", multiple = false, options = persistentListOf())),
        MessageBodyUi.System(
            GroupMembershipEvent(
                kind = GroupMembershipEvent.Kind.MemberAdded,
                actorName = "Alex",
                memberName = "Sam",
            ),
        ),
        MessageBodyUi.Unsupported,
        MessageBodyUi.Deleted,
        MessageBodyUi.Encrypted,
    )

    @Test
    fun onlyStickersAndTombstonesCannotPop() {
        assertFalse(MessageBodyUi.Sticker(StickerUi.Bundled("heart")).canPop())
        assertFalse(MessageBodyUi.Deleted.canPop())

        val nonPoppable = bodies().filterNot { it.canPop() }
        assertEquals(2, nonPoppable.size)
        assertTrue(nonPoppable[0] is MessageBodyUi.Sticker)
        assertTrue(nonPoppable[1] is MessageBodyUi.Deleted)
    }

    @Test
    fun everyOtherMessageLayoutCanPop() {
        val poppable = bodies().filter { it.canPop() }
        assertEquals(12, poppable.size)
        assertEquals(14, bodies().size)
        assertTrue(MessageBodyUi.Text("hello").canPop())
        assertTrue(MessageBodyUi.Encrypted.canPop())
        assertTrue(MessageBodyUi.Unsupported.canPop())
        assertTrue(MessageBodyUi.System(
            GroupMembershipEvent(
                kind = GroupMembershipEvent.Kind.MemberAdded,
                actorName = "Alex",
                memberName = "Sam",
            ),
        ).canPop())
    }

    @Test
    fun aPoppableRowKeepsTheExactScrollGateFromTaskOne() {
        for (isScrolling in listOf(false, true)) {
            for (deletionPending in listOf(false, true)) {
                val old = !isScrolling || deletionPending
                val new = shouldMeasureBubbleBounds(
                    canPop = true,
                    isScrolling = isScrolling,
                    deletionPending = { deletionPending },
                )
                assertEquals(old, new, "isScrolling=$isScrolling, deletionPending=$deletionPending")
            }
        }
    }

    @Test
    fun aStickerOrTombstoneNeverWalksRootCoordinates() {
        for (isScrolling in listOf(false, true)) {
            for (deletionPending in listOf(false, true)) {
                assertFalse(
                    shouldMeasureBubbleBounds(
                        canPop = false,
                        isScrolling = isScrolling,
                        deletionPending = { deletionPending },
                    ),
                    "isScrolling=$isScrolling, deletionPending=$deletionPending",
                )
            }
        }
    }

    @Test
    fun theDeletionProviderIsOnlyReadWhenAScrollingPoppableRowNeedsIt() {
        var reads = 0
        val pending = { reads++; true }

        shouldMeasureBubbleBounds(canPop = false, isScrolling = true, deletionPending = pending)
        assertEquals(0, reads)
        shouldMeasureBubbleBounds(canPop = true, isScrolling = false, deletionPending = pending)
        assertEquals(0, reads)
        shouldMeasureBubbleBounds(canPop = true, isScrolling = true, deletionPending = pending)
        assertEquals(1, reads)
    }

    @Test
    fun anIdleFrameStillMeasuresPoppableBoundsWithoutADeletion() {
        assertTrue(
            shouldMeasureBubbleBounds(canPop = true, isScrolling = false, deletionPending = { false }),
        )
        assertFalse(
            shouldMeasureBubbleBounds(canPop = true, isScrolling = true, deletionPending = { false }),
        )
    }

    @Test
    fun aPendingDeletionRestoresBoundsDuringAScroll() {
        assertTrue(
            shouldMeasureBubbleBounds(canPop = true, isScrolling = true, deletionPending = { true }),
        )
        assertFalse(
            shouldMeasureBubbleBounds(canPop = false, isScrolling = true, deletionPending = { true }),
        )
    }

    @Test
    fun theNewGateOnlyEverSkipsWorkTheOldCallbackThrewAway() {
        // For poppable rows the decision is identical; for non-poppable rows the old callback
        // computed bounds and then MessageList's `if (row.body.canPop())` discarded them.
        for ((index, body) in bodies().withIndex()) {
            for (isScrolling in listOf(false, true)) {
                for (pending in listOf(false, true)) {
                    val oldWouldMeasure = !isScrolling || pending
                    val newMeasures = shouldMeasureBubbleBounds(
                        canPop = body.canPop(),
                        isScrolling = isScrolling,
                        deletionPending = { pending },
                    )
                    val oldWouldUseBounds = oldWouldMeasure && body.canPop()
                    assertEquals(
                        oldWouldUseBounds,
                        newMeasures,
                        "body#$index, isScrolling=$isScrolling, pending=$pending",
                    )
                }
            }
        }
    }
}
