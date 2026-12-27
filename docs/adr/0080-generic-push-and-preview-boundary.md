# ADR 0080: Generic push and the notification preview boundary

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.


- **Status:** Accepted, 2026-11-08, under owner delegation ("devam edebilirsin" following the offer to research and decide P00-014). No code, schema, or dependency has been changed by this record.
- **Date:** 2026-11-08
- **Owners:** mobile-lead, backend-lead, protocol-engineer
- **Depends on:** ADR 0064 (OpenMLS 0.9.2), ADR 0066 (local vault, iOS `AfterFirstUnlockThisDeviceOnly`), ADR 0076 (Rust core / FFI), ADR 0077 (AS/DS split)
- **Supersedes in part:** ADR 0050 for the **new protocol suite only**. ADR 0050's locally decrypted rich previews remain the legacy behaviour until P09 retirement; its historical acceptance is not rewritten.
- **Constrains:** ADR 0071 (push and notification-extension boundary), still to be drafted under P07-001.
- **Related requirements:** SR-22, SR-23, SR-24, SR-43

## Purpose

P00-014 asks the owner to approve **generic notifications** for the first MLS release and to accept the loss of background rich previews **as a security trade-off, not a delivery failure**. This ADR records that decision, the evidence behind it, and exactly which surfaces may still show content.

The short version: a notification is not a private surface. Anything rendered into one is copied into operating-system storage that the app does not control, cannot reliably erase, and which has been read by forensic tooling in practice.

## 1. The decisive evidence

### 1.1 iOS stored decrypted notification content outside the app

In April 2026, 404 Media reported that the FBI forensically recovered **incoming Signal message content** from a defendant's iPhone **after the Signal app had been deleted**, and despite disappearing messages being enabled. Signal's encryption was not broken. The content was recovered from the **iOS notification database**: once an extension decrypts a message and hands the text to the OS for display, iOS keeps its own copy.

Apple shipped a fix on 2026-04-22. Verified directly from Apple's advisory for iOS/iPadOS 26.4.2:

> **Notification Services** — Impact: *Notifications marked for deletion could be unexpectedly retained on the device.* Description: *A logging issue was addressed with improved data redaction.* **CVE-2026-28950**

Also fixed in iOS/iPadOS 18.7.8. Signal publicly confirmed the connection and said the patch retroactively purges the retained notifications.

**What this does and does not establish.** The specific retention bug is patched. It is *not* evidence that iOS today retains every notification forever, and this ADR makes no such claim. What it does establish is the durable architectural fact: **decrypted preview text leaves the app's security boundary and enters OS-managed storage**, whose retention behaviour is the OS vendor's decision, can be wrong, and was wrong for years without the app or its users knowing. Devices that cannot take 26.4.2 or 18.7.8 remain on the old behaviour.

### 1.2 Android has an equivalent, documented surface

Android's Notification History (AOSP `NotificationHistoryDatabase`) writes notification events to a system log with a **default retention of 24 hours**, user-toggleable. It is a different mechanism with a shorter default, but the same boundary crossing: content handed to the OS is stored by the OS.

### 1.3 The provider is also a recipient

Any content placed in the APNs/FCM payload is disclosed to Apple/Google. This is the older, already-understood reason for generic push, and ADR 0050 §1 rejected it correctly. It has not changed.

## 2. What the current code actually does (source inspection, not a device result)

Two concrete paths must not be carried into the new suite:

1. **`supabase/functions/send-push/index.ts`** builds a `sealedMessage` object containing `ciphertext`, `nonce`, `sender_key_id`, `signature`, and `group_epoch`, gated on the recipient's `preview_enabled` preference. `_shared/apns.ts` attaches it as `sealed_message` and sets `mutable-content: 1`. So today **ciphertext and protocol identifiers travel to Apple** to be decrypted on the device. Under MLS, `group_epoch` and sender-key identifiers are protocol state; they do not belong in a provider payload.
2. **`iosApp/NotificationShared/NotificationSnapshotStore.swift`** stores a snapshot containing `userId`, **`accessToken`**, `projectUrl`, `publishableKey`, and a `secrets` map in a Keychain item shared with the NSE, protected at `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`. The comment correctly notes the identity never enters an App Group *file* — but an **account access token and a secrets map are shared with an extension process**. For the new suite this is the mechanism by which group state would be copied into a second process, which SR-24 forbids.

Neither observation is a live-exploitation claim. Both are reasons the legacy design cannot simply be re-pointed at MLS.

## 3. Decision

**Approve generic remote push for the first MLS release.** The owner accepts the loss of background rich previews as a deliberate security trade-off.

### 3.1 Three surfaces, three rules

| Surface | New-suite rule |
| --- | --- |
| **Remote push payload** (APNs/FCM) | Routing and version fields only. No message text, no sender or conversation display name, no attachment key, no ciphertext, no `sealed_message`, no epoch or sender-key identifiers. |
| **Background rendering** (iOS NSE, Android force-stopped/cold path) | Generic wording. The NSE does not read, decrypt, or hold MLS group state, leaf private keys, or KeyPackage private keys. |
| **Foreground / in-app and locally rendered surfaces** | Content **may** be shown, but only after the main app's authenticated receive commit, and only honouring the user's preview preference. |

The third row matters: this decision does not make the whole app generic. Once the user has opened the app and the main process has committed the message, the app is displaying its own decrypted data on its own surface — that is not the boundary crossing described in §1. Widgets follow the same rule and receive content only from the main app's authorized local commit path (P07-026/P07-027).

### 3.2 No extension gets protocol state

The NSE must not be given MLS group state, and `NotificationSnapshotStore` must not carry new-suite secrets or an account access token for this purpose. This is not a hardening preference — an extension decrypting MLS would advance a **second copy of the ratchet** outside the main app's serialization boundary, which breaks the atomicity and deduplication guarantees in SR-07/SR-08 regardless of payload privacy.

### 3.3 Honest wording

Generic notifications are a **designed limitation**, not a bug to be fixed later by copying state into an extension. Documentation and existing rich-push checklists must say so (P07-028), and the release notes must not present the ADR 0050 photo/preview evidence as validation of the new protocol.

## 4. Alternatives considered

| Alternative | Assessment |
| --- | --- |
| **Keep ADR 0050 rich previews for MLS** | Rejected. Requires sharing protocol state and an access token with an extension process (SR-24), advances a second ratchet copy (SR-07/SR-08), and writes decrypted text into OS storage (§1). |
| **NSE with a read-only, locked shared store** | Technically the strongest rich-preview design; several projects do approximately this within the NSE's ~24 MB / ~30 s budget. Rejected **for this release** on scope, not impossibility: it needs a cross-process lock, a shared encrypted store, and a Rust core instance inside the extension — a large new surface, and it still crosses the OS-storage boundary in §1. Recorded as future work under P07-029. |
| **Separate notification envelope encrypted to the device** | A legitimate future design that avoids sharing group state. Deferred for the same scope reason; explicitly not in this release (P07-029). |
| **Server-side decryption** | Rejected outright. Destroys the zero-knowledge property; identical to ADR 0050 §1's reasoning. |
| **Generic push, rich content only in-app** | **Chosen.** Smallest surface, no new cross-process secret path, and the privacy claim matches what the code can actually enforce. |

## 5. Residual limits — what generic push does not hide

Generic payloads hide **content**, not **metadata**. Apple/Google and the Supabase operator can still observe that a push occurred, its timing, its approximate size, the target device token, and the account/device registration it belongs to. Conversation routing identifiers remain visible to the backend unless a later design hides them. A generic notification is therefore **not** a claim of metadata privacy, and P00-017 must describe it that way.

Also unchanged: a user who enables previews for **legacy** conversations still has the ADR 0050 behaviour until retirement, including the OS-storage exposure in §1. That asymmetry must be disclosed rather than smoothed over.

## 6. What this ADR does not decide

The exact hint schema and provider field list (ADR 0071 / P07-009), the durable outbox and retry policy (P07-013…P07-015), and the future shared-store or notification-envelope designs (P07-029). It approves no implementation and records no test result.

## 7. Manual acceptance

P07-032/P07-033 (generic delivery on force-stopped Android and locked iOS), P07-034 (provider-bound payload capture), P07-035 (extension storage inspection), P07-036 (no duplicate decryption), P07-037 (preview preference), plus the new **P07-045** (OS notification storage contains no new-suite content) and **P07-046** (legacy/new asymmetry is disclosed correctly). None has been performed.
