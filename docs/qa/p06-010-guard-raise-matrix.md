# The MC032 raise matrix — which of the eleven are reachable, measured

- **Roadmap:** P06-010 (typed failure at the commit boundary). Eleven raises carry `MC032` after `20270118123200`. One was probed
  before; this page asks which of the *others* a client can ever see.
- **Method:** live project, gate `attachment_reference_guard_enabled = 'true'` (checked, not assumed), probes inside transactions
  that end in an exception, so nothing persisted. Three triggers are involved, and the order they fire in is the whole answer.

## 1. The three writers on the path, in order

| step | function | what it does |
| --- | --- | --- |
| AFTER INSERT | `capture_message_attachment_reference` | **registers the object** (`register_attachment_object`), then `attach_object_reference` |
| — | `register_attachment_object` | idempotent; **refuses a path already in a deletion or held state** |
| — | `attach_object_reference` | promotes a reservation with confirmed bytes, inserts the reference, **refuses an unconfirmed reservation** |
| deferred constraint | `enforce_message_attachment_registration` | re-checks everything at commit |

## 2. Measured

| diagnosis | observed on a normal insert |
| --- | --- |
| `register_attachment_object: path is in a deletion or held state` | **`P0001`** — reachable, and **untyped** before `20270118123500` |
| `attach_object_reference: upload_not_confirmed (message_attachment)` | **`MC032`** — reachable |
| `attachment guard: upload_not_confirmed (message_attachment)` | **`MC032`** — reachable at the deferred guard |
| `attachment guard: deletable_state (…)` | **shadowed**: registration refuses first, with the `P0001` above |
| `attachment guard: not_uploaded (…)` | **shadowed**: `attach_object_reference` refuses a reservation first |
| `attachment guard: missing_registry (…)` | **shadowed**: the capture trigger registers the object before the guard runs |
| `attachment guard: missing_reference (…)` | **shadowed**: the capture trigger attaches the reference itself |
| the five `_thumbnail` variants | same structure, **not separately probed** |

## 3. What that means

**The guard is defence in depth, not the first line.** Four of its five diagnoses cannot fire for a row written through the normal
insert path, because the capture trigger has already done the work or refused it. They stay live for writers that bypass the trigger —
backfills, `session_replication_role = replica`, a row deleted between insert and commit — which is exactly why they should stay.

**The reachable set is three messages, and one of them was untyped.** That one is not an edge case: *"this path is in a deletion or
held state"* is what a user hits when the object they reserved moved into cleanup while they were retrying — the situation P06-011
exists for. A client that maps `MC032` and falls back to a generic message for everything else would show the wrong thing in the most
likely failure.

**Fixed forward, not retroactively:** `20270118123500_held_path_error_code.sql` types both occurrences of that raise (the idempotent
return and the lost-race re-read) and changes nothing else — proven by stripping the clauses and diffing against `20270118121100`.
The `... are required` raise stays untyped on purpose: a programming error in a caller is not something a user can act on.

## 4. What is not established

- The probe ran as `postgres` with `set constraints all immediate`. A real client reaches the same code paths, but the deferred
  trigger's timing differs by one transaction boundary, which is what makes `missing_registry` and `missing_reference` reachable in
  theory and not in practice.
- The thumbnail variants were reasoned about, not measured. Saying so is cheaper than being wrong about them later.
- The gate is **on** today. With it off, none of these fire at all — including the two that protect message integrity — so the matrix
  describes one configuration, not every one.

## 5. Post-deploy (ledger 109)

`20270118123500` deployed; the function's `prosrc` contains the typed clause. The same two probes, re-run against the live database:

| probe | before | after |
| --- | --- | --- |
| held-path refusal | `P0001: register_attachment_object: path is in a deletion or held state` | **`MC032: register_attachment_object: path is in a deletion or held state`** |
| a fresh path with no confirmed bytes | `MC032: attach_object_reference: upload_not_confirmed` | unchanged |

Both ran inside a transaction that ended in an exception, so nothing persisted. **Every refusal a client can reach through the normal
insert path now carries `MC032`** — the matrix's three reachable messages, all typed, with the diagnosis still in the prose.
