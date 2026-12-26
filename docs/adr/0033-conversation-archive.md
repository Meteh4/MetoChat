<!--suppress SpellCheckingInspection -->
# ADR 0033: Archived conversations — a place of their own, next to the pin

- **Status:** Accepted
- **Date:** 2026-10-20

## Context

Deleting a chat ([ADR 0005](0005-message-actions.md)) is the only way to get a conversation out of
the chat list, and it is final for that user: `cleared_at` removes the history on their devices and
`hidden_at` keeps the chat out of the list until someone writes again. Users treat it as
irreversible, and rightly so — there is nothing between "keep this chat in my list" and "lose it".

Every messenger the user compares MetoChat with has the act in between: **archive**. A chat goes
away without losing anything, and comes back with one tap.

The schema already holds three per-participant states on `conversation_participants`:
`muted_until` ([ADR 0013](0013-notifications.md)), `pinned_at` ([ADR 0032](0032-conversation-pinning.md))
and `hidden_at` (delete for me, [ADR 0005](0005-message-actions.md)). Archiving has to fit the
rules that already govern those:

1. **The state is personal.** Archiving a chat changes nobody else's list, so it sits on the user's
   own participant row, like the mute and the pin.
2. **The list is keyset-paginated** (R-PAGE-1, R-PAGE-2): the order must stay total, and a cursor
   must never step across two different lists.
3. **Lists are offline first** (R-OFF-1, R-OFF-2, R-OFF-8): what the server returns and what the
   device reads must be the same rows in the same order, and no list may grow without bound.
4. **A pin is not this.** A pin moves a chat to the top of the list the user already reads; an
   archive moves it to a place of its own. One column cannot mean both.

## Decisions

### 1. `conversation_participants.archived_at`, written only by `set_conversation_archived`

A `timestamptz`, `null` when the chat is not archived, next to `pinned_at` for the same reason: it
belongs to one person and is read with the chat list. Archiving an already archived chat keeps the
first instant, so a second archive cannot reorder the Archive; unarchiving clears it. The RPC
touches no other column — not the messages, not `cleared_at`, not `hidden_at`, not `pinned_at`, not
`muted_until`.

**`hidden_at` is deliberately left alone.** Making it mean "archived" as well would tie the two acts
together in one column: deleting a chat would have to keep working through the same flag, and the
"a newer message brings it back" rule would either apply to archives (which defeats them, §3) or be
conditioned on why the flag was set. A new column costs one nullable field and keeps both rules
simple. Server side: `supabase/migrations/20261028120000_conversation_archive.sql`.

### 2. The Archive is a second list, not a filter applied afterwards

At the API level a list is a value, not a boolean: `ConversationList { Chats, Archive }` (in
`core:model`) is what `observeConversations`, `loadMoreConversations` and `searchConversations` take,
and the device keys each list's pager separately. A flag would read as `observeConversations(true)`
at every call site and would grow a second meaning with the third list.

`get_my_conversations` and `search_my_conversations` gain `p_archived` (`default false`), and the two
lists are **disjoint**: a chat is in the Chats list or in the Archive, never both. Each keeps the
order the list has always had — pinned chats first, then
`coalesce(last_message_at, created_at) desc, id desc` — so the keyset cursor
(`p_before_pinned`, `p_before_activity_at`, `p_before_id`) is unchanged and a page can never
continue in the other list. The parameter defaults to `false`, so an older app pages the Chats list
exactly as before and merely never asks for the Archive.

On the device the two lists share the `conversations` table and are told apart by
`archived_at_micros` (migration 12 → 13). Each list has its own `KeysetPager` — `conversations` and
`conversations_archive` — with its own first-page query, its own stored key set (so reconciliation
and trimming never touch the other list's rows) and its own `paging_state`. R-OFF-8's bound applies
per list: at most 500 rows of each, 1 000 together.

Why not filter the one list on the device: the archived chats would have to sit either among the
first pages — crowding out the chats the user actually reads — or after all of them, where the
Archive tab would need scrolling through the whole list to reach its first row, and "load more" in
the Archive would page the Chats list. Why not a second RPC: it would be the same body, the same
cursor and the same joins kept in sync by hand.

### 3. Leaving the Archive is deliberate: a new message does not unarchive

This is the rule the feature turns on. **An archived chat stays archived when a message arrives** —
the peer's or the user's own — until the user unarchives it from the row's menu or deletes it (§5).

Why:

- An archive that evaporates at the next message is a snooze, and it fails exactly for the chats
  people archive: the lively ones. The act would feel irreversible in the other direction — the chat
  comes back on its own and the user has to archive it again.
- A rule tied to `last_message_at` (the one `hidden_at` uses) would put the chat in the Chats list
  while `archived_at` still says "archived". Two sources of truth for one row, and the row's own
  menu would have to explain a state the schema no longer agrees with. A write on every message
  just to clear the flag is worse.
- It keeps the two acts legible: **delete** means "gone, and it comes back if someone writes";
  **archive** means "put away, and it stays where I put it".

This is also what the apps people compare MetoChat with settled on: Telegram keeps an archived chat
archived when it is written in, and WhatsApp's "keep chats archived" — its default for a newly
archived chat — does exactly this, because an archive that empties itself on the next message is a
snooze. Gmail's archive is the same idea in a different shape: mail arrives and the thread stays
where the user put it.

Nothing is lost by it, which is why the rule is safe:

- **Notifications are untouched.** Archiving is not muting ([ADR 0013](0013-notifications.md)); a
  muted archive is a mute away.
- **The Archive pill wears the unread count**, read live from the device copy, so a chat that
  receives messages there says so without opening the tab.
- **The chat is one tap away**, with all its messages and its read cursor exactly where they were.
- **The open chat says where it is.** Starting a chat with an archived contact, opening it from a
  notification or reaching it from the contact's profile all leave it archived (a durable archive
  is the point), so the chat screen carries an `ArchivedChatBanner` under the offline one: what
  happened ("Archived. New messages wait here, out of your chat list.") and the one tap that
  brings it back (`Unarchive`, `ChatAction.UnarchiveConversation`). Without it, a notification tap
  lands the user in a chat their list does not show, with nothing explaining why.

### 4. Writing an archive is an online-only, optimistic action

Like the pin: offline it fails at once with a network error instead of being queued (R-OFF-10) —
the archive is a server fact the other devices must agree with. Online, the stored row is written
**first**, so the row leaves the list (or appears in the Archive) immediately; then
`set_conversation_archived` runs. A refusal puts the previous row back and the screen says the
archive could not be updated. On success **both** first pages are refetched: the server's own
archive instant and order replace the optimistic ones, and a chat archived from a search result —
which may not be stored yet — arrives in the Archive with the page. A failed refresh is not a failed
archive.

### 5. Delete wins over archive

`delete_conversation` now also clears `archived_at`. A deleted chat leaves both lists, and when a
newer message brings it back (the `hidden_at` rule) it comes back to the Chats list, not to the
Archive: the Archive holds chats the user chose to keep, and this one was deleted. One row, one place.

### 6. UI: a fourth pill, a menu item, and an empty state of its own

- The filter pills of the Chats tab gain **Archive** (All, Unread, Muted, Archive), wearing the
  Archive's unread count. Choosing it is a different list, not a narrowing: "load more" and the
  search follow the choice, so a term is always answered for the list on screen (R-PAGE-8).
  While the Chats screen is visible, both pagers observe their own device-backed lists. Switching
  pills selects that list's latest snapshot without restarting either pager. If its first local
  page is still opening, it stays loading instead of borrowing the other list's empty state or
  claiming an empty Archive while offline. Foreground resume, Realtime and the bounded fallback
  refresh still reconcile both first pages independently.
- A long press on a row opens the menu with **Pin chat / Unpin chat**, **Archive chat /
  Unarchive chat** and **Delete chat** — pin first, archive next, delete last and destructive.
- Pin and archive are independent: archiving keeps the pin (a pinned archived chat leads the
  Archive), and pinning does not unarchive.
- Archiving is confirmed: the row leaves the list, which on a quiet chat says nothing by itself, so
  a toast says "Chat archived" and carries **Undo** (`MetoToastAction`, the toast API's one action)
  for the few seconds it is on screen — the archive's promise is that it is reversible.
- An empty Archive has its own state ("No archived chats", and what archiving does) instead of the
  "no chats yet" of a fresh account or the "no chats match" of a narrowed list; when the device has
  not seen the Archive yet (offline, nothing stored) it says that instead of claiming the account
  has none.
- The icon is `MetoIcons.Archive`, a new Material vector in `core:designsystem`.

Group conversations keep their own list and their own order; archiving is offered on the Chats tab,
as pinning is.

## Consequences

- A chat can be put out of the way without losing anything: deleting stops being the only way to
  quiet the list, which is the whole point of the change.
- The Archive is browsable offline and paginated like every other list; its rows are stored and
  trimmed separately (500), for at most 1 000 conversation rows on the device.
- Each archive/unarchive costs one RPC and two first-page refreshes (the chat list and the Archive).
  An archive is a deliberate act, so that is rare.
- Two paging states instead of one, and two stored key queries; the pager itself is unchanged.
- The archive is not realtime across devices: the user's other devices see it on their next refresh
  (app start, reconnect, or any new message in the chat), exactly like a pin or a mute.
- Zero change for notifications, unread counts, search text matching, message history or the pin.
- An older build that does not send `p_archived` keeps working against the new schema: the
  parameter defaults to `false`.

## Alternatives considered

- **Reuse `hidden_at`.** One flag for two acts: the rules collide (§1), and a bug in one becomes a
  bug in the other. Rejected.
- **Unarchive on the next new message** (WhatsApp's default). Understood by users who expect it,
  but it turns the archive into a snooze and makes the act self-reverting exactly where it is most
  used. If it is ever wanted, it belongs in a setting — not in the meaning of the column, which is
  why §3 is written as it is rather than encoded in a trigger.
- **A boolean `archived`.** Loses the instant (which the schema keeps for the pin for the same
  reason), and a re-archive could not keep the first one.
- **A `archived_conversations` table.** A second per-participant state machine to keep in step with
  `conversation_participants`, and the row would have to be moved on archive and unarchive. A
  nullable column does it in place.
- **A device-side filter over the one list.** See §2: wrong page composition, and an Archive tab
  that cannot be reached without paging the whole list.
- **Not storing archived chats on the device.** The Archive would need a connection to open, which
  R-OFF-1 forbids for a list the user reads.
- **Archiving as a group-wide act.** It is a personal act like the mute and the pin; nobody else's
  list should move because one member put a chat away.
