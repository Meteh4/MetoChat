@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.network.message.dto.RetentionRunLogDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
    }
}
