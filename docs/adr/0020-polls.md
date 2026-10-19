<!--suppress SpellCheckingInspection -->
# ADR 0020: Polls — voting that answers at once, and a poll composer in the sheet language

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

Polls arrived with their own server contract (`create_poll`, `vote_poll`,
`supabase/migrations/20261015120100_polls.sql`) and a first-pass UI. Two things were wrong with
that pass:

- **Voting felt dead.** `OfflineFirstMessageRepository.voteOnPoll` only called the RPC and then
  pulled the change (`syncChanges`); nothing was written locally. A tap did nothing visible for
  the length of a round trip, and then the mark, the counts and the bars all jumped to their new
  state at once, without motion.
- **The composer did not belong to the app.** `CreatePollSheet` was raw Material: outlined fields
  in a plain column, a `TextButton` to add an option, a bare `Button` to send — none of the sheet
  language the profile ([ADR 0017](0017-profile-editing.md)), the group settings
  ([ADR 0018](0018-group-settings.md)) and the people sheets ([ADR 0019](0019-people-sheets.md))
  had settled.

## Decisions

### 1. A vote shows at once; the server's counts take over

The repository now writes the vote before asking the server. `MessagePoll.withVotes(optionIds)`
(`core:domain`, `PollVoting.kt`) is the poll as it will look once the user's choices are
`optionIds`: earlier choices taken back, new ones counted, every option moving by at most one —
the same thing `vote_poll` does with the user's rows. `voteOnPoll` stores that copy, calls the RPC,
and then pulls the change so the server's real counts replace the preview. If the RPC is refused, the
earlier copy is put back, **unless something newer was stored meanwhile** (a realtime change from
another voter), and the failure is reported as before. A failed pull after a successful vote is
only logged — the next sync catches up. The flow is the one every other message action uses
(star, delete for everyone): the Room row changes, the timeline flow emits, the bubble follows.

### 2. One vote at a time per poll, the latest choice wins

`ChatViewModel.votePoll` keeps `votingPollIds` (in `LocalState`, surfaced as
`ChatUiState.votingPollIds`) and a `waitingVotes` map. A choice made while the poll's earlier vote
is still on its way is not sent in parallel — two RPCs could overtake each other and leave the
server with the older choice — it waits, and only the **latest** waiting choice is sent once the
earlier one returns. A refused vote drops what waited behind it (it was built on the refused
state). Tests: `ChatViewModelTest` (`aChoiceMadeWhileTheEarlierVoteIsOnItsWay…`,
`aRefusedVoteIsReported…`), `OfflineFirstMessageRepositoryTest` (`voteShowsAtOnce…`,
`aRefusedVoteBringsTheStoredPollBack`), `PollVotingTest`.

### 3. The bubble moves, and tells when the server is slow

`PollBody` / `PollOptionRow` / `PollOptionParts` (`feature:chat`): the share bar is drawn in
`drawBehind` from an `animateFloatAsState` (slow spatial spec), and the option's outline, fill and bar
colors animate with the effects spec. Percentages and vote counts slide up or down as they change
(`PollCount`, the reaction chips' idiom), results appear with `AnimatedVisibility`, and the card
resizes with `animateContentSize` — all read in the draw / layer phases (R-MOT-4). The option with
the most votes carries a stronger bar. A press shrinks the row like a tile; a vote plays
`MetoHaptics.toggled(isOn)`.

While `isVoting` (the id is in `votingPollIds`), the chosen marks turn into a small progress ring
**after 400 ms** (`PollChoiceIndicator`): a quick confirmation keeps the mark's own pop and never
flickers a spinner; a slow network says so where the user looked. A "Withdraw vote" text action
grows in under the options while the user has a vote (the server already took an empty list as a
withdrawal; it was only reachable by re-tapping a single-choice answer).

### 4. The poll composer is a sheet like the others

`CreatePollSheet` is a glass sheet with the header (title, quieter subtitle), the form width,
`imePadding`, and captioned parts (`MetoSectionCaption`, now in the design system — the caption the
profile tab, the group sheets and the contacts sheets each had drawn for themselves):

- **Question** — `MetoTextField`, the poll icon, a growing 1–3 line field with its `n/300`
  counter, capped by `InputTransformation.maxLength`.
- **Answers** (`2/10` in the caption's pill) — one `MetoTextField` per answer, keyed by a stable id
  (`PollOptionDraft`), a remove button past the minimum, *This answer is already listed* under a
  repeated one (the field's error line, with its haptic). The keyboard's Next moves on; from the
  last answer it adds a new one and focuses it, or closes the keyboard at the limit. *Add answer*
  is a `MetoSettingTile` that goes away at ten.
- **Settings** — *Several answers* as a tile that switches (`MetoGlassToggle` in `trailing`).
- **Send poll** — `MetoPrimaryButton`, enabled by the same rule `MessageDraftValidator` applies.

The draft (`PollDraft`: `TextFieldState`s plus the mode) survives configuration changes through a
`Saver`. Once something is typed, dragging the sheet away, tapping outside or going back asks
*Discard this poll?* (R-FB-7); *Keep editing* brings the sheet back if the back gesture had
already hidden it.

### 5. A poll icon

`MetoIcons.Poll` (`ic_poll`, the Material bar-chart glyph) replaces the check-circle stand-in in
the attachment panel and marks the bubble's badge and the question field.

## Consequences

- The vote path is now `UI → ViewModel (serialized per poll) → Repository (optimistic row → RPC →
  sync, restore on refusal) → Room → timeline`. Other participants see the change when the server
  pushes it, as before, but their bubbles animate too.
- `MessageCallbacks` gains `isVotingOnPoll(messageId)`, read in the bubble like the sticker
  callbacks, so only poll rows recompose when a vote starts or ends.
- Not done, proposed for later (each needs schema or RPC work):
  - **Who voted** (the votes table already carries `user_id` and is readable by participants — a
    `get_poll_voters` RPC and a sheet of `UserTile`s).
  - **Closing a poll** (`closed_at` on `message_polls`, enforced in `vote_poll`).
  - **Anonymous polls** (a flag on `message_polls` and a voters read that respects it).
  - **Vote button** for multiple-choice polls instead of sending every toggle (a product choice;
    the current WhatsApp-style per-tap vote stays).
- The three feature-local captions (`GroupSectionCaption`, `ContactsSectionHeader`, the profile
  tab's) can move to `MetoSectionCaption` when their files are next touched.
