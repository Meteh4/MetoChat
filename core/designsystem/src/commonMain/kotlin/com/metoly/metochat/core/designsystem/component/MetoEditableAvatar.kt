package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.matchParentSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.painterResource

/** The pencil's share of the button's diameter (20dp on the 40dp button). */
private const val PENCIL_FRACTION = 0.5f

/** The busy ring's share of the button's diameter (16dp on the 40dp button). */
private const val BUSY_RING_FRACTION = 0.4f

/** How far inside the photo's rim the button's centre sits, as a share of the button's diameter. */
private const val BUTTON_RIM_INSET = 0.1f

private const val SQRT_2 = 1.4142135f

/**
 * The signed-in user's profile photo with the control that changes it: the [avatar] at [size]
 * and, sitting over the photo's bottom-end rim, a round glass button with a pencil. The glass
 * refracts the photo under it — the avatar is captured as a backdrop of its own (R-COMP-42) and
 * the button is its sibling, the one arrangement in which glass shows what lies behind it
 * (R-COMP-22); where nothing lies behind it (outside the circle) it is the theme surface. The
 * button is tinted like the app's other floating chrome ([MetoGlassDefaults.chromeTint]) so the
 * pencil stays legible over bright photos, and it swells and lights up under the finger like
 * every [MetoGlassIconButton].
 *
 * The avatar itself is a content slot so the image loader stays in `core:ui` (R-COMP-3); it is
 * given the diameter to draw at.
 *
 * States: enabled (the pencil), busy (a photo is being uploaded or removed: the pencil swaps for
 * a small progress ring and the button does not respond; the photo stays as it was until the
 * change is confirmed) and disabled (muted, no response).
 *
 * @param onEditClick The user asked to change the photo (the caller opens its choices).
 * @param editContentDescription What the button does, for screen readers ("Change profile photo").
 * @param size The avatar's diameter; the default is 1.5 × the 96dp profile header avatar.
 * @param editButtonSize The button's visual diameter (its pencil scales with it); pass the compact
 * token along with [MetoSpacing.compactEditableAvatarSize] so the button does not swallow a small
 * photo. Whatever the two sizes, the button's centre sits on the photo's rim at the bottom-end
 * diagonal, a hair inside it.
 * @param isBusy A change is in flight; see above.
 * @param avatar The avatar to show, drawn at the given diameter (e.g. `MetoAvatar(size = it)`).
 */
@Composable
public fun MetoEditableAvatar(
    onEditClick: () -> Unit,
    editContentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = MetoSpacing.editableAvatarSize,
    editButtonSize: Dp = MetoSpacing.avatarEditButtonSize,
    enabled: Boolean = true,
    isBusy: Boolean = false,
    avatar: @Composable (avatarSize: Dp) -> Unit,
) {
    // The photo is the only thing this glass may refract: a private backdrop, never the page's.
    val backdrop = rememberMetoBackdropState()
    val motion = MaterialTheme.motionScheme

    Box(modifier = modifier.size(size)) {
        Box(modifier = Modifier.matchParentSize().metoBackdropSource(backdrop)) {
            avatar(size)
        }
        // The button is placed by its centre, from the photo's centre out along the diagonal: its
        // box is padded out to the touch target, so aligning the box to the corner would push a
        // small button well inside a small photo.
        val buttonOffset = (size / 2 - editButtonSize * BUTTON_RIM_INSET) / SQRT_2
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            MetoGlassIconButton(
                onClick = onEditClick,
                modifier = Modifier.align(Alignment.Center).offset(x = buttonOffset, y = buttonOffset),
                tint = MetoGlassDefaults.chromeTint,
                enabled = enabled && !isBusy,
                size = editButtonSize,
            ) {
                AnimatedContent(
                    targetState = isBusy,
                    transitionSpec = {
                        val enter = fadeIn(motion.fastEffectsSpec<Float>()) + scaleIn(motion.fastSpatialSpec<Float>())
                        val exit = fadeOut(motion.fastEffectsSpec<Float>()) + scaleOut(motion.fastSpatialSpec<Float>())
                        enter togetherWith exit
                    },
                    label = "metoEditableAvatarBadge",
                ) { busy ->
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(editButtonSize * BUSY_RING_FRACTION),
                            color = LocalContentColor.current,
                            strokeWidth = MetoSpacing.xxs,
                        )
                    } else {
                        Icon(
                            painter = painterResource(MetoIcons.Edit),
                            contentDescription = editContentDescription,
                            modifier = Modifier.size(editButtonSize * PENCIL_FRACTION),
                        )
                    }
                }
            }
        }
    }
}
