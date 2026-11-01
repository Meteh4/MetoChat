@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.serialization.Serializable

/** A receipt only reports a native join; it never activates application messages on its own. */
@Serializable
internal sealed interface MlsInitialJoinOutcome {
    @Serializable data class Acknowledged(val conversationId: String) : MlsInitialJoinOutcome
    @Serializable data class ReceiptPending(val conversationId: String) : MlsInitialJoinOutcome
    @Serializable data object NoWelcome : MlsInitialJoinOutcome
    @Serializable data object RemoteUnavailable : MlsInitialJoinOutcome
    @Serializable data object InvalidEnvelope : MlsInitialJoinOutcome
    @Serializable data object NativeStoreUnavailable : MlsInitialJoinOutcome
    @Serializable data object NativeRejected : MlsInitialJoinOutcome
    @Serializable data object SessionChanged : MlsInitialJoinOutcome
}
