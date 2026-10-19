@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

import io.github.jan.supabase.auth.AuthConfig
import io.github.jan.supabase.auth.ExternalAuthAction

internal actual fun AuthConfig.applyPlatformDefaults() {
    defaultExternalAuthAction = ExternalAuthAction.CustomTabs()
    // supabase-kt's own lifecycle callbacks stop the token refresh and put the session status back
    // to Initializing whenever the app leaves the screen, and only load it again when an activity
    // comes back. Pushes arrive exactly in between (ADR 0023): the reply typed in the panel, the
    // read receipt and the pictures of a notification all need the signed-in session — and the
    // local data owner follows the session, so Initializing also means "no database" to the
    // repositories. The session stays alive in the background instead and keeps refreshing its
    // token itself (one request an hour while the process lives; a fresh process restores it on
    // start, as it always did).
    enableLifecycleCallbacks = false
}
