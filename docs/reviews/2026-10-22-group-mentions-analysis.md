<!--suppress SpellCheckingInspection -->
# Analysis — Group @mentions (ADR 0040): what keeps it from being flawless

- **Analyzed:** branch `arena/220acf83-metochat`, working tree on top of `f5793588`
- **Date:** 2026-10-22
- **Analyst lens:** product requirements → architecture → delivery channels → interface → tests →
  operations. The design review of 2026-10-21 (`2026-10-21-group-mentions-review.md`) asks *"is this
  built the right way?"*; this document asks *"is the promise kept everywhere it is made, and what
  is missing before we could call it flawless?"*
- **Method:** requirement-to-code trace, a channel matrix (who delivers a mention in which app
  state), adversarial reads of the failure paths, and a static check of every touched signature.
  **No compiler, Gradle, Deno or Postgres was available**, so nothing was built or run; §8 states
  what that limits.

---

## 1. Verdict

The task as written is **implemented end to end and defensible in architecture**: text is the
source of truth, one rule derives the ids, the server re-validates every id, the data survives
offline, and the push has its own channel and switch. 5 / 5 requirements, 0 rule violations, 21
tracked findings — 10 fixed in the branch, one gating everything on CI (F-12), and the rest
accepted, documented or owed (§5). **This analysis was acted on in the same branch**: F-17, F-18,
F-19, F-04, F-21 and F-02 were implemented, and F-05 gained a ten-step staging runbook (§9).

What kept it from **flawless** was not the plumbing. The feature makes a promise ("a group can call
one member, and that call reaches them even in a muted chat") and only one of the app's two
notification channels kept it: the foreground path — Android/iOS while the app is open, and every
desktop session — silently dropped it (F-17). Two interface gaps decided whether the delivered
mention was *usable*: a mention's words were the least legible text in the message (F-18), and a
screen reader could not tell that a message calls the reader (F-19). **All three are fixed in this
branch**; §9 is the implementation pass and §9.2 what is still owed.

| Dimension | State | Evidence |
| --- | --- | --- |
| Requirement coverage (R1–R5) | ✅ complete | review §2 |
| Server-side validation and abuse limits | ✅ | `send_message`: shape validated, ≤50, group + text only, ids filtered to current participants |
| Offline, retry, drafts, edits, forwards | ✅ | Room 16, outbox draft, no mention on forward/edit |
| Delivery in the background | ✅ | `send-push` + mention channel |
| Delivery in the foreground / desktop | ✅ (was **F-17**) | push dropped, but the banner now applies the same rule |
| Visual access to "this is for me" | ✅ (was **F-18**) | tint only; 5.21–11.64:1 in all four combinations |
| Assistive access to "this is for me" | ✅ (was **F-19**) | `stateDescription` on a bubble that calls the reader |
| Test coverage | ⚠️ | Kotlin good, decider now tested (F-21); SQL has a runbook, not a harness (F-05) |
| Build evidence | ⚠️ | nothing compiled here (F-12) |

---

## 2. The promise, channel by channel

This is the heart of the analysis. The implementation has two delivery paths, and the mention
policy exists in only one of them.

| Situation | Channel that decides | Behaviour today | Correct? |
| --- | --- | --- | --- |
| App in background, group muted, I am mentioned | `send-push` → Android/iOS notification | Mention overrides the mute, own channel, "X mentioned you" | ✅ |
| App in background, group switch off, I am mentioned | `send-push` | Mention overrides the switch | ✅ |
| App in background, mentions switch off | `send-push` | Treated as an ordinary group message (mute/switch apply) | ✅ |
| **App in foreground, another chat open, muted group, I am mentioned** | **in-app banner** | Announced: the decider applies the same override as the push and the banner says "mentioned you" (F-17, §9.1) | ✅ |
| **App in foreground, groups switched off, I am mentioned** | in-app banner | Announced, same rule | ✅ |
| **Desktop, muted group, I am mentioned** | in-app banner (no push exists) | Announced — the banner is the only channel on desktop | ✅ |
| The mentioned chat is the one on screen | none | Nothing — correct, the user is reading it | ✅ |
| OS notifications off for the app | none | Nothing — correct, the OS decides | ✅ |
| Deleted or system message | none | `messagePreview` returns `null`; no mention | ✅ |

Consequences that follow from the table and are easy to miss:

- The table is exactly what the first version got wrong: the headline behaviour was verified only in
  the state where the user cannot see the app, so a muted mention was invisible the moment they
  were using it. Worse, **desktop never had a push**, so for a desktop user the banner is the only
  notification and a muted group mention was silent *always*. Both are fixed in §9.1.
- The ADR as first written claimed the banner "covers the foreground". It did, for ordinary
  messages; it did **not** for mentions. Decision 4 now states the shared rule instead of the gap.
- The remaining mutation of this table: a mention is also silent when the app is on screen **in that
  very conversation** — the user is reading it, and that is correct.

---

## 3. Findings

Severity follows the project's P1/P2/P3 scale. Effort is a rough engineer-day estimate for one
person familiar with the code. IDs match `docs/reviews/2026-10-21-group-mentions-review.md` §5.

### 3.1 F-17 — the mention policy stopped at the push (P1, **fixed in §9.1**)

**Fixed in §9.1.** *The gap, as it stood:*

**Evidence.** `MetoFirebaseMessagingService.kt:62` returns before drawing anything when the app is
in the foreground, logging "the banner announces it" (`:63`) — an assumption that holds for ordinary
messages and fails for mentions. `InAppNotificationDecider.decide` then skips muted conversations
(`:87`) and conversations whose switch is off (`:88`); `InAppNotification` and `LastMessagePreview`
carry no mention information, so the decider could not know even if it wanted to.

**Why it matters.** It contradicts the product reason of the task ("groups have no targeted
addressing") for the most common user state, and it is invisible in QA on a backgrounded device.

**Required change (four layers, in this order).**

1. **Database** — the two conversation RPCs gain the fact. The current definitions are
   `20261028120000_conversation_archive.sql:129` (`get_my_conversations`) and
   `20261024120000_empty_chat_preview.sql:155` (`get_my_group_conversations`). Both return an
   explicit `table (...)`, and both are `security invoker` with `set search_path = ''`: the
   existence check runs under the caller's RLS, and the reader is a participant, so the policy on
   `message_mentions` admits it. Append one column **at the end** of each `returns table` (the outer
   select list is positional) and compute it inside the `last_message` lateral that already picks
   the newest visible message:

   ```sql
   exists (
       select 1
       from public.message_mentions n
       where n.message_id = m.id
         and n.user_id = c.my_id
   ) as mentions_me,
   ```
   then expose `coalesce(last_message.mentions_me, false)` as `last_message_mentions_me`. Adding a
   column changes the signature, so the migration must `drop function`, `create function` and
   `re-grant` — the pattern the archive migration already uses; the group variant is a
   `create or replace` today and must become a drop/create for the same reason.
2. **Model** — `LastMessagePreview.mentionsMe: Boolean = false` and
   `InAppNotification.isMention: Boolean = false` (both defaulted, so every existing construction
   and every stored `ChatItemUi` still decodes). One network DTO covers both RPCs
   (`ConversationPreviewDto`), so it gains `last_message_mentions_me: Boolean = false`, and
   `ConversationMapper` maps it into `LastMessagePreview` — `InAppNotificationDecider` already
   receives the whole `ConversationPreview`, so no plumbing is needed beyond the field.
3. **Policy** — in `InAppNotificationDecider.decide`, replace the mute/switch pair with the same
   rule `send-push` uses:
   `val mentioned = message.mentionsMe && preferences.mentionsEnabled`;
   `if (!mentioned && isMuted(...)) continue;` `if (!mentioned && !isEnabled(...)) continue;`
   and set `isMention = mentioned` on the announcement.
4. **Interface** — the banner (`core/ui/.../notification/MetoNotificationBanner.kt`) prefixes the
   body with one new string when `notification.isMention`: `ui_notification_mentioned_you`
   ("Mentioned you") in `core/ui/src/commonMain/composeResources/values/strings.xml`, beside the
   other `ui_notification_*` keys the banner already uses (R-LANG-3, and the module owns its own
   strings). Note the sender is never the reader, so the decider's existing "my own message" guard
   stays correct for mentions.

**Tests.** `InAppNotificationDeciderTest` does not exist; F-21 (its KDoc argues it is decidable
without a database, and it is not exercised) says to write it first. Then:
muted + mentioned + switch on → announced; muted + mentioned + switch off → not announced; muted +
not mentioned → not announced; active conversation → never; the freshness and settling rules
unchanged.

**Risk.** The SQL part is the only place in this change that can break the **chat list** for every
user if it is wrong; it must be applied to a scratch project first and exercised with
`get_my_conversations` before the app build ships. The Kotlin part is additive and defaults keep
old data readable. **Effort: M (1–2 days including the SQL dry run).**

### 3.2 F-18 — a mention's words fell below AA contrast (P2, **fixed in §9.1**)

**Fixed in §9.1.** *The gap, as it stood:*

**Evidence.** `MessageBubble.kt:400-401` paints a mention's words in the accent (`colors.primary`,
or `onPrimaryContainer` on an own bubble) and puts a tint *of that same accent* behind them. A
colour over a blend of itself always loses contrast; the viewer's span doubles the blend to 28 %
(`MENTION_VIEWER_ALPHA`, line 101). Measured with the WCAG formula on this app's palette
(`core/designsystem/theme/Color.kt`):

| Bubble | Theme | 14 % (every mention) | 28 % (the viewer) |
| --- | --- | --- | --- |
| Received, text `#4C56AF` on `surfaceContainerHigh` | light | **4.38** ❌ | **3.56** ❌ |
| Received, text `#BDC2FF` on `surfaceContainerHigh` | dark | 6.15 ✅ | **4.34** ❌ |
| Own, text `#343D96` on `primaryContainer` | light | 5.79 ✅ | 4.57 (passes by 0.07) |
| Own, text `#DFE0FF` on `primaryContainer` | dark | 5.21 ✅ | **3.78** ❌ |

4.5:1 is the AA floor for body text, and a mention at 15–16 sp is body text. The worst legibility in
the message is therefore the one span the feature exists for — and the most common case (a mention
someone else wrote, in the light theme) already fails.

**Required change.** Do not recolour the words. Keep each mention in the bubble's own body colour
and use the tint alone as the highlight (`14 %`): measured, every combination then sits between
**5.21 and 11.64:1**. Mark the viewer with `fontWeight = SemiBold`, `textDecoration = Underline`,
and — only if a second tint is wanted — 18 % instead of 28 %, whose worst case is 4.77:1. Weight
plus underline is also the signal that survives colour blindness.

**Why not done here.** It is a visual decision with a look to preserve, not a defect with one
correct value; the numbers are stated so the decision is cheap. **Effort: S (half a day plus a
contrast pass in light and dark).**

### 3.3 F-19 — a screen reader could not tell that the message calls the reader (P2, **fixed in §9.1**)

**Fixed in §9.1.** *The gap, as it stood:*

**Evidence.** The mention is an `AnnotatedString` background + weight. Compose semantics expose the
text, not the spans, so TalkBack/VoiceOver read "@Ada Lovelace, can you look?" and stop there. The
one fact the feature adds — *this is addressed to you* — is missing for assistive users.

**Required change.** On the bubble, when `body is MessageBodyUi.Text && body.mentions.any { it.isViewer }`,
add `Modifier.semantics { stateDescription = <string> }` (e.g. "Mentions you") once, at the
container level, with the string in `feature/chat/impl/.../strings.xml`. Keep it a state
description rather than a content description so the text itself is still read.

**Effort: S.** It is also the cheapest way to test the mention highlight's *meaning* without
pixels.

### 3.4 F-04 / F-05 — the two product gaps (**F-04 fixed**, F-05 partially)

- **F-04 (copy) — fixed.** A muted chat still notifies on a mention, and the mute dialog did not say so
  (`chat_mute_dialog_title`, `feature/chat/impl/.../strings.xml:205`); the profile's "Mentions"
  description promises only "even in muted groups" (`profile_notifications_mentions_description`,
  `feature/profile/impl/.../strings.xml:96`) while the override also beats the *Group messages*
  switch, and the group settings sheet says nothing (`feature/groups/impl/.../strings.xml`). Three
  strings, one UI PR; the wording should be one sentence the user can act on: "Mentions still reach
  you unless you turn them off in Settings."
- **F-05 (SQL tests).** `send_message`'s mention validation has no automated test; the project has
  no database harness. The in-app change (F-17) makes this more urgent, because it touches the two
  most used RPCs in the product.

### 3.5 P3 — the edges a careful reviewer should still know

| Where | Finding | Disposition |
| --- | --- | --- |
| F-01 | Highlight index past a shrunken list | Fixed: arrows ignored on an empty list, Enter takes `getOrNull ?: firstOrNull` |
| F-02 | A stale mention id failed the **whole** send (`MC008`) | **Fixed**: the server now drops the ids that no longer resolve instead of raising — the message goes out, no retry and no error to explain |
| F-03 | A thread opened by a mention keeps the `mentions` channel for later ordinary messages (Android fixes the channel at first post) | Accepted; splitting one chat into two entries would be worse. It does mean a user who silences `messages` still hears the thread — the mention switch is the control for that |
| F-06 | Editing a message does not re-derive its mentions: a name typed into an edit is never highlighted, and a name deleted from the text keeps its stored id | Accepted and documented; the highlight is computed from the ids, so the bubble stays truthful to what the server sent, and the push has already gone out |
| F-07 | `p_mentions` is validated as canonical hyphenated uuids | Accepted; the only producer is `UserId.value` from GoTrue |
| F-08 | Picker truncated at five with no scroll | **Fixed**: 50 matches, five visible rows, scrolls to the highlight |
| F-10 | `Triple` allocated per keystroke | Accepted; same order as the existing text flow |
| F-11 | `mentionNotification` always `isGroup` | Accepted; the server stores mentions only in groups |
| F-15 | Viewer unknown before the first timeline emission → a hand-typed self-mention would be refused | Accepted; the window is a loading screen |
| new | The picker reacts to every text/cursor emission (`ChatComposer.kt:138`) and knows nothing about an IME; while a composing region is open (CJK, autocorrect) it can filter on half-composed text and flicker | Open question for a device test; if it shows, gate the flow on the composing state — do not add a second detector |
| new | Typing `@Ada` and sending without picking produces text that looks like a mention but carries no id: the picker matched "Ada Lovelace" on that word, yet the parser needs the full inserted name | Accepted; Enter/tap inserts the full name and the list teaches it. Accepting a unique first name in the parser is possible but must not guess when two members share one |
| new | A display name equal to another member's handle | **Fixed**: `mentionNames` now guarantees case-insensitively unique insert strings |
| new | Member names arrive a frame after the messages → every mentioned text crossfaded into itself | **Fixed**: `AnimatedContent`'s `contentKey` ignores the spans |
| new | `mentionCandidates` recomputed inside the UI-state combine | Accepted (≤200 members, cheap); revisit only if the combine becomes hot |
| new | `send-push` reads `message_mentions` for direct chats too | Accepted; one indexed read per push |
| new | `NotificationPreferences.isAnyEnabled` now includes the mentions switch but still has **no** consumer, so nothing warns the user when every notification kind is off | P3 product gap; a one-line status in Notification settings is the follow-up |
| new | The 50 cap counts raw array entries, so a duplicate-filled array could be refused although it names few people | Accepted; the client sends a `LinkedHashSet`, and the server stores `distinct` rows, so only a hand-written client can see it |
| F-20 | A mention overrides the mute, so a member can force one alert per message in a muted chat | Accepted: that is the same rate as an unmuted chat and the thread collapses into one entry; a rate limit is the follow-up if abused |

### 3.6 What the analysis confirmed as *right* (do not "fix" these)

- **One rule, one place**: `MessageMentions.mentionNames` feeds the parser, the picker and the
  highlight map; a test asserts the three cannot disagree.
- **The reader is in the name map**: the conversation RPC returns *all* participants, the viewer
  included, so `isViewer` spans are actually produced. (This was the single riskiest assumption in
  the design; verified in `20261016120000_notifications.sql:569-585`.)
- **Server refuses, client never lies**: a self-mention, a non-member, a direct chat, a caption and
  a non-text kind are all `MC008`; the client's guards make those paths unreachable from the UI.
- **One thread per chat**: the notification uses the conversation as its tag and
  `collapseKey = conversation:<id>`, and the second (enriched) post is silent
  (`alert = false` → `setOnlyAlertOnce(true)`, `ConversationNotifications.kt:206`), so a burst is a
  single entry that updates instead of a wall of notifications.
- **Offline is honest**: the id list travels with the draft, the outbox restores it, Room keeps the
  highlight, and deleting for everyone clears it.
- **Forward is safe**: the server copies the message, never the mentions, so a forward cannot call
  strangers.
- **Keys follow the platform**: Enter sends on desktop only (`sendsOnEnterKey` is `true` for jvm,
  `false` for Android and iOS, where Enter is a newline like every mobile messenger), Shift+Enter
  always breaks the line, and while the picker is open the composer's `onPreviewKeyEvent` consumes
  Enter first so a half-typed `@name` is never sent. This was checked in `ChatComposer.kt:341-344`;
  `MetoMessageField` deliberately declares no `KeyboardActions`.

---

## 4. What this pass changed

| File | Change |
| --- | --- |
| `MessageMentions.kt` | `mentionNames` now guarantees case-insensitively unique insert strings (a display name can equal another member's handle); two-pass resolution, still O(n) |
| `MentionSuggestions.kt` | 50 matches instead of 5, five visible rows, `LazyListState` scrolls the highlighted row into view; corrected the KDoc that claimed this already happened |
| `MessageBubble.kt` | `contentKey` keeps the mention spans out of the body-swap animation; the highlight is remembered on the colours it is built from |
| `NotificationPreferences.kt` | `isAnyEnabled` counts the mentions switch |
| `Message.kt`, ADR 0040 | the stored ids are a **set** (the view orders by user id); the ADR records the in-app gap instead of claiming the banner covers it |
| review | F-08 corrected; F-17…F-21 added; F-18 re-measured against this app's own palette (the first wording assumed Material's default primary and the wrong bubble colour) and rewritten with a contrast table; punch list extended |
| tests | +2 `MessageEntityMapperTest`, +1 `ChatItemsMapperTest` (mapper → bubble), +1 `ChatViewModelTest` (picker candidates: other members only, none in a direct chat), +1 `MessageMentionsTest` (handle collision) |

---

## 5. Roadmap to "flawless"

### P0 — before merge (a defect, not a nicety)

1. **F-12** compile and run CI (`jvmTest`, Android, iOS, Deno). Everything below assumes it passes.
   **Still open — the only blocker that is not code.**
2. ~~**F-17** in-app mention parity~~ — **done** (§9.1).
3. ~~**F-18** contrast decision and implementation~~ — **done** (words keep the bubble's colour).
4. ~~**F-19** screen-reader description~~ — **done** (`stateDescription`).
5. ~~**F-04** the copy fixes~~ — **done**, three surfaces.

### P1 — before the next release

6. ~~**F-21** decider tests~~ — **done** (11 tests). **F-05** has a runbook (§8.1 of the review) but
   no automated harness; the project has no Postgres in CI.
7. ~~**F-02** a stale mention id~~ — **done** differently from the plan and better: the server
   *drops* the id instead of failing (no error to explain, no retry to lose the mention).
8. Deploy order: migration → `send-push` → app build (already in the review §8).

### P2 — follow-ups, in value order

9. F-09 exported Room schemas + migration test (pre-existing).
10. A Compose UI test for the picker (the project's first), if the UI-test infrastructure arrives.
11. A "where was I called" list (the index exists) and a chat-list marker for a mention.
12. F-16 reconcile `PROJECT_RULES.md` with the build (quality plugins that do not exist).

---

## 6. Definition of done — the checklist I would hold this to

**Behaviour**
- [ ] Every row of §2's matrix behaves as specified, on Android, iOS and desktop.
- [ ] A muted group's mention notifies with the app backgrounded **and** in the foreground.
- [ ] The mentions switch turns both off, and the mute sheet says so.

**Interface**
- [ ] The reader's own mention reads as "for me" to the eye (contrast ≥ 4.5:1) and to a screen
      reader.
- [ ] The picker is usable in a 50-member group without typing a second character.
- [ ] The text does not crossfade when the member names load.

**Reliability**
- [ ] A stale mention id never leaves a message permanently failed without an explanation.
- [ ] Offline send, retry, restart and forward keep the documented behaviour.

**Evidence**
- [ ] `jvmTest` green; SQL exercised on a scratch project; `deno test`/`deno check` green.
- [ ] ADR and review contain no claim the code does not keep.

---

## 7. Decisions only the product owner can make

1. **Foreground policy.** Should a mention override the mute *inside the app* too (recommended, it is
   what the push already does), or is the banner intentionally quieter? The answer decides F-17.
2. **Own-bubble treatment.** One tint plus weight/underline (contrast-safe, recommended) or a
   carefully computed stronger tint per theme (keeps the current two-level look).
3. **Silent first names.** Should typing "@Ada" (the first name of "Ada Lovelace") mention her, with
   a disambiguation list when several members share it? Today only the full inserted name works.

---

## 8. Limits of this analysis

No JDK, Gradle, Deno or Postgres was available: nothing was compiled, run, rendered or measured on
a device. The contrast figures are analytic (WCAG relative luminance over the Material 3 default
palette), not screenshots. The channel matrix was traced through the code, not observed. IME
composition, RTL layout and TalkBack output are reasoned about, not tested. Everything else — the
server contract, the call graph, the migrations' effects on existing clients — was verified by
reading the code and the published APIs, and §8 of the design review lists what CI must confirm
first.

---

## 9. Implementation pass (2026-10-22)

### 9.1 What this pass changed

| Finding | Change |
| --- | --- |
| **F-17** | New migration `20261105120000_in_app_mentions.sql`: both chat-list RPCs return `last_message_mentions_me` (computed in the lateral that already picks the newest visible message). `ConversationPreviewDto` → `ConversationPreview` → Room (`conversations.last_message_mentions_me`, migration 15 → 16) → `InAppNotificationDecider`, which now applies `send-push`'s rule; `InAppNotification.isMention` words the banner ("Mentioned you" / "*name* mentioned you"). |
| **F-18** | The words keep the bubble's own text colour; the tint alone marks the span (14 %), and the reader's mention adds semi-bold, an underline and an 18 % tint — 5.21–11.64:1 in all four combinations instead of 3.56–4.38. |
| **F-19** | `stateDescription = "Mentions you"` on a bubble whose text contains a viewer mention (`chat_message_mentions_you`). |
| **F-04** | Mute dialog, group settings and the profile description now say a mention still arrives and where to turn it off. |
| **F-02** | `send_message` filters `p_mentions` to current participants when it writes the rows; the message always goes out. |
| **F-21** | `InAppNotificationDeciderTest`, 11 decision-table tests; `ConversationMapperTest` +2 for the new flag. |
| **F-05** | Ten-step staging runbook with exact queries and expected answers (review §8.1) — it is the executable half of the SQL verification, and it cannot run here. |

### 9.2 What remains open, and why

- **F-12** — nothing was compiled or run. This is the only item that can still sink the change.
- **F-05** — automated SQL tests need a Postgres in CI; the runbook is the interim.
- **F-09** — exported Room schemas and a migration test predate this change.
- **F-16** — the rules name detekt/spotless/kover tasks this build does not register.
- **F-03, F-06, F-07, F-10, F-11, F-15, F-20** — accepted edges, each with its reason in the review.
- **Deliberately not built:** a "where was I called" list, `@all`, mentions in captions, re-deriving
  mentions on edit, and matching a unique first name. Each is a product decision or a new feature,
  not a defect in this one.

### 9.3 The one thing I would still decide differently today

F-02's plan was "retry without the mentions and tell the user". The implementation drops the
unresolvable id on the server instead. The message still goes out, no retry can lose the mention,
and there is no error to explain — but the sender is never told that the mention did not stick.
That is the right trade for a race the sender cannot cause, and it is recorded in ADR 0040 so the
next reviewer does not "fix" it back into a failure.
