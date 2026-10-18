@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.location.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place

/**
 * Searches places by name or address. Run it when the user submits the query, not while typing
 * (Nominatim's usage policy forbids autocomplete).
 */
public class SearchPlacesUseCase(private val repository: LocationRepository) {
    public suspend operator fun invoke(query: String): AppResult<List<Place>, LocationError> {
        val normalized = query.trim()
        if (normalized.length < MIN_QUERY_LENGTH) return AppResult.Success(emptyList())
        return repository.search(normalized.take(MAX_QUERY_LENGTH))
    }

    public companion object {
        public const val MIN_QUERY_LENGTH: Int = 2
        public const val MAX_QUERY_LENGTH: Int = 200
    }
}
