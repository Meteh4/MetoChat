@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.model.notification.InAppNotification
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * An announcement together with **the account it was prepared for** (P01-031).
 *
 * `InAppNotification` deliberately carries no owner: it describes a message, not a session. But the
 * buffer that carries it is not emptied by an account switch, so an announcement decided while the
 * previous account was signed in could still be in the buffer when the next person's session starts
 * — and would then be drawn over the wrong person's chat list.
 */
internal data class OwnedAnnouncement(
    val ownerId: String,
    val notification: InAppNotification,
)

/**
 * Delivers only the announcements that belong to the account signed in **when they are collected**.
 *
 * The comparison is made at collection time rather than at emission time on purpose: the hazard is
 * never an announcement decided for the wrong person, it is one decided for the right person and
 * collected after that person's session ended. A signed-out device owns nothing, so nothing is
 * presented there either.
 */
internal fun Flow<OwnedAnnouncement>.forCurrentOwner(currentOwnerId: () -> String?): Flow<InAppNotification> =
    filter { announcement -> announcement.ownerId == currentOwnerId() }
        .map { announcement -> announcement.notification }
