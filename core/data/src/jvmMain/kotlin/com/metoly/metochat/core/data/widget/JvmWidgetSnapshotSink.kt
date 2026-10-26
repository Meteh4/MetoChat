@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

/**
 * Desktop has no home-screen widgets (ADR 0049 §1). The publisher still runs so the Koin graph is
 * identical on every target, but there is nothing to persist here.
 */
internal object NoOpWidgetSnapshotSink : WidgetSnapshotSink {
    override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) = Unit
    override suspend fun clear() = Unit
}
