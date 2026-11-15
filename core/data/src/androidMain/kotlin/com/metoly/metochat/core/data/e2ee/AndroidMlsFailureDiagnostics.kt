@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.MlsCoreInitializationFailure
import com.metoly.metochat.core.crypto.MlsCoreInitializationResult
import uniffi.metochat_mls_core.MlsNativeOutgoingException
import uniffi.metochat_mls_core.MlsNativeReceiveException
import uniffi.metochat_mls_core.MlsRecoveryStateException
import uniffi.metochat_mls_core.MlsStorageBridgeException

/** Maps payload-free generated native errors to the stable local diagnostic vocabulary. */
internal fun Throwable.androidMlsFailureCode(): MlsFailureCode = when (this) {
    is MlsNativeOutgoingException.InvalidInput -> MlsFailureCode.InvalidInput
    is MlsNativeOutgoingException.ProviderUnavailable -> MlsFailureCode.ProviderUnavailable
    is MlsNativeOutgoingException.GroupUnavailable -> MlsFailureCode.GroupUnavailable
    is MlsNativeOutgoingException.GroupDeleted -> MlsFailureCode.GroupDeleted
    is MlsNativeOutgoingException.GroupStateMissing -> MlsFailureCode.GroupStateMissing
    is MlsNativeOutgoingException.CredentialUnavailable -> MlsFailureCode.CredentialUnavailable
    is MlsNativeOutgoingException.OwnLeafMissing -> MlsFailureCode.OwnLeafMissing
    is MlsNativeOutgoingException.SigningKeyMissing -> MlsFailureCode.SigningKeyMissing
    is MlsNativeOutgoingException.GroupAlreadyExists -> MlsFailureCode.GroupAlreadyExists
    is MlsNativeOutgoingException.WrongGroup -> MlsFailureCode.WrongGroup
    is MlsNativeOutgoingException.MessageInvalid -> MlsFailureCode.MessageInvalid
    is MlsNativeOutgoingException.OperationUnavailable -> MlsFailureCode.OperationUnavailable
    is MlsNativeOutgoingException.InternalFailure -> MlsFailureCode.InternalFailure

    is MlsNativeReceiveException.InvalidInput -> MlsFailureCode.InvalidInput
    is MlsNativeReceiveException.ProviderUnavailable -> MlsFailureCode.ProviderUnavailable
    is MlsNativeReceiveException.GroupUnavailable -> MlsFailureCode.GroupUnavailable
    is MlsNativeReceiveException.MessageInvalid -> MlsFailureCode.MessageInvalid
    is MlsNativeReceiveException.UnsupportedContent -> MlsFailureCode.UnsupportedContent
    is MlsNativeReceiveException.OperationUnavailable -> MlsFailureCode.OperationUnavailable
    is MlsNativeReceiveException.InternalFailure -> MlsFailureCode.InternalFailure

    is MlsRecoveryStateException.InvalidInput -> MlsFailureCode.InvalidInput
    is MlsRecoveryStateException.Unavailable -> MlsFailureCode.StorageUnavailable
    is MlsRecoveryStateException.Corrupt -> MlsFailureCode.StorageCorrupt
    is MlsRecoveryStateException.InternalFailure -> MlsFailureCode.InternalFailure

    is MlsStorageBridgeException.Unavailable -> MlsFailureCode.StorageUnavailable
    is MlsStorageBridgeException.InvalidInput -> MlsFailureCode.StorageInvalidInput
    is MlsStorageBridgeException.Corrupt -> MlsFailureCode.StorageCorrupt

    else -> mlsFailureCode()
}

/** Initialization failures are already typed by the Android native-core gate. */
internal fun MlsCoreInitializationResult.failureCode(): MlsFailureCode? = when (this) {
    is MlsCoreInitializationResult.Ready -> null
    is MlsCoreInitializationResult.Failed -> when (failure) {
        MlsCoreInitializationFailure.NativeLibraryUnavailable -> MlsFailureCode.NativeLibraryUnavailable
        MlsCoreInitializationFailure.BindingContractMismatch -> MlsFailureCode.BindingContractMismatch
        is MlsCoreInitializationFailure.AbiVersionMismatch -> MlsFailureCode.AbiVersionMismatch
        MlsCoreInitializationFailure.InitializationFailed -> MlsFailureCode.InternalFailure
    }
}
