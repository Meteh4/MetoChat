# ADR 0078: MLS operational policy

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted under owner delegation, 2026-11-08. Sections are added one decision at a time (P00-080, P00-081, P00-082). No code, schema, or dependency has been added by this record.
- **Date:** 2026-11-08
- **Owners:** protocol-engineer, backend-lead, mobile-lead
- **Depends on:** ADR 0064 (OpenMLS 0.9.2 and parameter set), ADR 0077 (DS orders but does not adjudicate)
- **Related requirements:** SR-06, SR-37, SR-40

## Purpose

ADR 0064 fixed the protocol parameters (ciphersuite, credential, wire format, features) and ADR 0077 fixed the service split. This ADR fixes the **runtime policies** that those choices leave open: how much key material is published and for how long, how long secrets are retained, and how attachment keys are derived. Each is a separate owner decision recorded in its own section.

All upstream facts below were read from the `v0.9.2` tag.

## 1. KeyPackage lifecycle (P00-080, decided 2026-11-08)

### Upstream facts

- `openmls/src/key_packages/lifetime.rs`: default lifetime is `60*60*24*28*3` seconds (**84 days**); a **1 hour** clock-skew margin is applied; the maximum acceptable leaf-node lifetime *range* is margin + 84 days. The default cannot simply be extended.
- `openmls/src/extensions/last_resort.rs` provides `LastResortExtension`. **It is not gated behind `extensions-draft`** — `ExtensionType::LastResort` (value `10`) is unconditional in `extensions/mod.rs`, unlike `AppDataDictionary`. It is therefore compatible with the feature allowlist in ADR 0064. Its source comment references `draft-ietf-mls-extensions-03`, so the wire semantics are draft-derived even though the code is always compiled.
- The user manual confirms the DS marks KeyPackages consumed, that clients should publish several plus one or more last-resort packages, and that `init_key` private material is deleted after the Welcome is processed.

### Decision

| Parameter | Value | Reason |
| --- | --- | --- |
| Standard KeyPackage lifetime | **28 days** | Well inside the 84-day maximum; bounds the freshness window without forcing daily replenishment |
| Target stock per device | **25** published, unclaimed | Enough headroom for bursty group creation without frequent top-ups |
| Refill threshold | **10** | Triggers replenishment before exhaustion rather than at zero |
| Replenishment triggers | App foreground, and after a Welcome is processed, whenever stock is below target | Keeps an active device stocked without a background timer |
| Last-resort packages | **Exactly 1** per device, marked with `LastResortExtension` | Allows an offline device to still be added; more than one widens reuse exposure |
| Last-resort lifetime | **84 days** (upstream maximum range) | It must outlive standard packages, because it exists precisely for the device that could not replenish |
| Last-resort rotation | Immediately after any use, and at least every 28 days while the device is online | RFC 9750 §5.1 recommends rotating last-resort packages as soon as possible after use |
| Post-last-resort action | The joined device **must self-update (Update + commit) immediately** | RFC 9750 §5.1: a reused `init_key` weakens the joining leaf until it updates |

### Claim semantics — the important correction

**A claim is irrevocable consumption. Claimed KeyPackages are never returned to stock.**

A lease that returns an unclaimed-in-time KeyPackage to the pool would let a second committer add the same leaf under the same `init_key`, breaking the single-use property that RFC 9420/9750 rely on for forward secrecy of the initial keying material. The "crashed committer strands stock" problem is therefore solved by **replenishment, not reissuance**: a burned package stays burned, and the owning device publishes a replacement.

Any lease concept is limited to observability (reporting an in-flight claim), never to restoring availability. Roadmap task P03-017 is worded accordingly.

### Consequences

- A device offline for longer than the standard lifetime can only be added via its last-resort package; a device offline for longer than **84 days** cannot be added at all until it comes online. This is a product-visible limit, not a bug, and must appear in the UI and docs.
- Exhaustion is a typed, recoverable state (P03-021b), never a silent partial Add.
- Last-resort use is recorded and surfaced so the weakened reuse guarantee is visible rather than invisible.
- KeyPackage upload/claim quotas (P03-023) must be sized against the 25-package target, or normal replenishment will trip abuse limits.

### Alternatives rejected

- **Keeping the 84-day default for standard packages:** fewer uploads, but a much longer window in which a stolen `init_key` stays useful, and stale key material persists in the directory.
- **No last-resort package:** cleaner single-use story, but an offline device becomes unaddable, which breaks the asynchronous property that motivated MLS.
- **Several last-resort packages:** more availability, multiplied reuse exposure. Not justified at this group ceiling.
- **Lease-based return to stock:** rejected above; it silently violates single use.

### Manual acceptance

P03-066 (concurrent claim of the final package), P03-067 (exhaustion and replenishment), P03-083 (declined Welcome and stranded private material). All remain open owner procedures.

## 2. Epoch retention, out-of-order tolerance, and fork recovery (P00-081, decided 2026-11-08)

### Upstream facts

- `PastEpochDeletionPolicy` defaults to **`MaxEpochs(0)`**. The source carries an explicit warning: any other policy stores message secrets from past epochs, is a trade-off against forward secrecy, should only be enabled if the DS cannot guarantee that application messages are delivered in the epoch that generated them, and the number should be **as low as possible**.
- `PastEpochDeletionPolicy::KeepAll` makes the application responsible for deletion via `MlsGroup::delete_past_epoch_secrets()`. Time-based helpers exist: `older_than_duration`, `before_timestamp`, `delete_all`, each optionally combined with `max_past_epochs`.
- **Serialization trap:** `MaxEpochs(usize::MAX)` is returned as `KeepAll` after deserialization. Using `usize::MAX` as "unlimited" silently changes the policy across a restart.
- `SenderRatchetConfiguration::default()` is **`new(5, 1000)`** — an out-of-order tolerance of 5 generations and a maximum forward distance of 1000.

### Why the defaults are wrong for this product

ADR 0077 orders **commits**, not application messages, and mobile devices go offline for days. A message generated in epoch `n` can therefore arrive after the receiver has merged several commits. With `MaxEpochs(0)` those messages are permanently undecryptable; with an out-of-order tolerance of 5, a reconnect burst drops messages. Both defaults would present as random message loss.

### Decision

| Parameter | Value | Reason |
| --- | --- | --- |
| `past_epoch_deletion_policy` | **`MaxEpochs(5)`** | A hard ceiling that survives even if the periodic cleanup never runs. Covers a typical multi-day offline period with a few membership changes. |
| Time-based cleanup | `delete_past_epoch_secrets()` with `older_than_duration(7 days)`, capped at `max_past_epochs(5)`, run on foreground and after catch-up | Tightens the epoch ceiling with a wall-clock bound, so a quiet group does not retain secrets indefinitely |
| `sender_ratchet_configuration` | **`new(32, 1000)`** | Raises out-of-order tolerance from 5 to 32 generations for reconnect bursts; keeps the upstream forward distance |
| `number_of_resumption_psks` | **0** (upstream default) | No resumption/branching feature is in scope; retaining PSKs would add secrets with no consumer |
| `use_ratchet_tree_extension` | **`false`** (upstream default) | The tree is fetched from the DS at join (P03-080), keeping Welcome messages smaller |
| Self-update cadence | At least every **7 days** while the device is active, and **immediately** after a last-resort join or suspected compromise | Bounds the post-compromise window; PCS requires a clean update the attacker cannot influence |

**`KeepAll` was rejected** even though the manual suggests it pairs well with time-based schedules: if the periodic job never runs (crash, force-stop, long background suspension), retention becomes unbounded and forward secrecy silently disappears. `MaxEpochs(5)` gives a ceiling the library enforces on every merged commit, and the time-based pass only ever tightens it.

**`usize::MAX` is forbidden** as a retention value because of the deserialization trap above.

### The disclosed cost

- Retaining up to 5 past epochs and 32 skipped generations **weakens forward secrecy inside that window**. This is a deliberate availability trade, not an oversight, and it must appear in the security claims (SR-40, P09).
- A device offline across **more than 5 epochs** permanently loses the ability to decrypt those messages even when the ciphertext is still on the server. That must surface as the explicit unavailable-history state (P04-038), never as a silent gap or a fabricated placeholder.
- A leaf **added after a message was sent** is the same fact from the other side and gets the same answer (P03-047): the new device receives future epochs only. The stored row stays sealed, `DecryptMessageUseCase` reports `MessageError.HistoryBeforeThisDevice` before any open is attempted, and this installation's own leaf ledger (`MlsLeafProcessingStore`) is what separates "before my join" from "past the retained window". Nothing may re-send or re-encrypt an old message to close that gap — it would quietly undo forward secrecy for an epoch the group already left — so reaching history stays the explicit recovery/history decision of P08 (ADR 0079).

- These numbers are **starting values, not measured optima**. They are configuration, and the owner should tune them **downward** after P04-048/P04-049 catch-up measurements. Nothing here has been measured.

### Fork recovery policy

Detection follows ADR 0077: members echo the commit hash they merged and compare `epoch_authenticator` out of band. Treating every undecryptable message as a fork is rejected as the sole signal — with the retention policy above, an undecryptable message is now an expected outcome for a long-offline device, so that heuristic would produce constant false positives.

| Situation | Action |
| --- | --- |
| Divergent member set is known and small | `readd` helper (remove + re-add the forked leaves with fresh KeyPackages) |
| Divergence is broad or the forked set is unknown | `reboot` helper (new group ID, migrate group-context extensions, re-invite everyone) |
| After **2** failed recovery attempts | Stop, block sending, and require an explicit user decision — never loop |

Both helpers require the `fork-resolution` feature, which is the only feature enabled in ADR 0064. Recovery never performs an automatic external rejoin (ADR 0077, P04-065), and old history stays read-only rather than being rewritten.

### Manual acceptance

P03-062 (out-of-order delivery), P04-048 (offline catch-up inside the window), P04-049 (exceeding retention), P04-061 (forced fork and bounded recovery), P03-070a/070b (separate FS and PCS experiments). All remain open owner procedures.

## 3. Attachment key derivation (P00-082, decided 2026-11-08)

### Upstream facts

`openmls/src/group/mls_group/exporting.rs` at `v0.9.2` exposes `export_secret`, `safe_export_secret`, `safe_export_secret_from_pending`, and `epoch_authenticator`. Exporter secrets belong to an **epoch**, so they are subject to the past-epoch deletion policy decided in §2.

### The interaction that decides this

Section 2 retains at most **5 past epochs** and deletes secrets older than **7 days**. If attachment keys were exporter-derived, every photo, video, and document would become undecryptable on that same schedule — while the ciphertext object still sits in Storage and the user still sees the message. Media would silently rot after roughly a week, and a device joining later could never derive the historical keys at all.

That is acceptable semantics for a chat message and unacceptable semantics for an attachment library.

### Decision

**Use a random per-object content key, AEAD-wrapped inside the MLS application message payload.** Exporter-derived attachment keys are rejected for this release.

| Property | Consequence |
| --- | --- |
| One random key per object | Compromise of one object does not expose others; an epoch compromise does not retroactively expose every attachment key stored in local message records |
| Key travels inside the MLS application message | The DS never sees it; matches the existing rule that file keys must not appear in Storage metadata or push payloads |
| Media readability follows the **message record**, not epoch retention | Re-downloading an old photo works as long as the local message record (and its wrapped key) exists |
| Forwarding to another conversation | Requires explicitly re-wrapping the key for the new audience; never an implicit reuse of the original envelope |

### The honest limit this creates

**Deleting past-epoch secrets does not forward-secure attachments.** Once a message is decrypted, its wrapped content key lives in the local message record. Media forward secrecy therefore depends on:

1. deleting the local message record and its key, and
2. the P06 object lifecycle actually deleting the remote ciphertext through the Storage API.

This asymmetry between message FS and media FS must be stated in the security claims (SR-19, SR-35, P09) rather than hidden behind a generic "forward secrecy" label. It is a deliberate consequence of choosing usability for media, not an oversight.

It is now stated in its own place — [`docs/security/media-forward-secrecy.md`](../security/media-forward-secrecy.md) — with
the conjunction that actually removes media access: deleting the **local message record** and its wrapped content key
**together with** the P06 remote-object lifecycle erasing the ciphertext. Neither half means "the media is gone". Two gates
enforce the wording rather than trusting it: `verify-product-claims.py` rejects copy that ties key or epoch deletion to media
erasure (`media-fs`, `media-fs-tr`) or calls media itself forward secret, and it fails if this section stops containing the
sentence above; `tools/test_media_fs_claims.py` proves both rules fire on the sentences they forbid.

### Alternatives rejected

- **Exporter-derived keys:** rejected for the retention coupling above, and because epoch-wide derivation gives all attachments in an epoch a shared key ancestry.
- **A separate long-lived per-conversation media key:** would make rotation and membership removal coarse, and a removed device could retain a key that still opens future objects unless the whole conversation key is rotated and every object re-encrypted.
- **Server-side key wrapping:** contradicts the zero-knowledge content goal; the DS must never hold content keys.

### If the exporter is used later

Any future exporter-based derivation must use `safe_export_secret` with explicit domain separation, and must **re-open the retention coupling decision** in §2 rather than inheriting these values. It is not a drop-in substitution.

### Manual acceptance

P06 encrypted-stream and lifecycle procedures, P09-067…P09-070 (kind-specific media checks), and the P09 security-claim review that must disclose the media-FS asymmetry. All remain open owner procedures.

## 4. Conversation ceiling (P00-013, decided 2026-11-08)

**Decision authority:** explicit owner selection in chat on 2026-11-08 (150 leaves), not delegation.

**Decision: a conversation may contain at most 150 leaves.** The limit counts **devices, not accounts** — roughly 50 accounts at three devices each. This follows directly from P00-074: the cryptographic member set is leaves, so an account-based limit would understate commit cost by the average device multiplier.

### Enforcement

| Layer | Rule |
| --- | --- |
| Client, before claiming | Refuse an Add that would exceed 150 leaves **before** requesting KeyPackages |
| Server (DS) | Reject a commit whose resulting leaf count would exceed 150, as part of the P04-030 quota work |
| Client, on merge | Reject a staged commit that would exceed the ceiling, so a malicious or buggy committer cannot push a group past it |

**Ordering matters here.** The ceiling check must happen *before* KeyPackage claim. Because ADR 0078 §1 makes a claim irrevocable consumption, claiming first and rejecting the Add afterwards would burn other users' KeyPackages for an operation that was never allowed. This is a concrete interaction between the ceiling and the single-use rule.

### Revisit trigger

Reopen P00-013 when the owner's P04-052 measurement at the ceiling shows either:

- commit payload growth that makes membership changes impractical on the declared mobile devices, or
- commit processing latency that users experience as a stall when someone joins or leaves.

No numeric threshold is invented here because nothing has been measured. P04-052 must record actual size and latency at 150 leaves, and that measurement — not an assumption — sets the threshold. Raising the ceiling later is a schema/quota change plus a fresh measurement, not a constant edit.

### Consequences

- A group at the ceiling cannot admit a new device until a leaf is removed; the UI must say so explicitly rather than failing silently.
- Adding a account with many devices consumes several leaf slots at once, so the pre-check must count the account's whole eligible device set.
- 150 is a product limit, not an MLS protocol limit. MLS scales far beyond it; this value is chosen to keep commit cost and manual validation tractable for this release.
