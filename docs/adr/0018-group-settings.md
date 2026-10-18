<!--suppress SpellCheckingInspection -->
# ADR 0018: Group settings — one overview sheet, pages for each change

- **Status:** Accepted
- **Date:** 2026-10-14

## Context

The group management sheet (Groups tab → a group's menu → "Group settings") was a single tall form:
a photo header, an always-editable name field with its own Save button, a members list with role
menus, a friend picker that unfolded in place, and a text-button to leave. It did everything the
group RPCs allow, but in none of the app's own language — no tiles, no lit discs, no glass pencil,
Material rows divided by lines — and it had none of what a member expects of a group's settings in a
chat app: no way to silence the group, no confirmation before removing somebody, no way to take a
photo away again.

The profile tab had meanwhile settled the app's settings language ([ADR 0017](0017-profile-editing.md),
`MetoSettingTile` / `MetoDisclosureRow`, R-COMP-47): an editable avatar, captioned groups of tiles
that open glass sheets, a destructive action set apart. Notifications already had a per-conversation
mute (`set_conversation_muted`, [ADR 0013](0013-notifications.md)) that the chat's own menu used.

## Decisions

### 1. An overview with pages, not one form

`GroupDialogUi.Manage` is one dialog with a `page` (`Overview`, `Photo`, `Name`, `Members`). The
overview (`GroupSettingsSheet`) is the profile tab in miniature: the group photo in a
`MetoEditableAvatar` (administrators; a plain photo for members), the name and "N members · M
administrators", then captioned tiles — *Group*: name (administrators), members; *For you*:
notifications — and, apart from them, "Leave group" in the error colour. Each tile that changes
something opens a sheet of its own **over** the overview (`GroupNameSheet`, `GroupPhotoSheet`,
`GroupMembersSheet`), exactly as the profile does, so a change is one task on one sheet with one
button, and the overview is still there when it is done.

The name is no longer edited in place: the sheet keeps its own draft (`rememberTextFieldState`)
and sends `SaveTitle(title)` once; `ManageTitleChanged` is gone from the contract. Saving closes the
page; a refused save leaves it open with its toast.

### 2. The view model owns the pages, the sheets own their drafts

`OpenSettingsPage` / `CloseSettingsPage` live in the view model with the rest of the dialog state,
so a process death or a rotation brings the same page back and a member can never open a page that
is not theirs (`openSettingsPage` lets a non-administrator open only `Members`). Closing a page also
resets the friend picker (selection and search), so no half-made selection survives a dismissed
sheet. Nothing can be dismissed while a request runs (`isBusy`): the sheets' `confirmValueChange`
and `onDismissRequest` both ask the state first (R-FB-6).

Every group mutation goes through one `mutateGroup(canStart, begin, end, onSuccess, operation)`
so the busy flag, the error toast and the "group vanished meanwhile" case are handled once.

### 3. Destructive steps are confirmed, in dialogs over the sheet

Leaving was already confirmed, but by replacing the whole sheet with an `AlertDialog`
(`GroupDialogUi.ConfirmLeave`), so "Cancel" lost the settings. Both leaving and removing a member
are now flags on the same dialog state (`isLeaveConfirmationVisible`, `pendingRemoval`), shown as
`AlertDialog`s **over** the sheet (R-FB-7); `RemoveMember(id)` only asks, `ConfirmRemoveMember`
acts. The confirmation names the member and the group.

### 4. Notifications per group, with the duration menu at the switch

The notifications tile carries a `MetoGlassToggle` meaning "notifications on". Switching off opens
the app's menu (`MetoDropdownMenu`, anchored at the switch) with the chat's four durations
(`MuteDuration`); switching on unmutes without a question. The tile's second line says what is in
force ("On", "Muted until 18:30", "Muted until Tomorrow, 09:00", "Muted until you turn them back
on"); the end time is formatted in the view model with `MetoDateTimeFormatter` into a `MuteEndUi`
(`Today(time)` / `OnDay(day, time)`), so the composable only prints. `SetConversationMutedUseCase`
is reused unchanged; its errors arrive as `GroupsEffect.ShowMuteError`.

While here, `MuteDuration.endsAt` was fixed: `Always` returned `null`, which `set_conversation_muted`
reads as *unmute*, so "mute until further notice" silently did nothing. It now returns
`MuteDuration.Forever` (`9999-12-31T23:59:59Z`), and `isForever` recognises it on the way back.

### 5. Removing a group photo is a server function

`set_group_photo` only accepts a freshly uploaded object, so a photo could be replaced but never
taken away. `remove_group_photo(p_conversation_id)` (`20261020120000_group_photo_removal.sql`,
administrators only, `security definer` like its siblings) clears `group_photo_path` and returns
the old path, which the client deletes from the bucket afterward; a failed storage delete leaves
only an orphan object, never a dangling reference. `GroupRepository.removeGroupPhoto` and
`RemoveGroupPhotoUseCase` complete the stack. The photo sheet offers it only while there is a photo;
without one the pencil opens the library directly.

### 6. People are tiles too

`MetoSettingTile` gained a `leading` slot: an avatar where the lit disc would be. Members and the
friends to pick are these tiles (`GroupMemberRow`, `GroupFriendSelectionRow`) — the "Admin" and
"You" pills and the member menu at the end — so the members sheet and the create-group picker read
as the same list as the settings above them, instead of Material list rows. The friend picker is
pushed in over the member list (`AnimatedContent`, a quarter-width slide with a fade, the chat's
page motion) with a back arrow, rather than unfolding inside it.

## Consequences

- The group settings use only existing design-system pieces plus one slot; nothing in
  `core:designsystem` depends on the feature.
- `GroupDialogUi.ConfirmLeave` and `ManageTitleChanged` no longer exist; the dialog's
  `page`/`pendingRemoval`/`isLeaveConfirmationVisible` are saved with the rest of the state.
- A new migration must be applied (`supabase db push`) before "Remove photo" works; until then the
  RPC call fails and the sheet reports it.
- Stacked modal sheets are two windows; the page sheet's scrim dims the overview, as the profile's
  sheets dim the tab. System back closes the topmost sheet only.
- Feedback belongs to the sheet it concerns. A modal sheet covers the screen's toast host, so each
  group sheet hosts the shared `MetoToastState` itself (`GroupSheetToast`), only the sheet on top at
  a time; the one message that arrives after the sheets are gone — a new group whose photo did not
  upload — goes to the app-wide `LocalMetoToaster`, over the chat that just opened.

## Addendum: the photo that was never shown (migration `20261021120000`)

`20261016120000_notifications.sql` recreated `get_my_group_conversations` to add `muted_until`
from an older copy of the function, without the `group_photo_path` column that
`20261015120800` had added. Uploads and `set_group_photo` succeeded, but every refreshed row came
back without the path, so no client ever showed a group photo and changing one looked like a
no-op (its error, when there was one, was hidden behind the sheet — see the preceding consequence).
The migration restores the column; the chat's top bar now shows the photo too
(`ChatPeerUi.groupPhotoPath`). Lesson for later return-type changes: recreate a function from its
*latest* definition in the migrations, not from the version that introduced it.

## Not done (candidates for later ADRs)

A group description, invite links, shared media per group and a member search all need server
changes or new models and were left out on purpose.
