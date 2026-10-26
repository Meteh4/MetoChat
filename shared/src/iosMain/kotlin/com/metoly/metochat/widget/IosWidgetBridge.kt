@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import com.metoly.metochat.core.domain.widget.WidgetReloader

/**
 * WidgetKit is Swift-only: Kotlin/Native cannot import it, so the app injects a tiny bridge from
 * `iOSApp.init` (exactly like `IosPushBridge` for APNs). It is deliberately one method with no
 * arguments — no Kotlin model type crosses the boundary, so the generated Objective-C protocol
 * stays trivial to implement in Swift.
 */
public interface IosWidgetBridge {

    /** Asks WidgetKit to rebuild every timeline. Must be safe to call from any thread. */
    public fun reloadTimelines()
}

/** [WidgetReloader] backed by the Swift bridge. */
internal class IosWidgetReloader(private val bridge: IosWidgetBridge) : WidgetReloader {
    override fun reload() = bridge.reloadTimelines()
}
