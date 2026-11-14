# The sweep was blind to three classes — fixed, then demonstrated

## The hole

`tools/registry-invariant-sweep.sql` asks twelve questions. One of them, `deletable_but_referenced`, is the gate that would catch the
worst lifecycle contradiction: an object the lifecycle considers deletable while something still points at it. It asked the question of
**`message_attachments` only**.

Since the reference model covers four other classes — `conversation_group_photo`, `profile_avatar`, `sticker_pack_item`, `dsar_export_job`
— a group photo, an avatar or a sticker sitting in `deletion_eligible` **while its holder row still existed** would have passed this check
at zero. The check would have reported "fine" for exactly the classes whose references had just been introduced. A check that cannot fail
is not a gate.

## The fix

`deletable_but_referenced` now asks the **reference table**, which is the authority for every retained class. The old message-level
question is **kept as a separate line**, `deletable_but_linked_by_message`, scoped to objects with **no** reference row:

| check | what it can see |
| --- | --- |
| `deletable_but_referenced` | any reference, any class — the general invariant |
| `deletable_but_linked_by_message` | a message names a deletable object and there is **no reference row for it** — a *capture* failure, which the first check cannot see |

Replacing one with the other would have looked like strictly more coverage while quietly losing a different question.

## The demonstration (a check that cannot fail is not a gate)

`tools/retention-tests/registry-invariant-sweep.test.mjs` lifts both checks **out of the sweep file** and runs them over rows built to
make each fire: a group photo, an avatar and a sticker in deletion states, all referenced; one sticker unreferenced; one uploaded object
referenced; one message-linked deletable object with no reference row.

| assertion | result |
| --- | --- |
| the new check counts the three classes | **3** |
| the message check counts only the reference-less link | **1** |
| the **old** formulation, verbatim from commit `05c99c7`, counts | **1** |
| so the new check sees two rows the old one could not | **2** |
| after cleaning the references, both return to zero | **0 / 0** |

14/14 checks pass. The old formulation's own number is asserted, so the hole is demonstrated rather than described.

## The live run, after the fix (2026-11-11, read-only)

| check | value |
| --- | --- |
| `total_objects` | 49 |
| `dangling_references` | 0 |
| `dangling_thumbnails` | 0 |
| `uploaded_but_absent` | **5** |
| `confirmed_but_present` | 0 |
| `deletable_but_referenced` (new) | 0 |
| `deletable_but_linked_by_message` (kept) | 0 |
| `expired_reservations` | 0 |
| `queued_backlog` | 0 |
| `unregistered_storage_rows` | 0 |
| `policy_violation_positions` | 0 |
| `stale_export_references` | 0 |

The five `uploaded_but_absent` rows, broken down: **4 sticker** tombstones (bytes erased by the old client — the population AUDIT-164
measured) and **1 `dsar_export`**. None of them is new, and none can be resolved by a policy: they wait for the worker under the closed
gates. They are the honest backlog, not a regression.

## One trap worth recording

The first live run of the sweep was sent with a typo — `'d sar_export_job'` instead of `'dsar_export_job'` — and returned **0**. A zero
from a predicate that can never match is not a measurement; it is the absence of one. The check was re-run with the correct class name and
returned 0 again, this time because there are **no `dsar_export_job` reference rows at all**, which is a fact the second query established
explicitly. The repository file was never affected; only the ad-hoc query was.

## What this does not do

It does not delete, mark or queue anything, does not touch the worker, and does not close P06-038's forward half — the `dsar_export` row
above stays until that migration exists.
