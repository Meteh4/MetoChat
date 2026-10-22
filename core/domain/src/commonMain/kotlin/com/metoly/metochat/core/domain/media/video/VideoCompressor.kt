@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.video

/**
 * Whether this device can rewrite a video on its way out (ADR 0028, ADR 0044): keep a part of it,
 * leave its sound out, and reduce its picture to the chosen quality level.
 *
 * Every phone can (Media3 Transformer, AVFoundation). The Desktop cannot: the JDK has no video
 * toolkit, and the app bundles none, so a desktop video leaves exactly as it was picked — within
 * the file limit — and the media editor says so before the send (ADR 0044), with the limit
 * accounted for by [com.metoly.metochat.core.domain.media.usecase.CompressVideoUseCase.maxSourceBytes].
 */
public interface VideoCompressor {

    /** `false` where videos leave the device as they were picked: no trim, no mute, no reduction. */
    public val isSupported: Boolean
}

/** Devices without any video encoder: videos are sent as picked. */
public object NoVideoCompressor : VideoCompressor {
    override val isSupported: Boolean = false
}
