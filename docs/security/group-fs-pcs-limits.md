# Group forward secrecy and post-compromise security: what the epoch design gives, and what it does not

**Box:** P04-039. **Written:** 2026-11-17. **Owner of the numbers:** `native/mls-core/src/operational_policy.rs`
— every figure below is re-derived from that file and from the call sites named in it by
`tools/verify-group-fs-pcs-limits.py`, which fails this document if a number or a code fact drifts. This page adds no
policy; it states the limits of the policy ADR 0078 decided, because "MLS groups" is the sentence a reader otherwise
completes with their own assumptions.

MEASURED: MAX_PAST_EPOCHS = 5; SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE = 32; PAST_EPOCH_CLEANUP_AGE_DAYS = 7; update
call sites that could stage a self-update = 0; `SelfUpdate` references in the tree = 1; native `propose` = 0; native
`self_update` or `remove_member` = 0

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

The measured state of the second half is the reason this page exists. The native crate's only key-schedule-changing
operation is `add_members` (`lifecycle.rs:337`, `send.rs:1145`) followed by `merge_pending_commit`
(`lifecycle.rs:391`): `native/mls-core/src/` contains no `propose`, no `self_update` and no `remove_member`. In
Kotlin the intent types exist — `MlsProposalIntent.RemoveDevice` and `MlsProposalIntent.SelfUpdate` at
`MlsConversationAdapter.kt:139` and `:141` — and the only `.propose(` in the tree is the
`SerializedMlsConversationAdapter` wrapper forwarding to a delegate that nothing constructs. An Add advances the epoch,
so the *key schedule* ratchets; it does not evict the attacker, who still holds a leaf inside the new epoch. So the
post-compromise window is presently bounded by membership churn and by the last-resort `reboot` recovery of ADR 0078
(P04-059, and P04-065 forbids any automatic external rejoin), **not** by a self-update the group can require.

ADR 0078 §3 therefore states a cadence ("at least every **7 days** while the device is active, and **immediately** after
a last-resort join or suspected compromise") that nothing in the tree enforces. The ADR is not edited to match the
code: the gap is opened as **P04-068** and this sentence is the record that it was open when this page was written.

## The update round trip

SR-05's wording is the requirement: future communication recovers post-compromise security only after a clean
update/commit round-trip the attacker cannot influence, and FS is not treated as PCS. The round trip is three
obligations, not one:

| Step | Who can do it | Measured state |
| --- | --- | --- |
| Produce an Update (or Remove) proposal | any member's client, through `MlsConversationAdapter.propose` | declared; **0** call sites, no native implementation |
| Bind it into a commit and hand it to the DS | any member permitted by `accept_mls_group_commit`'s checks | the DS orders and stores commits; it does not sign them, and there is no admin/owner concept on that path (P04-012) |
| Merge the commit on every device | each recipient's `apply_existing_group_commit` / merge arms | present, size- and leaf-bounded (150 leaves, P04-030) |

Two consequences follow, and both belong in any claim about group security:

1. A compromised leaf is not out of the group when it is *revoked*: `revoke_mls_device` stops new KeyPackages being
   served and is honoured by every reader, but MLS access follows the tree, so the leaf keeps deriving future epochs
   until a Remove commits (P03-098). Session revocation and epoch eviction are different acts.
2. Until step 1 has a caller, group copy may not promise that a compromised device stops working right away: that is
   post-compromise security, and nothing in the tree delivers it. `tools/verify-product-claims.py` now refuses that
   phrasing in any shipped string file, and the negated form is the required one — the same discipline
   `docs/security/product-claims-policy.md` sets, checked by this page's own gate
   (`tools/verify-group-fs-pcs-limits.py`).

## Layer status

**Layer status.** `gradle`: none for this box — no Kotlin changed, and the `0`/`1` counts above are grep-measured on
the tree, not test results. `cargo`: the suite ran on 2026-11-17 (`36 passed; 0 failed`), and that run is exactly what
shows the *absence* above is not hidden behind an unexecuted test: `operational_policy::tests` exercise the retention
constants, and nothing exercises an update proposal because nothing exists to exercise. `device`: none; what a user
sees when a group refuses a commit is owned by P04-046/P04-049/P04-050. `probe`: no two-account compromised-leaf
experiment was run; the round trip's third row is read from the merge code, not observed.

## What this page does not do

It does not close P04-068, does not change ADR 0078, does not touch code, migrations or the deployed project, and does
not claim that any of the above has been observed running. If the update path gains a caller, re-derive the `MEASURED:`
line, re-read the ADR cadence row, and either retire P04-068 or record why the cadence still differs from the policy.
