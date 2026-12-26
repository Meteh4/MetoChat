<!--suppress SpellCheckingInspection -->
# ADR 0019: People sheets — create group, new chat and add friend in the tile language

- **Status:** Accepted
- **Date:** 2026-10-14

## Context

After the profile tab ([ADR 0017](0017-profile-editing.md)) and the group settings
([ADR 0018](0018-group-settings.md)) had settled the app's settings language — captioned groups of
`MetoSettingTile`s, glass sheets with a title and a quieter subtitle, and one primary button at the
bottom — three sheets still spoke the older one. Those were *Create a group* (Groups tab), *New chat*,
and *Add friend* (both from the conversations list, `feature:contacts`). They listed people as plain
`UserListItem` rows in Material surfaces, confirmed a choice with a second summary card, and each
framed itself differently (80 % height here, 88 % there; `Spacer`s instead of a spaced column).

## Decisions

### 1. A person is a tile (`UserTile`)

`core:ui` gains `UserTile`: `MetoSettingTile` with a `MetoAvatar` in the `leading` slot, titled with
the person's display name (the handle when there is none) and the handle underneath. Every list of
people in the three sheets — friends to pick, members, the user a search found, incoming requests,
and the signed-in user's own row — is this tile, so people and settings read as one list. The shimmer
stand-in is `UserTilePlaceholder` (the same tile with nobody in it).

### 2. A choice is the tile itself

`MetoSettingTile` gains `selected: Boolean?` and `role: Role`. A tile that is a choice carries
`selectable` / `toggleable` semantics instead of a button's, the chosen one is lit faintly in
`primary` under its content, and the control at its end (`MetoRadioButton`, `MetoCheckbox`) is shown
with `onClick = null` — the tile answers the tap, the control only tells. The *New chat* sheet no
longer needs a summary card for the selected friend: the lit tile and the button's label ("Chat with
Alex") say it.

### 3. The groups dialogs remember who was picked, not only which id

`GroupsLocalDialog.Create.selectedFriends` and `Manage.selectedFriends` are `Map<String, GroupFriendUi>`
(insertion-ordered) rather than `Set<String>`: a friend picked from one search stays known after the
next search replaces the list, so the sheet can show the picks as a strip of avatars
(`SelectedFriendsStrip`) above the list and each chip removes its friend. `GroupDialogUi` keeps
`selectedFriendIds` (the keys) for the tiles and adds `selectedFriends` (the values) for the strip.

### 4. A group can be born with a photo

`GroupsLocalDialog.Create.photo: LocalFile?` holds the picked file; `GroupPhotoSelected` fills it
when the create dialog is open (and still saves straight away for an open group). `create()` makes
the group, then uploads the photo with the existing `UpdateGroupPhotoUseCase`; a failed upload is
reported (`ShowGroupError`) and the chat opens all the same — the photo can be set again from the
group's settings. No new RPC, no new migration. The sheet shows the photo in the same
`MetoEditableAvatar`, at the same size, as the profile and the group's settings, with the name
field under it. A compact variant beside the name was tried first and dropped because a 32dp glass
button on a 72dp photo read as a different control, and its 48dp touch target had nowhere to go.

### 5. Add friend starts with your own username

`AddFriendViewModel` observes the current profile (`ObserveCurrentUserProfileUseCase`) and the sheet
opens with a "Your username" tile that copies it to the clipboard (`plainTextClipEntry`; the system's
own confirmation on Android 13+, a toast elsewhere). Friends find each other by exact username, so
handing one's own out is the first step of adding a friend, and the sheet now says so.

### 6. One frame for the contacts sheets

`ContactsSheetLayout` takes the group sheets' frame: 88 % height, the form width on wide screens, a
column of parts `MetoSpacing.sm` apart, the header's title and subtitle; `ContactsSectionHeader` is
the captioned group label with an optional count pill. The *Add friend* sheet is one `LazyColumn`
of captioned parts so it scrolls under the keyboard as a whole.

## Consequences

- `UserListItem` remains for the conversations list, which still titles a row with the handle;
  bringing it to `UserTile` and the display name is a separate decision.
- The friend picker is one composable (`GroupFriendPicker`) for both the creation sheet and the
  members page; `GroupsViewModel`'s mappers and local state moved to `GroupsUiMappers.kt` /
  `GroupsLocalState.kt`.
- Outgoing requests (a "Sent" list with cancellation) need a new RPC and table read; left as a proposal.
