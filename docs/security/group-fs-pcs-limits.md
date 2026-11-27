# Group forward secrecy and post-compromise security: what the epoch design gives, and what it does not

**Box:** P04-039. **Written:** 2026-11-17. **Owner of the numbers:** `native/mls-core/src/operational_policy.rs`
— every figure below is re-derived from that file and from the call sites named in it by
`tools/verify-group-fs-pcs-limits.py`, which fails this document if a number or a code fact drifts. This page adds no
policy; it states the limits of the policy ADR 0078 decided, because "MLS groups" is the sentence a reader otherwise
completes with their own assumptions.

MEASURED: MAX_PAST_EPOCHS = 5; SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE = 32; PAST_EPOCH_CLEANUP_AGE_DAYS = 7; update
call sites that could stage a self-update = 3; `SelfUpdate` references in the tree = 10; native `propose` = 2; native
`self_update` or `remove_member` = 2

## Past recipient copies

Deleting my past-epoch secrets is an operation on **my** storage. It retracts nothing that another member already
holds: their device decrypted the application message into its own record, and the content keys for any attachment
travel wrapped inside that message rather than derived from the epoch (`docs/security/media-forward-secrecy.md`
explains why ADR 0078 §3 chose that, and what it costs). So the honest set is:

* **What epoch deletion changes:** what a *later* disclosure of my provider storage can reveal about *older* epochs.
  Retention is bounded by `MaxEpochs(5)` plus a wall-clock pass of **7 days**, run at the foreground/catch-up boundary
  (`MlsPastEpochSecretCleanup`), and `KeepAll` is forbidden so the ceiling survives a missed job.
* **What it does not change:** a recipient's copy, an export, a screenshot, a notification's cached text, or the
  server's ciphertext row. `docs/security/e2ee-threat-model.md` §5 already records "delete-for-everyone does not
  guarantee forensic erasure of recipient copies" and "account deletion does not erase other participants' retained
  plaintext exports/screenshots"; the epoch design neither adds nor weakens that.
* **The same fact from the other side:** a leaf added *after* a message was sent cannot read it. `DecryptMessageUseCase`
  answers `MessageError.HistoryBeforeThisDevice` before any open is attempted, from this installation's own leaf ledger
  (`MlsLeafProcessingStore`), and nothing may re-send or re-encrypt history to close that gap (P03-047, ADR 0078 §3).
  Retaining a member's *future* access and granting their *past* access are therefore the same knob, and this design
  turns only the first.

## The compromised-leaf window

Two properties, deliberately not conflated (SR-04 and SR-05 split them for this reason):

* **FS** is what the ceiling above buys: after the window, my old message keys are gone, so an attacker who obtains my
  storage later cannot read epochs the group has left. Inside the window — up to `32` skipped sender generations and
  `5` retained epochs — they can, and that is the disclosed cost of offline catch-up, written into ADR 0078 as an
  availability trade rather than an oversight.
* **PCS** requires the compromised leaf to end up in an epoch it cannot derive. That means the leaf must be **removed**
  from the tree, or must rotate its own credential, and every other member must merge the resulting commit.

The measured state of the second half is the reason this page exists. The native crate now has one production
`propose_intent` dispatcher and one invocation, both for `MlsProposalIntent::SelfUpdate`; that path uses
`commit_builder().force_self_update(true)` (`lifecycle.rs`, `send.rs`) and keeps the pending Commit behind the exact
DS receipt gate. The tree still has no `remove_member` route. Kotlin has three typed `.propose(` call sites in the
cadence/sender path; these dispatch only `SelfUpdate`, not `RemoveDevice`. An Add advances the epoch, so the *key
schedule* ratchets; it does not evict the attacker, who still holds a leaf inside the new epoch. The new self-update
changes the local leaf's credential/epoch secrets, but the two-device fingerprint observation alone does not prove
that an attacker-controlled old leaf cannot derive the resulting epoch. Therefore no unqualified PCS claim follows.
The separate compromised-member removal acceptance remains open under P04-010.

ADR 0078 §3's cadence has an implementation: after startup recovery the app-foreground pass checks accepted timestamps
for locally recorded candidates at a **7 days** threshold, and consumes immediate markers after a successful Welcome or
trusted compromise request. A failed attempt keeps its immediate marker for retry. The bounded, best-effort leaf ledger is
not an authoritative roster: omitted joins, full retention and cross-instance races can leave groups unchecked. An
unreadable cadence snapshot now stops the pass instead of treating it as empty. The policy record is unchanged.

## The update round trip

SR-05's wording is the requirement: future communication recovers post-compromise security only after a clean
update/commit round-trip the attacker cannot influence, and FS is not treated as PCS. The round trip is three
obligations, not one:

| Step | Who can do it | Measured state |
| --- | --- | --- |
| Produce an Update (or Remove) proposal | Kotlin cadence/lifecycle dispatcher and native `propose_intent` | self-update: **3** counted production qualified dispatch sites (`propose`/`proposeSelfUpdate`, excluding the serialization wrapper) and **1** native dispatcher/invocation pair; Remove: **0** |
| Bind it into a commit and hand it to the DS | any member permitted by `accept_mls_group_commit`'s checks | the DS orders and stores commits; it does not sign them, and there is no admin/owner concept on that path (P04-012) |
| Merge the commit on every device | each recipient's `apply_existing_group_commit` / merge arms | present, size- and leaf-bounded (150 leaves, P04-030) |

Two consequences follow, and both belong in any claim about group security:

1. A compromised leaf is not out of the group when it is *revoked*: `revoke_mls_device` stops new KeyPackages being
   served and is honoured by every reader, but MLS access follows the tree, so the leaf keeps deriving future epochs
   until a Remove commits (P03-098). Session revocation and epoch eviction are different acts.
2. Until a compromised member's Remove route exists, group copy may not promise that a revoked device stops working
   right away: that is post-compromise security, and this self-update path does not evict a different compromised
   leaf. `tools/verify-product-claims.py` refuses that phrasing in any shipped string file, and the negated form is the required one — the same discipline
   `docs/security/product-claims-policy.md` sets, checked by this page's own gate
   (`tools/verify-group-fs-pcs-limits.py`).

## Layer status

**Layer status.** `gradle`: owner run on 2026-11-17, `BUILD SUCCESSFUL in 50s`; 139 tasks (30 executed, 4 cached, 105 up-to-date), no test count printed. Command: `:core:data:testAndroidHostTest :feature:profile:impl:jvmTest --no-daemon`. `cargo`: no Rust source changed since the owner-reported validation (37/37 Rust tests); no fresh cargo run is claimed. `device`: no device command was run again; the user's already-recorded two-device epoch-2 proof remains the round-trip evidence. `probe`: no two-account compromised-leaf experiment was run, so no PCS claim is made.

## What this page does not do

It does not claim post-compromise security, does not change ADR 0078, and does not touch migrations or the deployed project. The source and policy counts are re-derived by `tools/verify-group-fs-pcs-limits.py`; P04-068 is closed after the owner-supplied Kotlin host-test result. P04-010 still owns removal of a compromised member and must not be treated as satisfied by this self-update.
