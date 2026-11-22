@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.model.user.LocalDeviceInfo

/** Key of the installation id in the device preferences (never synced, never in an account). */
internal const val DEVICE_ID_PREFERENCE_KEY: String = "device_installation_id"

/**
 * What this installation tells the server about itself when it registers its session (ADR 0038).
 *
 * Platform implementations live in the narrowest source set (`androidMain`, `iosMain`, `jvmMain`).
 * [deviceInfo] may **write** the installation id to the device preferences the first time, so it is
 * only called from a background dispatcher.
 */
internal interface DeviceIdentity {
    fun deviceInfo(): LocalDeviceInfo

    /** Debug-probe support: start a new installation identity without exporting/copying MLS keys. */
    fun rotateInstallationIdForTest(): String? = null
}
