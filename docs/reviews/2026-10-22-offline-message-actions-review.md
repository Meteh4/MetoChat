<!--suppress SpellCheckingInspection -->
# Review — Honest Offline UI for Time-Windowed Message Actions (ADR 0005 §6)

- **Reviewed:** branch `arena/542612e3-metochat`, base `871182a7`
- **Date:** 2026-10-22
- **Scope:** offline handling for the two time-windowed message mutations — **Edit** (`edit_message`,
  15-minute window) and **Delete for everyone** (`delete_message_for_everyone`, 48-hour window) —
  across `MessageActionsSheet`, `ChatComposer`, `MessageDeletionDialog`, `ChatScreen`,
  `ChatViewModel`, `MediaViewerScreen`, `MediaViewerViewModel`, `ChatViewModelTest`,
  `MediaViewerViewModelTest`, and [ADR 0005 §6](../adr/0005-message-actions.md).
- **Method:** static review against `PROJECT_RULES.md` and `core/designsystem/COMPONENT_RULES.md`,
  call-site trace of every changed signature, adversarial walkthrough of connectivity transitions
  (offline before opening the sheet/dialog, connection lost while the sheet/dialog/edit is open,
  connection restored while open, race between a tap and a dropped connection), and four specialist
  passes (§6). **No compiler was available in this environment** (no JDK, no Gradle), so §7 records
  what CI must confirm on the first build.

---

## 1. Verdict

Between queuing time-windowed mutations in `outbox` and presenting an **honest offline UI** (disabling
the action while offline and showing the reason), the honest offline UI is the only choice that upholds
revocation safety, server time-window authority (`MC010`), and `PROJECT_RULES.md` (`R-OFF-10`,
`R-COMP-20`, `R-COMP-28`, `R-COMP-29`).

| Metric | Result |
| --- | --- |
| Requirement coverage | 4 / 4 (§2) |
| Rule violations found | 0 (§4) |
| Adversarial findings closed in this branch | 4 (`F-01`..`F-04`, §5) |
| Unit tests added | 3 in `ChatViewModelTest`, 1 in `MediaViewerViewModelTest` (§5) |
| Build confidence | High (all changed signatures and generated resource accessors traced; gated on CI compile, `F-05`) |

---

## 2. Requirement Traceability

| # | Requirement | Where | Status |
| --- | --- | --- | --- |
| R1 | Evaluate time-windowed outbox queue vs. honest offline UI (disable when offline + reason text) | `docs/adr/0005-message-actions.md` §6, this review §3 | ✅ |
| R2 | Disable **Edit** when offline + show reason text (and protect in-progress edits if connection drops) | `MessageActionsSheet.kt`, `ChatComposer.kt`, `ChatScreen.kt`, `ChatViewModel.kt`, `strings.xml` | ✅ |
| R3 | Disable **Delete for everyone** when offline + show reason text (in both Chat and Media Viewer) | `ChatDialogs.kt` (`MessageDeletionDialog`), `ChatScreen.kt`, `ChatViewModel.kt`, `MediaViewerContract.kt`, `MediaViewerScreen.kt`, `MediaViewerViewModel.kt`, `strings.xml` | ✅ |
| R4 | Update ADR 0005 Decision 6 and evaluate from 4 specialist perspectives | `docs/adr/0005-message-actions.md` §6, §6 below | ✅ |

---

## 3. Architectural Trade-Off: Outbox Queue vs. Honest Offline UI

| Criterion | Option A: Time-Windowed Outbox Queue (Rejected) | Option B: Honest Offline UI (Chosen) |
| --- | --- | --- |
| **Revocation honesty (`engineering-realtime-collaboration-engineer`)** | **Unsafe:** "Delete for everyone" is a revocation promise. Queuing it offline (or hiding the bubble optimistically) misleads the sender into believing a sensitive message has been retracted while every online participant continues to read, copy, quote, and forward the live row on the server. | **Honest:** "Delete for everyone" stays visible in its primary slot, disabled (`enabled = false`), with the explicit reason *"Deleting for everyone needs a connection."* in the dialog body. |
| **Server time-window authority (ADR 0005 §1)** | **Fragile:** `edit_message` (15 min) and `delete_message_for_everyone` (48 h) are checked against `now() - m.created_at` when the RPC executes on the server (`20261011120000_message_actions.sql:552, 622`). An edit queued at minute 14 on a subway or a deletion queued near hour 48 on a flight fails with `MC010 message_action_not_allowed` after the user has moved on, forcing a surprise rollback. | **Deterministic:** The action is only enabled when it can reach the server now; if the window expires while the user is online, the server's immediate answer is reported in context. |
| **Outbox single responsibility (`R-OFF-5`, `R-OFF-10`, ADR 0034)** | **Violates `R-OFF-10`:** `outbox` (`OutboxEntity`) is a FIFO delivery queue of unconfirmed `client_id`-keyed outgoing messages with media upload plans. Mixing `message_id`-keyed mutations of already-stored rows into it couples unrelated lifecycles. | **Complies with `R-OFF-10`:** Repository mutations remain online-only (`OfflineFirstMessageRepository.runAction`), while the UI prevents the user from entering an action or multi-step edit flow that is certain to fail with `MessageError.Network`. |

---

## 4. Rule Compliance

| Rule | Check | Notes |
| --- | --- | --- |
| `R-LANG-1..5` | ✅ | All code, KDoc, string resources, test names, ADR 0005 §6, and this review are in English. |
| `R-MOD-1..7` | ✅ | `feature:chat:impl` uses only `ObserveConnectivityUseCase` from `core:domain`; no `core:data` or `core:network` imports. |
| `R-OFF-3` / `R-OFF-10` | ✅ | `OfflineBanner` continues to announce connectivity; time-windowed actions remain online-only in `OfflineFirstMessageRepository` and are honestly disabled in UI when `isOffline` is `true`. |
| `R-COMP-20` (Disabled states) | ✅ | Disabled controls are never hidden when policy-eligible (`canEdit` / `canDeleteForEveryone`): `ActionRow` renders at `0.38f` alpha in `graphicsLayer`, `MetoDialogAction` renders a disabled `Button`, and `ComposerButton` renders a disabled `FilledIconButton`. |
| `R-COMP-27..29` (Accessibility & non-color signals) | ✅ | `ActionRow` carries `Role.Button` and `disabled()` semantics via `clickable(enabled = enabled, role = Role.Button)` and pairs disabled alpha with explicit supporting text (*"Editing needs a connection."*); `MessageDeletionDialog` pairs the disabled button with the body paragraph (*"Deleting for everyone needs a connection."*). |
| `R-COMP-52` (`MetoAlertDialog`) | ✅ | `MessageDeletionDialog` uses `MetoDialogAction(enabled = !isOffline, isDestructive = true)` directly without custom dialog chrome. |
| `R-MOT-4` (Layer-phase reads) | ✅ | `ActionRow` applies disabled opacity inside `Modifier.graphicsLayer { alpha = if (enabled) 1f else DISABLED_ALPHA }`. |
| `R-PERF-2..4`, `R-PERF-10` | ✅ | `MediaViewerUiState` and `ChatUiState` remain `@Immutable` `@Serializable` data classes with primitive `Boolean` `isOffline`; composer text remains in `TextFieldState`. |
| `§13 Coroutines & Flow` | ✅ | `ChatViewModel.isOnline` uses `stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), true)`, stopping with the rest of the screen's streams when the chat leaves composition. |

---

## 5. Adversarial Findings & Test Coverage

| ID | Sev | Area | Finding | Status |
| --- | --- | --- | --- | --- |
| F-01 | **P1** | UX / `MessageDeletionDialog` | Simply setting `canDeleteForEveryone = false` when offline would hide *"Delete for everyone"* and promote *"Delete for me"* into the top red confirm button, causing muscle-memory taps to delete a message only locally while the user thinks it was deleted for everyone — and in `ChatViewModel` / `MediaViewerViewModel` would fall into the `else` branch (`deleteMessagesForMe`) | **Fixed** — `canDeleteForEveryone` stays pure policy eligibility; `isOffline` disables *"Delete for everyone"* in place (`enabled = !isOffline`), shows the reason text, and ViewModel guards refuse `forEveryone && canDeleteForEveryone` while offline without falling back to `deleteMessagesForMe` |
| F-02 | **P2** | UX / `ChatComposer` | If a user started editing while online and lost connection while typing, tapping Save (or pressing `Enter` on Desktop) ran `ChatComposer.send()`, which called `state.clearText()` and triggered a fail-and-refill cycle that reset cursor position | **Fixed** — `canSend` in `ChatComposer` requires `(editing == null || !isOffline)`, disabling both `ComposerButton` and Desktop `Enter` submission while keeping the user's text and cursor untouched and showing *"Edit message · Needs a connection"* in `ComposerModeRow` |
| F-03 | **P2** | `MediaViewer` | `MediaViewerScreen` also hosts `MessageDeletionDialog`, but `MediaViewerViewModel` did not observe connectivity, so deleting one's own media from the viewer while offline still offered an enabled *"Delete for everyone"* button that failed with `MessageError.Network` | **Fixed** — `MediaViewerUseCases` injects `ObserveConnectivityUseCase`, `MediaViewerUiState` exposes `isOffline`, `MediaViewerScreen` passes it to `MessageDeletionDialog`, and `MediaViewerViewModel.delete` guards against offline execution |
| F-04 | **P3** | Lifecycle / `ChatViewModel` | `ChatViewModel.isOnline` must respect the 5-second `STOP_TIMEOUT_MILLIS` window like the rest of `ChatViewModel`'s streams so backgrounding the screen releases the upstream collector | **Fixed** — `isOnline` uses `SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS)` |
| F-05 | **P1** | Verification | No JDK/Gradle is installed in this sandbox, so compilation and test execution must run in CI | Open — gated by CI (§7) |

### Unit tests added

| Test | Covers |
| --- | --- |
| `ChatViewModelTest.startingAnEditWhileOfflineIsRefusedAndDoesNotEnterEditMode` | `canEdit` remains `true` for the actions sheet, `isOffline` is `true`, and `StartEdit` while offline refuses with `MessageError.Network` without entering `ComposerModeUi.Editing` |
| `ChatViewModelTest.losingConnectivityWhileEditingKeepsTheEditUntilBackOnline` | Losing connection mid-edit keeps `ComposerModeUi.Editing` and the edited text on a save attempt, and saves cleanly once connectivity returns |
| `ChatViewModelTest.deletingForEveryoneWhileOfflineIsRefusedAndKeepsTheDialogOpen` | Confirming *"Delete for everyone"* while offline emits `MessageError.Network`, keeps `MessageDeletionUi` open, never calls `deleteMessagesForMe`, and succeeds once back online |
| `MediaViewerViewModelTest.deletingForEveryoneWhileOfflineIsRefusedAndKeepsTheDialogOpen` | Same guarantee in the media viewer: `MediaViewerUiState.isOffline` updates reactively, offline *"Delete for everyone"* is refused with `MessageError.Network` while keeping `MediaDeletionUi` open, and succeeds once back online |

---

## 6. Four-Specialist Evaluation

### 6.1 Senior UI Designer
- **Spatial stability (`R-COMP-20`):** Controls that are temporarily unavailable because the device is
  offline stay in their exact layout slot rather than vanishing. In `MessageActionsSheet`, *Edit*
  remains between *Star* and *Open in full screen* / *Delete*; in `MessageDeletionDialog`, *Delete
  for everyone* remains the top button above *Delete for me* and *Cancel*.
- **Consistent disabled visual language (`R-MOT-4`, `R-COMP-29`):**
  - `MessageActionsSheet.ActionRow` applies `DISABLED_ALPHA = 0.38f` in `graphicsLayer` (matching
    `MetoSettingTile` and `MetoDropdownMenu`) and pairs it with a `bodySmall` `onSurfaceVariant`
    supporting line (*"Editing needs a connection."*).
  - `ComposerModeRow` updates its accent header from *"Edit message"* to *"Edit message · Needs a
    connection"* while `ComposerButton` (`MetoIcons.Check`) uses `FilledIconButton`'s M3 disabled
    tokens.
  - `MessageDeletionDialog` uses `MetoDialogAction(enabled = !isOffline, isDestructive = true)` so
    `MetoAlertDialogButtons` renders the standard disabled destructive button alongside the reason
    paragraph in the dialog body.

### 6.2 Senior UX Designer (`product-dx-engineer`)
- **Preventing wasted effort before it starts:** Previously, tapping *Edit* while offline opened the
  composer in edit mode, raised the keyboard, and let the user rewrite their message before failing
  on *Save*. Disabling *Edit* in `MessageActionsSheet` with *"Editing needs a connection."* stops the
  dead-end flow at the first tap.
- **Graceful degradation on mid-edit disconnect:** If connectivity drops after the user has already
  started editing, discarding their draft or kicking them out of edit mode would punish them for a
  transient network blip. Keeping the text in `TextFieldState`, disabling *Save*, and showing
  *"Edit message · Needs a connection"* lets them wait out a brief disconnect or copy their text
  before cancelling.
- **Preventing destructive mis-taps:** Keeping *"Delete for everyone"* in the primary slot disabled
  when offline prevents a user from tapping the top red button out of habit and unintentionally
  performing *"Delete for me"* instead.

### 6.3 Senior Compose Multiplatform Developer
- **Live reactivity while overlays are open:** Passing `state.isOffline` into `MessageActionsSheet`,
  `ChatComposer`, and `MessageDeletionDialog` means connectivity changes recompose the open sheet,
  mode bar, or dialog in place without recreating state or losing focus.
- **Hardware keyboard parity on Desktop:** Gating `canSend` in `ChatComposer` with
  `(editing == null || !isOffline)` disables both the touch/click `ComposerButton` and the `Enter`
  key handler in `onPreviewKeyEvent`, while leaving offline new-message sends and replies (which use
  the outbox, `R-OFF-5`) completely unaffected.
- **Accessibility semantics (`R-COMP-27`, `R-COMP-28`):** `ActionRow` passes `enabled` and
  `role = Role.Button` to `Modifier.clickable`, so TalkBack and VoiceOver announce *"Edit, Editing
  needs a connection., Button, Disabled"* as one merged node.

### 6.4 Senior Kotlin Developer (`engineering-realtime-collaboration-engineer`)
- **Separation of domain policy from transport state:** `MessageActionPolicy.canEdit` and
  `MessageActionPolicy.canDeleteForEveryone` remain pure functions of the message, viewer, and clock
  (`core:domain`), while `isOffline` models live connectivity in the presentation state.
- **Defense in depth in ViewModels:** `ChatViewModel` (`startEdit`, `saveEdit`, `deleteMessage`) and
  `MediaViewerViewModel` (`delete`) check connectivity before mutating mode/dialog state or calling
  use cases, so even a tap that races the moment connectivity drops cannot enter edit mode, lose the
  edited text, or silently fall back from *"Delete for everyone"* to *"Delete for me"*.
- **DI graph compatibility:** `MediaViewerUseCases` now has 11 constructor parameters (all registered
  in `domainModule`), well within Koin's `factoryOf(::MediaViewerUseCases)` 22-parameter limit in
  `ChatFeatureModule`.

---

## 7. What CI Must Confirm First (Risk Register)

1. **Generated Compose string accessors** in `feature:chat:impl`:
   - `Res.string.chat_actions_edit_offline_reason` (`MessageActionsSheet.kt`)
   - `Res.string.chat_composer_editing_offline` (`ChatComposer.kt`)
   - `Res.string.chat_delete_message_for_everyone_offline_reason` (`ChatDialogs.kt`)
2. **Unit test suite & Koin graph verification:**
   - `./gradlew :feature:chat:impl:jvmTest :shared:jvmTest`
3. **Android & iOS compilation:**
   - `./gradlew :androidApp:assembleDebug :shared:linkDebugFrameworkIosSimulatorArm64`
