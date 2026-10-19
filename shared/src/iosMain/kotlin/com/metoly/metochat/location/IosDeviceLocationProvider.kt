@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.location

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.location.DeviceLocationProvider
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Adapts the callback based Swift [IosLocationBridge] to the suspending [DeviceLocationProvider]. */
internal class IosDeviceLocationProvider(
    private val bridge: IosLocationBridge,
) : DeviceLocationProvider {

    private val log = Logger.withTag("IosDeviceLocation")

    override val isSupported: Boolean = true

    override suspend fun currentLocation(): AppResult<GeoPoint, LocationError> =
        // Core Location delegates fire on the thread that created the manager: the main thread.
        withContext(Dispatchers.Main) {
            // Generous: the first request also waits for the user to answer the permission prompt.
            withTimeoutOrNull(TIMEOUT) {
                suspendCancellableCoroutine<AppResult<GeoPoint, LocationError>> { continuation ->
                    val callback = IosLocationCallback { result ->
                        if (continuation.isActive) continuation.resume(result)
                    }
                    bridge.requestCurrentLocation(callback)
                }
            } ?: AppResult.Failure(LocationError.Unavailable).also { log.w { "No location fix in time" } }
        }

    private companion object {
        val TIMEOUT = 60.seconds
    }
}
