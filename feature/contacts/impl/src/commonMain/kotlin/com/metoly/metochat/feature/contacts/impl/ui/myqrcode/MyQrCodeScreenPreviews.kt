@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.common.qr.QrCodeEncoder
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme

@Preview(name = "My QR · ready · light")
@Composable
private fun MyQrCodeLightPreview() {
    MyQrCodePreview(darkTheme = false, state = readyState())
}

@Preview(name = "My QR · ready · dark")
@Composable
private fun MyQrCodeDarkPreview() {
    MyQrCodePreview(darkTheme = true, state = readyState())
}

@Preview(name = "My QR · compact · 200% text", widthDp = 320, heightDp = 480, fontScale = 2f)
@Composable
private fun MyQrCodeLargeTextPreview() {
    MyQrCodePreview(darkTheme = false, state = readyState())
}

@Preview(name = "My QR · loading")
@Composable
private fun MyQrCodeLoadingPreview() {
    MyQrCodePreview(darkTheme = false, state = MyQrCodeUiState())
}

@Preview(name = "My QR · unavailable")
@Composable
private fun MyQrCodeUnavailablePreview() {
    MyQrCodePreview(darkTheme = false, state = MyQrCodeUiState(isLoading = false))
}

private fun readyState(): MyQrCodeUiState {
    val link = "metochat://user/metoly"
    return MyQrCodeUiState(
        isLoading = false,
        displayName = "Meto",
        handle = "@metoly",
        link = link,
        qr = QrCodeEncoder.encode(link).toQrCodeUi(),
    )
}

@Composable
private fun MyQrCodePreview(darkTheme: Boolean, state: MyQrCodeUiState) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            MyQrCodeScreen(
                state = state,
                toastState = rememberMetoToastState(),
                canShare = true,
                onAction = {},
            )
        }
    }
}
