# ADR 0077: MLS Authentication/Delivery Service split and commit ordering

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted under owner delegation, 2026-11-08 (roadmap P00-077). No schema, function, or client code has been written or deployed by this record.
- **Date:** 2026-11-08
- **Owners:** backend-lead, protocol-engineer, security-architect
- **Roadmap tasks:** P00-077 (this decision), P02-056…P02-064, P03-078…P03-081, P04-011…P04-015, P04-029, P04-058…P04-067
- **Depends on:** ADR 0064 (OpenMLS 0.9.2; pure-ciphertext wire format), ADR 0076 (FFI boundary)
- **Related requirements:** SR-36 (ordering/forks), SR-37 (Welcome coupling), SR-39 (credential validation)
- **Primary source:** RFC 9750 §4 (Authentication Service), §5.1–§5.3 (Delivery Service, Welcome coupling, invalid commits), §6.1

## Decision authority

Continued owner delegation ("devam lütfen", 2026-11-08) following the agent's proposal to proceed with P00-077 and the vault ADR. Reversible before implementation; after groups exist, changing the ordering model is a protocol migration.

## Decision summary

1. **Supabase is the Delivery Service only.** It stores and routes; it is never the authority on whether a credential belongs to an account.
2. **The Authentication Service is implemented in the client**, not delegated to the backend: credential validation policy, user verification ceremony, and key-history checkpoints.
3. **The DS is strongly consistent and orders commits; it does not adjudicate their cryptographic validity.**
4. **The DS-assigned sequence number is not the MLS epoch.** Conflating them creates the deadlock described below.

## Why the AS cannot be Supabase

RFC 9750 §4 places a large amount of trust in the AS: compromising it allows impersonation of group members. If Supabase were the sole AS, a backend compromise or a malicious operator could mint a credential for any account and be believed.

Because ADR 0064 selected `BasicCredential`, a credential is **not self-authenticating**. Authenticity therefore comes from:

- the account/device binding signed by the leaf signature key (ADR 0065 / P02-004);
- the user verification ceremony and pinned fingerprints (P02-020…P02-023);
- monotonic key-history checkpoints that detect rollback (P02-045, ADR 0075);
- validation on join and on every Add/Update in a staged commit (P02-056…P02-059).

**Additional detection mechanism (RFC 9750 §4.8):** when the same account is expected to be represented by the same device set across conversations, clients can check that a newly seen credential appears consistently across the groups that account belongs to. A credential visible in only one conversation is an indication it may have been issued without the user's knowledge. This is a **detection** mechanism, not prevention — transient inconsistency is normal in an asynchronous system, so it must produce a warning, not an automatic accusation or an automatic removal. Tracked as P02-063/P02-064.

## Delivery Service consistency model

**Selected: strongly consistent** (RFC 9750 §5.2.1).

Supabase runs on a single Postgres primary per project, so linearizable per-group ordering is achievable with row-level locking. This is also the pattern already used by the legacy group code in this repository: `supabase/migrations/20261121120000_group_key_delivery.sql` takes `SELECT … FOR UPDATE` on the `conversations` row, keeps a monotonic counter, and returns typed idempotency errors (`EG011 stale_group_epoch`, `EG012 group_key_already_published`). The MLS surfaces should follow that established shape rather than invent a new concurrency idiom.

**Rejected: eventually consistent** (§5.2.2). It would require clients to pause sending or retain forked group states and run deterministic tie-breaking. Retaining forked states directly weakens forward secrecy, and the added client complexity buys availability this product does not need at its group ceiling.

## The ordering contract

Per RFC 9750 §5.2, the DS need not order application messages, with two exceptions: **proposals must arrive before the commit that references them**, and **the group must agree on a single commit that ends each epoch**.

Proposed additive surfaces (design only — nothing here is created or deployed):

| Surface | Purpose | Key constraint |
| --- | --- | --- |
| `mls_commits` | Append-only ordered log of received commits per group | Monotonic per-group `seq`; unique `(group_id, seq)`; records the committer's claimed `prior_epoch` and a commit hash |
| `mls_proposals` | Proposal queue referenced by commits | Must be readable before the referencing commit is applied |
| `mls_welcomes` | Per-target-leaf Welcome delivery | Bound to the exact commit hash; released only after that commit is ordered |
| `mls_group_info` | GroupInfo + ratchet tree for external join | Bound to a specific commit/epoch; authenticity is a client check |

Rules:

1. **Order, do not validate.** The DS assigns `seq` in receipt order under a per-group lock and returns it. It does not assert that the commit is cryptographically valid.
2. **Clients apply the first *valid* commit** in DS order (§5.3.3). Honest clients converge; a client that applies a different commit forks and is detectable.
3. **Tie-breaking is the DS's job** (§5.2.1) and is expressed purely as ordering, not as a validity judgement.
4. **Welcome/commit coupling** (§5.2.3): only the Welcome corresponding to the commit that actually won and was merged may be processed. A Welcome is therefore bound to a commit hash, not merely to an epoch number (P04-063).
5. **Application messages** are relayed without a DS ordering guarantee; the MLS per-sender `generation` counter provides loss detection and ordering that the DS cannot manipulate (§5.2.6).

## The deadlock hazard, and why this design avoids it

RFC 9750 §5.3.2 describes a failure mode that this project is **unusually exposed to**: if a DS filters commits and advances its own epoch assuming success, but members reject that commit, the DS believes the group is at `n+1` while members are at `n`, and **no member can send a commit the DS will accept**. The group is stuck.

ADR 0064 selected `PURE_CIPHERTEXT_WIRE_FORMAT_POLICY`, so handshake messages are encrypted and **the DS cannot inspect or validate a commit at all**. Any design where the DS hard-advances an authoritative epoch would therefore be one buggy or malicious client away from permanent deadlock.

Mitigations, all mandatory:

- The DS stores its `seq` and the committer's **claimed** `prior_epoch` as separate values. `seq` is authoritative for ordering; `prior_epoch` is a claim, not DS truth.
- The DS must not reject a later commit solely because it believes an earlier one succeeded.
- An **authorized supersede path** must exist so a stuck group can move past an ordered-but-rejected commit (P04-064). Without it, ordering plus encrypted commits is a denial-of-service primitive for any member.
- Recovery must be exercised manually against a deliberately invalid commit (P04-066), not assumed.

### Supersede authorization decision (owner-selected 2026-11-17)

An active group member's active device may initiate recovery from the epoch it still holds, but only after the client obtains explicit user confirmation. Supersede is not an automatic retry or silent rejoin. The server enforces its existing participant and active-device checks and records the supersede against the specific rejected sequence/commit; it must not treat a client-supplied boolean as proof of the UI confirmation or as cryptographic validation. The original ordered event stays immutable, and clients verify a candidate commit locally before applying it. If confirmation is absent or recovery fails, the group remains unchanged and recovery stays unresolved. This authority choice records the owner's response on 2026-11-17; the protocol/storage representation and its tests remain implementation work under P04-014/P04-064.

## Recovery must not silently weaken PCS

RFC 9750 §5.3.4–§5.3.5 warns that automatic rejoin via external commit on an invalid commit makes the client trust DS-supplied `GroupInfo`, which may be an earlier state containing a compromised leaf. A malicious DS can *deliberately* trigger the condition, and a malicious member can post a corrupted `GroupInfo` to block rejoining.

Therefore:

- **No automatic external rejoin on invalid-commit or undecryptable-message events** (P04-065). Recovery is an explicit, user-visible action.
- `GroupInfo` used for an external join must be checked against local pins and the authenticated commit history; a rollback must be refused (P04-067).
- Fork recovery stays bounded and authorized per P00-081 / P04-059.

## Fork detection

A malicious DS can partition the group by partitioning key-exchange messages; RFC 9750 §5.2.6 states this is detectable **only by out-of-band comparison**, for example confirming that all clients hold the same `epoch_authenticator`.

Design: members publish a commit-hash/epoch-authenticator echo so divergence becomes visible, complemented by the user-facing safety-number comparison. The OpenMLS `v0.9.2` user manual describes exactly this technique and provides `readd`/`reboot` helpers.

**Verified naming trap:** the manual prose says `fork-resolution-helpers`, but the manifest and `openmls/src/group/mod.rs` at `v0.9.2` use `#[cfg(feature = "fork-resolution")]`. The correct feature is **`fork-resolution`**, as already recorded in ADR 0064. The book text is stale on this point.

Treating every undecryptable message as a fork is explicitly rejected as the sole signal: the manual notes it produces false positives and does not identify which members forked.

## Residual risks (not solved by this design)

- A DS can **refuse to relay** to or from a client, and other clients generally cannot detect this DoS (RFC 9750 §5.2.7).
- A DS can withhold proposals/commits indefinitely; client detection surfaces divergence but cannot force delivery.
- Group membership, leaf identity, sizes, and timing remain visible to the DS.
- Strong consistency costs availability: during a backend incident, commits are rejected rather than accepted divergently. Clients must surface this as a typed, retryable state.
- Cross-group client-set consistency is a heuristic with false positives during normal asynchronous churn.

## Manual acceptance

P04-061 (conflicting commits), P04-062 (split view), P04-066 (invalid commit ordered by the DS → recovery, not deadlock), P04-067 (GroupInfo rollback during rejoin), P02-064 (inconsistent credential detection), P03-084 (Welcome before commit). All remain open owner procedures. Nothing in this ADR is validated by writing it down.
