@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.location

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError

/** Result sink handed to Swift. Only the first invocation is delivered; later ones are ignored. */
class IosLocationCallback internal constructor(
    private val deliver: (AppResult<GeoPoint, LocationError>) -> Unit,
) {

    fun onLocation(latitude: Double, longitude: Double) {
        deliver(AppResult.Success(GeoPoint(latitude = latitude, longitude = longitude)))
    }

    /** The user denied location access (or Location Services are off). */
    fun onPermissionDenied() {
        deliver(AppResult.Failure(LocationError.PermissionDenied))
    }

    /** Core Location failed. [message] is logged only, never shown to the user. */
    fun onError(message: String) {
        Logger.withTag("IosLocation").w { "Core Location failed: $message" }
        deliver(AppResult.Failure(LocationError.Unavailable))
    }
}
