@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.serialization.Serializable

/** None of these results activates MLS messaging or permits plaintext fallback. */
@Serializable
internal sealed interface MlsInitialGroupOutcome {
    @Serializable data class Published(val bootstrapId: String) : MlsInitialGroupOutcome
    @Serializable data object IncompleteRoster : MlsInitialGroupOutcome
    @Serializable data object UntrustedDirectory : MlsInitialGroupOutcome
    /** A directory RPC failure is not proof that a participant has no enrolled device. */
    @Serializable data object RemoteUnavailable : MlsInitialGroupOutcome
    @Serializable data object PackageUnavailable : MlsInitialGroupOutcome
    @Serializable data object NativeStoreUnavailable : MlsInitialGroupOutcome
    @Serializable data object SessionChanged : MlsInitialGroupOutcome
    @Serializable data object RetryExactWire : MlsInitialGroupOutcome
    @Serializable data object PublicationConflict : MlsInitialGroupOutcome
}
