<!--suppress SpellCheckingInspection -->
# Analysis — Honest Offline UI for Message Actions (ADR 0005 §6): What Keeps It From Being Flawless

- **Analyzed:** branch `arena/542612e3-metochat`, working tree on top of `871182a7`
- **Date:** 2026-10-22
- **Analyst lens:** product promise → action-by-connectivity truth matrix → state transitions →
  interface & accessibility → tests → roadmap to "flawless". The implementation review
  (`2026-10-22-offline-message-actions-review.md`) asks *"is this built according to the rules?"*;
  this analysis asks *"is the offline honesty promise kept everywhere it is made, and what is
  missing before we can call it flawless?"*

---

## 1. Executive Verdict

The core task — replacing the surprise `MessageError.Network` failure on **Edit** (`15m` window) and
**Delete for everyone** (`48h` window) with an honest offline UI (`R-OFF-10`, `R-COMP-20`,
`R-COMP-28`, `R-COMP-29`) and updating [ADR 0005 §6](../adr/0005-message-actions.md) — is complete
and architecturally sound.

When we examine the feature through a strict systems-analyst lens across every surface, font scale,
assistive technology, and state transition, **eight specific items (`F-05` through `F-12`)** separate
"task complete" from **flawless**:

- **5 P2/P3 interface, state-sync, and test gaps (`F-06`, `F-07`, `F-08`, `F-09`, `F-11`) were found
  and fixed in this analysis pass** (`ReplyQuote` 200% font-scale wrapping, `ComposerButton`
  screen-reader offline description, reactive tombstone updates for open `MessageActionsSheet` /
  `MessageDeletionDialog`, automatic time-window re-evaluation on reconnect when the 15m/48h window
  expires while offline, and direct UI component state tests in `OfflineMessageActionsUiStateTest`).
- **2 adjacent product/architecture items (`F-05`, `F-10`)** outside the time-windowed Edit /
  Delete-for-everyone scope are documented below with concrete architectural options.

| Dimension | State | Evidence |
| --- | --- | --- |
| Core task coverage (Edit + Delete for everyone + ADR 0005 §6) | ✅ Complete | `MessageActionsSheet`, `ChatComposer`, `MessageDeletionDialog`, `ChatViewModel`, `MediaViewerViewModel` |
| Mid-edit disconnect data preservation | ✅ Complete | `TextFieldState` untouched, Save + Desktop `Enter` disabled, mode header explains why |
| Muscle-memory mis-tap protection in `MessageDeletionDialog` | ✅ Complete (`F-01`) | *"Delete for everyone"* stays in the top slot disabled (`enabled = false`) |
| 360 dp & 200% font-scale survival (`R-COMP-30`, `R-COMP-31`) | ✅ Fixed in this pass (`F-08`) | `ReplyQuote` allows `maxLines = 2` when `title != null` |
| Screen-reader parity on disabled Save button (`R-COMP-27`, `R-COMP-28`) | ✅ Fixed in this pass (`F-09`) | `ComposerButton` announces `chat_composer_editing_offline` when `isOfflineEdit` |
| Remote tombstone sync while sheet/dialog is open | ✅ Fixed in this pass (`F-06`) | `messageActionsOf` / `messageDeletionOf` drop `canEdit` / `canDeleteForEveryone` when `live.isDeleted` |
| Time-window expiry while waiting offline (`15m` / `48h`) | ✅ Fixed in this pass (`F-07`) | `messageActionsOf` / `messageDeletionOf` / `deletionOf` re-evaluate `MessageActionPolicy` on reconnect |
| Component UI state & resource resolution tests | ✅ Fixed in this pass (`F-11`) | `OfflineMessageActionsUiStateTest` verifies sheet, dialog, and composer offline state resolution |
| Adjacent *"Delete for me"* offline behavior (`F-05`) | ℹ️ Out-of-scope follow-up | `deleteMessagesForMe` is online-only under `R-OFF-10` (§3.1) |
| Other single-tap online-only actions (`React`, `Star`, text `Forward`) | ℹ️ Out-of-scope follow-up (`F-10`) | Fail fast with `MessageError.Network` per `R-OFF-10` (§2) |
| Build & CI execution | ⚠️ Pending CI (`F-12`) | No JDK/Gradle in sandbox |

---

## 2. The Promise, Action by Action (Truth Matrix)

To evaluate whether the offline UI is truly honest, every action reachable from a message must be
compared against what `OfflineFirstMessageRepository` actually does when `network.isOnline.value == false`:

| Surface & Action | Repository / Execution Path | Works Offline? | UI State When `isOffline == true` | Honest? |
| --- | --- | --- | --- | --- |
| **Send new message / Reply** (`ChatComposer`, `MediaReplyBar`) | `sendMessage` → `outbox` (`R-OFF-5`) | ✅ Yes | Enabled; queued in `outbox` | ✅ Yes |
| **Copy** (`MessageActionsSheet`, `MessageSelectionTopBar`) | On-device clipboard | ✅ Yes | Enabled | ✅ Yes |
| **Open in full screen** (`MessageActionsSheet`) | Local navigation (`MediaViewerRoute`) | ✅ Yes | Enabled | ✅ Yes |
| **Discard failed outgoing message** (`MessageActionsSheet`, bubble Delete) | `discardMessage` → `outbox.remove` | ✅ Yes | Enabled | ✅ Yes |
| **Retry failed outgoing message** (bubble Retry) | `retryMessage` → `outbox` | ✅ Yes | Enabled; waits for connection | ✅ Yes |
| **Edit message** (`MessageActionsSheet`) | `editMessage` RPC (15m window, `R-OFF-10`) | ❌ Online-only | **Disabled** (`0.38f` alpha) + *"Editing needs a connection."* | ✅ Yes |
| **Save in-progress edit** (`ChatComposer`) | `editMessage` RPC (15m window, `R-OFF-10`) | ❌ Online-only | **Disabled** (`ComposerIcon.Save` + Desktop `Enter`) + *"Edit message · Needs a connection"* | ✅ Yes |
| **Delete for everyone** (`MessageDeletionDialog` in Chat & Media Viewer) | `deleteMessageForEveryone` RPC (48h window, `R-OFF-10`) | ❌ Online-only | **Disabled** in top slot + *"Deleting for everyone needs a connection."* | ✅ Yes |
| **Delete for me (stored message)** (`MessageDeletionDialog`, `SelectedMessagesDeletionDialog`) | `deleteMessagesForMe` RPC (`R-OFF-10`) | ❌ Online-only today | **Enabled** → fails with `MessageError.Network` on tap | ❌ **Gap (`F-05`)** |
| **Quick Reaction / Star** (`MessageActionsSheet`, double-tap, selection bar) | `setReaction` / `setStarred` RPC (`R-OFF-10`) | ❌ Online-only | Enabled → fails with `MessageError.Network` on tap | ⚠️ **See `F-10`** |
| **Forward (media/file vs. text/poll/location)** (`ForwardMessageRoute`) | Media: `outbox` (`R-OFF-5`); Text: `forward_message` RPC (`R-OFF-10`) | Media: ✅ Yes; Text: ❌ No | Picker opens for both; text forward fails on tap in picker | ⚠️ **Documented in ADR 0005 §8** |

---

## 3. Detailed Findings: What It Takes to Make It Flawless

### 3.1 `F-05` — The *"Delete for me"* Contradiction Inside `MessageDeletionDialog` (P1/P2 Follow-Up)

**Evidence.**
In `ChatDialogs.kt` (`MessageDeletionDialog`), when the user is offline and taps *Delete* on their own
message within the 48-hour window:
- The dialog body reads:
  *"Delete for everyone removes it on both phones. Delete for me only removes it here.*
  *Deleting for everyone needs a connection."*
- *"Delete for everyone"* is disabled (`enabled = false`).
- *"Delete for me"* remains **enabled** (`enabled = true`).

However, in `OfflineFirstMessageRepository.kt:302-307`:
```kotlin
override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> =
    runAction("Deleting messages for me") {
        val ids = messageIds.map { it.value }
        for (chunk in ids.chunked(MAX_IDS_PER_DELETE)) remote.deleteMessagesForMe(chunk)
        transactions.write { for (chunk in ids.chunked(MAX_IDS_PER_STATEMENT)) messages.delete(chunk) }
    }
```
Because `runAction` checks `if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)`,
tapping the enabled *"Delete for me"* button while offline **still fails immediately with
`MessageError.Network`**!

**Why it matters.**
The dialog copy and button states implicitly tell the user: *"You can't delete for everyone while
offline, so use 'Delete for me' instead"* — and then *"Delete for me"* fails with the exact same
network error. Furthermore, `chat_delete_message_body` says *"The message is removed from this
device only"*, whereas `delete_messages_for_me` actually writes to `public.message_hidden` on the
server (`ADR 0005 §3`) so that the message stays hidden across page refreshes and across all of the
user's devices.

**How to make it flawless (two options for the product/architecture backlog):**
1. **Option 1 — True offline-first *"Delete for me"* via `pending_hidden_messages` (Recommended, Effort: M):**
   Unlike `edit_message` (15m window, shared row) and `delete_message_for_everyone` (48h window,
   shared revocation), `delete_messages_for_me` has **no time window**, touches **only the caller's
   own view** (`public.message_hidden`), and is **100% idempotent** (`insert ... on conflict do
   nothing`). It is structurally identical to `pending_reads` ([ADR 0004 §4](../adr/0004-offline-first-pagination.md)):
   - Delete the rows from Room immediately inside a local transaction,
   - Record `(user_id, message_id)` in a tiny `pending_hidden_messages` table when offline,
   - Flush `pending_hidden_messages` to `delete_messages_for_me` when connectivity returns (before
     `get_messages` refreshes the page).
   Then *"Delete for me"* genuinely works offline, and `MessageDeletionDialog`'s contrast between
   online-only *"Delete for everyone"* and always-available *"Delete for me"* becomes 100% truthful.
2. **Option 2 — Disable *"Delete"** for stored messages while offline (Effort: S):**
   If `R-OFF-10` is kept strictly for `delete_messages_for_me`, then in `MessageActionsSheet`
   (when `actions.messageId != null`), `SelectedMessagesDeletionDialog` (when any selected item is a
   stored message), and `MediaOptionsMenu`, *Delete* itself should be disabled while `isOffline` is
   `true` with *"Deleting needs a connection."* (leaving *Delete* enabled offline only for failed
   outgoing messages that call `discardMessage`).

---

### 3.2 `F-06` — Stale Overlay State When a Target Message Turns Into a Tombstone Remotely (P2, **Fixed in This Pass**)

**Evidence.**
Previously, `ChatViewModel` copied `local.messageActions` and `local.messageDeletion` directly into
`ChatUiState`. If a user opened `MessageActionsSheet` or `MessageDeletionDialog` while offline, and
upon reconnection `syncChanges` updated that message into a tombstone (`MessageContent.Deleted`, e.g.
deleted from the user's other device), the open sheet still offered `canEdit = true` / `copyText` /
`reactions`, and the open dialog still offered `canDeleteForEveryone = true`.

**Fix applied (`ChatViewModel.kt:619-646`, `ChatViewModelTest`).**
Added `messageActionsOf(local.messageActions)` and `messageDeletionOf(local.messageDeletion)`
(mirroring `composerModeOf`): when the live message in `timeline` is `isDeleted`, `canEdit`,
`canForward`, `copyText`, `canOpenInViewer`, `reactions`, and `canDeleteForEveryone` automatically
collapse to `false`/`null`/empty without requiring the user to close and reopen the sheet or dialog.

---

### 3.3 `F-07` — Live Time-Window Expiry While Waiting Offline (P3, **Fixed in This Pass**)

**Evidence.**
`MessageActionPolicy.canEdit` (15 minutes) and `MessageActionPolicy.canDeleteForEveryone` (48 hours)
were previously evaluated against `clock.now()` only when `openMessageActions`, `startEdit`, or
`requestMessageDeletion` first ran. If a user opened `MessageActionsSheet` or `MessageDeletionDialog`
at `14m 45s` (or `47h 59m`), lost connection, and reconnected after the window expired, the UI
re-enabled *Edit* or *Delete for everyone* until the user tapped it and the server returned `MC010`
(`MessageError.ActionNotAllowed`).

**Fix applied (`ChatViewModel.kt`, `MediaViewerViewModel.kt`, `ChatViewModelTest`, `MediaViewerViewModelTest`).**
`messageActionsOf` and `messageDeletionOf` in `ChatViewModel` (and `deletionOf` in
`MediaViewerViewModel`) now re-evaluate `MessageActionPolicy.canEdit(live, latest.viewerId, clock.now())`
and `MessageActionPolicy.canDeleteForEveryone(live, latest.viewerId, clock.now())` whenever state
recomputes (including when `isOnline` flips back to `true` on reconnect). If the 15-minute or 48-hour
window expired while offline, the open sheet or dialog drops the expired capability immediately upon
reconnection instead of re-enabling an expired button.

---

### 3.4 `F-08` — `ReplyQuote` Title Truncation at 200% Font Scale / 360 dp With Thumbnail (P2, **Fixed in This Pass**)

**Evidence.**
`COMPONENT_RULES.md` `R-COMP-30` (360 dp minimum width) and `R-COMP-31` (200% font scale survival)
require that labels wrap rather than clipping key information. In `ReplyQuote.kt:85`, the header
`Text` had `maxLines = 1, overflow = TextOverflow.Ellipsis`. On a 360 dp screen when editing a media
caption (which renders a 48 dp thumbnail on the right of `ReplyQuote` plus the 48 dp cancel button),
only ~196 dp of horizontal space remains; at large font scales, *"Edit message · Needs a connection"*
truncated to *"Edit message · Needs a…"* — clipping the offline reason itself.

**Fix applied (`ReplyQuote.kt:91`).**
Changed `maxLines = if (title != null) 2 else 1` so custom mode titles in `ComposerModeRow` wrap
onto a second line instead of clipping, while sender names in message bubbles stay single-line.

---

### 3.5 `F-09` — Screen-Reader Silence on the Disabled Save Button in `ChatComposer` (P2, **Fixed in This Pass**)

**Evidence.**
When a sighted user is in `ComposerModeUi.Editing` and connectivity drops, they see both the disabled
Save button and the header *"Edit message · Needs a connection"*. A TalkBack or VoiceOver user
moving focus from the text field to the Save button heard only `"Save, Button, Disabled"`
(`chat_action_save_edit`), with no indication of *why* a non-empty edit could not be saved (`R-COMP-27`,
`R-COMP-28`).

**Fix applied (`ChatComposer.kt:336, 369`).**
`ComposerButton` now receives `isOfflineEdit = editing != null && isOffline` and switches its
`contentDescription` to `Res.string.chat_composer_editing_offline` (*"Edit message · Needs a
connection"*) while disabled due to being offline.

---

### 3.6 `F-10` — Other Online-Only Actions in `MessageActionsSheet` (`React`, `Star`, Text `Forward`) (P2/P3 Product Decision)

**Evidence.**
Per `R-OFF-10`, `setReaction`, `setStarred`, and server-copied `forwardMessage` are also online-only
in `OfflineFirstMessageRepository`. Today, quick reactions and *Star / Unstar* in
`MessageActionsSheet` remain enabled while offline and fail with `MessageError.Network` when tapped.

**Analyst assessment.**
- Unlike *Edit* (which traps the user in a multi-step typing flow) and *Delete for everyone* (which
  is a time-windowed privacy revocation inside a confirmation dialog), reactions and starring are
  single-tap, non-destructive, idempotent toggles without time windows.
- **To make the sheet 100% uniform while offline (Product decision):**
  1. Either dim the quick-reaction bar (`0.38f` alpha, disabled) and pass `enabled = !isOffline` +
     supporting reason text to *Star / Unstar* and non-media *Forward* in `MessageActionsSheet`, **or**
  2. Queue `setReaction` and `setStarred` as last-write-wins per-message state (like `pending_reads`),
     since neither has a time window.

---

### 3.7 `F-11` — UI Component State & Resource Resolution Tests (P3, **Fixed in This Pass**)

**Evidence.**
Previously, `ChatViewModelTest` and `MediaViewerViewModelTest` verified the MVI state and effects
(`isOffline`, `canEdit`, `canDeleteForEveryone`, `MessageError.Network` guards, and recovery when
back online), while the UI components (`MessageActionsSheet`, `ChatDialogs`, `ChatComposer`) had
inline conditional logic for enabled states and string resource selection.

**Fix applied (`MessageActionsSheet.kt`, `ChatDialogs.kt`, `ChatComposer.kt`, `OfflineMessageActionsUiStateTest.kt`).**
Following the repository's `commonTest` pattern (`ComposerFloatingActionTest`,
`ChatHeaderPresenceStateTest`), extracted pure `internal` state resolvers
(`resolveEditActionRowState`, `resolveMessageDeletionDialogPlan`, `canSendFromComposer`,
`composerEditTitleRes`, and `composerSaveDescriptionRes`) and added
`OfflineMessageActionsUiStateTest` verifying disabled states, button slot preservation, and string
resource selection across online and offline states.

---

## 4. Prioritized Checklist to 100% "Flawless"

### Closed in this branch
- [x] **Core R1–R4:** Honest offline UI for *Edit* (`MessageActionsSheet` + `ChatComposer`) and
      *Delete for everyone* (`MessageDeletionDialog` in Chat & Media Viewer) + ADR 0005 §6 update.
- [x] **`F-01` (P1):** Keep *"Delete for everyone"* in the primary top button slot disabled when
      offline so muscle-memory taps never trigger *"Delete for me"* by mistake.
- [x] **`F-02` (P2):** Protect in-progress edits in `ChatComposer` when connectivity drops (disable
      Save + Desktop `Enter`, keep `TextFieldState` text and cursor intact, show offline header).
- [x] **`F-03` (P2):** Wire `ObserveConnectivityUseCase` into `MediaViewerUseCases` /
      `MediaViewerViewModel` so `MessageDeletionDialog` in the media viewer is equally honest offline.
- [x] **`F-04` (P3):** Align `ChatViewModel.isOnline` with `SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)`.
- [x] **`F-06` (P2):** Reactively drop `canEdit` and `canDeleteForEveryone` if the target message
      turns into a tombstone (`MessageContent.Deleted`) while the sheet or dialog is open.
- [x] **`F-07` (P3):** Re-evaluate `canEdit` / `canDeleteForEveryone` on reconnect (`messageActionsOf`,
      `messageDeletionOf`, `deletionOf`) so an edit or delete-for-everyone window that expired while
      offline is dropped immediately instead of re-enabling an expired button.
- [x] **`F-08` (P2):** Allow `ReplyQuote` title to wrap up to 2 lines (`maxLines = 2` when
      `title != null`) so `"Edit message · Needs a connection"` never clips on 360 dp / 200% font scale.
- [x] **`F-09` (P2):** Announce `chat_composer_editing_offline` on the disabled `ComposerButton` for
      TalkBack / VoiceOver users.
- [x] **`F-11` (P3):** Extract pure UI state/resource resolvers (`resolveEditActionRowState`,
      `resolveMessageDeletionDialogPlan`, `canSendFromComposer`, `composerEditTitleRes`,
      `composerSaveDescriptionRes`) and cover them in `OfflineMessageActionsUiStateTest`.

### Out-of-scope product/CI follow-ups
- [ ] **`F-12` (P0 — CI Gate):** Run `./gradlew :feature:chat:impl:jvmTest :shared:jvmTest :androidApp:assembleDebug :shared:linkDebugFrameworkIosSimulatorArm64` in CI.
- [ ] **`F-05` (P1/P2 — Separate ADR / Backlog):** Decide whether non-time-windowed *"Delete for me"*
      (`delete_messages_for_me`) should gain an offline `pending_hidden_messages` table (like
      `pending_reads` in ADR 0004 §4) or also be disabled while offline.
- [ ] **`F-10` (P2/P3 — Separate Product Decision):** Decide whether single-tap non-time-windowed
      actions (`React`, `Star`) in `MessageActionsSheet` should also be dimmed offline or queued as
      last-write-wins state.
