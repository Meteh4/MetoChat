@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P02-021 with the adapter that actually exists in production: a verification survives a restart **through the preferences store**, not through a test double.
 */
class PreferencesKeyHistoryStorageTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val device = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"

    private class FakePreferences : DevicePreferencesDataSource {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    private fun record(version: Int, fingerprint: String) = DeviceKeyRecord(account, device, version, fingerprint)

    @Test
    fun anEmptyStoreReadsAsEmptyRatherThanAsAString() {
        val storage = PreferencesKeyHistoryStorage(FakePreferences())

        assertNull(storage.read())
        assertTrue(KeyHistoryCodec.decode(storage.read()).isEmpty())
    }

    @Test
    fun whatIsWrittenLandsUnderTheVersionedKey() {
        val preferences = FakePreferences()
        PreferencesKeyHistoryStorage(preferences).write("payload")

        assertEquals("payload", preferences.values[PreferencesKeyHistoryStorage.KEY])
        assertEquals(1, preferences.values.size, "one key, so a later migration has one thing to move")
    }

    @Test
    fun theKeyNameIsStable() {
        // Renaming this silently drops every verification already made; the test makes the rename deliberate.
        assertEquals("e2ee.key_history.v1", PreferencesKeyHistoryStorage.KEY)
    }

    @Test
    fun aVerificationSurvivesARestartThroughPreferences() {
        val preferences = FakePreferences()
        val first = KeyHistoryRepository(PreferencesKeyHistoryStorage(preferences))
        first.observe(record(1, "SHA256:A"))
        first.approve(account, device, 1, "SHA256:A")

        // Process death: a new repository, the same preferences.
        val second = KeyHistoryRepository(PreferencesKeyHistoryStorage(preferences))
        second.load()

        assertTrue(second.isVerified(account, device))
        assertEquals(1, second.checkpointFor(account, device)?.keyVersion)
    }

    @Test
    fun aReplacementAfterTheRestartIsStillNotVerified() {
        val preferences = FakePreferences()
        val first = KeyHistoryRepository(PreferencesKeyHistoryStorage(preferences))
        first.observe(record(1, "SHA256:A"))
        first.approve(account, device, 1, "SHA256:A")

        val second = KeyHistoryRepository(PreferencesKeyHistoryStorage(preferences))
        second.load()
        second.observe(record(2, "SHA256:B"))

        assertFalse(second.isVerified(account, device), "the acceptance: a replacement invalidates the old verification, across launches")
        assertEquals(1, second.checkpointFor(account, device)?.keyVersion)
    }
}
