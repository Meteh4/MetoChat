@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * The QR matrix as a stable, serializable UI model. Only the indices of dark modules are kept, so
 * the model is small, has no unstable `BooleanArray`, and can be drawn in one pass.
 */
@Immutable
@Serializable
internal data class QrCodeUi(val size: Int, val darkModules: ImmutableList<Int>)

@Immutable
@Serializable
internal data class MyQrCodeUiState(
    val isLoading: Boolean = true,
    val displayName: String? = null,
    val handle: String? = null,
    val link: String? = null,
    val qr: QrCodeUi? = null,
)

@Serializable
internal sealed interface MyQrCodeAction {
    @Serializable
    data object CopyLinkClicked : MyQrCodeAction

    @Serializable
    data object ShareLinkClicked : MyQrCodeAction
}

@Serializable
internal sealed interface MyQrCodeEffect {
    @Serializable
    data class CopyLink(val link: String) : MyQrCodeEffect

    @Serializable
    data class ShareLink(val link: String) : MyQrCodeEffect

    /** The signed-in profile has no valid username, so no invite can be produced. */
    @Serializable
    data object LinkUnavailable : MyQrCodeEffect
}
