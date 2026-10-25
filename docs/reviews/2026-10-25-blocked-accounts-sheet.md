<!--suppress SpellCheckingInspection -->
# Review — Blocked accounts bottom sheet in the Profile tab (ADR 0029 §3)

- **Date:** 2026-10-25 · **Branch:** `arena/f60a8c8b-metochat`
- **Task:** "There is no screen where we can unblock. Add a bottom sheet about this to the Profile
  tab. Look at professional apps as reference and integrate it in a way that fits our project."
- **Method:** a read of four professional messengers' documented flows and the Material 3 / NN/g
  guidance (§1), a trace of the existing block feature from SQL to UI, a design pass from four
  senior perspectives (§4), and a privacy/security review (§5). **No compiler was available in this
  sandbox** (no JDK/Gradle); §8 lists the CI gates.

---

## 0. Verdict

The gap was real: `unblock_user` existed, but the only Unblock button lived on one person's contact
info screen — unreachable once the chat is gone. The Profile tab now has a **Blocked accounts**
disclosure row in its Security group that opens a modal glass bottom sheet listing the user's active
outgoing blocks, with a per-row Unblock, a short confirmation, an Undo toast, and the honest note
that messages sent while blocked are not delivered later.

It is a **full-stack** change (one RPC + domain port + two use cases + a ViewModel + a sheet), but
no new table, no Room schema change, no new dependency and no change to `user_blocks` RLS. The
existing server-side `MC017` residual risk from the [privacy review](2026-10-25-blocked-refusal-privacy-review.md)
is unchanged and still needs its own ADR.

---

## 1. What professional apps actually do

| App | Where the list lives | How unblock works | What the user is told |
| --- | --- | --- | --- |
| **WhatsApp** | Settings → Privacy → **Blocked contacts** [2](https://www.lilachbullock.com/how-to-see-blocked-contacts-on-whatsapp/) | Tap the person → **Unblock** (the label repeats the name/number) [3](https://www.lilachbullock.com/how-to-unblock-someone-on-whatsapp/) | Messages and calls sent while blocked are **never delivered**, even after unblocking [2](https://www.lilachbullock.com/how-to-see-blocked-contacts-on-whatsapp/). |
| **Telegram** | Settings → Privacy and Security → **Blocked Users** [1](https://bearvpn.com/blog/how-to-unblock-someone-on-telegram/) | Tap / swipe the row → **Unblock**; an empty list simply says "None" [2](https://www.lilachbullock.com/how-to-block-someone-on-telegram/) | Nobody is notified; messages sent while blocked are lost [1](https://bearvpn.com/blog/how-to-unblock-someone-on-telegram/). |
| **Signal** | Settings → Privacy → **Blocked** [1](https://support.signal.org/hc/en-us/articles/360007060072-Block-numbers-usernames-or-groups) | Select the contact → **confirm by choosing Unblock** [1](https://support.signal.org/hc/en-us/articles/360007060072-Block-numbers-usernames-or-groups) | "If a person unblocks you, messages are not resent" [1](https://support.signal.org/hc/en-us/articles/360007060072-Block-numbers-usernames-or-groups). |
| **Instagram** | Profile → settings → "Who can see your content" → **Blocked** [8](https://www.newsbytesapp.com/news/science/view-your-blocked-users-on-instagram-and-unblock-them/story) | Select the account → **Unblock** [14](https://www.wikihow.com/Block-and-Unblock-Users-on-Instagram) | No notification is sent to the blocked person [7](https://www.unfollr.com/blog/what-happens-when-you-block-someone-on-instagram). |

**The convergent pattern:** a **central list under privacy/settings**, one row per blocked account
with the identity visible, the reversal action on the row, an empty state, and silence toward the
other person. Signal is the only one that consistently **confirms** the unblock, and all four warn
that messages sent during the block do not arrive later.

**Component guidance.** Material 3 defines modal bottom sheets for **secondary content on compact
widths**, dismissible and blocking the content behind them [1](https://m3.material.io/components/bottom-sheets/overview);
NN/g describes the same scrim/modal behaviour [9](https://www.nngroup.com/articles/bottom-sheet/).
Material's confirmation pattern says a confirmation is unnecessary when an action is **reversible**,
and recommends an **acknowledgement with undo** for a state change the UI cannot show any other way
[6](https://m1.material.io/patterns/confirmation-acknowledgement.html). Bottom sheets are a poor
home for high-stakes destructive confirmations [3](https://www.digia.tech/post/bottom-sheets-vs-modals-interruption-layer/).

**What we took from it.** The central list, the row-level action, the empty state, the silence, and
the "messages are not delivered later" note. We kept a **light** confirmation (Signal) because a
block is often a safety decision, but put the confirmation in the app's `MetoAlertDialog` — not in
the sheet's body — so the sheet never pretends to be a high-stakes surface. We added an **Undo** on
the acknowledgement toast (Material + R-COMP-43) rather than making the user find the person again.

---

## 2. Requirements traceability

| Requirement | Answer | Status |
| --- | --- | --- |
| A bottom sheet in the Profile tab | `ProfileSheet.BlockedUsers` → `ProfileBlockedUsersSheet` → `MetoGlassModalBottomSheet` | ✅ |
| It must be possible to unblock there | `SetBlockedUserUseCase` → `unblock_user` RPC; the row leaves the list | ✅ |
| Professional apps as reference | §1, applied in §3 | ✅ |
| Fits the project's rules and design | §3/§4/§8 | ✅ |
| Only the blocker sees their blocks | `security invoker` RPC under the existing `user_blocks` RLS | ✅ |
| No block-state leak to the other person | no notification, no new string keyed on the reason | ✅ |

---

## 3. Design decisions, surface by surface

| Decision | Why |
| --- | --- |
| **Entry point in the Security group**, beside Devices and Last seen & online | All four apps put the list under Privacy/Settings. The Profile tab already groups privacy controls under Security; a `MetoDisclosureRow` in `MetoSettingColors.Privacy` with the `Block` glyph matches the surrounding tiles. |
| **Read on demand, not cached** | Like `SupabaseDeviceSessionRepository`, this is a management list: reviewing and lifting a block both need the server, so a Room cache would only ever show stale safety state. Documented as a deliberate §8.8 exception, not an oversight. |
| **Keyset paging on `(created_at desc, blocked_id desc)`** | R-PAGE-1/2/5: `get_blocked_users` takes the last row's `(created_at, id)` and a clamped `p_limit` (1–100, UI asks 50), with a matching partial index. `LoadMoreNearEnd` + `LoadMoreFooter` + `LoadMoreController` inside the sheet's `LazyColumn`. |
| **One row = `UserTile` + a text button** | R-COMP-47: the same people tile used for friends, group members and forward targets, with the avatar, display-name-else-handle, and the handle as the second line. The button names the person in its `contentDescription` and keeps a 48dp target. |
| **Confirm → remove → Undo** | Signal's confirmation for a safety decision, plus Material's acknowledgement-with-undo for a row that disappears. Undo re-blocks and refreshes page 1, where the re-activated row belongs (`block_user` sets `created_at = now()`). |
| **Five list states** | placeholders before the first answer (never "no blocked accounts"), empty, failed first read with retry, loaded list, and a load-more footer that stops auto-loading after a failure (R-PAGE-4/6). |
| **No count on the tab row** | Computing it would query the server every time the Profile tab is composed. The row has a plain description instead; the sheet itself shows the count once loaded. |

---

## 4. Four-specialist evaluation

### 4.1 Senior UI designer

The sheet is the app's `MetoGlassModalBottomSheet` at 90% height with `skipPartiallyExpanded`, the
shared `ProfileSheetHeader`, and a quiet lock note under it — the same chrome as Theme, Presence
privacy and Data export, so it reads as one more profile sheet rather than a new pattern. The
privacy tint (`MetoSettingColors.Privacy`) carries from the row's icon disc to the empty state's
disc and the confirmation dialog. Light/dark previews cover loaded, empty, loading and error. No
new colour, shape, dimension or component was introduced; the only new drawables are existing
`MetoIcons.Block` / `MetoIcons.Lock`.

### 4.2 Senior UX designer

The flow answers the three questions a person has: **who** did I block (avatar + name + handle),
**what happens** if I let them back in (dialog body + the note about messages sent while blocked),
and **can I take it back** (Undo). The confirmation is one step, not a warning wall — Material's
guidance for reversible actions [6](https://m1.material.io/patterns/confirmation-acknowledgement.html).
Failure never masquerades as an empty list: a failed first read keeps its own title, the mapped
reason and a retry. Dismissing or swiping the sheet is safe (nothing was changed). Haptics fire once
on the Unblock tap, and the toast is a success, not an alarm.

### 4.3 Senior Compose Multiplatform developer

State is an `@Immutable @Serializable` data class with an `ImmutableList`, collected with
`collectAsStateWithLifecycle`. The `LazyColumn` has `key` and `contentType` on every branch,
`LoadMoreNearEnd` driven by `LoadMoreController`, and `UserTilePlaceholder` for the unknown state.
Toasts go through the covered layer's `LocalMetoToastState`, which `MetoGlassModalBottomSheet`
hosts over its own bottom edge (R-COMP-43); `getString`/`show` are called in a remembered scope
because `ObserveAsEvents`' callback is not suspend. The confirmation is the design system's
`MetoAlertDialog`, which hosts its own toast layer. Previews render the sheet **content** (not a
`ModalBottomSheet`, which needs a window), as every other profile sheet preview does.

### 4.4 Senior Kotlin developer

The list is a **separate port** (`BlockedUsersRepository`) rather than a new method on
`FriendRepository`: listing blocks is not a friendship operation, and three test fakes implement
that interface (SRP, no churn). `FriendRemoteDataSource` gained one method and has exactly one
production implementation, so no fake was touched. Every new DTO is public, `@Serializable`,
camelCase with `@SerialName` and has a decode test through `SupabaseJson` — the exact
`serializer(typeOf<T>())` path that crashed iOS in the [retention incident](2026-10-25-retention-serializer-crash.md).
Failures are mapped in `core:data` to `FriendError`; no Supabase/Ktor exception reaches the
ViewModel. The pure wording mapper keeps `FriendError.Blocked` on the generic resource (ADR 0029
§3), so this new surface cannot reintroduce a differential oracle.

---

## 5. Privacy & security (`engineering-privacy-engineer`, `security-architect`)

- **RLS is the boundary, not the client.** `get_blocked_users` is `security invoker`;
  `user_blocks` already has "Users can read whom they blocked" (`blocker_id = auth.uid()`), so the
  RPC cannot enumerate another user's blocks. `PUBLIC` and `anon` EXECUTE are explicitly revoked;
  only `authenticated` may call it. An anonymous caller gets `auth.uid() = null` and no rows.
- **Only outgoing, active blocks.** `unblocked_at is null` filters lifted blocks; a block made
  *against* the user is invisible on this device (ADR 0029's one-directional rule).
- **The blocked person is never told.** Unblock and Undo are silent writes; no push, no event, no
  message. The UI says this explicitly.
- **No new sender-facing oracle.** The sheet is visible only to the blocker. The new error mapper
  still maps `FriendError.Blocked` to the same `profile_error_unknown` as `Unknown`, asserted in
  `BlockedUsersCopyTest`.
- **Residual (unchanged).** The server still returns `MC017 / user_blocked` to a blocked sender;
  a modified client can read it. See `G-01` of the
  [analyst gap register](2026-10-25-blocked-refusal-privacy-analysis.md).

---

## 6. End-to-end data flow

```
ProfileScreen (Security row)
  └─ ProfileAction.OpenBlockedUsersClicked → ProfileSheet.BlockedUsers
       └─ ProfileBlockedUsersSheet → BlockedUsersViewModel
            ├─ Open / Retry / LoadMore → LoadBlockedUsersPageUseCase
            │    └─ BlockedUsersRepositoryImpl → FriendRemoteDataSource.fetchBlockedUsers
            │         └─ get_blocked_users(p_before_created_at, p_before_id, p_limit)
            │              → BlockedUserDto → BlockedUser → BlockedUserUi
            └─ ConfirmUnblock / Undo → SetBlockedUserUseCase
                 └─ unblock_user / block_user RPC
```

---

## 7. Regression tests

| Class | Tests | Covers |
| --- | --- | --- |
| `core:network/BlockedUserDtoTest` | 2 | Decodes a PostgREST page through the real `SupabaseJson`; tolerates nulls and unknown columns. |
| `core:data/BlockedUserMapperTest` | 2 | DTO → domain; blank display name falls back to `@handle`. |
| `profile/BlockedUsersViewModelTest` | 7 | First page, failed read + retry, confirmation, dismissal, refused unblock, undo, keyset load-more. |
| `profile/BlockedUsersCopyTest` | 3 | `Blocked` error reads like `Unknown`; actionable errors stay distinct; naming. |

Fourteen tests in four classes, all in `commonTest` so they run on JVM **and** Kotlin/Native —
the target where a missing serializer is fatal.

---

## 8. CI gates & Definition of Done (`PROJECT_RULES.md` §18)

Static checks performed here: brace/paren/bracket balance on all 26 touched Kotlin files,
import-usage scan, valid `strings.xml`, every new `Res.string.*` key present, all Markdown links
resolvable, no `!!`, no hard-coded UI text, and exhaustive `when`s over the extended
`ProfileSheet` / `ProfileAction` / `FriendError`.

1. **`supabase db push`** — apply `20261109120000_blocked_users_list.sql`; verify the RPC returns
   only the caller's active blocks and that `anon` cannot execute it.
2. `./gradlew :core:network:jvmTest :core:data:jvmTest :feature:profile:impl:jvmTest`
3. `./gradlew :core:network:iosSimulatorArm64Test` (macOS) — the Native serializer path.
4. `./gradlew :shared:allTests`, `./gradlew spotlessCheck detekt`,
   `./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS`,
   `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64`.
5. PR checklist: Language ✅ · Architecture ✅ (separate port, no feature→feature dependency) ·
   Data classes ✅ (`@Serializable`, `val`, `@Immutable` UI state, no behaviour in models) ·
   Navigation N/A (no route) · UI & performance ✅ (design-system components, key/contentType,
   light/dark previews, haptics + typed toasts) · **Privacy** ✅ (§5) · Quality — CI pending.

---

## 9. Residual items (deliberate, not defects)

- **No live cross-device refresh while the sheet stays open.** The list refreshes on open and after
  Undo; a block made on another device appears on the next open. Adding `blockChanges` Realtime to
  this repository would keep a channel open for every Profile-tab visit — a follow-up with a
  scoped subscription is the right shape.
- **No search inside the sheet.** Professional apps search a blocked list only when it is large;
  keyset paging handles size here. If the list grows past a few pages, `p_query` should be added to
  the RPC (R-PAGE-8), not a filter over the loaded pages.
- **Undo resets to page 1.** Re-blocking moves the row to the top anyway; a reconcile that keeps
  older pages (R-PAGE-7) can follow if users report losing their scroll position.
- **The server-side `MC017` channel** is still open; owned by the `G-01` follow-up ADR.

---

## 10. Files changed

| Layer | File |
| --- | --- |
| SQL | `supabase/migrations/20261109120000_blocked_users_list.sql` (new) |
| `core:model` | `friend/BlockedUser.kt` (new) |
| `core:network` | `friend/dto/BlockedUserDto.kt` (new), `FriendRemoteDataSource.kt`, `SupabaseFriendRemoteDataSource.kt` |
| `core:domain` | `friend/repository/BlockedUsersRepository.kt`, `friend/usecase/LoadBlockedUsersPageUseCase.kt`, `SetBlockedUserUseCase.kt` (new), `di/DomainModule.kt` |
| `core:data` | `friend/BlockedUserMapper.kt`, `friend/BlockedUsersRepositoryImpl.kt` (new), `di/DataModule.kt` |
| `feature:profile:impl` | `ui/blocked/*` (contract, ViewModel, messages, sheet, previews), `ProfileContract.kt`, `ProfileViewModel.kt`, `ProfileSections.kt`, `ProfileScreen.kt`, `ProfileScreenPreviews.kt`, `di/ProfileFeatureModule.kt`, `composeResources/values/strings.xml` |
| Tests | `core:network/BlockedUserDtoTest.kt`, `core:data/BlockedUserMapperTest.kt`, `profile/BlockedUsersViewModelTest.kt`, `profile/BlockedUsersCopyTest.kt` |
| Docs | ADR 0029 (second amendment), `PROJECT_RULES.md` §8.3, this review |

---

## 11. References

1. Signal Support, *Block numbers, usernames or groups* — [1](https://support.signal.org/hc/en-us/articles/360007060072-Block-numbers-usernames-or-groups)
2. *How to See Blocked Contacts on WhatsApp* — [2](https://www.lilachbullock.com/how-to-see-blocked-contacts-on-whatsapp/)
3. *How to Unblock Someone on WhatsApp* — [3](https://www.lilachbullock.com/how-to-unblock-someone-on-whatsapp/)
4. *How to Unblock Someone on Telegram* — [1](https://bearvpn.com/blog/how-to-unblock-someone-on-telegram/)
5. *How to Block Someone on Telegram* — [2](https://www.lilachbullock.com/how-to-block-someone-on-telegram/)
6. *How to review and manage blocked accounts on Instagram* — [8](https://www.newsbytesapp.com/news/science/view-your-blocked-users-on-instagram-and-unblock-them/story)
7. *How to Block and Unblock Users on Instagram* — [14](https://www.wikihow.com/Block-and-Unblock-Users-on-Instagram)
8. *What Happens When You Block Someone on Instagram* — [7](https://www.unfollr.com/blog/what-happens-when-you-block-someone-on-instagram)
9. Material Design 3, *Bottom sheets* — [1](https://m3.material.io/components/bottom-sheets/overview)
10. Material Design, *Confirmation & acknowledgement* — [6](https://m1.material.io/patterns/confirmation-acknowledgement.html)
11. Nielsen Norman Group, *Bottom Sheets: Definition and UX Guidelines* — [9](https://www.nngroup.com/articles/bottom-sheet/)
12. *Bottom Sheets vs Modals* — [3](https://www.digia.tech/post/bottom-sheets-vs-modals-interruption-layer/)
