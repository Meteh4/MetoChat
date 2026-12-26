<!--suppress SpellCheckingInspection -->
# QR user invites — release validation checklist

Use this checklist on the exact release commit. Unit tests and CI protect the link, matrix and state
contracts, but they cannot prove camera focus, native presentation, process restoration or scan
reliability on physical hardware.

## Canonical contract and safety invariants

- The only encoded/shared URL is `metochat://user/<normalized-lowercase-handle>`.
- A scanned QR must contain that complete URL. Bare handles are accepted only in the labelled text
  field.
- Opening a QR/link must show the resolved avatar, display name and handle before any write.
- No scan or deep link sends a friend request automatically. **Send request** is a separate tap.
- The QR contains only the public handle; never record real test-user links in screenshots/logs used
  outside the test team.

## Release build gates

Record the commit SHA, toolchain versions and command output with the release evidence.

- [ ] `./gradlew check :androidApp:assembleDebug :desktopApp:classes --stacktrace --no-daemon`
- [ ] `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64 --stacktrace --no-daemon`
- [ ] `xcodebuild -project iosApp/iosApp.xcodeproj -target iosApp -configuration Debug -sdk iphonesimulator CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build`
- [ ] Build the signed Android release artifact with the production signing configuration.
- [ ] Build/archive the signed iOS app and validate the archive in Xcode.
- [ ] Confirm the Android merged manifest contains no `android.permission.CAMERA` and declares camera
      hardware as optional.
- [ ] Confirm iOS contains the localized `NSCameraUsageDescription` and the `metochat` URL scheme.

## Required hardware matrix

Test at least these devices; record model, OS version and result.

| Device | Minimum coverage | Result / evidence |
| --- | --- | --- |
| Android with current Google Play services | system scanner, module install, cold/warm links | |
| Android at app min SDK or oldest supported lab OS | scanner availability and fallback | |
| Android without usable Play services (or disabled service) | no crash; paste/type recovery | |
| Physical iPhone | permission, camera, lifecycle, rotation, links | |
| Physical iPad | camera, rotation/split view, share popover anchor | |
| Desktop JVM | Scan hidden; copy/paste and QR display intact | |

## QR display and optical reliability

Use two accounts whose display names and handles are visibly different.

- [ ] **My code** first shows a loading state, then the correct identity, literal canonical link and
      opaque black-on-white QR. A missing/offline profile reaches **Code not ready**, not an endless
      spinner or blank code.
- [ ] Decode the actual Compose-rendered QR from a screenshot using an independent reader. The value
      must equal the literal link under it byte for byte.
- [ ] Inspect a screenshot at native pixels. Every dark module has hard, integer-aligned edges; the
      white quiet zone is at least four equal modules on all sides; there are no grey seams.
- [ ] Scan in light and dark app themes, at low/high screen brightness, at approximately 20 cm and
      80 cm, with moderate glare, and with the displaying device rotated.
- [ ] Scan after taking and re-opening a screenshot. Identity text remains visible, but is not inside
      or over the QR.
- [ ] Copy link and Share produce exactly the same canonical URL represented by the QR.

## Android scanner

- [ ] First scan on a fresh install opens the Google system scanner without an app camera prompt.
- [ ] If the optional scanner module needs downloading, success or an actionable unavailable
      message occurs; the app never hangs on a loading state.
- [ ] Cancel/dismiss is silent and Scan can immediately be opened again.
- [ ] Rapidly tap Scan twice. Only one scanner is visible and only one terminal UI outcome occurs.
- [ ] Scan a valid MetoChat QR, an unrelated web QR, a plain `janedoe` QR, an empty/binary QR and a
      malformed/oversized `metochat://user/...` QR. Only the valid complete link reaches identity
      confirmation.
- [ ] Disable/update Google Play services while testing startup. The app remains alive and directs
      the user to paste/type the link.
- [ ] Background and foreground the app while the system scanner is open; then cancel or scan. No
      duplicate confirmation/toast appears and a subsequent scan still starts.

## iPhone/iPad scanner and permission lifecycle

Run the permission cases from a fresh install or reset privacy permission between cases.

- [ ] **Not determined → Allow:** one prompt appears only after Scan; scanner starts and decodes.
- [ ] **Not determined → Don't Allow:** one denial outcome appears with **Open settings** and the
      paste/type fallback remains usable.
- [ ] **Denied:** tapping Scan does not re-prompt; Settings recovery is offered.
- [ ] **Restricted** (MDM/parental restriction where available): no crash or prompt loop; recovery
      copy remains accurate.
- [ ] No camera/simulator and capture-session setup failure report scanner unavailable and leave no
      empty modal behind.
- [ ] Cancel button, VoiceOver escape and any system dismissal each produce one quiet cancellation.
- [ ] Rotate through portrait and both landscape directions before and after camera start. Preview
      fills the screen, QR recognition orientation is correct and controls stay inside safe areas.
- [ ] Send the app to the background while scanning. The session stops, the modal does not become a
      stale black surface, and a new scan can start after foregrounding.
- [ ] Trigger an interruption where practical (camera use by another system feature, incoming call,
      lock/unlock). One unavailable/cancel outcome occurs and the next scan can start.
- [ ] On iPad, repeat in full screen and split view with large Dynamic Type.

## Confirmation, request and failure states

- [ ] A valid scan/link always opens a confirmation sheet; it never sends on arrival.
- [ ] Rapidly tap **Send request**. Exactly one repository/network request is created.
- [ ] Success changes the disabled action to **Request sent** and uses success feedback.
- [ ] Reciprocal request changes to **Friends**.
- [ ] Backend `already friends` and `request already sent` responses settle into their idempotent
      disabled state and use neutral informational feedback, not a red error.
- [ ] Network/offline failure restores a retryable action and uses error feedback. Retry succeeds
      after connectivity returns.
- [ ] Unknown/deleted handle shows not found; own handle shows the self state and **View my code**;
      malformed link explains invalidity and offers Add friend.
- [ ] At 200% or the platform's largest accessibility font size, scroll to every identity, error and
      primary/retry action in portrait, landscape, split screen and a compact-height device.
- [ ] Screen reader focus announces the QR description, identity and controls; the decorative icons
      are not announced twice; touch targets remain at least 48 dp/44 pt.

## Deep links and process states

Use `janedoe` only as a lab account placeholder.

```sh
adb shell am start -W -a android.intent.action.VIEW \
  -d 'metochat://user/janedoe' com.metoly.metochat
xcrun simctl openurl booted 'metochat://user/janedoe'
```

- [ ] Open a valid link while signed in with the app terminated (cold), backgrounded and foregrounded
      (warm). Each produces `Home → identity confirmation`, and Back returns to Home.
- [ ] Open while signed out/cold, complete sign-in/session restoration, and confirm the pending link
      appears once afterward without exposing the protected graph early.
- [ ] While one link is navigating, open a different user/chat link. Completion of the older link
      must not erase the newer pending destination.
- [ ] Re-open the same link after dismissing it; it can be handled again.
- [ ] Verify malformed user links are consumed by the invite explanation, while auth callback URLs
      continue to the auth handler and existing chat/friend-request links still work.

## Share presentation

- [ ] Rapidly tap Share on Android and iOS; only one chooser/sheet appears.
- [ ] Present Share after navigating through a modal/container hierarchy; it uses the visible
      controller/activity and does not log a presentation warning.
- [ ] On iPad full screen and split view, the activity popover is anchored on screen and does not
      crash. Cancel, resize, then share again successfully.
- [ ] Cancel and complete a share; both release the duplicate-presentation guard for the next share.

## Deferred HTTPS universal/app links

HTTPS links are intentionally **not** part of this release contract. They require a controlled web
origin plus deployed `apple-app-site-association` and Android `assetlinks.json` files. Do not add an
unverified placeholder domain. Until product supplies and verifies that origin, the canonical public
contract remains exactly `metochat://user/<handle>`.

## Sign-off

| Discipline | Reviewer | Commit / build | Date | Result / exceptions |
| --- | --- | --- | --- | --- |
| Android engineering | | | | |
| iOS engineering | | | | |
| UI/UX and accessibility | | | | |
| QA | | | | |
| Release owner | | | | |
