@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.friend.FriendshipState
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.isVisual
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.TimeZone

internal fun UserProfile.toContactProfileUi(): ContactProfileUi = ContactProfileUi(
    userId = id.value,
    displayName = displayName?.takeIf { it.isNotBlank() },
    handle = "@$username",
    avatarUrl = avatarUrl,
    bio = bio?.takeIf { it.isNotBlank() },
)

/** The photos and videos of the chat: how many are known, and the newest few for the strip. */
internal fun ConversationMedia.toContactMediaUi(): ContactMediaUi {
    val visual = items.filter { it.file.isVisual }
    return ContactMediaUi(
        recent = visual.take(RECENT_MEDIA_COUNT).map { item ->
            ContactMediaThumbUi(
                clientId = item.clientId.value,
                position = item.position,
                source = when (val file = item.file) {
                    is MediaFile.Photo -> file.image.source
                    is MediaFile.Video -> file.video.thumbnail
                    is MediaFile.Voice, is MediaFile.Audio -> null
                },
                isVideo = item.file is MediaFile.Video,
            )
        }.toImmutableList(),
        count = visual.size,
        hasMore = hasOlderMessages,
        isLoaded = isLoaded,
    )
}

/** Thumbnails under the media tile: a row of them, the rest behind "see all". */
private const val RECENT_MEDIA_COUNT = 8

internal fun FriendshipState.toUi(): RelationshipUi = when (this) {
    FriendshipState.None -> RelationshipUi.None
    FriendshipState.RequestSent -> RelationshipUi.RequestSent
    is FriendshipState.RequestReceived -> RelationshipUi.RequestReceived
    FriendshipState.Friends -> RelationshipUi.Friends
}

/** Until when a mute lasts: for good, a time today, or a time on a day; `null` once it is over. */
internal fun Instant.toMuteEndUi(now: Instant): MuteEndUi? {
    if (this <= now) return null
    if (MuteDuration.isForever(this)) return MuteEndUi.Forever
    val timeZone = TimeZone.currentSystemDefault()
    val today = MetoDateTimeFormatter.localDate(now, timeZone)
    val day = MetoDateTimeFormatter.localDate(this, timeZone)
    val time = MetoDateTimeFormatter.time(this, timeZone)
    if (day == today) return MuteEndUi.Today(time)
    return MuteEndUi.OnDay(MetoDateTimeFormatter.messageDay(day, today), time)
}

/** The groups among [this] that [userId] is a member of, as the list shows them. */
internal fun List<ConversationPreview>.inCommonWith(userId: UserId): ImmutableList<CommonGroupUi> = this
    .filter { group -> group.kind == ConversationKind.Group && group.participants.any { it.profile.id == userId } }
    .map { group ->
        CommonGroupUi(
            conversationId = group.id.value,
            title = group.title.orEmpty(),
            photoPath = group.groupPhotoPath,
            photoInline = group.groupPhotoInline,
            memberCount = group.participants.size,
        )
    }
    .toImmutableList()
