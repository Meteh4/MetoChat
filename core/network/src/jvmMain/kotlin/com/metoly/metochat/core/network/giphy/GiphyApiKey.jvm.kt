package com.metoly.metochat.core.network.giphy

import com.metoly.metochat.core.network.SupabaseBuildConfig

internal actual fun giphyApiKeyFromBuildConfig(): String = SupabaseBuildConfig.GIPHY_API_KEY_DESKTOP
