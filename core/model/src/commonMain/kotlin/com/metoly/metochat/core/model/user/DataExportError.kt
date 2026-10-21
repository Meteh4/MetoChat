@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import kotlinx.serialization.Serializable

/**
 * Errors of requesting, observing, or downloading a DSAR personal data export (ADR 0037).
 */
@Serializable
public sealed interface DataExportError {

    /**
     * The user has already requested a non-failed data export within the last 24 hours (`MC024`).
     */
    @Serializable
    public data object RateLimited : DataExportError

    /**
     * An export job is already `pending` or `processing` for this account (`MC025`).
     */
    @Serializable
    public data object AlreadyInProgress : DataExportError

    /**
     * The requested export archive is not in the `ready` state or has expired (`MC026`).
     */
    @Serializable
    public data object ArchiveNotReady : DataExportError

    /**
     * The requested delivery method is not supported (`MC027`).
     */
    @Serializable
    public data object InvalidDeliveryMethod : DataExportError

    @Serializable
    public data object SessionExpired : DataExportError

    @Serializable
    public data object Network : DataExportError

    @Serializable
    public data object Unknown : DataExportError
}
