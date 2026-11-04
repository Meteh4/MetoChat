@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

public class MlsHistoryBackupRecordDtoTest {
    @Test
    public fun committedManifestKeepsOpaquePostgrestColumnNames(): Unit {
        val payload = """[{"manifest_id":"11111111-1111-1111-1111-111111111111",
            "record_count":2,"nonce":"AAAAAAAAAAAAAAAA","ciphertext":"AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA"}]"""
        val manifest = SupabaseJson.decodeFromString<List<MlsHistoryBackupManifestDto>>(payload).single()
        assertEquals("11111111-1111-1111-1111-111111111111", manifest.manifestId)
        assertEquals(2, manifest.recordCount)
    }

    @Test
    public fun opaquePostgrestPageKeepsTimestampTypedAndServerColumnNames(): Unit {
        val payload = """[{"message_id":"11111111-1111-1111-1111-111111111111",
            "sent_at":"2026-12-03T12:00:00.123456+00:00","nonce":"AAAAAAAAAAAAAAAA",
            "ciphertext":"AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA"}]"""
        val result = SupabaseJson.decodeFromString<List<MlsHistoryBackupRecordDto>>(payload).single()
        assertEquals("11111111-1111-1111-1111-111111111111", result.messageId)
        assertEquals(Instant.parse("2026-12-03T12:00:00.123456Z"), result.sentAt)
        assertEquals("AAAAAAAAAAAAAAAA", result.nonce)
    }
}
