<!--suppress SpellCheckingInspection -->
# ADR 0040: Group mentions — calling one member by name

- **Status:** Accepted
- **Date:** 2026-10-21

## Context

A group chat has no way to address one person. Everything said is said to everyone, so "can you
send the file?" is ambiguous, the person it was meant for may not notice, and the sender has no
signal that it landed. Every messenger with groups solves this with `@`: type a name, pick the
member, and the message carries who it called.

The task asked for four things: an `@` picker in the composer, mention ids through `send_message`
and its DTO, a mention channel in `send-push`, and a visual highlight in the bubble. It did not say
how a mention should be represented, and that decision shapes everything else.

Two constraints decide it:

- **The text is the truth.** The composer's text lives in `TextFieldState` (`rememberTextFieldState`,
  ADR 0034 / R-PERF-10), never in `ChatUiState`; a draft can be written, restored, or typed on
  another device with nothing but the characters. Any design that keeps a hidden selection in the
  composer has to store it beside the draft and reconcile it after every edit — and it still cannot
  explain a message typed elsewhere.
- **An old client must not break.** A message is read by apps of several ages; the body is `text`
  and must keep reading correctly everywhere.

## Decisions

### 1. A mention is a name in the text; the ids are derived from it by one shared rule

`@` is followed by the member's name exactly as the picker inserts it, and the sender list is
derived from the finished text at send time by `MessageMentions.mentionedUserIds` (core:domain).
Both the picker and the parser call `MessageMentions.mentionNames`, so the string the composer
inserts and the string the parser looks for cannot drift apart:

- a member is written as their display name; two members who share one — or a name of a single
  letter — are written as their unique `@handle` instead, so a pick never addresses two people and
  the picker always inserts something the parser finds again;
- `@` only starts a name at the beginning of the text or after anything that is not a letter or a
  digit, so `me@metochat.app` mentions nobody;
- the longest name wins (`@Alina` is not `@Ali`) and the name must end at a word boundary;
- mentions are case-insensitive, deduplicated, in the order they appear, at most 50, and the
  sender is never mentioned;
- the reader is included in the name map, so a message that mentions them can highlight its own
  name.

The client sends the resolved **ids**; the server never parses names. That keeps the rule in one
language with one test suite, and means the server needs no access to display names to decide who
was called.

### 2. Stored beside the message: `message_mentions`, not a token in `body`

```
message_mentions(message_id → messages, user_id → auth.users, created_at)
    primary key (message_id, user_id)
    index (user_id, created_at desc)   -- "where was I called"
```

- `message_details` gains `mentioned_user_ids` as its **last** column, so `get_messages`,
  `search_messages`, `get_message_changes`, edits, reactions and forwards all return it without
  another round trip or a new RPC. The rows are a **set**, not a sequence: `created_at` is the same
  for every row of one send (one transaction), so the view orders them by user id. The text holds
  the order they were written in, and the bubble recomputes spans from it — nothing depends on the
  order of this list.
- `send_message` gains an eighth argument, `p_mentions jsonb default '[]'`, and validates every id
  before storing anything: only a `text` message, only in a `group`, only another participant of
  that same conversation, at most 50, each a canonical uuid string. Anything else is `MC008` — the
  same error the composer already shows for a malformed message. The rows are inserted in the same
  transaction as the message, so the `after insert` trigger's push can read them after commit.
- RLS: participants of the conversation may `select`; only the security-definer function writes.
- **A forward copies the message, not the mentions.** A mention is personal to the conversation it
  was written in; a copy in another chat must not call the original addressees.
- **An edit does not re-resolve mentions.** The field is text and the ids were decided when it was
  sent; re-deriving on `edit_message` would need the members' names on the server, duplicate the
  rule in PL/pgSQL, and still could not un-send the notification. The bubble only highlights names
  that are still in the text, so an edit that removes a name simply drops its highlight.

### 3. Client: mention ids travel beside the content, never inside it

- `Message.mentions: List<UserId>` and `OutgoingMessage.mentions` carry what the message calls;
  `MessageContent` is untouched, so every existing `when` and every stored `content_json` stays
  valid.
- `MessageDraft.Text(text, mentions)` carries them to the send; `SendMessageRequestDto.mentions`
  is the wire shape; `MessageDto.mentionedUserIds` reads `message_details.mentioned_user_ids`.
- Room schema **14 → 15** adds `messages.mentions_json` (nullable, the list as JSON), so an
  offline copy keeps its highlights, and **15 → 16** adds `conversations.last_message_mentions_me`
  for the banner (one flag per chat-list row, `0` by default); nothing is dropped and the outbox
  survives, like every other migration. A draft needs **no** mention state: the text already says it.
- The composer's picker is one more surface over the same text field: typing `@` (or tapping the
  `@` button, which groups only show) lists the other members, filtered by name or handle, with
  arrow keys / Enter / Escape on desktop and a tap everywhere else. Picking writes
  `@Name ` into the field; there is nothing else to remember, so a draft, a restored draft, and a
  message typed on another device mean the same thing.
- The bubble marks each span (`@` + name) with a tint of the bubble's accent at 14 % (18 % for the
  reader's own mention, which is also semi-bold and underlined), while the **words keep the
  bubble's own text colour**. That is the contrast-safe shape: colouring the words in the accent
  over a tint of the same accent measured 4.38:1 on a received bubble in the light theme and
  3.56–4.34:1 for the reader's stronger tint — below the 4.5:1 AA floor (F-18). With the words in
  the bubble's colour every combination measures 5.21–11.64:1, and weight plus underline is a
  second signal that survives colour blindness. Spans are computed from the ids the message carries
  — never from a name that merely appears in the text — and disappear if an edit removes the name.
  A screen reader hears "Mentions you" as the bubble's state description when the message calls the
  reader (F-19), because a tint is invisible to it.

### 4. Notifications: a mention is a call by name, and has its own switch and channel

- `send-push` reads `message_mentions` for the message and marks those recipients. A mention
  **overrides the conversation's mute and the group switch**: muting a chat is about chatter, not
  about being called out. It does not override `preview_enabled` — a locked phone still shows only
  "X mentioned you" when previews are off.
- `notification_preferences.mentions_enabled` (default `true`) is the user's way out of that
  override; `set_notification_preferences` gains `p_mentions_enabled` and the profile sheet a fifth
  switch under "Group messages".
- The push's `data.type` becomes `mention` instead of `message`, which on Android selects a new
  `mentions` notification channel (importance high, its own system switch) and puts "Mentioned you"
  in the thread line. The thread keeps the mention channel while it stands, since a notification
  cannot change channel after it is posted; a later ordinary message updates the same thread in the
  channel it already had.
- A mention that also arrives in a conversation the reader already has open is not shown, exactly
  like any other message there.
- **The same rule runs in the app.** While the app is on screen the OS push is dropped and the
  in-app banner decides, so the banner applies the mention override too: `get_my_conversations` /
  `get_my_group_conversations` return `last_message_mentions_me`, `LastMessagePreview.mentionsMe`
  carries it, `InAppNotificationDecider` lets a mention through the mute and the group switch (and
  only the mentions switch stops it), and the banner prefixes the body with "Mentioned you" (or
  "*name* mentioned you"). Without this the feature's promise held only while the user was *not*
  using the app — and for a desktop user, who has no push at all, it never held.

## Consequences

- **Old clients keep working.** They show `@Ada Lovelace` as ordinary text, receive a `mention`
  push they route to the generic fallback, and never send a `p_mentions` argument (the default
  applies). New clients read the extra view column through typed DTOs whose `Json` ignores unknown
  keys, and every new field has a default, so a new client against an old server reads the same
  way.
- **One rule, one place.** The parser, the picker, the highlight names, and the server's validation
  all come from `MessageMentions` / `send_message`; a rename that changes a display name also
  changes what `@` inserts and what the parser finds, with no migration.
- **A mention of someone who left** is dropped by `send_message` rather than stored and never
  delivered — and the message still goes out (F-02). The sender never sees a failure for a race they
  did not cause; the mention simply has nobody left to call, and the text stays as typed.
- **Both channels agree.** A mention reaches the reader in the background (push) and on screen (the
  banner), on Android, iOS and desktop; the mentions switch is the one control that turns both off,
  and the mute copy says so where the user chooses a duration.
- **No "mentions" inbox.** The index on `(user_id, created_at desc)` exists for a future "where was
  I called" list; this change does not add one (documented in the review as a follow-up).
- **Tests:** `MessageMentionsTest` (parser and naming rules), `MentionDraftTest` (composer
  detection), `ChatItemsMapperTest` (spans), `MessageMapperTest` (a stored mention comes back as
  an id), `MessageEntityMapperTest` (Room round-trip), `ConversationMapperTest` (the chat-list
  mention flag), `InAppNotificationDeciderTest` (the banner's decision table, mentions included),
  `ChatViewModelTest` (a group send records mentions, a direct chat does not), `content_test.ts`
  (mention wording). The SQL side is covered by the staging runbook in the review: the project has
  no automated database harness.

## Alternatives considered

| Alternative | Why not |
| --- | --- |
| Tokens in the body (`<@uuid>`, `@[Ada](uuid)`) | The body is shown by older clients, previews, search and notifications; a token would leak into all of them, and every renderer would need the parser. It also makes the text no longer what the user typed. |
| Store mentions inside `content_json` (client-side only) | Other devices, notifications and search would not see them; the server could not check who may be called. |
| Keep a hidden selection in the composer (`LocalState` beside `replyTo`) | It drifts on every edit, has to be persisted with the draft, and cannot explain text typed elsewhere. The text already says who it calls. |
| Parse names on the server | Requires the member list and the naming rule in PL/pgSQL; a display name shared by two members makes it ambiguous; and the rule would exist twice. |
| Mentions in captions/albums too | A caption is not a `text` message and the server's shape rules are per kind; the composer only derives mentions for a text send, and `send_message` refuses them elsewhere. |
| A separate `mentions` notification thread | Two notifications for one chat; the messaging thread per conversation (ADR 0023) is the product behaviour. |
| Mention everyone (`@all`) | A product feature with its own abuse rules; not in this task. |
