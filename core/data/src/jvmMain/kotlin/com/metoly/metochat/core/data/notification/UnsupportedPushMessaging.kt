@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Desktop has no OS push channel: a desktop app is either on screen or not running, so there is
 * nothing to wake up. Messages of other people are announced **inside** the window instead
 * (the in-app notification banner), which is why desktop gets the same feature set minus the OS
 * notification (ADR 0013).
 */
internal object UnsupportedPushMessaging : PushMessaging {

    override val isSupported: Boolean get() = false

    override val platform: PushPlatform get() = PushPlatform.Desktop

    override fun observePermission(): Flow<PushPermission> = flowOf(PushPermission.Granted)

    override fun observeTarget(): Flow<String?> = flowOf(null)

    override suspend fun requestRegistration(): Unit = Unit
}
