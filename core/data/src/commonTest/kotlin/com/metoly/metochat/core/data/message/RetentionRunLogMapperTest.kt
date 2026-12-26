@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.network.message.dto.RetentionRunLogDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The network DTO maps to the domain audit row without re-parsing timestamps. */
class RetentionRunLogMapperTest {

    @Test
    fun aCompletedRunKeepsEveryCounterAndTimestamp() {
        val startedAt = Instant.parse("2026-10-25T03:00:00.123456+00:00")
        val finishedAt = Instant.parse("2026-10-25T03:00:04+00:00")
        val dto = RetentionRunLogDto(
            id = "r1",
            startedAt = startedAt,
            finishedAt = finishedAt,
            tombstonesDeleted = 12,
            hiddenDeleted = 3,
            storageOrphansDeleted = 1,
            status = "completed",
        )

        val run = dto.toDomain()

        assertEquals("r1", run.id)
        assertEquals(startedAt, run.startedAt)
        assertEquals(finishedAt, run.finishedAt)
        assertEquals(12, run.tombstonesDeleted)
        assertEquals(3, run.hiddenDeleted)
        assertEquals(1, run.storageOrphansDeleted)
        assertEquals("completed", run.status)
        assertNull(run.errorMessage)
    }

    @Test
    fun anIncompleteRunStaysIncomplete() {
        val dto = RetentionRunLogDto(
            id = "r2",
            startedAt = Instant.parse("2026-10-26T03:00:00+00:00"),
            status = "running",
        )

        val run = dto.toDomain()

        assertNull(run.finishedAt)
        assertNull(run.errorMessage)
        assertEquals(0, run.tombstonesDeleted)
        // A run in progress has marked nothing yet, and "not yet" must not read as "confirmed erased".
        assertFalse(run.attachmentsMarkingEnabled)
        assertEquals(0, run.attachmentsMarkedEligible)
        assertEquals(0, run.attachmentsPhysicallyDeleted)
    }

    @Test
    fun p06033CountersMapThroughWithoutBeingMerged() {
        val dto = RetentionRunLogDto(
            id = "r3",
            startedAt = Instant.parse("2026-11-10T03:00:00+00:00"),
            finishedAt = Instant.parse("2026-11-10T03:00:01+00:00"),
            attachmentsMarkingEnabled = true,
            attachmentsMarkedEligible = 2,
            attachmentsMarkingExamined = 3,
            attachmentsMarkingSkipped = 1,
            status = "completed",
        )

        val run = dto.toDomain()

        assertTrue(run.attachmentsMarkingEnabled)
        assertEquals(2, run.attachmentsMarkedEligible)
        assertEquals(3, run.attachmentsMarkingExamined)
        assertEquals(1, run.attachmentsMarkingSkipped)
        // Marked is not queued and not erased: the zeros stay zeros instead of inheriting the mark count.
        assertEquals(0, run.attachmentsQueuedForWorker)
        assertEquals(0, run.attachmentsPhysicallyDeleted)
        assertEquals(0, run.attachmentsDeletionFailed)
    }

    @Test
    fun aLegacyRowCountNeverMapsToAPhysicalDeletionClaim() {
        val dto = RetentionRunLogDto(
            id = "r4",
            startedAt = Instant.parse("2026-10-20T03:00:00+00:00"),
            storageOrphansDeleted = 7,
            status = "completed",
        )

        val run = dto.toDomain()

        // The legacy SQL row count is preserved for audit continuity…
        assertEquals(7, run.storageOrphansDeleted)
        // …and it does not leak into the only field that may mean physical erasure (P06-033 acceptance).
        assertEquals(0, run.attachmentsPhysicallyDeleted)
        assertEquals(0, run.attachmentsQueuedForWorker)
        assertEquals(0, run.attachmentsMarkedEligible)
        assertFalse(run.attachmentsMarkingEnabled)
    }
}
