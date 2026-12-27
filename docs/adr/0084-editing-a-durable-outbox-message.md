# ADR 0084 — Editing a message whose ciphertext is already durable

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.


- **Status:** **Accepted** — option A, decided 2026-11-17.
- **Date:** 2026-11-17
- **Boxes affected:** P04-024 (closes on this decision, not on code)
- **Evidence:** `docs/security/mls-reecryption-after-durable-ciphertext.md`,
  `tools/verify-mls-reecryption-after-durable-ciphertext.py` (8 figures, 12 pins, 49 mutation cases)

## The question

P04-024 forbids re-encrypting a message under a new epoch once its exact ciphertext has entered the
durable outbox. The acceptance — *"unknown delivery uses confirmation/retry of the same bytes"* —
**holds structurally**, three independent ways:

- the durable MLS envelope is written at exactly **3** sites and cleared at **0**;
- the atomic commit refuses a disagreeing envelope in both the forward and the recovery path;
- a retry hands the sender an empty plaintext, so there is nothing left to seal.

None of that is a check that could be forgotten. It is a property of the write path.

**And a reader checking only the acceptance would tick this box today — wrongly.** The edit path is
not covered by any of it:

| site | what it does |
|---|---|
| `OfflineFirstMessageRepository.kt:915` | saves an edited message |
| `OfflineFirstMessageRepository.kt:941` | same, second branch |
| `OfflineFirstMessageRepository.kt:951` | takes the epoch that is current **at save time** |

So: A sends a message at epoch 12. It becomes durable. The network is gone, so delivery is unknown.
The user edits it. The device is now at epoch 15.

**Corrected while implementing this:** the edit does *not* write a second row.
`editGroupEncrypted` calls `remote.editGroupEncryptedMessage(messageId = ...)`, so the same message
keeps one row. What it does do is **re-seal**: the envelope the outbox is holding is replaced by one
sealed at epoch 15, while `OutboxWriter` still holds the epoch-12 envelope for retry. Two envelopes
for one row, and the retry path no longer sends the bytes it sealed.

This is not a leak. It is an unanswered question about which of two rows is the message.

## Options

### A — An unconfirmed message may not be edited

The edit control is disabled from the moment the ciphertext is durable until delivery is confirmed.
The user sees the message as sending, and cannot change it.

- **Costs:** a message stuck behind a dead network cannot be corrected. On a device that has been
  offline for an hour, that is a long time to be unable to fix a typo.
- **Buys:** exactly one row per logical message, always. No reconciliation code, no ambiguity.
- **Closes P04-024?** Yes, with no further code: the edit path stops being reachable after the
  durability point.

### B — The first durable row is authoritative; later edits supersede it explicitly

An edit after the durability point writes a new row carrying `supersedes_message_id` (or reuses the
existing `supersedes_seq` shape from `20270118131700_mls_group_commit_sequence.sql`), and the earlier
row is retired when the new one is confirmed. Until then both exist and both may be delivered.

- **Costs:** the recipient can receive the original **and** the edit — in either order — so the reader
  must resolve which is current. That is a client-side ordering rule that does not exist today.
  It also means one logical message occupies two epochs, which is the thing P04-024 exists to avoid.
- **Buys:** editing works offline.
- **Closes P04-024?** Only once the supersede rule exists on both sides. This is the more expensive
  option by a wide margin, and it weakens the invariant the box was written to protect.

### C — An unconfirmed message may be edited, and the edit **replaces** the durable row in place

The outbox row is rewritten, and the epoch recorded with it stays the epoch the ciphertext was sealed
at — not the current one. The message keeps saying what it said, and stays at one epoch.

- **Costs:** the plaintext changes but the ciphertext does not, which is impossible: MLS seals
  plaintext. Replacing the row necessarily means re-sealing, which means a new epoch. **C cannot be
  implemented as written** — it is listed so that it is visibly not an option rather than being
  silently assumed.

## Recommendation

**A**, if the owner values the invariant over offline editing. It costs a disabled control and closes
the box with no new reconciliation logic.

**B** if offline editing is a product requirement. It is real work and it should be its own box, not a
side effect of P04-024.

**C** is not viable.

## What stays true under every option

The three structural guarantees above are unchanged by this decision. Whatever is chosen, an
already-durable ciphertext is never re-sealed by the retry path. The question is only what an **edit**
is allowed to do — a different code path that the box's acceptance never covered.

## Decision

**Option A — taken 2026-11-17.**

An unconfirmed message may not be edited. `OfflineFirstMessageRepository.editMessage` refuses a
sealed row whose client id is still in the durable outbox and returns `MessageError.ActionNotAllowed`.

The choice over B: B needs a client-side ordering rule that does not exist (the recipient may get the
original and the edit in either order) and it puts one logical message in two epochs, which is the
thing P04-024 exists to prevent. A costs a disabled edit control on an unconfirmed message and closes
the hole with no new reconciliation state.

**Un-compiled.** This environment has no JDK and no Kotlin toolchain, so neither the change nor its
two tests were compiled or run. The changed code is `OfflineFirstMessageRepository.kt` around `:832`
(the refusal) and `:1481` (`isAwaitingDurableDelivery`). Risk: the two existing edit tests
(`editingUpdatesTheStoredMessage`, the reply/edit test at `:1651`) run with an empty outbox and are
expected to be unaffected; that expectation is unverified here.
