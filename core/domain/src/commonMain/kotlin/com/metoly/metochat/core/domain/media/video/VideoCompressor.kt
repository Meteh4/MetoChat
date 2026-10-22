@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.video

/**
 * Whether this device can rewrite a video on its way out (ADR 0028, ADR 0043): keep a part of it,
 * leave its sound out, and reduce its picture to the chosen quality level.
 *
 * Every phone can (Media3 Transformer, AVFoundation). The Desktop can when a local `ffmpeg` is
 * found there (`JvmVideoTranscoder`); without one it sends videos exactly as they were picked,
 * which the media editor says out loud and the sender limit accounts for
 * ([com.metoly.metochat.core.domain.media.usecase.CompressVideoUseCase.maxSourceBytes]).
 *
 * `true` here means the platform has the tools, not that a particular video will come out smaller:
 * a build without an H.264 encoder, an HDR picture and a full disk each end with their own words
 * at send time rather than a silent degrade (ADR 0043 §3).
 */
public interface VideoCompressor {

    /** `false` where videos leave the device as they were picked: no trim, no mute, no reduction. */
    public val isSupported: Boolean
}

/** Devices without any video encoder: videos are sent as picked. */
public object NoVideoCompressor : VideoCompressor {
    override val isSupported: Boolean = false
}
