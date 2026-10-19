@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import kotlinx.serialization.Serializable

/** Whether this installation may show notifications at all. */
@Serializable
public enum class PushPermission {

    /** The platform shows its prompt the first time it is asked (Android 13+, iOS). */
    NotDetermined,

    Granted,

    /** Denied by the user (or by a policy); only the system settings can change it. */
    Denied;

    /** `true` when a push sent to this installation is shown. */
    public val isGranted: Boolean
        get() = this == Granted
}
