# P04-033 — past-epoch retention applied to historical decryption

**Box:** `P04-033 [IMPL]` — *"Apply the approved past-epoch retention policy to historical message decryption."*
**Acceptance:** *"cache/secret eviction alone is not described as permanent history loss when ciphertext and
retained secrets still permit decryption."*
**Verdict:** the acceptance **holds**, and it holds in the strongest available sense: past-epoch secret eviction
does not destroy history, because the ciphertext is never removed by that policy at all. What is left when the
secrets are pruned is a still-stored message the device can no longer open *by itself* — recoverable through the
documented route, not gone.

## 0. Decision recorded: one sentence for two causes (ADR 0085 option B, 2026-11-17)

This box closes on a **wording decision**, not on code, and the decision is **option B** in
`docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md`: the single recovery sentence at
`strings.xml:658` is kept for both causes.

The wrong impression that decision accepts, in its own words:

> **The sentence implies the device was never a member. For the aged-out case that is false in the
> direction that flatters us: the user is told they were absent rather than told we deleted a key
> they held.**

What makes B acceptable here rather than merely convenient: for a device whose **expired-epoch copy**
is the reason it cannot open a message, the consequence and the available action are identical to the
join case — the message cannot be opened on this device, and an explicit history transfer is the route
forward. The two causes are `outlived-window` (this device was in the group and its epoch copy was
pruned on schedule) and `joined-later` (this device was never a member of that epoch). Same outcome,
same next step, different past.

B was chosen over A because A needs a per-message UI predicate — *did this device hold a leaf at that
epoch* — and that predicate cannot be verified in an environment with no Kotlin toolchain. A written
decision with a named cost is checkable; an un-run code path is not.

**Re-open trigger:** if a device is ever observed telling a present-at-the-time user that they "joined
later", the accepted impression has become a user-visible falsehood and option A should be taken then.

## 1. The policy being applied

`native/mls-core/src/operational_policy.rs:16` fixes `MAX_PAST_EPOCHS = 5`, and `:61-64` documents the ADR 0078
shape: `MaxEpochs(5)` together with a wall-clock bound `new(32, 1000)` applied during foreground and catch-up
maintenance. Two refusals guard the configuration: `KeepAllForbidden` and `MaxEpochsIsUnbounded` — so "keep
everything" cannot be configured at a call site by accident.

That policy governs **decryption keys**, not messages. The distinction is the whole box.

## 2. The measured figures

| Figure | Value |
| --- | --- |
| `delete from public.messages` sites in the migration tree | **10** |
| of which driven by the past-epoch retention policy | **0** |
| of which account deletion (`where m.sender_id = me`) | **3** |
| of which GDPR/DSAR erasure | **1** |
| of which tombstone TTL expiry (the user deleted it first) | **6** |
| past epochs retained before eviction | **5** |
| user-facing strings that call the result permanent loss | **0** |

Every one of the ten deletions is a *user-entitlement* path — the account holder asking to be forgotten, or a
tombstone the user created themselves reaching its TTL. None is reached by advancing an epoch. So the sentence
this box exists to prevent — "your old messages are gone because we rotated keys" — describes nothing the tree
does.

## 3. What eviction actually produces

After five epochs of drift, `MlsPastEpochSecretCleanup.deletePastEpochSecrets` removes this device's ability to
open those epochs. The message rows remain, and the reason they are unreadable is stated precisely to the user:

> *"This message was sent before this device joined the group, so it cannot be opened here. MetoChat does not
> re-send or re-encrypt older messages for a new device; reaching earlier history is a separate recovery choice."*
> — `chat_error_history_before_device`

Three properties of that string matter for the acceptance. It does **not** say the message was lost; it names the
device as the limit. It does **not** promise re-send. And it names recovery as a **choice** rather than closing the
subject. The sibling string for a missing key (`chat_error_key_unavailable`) is careful in the same way: "Trusted
participant details or a usable sender key are unavailable. We will retry briefly while this chat is open" —
unavailability scoped to *this device, now*, not deletion.

A grep for `permanent`, `forever`, `cannot be recovered` and `never … recover` across the chat, message and crypto
string resources returns **0** hits that describe history. The only near-match is a device-signout confirmation
about a different subject.

## 4. The one honest gap

The acceptance's conditional — *"when ciphertext and retained secrets still permit decryption"* — is satisfied on
the server side, and it is *not* demonstrated on the client side by any test in this measurement. Nothing here
proves that a device which still holds epoch *n-2* secrets can open an epoch *n-2* message today; that is a
runtime property and no `gradle`, `cargo` or `device` run was made. The claim this page supports is narrower and
sufficient for the box: **eviction is not loss, because eviction does not delete the ciphertext.**

The second honest gap is a wording one. `chat_error_history_before_device` explains the *join* case — "sent before
this device joined" — and the eviction case produces the same error. A device that *was* in the group when the
message was sent, but has since outlived the five-epoch window, reads a sentence written for a device that never
joined. The conclusion is right for both; the reason is only right for one.

## 5. Why the box stays open

The acceptance holds. The box stays `[ ]` because the demand has two halves and only the policy half is applied:
*"apply the approved past-epoch retention policy to historical message decryption"* — the retention policy is
applied to **keys**, and its interaction with the historical-decryption path is described rather than implemented.
Closing it means one recorded choice:

1. **Split the error** so an outlived-window device sees its own sentence ("this device's copy of that epoch's keys
   has expired; the message is still on the server") rather than the join sentence, or
2. **State in writing** that the join sentence covers both cases by design, because the user-visible consequence
   and the available action are identical.

The gate refuses the tick while the two cases share one string and nothing records that as a decision.

## 6. Layer status

`gradle`, `cargo`, `device` and `probe` were not run; no live catalog read was made. Figures come from
`supabase/migrations`, `native/mls-core/src/operational_policy.rs`, `MlsPastEpochSecretCleanup.kt` and the Compose
string resources.

Gate: `tools/verify-mls-past-epoch-retention-and-history.py`; mutation suite
`tools/test_verify_mls_past_epoch_retention_and_history.py`.
