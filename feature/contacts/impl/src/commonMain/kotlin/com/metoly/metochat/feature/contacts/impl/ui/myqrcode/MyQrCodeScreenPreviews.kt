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

@Preview
@Composable
private fun MyQrCodeLightPreview() {
    MyQrCodePreview(darkTheme = false)
}

@Preview
@Composable
private fun MyQrCodeDarkPreview() {
    MyQrCodePreview(darkTheme = true)
}

@Composable
private fun MyQrCodePreview(darkTheme: Boolean) {
    val link = "metochat://user/metoly"
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            MyQrCodeScreen(
                state = MyQrCodeUiState(
                    isLoading = false,
                    displayName = "Meto",
                    handle = "@metoly",
                    link = link,
                    qr = QrCodeEncoder.encode(link).toQrCodeUi(),
                ),
                toastState = rememberMetoToastState(),
                canShare = true,
                onAction = {},
            )
        }
    }
}
