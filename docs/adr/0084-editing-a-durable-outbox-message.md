# ADR 0084 — Editing a message whose ciphertext is already durable

- **Status:** **Proposed** — decision not made.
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
The user edits it. The device is now at epoch 15. The edit is sealed at epoch 15 and written as a
**second row** — while the epoch-12 row still exists and is still being retried. The tree states no
rule for that situation.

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

**Not made.** P04-024 stays `[ ]` until this is chosen.
