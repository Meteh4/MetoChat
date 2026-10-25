@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.qr.QrCodeEncoder
import com.metoly.metochat.core.domain.invite.UserInviteLink
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Produces the signed-in user's canonical invite link and its platform-independent QR symbol. */
internal class MyQrCodeViewModel(observeCurrentUserProfile: ObserveCurrentUserProfileUseCase) : ViewModel() {

    private val _effects = Channel<MyQrCodeEffect>(Channel.BUFFERED)
    val effects: Flow<MyQrCodeEffect> = _effects.receiveAsFlow()

    val state: StateFlow<MyQrCodeUiState> = observeCurrentUserProfile()
        .map { profile ->
            // Null is a completed repository snapshot with no usable profile. Loading is modelled
            // separately by onStart, so an offline/missing profile can never leave an endless spinner.
            if (profile == null) return@map MyQrCodeUiState(isLoading = false)
            val link = UserInviteLink.build(profile.username)
            if (link == null) {
                MyQrCodeUiState(isLoading = false)
            } else {
                MyQrCodeUiState(
                    isLoading = false,
                    displayName = profile.displayName,
                    handle = "@${profile.username}",
                    link = link,
                    qr = QrCodeEncoder.encode(link).toQrCodeUi(),
                )
            }
        }
        .onStart { emit(MyQrCodeUiState(isLoading = true)) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = MyQrCodeUiState(),
        )

    fun onAction(action: MyQrCodeAction) {
        val link = state.value.link
        if (link == null) {
            send(MyQrCodeEffect.LinkUnavailable)
            return
        }
        when (action) {
            MyQrCodeAction.CopyLinkClicked -> send(MyQrCodeEffect.CopyLink(link))
            MyQrCodeAction.ShareLinkClicked -> send(MyQrCodeEffect.ShareLink(link))
        }
    }

    private fun send(effect: MyQrCodeEffect) {
        viewModelScope.launch { _effects.send(effect) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS: Long = 5_000L
    }
}
