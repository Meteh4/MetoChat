@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.user.UserId

/** A local, signed-MLS-tree device identity. The comparison code MUST be read from the other
 * installation over a separately trusted channel. A directory reply or a legacy safety number
 * cannot verify this device. One compared installation never verifies its siblings. */
public data class MlsDeviceIdentity(
    val userId: UserId,
    val deviceId: String,
    val comparisonCode: String,
    val independentlyChecked: Boolean,
    val isCurrentInstallation: Boolean,
)
