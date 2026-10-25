<!--suppress SpellCheckingInspection -->
# ADR 0029: Contact info — a user's profile screen, blocking, reporting and unfriending

- **Status:** Accepted
- **Date:** 2026-10-16
- **Amended:** 2026-10-25 — decision 3 no longer shows the sender the reason for a refusal
  ([senior review](../reviews/2026-10-25-blocked-refusal-privacy-review.md),
  [analyst gap register](../reviews/2026-10-25-blocked-refusal-privacy-analysis.md))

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

A refused message is still a failure the sender can see and retry, but **the reason is private**.
`MessageError.Blocked` stays in the domain model (the outbox needs a typed failure and support needs
the reason), yet every UI surface renders it with exactly the words of an unexplained failure: the
bubble keeps its ordinary *"Not sent. Tap for options."* note and the error toast says *"Something
went wrong. Please try again."* — the sender cannot tell a block from a broken send. `core:data`
records `Blocked (MC017)` in an English Kermit line without personal data at the one point every
refusal passes through (the `Throwable.to…Error()` boundaries), so the diagnostic trail survives.
Every user-facing branch delegates to a **pure, shared `StringResource` mapper** whose `Blocked`
case is grouped with `Unknown`, asserted in `commonTest`, and guarded by
[`PROJECT_RULES.md` §17/§18](../../PROJECT_RULES.md); a dedicated string — however generic — is
forbidden because it is a differential oracle. The `chat_error_blocked` and
`contacts_error_blocked` strings are gone. Meanwhile, the chat of a user
who blocked the peer still replaces its composer with the blocked bar and its "Unblock" button: the
blocker, who owns the decision, is told everything.

**Amendment (2026-10-25): the honest hint was a leak.** The first version deliberately showed
*"You can't message this user right now"* — "honest rather than the single gray tick some messengers
show, at the cost of hinting at the block". A privacy and security review
(`engineering-privacy-engineer`, `security-architect`; evaluated as a team by a Senior UI designer,
Senior UX designer, Senior Compose Multiplatform developer and Senior Kotlin developer —
[senior review](../reviews/2026-10-25-blocked-refusal-privacy-review.md)) rejected that trade-off:
`MC017` fires while **either** side has blocked the other, so the hint revealed the *blocker's*
private action to the person they blocked. That contradicted this decision's own promise that only
the blocker can read the row and "the blocked user is never told"; the block dialog's *"They won't
be told"* was true of the row but not of the refusal. The amendment keeps the honest **failure** and
drops the honest **cause**: a generic "couldn't be sent" feedback for the sender, `Blocked` in the
log. The cost is accepted: the sender may retry a send that cannot succeed until the block is
lifted — the same ambiguity messengers with a single gray tick have, without their silent lie.

**Second amendment (2026-10-25): the blocker gets a place to change their mind.** The amendment
removed the sender's hint but left the blocker with no way to review their own blocks: the only
Unblock button lived on one person's contact info screen, which is hard to reach when the chat is
gone. The Profile tab's Security group now opens a **Blocked accounts** glass sheet that lists the
signed-in user's active outgoing blocks, newest first, in keyset pages of 50
(`get_blocked_users(...)`, `20261109120000_blocked_users_list.sql`). Only the blocker can read
those rows — `user_blocks` RLS is unchanged and the RPC is `security invoker`. Each row has an
Unblock action behind a short confirmation, and the success toast offers an Undo that re-blocks;
the other person is never notified in either direction. Messages sent while blocked are still not
delivered later, and the sheet says so. See the
[senior review](../reviews/2026-10-25-blocked-accounts-sheet.md).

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
  pipeline, unread counts and push would all have to know. The refusal stays visible as a **failure**
  (the message is not sent and can be retried); only its **cause** is hidden now (Amendment
  2026-10-25), which needs no pipeline change and keeps the block dialog's "They won't be told"
  true in every surface the other user can see.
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
- **Amendment 2026-10-25 needs no migration:** `MC017` still refuses the write; only its
  presentation changed. The typed `Blocked` errors stay in `core:model` with KDoc that forbids a
  block-specific string (they still drive outbox `failure_json` and retry policy); `core:data` logs
  `Blocked (MC017)` through Kermit at the `Throwable.to…Error()` boundaries, where the SQLSTATE
  becomes a domain error (`MessageErrorMapper`, `ConversationErrorMapper`, `FriendErrorMapper`).
  The `RemoteFailure.to…Error()` overloads they delegate to are pure, so the mapping is unit
  testable without side effects. Every user-facing surface — `MessageErrorText`,
  `ConversationErrorText` (chat screen and forward picker), `ContactInfoMessages`,
  `ContactsErrorMessages`, and the already-generic groups/conversations mappers — resolves `Blocked`
  to the very same resource as `Unknown`; all of them are asserted in `commonTest`. No new string is
  introduced: a dedicated "blocked" string would itself be a differential oracle.
- **Second amendment 2026-10-25 adds one read RPC, no new table:** `get_blocked_users` joins
  `user_blocks` to `profiles` under the existing RLS, ordered by `(created_at, blocked_id)` with a
  matching partial index; `PUBLIC`/`anon` EXECUTE is revoked and only `authenticated` may call it.
  The list is a management view read on demand (like device sessions), not an offline-first feed —
  neither reviewing nor lifting a block works without a connection. No Room schema change.
- **Residual risk (security-architect):** a modified client can still read `MC017` and the
  `user_blocked` message from the raw PostgREST response, and a blocked sender's messages fail
  deterministically. Client wording cannot hide a server error code. Closing that channel (a
  generic SQLSTATE/message, or the accept-and-discard pipeline) is a server-side decision for a
  later ADR; see the risk register in the
  [senior review](../reviews/2026-10-25-blocked-refusal-privacy-review.md) and the ranked options
  in the [analyst gap register](../reviews/2026-10-25-blocked-refusal-privacy-analysis.md).
