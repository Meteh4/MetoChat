@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification.usecase

import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.model.notification.PushPlatform

/** Which push channel this installation has, so the settings screen can describe it honestly. */
public class ObservePushChannelUseCase(private val messaging: PushMessaging) {

    public val isSupported: Boolean
        get() = messaging.isSupported

    public val platform: PushPlatform
        get() = messaging.platform
}
