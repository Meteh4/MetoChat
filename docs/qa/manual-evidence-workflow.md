# Manual evidence storage and redaction workflow

- **Roadmap task:** P00-064 (owner decision, decided 2026-11-08)
- **Status:** Approved workflow. No evidence has been collected yet; this document defines the procedure, not a result.
- **Related:** ADR 0074 (owner-only manual delivery), `e2ee-owner-handoff.md`, `docs/security/product-claims-policy.md`

## 1. Decision

The owner selected **local storage on their own machine** for manual test evidence. Evidence artefacts — screenshots, screen recordings, log captures, provider payload dumps, database query output — are **never committed to this repository** and are not uploaded to a cloud service by this workflow.

The repository stores only **identifiers and results**. That is what makes a claim auditable without publishing the material that would make it unsafe.

Trade-off accepted explicitly: local-only storage has the smallest disclosure surface, but **backup and device-loss risk sit with the owner**. If the evidence directory is lost, the affected procedures must be re-run; a claim cannot rest on evidence that no longer exists.

## 2. Location and hygiene

Use a directory **outside any Git working tree**, for example `~/MetoChatEvidence/`. Do not place it inside the checkout, even if ignored — an accidental `git add -A` or a later `.gitignore` edit should not be able to capture it.

Recommended layout:

```
~/MetoChatEvidence/
  EV-2026-11-08-P03-032-android/
    meta.txt
    capture-01.png
    logcat-redacted.txt
```

Requirements:
- The directory sits on an **encrypted volume** (FileVault, BitLocker, LUKS, or Android/iOS device encryption as applicable).
- It is excluded from cloud sync and from OS backup that would copy it to a third party. If the owner uses such backup, that is a separate disclosure decision, not a default of this workflow.
- Access is limited to the owner. Evidence is not shared in chat, issues, or pull requests.

## 3. Identifier scheme

```
EV-<YYYY-MM-DD>-<task-id>-<platform>[-<sequence>]
```

Examples: `EV-2026-11-08-P07-034-ios`, `EV-2026-11-08-P08-049-android-02`.

The identifier is the only thing that enters the repository. It appears in the task's `**Result:**` line and in the handoff log. Because the identifier contains a task ID and platform, a reader can tell what was covered without opening the artefact.

## 4. What each evidence set records

`meta.txt` holds the context that makes a result meaningful later:

| Field | Example |
| --- | --- |
| Evidence ID | `EV-2026-11-08-P07-034-ios` |
| Task | `P07-034` |
| Commit / build | full SHA, build number, signing/provisioning profile alias |
| Platform | OS version, device **alias** (not serial/IMEI/UDID) |
| Backend | environment alias; deployed migration head and function version |
| Procedure | what was done, in steps |
| Expected | the acceptance criterion being tested |
| Actual | what happened |
| State | `PASS` / `FAIL` / `BLOCKED` |
| Notes | limitations, anything not covered |

Use **synthetic accounts and non-sensitive messages** throughout. A device alias such as `iphone-test-1` is sufficient; a real device identifier is personal data and must not be recorded.

### Owner-approved evidence aliases (P00-054, 2026-11-09)

| Alias | Intended evidence scope | Current limitation |
| --- | --- | --- |
| `android-test-1` | Owner's Android test device | No serial or other device identifier recorded |
| `ios-sim-1` | iOS simulator | Simulator, not a physical device |
| `macos-arm64-1` | Owner's Mac arm64 host | Host-only observations |
| `ios-device-1` | Future physical iOS device | Physical device testing deferred; not a PASS |
| `windows-1` | Windows host | No machine/VM available; BLOCKED |
| `linux-1` | Linux host | No machine/VM available; BLOCKED |
| `synthetic-alice`, `synthetic-bob` | Future synthetic test accounts | Aliases only; no accounts or group created by this decision |

These are labels, not evidence that a test, account, device or environment exists.
Add actual platform/OS and build information to each future evidence record;
this table is not the P09 release device matrix or a waiver of device tests.

## 5. Redaction rules — before the artefact is saved

Redact at capture time where possible, and before filing otherwise:

**Never record, even redacted:** private keys, Recovery Secrets, backup passwords, access/refresh tokens, service-role keys, APNs/FCM credentials, push tokens.

**Replace with aliases:** real account emails, phone numbers, display names, device serials, project refs, full URLs containing tokens.

**Never capture:** real user conversations, real contact lists, real media.

A payload capture intended to prove *absence* of content (for example P07-034) should show the **field names and structure** with values replaced, which proves the shape without preserving the data.

If an artefact cannot be adequately redacted, **do not keep it**. Record the observation in `meta.txt` as prose and mark the artefact as not retained.

## 6. What enters the repository

Only this, in the task's `**Result:**` line and the handoff entry:

```
**Result:** EV-2026-11-08-P07-034-ios — PASS. Generic alert on a locked device;
provider payload contained no text, display name, or media key. iOS 26.4.2,
iphone-test-1, commit <sha>, staging environment.
```

A `FAIL` produces an **atomic fix task** and leaves the acceptance box unchecked. A `BLOCKED` (unavailable device, missing platform, no APNs credentials) is recorded as blocked and is **never** converted into a pass. Android evidence never satisfies an iOS procedure.

## 7. Retention and loss

- Keep evidence at least until the release it substantiates is superseded, so a published claim can still be traced.
- Deletion is an owner action. Delete securely if the volume is not encrypted.
- If evidence is lost before its claim is retired, the affected procedures are **re-run** or the claim is **withdrawn** under `product-claims-policy.md` §7. A claim may not survive its evidence.

## 8. Boundary

This workflow does not run tests, collect evidence, or check any owner task. It defines how the owner's manual results become traceable without publishing secrets or personal content.
