<!--suppress SpellCheckingInspection -->
# ADR 0002: Messaging architecture

- **Status:** Accepted
- **Date:** 2026-10-08

## Context

MetoChat needs one-to-one text messaging behind `ChatRoute(conversationId)`, with a live chat list
(last message, unread count), typing indicator, online status and "sent / seen" ticks, on Android,
iOS and Desktop. `PROJECT_RULES.md` §8.3–§8.5 describe the intended schema and realtime design. While
we built the feature, a few of those rules turned out to cost more than they gave. This ADR records
what we built and where it differs from the rules.

Schema and RPCs: `supabase/migrations/20261008200000_messaging.sql`.

## Decisions

### 1. Writes go through idempotent RPCs; clients only read tables
`messages` can be read by participants (RLS), and nobody can write it directly. `send_message(p_conversation_id,
p_client_id, p_body)` validates membership and the body (1–4000 characters after trimming) and inserts the
row. It returns the existing row when `(sender_id, client_id)` already exists. Retrying after a lost response
therefore never creates a duplicate, and the optimistic bubble is matched to the stored row by `client_id`
(R §8.5 "optimistic updates"). `get_messages` pages with a keyset cursor `(created_at, id)`, 50 rows per page.
`mark_conversation_read` moves the read cursor forward and never moves it back.

### 2. Read receipts are a cursor, not a row per message
`conversation_participants.last_read_at` replaces the planned `message_reads` table. A message counts as seen
when `sent_at <= peer.last_read_at`. The unread count is the number of the peer's messages after my cursor,
capped at 100 by `get_my_conversations`.
- One small update for each "read" event, instead of one insert per message and reader.
- No table that keeps growing, and "seen" ticks and unread badges come from a single comparison.
- For one-to-one chats we lose nothing. Group chats use per-member cursors on the same column: the
  group-level "seen" stays the earliest cursor of the other members, and [ADR 0046](0046-group-member-read-receipts.md)
  adds who has read each message.

### 3. Realtime signals use database Broadcast on private channels, not Postgres Changes
Triggers call `realtime.send(..., private => true)`:

| Topic | Event | Sent by | Meaning |
| --- | --- | --- | --- |
| `conversation:<id>` | `messages_changed` | database (new message) | Refresh the open chat |
| `conversation:<id>` | `typing` | clients (`{ user_id, is_typing }`) | Typing indicator |
| `inbox:<user_id>` | `conversations_changed` | database (new message, new membership, read cursor moved) | Refresh the chat list / the open chat's header |

Access is checked at join time by RLS policies on `realtime.messages`:
- Participants can join a conversation topic and send to it.
- Only the owner can join an inbox topic.

Payloads are only refresh signals. The app re-reads through the RLS-protected RPCs, so a forged
signal can cause one extra fetch at most.
- Postgres Changes checks RLS for every subscriber on every row change, and Supabase recommends
  Broadcast when there are many subscribers. Postgres Changes can also only filter on one column,
  so it cannot express "conversations I am a member of".
- One channel per conversation carries both the database signals and typing. That keeps the "one
  channel per chat screen" rule.
- `conversation_participants` left the `supabase_realtime` publication. `friendships` still uses the
  Postgres Changes refresh-signal pattern (unchanged).

### 4. One shared channel per topic in the app
supabase-kt keeps a single channel object per topic, so two collectors of the same topic would tear
down each other's subscription. `SharedRealtimeChannels` (core:network) reference-counts private
Broadcast channels:
- The first collector holds the topic; it is left 15 s after the last one stops.
- Holding, joining and replacing lost channels belong to `RealtimeChannelSupervisor`, so
  canceling one collector never interrupts a join that another collector is waiting for
  (superseded in detail by [ADR 0007](0007-self-healing-realtime.md)).
- `broadcastIfJoined` only sends while the channel is `SUBSCRIBED`. Otherwise, supabase-kt would fall
  back to a REST call for every typing event.

The chat list and the chat header share the `inbox:<uid>` channel and filter signals by `conversation_id`.

### 5. Message cache and delivery pipeline (core:data)
`SupabaseMessageRepository` keeps one store per `(user, conversation)` on the application scope:
- **Remote and outgoing messages:** the store holds the remote pages plus the outgoing messages
  (`Sending` / `Failed`).
- **Ordering:** messages are sent in order (an `UNDISPATCHED` start plus a sending mutex). A message
  that fails stays visible and can be retried or discarded.
- **Refreshing:** happens after every (re)join and on `messages_changed`. On failure, it backs off
  `2 s · 2^n`, up to 30 s.
- **Cache size:** when nobody observes a conversation, its cache shrinks to the newest 50 messages.
  Returning to the chat then shows content instantly without keeping long histories in memory.

### 6. Typing indicator
The ViewModel turns composer edits into signals (`toTypingSignals`):
- It sends `true` at once and repeats it every 3 s (heartbeat) while the user keeps typing.
- It sends `false` after 4 s without edits, after sending, or when the screen goes away.
- Receivers drop a typing state 6 s after its last signal, so a peer that disappears never stays
  "typing" forever.
- This meets the rule of at most one event every 2 s or more, and the peer never misses the start.

### 7. Chat UI
- The chat is MVI: `ChatUiState`, `ChatAction` and `ChatEffect`.
- Rows are precomputed off the main thread (`buildChatItems` on `Dispatchers.Default`): grouping,
  day separators, formatted times and delivery states.
- The `LazyColumn` uses `reverseLayout`. Every row has a stable key `"senderId:clientId"`, which stays
  the same from Sending to Seen, plus a `contentType`.
- The composer text lives in a `TextFieldState` (R-PERF-10). Only "has text" edits reach the ViewModel.
- Messages are marked as read only while the screen is resumed, debounced by 300 ms.

## Deviations from PROJECT_RULES.md

| Rule | Deviation | Reason |
| --- | --- | --- |
| §8.3 core tables include `message_reads` | Read cursor `conversation_participants.last_read_at` | Decision 2: constant-size, one write per read, same features for 1:1 chats. |
| §8.5 "new messages use Postgres Changes" | Database Broadcast (`realtime.send`) on private channels | Decision 3: Postgres Changes runs an RLS check per subscriber per change and cannot filter on membership. Broadcast is the documented approach for scale. |
| §8.5 "every Postgres Changes collection uses a unique topic" | Broadcast topics are fixed (`conversation:<id>`, `inbox:<uid>`) and reference-counted | Private Broadcast authorization is per topic name, so topics cannot be random. Decision 4 handles the sharing. |
| §8.5 "each chat screen subscribes only to its own channel" | The chat screen also uses the shared `inbox:<uid>` channel (for header and read-receipt refreshes) | The channel is already open for the chat list, so this costs no extra join. The chat's own traffic stays on `conversation:<id>`. |

## Consequences

- `PROJECT_RULES.md` §8.3 and §8.5 were updated to describe this design.
- Private channels need **Realtime Authorization**. The `online-users` Presence channel already uses it.
  Database broadcasts are private, so the app must join with `isPrivate = true`. A public channel with
  the same name receives nothing.
- `realtime.messages` keeps broadcasts for 3 days. Signals carry no message content.
- If Realtime is unavailable, nothing is lost: every (re)join triggers a refetch through the RPCs.
- New message kinds (images, replies) extend `MessageContent` and `send_message` / `get_messages` without
  changing the realtime design.
