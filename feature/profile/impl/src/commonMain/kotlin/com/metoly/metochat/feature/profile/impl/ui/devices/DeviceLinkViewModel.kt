@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.qr.QrCodeEncoder
import com.metoly.metochat.core.domain.message.usecase.DeviceLinkUseCase
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Profile's explicit, short-lived device-link flow (ADR 0052). */
internal class DeviceLinkViewModel(
    private val linkDevice: DeviceLinkUseCase,
    private val scanner: QrCodeScanner,
) : ViewModel() {

    private val _state = MutableStateFlow(DeviceLinkUiState(canScan = scanner.isAvailable))
    val state: StateFlow<DeviceLinkUiState> = _state.asStateFlow()

    private val _effects = Channel<DeviceLinkEffect>(Channel.BUFFERED)
    val effects: Flow<DeviceLinkEffect> = _effects.receiveAsFlow()

    private var work: Job? = null
    private var pendingCode: String? = null

    fun onAction(action: DeviceLinkAction) {
        when (action) {
            DeviceLinkAction.Opened -> open()
            DeviceLinkAction.RetryClicked -> {
                work?.cancel()
                _state.value = DeviceLinkUiState(canScan = scanner.isAvailable)
                open()
            }
            is DeviceLinkAction.ScanClicked -> startScan(action)
            is DeviceLinkAction.CodeScanned -> requestConfirmation(action.value)
            DeviceLinkAction.ConfirmShareClicked -> authorizePendingCode()
            DeviceLinkAction.ScanCancelled -> _state.update { it.copy(phase = DeviceLinkPhase.ScanPrompt) }
            DeviceLinkAction.ScanPermissionDenied -> _state.update {
                it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.PermissionDenied)
            }
            DeviceLinkAction.ScanUnavailable -> _state.update {
                it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.ScannerUnavailable)
            }
            DeviceLinkAction.Dismissed -> cancel()
        }
    }

    private fun open() {
        if (_state.value.phase != DeviceLinkPhase.Idle) return
        if (scanner.isAvailable) {
            _state.update { it.copy(phase = DeviceLinkPhase.ScanPrompt, canScan = true) }
        } else {
            createRequestAndWait()
        }
    }

    private fun startScan(action: DeviceLinkAction.ScanClicked) {
        if (!scanner.isAvailable || _state.value.phase != DeviceLinkPhase.ScanPrompt) return
        _state.update { it.copy(phase = DeviceLinkPhase.Scanning, failure = null) }
        val callback = object : QrCodeScannerCallback {
            override fun onCode(value: String) = onAction(DeviceLinkAction.CodeScanned(value))
            override fun onCancelled() = onAction(DeviceLinkAction.ScanCancelled)
            override fun onPermissionDenied() = onAction(DeviceLinkAction.ScanPermissionDenied)
            override fun onUnavailable() = onAction(DeviceLinkAction.ScanUnavailable)
        }
        runCatching {
            scanner.startScan(
                accentArgb = action.accentArgb,
                title = action.title,
                subtitle = action.subtitle,
                cancelLabel = action.cancelLabel,
                callback = callback,
            )
        }.onFailure { onAction(DeviceLinkAction.ScanUnavailable) }
    }

    private fun requestConfirmation(code: String) {
        if (_state.value.phase != DeviceLinkPhase.Scanning) return
        if (!code.startsWith(DEVICE_LINK_PREFIX) || code.length > MAX_QR_PAYLOAD_LENGTH) {
            _state.update { it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.InvalidCode) }
            return
        }
        pendingCode = code
        _state.update { it.copy(phase = DeviceLinkPhase.AwaitingConfirmation, failure = null) }
    }

    private fun authorizePendingCode() {
        if (_state.value.phase != DeviceLinkPhase.AwaitingConfirmation) return
        val code = pendingCode ?: return
        pendingCode = null
        _state.update { it.copy(phase = DeviceLinkPhase.Authorizing, failure = null) }
        work?.cancel()
        work = viewModelScope.launch {
            try {
                linkDevice.authorize(code)
                _state.update { it.copy(phase = DeviceLinkPhase.Complete) }
                _effects.send(DeviceLinkEffect.SourceAuthorized)
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalArgumentException) {
                _state.update { it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.InvalidCode) }
            } catch (_: Exception) {
                _state.update { it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.TransferFailed) }
            }
        }
    }

    private fun createRequestAndWait() {
        _state.update { it.copy(phase = DeviceLinkPhase.CreatingRequest, failure = null) }
        work?.cancel()
        work = viewModelScope.launch {
            try {
                val request = linkDevice.createRequest()
                val qr = QrCodeEncoder.encode(request.payload)
                val darkModules = buildList(qr.size * qr.size / 2) {
                    for (y in 0 until qr.size) for (x in 0 until qr.size) {
                        if (qr[x, y]) add(y * qr.size + x)
                    }
                }.toImmutableList()
                _state.update {
                    it.copy(
                        phase = DeviceLinkPhase.WaitingForApproval,
                        qrSize = qr.size,
                        qrDarkModules = darkModules,
                        failure = null,
                    )
                }
                val linked = linkDevice.awaitAndLink(request)
                if (linked == null) {
                    _state.update { it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.Expired) }
                } else {
                    _state.update { it.copy(phase = DeviceLinkPhase.Complete) }
                    _effects.send(DeviceLinkEffect.TargetLinked)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.update { it.copy(phase = DeviceLinkPhase.Failed, failure = DeviceLinkFailure.TransferFailed) }
            }
        }
    }

    private fun cancel() {
        work?.cancel()
        work = null
        pendingCode = null
        _state.value = DeviceLinkUiState(canScan = scanner.isAvailable)
    }

    private companion object {
        const val DEVICE_LINK_PREFIX = "metochat://device-link/"
        const val MAX_QR_PAYLOAD_LENGTH = 2_048
    }

    override fun onCleared() {
        work?.cancel()
        super.onCleared()
    }
}
