@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_audio
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_camera
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_document
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_location
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_media
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_poll
import com.metoly.metochat.feature.chat.impl.resources.chat_attach_sticker
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The column a choice occupies: the disc's width plus a little room for the caption, so the
 * captions of a row align under their discs.
 */
private val ChoiceColumnWidth = MetoSpacing.touchTarget + MetoSpacing.xxs + MetoSpacing.xxs

/** Delay between the attachment choices popping in, one after another. */
private const val CHOICE_STAGGER_MILLIS = 35L
private const val MAX_CHOICES = 7
private const val CHOICE_ENTER_SCALE = 0.6f
private val ChoiceEnterOffset = 12.dp

/**
 * The composer's attach menu: one button per attachment kind, each lit in that kind's color
 * (`MetoAttachmentColors`) so the row is recognizable at a glance, popping in one after another
 * when the menu opens.
 */
@Composable
internal fun AttachChoices(
    pickers: AttachmentPickers,
    onPickMedia: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickDocuments: () -> Unit,
    onPickAudio: () -> Unit,
    onPickLocation: () -> Unit,
    onPickSticker: () -> Unit,
    onPickPoll: () -> Unit,
    /**
     * Whether the chat can carry a poll. A poll's options are counted by the server, so an
     * end-to-end encrypted chat cannot hold one (ADR 0048 §2.6): the choice is absent there rather
     * than offered and refused after the question has been written.
     */
    canPoll: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val appearance = remember { List(MAX_CHOICES) { Animatable(0f) } }
    val choiceSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(Unit) {
        appearance.forEachIndexed { index, item ->
            launch {
                delay((index * CHOICE_STAGGER_MILLIS).milliseconds)
                item.animateTo(1f, choiceSpec)
            }
        }
    }

    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
        maxItemsInEachRow = 5,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        var index = 0
        AttachChoice(
            icon = MetoIcons.Image,
            label = Res.string.chat_attach_media,
            iconTint = MetoAttachmentColors.Gallery,
            appearance = appearance[index++],
            onClick = onPickMedia,
        )
        if (pickers.takePhoto != null) {
            AttachChoice(
                icon = MetoIcons.PhotoCamera,
                label = Res.string.chat_attach_camera,
                iconTint = MetoAttachmentColors.Camera,
                appearance = appearance[index++],
                onClick = onTakePhoto,
            )
        }
        AttachChoice(
            icon = MetoIcons.Description,
            label = Res.string.chat_attach_document,
            iconTint = MetoAttachmentColors.Document,
            appearance = appearance[index++],
            onClick = onPickDocuments,
        )
        AttachChoice(
            icon = MetoIcons.Audiotrack,
            label = Res.string.chat_attach_audio,
            iconTint = MetoAttachmentColors.Audio,
            appearance = appearance[index++],
            onClick = onPickAudio,
        )
        AttachChoice(
            icon = MetoIcons.LocationOn,
            label = Res.string.chat_attach_location,
            iconTint = MetoAttachmentColors.Location,
            appearance = appearance[index++],
            onClick = onPickLocation,
        )
        AttachChoice(
            icon = MetoIcons.Star,
            label = Res.string.chat_attach_sticker,
            iconTint = MetoAttachmentColors.Sticker,
            appearance = appearance[index++],
            onClick = onPickSticker,
        )
        if (canPoll) {
            AttachChoice(
                icon = MetoIcons.Poll,
                label = Res.string.chat_attach_poll,
                iconTint = MetoAttachmentColors.Poll,
                appearance = appearance[index],
                onClick = onPickPoll,
            )
        }
    }
}

/**
 * One attachment kind: the shared [MetoLabeledIconButton] with the icon and the light of its disc
 * in the kind's color, the faint ring every control wears
 * ([com.metoly.metochat.core.designsystem.theme.MetoBorder]), and a press that shrinks the disc
 * and pops it back, plus this menu's own entrance below.
 *
 * [appearance] goes from 0 to 1 as the choice pops in (read in the layer phase only).
 */
@Composable
private fun AttachChoice(
    icon: DrawableResource,
    label: StringResource,
    iconTint: Color,
    appearance: Animatable<Float, AnimationVector1D>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MetoLabeledIconButton(
        icon = icon,
        label = stringResource(label),
        tint = iconTint,
        onClick = onClick,
        modifier = modifier
            .width(ChoiceColumnWidth)
            .graphicsLayer {
                val progress = appearance.value
                alpha = progress.coerceIn(0f, 1f)
                val scale = CHOICE_ENTER_SCALE + (1f - CHOICE_ENTER_SCALE) * progress
                scaleX = scale
                scaleY = scale
                translationY = (1f - progress) * ChoiceEnterOffset.toPx()
            },
    )
}
