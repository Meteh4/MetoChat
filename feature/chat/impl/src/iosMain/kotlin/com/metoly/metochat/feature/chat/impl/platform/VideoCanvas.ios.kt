@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import io.github.kdroidfilter.composemediaplayer.DefaultVideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCClass
import kotlinx.cinterop.cValue
import platform.AVFoundation.AVLayerVideoGravityResize
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerLayer
import platform.CoreGraphics.CGRect
import platform.Foundation.NSCoder
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewMeta

/**
 * The iOS video canvas (ADR 0031). The library's `VideoPlayerSurface` sizes its canvas from
 * `VideoPlayerState.aspectRatio`, and its iOS state computes that **once** — a `val` initialized
 * from the 16:9 default — and never again when the video's size lands: every video that is not
 * 16:9 is drawn into a 16:9 canvas and letterboxed *inside it*, tiny in the middle of the screen.
 * This canvas sizes itself from the video's live ratio and lets `AVPlayerLayer` fit the frames
 * inside it (`AVLayerVideoGravityResizeAspect`), which is what the Android player does in its
 * canvas: the video's own box, as large as the screen allows.
 *
 * The view is a plain `AVPlayerLayer` host with `userInteractionEnabled` turned off
 * (`UIKitInteropProperties(isInteractive = false)`): it draws the video and nothing else, and
 * every touch — the tap that toggles the chrome, Telephoto's zoom — goes to Compose.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalForeignApi::class)
@Composable
internal actual fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier,
    contentScale: ContentScale,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (playerState.hasMedia) {
            UIKitView(
                factory = {
                    PlayerCanvasView(frame = cValue<CGRect>()).apply {
                        backgroundColor = UIColor.blackColor
                        clipsToBounds = true
                    }
                },
                modifier = Modifier.aspectRatio(liveVideoAspectRatio(playerState)),
                update = { view ->
                    view.player = (playerState as? DefaultVideoPlayerState)?.player
                    view.videoGravity = videoGravity(contentScale)
                },
                onRelease = { view -> view.player = null },
                properties = UIKitInteropProperties(isInteractive = false, isNativeAccessibilityEnabled = false),
            )
        }
    }
}

/** How the layer fits its frames inside the canvas, mapped as the library maps [ContentScale]. */
private fun videoGravity(contentScale: ContentScale): String? = when (contentScale) {
    ContentScale.Crop,
    ContentScale.FillHeight,
    ContentScale.FillWidth,
    -> AVLayerVideoGravityResizeAspectFill

    ContentScale.FillBounds -> AVLayerVideoGravityResize
    else -> AVLayerVideoGravityResizeAspect
}

/** The library's `PlayerUIView`, which it keeps to itself: an `AVPlayerLayer`'s own view. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class PlayerCanvasView : UIView {
    companion object : UIViewMeta() {
        override fun layerClass(): ObjCClass = AVPlayerLayer
    }

    constructor(frame: CValue<CGRect>) : super(frame)

    constructor(coder: NSCoder) : super(coder)

    var player: AVPlayer?
        get() = (layer as? AVPlayerLayer)?.player
        set(value) {
            (layer as? AVPlayerLayer)?.player = value
        }

    var videoGravity: String?
        get() = (layer as? AVPlayerLayer)?.videoGravity
        set(value) {
            (layer as? AVPlayerLayer)?.videoGravity = value
        }
}
