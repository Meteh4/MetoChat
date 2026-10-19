@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.location.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place

/** The place or address at a point (reverse geocoding). */
public class DescribeLocationUseCase(private val repository: LocationRepository) {
    public suspend operator fun invoke(point: GeoPoint): AppResult<Place?, LocationError> =
        if (point.isValid) repository.describe(point) else AppResult.Success(null)
}
