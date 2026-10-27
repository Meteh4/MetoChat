@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.widget

/**
 * Asks the native home-screen widgets to redraw after the app published a snapshot (ADR 0049 §2).
 *
 * Kept separate from [com.metoly.metochat.core.domain.notification.repository.NotificationRepository]
 * and from the snapshot sink: writing files and asking the OS to re-render are different concerns,
 * and WidgetKit (Swift-only) cannot be reached from `core:data` on iOS — the binding there wraps a
 * Swift bridge injected by the app entry point, exactly like `IosPushBridge`.
 */
public interface WidgetReloader {

    /** Requests a redraw of every widget of this app. Cheap, idempotent, safe from any thread. */
    public fun reload()
}
