package com.metoly.metochat.core.data.common

/**
 * Custom SQLSTATE codes raised by the database RPCs.
 * Source of truth: `supabase/migrations/20261008120000_social_graph_and_conversations.sql`.
 */
internal object RemoteErrorCodes {
    const val USER_NOT_FOUND: String = "MC001"
    const val CANNOT_ADD_SELF: String = "MC002"
    const val ALREADY_FRIENDS: String = "MC003"
    const val REQUEST_ALREADY_SENT: String = "MC004"
    const val REQUEST_NOT_FOUND: String = "MC005"
    const val NOT_FRIENDS: String = "MC006"
    const val NOT_AUTHENTICATED: String = "MC401"
}
