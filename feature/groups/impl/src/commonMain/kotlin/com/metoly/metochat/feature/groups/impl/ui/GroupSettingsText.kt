@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.runtime.Composable
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_admin_count_many
import com.metoly.metochat.feature.groups.impl.resources.groups_admin_count_one
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_many
import com.metoly.metochat.feature.groups.impl.resources.groups_member_count_one
import com.metoly.metochat.feature.groups.impl.resources.groups_members_preview_more
import com.metoly.metochat.feature.groups.impl.resources.groups_members_preview_one_more
import com.metoly.metochat.feature.groups.impl.resources.groups_mute_always
import com.metoly.metochat.feature.groups.impl.resources.groups_mute_eight_hours
import com.metoly.metochat.feature.groups.impl.resources.groups_mute_one_hour
import com.metoly.metochat.feature.groups.impl.resources.groups_mute_one_week
import com.metoly.metochat.feature.groups.impl.resources.groups_you
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/* The words of the group settings: counts, the member preview line and the mute durations. */

/** "You, Riley Chen, Sana Patel and 5 others": the first few members, the signed-in user as "You". */
@Composable
internal fun membersPreview(dialog: GroupDialogUi.Manage): String {
    val you = stringResource(Res.string.groups_you)
    val shown = dialog.members.take(MEMBER_PREVIEW_COUNT).map { member ->
        if (member.id == dialog.currentUserId) you else member.title
    }
    val joined = shown.joinToString(separator = ", ")
    return when (val rest = dialog.members.size - shown.size) {
        0 -> joined
        1 -> stringResource(Res.string.groups_members_preview_one_more, joined)
        else -> stringResource(Res.string.groups_members_preview_more, joined, rest)
    }
}

@Composable
internal fun memberCountText(count: Int): String = if (count == 1) {
    stringResource(Res.string.groups_member_count_one)
} else {
    stringResource(Res.string.groups_member_count_many, count)
}

@Composable
internal fun adminCountText(count: Int): String = if (count == 1) {
    stringResource(Res.string.groups_admin_count_one)
} else {
    stringResource(Res.string.groups_admin_count_many, count)
}

internal fun MuteDuration.label(): StringResource = when (this) {
    MuteDuration.OneHour -> Res.string.groups_mute_one_hour
    MuteDuration.EightHours -> Res.string.groups_mute_eight_hours
    MuteDuration.OneWeek -> Res.string.groups_mute_one_week
    MuteDuration.Always -> Res.string.groups_mute_always
}

private const val MEMBER_PREVIEW_COUNT = 3
