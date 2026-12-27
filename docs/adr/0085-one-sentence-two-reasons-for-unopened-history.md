# ADR 0085 — One recovery sentence for two different reasons a message cannot be opened

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** **Accepted** — option B, decided 2026-11-17.
- **Date:** 2026-11-17
- **Boxes affected:** P04-033 (closes on this decision, not on code)
- **Evidence:** roadmap P04-033 measurement, 2026-11-17

## The question

P04-033's acceptance is about *wording*, not behaviour:

> cache/secret eviction alone is not described as permanent history loss when ciphertext and retained
> secrets still permit decryption.

The behaviour already holds, and it holds for a reason worth stating plainly: **retention governs
keys, never rows.**

- `native/mls-core/src/operational_policy.rs:16` fixes `MAX_PAST_EPOCHS = 5`, paired at `:61-64` with
  the wall-clock bound `new(32, 1000)`.
- Two refusals (`KeepAllForbidden`, `MaxEpochsIsUnbounded`) stop unbounded retention being configured
  at a call site at all.
- The tree has **10** `delete from public.messages` sites and **0** of them is epoch-driven: 3 account
  deletion, 1 GDPR/DSAR erasure, 6 tombstone TTL expiry for a message the user deleted.
- **0** user-facing strings describe expired history as permanent loss.

So *"we rotated keys, your history is gone"* describes nothing the tree does. The acceptance holds.

**What does not hold is the sentence the user actually reads.** This one string carries two
different causes:

`feature/chat/impl/src/commonMain/composeResources/values/strings.xml:658`
> This message was sent before this device joined the group, so it cannot be opened here. MetoChat
> does not re-send or re-encrypt older messages for a new device; reaching earlier history is a
> separate recovery choice.

It is shown for a message the device **never had keys for** (joined later) *and* — as far as the box's
note can tell — for a message whose epoch secrets were **evicted after retention** (the device was
there and the keys aged out). Those are different facts:

| situation | what is true | can it be recovered? |
|---|---|---|
| device joined after the message | the device was never a member of that epoch | yes, by an explicit history transfer |
| epoch secrets aged out past `MAX_PAST_EPOCHS` | the device **was** a member; the keys were deleted on schedule | yes, by the same transfer, but the *cause* is our retention policy |

The first says *"you were not there."* The second says *"you were there, and we deleted the key."* The
second is the one P04-033 is about, and merging it into the first is how *"we rotated keys, your
history is gone"* would sneak back in — not as a lie, but as a sentence that is vague enough to cover
it.

## Options

### A — Split the string into two

Two strings, chosen by whether the device held a credential for that epoch:

- *"This message was sent before this device joined the group…"* (unchanged)
- *"This message was sent while this device was in the group, but its key has since been removed by the
  retention policy. Earlier history can be recovered by an explicit transfer."*

- **Costs:** the UI needs to know which case it is in. That is one predicate — did this device hold a
  leaf at that epoch — which the client already tracks for the credential pins (`P04-034`).
- **Buys:** the retention policy is named as a policy, not hidden inside a join fact. A user who was
  present is not told they were absent.
- **Risk:** if the predicate is wrong, a user is told the wrong one of two true things. Both are
  "cannot open"; only the explanation differs.

### B — Record in writing that one sentence covers both

Keep the string, and add a line to the evidence page stating that the join sentence is deliberately
used for both causes because **the consequence and the available action are identical**.

- **Costs:** the sentence continues to imply the device was never a member. For the aged-out case that
  is false, and it is false in the direction that flatters us: the user is told they were absent rather
  than told we deleted a key they held.
- **Buys:** no code, no new predicate, no new string to translate. The decision is recorded where the
  box's evidence lives.
- **Honest only if** the page says so in those words. "It covers both" without naming which false
  impression it creates is not a decision, it is a deferral.

## Recommendation

**A**, because the distinction is cheap here (one predicate, already tracked) and because the whole
point of P04-033 is that our retention policy must be visible as a policy rather than absorbed into
"you weren't there".

**B** is defensible and much cheaper, **but only with the sentence written down that says which wrong
impression it accepts**. If B is chosen and the page says less than that, the box should stay open.

## What stays true under either option

No string in the tree describes expired history as permanent loss — **0**, measured. The retention
limit continues to govern keys and never rows: **10** message-delete sites, **0** epoch-driven. This
decision is about the explanation, not the behaviour.

## Decision

**Option B — taken 2026-11-17, with the condition this ADR attached to it.**

The join sentence is kept for both causes, and the wrong impression it accepts is recorded here in
those words, because B is only honest if it says so:

> **The sentence implies the device was never a member. For the aged-out case that is false in the
> direction that flatters us: the user is told they were absent rather than told we deleted a key
> they held.**

The reason B is still the right choice: option A needs a UI predicate — *did this device hold a leaf
at that epoch* — chosen and rendered per message. That predicate is not verifiable in this
environment (no Kotlin toolchain), and shipping an un-compiled string-selection path would trade a
known vague sentence for an unknown wrong one. B is a written decision with a named cost; A would be
an un-run code path.

**What B does not do:** it does not claim the sentence is accurate for both cases, and it does not
close the question of whether the UI should later distinguish them. That is P04-033's wording
decision discharged; distinguishing the two remains open work if it is ever wanted.

**Re-open trigger:** if a device is ever observed telling a present-at-the-time user that they
"joined later", B's recorded impression has become a user-visible falsehood and option A should be
taken then.
