<!--suppress SpellCheckingInspection -->
# ADR 0032: Pinned conversations — a per-participant pin that leads the chat list

- **Status:** Accepted
- **Date:** 2026-10-20

## Context

The chat list is strictly chronological (`coalesce(last_message_at, created_at) desc, id desc`,
[ADR 0004](0004-offline-first-pagination.md)). That is right for reading, and wrong for the chats a
user keeps coming back to: a chat with a friend the user writes to every few days sinks under every
group that had a burst of messages, and finding it again means scrolling or searching.

Every messenger the user compares MetoChat with lets a chat be **pinned** to the top of the list.
It is a must-have of the chat list, not a nice-to-have, and it has to fit three things that already
exist:

1. **The pin is personal.** Silencing a chat ([ADR 0013](0013-notifications.md)) taught the shape:
   the state sits on the user's own `conversation_participants` row, so one participant pinning a
   group changes nobody else's list.
2. **The list is keyset-paginated** (R-PAGE-1, R-PAGE-2). A leading sort key that changes by
   itself breaks a cursor that only knows `(activity, id)`.
3. **The list is offline first** (R-OFF-1, R-OFF-2). The order the server returns and the order the
   device database returns must be the **same** order, or `KeysetPager` reconciles pages against
   rows in the wrong place.

## Decisions

### 1. `conversation_participants.pinned_at`

A `timestamptz`, `null` when the chat is not pinned, written only by `set_conversation_pinned`.
Pinning an already pinned chat keeps the first instant, so a second tap cannot reorder the list;
unpinning clears it. It lives next to `muted_until` for the same reason: it belongs to one person
and it is read with the chat list, not with the conversation.

### 2. The order gains one leading key

```
pinned first, then coalesce(last_message_at, created_at) desc, id desc
```

Inside the pinned group the newest activity still wins, so a pinned chat that receives a message
rises to the top of the pinned group instead of staying where it was pinned. This keeps the list
useful with many pinned chats and needs no extra "pin order" state.

The keyset cursor therefore carries the pin flag: `p_before_pinned` (default `NULL`, read as
"unpinned") beside `p_before_activity_at` and `p_before_id`. A page continues inside the group it
started in, and the first unpinned page follows the last pinned one. The default keeps older builds
paging — they just never ask for the pinned group first.

`get_my_conversations` and `search_my_conversations` both return `pinned_at` and both use this
order: a search is a filtered subset of the list, so its pages must continue exactly where the list
would (R-PAGE-8). Group conversations keep their own list and order; pinning is offered on the
Chats tab.

### 3. The device stores the pin and orders like the server

`conversations.pinned_at_micros` (migration 11 → 12) is part of the cached row. The list is read by
`ConversationDao.observeFirstPinned` and reconciled by `KeysetPager` with a new key type,
`ConversationKey(pinned, micros, id)` and the `PinnedFirstNewest` comparator, which is exactly the
SQLite `ORDER BY (pinned_at_micros IS NOT NULL) DESC, last_activity_micros DESC, id DESC`.

The key's `pinned` field has a default, so a `paging_state` written before this change still
decodes; it reads as unpinned, which at worst makes the pager refetch the stored tail instead of
trusting it — safe, and a one-time cost.

### 4. Writing a pin is an online-only, optimistic action

Like a mute: offline it fails at once with a network error instead of being queued (R-OFF-10). While
online the stored row is written **first** — the list moves the chat immediately — then
`set_conversation_pinned` runs; a refusal puts the previous value back and the screen says the pin
could not be updated. A successful write refreshes the list's first page, so the server's own order
and pin instant replace the optimistic ones — and a chat pinned from a search result, which may not
be stored yet, arrives at the top of the list with it. A failed refresh is not reported as a failed
pin: the pin is already stored. A pin is a server fact the other devices must agree with, so an offline queue
would only produce a list that lies until the next refresh.

### 5. The row's long press opens a menu

A chat row already answered a long press with the delete dialog. It now opens a small menu anchored
to the row (`MetoDropdownMenu`) with **Pin chat / Unpin chat** and **Delete chat**; the delete
dialog keeps its confirmation and its place. A pinned row wears a pin icon next to its time and
mute icon, so the reason it sits at the top is visible without opening anything. The pin icon is
`MetoIcons.PushPin`, a new Material vector in `core:designsystem`.

## Consequences

- Pinned chats always come with the first page, so a pin never hides a chat behind "load more":
  the pinned group is the head of the list, not a separate query.
- A reorder caused by pinning moves rows between refreshes; `KeysetPager` treats the resulting
  discontinuity as a gap and refetches the stored tail. Correct, and rare (a pin is a deliberate
  act).
- The pin is not realtime across devices: the user's other devices see it on their next refresh
  (app start, reconnect, or any new message in the chat), exactly like a mute.
- Pinning does not touch unread counts, mutes, or the conversation's messages.
- Searching follows the same order, so the pinned chat the user looks for is at the top of the
  results too.

## Alternatives considered

- **A boolean `pinned` column.** No better than the instant the request asked for, and it loses the
  "when" that an audit or a future "sort pinned by pin time" would need.
- **A separate pinned query or a second list section.** Two sources of truth, two paginations, and
  a scrolling bug whenever both lists can scroll.
- **Sorting pinned rows only on the device.** The server's pages would then interleave with the
  local order and the pager's ranges would overlap; the cursor has to know about the pin.
- **Queueing an offline pin in the outbox.** The outbox is for messages that exist nowhere else;
  a pin can simply be retried by the user, and a list that shows an unconfirmed pin is worse than
  the error that says it did not happen.
