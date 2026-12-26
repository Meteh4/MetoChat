@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

/** Narrow port for the widget avatar cache, so the publisher's state machine can be tested. */
internal interface WidgetAvatarProvider {

    /** fileName → standard Base64 of the bytes; a missing/failed download is simply absent. */
    suspend fun load(refs: Set<WidgetAvatarRef>): Map<String, String>

    /** Forgets all cached photos on sign-out / account switch (R-OFF-6). */
    suspend fun clear()
}
