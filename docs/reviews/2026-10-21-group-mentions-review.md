<!--suppress SpellCheckingInspection -->
# Review — Group @mentions (ADR 0040)

- **Reviewed:** branch `arena/220acf83-metochat` (PR to be opened after this review), base
  `f5793588`
- **Date:** 2026-10-21 (verification and analysis pass: 2026-10-22)
- **Scope:** the "group @mention" change end to end — migration `20261104120000_group_mentions.sql`,
  `send_message` / `message_details`, `send-push` + `_shared/content.ts`, the Kotlin model / domain
  / network / data / Room layers, the composer picker, the bubble highlight, the Android
  notification channel, the profile notification switch, tests and this documentation.
- **Method:** static review against `PROJECT_RULES.md`, a call-site trace of every changed
  signature, an adversarial read of the failure paths (retry, offline, edit, forward, delete,
  sign-out, muted chat, previews off, old client), and four expert passes (§7). **No compiler was
  available in this environment** (no JDK, no Gradle, no Deno), so nothing was built or run; the one
  API whose existence mattered was checked against androidx's published API dumps (§8, item 2), and
  §8 lists what CI must confirm first.

## 1. Verdict

The feature is implemented in the place the architecture asks for it, and the design holds under
the awkward cases: a mention is **text**, its ids are **derived from that text by one rule that the
picker and the bubble also use**, and the server **re-validates every id**. That choice is what
makes drafts, restored drafts, offline sends and messages typed on another device mean the same
thing without storing a hidden selection anywhere.

The delivery side is complete: the mention overrides a muted chat and the group switch (a call by
name is not chatter), but not previews, and it has its own user switch and Android channel, so the
user who wants quiet groups can still be reached by name — and can turn even that off.

| | |
| --- | --- |
| Requirement coverage | 5 / 5 of the task's own definition (§2) |
| Rule violations found | 0 |
| Defects fixed in this branch | 10 (F-01 composer index, F-02 stale mention id, F-04 mute copy, F-08 picker scroll, F-13 poll argument, F-14 mention toggle, F-17 in-app silence, F-18 contrast, F-19 accessibility, F-21 decider tests) |
| Open findings | **No P1 left.** F-05 waits for a database harness (runbook in §8.1); F-12 (nothing compiled here), F-09 (no Room migration test) and F-16 (the rules name lint tasks this build does not register) are infrastructure; the rest are accepted P3 edges |
| Test coverage of the new logic | 16 parser tests, 11 composer-detection tests, 4 span/mapper tests, 2 chat-list-mapper tests, 11 decider tests, 3 ViewModel tests, 3 push-wording tests |
| Build confidence | medium until CI compiles (§8) |

## 2. Requirement traceability (the task, item by item)

| # | Requirement | Where | Status |
| --- | --- | --- | --- |
| R1 | Composer `@` + member picker | `ChatComposer` + `MentionSuggestions.kt`; candidates from `ChatUiState.mentionCandidates` (`ChatViewModel.kt:479`), which come from `ConversationPreview.participants` — no new query | ✅ |
| R2 | `send_message` (RPC/DTO) carries mention ids | `SendMessageRequestDto.mentions` → `p_mentions`; `send_message`'s 8th argument validates and stores them (`20261104120000_group_mentions.sql:193`); `message_details.mentioned_user_ids` returns them | ✅ |
| R3 | `send-push` mention channel | `_shared/content.ts:mentionNotification`, `send-push/index.ts` (`message_mentions` read, mute/switch override, `data.type = mention`), Android `mentions` channel in `NotificationChannels` | ✅ |
| R4 | Bubble highlight | `MessageBodyUi.Text.mentions` spans (`ChatBodyMapper.mentionSpans`) rendered as an `AnnotatedString` (`MessageBubble.kt:395`) | ✅ |
| R5 | Why: groups had no targeting | A mention is the only addressing a group has; it also reaches a muted member and has its own switch | ✅ |

## 3. Design review

**Why names in the text, and ids derived from them (correct).** The composer's text never enters
`ChatUiState` (R-PERF-10) and is persisted as characters only (ADR 0034). A hidden selection would
have to be stored beside the draft, re-mapped after every edit, and still could not explain text
typed on another device. `MessageMentions` resolves names with one rule — display name, or the
unique handle when two members share it, longest match, word boundaries, `@` only at a word start —
and the picker inserts exactly that string. The parser, the picker, the highlight map and the
server's participant check therefore cannot disagree about who `@Ada Lovelace` means.

**Why mention rows beside the message (correct).** `body` is what an older app renders; a token
such as `<@uuid>` would leak into old clients, previews, search and notifications. A row per called
member keeps the text exactly as typed, gives the view one cheap aggregate, and lets the push
function answer "who is called" with one request. The unique `(message_id, user_id)` key makes the
resolved list idempotent (`on conflict do nothing`), which matters because the retry path may run
the same send twice.

**Where mentions are refused (complete).** `send_message` rejects non-text kinds, direct chats,
non-participants, the sender, more than 50 entries, and non-uuid strings, all as `MC008` (the
existing "invalid message" error). The client adds the same guard earlier: `ChatViewModel.send`
derives mentions only when nothing is attached and the conversation is a group, and the composer
hides the picker while editing or captioning. A normal user can therefore never reach the server's
error path through the picker.

**Notification policy (deliberate).** A mention overrides `muted_until` and `groups_enabled` — the
two switches that are about volume — but not `preview_enabled`, which is about privacy. It has its
own `mentions_enabled` switch so the override is not a trap, and its own Android channel so the
system settings can silence it independently. The alternative (mentions obey the mute) would make
the feature useless in exactly the groups where it matters. The same policy now runs in the in-app
banner, so the two channels agree whoever is looking at the app (F-17).

**Forwarding and editing (deliberate).** A forward copies the message only, so a mention never
calls somebody in a conversation they are not part of. An edit does not re-resolve ids (the server
has no naming rule and the notification has already been sent); the bubble only highlights names
still present in the text, so an edit that removes a name removes its highlight. Both are recorded
in ADR 0040 §2 and in the findings below.

## 4. Rule compliance

| Rule | Check | Notes |
| --- | --- | --- |
| R-LANG-1…5 | ✅ | identifiers, KDoc, SQL comments, TS comments, tests, strings, ADR and this review are English; no Turkish in any artifact |
| R-LANG-3/4 (UI strings) | ✅ | all new strings live in the features' `composeResources/values/strings.xml` (`chat_action_mention`, `chat_mention_close`, `profile_notifications_mentions*`) and in `androidApp/src/main/res/values/strings.xml` for the channel and the thread line |
| R-MOD-* | ✅ | Supabase SDK only in `core:network`; Room only in `core:database`/`core:data`; the chat feature depends on `core:domain` (`MessageMentions`, `MentionMember`) but never on `core:data`/`core:network`; no feature-to-feature dependency |
| §6 data classes | ✅ | every new model is `@Serializable`, immutable, `val`-only; DTO ↔ domain mapping stays in `core:data` |
| R-PERF-10 | ✅ | the picker reads `TextFieldState` through `snapshotFlow`, its state is local to the composer, and no keystroke enters `ChatUiState`; `mentionCandidates` changes only when the conversation does |
| R-PERF-11/12 | ✅ | no writes during composition (the `lastMention` holder is a plain array, the pattern the composer already uses for the mode bar); new UI types are `@Immutable` |
| §13 coroutines | ✅ | `LaunchedEffect` collection is scoped to the composer; the existing `viewModelScope`/`applicationScope` paths are untouched; no `GlobalScope` |
| R-OFF-6/7/8 | ✅ | Room 14 → 15 adds one nullable column and 15 → 16 one defaulted flag; the outbox is untouched; nothing is dropped |
| R-OFF-9 | ✅ | the mention list is stored as JSON with `LocalJson`; an unreadable value degrades to "no mentions" through the existing `decodeOrNull` |
| §14 tests | ✅ (partial) | parser, detection, spans and ViewModel tests are in `commonTest`; the SQL function has no pgTAP test (the project has no database test harness — F-05) |
| §16.2 commits | ✅ (to be made) | Conventional Commit, English |
| §18 checklist | ⚠️ | "checked on a build" is the one item CI has to complete (F-12) |

## 5. Findings

The 2026-10-22 analysis pass added F-17…F-19 and corrected F-08; the work plan that orders all of
them is in `docs/reviews/2026-10-22-group-mentions-analysis.md`, and the implementation pass that
closed F-02, F-04, F-17, F-18, F-19 and F-21 is §9 of that document. The rows below describe the
finding and what answers it, in the past tense where it is closed.

| ID | Sev | Area | Finding | Status |
| --- | --- | --- | --- | --- |
| F-01 | **P2** | composer | The highlighted row could point past the end of a shrunken list (a member leaving while the list was open), and Enter would have thrown `IndexOutOfBounds` | **Fixed** — arrow keys are ignored on an empty list, Enter picks `matches.getOrNull(...) ?: firstOrNull()` and does nothing when there is nobody left; the highlight resets whenever the query changes |
| F-02 | **P2** | server | A mention id that is no longer a participant was refused with `MC008` for the *whole* message — a race the sender cannot cause blocked their text | **Fixed** — `send_message` now derives the rows from the ids that still resolve (and drops the sender's own) instead of raising, so the message goes out and the mention simply has nobody left to call; the array's shape is still validated. Runbook §8.1, step 3 |
| F-03 | **P2** | Android | A thread that a mention opened stays in the `mentions` channel when a later ordinary message updates it (Android ignores a channel change after posting) | Accepted — documented in ADR §4; splitting the thread into two notifications would be worse |
| F-04 | **P2** | product | A muted chat now still notifies on a mention, and no surface said so | **Fixed** — the mute dialog says "Mentions still reach you unless you turn them off in Settings" (`chat_mute_dialog_mentions_note`), the group settings say the same under their notifications tile, and the profile description names both overrides ("even in muted chats and when group messages are off") |
| F-05 | **P2** | verification | `send_message`'s mention validation and the view aggregate have no automated test | **Partial** — the project has no database harness (`supabase/tests` does not exist and no job has Postgres), so no test can run in CI. A ten-step staging runbook with exact queries and expected answers is in §8.1; automating it needs a database test job first |
| F-06 | P3 | data | Editing a message does not re-derive its mentions, so an edit that adds `@Name` shows no highlight | Accepted and documented in ADR §2; the notification has already been delivered and cannot be recalled |
| F-07 | P3 | API | `p_mentions` is validated as canonical hyphenated uuids | Accepted — the only producer is `UserId.value` from GoTrue |
| F-08 | P3 | UI | The picker showed at most five matches and — contrary to this row's first wording — did **not** scroll, so a twelve-member group could hide a member until a second character was typed | **Fixed** — the list now matches up to 50 members, shows five rows at a time and scrolls the highlighted row into view (arrow keys included) |
| F-09 | P3 | Room | The 14 → 15 and 15 → 16 migrations have no automated test (project-wide gap, also in the previous review) | Open, pre-existing |
| F-10 | P3 | Kotlin | `snapshotFlow { Triple(text, start, end) }` allocates one object per keystroke | Accepted — the same order of allocation as the existing text flow; a data class would only rename it |
| F-11 | P3 | push | `mentionNotification` marks `isGroup = true` unconditionally | Accepted — `send_message` stores mentions only in groups, so the function can only be called for one |
| F-12 | **P1** | verification | Nothing was compiled, linted or run here (no JDK, no Deno) | Open — not a code defect; gated by CI (§8) |
| F-13 | **P2** | network | `createPoll` sent a `p_mentions` argument that `create_poll` does not declare — a poll is not a text message and can carry no mention | **Fixed** — the argument is gone; mentions travel only through `send_message` |
| F-14 | P3 | composer | The `@` button closed the list only by setting the dismissal query, leaving the open state to the next text emission; opening it from an unfocused field left the keyboard behind; and the button, the panel and the key handler each decided visibility separately, so a staged attachment could leave Enter picking from an invisible list | **Fixed** — the button clears the open draft itself, opening requests focus, and one `isMentionListVisible` value now gates the panel, the button (hidden while attachments are staged) and the Up/Down/Escape/Enter handling |
| F-15 | P3 | data | Before the first timeline emission `MessagesState.viewerId` is still `null`, so a hand-typed `@` of one's own name would be sent and then refused by `send_message` (`MC008`) | Accepted — the picker never offers the sender, and the same viewer id already gates the composer's own name label; the timeline is emitted from the local database on a cold start, so the window is a loading screen |
| F-16 | P3 | verification | `PROJECT_RULES.md` names `metochat.detekt` / `metochat.spotless` / `metochat.kover` and the commands `spotlessCheck` / `detekt` / `koverVerify`, but this checkout registers only the four KMP convention plugins — those tasks do not exist | Open, pre-existing — the change was style-matched by hand against the surrounding code; the rule text and the build should be reconciled separately |
| F-17 | **P1** | notifications | The mention override lived only in `send-push`. In the foreground every push is dropped and the in-app banner decides — and it obeyed the chat's mute and the group switch and had no mention wording, so a mention in a muted group was **silent while the app is open**, and silent for desktop users altogether | **Fixed** — `20261105120000_in_app_mentions.sql` adds `last_message_mentions_me` to both list RPCs; `ConversationPreviewDto` → `LastMessagePreview.mentionsMe` → `InAppNotification.isMention` carry it; `InAppNotificationDecider` applies the push's rule (mention overrides the mute and the group switch; only `mentionsEnabled` stops it); the banner says "Mentioned you" / "*name* mentioned you" (`ui_notification_mention_*`). `InAppNotificationDeciderTest` covers both directions |
| F-18 | P2 | UI | A mention's words were painted in the accent over a tint of that same accent, so the span was the least legible text in the message: 4.38:1 on a received bubble in the light theme, 3.56/3.78:1 for the reader's stronger tint (AA wants 4.5:1 for body text) | **Fixed** — the words keep the bubble's own text colour; only the tint marks the span (14 %), the reader's mention adds semi-bold, an underline and an 18 % tint — 5.21–11.64:1 in all four bubble/theme combinations |
| F-19 | P2 | accessibility | A mention was colour and weight only; a screen reader read the raw text and could not tell that the message calls the reader by name | **Fixed** — a bubble whose text mentions the reader carries `stateDescription = "Mentions you"` (`chat_message_mentions_you`, set from `MentionUi.isViewer`), so the one fact the feature adds is announced |
| F-20 | P3 | product | A mention deliberately bypasses the mute, and every mention message alerts (`alert = true` on the first post of each message): a member can force an alert per message in a chat they muted | Accepted for now — that is the same rate as an unmuted chat, and the thread collapses into one entry; a per-conversation mention rate limit is the follow-up if it is abused |
| F-21 | P2 | tests | `InAppNotificationDecider` had no unit test although its KDoc argues the decision is a pure function "unit tested without a database, a network or a realtime channel" — and it is the class F-17 changes | **Fixed** — `InAppNotificationDeciderTest` (11 tests): the refreshed baseline, freshness, the mute, both switches, the mention override in both directions, the conversation on screen, the reader's own message and a repeated snapshot |

## 6. Test coverage of the change

| Test | Covers |
| --- | --- |
| `MessageMentionsTest` (16) | name matching, case, longest name, word boundaries, addresses, start of text, punctuation, duplicates, shared display names → handles, a handle that is another's display name, one-letter names → handles, self-exclusion, empty members, order, the 50 limit |
| `MentionDraftTest` (11) | `@` at the start, filtering by name/handle/any word, names with spaces, closing after a complete name, addresses, a caret mid-sentence, no match, Escape dismissal, direct chats, an over-long fragment, the inserted token |
| `ChatItemsMapperTest.aMentionIsFoundWhereItsNameStandsInTheText` | exact span offsets and `isViewer` |
| `…aMentionWhoseNameWasEditedAwayHasNoSpan` / `…aMentionOfAnUnknownMemberIsSkipped` | the two "the ids and the text disagree" cases |
| `MessageMapperTest.aMentionKeepsTheIdsTheServerStored` / `…aMessageWithoutMentionsCarriesNone` | the DTO's `mentioned_user_ids` becomes `Message.mentions`, deduplicated |
| `MessageEntityMapperTest` (2) | mentions survive the Room JSON column, and an empty list stores no column value |
| `ChatItemsMapperTest.aMentionReachesTheBubbleThroughTheMapper` | the names map reaches the bubble body through `buildChatItems` |
| `ChatViewModelTest.theMentionPickerOffersEveryOtherMemberOfAGroup` | the picker offers the other members only, and nothing in a direct chat |
| `ChatViewModelTest.aGroupMessageRecordsTheMembersItCallsByName` | a group send carries `mentions = [jane]` |
| `…aDirectChatMentionsNobodyEvenWhenTheTextNamesThePeer` | the direct-chat guard |
| `ConversationMapperTest` (+2) | the chat list's `last_message_mentions_me` reaches `LastMessagePreview.mentionsMe`, survives the stored copy, and reads as `false` from a server without the column |
| `InAppNotificationDeciderTest` (11) | the banner's decision table: baseline, freshness, mute, both switches, the mention override in both directions, the open chat, the reader's own message, a repeated snapshot |
| `content_test.ts` (3) | the mention wording with previews on and off, and a deleted message never notifying |

Gaps, ranked: the SQL function (F-05), the migration (F-09), and a Compose UI test of the picker
(the project still has no UI test infrastructure).

## 7. Expert evaluation

### 7.1 Senior UI designer

- **The highlight is a tint, not a chip.** `SpanStyle(background = …)` keeps the line height and
  the bubble's existing padding; a chip would have needed inline content and changed the text
  metrics of every mentioned line. The tint is `primary` on a received bubble and the bubble's own
  content colour on an own one, at **14 %**; the reader's own mention adds semi-bold, an underline
  and an **18 %** tint. The first version tinted the words too and pushed them under AA (F-18); the
  shipped shape is an intensity *plus* a second signal that costs no contrast.
- **The picker is a separate floating surface, not a row inside the glass pill.** Five rows at
  52 dp inside a 60 dp pill would have distorted the composer's shape; the surface uses the same
  `MetoGlassSurface` and corner language, so it reads as part of the composer while staying
  dismissible.
- **The rows follow the existing avatar grammar**: 32 dp `MetoAvatar`, name in `bodyMedium`, handle
  in `labelSmall`/`onSurfaceVariant`. No new type scale, no new colour.
- **The `@` button only exists where it can do something** (groups with loaded members), and turns
  into a primary-tinted state while the list is open — the same "open/closed" vocabulary as the
  attach button's close icon.
- Concern: on a 360 dp screen the end cap now holds two icon buttons plus the send button. It fits
  (96 + 64 dp), but it is the tightest row in the composer; if a third action is ever added it
  should move into the header instead.

### 7.2 Senior UX designer

- **Recognition over recall.** Typing `@` is the universal gesture; the button is there for people
  who do not know it. Both open the same list, filtered by what has been typed — including a later
  word of the name (`@Lov` finds "Ada Lovelace"), because people remember surnames.
- **The list closes itself.** It only exists while the fragment is a prefix of a member; a complete
  name followed by a space closes it, so the composer never sits in a modal state the user has to
  dismiss. Escape and the back gesture also close it (desktop and Android respectively).
- **The text stays the source of truth**, which the user can feel: the name they see is exactly the
  text that will be sent, and opening the chat later shows the same characters. There is no
  invisible tag that can point at the wrong person.
- **Being called is answered before reading.** The reader's own mention is the stronger tint, an
  underline and a screen-reader state; the notification says "X mentioned you" and, on a locked
  screen with previews off, says only that. With the app open the banner says it too (F-17), so the
  promise does not depend on where the user is looking.
- **Quiet by default, never silent by accident.** A mention reaches a muted group — the product
  intent — and the mute dialog now says so where the choice is made (F-04), while the profile
  sheet has the switch that turns the override off, next to the group switch whose override it is.
- **Empty states handled:** a direct chat has no picker at all; a group with no members loaded shows
  no button; a caption and an edit hide the list, matching what the server accepts.

### 7.3 Senior Compose Multiplatform developer

- **No new state in the composer's hot path.** The picker is driven by `snapshotFlow {
  Triple(state.text, state.selection.start, state.selection.end) }` with `distinctUntilChanged`, so
  it reacts to edits and caret moves without reading state during composition and without
  recomposing the message list. Its own visibility is local `mutableStateOf`.
- **Cursor handling is explicit.** Picking replaces `[@…cursor]` inside `state.edit { }` and places
  the caret after the inserted token (`placeCursorAfterCharAt(length - 1)` at the end of the text,
  `placeCursorBeforeCharAt` in the middle) — the two calls verified against androidx's published
  `TextFieldBuffer` API (§8); `setTextAndPlaceCursorAtEnd` was deliberately **not** used, because it
  would jump the caret to the end of a sentence the user is editing in the middle.
- **Desktop keys are handled before the send key.** `onPreviewKeyEvent` consumes Up/Down/Escape/
  Enter while the list is open, so Enter picks a member instead of sending a half-typed mention;
  the existing `sendsOnEnterKey` path is untouched for every other state.
- **The list is a `LazyColumn` with a bounded `heightIn`** — safe to measure inside a `Column` that
  already sizes itself to the screen; no nested scrolling conflict because the composer itself does
  not scroll.
- **The highlight is one `buildAnnotatedString` per body, keyed on the body, `isMine` and the
  content colour**, so a theme switch rebuilds it and typing in the field does not.
- Concern: `MetoGlassSurface` is rendered inside the composer's `Column`, so the picker grows the
  composer by up to 5 × 52 dp; the existing `onSizeChanged` in `ChatScreen` already accounts for
  that (the list padding follows the composer height), but CI/visual review should confirm the
  growth animation does not fight the message list's inset.

### 7.4 Senior Kotlin developer

- **One rule, one implementation.** `MessageMentions.mentionNames(members)` is the single place
  that decides "display name or handle"; `mentionedUserIds` (parse), `toMentionCandidates` (picker)
  and `toMentionNames` (highlight) all call it. There is no second copy of the rule in the feature
  or in Pl/pgSQL.
- **The parser is linear and allocation-light:** candidates sorted by length once, a single forward
  scan of the text, a `LinkedHashSet` for order-preserving dedupe, a cap that mirrors the server.
  `regionMatches(..., ignoreCase = true)` rather than `lowercase()` per comparison.
- **Nullability and ordering are explicit.** `MessageDraft.Text.mentions` defaults to `emptyList()`,
  so every existing construction site and every stored draft keeps compiling and decoding; the
  outbox reads the mentions from the draft it already stores rather than adding a column.
- **Failure paths degrade instead of throwing:** unreadable `mentions_json` → no mentions
  (`decodeOrNull`); unknown member in the name map → no span; an index past the end → the first
  match. The one place that could throw (`matches[highlightedIndex]`) was found and fixed (F-01).
- **Serialization stays in one layer.** The DTO carries `List<String>` (`mentioned_user_ids`), the
  domain carries `List<UserId>`, the entity stores JSON, and the mapper is the only place that
  crosses those representations.
- Nit: `toMentionNames()` rebuilds the map whenever the conversation flow re-emits, including a
  typing-status change if that were part of the same flow — it is not (the flow is `conversation`),
  so this is a non-issue today.

## 8. What CI must confirm first (risk register)

Ordered by likelihood of failing the first build, since nothing was compiled here:

1. **Generated Compose resources**: `chat_action_mention`, `chat_mention_close`,
   `profile_notifications_mentions`, `profile_notifications_mentions_description` — the imports in
   `ChatComposer.kt`/`NotificationSettingsSection.kt` must match the generated accessors
   (`Res.string.chat_action_mention`, …).
2. **`TextFieldBuffer` cursor API**: ✅ **verified here** — `placeCursorBeforeCharAt(int)` and
   `placeCursorAfterCharAt(int)` are public members of
   `androidx.compose.foundation.text.input.TextFieldBuffer` (the receiver of `TextFieldState.edit`)
   in androidx's published API dumps from `1.6.0-beta01` through `1.10.0-beta02`, which brackets the
   Compose version this project pins. `replace(start, end, CharSequence)`, `length` and `selection`
   are public on the same class. `setTextAndPlaceCursorAtEnd` (used elsewhere in the project) is a
   different call and was still not used, because it would jump the caret to the end.
3. **`combine` with four flows** in `ChatViewModel.messages` — the four-argument overload exists;
   the lambda destructuring of the `Triple` in the composer is a separate construct.
4. **Room schema 14 → 16**: `@Database(version = 16)`, the entities' two new columns and the two
   migrations must agree on the names, nullability and default (`mentions_json` nullable;
   `last_message_mentions_me` `INTEGER NOT NULL DEFAULT 0`, written as `defaultValue = "0"` on the
   entity so Room's identity check accepts the migrated table).
5. **`ListSerializer(UserId.serializer())`** in `MessageEntityMapper` — the file already imports
   `ListSerializer` and uses the same pattern for reactions.
6. **PostgREST**: the new `send_message` signature is resolved by named arguments, and
   `set_notification_preferences` with five arguments keeps working for a four-argument client
   through the default. `notify pgrst, 'reload schema'` is at the end of the migration.
7. **Deno**: `content_test.ts` imports `mentionNotification`; `deno test supabase/functions` and
   `deno check` on `send-push/index.ts`.
8. **Style**: the checkout has no detekt/ktlint/spotless plugin (F-16), so import order, naming and
   line length were matched by hand against the surrounding files; nothing will check them in CI
   until the documented quality plugins are actually applied.
9. **Deploy order**: the migrations must be applied before `send-push` is deployed — the function
   selects `message_mentions`, so a function that runs first would fail every message push. The
   reverse order is harmless for reads: an old function ignores the new table.
10. **The second migration** (`20261105120000_in_app_mentions.sql`) recreates both chat-list
    functions with one more column. The two edited bodies were copied from their latest definitions
    (`20261028120000_conversation_archive.sql:129` and `20261024120000_empty_chat_preview.sql:155`)
    by a script that asserted each anchor occurred exactly once, and the column order of
    `returns table` matches the outer `select` (Postgres matches them positionally). The generated
    resource accessors to confirm on the first build are `ui_notification_mention_body`,
    `ui_notification_mention_group_body`, `chat_message_mentions_you`,
    `chat_mute_dialog_mentions_note` and `groups_notifications_mentions_note`.

Commands that exist in this checkout: `./gradlew jvmTest` (or `allTests`),
`:androidApp:assembleDebug`, `:shared:linkDebugFrameworkIosSimulatorArm64`, and
`deno test supabase/functions` + `deno check supabase/functions/send-push/index.ts`.

### 8.1 Staging runbook for the mention SQL (F-05)

There is no database test harness in this project (`supabase/tests` does not exist and no job has a
Postgres), so the server side can only be proved by running it. These checks are written for a
scratch project; every step is inside one transaction and `rollback` discards the writes. They have
**not** been executed — no Postgres was available here — so the exact psql incantation is part of
what they verify.

Fixture: users **A** (the reader), **B** (the sender) and **C**; group **G** with A, B and C; direct
chat **D** between A and B. Run as `postgres` (the owner), then impersonate each user with

```sql
begin;
select set_config('role', 'authenticated', true);
select set_config('request.jwt.claims',
    json_build_object('sub', '<USER_UUID>', 'role', 'authenticated')::text, true);
```

| # | As | Check | Query (abridged) | Expected |
| --- | --- | --- | --- | --- |
| 1 | B | A mention is stored and returned | `select mentioned_user_ids from public.send_message('<G>', gen_random_uuid(), 'text', '@Ada can you look?', '[]'::jsonb, null, null, jsonb_build_array('<A>'));` | `["<A>"]`; one row in `message_mentions` |
| 2 | B | The sender cannot mention themselves | same with `jsonb_build_array('<B>')` | `[]` and no row — the message itself is stored |
| 3 | B | A member who left is dropped, not fatal (F-02) | delete C's `conversation_participants` row as `postgres` first, then send with `jsonb_build_array('<C>')` | `[]` **and** a new `messages` row: the text still goes out |
| 4 | B | A direct chat calls nobody | `send_message('<D>', …, jsonb_build_array('<A>'))` | `MC008` |
| 5 | B | A non-text kind calls nobody | `p_kind => 'sticker'`, `p_mentions => jsonb_build_array('<A>')` | `MC008` |
| 6 | B | The cap is 50 | `p_mentions => (select jsonb_agg(gen_random_uuid()) from generate_series(1, 51))` | `MC008` |
| 7 | B | A malformed array is MC008, not 22P02 | `p_mentions => '["not-a-uuid"]'::jsonb` | `MC008` |
| 8 | A | The chat list reports the mention | `select last_message_mentions_me from public.get_my_group_conversations('<G>');` | `true` right after #1; `false` after B sends an ordinary text; `false` on the direct list too |
| 9 | A | A forward carries no mention | `select mentioned_user_ids from public.forward_message((select id from public.messages where conversation_id = '<G>' order by created_at desc limit 1), '<D>', gen_random_uuid());` | `[]` |
| 10 | — | The signature replaced the old one, with the right grants | `select p.proname, pg_get_function_identity_arguments(p.oid), p.proacl from pg_proc p where p.proname in ('get_my_conversations', 'get_my_group_conversations');` | one row per name, the arguments of the newest version, `authenticated` present and `anon`/`public` absent |

`commit;` instead of `rollback;` only on a scratch project you intend to throw away.

**Interpretation rule:** any other answer is a defect, not a "looks fine". Steps 1 and 8 are the
feature; 2–7 are the server's promises; 9 and 10 are the two ways this change could break a chat
list for everybody.

## 9. Punch list

**Before merge (blocking)**
- [ ] CI: `jvmTest`, Android and iOS compile (F-12); the lint tasks named in the rules do not exist
      in this checkout (F-16). Everything this branch changes compiles or it does not — nothing here
      was built.
- [ ] Run §8.1 against a scratch project, on top of both migrations: it is the only executable
      proof of the server side (F-05).
- [ ] Check the banner on a device: a mention in a **muted** group with the app open on another
      chat must show "Ada mentioned you: …" (F-17), and the mute sheet must say so (F-04).
- [ ] Check the mention's contrast in both themes (F-18) and read one mentioning message with a
      screen reader (F-19).

**Should follow soon (P2)**
- [ ] Add the database test job the runbook waits for: a seeded Postgres in CI and the same ten
      checks as tests (F-05).
- [ ] Commit exported Room schemas and add migration tests (F-09, pre-existing).
- [ ] Revisit the Android channel behaviour after a mention (F-03) if analytics show confusion.

**Explicitly out of scope, recorded so nobody re-derives them**
- A "mentions" inbox / jump-to-mention list (the `(user_id, created_at desc)` index is in place for
  it), `@all`, mentions in captions, re-resolving mentions on edit, and a server-side name parser.
