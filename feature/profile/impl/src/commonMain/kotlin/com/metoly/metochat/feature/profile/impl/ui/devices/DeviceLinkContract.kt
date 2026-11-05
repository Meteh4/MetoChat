@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class DeviceLinkUiState(
    val phase: DeviceLinkPhase = DeviceLinkPhase.Idle,
    val canScan: Boolean = false,
    val qrSize: Int? = null,
    val qrDarkModules: ImmutableList<Int>? = null,
    val failure: DeviceLinkFailure? = null,
)

@Serializable
internal enum class DeviceLinkPhase {
    Idle,
    ScanPrompt,
    Scanning,
    AwaitingConfirmation,
    CreatingRequest,
    WaitingForApproval,
    Authorizing,
    Complete,
    Failed,
}

@Serializable
internal enum class DeviceLinkFailure {
    InvalidCode,
    Expired,
    TransferFailed,
    ScannerUnavailable,
    PermissionDenied,
}

@Serializable
internal sealed interface DeviceLinkAction {
    @Serializable
    data object Opened : DeviceLinkAction

    @Serializable
    data object RetryClicked : DeviceLinkAction

    @Serializable
    data class ScanClicked(
        val accentArgb: Long,
        val title: String,
        val subtitle: String,
        val cancelLabel: String,
    ) : DeviceLinkAction

    @Serializable
    data class CodeScanned(val value: String) : DeviceLinkAction

    @Serializable
    data object ConfirmShareClicked : DeviceLinkAction

    @Serializable
    data object ScanCancelled : DeviceLinkAction

    @Serializable
    data object ScanPermissionDenied : DeviceLinkAction

    @Serializable
    data object ScanUnavailable : DeviceLinkAction

    @Serializable
    data object Dismissed : DeviceLinkAction
}

@Serializable
internal sealed interface DeviceLinkEffect {
    @Serializable
    data object TargetLinked : DeviceLinkEffect

    @Serializable
    data object SourceAuthorized : DeviceLinkEffect
}

@Serializable
internal enum class DeviceLinkCompletion {
    Target,
    Source,
}
