<!--suppress SpellCheckingInspection -->
# ADR 0046: Group read receipts per member — who has seen a message

- **Status:** Accepted
- **Date:** 2026-10-23

## Context

[ADR 0002](0002-messaging-architecture.md) (decision 2) made the read cursor a column on each
participant, `conversation_participants.last_read_at`, and noted that group chats could use
per-member cursors on the same column. The first version only used it as a group-level answer:
`get_my_group_conversations` returned `peer_last_read_at`, the **earliest** cursor of the other
members, and only once every other member had a cursor. A chat showed "Seen" when everybody had
read, and "Sent" otherwise.

That leaves two problems in a group:

- **"Seen" is ambiguous.** The sender cannot tell whether two of five members have read a message,
  or who they are.
- **One silent member keeps the tick at "Sent" forever.** A member who never opened the chat has no
  cursor, so `peer_last_read_at` stays `null` for every message, including ones they joined after.

The data needed to fix both already exists on the server. No table or realtime channel is missing.

## Decisions

### 1. The per-member cursor is the source of truth; nothing new is stored

Each participant's `last_read_at` already means "every message up to here has been read by this
member", written by `mark_conversation_read`. A message is seen by a member when
`message.sent_at <= member.last_read_at`. No `message_reads` table, no per-message rows, and no new
index: the cursor is one value per member, as ADR 0002 intended.

### 2. The group RPC returns each member's cursor and join time

`get_my_group_conversations` already returns the participants of each group as JSON. Migration
`20261107120000_group_member_read_receipts.sql` adds two keys to each entry:

- `last_read_at` — the member's read cursor (`null` until they have read the chat);
- `joined_at` — when they joined. A message sent before that is not waiting for them.

The function is otherwise unchanged (`create or replace`, same signature and grants), and the
group-level `peer_last_read_at` keeps its meaning, so the chat list is unaffected.

The cursor is already visible to the other members, because `peer_last_read_at` is derived from it.
This resolves the same data per member; it does not reveal anything new to them.

### 3. Realtime and cache need no change

- The read event already signals every participant's inbox (`handle_participant_read`), and the open
  chat refreshes from the group preview. A member reading the chat updates everybody's receipts.
- The participants are cached in Room as JSON (`participants_json`). The new fields are optional
  with `null` defaults, and the decoder ignores unknown keys, so an existing cache still reads. No
  schema migration is needed.

### 4. Client: who has seen each message is computed per message

`buildChatItems` (ui/model) gets the group's participants. For each of the signed-in user's stored,
non-deleted messages, the other members are split into:

- **seen** — `lastReadAt >= sentAt`, most recent reader first (the last to read is the one the sender
  usually asks about);
- **not seen** — the rest, **except** members who joined after the message was sent.

The message's `status` is then **Seen** when every member who was in the group has read it, and
**Sent** otherwise. This replaces the group's earliest-cursor rule where per-member data is present.
Direct chats and an empty participant list keep the old rule.

### 5. UI: "Seen by …" under the last message, and a sheet with the full list

- Under the last message of each run that a group has read, a line reads "Seen by Ada, Grace". It is
  one line, truncated with an ellipsis, and has a 48 dp touch target. It is hidden in selection mode.
- A tap opens `SeenBySheet`, the app's glass sheet: a header ("Seen by", "2 of 4 members have read
  this message"), then a **Seen** section and a **Not seen yet** section. Each member is a
  `UserTile`, as in the other people sheets ([ADR 0019](0019-people-sheets.md)).
- The sheet is read-only. Which message it shows is screen state (`rememberSaveable`), and the
  content is looked up from the list each time, so the sheet follows the message and closes if the
  message disappears.

### 6. Privacy

Read receipts have no opt-out in the app today, and this ADR does not add one. The change makes a
receipt more visible inside a group (who, not only "everyone"). Whether members should be able to
hide their read state is a product decision, and it would need its own migration and setting. It is
recorded as an open question in `docs/reviews/2026-10-23-group-read-receipts-analysis.md` (removed in the 2026-12-27 cleanup; see git history).

## Alternatives considered

- **A `group_message_reads(message_id, user_id)` table.** Exact, but one row per message and reader:
  with 100 members and a busy chat, that is the growth ADR 0002 rejected. The cursor answers the same
  question with one row per member.
- **A separate RPC for receipts.** An extra round trip on every refresh, and a second thing to keep in
  step with the group list. The participants are already loaded on each refresh, so the data rides
  along.
- **Per-message read times.** The cursor only says "read up to here", so the reader's time for one
  message is unknown. The sheet therefore shows who, not when.

## Consequences

- Each group entry in the list response grows by two short fields per member. Groups are capped at
  100 members (`MC015`), so the payload stays bounded.
- A member who has never read the chat is shown as "Not seen yet" for each message sent after they
  joined, until they open the chat. A member who left the group is no longer listed.
- The sender sees a message as "Seen" when all members present at sending have read it, even if a
  later member has not. That matches what the members themselves can see.
- The "Seen by" line adds one line under some group messages. It is shown only under the last message
  of a run and only when someone has read it, to keep the list quiet.

> **Correction (ADR 0087, 2026-12-27):** the MLS boundary section below is historical. There is
> no group ciphertext, epoch or leaf state any more; the server stores the group's messages in
> plaintext and records each account's read cursor (`last_read_at`). What survives unchanged is
> the account-level limit: a cursor proves some device of an account opened the chat, never that
> every device did, and the sheet's wording (`chat_seen_by_leaf_note`) says exactly that.

## The MLS boundary: what the cursor is not (P03-046)

Under MLS (ADR 0067, ADR 0077) two facts must not collapse into one:

- **What the Delivery Service recorded:** one group ciphertext accepted at one epoch, ordered and
  deduplicated. That is an insertion fact. It says nothing about which leaf received the row, and a leaf
  that was offline, added after the send, or refused that epoch leaves no trace in it.
- **What this ADR's cursor says:** `conversation_participants.last_read_at` advanced for an *account*,
  because some device of that account opened the chat. One device reading is enough to move it, while a
  second device of the same account may never have received the message.

The sheet may therefore state a member-account fact and nothing stronger, and it carries that limit in
the same surface as its counts (`chat_seen_by_leaf_note`). Per-leaf, the only statement the product can
honestly make is about **its own** installation: the epoch this leaf durably joined at, the newest epoch
it opened, and the rows it refused (`MlsLeafProcessingStore` in `core:data`). No per-leaf read receipt
exists in this design — so no message-status value, server column, or log line may claim that every
device read a message, and adding such a claim would require a protocol receipt nobody issues.

## Verification

- `ChatItemsMapperTest`: readers split by cursor; most recent reader first; members who joined after
  a message are not waiting for it; a member who was present and has not read keeps the tick at
  "Sent" even when the group-level cursor says read; receipts only for the viewer's stored, non-deleted
  messages in a group.
- `ConversationMapperTest`: each participant's read cursor reaches the domain model.
- Compose and the migration could not be compiled or applied in the authoring environment (no JDK or
  Maven access, no database). They must be built and `supabase db push` run before merge. See the
  analysis document for the checklist.
