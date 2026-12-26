<!--suppress SpellCheckingInspection -->
# Group read receipts per member — four-perspective analysis

- **Date:** 2026-10-23
- **Decision record:** [ADR 0046](../adr/0046-group-member-read-receipts.md) (extends [ADR 0002](../adr/0002-messaging-architecture.md), decision 2)
- **Task:** *What:* group read state per member. *How:* the ADR 0002 per-member cursor and a
  "seen by X, Y" sheet. *Why:* in a group, "seen" is ambiguous.
- **Reviewed from:** Senior UI designer, Senior UX designer, Senior Compose Multiplatform developer,
  Senior Kotlin developer. The architecture decision was taken by the software architect role (ADR 0046).

## Summary of what changed

| Layer | Change |
| --- | --- |
| Database | No new table, column, index, or channel. `get_my_group_conversations` adds `last_read_at` and `joined_at` to each participant (`20261107120000_group_member_read_receipts.sql`). |
| Core model / DTO / mapper | `ConversationParticipant` gains `lastReadAt` and `joinedAt`, both optional. |
| Chat mapping | Each of the signed-in user's stored messages gets `groupReceipt`: members who have read it, and members who have not and were present when it was sent. The tick is "Seen" when every present member has read it. |
| Chat UI | "Seen by …" line under the last message of a run that someone has read. A tap opens `SeenBySheet` with **Seen** and **Not seen yet** sections. |
| Tests | Mapper tests for the split, ordering, join-time rule, status rule, direct chats, deleted messages; mapper test for cursor mapping. |

Not compiled or run in the authoring environment (see §6).

---

## 1. Senior UI designer

**Hierarchy.** The line sits under the last outgoing bubble of a run, right-aligned, in `labelSmall`
with `onSurfaceVariant`. It is the quietest text in the bubble column, which is where receipts belong:
the message stays the focus, and the line is there when a sender looks for it. Timestamps and the
tick remain the primary status signals.

**Density.** A busy group could show a line under every outgoing message. The line is only drawn
under the last message of a run (same sender, within five minutes), and only when at least one member
has read it. Older messages in a run do not repeat it.

**Touch target.** The text is small, but the tap area is at least 48 dp (`minimumInteractiveComponentSize`).
This keeps the visual weight low without making the target hard to hit.

**Sheet.** It reuses the glass sheet and person tiles from the people sheets (ADR 0019), so it
reads as part of the same family. The header says *Seen by* with a count ("2 of 4 members have read this
message"), and the two sections are captioned with the app's section caption. Sections with nobody in
them are left out, so the sheet never shows an empty heading.

**Open items.**
- Stacked avatars in the line would scan faster in large groups. Not done: the line is text only,
  which keeps it one line on narrow phones.
- The sheet has a design preview only for the line. A preview for the sheet's content would need a
  sheet host and is not yet added (see §3).

## 2. Senior UX designer

**Questions the user asks, and where the answer is.**
1. *Did they see it?* → The tick (Seen / Sent) and, in groups, the "Seen by" line.
2. *Who has not seen it yet?* → The sheet's "Not seen yet" section.
3. *Since when?* → Not answered. The cursor does not record when each member read a given message,
   so the sheet shows who, not when. This is deliberate and recorded in ADR 0046.

**The tick means something different now, in groups.** Before, "Seen" required every other member to
have a cursor, so a member who had never opened the chat kept every message at "Sent". Now "Seen"
means every member who was in the group when the message was sent has read it. A member added later is
not counted for older messages. This is the expected meaning, but it is a visible change, so it is
called out in the ADR and should be mentioned in the release note.

**Flow.** Tap the line → the sheet opens over the chat → dismiss by swipe, scrim, or back. There is
nothing to confirm and nothing destructive, so no extra step is needed.

**Accessibility.** The line is a button with its own label ("See who has seen this message"), and its
text is "Seen by …", so a screen reader announces both who has seen the message and what the control
does. The sheet's list items are the same person tiles used elsewhere, with names read as text.

**Edge cases.**
- *Member leaves:* they disappear from the lists. Their earlier reads no longer count, so a message can
  move from "Sent" to "Seen" when the last unread member leaves. This matches who is actually in the group.
- *Offline:* the line reflects the last cached group list. It updates when the next read signal or refresh
  arrives. No new state is shown while offline, which is consistent with the rest of the chat.
- *One other member:* the line reads "Seen by Ada" and the sheet has one name. No special case is needed.

**Open question for product.** Read receipts cannot be turned off in the app today. Group members
may expect a way to hide their read state. The change makes receipts more visible inside groups, so
this should be decided before wide release (see §7).

## 3. Senior Compose Multiplatform developer

**State.** The sheet's open message is screen state, kept with `rememberSaveable` so rotation keeps it
open. The receipt shown in the sheet is looked up from the current list each time, so the sheet follows
the message and closes if the message is gone. Nothing is stored in the ViewModel for a purely visual
concern (ADR 0046 §5).

**Stability and recomposition.** `GroupReceiptUi` and `GroupReaderUi` are `@Immutable` with
`ImmutableList` fields, consistent with the other chat models (R-PERF-4). `MessageItemUi` only
differs for own messages whose receipts changed, so the other bubbles compare equal and skip. Each
`MessageCallbacks` addition is a stable function type. The `seenByState` is part of the callbacks
`remember` key, which is stable since it is a `MutableState`.

**Lists.** `SeenBySheet` uses `LazyColumn` with keys (`seen:<userId>`, `notSeen:<userId>`) and content
types, as the group members sheet does. Captions are `item`s with their own content type.

**Animation.** The line uses the same `MutableTransitionState` and `AnimatedVisibility` pattern as the
failure note and the reactions row, so it appears and disappears with the motion scheme and does not
replay on scroll (R-MOT).

**Resources.** All strings are in `composeResources` (R-LANG-3). `SeenBySheet` resolves its strings before
the lazy list, because the list builder is not composable.

**Previews.** Light and dark previews are added for `SeenByLine`. **Gap:** there is no preview for
`SeenBySheet`, because the sheet needs a modal host. A UI test with `runComposeUiTest` is also not
yet added for the line and the sheet. Both are required by the PR checklist and are listed in §6.

**Platforms.** Everything is in `commonMain`. Nothing platform-specific was added, so iOS and Desktop
should build with the same code, as long as the shared checks pass.

## 4. Senior Kotlin developer

**Serialization compatibility.**
- `ConversationParticipant` gets two optional fields with `null` defaults. Room stores participants
  as JSON, and its decoder ignores unknown keys, so existing cache entries still read (`null` for the
  new fields). No Room migration is needed.
- The server adds `last_read_at` and `joined_at` to the participant JSON. The app's `SupabaseJson`
  already uses `ignoreUnknownKeys = true`, so an older app ignores the new keys.
- The DTO defaults mean an older server that omits the keys decodes to `null`. A `null` join time is
  treated as "present since before the message" (`wasMemberAt`), which is the old behaviour.

**Pure logic.** The receipt is computed by two small functions, `hasReadThrough` and `wasMemberAt`,
and one partition. Each is a single expression with a name that says what it means, which keeps the
rule readable and easy to test. There is no `!!`. Instant comparisons use `Comparable`, and
`compareByDescending` accepts a nullable selector, so no unsafe unwrapping is needed.

**Complexity.** For each stored own message, the receipt scans the other members once:
O(messages × members). With at most 100 members (`MC015`) and a page of messages, this is well within
budget, and it runs on the existing mapping dispatcher with the rest of `buildChatItems`.

**Flows.** `groupMembers` is a `StateFlow` built like `groupSenderNames` (`WhileSubscribed`, same
timeout). It is the fifth input to the `combine` that builds `MessagesState`. `distinctUntilChanged`
stops the mapper from running when the list is unchanged.

**Tests added.**
- `groupReceiptSplitsMembersByTheirOwnReadCursor` — the split, and the viewer is excluded.
- `groupReceiptPutsTheMostRecentReaderFirst` — ordering.
- `groupReceiptIsOnlyForOwnStoredMessagesInAGroup` and `directChatHasNoGroupReceipt` — scope.
- `deletedMessageHasNoGroupReceipt` — deleted messages have no receipt.
- `groupMemberAddedAfterTheMessageIsNotWaitingForIt` — join-time rule.
- `groupMessageIsSeenOnlyWhenEveryMemberWhoWasThereHasRead` and
  `groupStatusFollowsEveryMemberNotTheEarliestCursorOfTheGroup` — status rule.
- `groupParticipantsCarryTheirOwnReadCursor` (`ConversationMapperTest`) — cursor mapping.

## 5. Software architecture check (ADR 0046)

- **No new storage or realtime path.** The cursor and the broadcast that announces it already exist.
- **Security.** `get_my_group_conversations` is `security invoker`, so RLS on `conversation_participants`
  still applies. The function's grants are kept by `create or replace`. A member sees only the groups
  they are in, and the cursor they see is the one `peer_last_read_at` already reveals in aggregate.
- **Rules.** Supabase is used only in `core:network` / `core:data`, the migration is English, and no
  RLS policy changes. The migration is additive.
- **Alternatives rejected.** A per-message reads table (growth), a separate receipts RPC (extra round
  trip), and per-message read times (not stored by the cursor model). See ADR 0046.

## 6. Verification status and merge checklist

**Done in the authoring environment:** source written and reviewed by reading; test expectations derived
from the mapper's rules; XML and migration structure checked; the migration body compared line by line
against the function it replaces (`diff`).

**Not done, because the environment has no JDK and no Maven or Supabase access:** Gradle build, unit
tests, Compose compilation, and applying the migration to a database. These must be run before merge:

1. `supabase db push` (applies `20261107120000_group_member_read_receipts.sql`); then call
   `get_my_group_conversations` for a group and check each participant has `last_read_at` and `joined_at`.
2. `./gradlew :feature:chat:impl:allTests :core:data:allTests :core:network:allTests :core:model:allTests`.
3. `./gradlew spotlessCheck detekt` and the Compose compiler stability report (no new unstable UI class).
4. `./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS` and the iOS framework link.
5. Manual check with three accounts in one group: A sends; B reads → line shows B; C has not read →
   "Not seen yet" lists C; C joins after A's message → C is not listed for that message; tick becomes
   Seen once B and C have read; light and dark theme.
6. Add `runComposeUiTest` cases for `SeenByLine` (text, click opens sheet) before merge (PR checklist).

## 7. Open questions

- **Privacy.** Should members be able to hide their read state from the group? If yes, that needs a
  setting, an RPC change that filters the cursor, and a note in the privacy policy. It is not part of this change.
- **Leavers.** Leavers are dropped from the lists. Should a message's "Seen by" keep a former member's
  name? Current answer: no, to match the group's present membership.
- **Times.** Should the sheet show when each member last read? The cursor can give a *last read* time
  per member, which is different from the time they read a given message. Needs a product decision.
