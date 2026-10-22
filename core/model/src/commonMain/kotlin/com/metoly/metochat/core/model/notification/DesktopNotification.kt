@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import kotlinx.serialization.Serializable

/**
 * A native desktop notification produced from an [InAppNotification].
 *
 * The title and body are already worded by the UI layer (PROJECT_RULES R-LANG-3); this class only
 * carries the data the native OS notification needs, plus the deep link a tap must open.
 *
 * @property id the announced message, so two messages with the same words are still two
 *   notifications and the shell can tell one announcement from the next.
 * @property title short title shown in the notification header (sender or group title).
 * @property body body text below the title (message preview or message-kind label).
 * @property deep link opened when the user taps the notification: `metochat://chat/<id>`.
 * @property conversationId the conversation the notification is about, when it is a chat message.
 */
@Serializable
public data class DesktopNotification(
    public val id: String,
    public val title: String,
    public val body: String,
    public val deepLink: String?,
    public val conversationId: String?,
)
