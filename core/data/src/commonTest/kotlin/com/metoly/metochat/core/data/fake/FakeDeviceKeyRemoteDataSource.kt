@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.network.e2ee.DeviceKeyRemoteDataSource
import kotlinx.coroutines.flow.MutableStateFlow

/** The `device_keys` directory in memory: what this device published, and what peers published. */
internal class FakeDeviceKeyRemoteDataSource : DeviceKeyRemoteDataSource {

    /** deviceId → public key, as this device published it. */
    val published = mutableMapOf<String, String>()

    /** userId → public key of that user's device. */
    val peerKeys = MutableStateFlow<Map<String, String>>(emptyMap())

    /** When set, the next calls fail like a lost connection does. */
    var offline: Boolean = false
    var fetchCalls: Int = 0
        private set

    override suspend fun publishDeviceKey(deviceId: String, publicKey: String, fingerprint: String) {
        if (offline) throw IllegalStateException("offline")
        published[deviceId] = publicKey
    }

    override suspend fun fetchDeviceKey(userId: String): String? {
        fetchCalls++
        if (offline) throw IllegalStateException("offline")
        return peerKeys.value[userId]
    }
}
