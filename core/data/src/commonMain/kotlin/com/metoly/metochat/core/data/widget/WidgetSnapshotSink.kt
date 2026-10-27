@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

/**
 * Platform port that persists the widget payload where the native home-screen widgets can read it
 * (ADR 0049 §2). Implementations are bound per platform in `PlatformDataModule`:
 *
 * - **Android** writes `WidgetContract.SNAPSHOT_FILE` and the avatar files into `filesDir`
 *   (the Glance receivers run in the same app process, so `filesDir` is shared).
 * - **iOS** writes the same files into the App Group container.
 * - **Desktop (JVM)** has no home-screen widgets, so it is a no-op.
 *
 * Everything here is device-local and app-private: the publisher serializes no tokens, no E2EE keys
 * and no plaintext when the user has message previews switched off. Redrawing the widgets is a
 * separate concern ([com.metoly.metochat.core.domain.widget.WidgetReloader]) so the same OS refresh
 * happens for a normal publish and for the signed-out snapshot.
 */
internal interface WidgetSnapshotSink {

    /**
     * Atomically writes [snapshotJson] and the avatar images keyed by their file name. Each avatar
     * value is a standard Base64 string of the image bytes: both sinks write plain text files, which
     * avoids platform binary-file interop, and each native widget decodes it into a bitmap.
     * [avatars] is the full current set, so re-publishing is idempotent and files no longer
     * referenced can be dropped by the implementation.
     */
    suspend fun publish(snapshotJson: String, avatars: Map<String, String>)

    /**
     * Writes the explicit signed-out snapshot and removes every cached avatar (sign-out / account
     * switch, R-OFF-6). Never deletes the snapshot file itself: a missing file means "the app has
     * not published yet", while `signedIn = false` means "the user is signed out" — the native
     * widgets show different empty states for the two (K2).
     */
    suspend fun publishSignedOut(signedOutJson: String)
}
