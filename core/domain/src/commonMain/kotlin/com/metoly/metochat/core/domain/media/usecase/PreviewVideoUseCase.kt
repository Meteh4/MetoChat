@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.video.VideoPreview
import com.metoly.metochat.core.domain.media.video.VideoToolkit

/**
 * Reads a picked video for the media editor's video tools: its facts and frames for the trim strip
 * (ADR 0028). Where it cannot, the editor shows what is left to say — the size that will be sent
 * (ADR 0044).
 */
public class PreviewVideoUseCase(private val toolkit: VideoToolkit) {

    /** `false` where videos can be neither trimmed, muted nor compressed: the editor hides the tools. */
    public val isSupported: Boolean get() = toolkit.isSupported

    public suspend operator fun invoke(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview =
        if (toolkit.isSupported) toolkit.preview(uri, frameCount, frameMaxDimension) else VideoPreview.Empty
}
