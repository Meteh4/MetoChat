<!--suppress SpellCheckingInspection -->
# ADR 0029: Contact info — a user's profile screen, blocking, reporting and unfriending

- **Status:** Accepted
- **Date:** 2026-10-16

## Context

The chat's top bar named the peer but led nowhere: there was no screen for the person — their
photo large, their bio, whether they are online, what the two share — and no way to end a
friendship, keep someone away or report them. Every messenger people compare the app with opens
a contact info screen from the chat's header; blocking and reporting are not only expected of it,
the app stores (user-generated content) require them.

The user's brief: a user profile screen opened from the chat's top bar, in the app's structure
and design language, with everything a professional chat app's contact info has, evaluated as a
team and added without breaking what exists.

## Decisions

### 1. One screen, reachable by user id, in the chat feature

`ContactInfoRoute(userId, conversationId?)` (`feature:chat:api`) opens `ContactInfoScreen`
(`feature:chat:impl`, `ui/contact/`). It belongs with the chat: it reuses the chat's mute and
delete dialogs, its media viewer and starred list, and its navigation. The chat's header pill is
the entry point (a button for direct chats, shrinking under the finger like the app's other glass
controls). Any future entry point (a friend list, a group's members) needs only the user id — the
screen then looks for the direct chat with the user among the stored conversations, and offers
"Message" (which starts the chat through `create_direct_conversation`) when the two are friends.

The screen uses the Profile tab's language: a `Scaffold` with the app's top bar, and the user large at
the top (the 144 dp avatar of the Profile header; a tap opens the photo full screen, zoomable) with
name, handle, "Online" while they are, and bio. Below that sits a row of lit discs for what people reach for first
(message, search the chat, mute), followed by the app's tiles in captioned groups: *Shared* (media
with a strip of the newest thumbnails and the gallery behind it; starred messages),
*Notifications* (the switch with until-when), *Groups in common*, *Friendship* (add, accept or
decline, or part ways) and *Privacy* (block or unblock, report, delete chat — destructive tiles
in the error color). Each destructive action asks first; the report is a glass sheet with one
choice of a list and optional details.

### 2. Relationships live on the server; the device reads them live

`UserRelationship` (friendship state and whether the signed-in user blocked the other) comes
from one RPC, `get_user_relationship`, and `FriendRepository.observeRelationship` reads it again
on every friendship or block change of the signed-in user (Realtime on `friendships` and
`user_blocks`) and when the connection returns. A block made on another device, a request
answered elsewhere, all reach the screen. Actions show their result at once and are confirmed by
the next reading.

### 3. Blocking is private, one-directional, and enforced in the database

`user_blocks` holds one row per (blocker, blocked); a lifted block keeps its row with
`unblocked_at` set — like declined friend requests — so changes are UPDATE events, which Realtime
filters per subscriber (DELETE events carry only the key). Only the blocker can read the row: the
blocked user is never told. While either user has blocked the other, triggers refuse direct
messages (`messages`), friend requests and acceptances (`friendships`) and new direct chats
(`conversation_participants`) with `MC017`; `send_message` itself is left as it is (long, and
redefined by several migrations). Pending requests between the two are declined when the block is
made; an accepted friendship stays, so unblocking brings the two back to where they were. Group
messages are not affected.

A refused message surfaces as `MessageError.Blocked` on the sender's bubble ("You can't message
this user right now") — honest rather than the single gray tick some messengers show, at the cost
of hinting at the block. Meanwhile, the chat of a user who blocked the peer replaces its composer with the
blocked bar and its "Unblock" button.

### 4. Reports are written, never read, by clients

`user_reports` has no client policies; `report_user` (security definer) inserts a reason from a
fixed list, optional details (500 characters) and the chat the report was made from, once per
reporter and user per day. Moderators read the table with the service role.

### 5. Unfriending declines the friendship

`remove_friend` turns an accepted friendship into `declined` — the row stays, both friend lists
get the UPDATE, and `send_friend_request` reuses the row when either asks again.

### 6. "Search in chat" hands the chat a request

The screen cannot reach into the chat's view model. `ChatOpenIntents` (one per app) holds the
request for a chat — the contact screen asks for the chat's search and goes back to it (or on to
it, when it is not in the stack) — and the chat's view model takes the request once, only while
it is fresh (15 s), so a request no chat took never acts on a later visit.

### 7. The gallery

`ConversationMediaRoute` shows every photo and video of a conversation in a three-wide grid by
month; nearing the end loads older messages page by page until new media appear (a long run
without media stops until the user scrolls again), and a tap opens the media viewer on that item.

### 8. Group info from the group chat's header

A group chat's header pill opens `GroupInfoRoute(conversationId)` (`feature:groups:api`): the
Groups tab's settings sheet as a screen of its own, under the app's top bar, with the same
overview, pages and confirmations (`GroupSettingsOverview`, `GroupSettingsPages`). It is served
by the tab's `GroupsViewModel` *pinned* to the group: the group is read on its own
(`ObserveConversationUseCase`), merged into the list's pages so the settings need not wait for
the list to reach it, and its settings are open from the start. Leaving the group leaves the
screen and the chat under it (`GroupsEffect.LeftGroup`). A tap on another member, in the tab's
sheet as on the screen, opens their contact info (`GroupsEffect.OpenContact`).

## Alternatives considered

- **A screen in `feature:contacts`** — rejected: it would duplicate the chat's dialogs, media and
  navigation, or need them moved; the chat is where the screen opens from and leads to.
- **Hiding a block entirely (messages accepted but never delivered)** — rejected: the message
  pipeline, unread counts and push would all have to know; the honest refusal is simpler and the
  dialog tells the user the other side is not told of the block itself.
- **Deleting block rows** — rejected: Realtime DELETE events cannot be filtered by RLS.
- **Last seen** — not added: presence is online or not; a last-seen time is a privacy setting
  and a server feature of its own.
- **A second view model for the group info screen** — rejected: the settings sheet's state and
  actions are the tab's view model's; pinning a group to it reuses everything and keeps one
  source of truth for what a group's settings do.

## Consequences

- Migration `20261025120000_user_relationships.sql` must be applied (`supabase db push`): the
  `user_blocks` and `user_reports` tables, the RPCs, the triggers, the Realtime publication.
- `core:model` gains `UserRelationship`, `FriendshipState`, `ReportReason`, and `Blocked` in
  `FriendError`, `MessageError`, and `ConversationError` (`MC017`). `core:network` adds the relationship
  RPCs and the `user_blocks` change signal; `core:data` adds `FriendRelationships`; and
  `core:domain` adds `observeRelationship`, `removeFriend`, `blockUser`, `unblockUser`, `reportUser`,
  `getProfile` and their use cases.
- `feature:chat` gains `ContactInfoRoute`, `ConversationMediaRoute`, the `ui/contact/` screen,
  the gallery, `ChatOpenIntents`, the blocked bar, `ChatPeerUseCases`, `ChatPeerUi.userId` and
  the tappable header pill (the contact info for a direct chat, the group info for a group).
  `feature:groups` gains `GroupInfoRoute`, `GroupInfoScreen`, the pinned `GroupsViewModel`, the
  shared `rememberGroupPhotoPicker`, and member rows that open a contact's info.
