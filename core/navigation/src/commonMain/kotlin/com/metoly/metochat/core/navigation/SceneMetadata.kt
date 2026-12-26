@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.navigation

import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.metadata

/**
 * Entry metadata understood by the app shell's scene strategies. Features declare *how* an entry
 * is presented; the shell owns the implementation (R-NAV-12).
 */
public object SceneMetadata {

    /** Marks an entry that is shown in a modal bottom sheet above the previous entries. */
    public object BottomSheetKey : NavMetadataKey<Boolean>

    /** Metadata for `entry<Route>(metadata = SceneMetadata.bottomSheet())`. */
    public fun bottomSheet(): Map<String, Any> = metadata { put(BottomSheetKey, true) }
}
