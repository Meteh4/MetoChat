@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.signin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoGlassSheet
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoStarBackdrop
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme

@Preview(name = "README — Sign in", widthDp = 392, heightDp = 852)
@Composable
private fun SignInReadmePreview() {
    MetoChatTheme(darkTheme = false) {
        val backdrop = rememberMetoBackdropState()
        Box(modifier = Modifier.fillMaxSize()) {
            MetoStarBackdrop(state = backdrop)
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                MetoGlassSheet {
                    SignInScreen(
                        state = SignInUiState(),
                        onAction = {},
                        onNavigateToSignUp = {},
                        onNavigateToForgotPassword = {},
                    )
                }
            }
        }
    }
}
