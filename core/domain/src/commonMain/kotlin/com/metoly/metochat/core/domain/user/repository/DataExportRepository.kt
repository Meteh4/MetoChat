@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob
import kotlinx.coroutines.flow.StateFlow

/**
 * Manages the signed-in user's DSAR personal data export jobs (ADR 0037).
 *
 * State changes arrive in real time via the user's private `inbox:<uid>` channel (`data_export_changed`),
 * and archive downloads stream from the private `dsar-exports` Storage bucket into the session-scoped
 * export cache directory (`LocalFileStore.exportsDirectory()`), which `SessionLocalDataOwner` erases
 * on sign-out or account switch (`PROJECT_RULES.md` R-OFF-6).
 */
public interface DataExportRepository {

    /**
     * The signed-in user's most recent export job, or `null` when none has been requested or loaded yet.
     */
    public val latestJob: StateFlow<DataExportJob?>

    /**
     * Fetches the latest export job from the server (`get_latest_data_export_job`), reconciling
     * expired or timed-out jobs and updating [latestJob].
     */
    public suspend fun refreshLatestJob(): AppResult<DataExportJob?, DataExportError>

    /**
     * Enqueues a new asynchronous DSAR data export (`request_data_export`) for [deliveryMethod],
     * updates [latestJob], and nudges the `export-user-data` worker.
     */
    public suspend fun requestExport(
        deliveryMethod: DataExportDeliveryMethod,
    ): AppResult<DataExportJob, DataExportError>

    /**
     * Streams the `.zip` archive of a [DataExportJob] in the `ready` state into the local export
     * cache directory, reporting progress (`0f..1f` or `null` when size is indeterminate), and
     * returns the absolute local file path so the user can save it via the platform file dialog.
     */
    public suspend fun downloadExportArchive(
        job: DataExportJob,
        onProgress: (Float?) -> Unit = {},
    ): AppResult<String, DataExportError>
}
