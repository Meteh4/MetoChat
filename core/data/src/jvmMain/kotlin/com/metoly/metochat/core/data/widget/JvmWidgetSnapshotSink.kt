@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.domain.widget.WidgetReloader

/**
 * Desktop has no home-screen widgets (ADR 0049 §1). The publisher still runs so the Koin graph is
 * identical on every target, but there is nothing to persist or redraw here.
 */
internal object NoOpWidgetSnapshotSink : WidgetSnapshotSink {
    override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) = Unit
    override suspend fun publishSignedOut(signedOutJson: String) = Unit
}

internal object NoOpWidgetReloader : WidgetReloader {
    override fun reload() = Unit
}
