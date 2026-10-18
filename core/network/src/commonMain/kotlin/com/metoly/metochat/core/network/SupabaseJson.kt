@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

import kotlinx.serialization.json.Json

/**
 * The JSON settings of everything the client decodes from Supabase (R-DC-6): columns the client
 * does not know are ignored, `null`s are omitted when encoding, and a `null` in a column a DTO
 * declares non-null falls back to the DTO's default (an outer-joined count, for example) instead
 * of failing the decoding of the whole response. One row must never take a list down with it.
 */
internal val SupabaseJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}
