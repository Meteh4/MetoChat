@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource

/**
 * The production adapter for [KeyHistoryStorage] (P02-021): one device-scoped preferences string.
 *
 * Device-scoped rather than account-scoped on purpose. The checkpoints inside are keyed by account and device, and a person may sign in, sign out and sign in as somebody
 * else on the same installation — storing them per account would leave the previous account's checkpoints behind on a device they no longer control, while storing them
 * per installation means the *device that made the comparison* remembers it, which is the thing a verification is about.
 *
 * Synchronous, like the preferences store it sits on: [KeyHistoryRepository.load] runs during startup before the first frame, and a suspending read there would either
 * delay the frame or race the UI.
 */
internal class PreferencesKeyHistoryStorage(
    private val preferences: DevicePreferencesDataSource,
) : KeyHistoryStorage {

    override fun read(): String? = preferences.getString(KEY)

    override fun write(text: String) {
        preferences.putString(KEY, text)
    }

    internal companion object {
        /**
         * Stable and versioned. Renaming it is a data migration, not a refactor: an old key left behind is a silent loss of every verification the person made, and
         * `PreferencesKeyHistoryStorageTest.theKeyNameIsStable` exists so that the rename has to be deliberate.
         */
        const val KEY: String = "e2ee.key_history.v1"
    }
}
