@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.model.user.LocalDeviceInfo

/** Legacy/general preference key (Desktop still uses it). Android/iOS deliberately ignore the
 * backed-up value and store their installation IDs in private no-backup locations instead. */
internal const val DEVICE_ID_PREFERENCE_KEY: String = "device_installation_id"

/**
 * What this installation tells the server about itself when it registers its session (ADR 0038).
 *
 * Platform implementations live in the narrowest source set (`androidMain`, `iosMain`, `jvmMain`).
 * [deviceInfo] may durably create a non-backed-up installation ID the first time (in platform
 * storage), so it is called from a background dispatcher whenever possible.
 */
internal interface DeviceIdentity {
    fun deviceInfo(): LocalDeviceInfo
}
