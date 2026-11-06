@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.isKeyboardOpen
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.keyboard.softwareKeyboardCanDismiss
import com.metoly.metochat.core.designsystem.resources.Res
import com.metoly.metochat.core.designsystem.resources.designsystem_hide_keyboard
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The round glass button that puts the software keyboard away: the chat's button, promoted from
 * `feature:chat:impl` so the screens where a drag cannot help can share it (R-COMP-2). A number pad
 * has no return key to press, and a chat shorter than a screen has nothing to scroll, so neither has
 * another way out.
 *
 * The screens whose field floats over a photo — the media viewer and the media editor caption — do
 * not use it: their content already has a tap, so they dismiss with that
 * ([rememberTapToDismissKeyboard]) instead of a button over the picture.
 *
 * Shown while the keyboard is up ([keyboardIsOpen]) and the platform has no system dismissal of its
 * own ([softwareKeyboardCanDismiss]: iOS only — Android's back button closes it and its editing
 * toolbar sits over the keyboard already, desktop has no soft keyboard). Tapping it runs the app's one dismissal — focus cleared, then the IME
 * hidden — so the field never keeps a caret behind a closed keyboard.
 *
 * @param keyboardIsOpen The state the button appears with. Callers that own focus tracking pass
 *   their own flag (the chat composer's field focus); the default reads the platform.
 * @param onDismiss The dismissal. The default runs the shared one; a caller with its own composer
 *   passes the same call it makes for its back gesture, so every way out of the keyboard agrees.
 */
@Composable
public fun MetoHideKeyboardButton(
    modifier: Modifier = Modifier,
    tint: Color? = null,
    keyboardIsOpen: Boolean = isKeyboardOpen(),
    onDismiss: (() -> Unit)? = null,
) {
    val motion = MaterialTheme.motionScheme
    val dismiss = onDismiss ?: rememberKeyboardDismisser()
    AnimatedVisibility(
        visible = keyboardIsOpen && softwareKeyboardCanDismiss,
        enter = fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec()),
        exit = fadeOut(motion.defaultEffectsSpec()) + scaleOut(motion.defaultSpatialSpec()),
        modifier = modifier,
    ) {
        MetoGlassFab(onClick = dismiss, shape = CircleShape) {
            Icon(
                painter = painterResource(MetoIcons.KeyboardHide),
                contentDescription = stringResource(Res.string.designsystem_hide_keyboard),
                tint = tint ?: LocalContentColor.current,
            )
        }
    }
}
