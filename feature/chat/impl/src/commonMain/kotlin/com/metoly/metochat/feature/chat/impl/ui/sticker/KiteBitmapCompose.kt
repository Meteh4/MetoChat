@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.ui.graphics.ImageBitmap
import io.github.yuroyami.imagekodec.KiteBitmap

/** Converts one decoded frame to the Compose bitmap implementation for the active platform. */
internal expect fun KiteBitmap.toComposeImageBitmap(): ImageBitmap
