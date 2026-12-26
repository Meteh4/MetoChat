@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.location.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError

/** The device position (requires the location permission). */
public class GetCurrentLocationUseCase(private val repository: LocationRepository) {

    public val isSupported: Boolean get() = repository.canLocateDevice

    public suspend operator fun invoke(): AppResult<GeoPoint, LocationError> =
        if (repository.canLocateDevice) repository.currentLocation() else AppResult.Failure(LocationError.Unavailable)
}
