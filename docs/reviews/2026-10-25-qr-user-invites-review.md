<!--suppress SpellCheckingInspection -->
# Senior UI, UX, Compose Multiplatform and Kotlin review — QR user invites

- **Reviewed:** branch `arena/ff8fdef3-metochat`
- **Date:** 2026-10-25
- **Decision:** [ADR 0047](../adr/0047-qr-user-invites.md)
- **Scope:** `metochat://user/<handle>`, personal QR, scanner, pasted-link fallback and friend-request
  confirmation

## 1. Senior UI designer review

### Findings applied

- **The QR is content, not decoration.** It has an opaque, fixed high-contrast palette and the
  required four-module quiet zone in both themes. Glass, dynamic color and dark mode never tint it.
- **Identity frames the code.** The personal sheet presents display name + handle, then the QR, then
  the literal link. A screenshot still says whose code it is, and the text link remains inspectable.
- **No logo damage.** A center avatar would create brand flair at the expense of scan margin. The
  symbol is left intact; the account identity sits directly above it.
- **Existing visual language is reused.** The Add friend actions use `MetoLabeledIconButton`; primary
  and secondary actions use the design system; person rows use `UserTile`; empty states use
  `MetoEmptyState`; spacing, shapes, typography and motion come from theme tokens.
- **Adaptive layout.** The QR is capped at 280 dp but can shrink to the available form width. The
  sheet content scrolls for compact windows and large font scales. All controls keep 48 dp targets.
- **State transitions.** Loading/ready/error panes and request-button states animate with
  `MaterialTheme.motionScheme`; no state abruptly pops in.

### Rejected alternatives

- A full-width neon QR background was rejected because it lowers camera contrast and competes with
  the machine-readable subject.
- A three-button utility row (show / scan / paste) was rejected as redundant. Pasting works directly
  in the existing search field, leaving two clear peer actions: **My code** and **Scan code**.

## 2. Senior UX designer review

### End-to-end paths

| Intent | Shortest successful path | Fallback / recovery |
| --- | --- | --- |
| Let a nearby friend add me | Add friend → My code → scan | Copy/share the exact link |
| Add a nearby friend | Add friend → Scan code → confirm identity → Send request | Paste link or type handle |
| Add a remote friend | Open shared link → confirm identity → Send request | Paste link in Add friend |
| Camera refused | Scan → concise error + Open settings | Paste link; no repeated prompt |
| Desktop / no Play services | Scan action is absent | Paste link or type handle |
| Bad or stale code | Explanatory invalid/not-found sheet | Ask for a new code / type username |
| Own code scanned | “This is your code” + View my code | No misleading “can't add yourself” dead end |

### Safety and comprehension

- **No auto-send:** a scan/deep link first shows avatar, display name and handle. The social write is
  an explicit second action, protected against double taps.
- **No accidental QR match:** camera results require the complete MetoChat invite link; only the
  explicitly labeled text field accepts a bare handle.
- **Transparent payload:** personal-sheet copy explains that only the public username is encoded.
- **Cancellation is quiet:** dismissing native scanning is expected behavior, not an error.
- **Actionable failure:** permission denial offers Settings; scanner absence points to paste; network
  failure offers retry; invalid/not-found states explain the next move.
- **Signed-out link behavior:** the existing pending synthetic stack waits for session restoration;
  the intent is not lost and protected screens are not opened before authentication.
- **Privacy parity:** blocked/refused requests keep the existing generic unknown-error wording, so a
  QR invite cannot reveal private relationship state.

## 3. Senior Compose Multiplatform review

### Architecture and rendering

- All product UI is in `commonMain`; only device capability adapters are platform-specific.
- `QrCodeScanner` is a domain port. Android binds Google Code Scanner, iOS injects a Swift
  AVFoundation bridge, and Desktop binds an unsupported capability. The composable sees only
  `canScanQrCode` and UDF actions.
- The QR encoder runs in common code. Its result is mapped once in `MyQrCodeViewModel` to an
  immutable, serializable `QrCodeUi`; no matrix generation happens during recomposition.
- QR drawing reads an immutable dark-module list in `Canvas`; no bitmap allocation, image loader or
  platform graphics API is involved.
- Screen state is collected with `collectAsStateWithLifecycle`; one-off events use buffered effects;
  text remains in `TextFieldState`; ViewModels are acquired only at destinations.
- Routes are Navigation 3 `NavKey`s in the feature API, contain primitives only, are registered in
  the feature serializers module and are presented by shell-owned bottom-sheet metadata.
- Light/dark previews cover the changed Add friend sheet and both new sheets.

### Platform-specific checks

- Android manifest deliberately keeps no `CAMERA` permission; the Play services scanner owns its UI.
- iOS asks only on the Scan tap, receives all visible copy from Compose Resources and reports denial
  separately from hardware/setup unavailability.
- Desktop hides Scan and still generates/shares (copy) the same QR/link contract.
- The system share sheet is an expect/actual UI utility; Desktop returns `null`, so the button is not
  shown where it cannot work.

## 4. Senior Kotlin review

### Correctness and maintainability

- `UserInviteLink` is the sole canonical builder/parser. It normalizes through the existing username
  policy, bounds input, validates percent escapes and differentiates “our malformed host” from “not
  our link.” Builder/parser and deep-link stack behavior have common tests.
- `QrCodeEncoder` is pure Kotlin with byte-mode framing, capacity selection, Reed–Solomon generator
  and remainder arithmetic, interleaving, function patterns, eight masks and ISO penalty scoring.
  It has no Android dependency and no reflection.
- QR reference tests pin full matrices for two real invite links. During implementation, generated
  matrices were also rendered with a four-module quiet zone and decoded by OpenCV; the primary
  vectors matched the independent `python-qrcode` implementation exactly.
- Every new data class/data object is `@Serializable`; UI models are `@Immutable`; collections in UI
  state are immutable.
- ViewModels expose one `StateFlow` and one effect flow, accept one `onAction`, guard scan/send double
  taps and keep `init` last where it launches lookup work.
- The scanner logs setup diagnostics without raw scanned text or personal data.
- No backend changes are needed. Existing use cases, generic privacy errors and Supabase enforcement
  remain the source of truth.

## 5. Verification matrix

| Check | Expected evidence |
| --- | --- |
| Link builder/parser unit tests | canonicalization, bare handle, query/fragment, malformed escapes, limits |
| QR unit tests | invite matrices; deterministic output; pixel geometry; v10/27/40 independent fingerprints; all capacity/block partitions |
| Add friend ViewModel tests | pasted/valid/invalid scan; denial/unavailable; startup exception; duplicate start and racing-terminal guards |
| Personal QR ViewModel tests | explicit loading → ready/unavailable; canonical matrix; copy/share parity |
| Invite ViewModel tests | confirmation; invalid/not-found/self; one send; retry; informational idempotent outcomes |
| Deep-link tests | user/auth/chat/request stacks; malformed input; race-safe consumption of newer warm links |
| Resource/manifest checks | Android user host + scanner metadata; iOS camera reason; English Compose copy |
| Manual mobile QA | physical Android and iPhone: cold/warm link, first permission, denial/settings, scan at glare/distance |

## 6. Production-hardening follow-up

The follow-up pass added integer physical-pixel QR layout tests; complete version-40 encoder capacity
and high-version golden coverage; synchronous-start and first-terminal-wins scanner guards; iOS
setup, background, interruption, rotation, restricted-permission and dismissal handling; duplicate
share protection and robust iPad presentation; explicit profile-unavailable UI; informational
idempotent request outcomes; scroll-safe state panes; expanded state/200%-text previews; race-safe
deep-link consumption; and reproducible release-build commands. The physical-device matrix is maintained in
[`docs/qa/qr-user-invites-release-checklist.md`](../qa/qr-user-invites-release-checklist.md).

The Linux agent workspace cannot run Xcode or obtain the Gradle distribution host, so final release
QA must still build all targets and exercise physical cameras. Pure Kotlin QR/link vectors from the
initial pass were compiled and executed locally, and all generated QR payloads in that verification
set decoded successfully with an independent OpenCV reader. Documentation is not treated as a
substitute for successful release builds or physical Android/iPhone/iPad sign-off.
