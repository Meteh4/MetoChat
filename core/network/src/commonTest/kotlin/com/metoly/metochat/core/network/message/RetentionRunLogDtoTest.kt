@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.message.dto.RetentionRunLogDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Regression for the iOS crash `Serializer for class 'RetentionRunLogDto' is not found`.
 *
 * `PostgrestResult.decodeList<T>()` goes through `KotlinXSerializer.decode(typeInfo<T>(), …)`,
 * which calls `serializer(typeOf<T>())`. Kotlin/Native has **no reflection fallback** there, so a
 * DTO that is not `@Serializable` fails with `platformSpecificSerializerNotRegistered` — and the
 * exception escaped the `flow { }` as an uncaught coroutine exception, killing the app. These use
 * the exact `Json` instance installed as the `SupabaseClient` default serializer, so a missing
 * generated serializer fails right here on every target, including iOS.
 */
class RetentionRunLogDtoTest {

    @Test
    fun completedRunDecodesFromPostgrestJson() {
        val rows = """[{"id":"r1","started_at":"2026-10-25T03:00:00.123456+00:00",
            "finished_at":"2026-10-25T03:00:04+00:00","tombstones_deleted":12,
            "hidden_deleted":3,"storage_orphans_deleted":1,"status":"completed",
            "error_message":null}]"""

        val row = SupabaseJson.decodeFromString<List<RetentionRunLogDto>>(rows).single()

        assertEquals("r1", row.id)
        assertEquals(Instant.parse("2026-10-25T03:00:00.123456+00:00"), row.startedAt)
        assertEquals(Instant.parse("2026-10-25T03:00:04+00:00"), row.finishedAt)
        assertEquals(12, row.tombstonesDeleted)
        assertEquals(3, row.hiddenDeleted)
        assertEquals(1, row.storageOrphansDeleted)
        assertEquals("completed", row.status)
        assertNull(row.errorMessage)
    }

    @Test
    fun aRunningRunHasNoFinishedAtAndNoErrorMessage() {
        val rows = """[{"id":"r2","started_at":"2026-10-26T03:00:00+00:00",
            "finished_at":null,"tombstones_deleted":0,"hidden_deleted":0,
            "storage_orphans_deleted":0,"status":"running","error_message":null}]"""

        val row = SupabaseJson.decodeFromString<List<RetentionRunLogDto>>(rows).single()

        assertNull(row.finishedAt)
        assertNull(row.errorMessage)
        assertEquals("running", row.status)
    }

    @Test
    fun nullCountersAndMissingColumnsFallBackToDefaults() {
        // `coerceInputValues = true` absorbs an explicit null; absent counters use the DTO defaults.
        val row = """{"id":"r3","started_at":"2026-10-27T03:00:00+00:00",
            "tombstones_deleted":null,"hidden_deleted":null,"storage_orphans_deleted":null,
            "status":"failed","error_message":"retention_run failed: pg_cron not installed",
            "a_new_server_column":42}"""

        val decoded = SupabaseJson.decodeFromString<RetentionRunLogDto>(row)

        assertEquals(0, decoded.tombstonesDeleted)
        assertEquals(0, decoded.hiddenDeleted)
        assertEquals(0, decoded.storageOrphansDeleted)
        assertEquals("failed", decoded.status)
        assertEquals("retention_run failed: pg_cron not installed", decoded.errorMessage)
    }

    @Test
    fun p06033LifecycleCountersDecodeSeparatelyFromTheLegacyRowCount() {
        val rows = """[{"id":"r4","started_at":"2026-11-10T03:00:00+00:00",
            "finished_at":"2026-11-10T03:00:01+00:00","tombstones_deleted":0,
            "hidden_deleted":0,"storage_orphans_deleted":0,
            "attachments_marking_enabled":true,"attachments_marked_eligible":2,
            "attachments_marking_examined":3,"attachments_marking_skipped":1,
            "attachments_queued_for_worker":0,"attachments_physically_deleted":0,
            "attachments_deletion_failed":0,"status":"completed","error_message":null}]"""

        val row = SupabaseJson.decodeFromString<List<RetentionRunLogDto>>(rows).single()

        assertTrue(row.attachmentsMarkingEnabled)
        assertEquals(2, row.attachmentsMarkedEligible)
        assertEquals(3, row.attachmentsMarkingExamined)
        assertEquals(1, row.attachmentsMarkingSkipped)
        // The P06-033 acceptance, at the decode level: marking is not queuing, queuing is not erasure,
        // and none of the three may borrow the legacy SQL row count's value.
        assertEquals(0, row.attachmentsQueuedForWorker)
        assertEquals(0, row.attachmentsPhysicallyDeleted)
        assertEquals(0, row.attachmentsDeletionFailed)
        assertEquals(0, row.storageOrphansDeleted)
    }

    @Test
    fun aLegacyRowWithoutTheP06033ColumnsDecodesToZeroAndFalse() {
        // Rows written before 20270118121600 carry none of the new columns; the DTO defaults must
        // absorb that instead of failing the decode of a whole page (R-DC-6).
        val row = """{"id":"r5","started_at":"2026-10-20T03:00:00+00:00",
            "finished_at":"2026-10-20T03:00:02+00:00","tombstones_deleted":4,
            "hidden_deleted":0,"storage_orphans_deleted":7,"status":"completed"}"""

        val decoded = SupabaseJson.decodeFromString<RetentionRunLogDto>(row)

        assertEquals(4, decoded.tombstonesDeleted)
        // A legacy non-zero SQL row count survives as itself…
        assertEquals(7, decoded.storageOrphansDeleted)
        // …and still never becomes a physical-deletion claim.
        assertEquals(0, decoded.attachmentsPhysicallyDeleted)
        assertEquals(0, decoded.attachmentsQueuedForWorker)
        assertEquals(0, decoded.attachmentsDeletionFailed)
        assertEquals(0, decoded.attachmentsMarkedEligible)
        assertEquals(0, decoded.attachmentsMarkingExamined)
        assertEquals(0, decoded.attachmentsMarkingSkipped)
        assertFalse(decoded.attachmentsMarkingEnabled)
    }
}
