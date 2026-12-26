@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.avatar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import org.jetbrains.compose.resources.painterResource

/** The same full-screen, zoomable photo for a contact and the signed-in user's profile.
 * The dark background, fitted photo and glass close button follow the chat avatar viewer.
 * Tap the background or close button, or use the system back action, to dismiss. */
@Composable
public fun MetoAvatarViewer(
    url: String,
    closeContentDescription: String,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val backdrop = rememberMetoBackdropState()
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            // The photo is the backdrop of the glass button over it (R-COMP-42).
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .metoBackdropSource(backdrop)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    )
                    .zoomable(rememberZoomableState()),
            )
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                MetoGlassIconButton(
                    onClick = onClose,
                    tint = MetoGlassDefaults.chromeTint,
                    modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(MetoSpacing.sm),
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Close),
                        contentDescription = closeContentDescription,
                    )
                }
            }
        }
    }
}
