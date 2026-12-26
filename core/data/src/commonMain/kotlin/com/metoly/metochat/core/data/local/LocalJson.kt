@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import kotlinx.serialization.json.Json

/**
 * JSON of the values stored as text in the device database (message content, outbox state).
 * Unknown keys are ignored so that rows written by a newer app version still load.
 */
internal val LocalJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}
