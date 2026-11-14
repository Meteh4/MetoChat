@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.domain.message.repository.RetentionRunLog
import com.metoly.metochat.core.network.message.dto.RetentionRunLogDto

/**
 * Network DTO → domain model for one retention audit row (R-DC-7: mapping lives in a mapper, not
 * in the data class). The DTO already carries typed [kotlin.time.Instant] values, so nothing is
 * parsed here and a malformed timestamp fails inside the repository's guarded decode instead.
 */
internal fun RetentionRunLogDto.toDomain(): RetentionRunLog = RetentionRunLog(
    id = id,
    startedAt = startedAt,
    finishedAt = finishedAt,
    tombstonesDeleted = tombstonesDeleted,
    hiddenDeleted = hiddenDeleted,
    storageOrphansDeleted = storageOrphansDeleted,
    // P06-033: carried through one-to-one. The legacy SQL row count and the Storage-API-confirmed
    // physical count stay distinct fields all the way to the UI, so nothing downstream can merge them.
    attachmentsMarkingEnabled = attachmentsMarkingEnabled,
    attachmentsMarkedEligible = attachmentsMarkedEligible,
    attachmentsMarkingExamined = attachmentsMarkingExamined,
    attachmentsMarkingSkipped = attachmentsMarkingSkipped,
    attachmentsQueuedForWorker = attachmentsQueuedForWorker,
    attachmentsPhysicallyDeleted = attachmentsPhysicallyDeleted,
    attachmentsDeletionFailed = attachmentsDeletionFailed,
    status = status,
    errorMessage = errorMessage,
)
