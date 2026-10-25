@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.message.dto.RetentionRunLogDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
}
