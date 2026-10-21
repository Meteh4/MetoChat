@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.DeviceSession
import com.metoly.metochat.core.network.user.dto.DeviceSessionDto

/**
 * A row of `list_device_sessions()` as the screen sees it.
 *
 * Only what the installation reported survives: an unnamed session keeps `null`, so the screen can
 * show a localized label instead of an English noun the database chose. Blank strings are treated
 * as absent — a version separator must never be rendered empty.
 */
internal fun DeviceSessionDto.toDomain(): DeviceSession = DeviceSession(
    id = id,
    deviceName = deviceName?.trim()?.takeIf { it.isNotEmpty() },
    platform = DevicePlatform.fromWireName(platform.orEmpty()),
    osVersion = osVersion?.trim()?.takeIf { it.isNotEmpty() },
    appVersion = appVersion?.trim()?.takeIf { it.isNotEmpty() },
    createdAt = createdAt,
    lastSeenAt = lastSeenAt,
    isCurrent = isCurrent,
)
