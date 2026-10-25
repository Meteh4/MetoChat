<!--suppress SpellCheckingInspection -->
# ADR 0047: QR codes and deep links for user invites

- **Status:** Accepted
- **Date:** 2026-10-25

## Context

Adding a friend previously required one person to read, type or copy an exact username. That is
reasonable for remote search, but unnecessarily slow when two people are together or already have a
channel through which they can share a link. Usernames are also easy to mistype even though they are
short.

The requested invite contract is:

```text
metochat://user/<handle>
```

A useful implementation has to do more than draw a barcode. It must produce a standards-compliant
code on every Kotlin Multiplatform target, route cold- and warm-start links through Navigation 3,
avoid camera permission friction where the platform can, preserve a non-camera fallback, confirm the
identity before performing a social write, and treat every scanned URL as hostile input.

## Decisions

### 1. One canonical invite contract

`UserInviteLink` in `core:domain` is the only builder/parser for user invites. It:

- builds lower-case `metochat://user/<handle>` links without an `@`, query or fragment;
- accepts a full invite or a bare handle in the Add friend field;
- caps input at 512 characters, decodes one ASCII percent-encoding layer, rejects malformed or
  double-encoded escapes and requires the existing `UsernameValidator` contract;
- exposes `isUserLink` separately, so a malformed URL for the `user` host is still consumed by
  navigation and shown as an invalid invite instead of accidentally reaching the auth callback
  handler.

`DeepLinkRoutes` maps a valid link to `[HomeRoute, UserInviteRoute(handle)]`. A malformed user link
maps to `[HomeRoute, UserInviteRoute("")]`. The pending synthetic-stack mechanism already used for
notification links therefore handles a link received before Koin, session restoration or the main
graph is ready (R-NAV-13). Android registers the `user` host; iOS's existing `metochat` URL scheme and
`onOpenURL` need no host-specific registration.

The confirmation sheet resolves the profile by handle. It never sends a friend request merely
because a URL was opened or a code was read. The person sees the display name, handle and avatar and
must explicitly choose **Send friend request**. This prevents a QR sticker, web page or malicious app
from causing an invisible social write.

### 2. A pure common QR encoder and a camera-safe renderer

`QrCodeEncoder` in `core:common` implements QR byte mode, versions 1–40, all four Reed–Solomon error
correction levels, block interleaving, automatic mask selection and ISO/IEC 18004 penalties. Its
structure follows Project Nayuki's MIT-licensed reference generator; the notice is retained under
`core/common/licenses/`. It has no platform or UI dependency. Invite codes use **Quartile (Q)**
correction by default. Its public capacity contract is level-specific and reaches the true
version-40 byte limits (L 2,953 / M 2,331 / Q 1,663 / H 1,273 bytes); invite-domain bounds keep the
actual product symbols small. Tests pin two complete invite matrices, independently generated
version 10/27/40 fingerprints, all capacity/block partitions and representative multi-block
interleaving. Development verification also decodes generated symbols with an independent OpenCV
decoder.

The UI maps the encoder output once in the ViewModel to an immutable list of dark module indices.
The composable draws that stable model in one canvas pass. Integer physical-pixel geometry chooses
the largest whole-pixel module that fits, centers the residual pixel and preserves a four-module
quiet zone; module edges are never fractionally filtered. It always uses an opaque white background
and near-black modules. Those fixed colors are named design tokens because the symbol is
machine-readable media, not themed decoration. The QR stays identical in light and
dark mode. No avatar or logo obscures its center: Q correction is resilience, not a budget that the
UI should spend unnecessarily.

Only the public username link is encoded. No user ID, session, email, token or tracking parameter is
placed in the code.

### 3. Progressive scanner capability with a permission-free fallback

Scanning is a narrow domain port, `QrCodeScanner`; features know no Android or Apple camera API.
Platform bindings are injected through Koin:

- **Android:** Google Play services Code Scanner 16.1.0, restricted to QR format with auto-zoom. It
  owns the camera UI and requires no app `CAMERA` permission. The optional `barcode_ui` module is
  requested at install time. The action is hidden without Google Play services, and setup/runtime
  failure returns a typed unavailable outcome.
- **iOS:** an AVFoundation sheet implemented in Swift and injected through `IosQrCodeScannerBridge`.
  Camera access is requested only after **Scan code** is tapped. Denied and restricted states produce
  a typed outcome so Compose offers **Open settings**, without repeatedly prompting. Fallible capture
  setup completes before presentation; backgrounding, interruption, runtime errors, rotation and
  external dismissal are handled explicitly. Scanner title, guidance and cancel copy are resolved
  from Compose Resources and passed into Swift (R-LANG-3).
- **Desktop:** an unsupported binding reports `isAvailable = false`; no dead camera action is shown.

Every platform retains the permission-free fallback: the Add friend field accepts a username or a
complete invite link. Camera results, unlike typed input, must contain the complete `metochat://user/`
contract so an unrelated QR containing a bare word is not mistaken for an invite. A scanner failure
tells the person to paste the link in the field. Camera cancellation is not an error and produces no
toast. ViewModel and native adapters use first-terminal-wins guards, catch synchronous startup
failures and block duplicate modal launches, so success/dismissal/lifecycle races cannot emit two
outcomes.

### 4. Invite UX and visual hierarchy

The Add friend sheet keeps its existing incoming requests and exact-user search, while adding one
compact **Share or scan** action row after the signed-in user's identity:

1. **My code** opens a focused personal invite sheet.
2. **Scan code** opens native camera UI only where supported.
3. The existing search field accepts `@handle` and pasted invite links.

The personal sheet names the account before the symbol, explains that only the public username is in
the code, shows the exact link, and offers **Copy invite link** plus the platform share sheet where
one exists. Copy is always present, so sharing never depends on a particular OS service. The layout
scrolls on compact windows and large text. The QR has a machine-readable accessibility description;
interactive controls keep 48 dp targets and use design-system buttons/icons.

Visible loading, unavailable, ready, invalid, not-found, self-invite, failure, sending and sent
changes use the Material motion scheme and scroll under compact/large-text constraints. Success and
errors use typed Meto toasts and the existing centralized haptic policy. Idempotent `already friends`
and `request already sent` server results settle into disabled success-like states with neutral
informational feedback rather than red error feedback.

## Architecture

```text
OS URL / scanner result / pasted text
              │
              ▼
       UserInviteLink (domain validation)
              │
       ┌──────┴──────────────┐
       ▼                     ▼
DeepLinkRoutes         AddFriendViewModel
       │                     │
       └──── UserInviteRoute(handle?)
                         │
                         ▼
              UserInviteViewModel
                (resolve profile)
                         │ explicit confirmation
                         ▼
             SendFriendRequestUseCase
```

- `feature:contacts:api` owns `MyQrCodeRoute` and `UserInviteRoute`; both are serializable and added
  to `contactsNavKeySerializers`.
- `feature:contacts:impl` owns the sheets, UDF contracts and ViewModels.
- `core:domain` owns link validation and the scanner capability port.
- `core:common` owns pure QR math.
- `core:data` / the iOS shared shell own platform scanner implementations.
- No database, Supabase RPC, RLS policy or migration changes are needed; friend requests still use
  the existing use case and backend enforcement.

## Security and privacy

- Scanned values are untrusted and never navigate before strict parsing.
- Opening/scanning never sends a request; confirmation is mandatory.
- The existing generic handling of `FriendError.Blocked` is unchanged, so invites do not become a
  private relationship oracle.
- Logs contain scanner setup errors only, never QR contents, handles or links.
- The generic encoder enforces each error-correction level's version-40 byte capacity; the invite
  parser's 512-character hostile-input cap and username policy keep product symbols much smaller.
- Links contain public handles only; no stable internal ID or secret is disclosed.

## Consequences

### Positive

- In-person friend adding is camera-fast, while remote adding is one share/copy action.
- Android adds no camera permission and Desktop presents no nonfunctional action.
- The exact same QR encoder and invite parser run on Android, iOS and Desktop.
- Cold-start, signed-out and warm-start deep links share the pending-stack path; compare-and-set
  consumption prevents an older navigation completion from deleting a newer warm link.
- The code has an independent, deterministic test oracle instead of relying on visual resemblance.
- Release candidates must compile/test Kotlin, Android, Desktop, the Kotlin iOS framework and the
  Swift app bridge. Physical sign-off follows
  [`docs/qa/qr-user-invites-release-checklist.md`](../qa/qr-user-invites-release-checklist.md).

### Trade-offs

- Google Code Scanner depends on Google Play services. Devices without it use pasted links/handles;
  shipping a second bundled Android scanner would add binary size and a second camera UX.
- iOS needs a small Swift bridge because AVFoundation metadata delegates are native APIs.
- A custom URL scheme is not an HTTPS universal/app link. External QR readers differ in how they
  present non-HTTP schemes, but MetoChat's in-app scanner and links opened by the OS are deterministic.
  A future public web fallback/universal link requires a separate domain and association-file ADR.
