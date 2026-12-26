@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.media

/**
 * Storage refused a request for [path] for a [reason] the app handles. Other failures (network,
 * unexpected responses) stay Supabase/Ktor exceptions.
 */
public class StorageRejectedException(
    public val reason: Reason,
    public val path: String,
    cause: Throwable? = null,
) : Exception("Storage rejected $path: $reason", cause) {

    public enum class Reason {
        /** There is no such file, or the user may not read it. */
        NotFound,

        /** The file is larger than the bucket allows. */
        TooLarge,

        /** The bucket does not accept files of this type. */
        UnsupportedType,

        /** The access token was missing, invalid or expired. */
        Unauthorized,
    }
}
