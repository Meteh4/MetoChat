package com.metoly.metochat.core.network.giphy

/** Returns the GIPHY key reserved for this application target and chat sticker integration. */
internal expect fun giphyApiKeyFromBuildConfig(): String
