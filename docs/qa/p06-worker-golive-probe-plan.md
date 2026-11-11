# P06-024 worker go-live — pre-registered probe plan

**Status:** plan only. Nothing here has been executed. The worker knob is `false`, no cron job calls it, and no
object has ever been erased through it.

**Why this document exists.** Three migrations on 2026-11-11 (95, 96, 97) removed every SQL erasure path from this
project and replaced each with a `deletion_eligible` transition. The ratchet in `tools/verify-storage-erasure.py` is
now empty. That means the erasure claim this audit has been chasing no longer fails because SQL destroys the
evidence — it fails because **the thing that erases has never run**. This is the plan for making it run, once, in a
way whose outcome cannot be reinterpreted afterwards.

Expected values are written down **before** the run for the same reason probes L, M and N had theirs: a result that
is interpreted after the fact is not evidence.

---

## 1. Preconditions — verified 2026-11-11, read-only

| # | Precondition | Evidence |
|---|---|---|
| 1 | Three migrations deployed and read back | ledger **97**, head `20270118122300`; `delete_account` `cb5d8ab8…`, `reconcile_user_data_export_jobs` `d24448a9…`, `purge_expired_link_previews` `4bbdbbee…`, each byte-identical to its committed body |
| 2 | No SQL path erases a Storage object | ratchet **OK — 184 functions, 0 known-unsafe baselined** |
| 3 | `pg_cron` available and running | `pg_cron 1.6.4`, **3** jobs, **29 511** historical runs (`retention-daily`, presence, device sessions) |
| 4 | `pg_net` available for outbound HTTP | `pg_net 0.20.4` |
| 5 | Worker deployed | `delete-queued-attachments`, **version 2**, `ACTIVE`, `verify_jwt: false`, `ezbr_sha256 1a01a838…` |
| 6 | Worker secret present | `ATTACHMENT_DELETION_WORKER_SECRET` exists, stored as a 64-hex digest `ee5437d2…` — the value is never read or written by this audit |
| 7 | Claim RPC works and is closed | `claim_queued_attachment_deletions(5)` → `worker_enabled: false`, `claimed: 0`, `reason: knob_closed`, `storage_api_called: false` |
| 8 | Queue state | `deletion_eligible` **0**; `deletion_queued` **1** (stuck since the 2026-11-11 probe); registry **25**, catalog **37**; knobs `worker`, `marking`, `orphan_cleanup` all `false` |

## 2. The blocking gap this plan found

**Nothing can call the worker with credentials yet.** The function has `verify_jwt: false` and authorises itself
with a custom header carrying `ATTACHMENT_DELETION_WORKER_SECRET`. A `pg_cron` job can only make an HTTP call through
`pg_net`, and `pg_net` needs that header value **from inside the database**. Writing it into a migration is
forbidden (secrets never enter the repository or a migration), and it is not in `retention_config`.

So scheduling is blocked on a decision, not on code:

| Option | How the secret reaches the call | Trade-off |
|---|---|---|
| **A — Vault (recommended)** | Store the secret in Supabase Vault; a `security definer` function `public.invoke_attachment_deletion_worker()` reads `vault.decrypted_secrets` at call time and posts with `net.http_post`. Cron schedules the function, never the URL. | The secret is encrypted at rest and never in a file. Adds one function whose body is a policy surface of its own, and vault reads are privileged — the function must be `service_role`-only and must not return the header. |
| **B — service_role JWT** | Re-enable `verify_jwt` and let cron send a `service_role` key from the same vault mechanism. | Moves the authorisation from a dedicated worker secret to the most powerful key in the project, spread to one more place. Worse. |
| **C — manual invocation** | No schedule; the owner runs the function when they choose. | Honest and zero new privilege, but "retention" then depends on a human remembering. Acceptable for the *first* run — see Stage A0. |

This audit recommends **A**, preceded by **A0**: run the worker manually with the knob closed exactly once, so the
HTTP path, the secret and the response text are proven before any scheduling exists.

## 3. One thing to do before any of it: redeploy the worker

The deployed function is **version 2**, which predates **P06-059**. It still emits
`outcome_semantics_observed: false` with a note saying the live Storage API statuses have "not been observed yet" —
a sentence probe N proved false on 2026-11-11 (200 for success, 400 for not-found).

Running the erasure probe against v2 would mean the very first recorded erasure comes with a response claiming its
own statuses are unknown. Redeploy to **version 3** first; the change is response text only, no worker behaviour.

## 4. Staged probe, with pre-registered expectations

Each stage is separately approvable and separately abortable. **Stop after any stage whose observed result differs
from the expectation** — a mismatch is a finding, not a step to retry.

### Stage A0 — manual invocation, knob closed (proves: HTTP path, auth, response text)

*Invoke:* the deployed function with `{ "batch_limit": 5 }` and the worker secret header, `retention_attachment_worker_enabled = 'false'`.

| Field | Expected |
|---|---|
| `worker_enabled` | `false` |
| `claimed` | `0` |
| `reason` | `knob_closed` |
| `storage_api_called` | `false` |
| `storage_objects_written` | `0` |
| registry `deletion_eligible` before / after | `0` / `0` |
| catalog rows before / after | `37` / `37` |

Fail if: any claim, any Storage API call, any count moves, or the response asserts the statuses are unobserved
(that last one is P06-059 showing itself).

### Stage B — schedule, knob still closed (proves: cron + secret delivery, and that scheduling erases nothing)

Apply the reviewed migration for option A (**or** schedule with option A0's manual path and skip this stage).

| Field | Expected |
|---|---|
| cron job exists with the intended schedule | `1` job, name as reviewed |
| first runs recorded | `cron.job_run_details` shows the job, `status = 'succeeded'` |
| worker responses | `worker_enabled: false`, `claimed: 0`, `reason: knob_closed` |
| catalog / registry / `deletion_eligible` | unchanged: `37` / `25` / `0` |

Fail if: the job runs and any count moves, the job cannot authenticate, or the schedule fires more often than
reviewed.

### Stage C — open the knob with an empty queue (proves: enablement alone erases nothing)

Set `retention_attachment_worker_enabled = 'true'`. The queue is empty, so this should be a no-op that nonetheless
travels the whole path.

| Field | Expected |
|---|---|
| `worker_enabled` | `true` |
| `claimed` | `0` |
| `examined` | `0` (or `1` if the stuck `deletion_queued` row is examined — it must not be claimed) |
| `storage_api_called` | `false` |
| catalog / `deletion_eligible` / `deletion_confirmed` | `37` / `0` / `1` (the existing fixture) |

Fail if: the stuck `deletion_queued` row is claimed, or anything is deleted.

### Stage D — the actual erasure (proves: bytes leave Storage, and the result is recorded)

This is the only stage that deletes anything, and it needs a candidate. Two admissible sources:

1. **Marking path** — open `retention_attachment_marking_enabled`, let `retention_run()` mark genuinely unreferenced
   uploads, then let the worker claim them.
2. **Owner-chosen fixture** — the owner places one throwaway object and one registry row and marks it
   `deletion_eligible`.

Pre-registered expectation, per claimed object:

| Field | Expected |
|---|---|
| `claimed` | equals the number marked |
| `processed` | equals `claimed` |
| `confirmed` + `missing` + `failed` | equals `processed`, and `outcomes_not_recorded = 0` |
| `storage_objects_written` / `registry_rows_deleted` | `0` / `0` — the worker must never write the catalog or delete registry rows |
| registry row after `confirmed` | `deleted_confirmed`, `deletion_confirmed_at` not null, `physical_state = 'confirmed'` |
| registry row after `missing` | **still `deletion_queued`**, `physical_state = 'missing'` (ADR 0070 leaves the permanent-failure decision open — this is correct, not a bug) |
| catalog row for the erased object | **gone** (deleted by the Storage API, not by SQL) |
| `retention_run_log` | still receives **no** worker row (P06-033's hard-zero counters) |

Fail if: `outcomes_not_recorded > 0`, a confirmed outcome lacks `deletion_confirmed_at`, a `missing` row is promoted
to `deleted_confirmed`, the worker writes `storage.objects` or deletes a registry row, or the claimed and processed
counts disagree.

### Stage E — close

Return `retention_attachment_worker_enabled` to `'false'` unless the owner decides to leave the path live, and
record which of Stages A0–D the evidence covers. **P06-036, P06-038 and P06-061 each become closable only to the
extent Stage D happened**: 036 and 038 require a recorded physical result; 061 requires the path to exist, which
Stages A0–C already show.

## 5. Known limits to state with any result

* **No lease recovery (P06-027).** A crash between claim and record strands a row in `deletion_queued` forever —
  one has been stuck since 2026-11-11 and Stage C must not claim it. No retry, no backoff, no dead-letter.
* **`object_generation` is `NULL` everywhere (P06-034).** The delete is not conditional on a generation, so a
  path reused between claim and delete would delete the wrong object. Path reuse is forbidden by the registry's
  unique constraint, which mitigates but does not eliminate this.
* **`missing` never completes.** Rows stay `deletion_queued`; repeated sweeps skip them.
* **The journal is not drained** (`registry_only` scope decision), so `storage_deletion_journal` keeps
  `physical_state = 'unknown'` regardless of what the worker does.
* **19 unregistered objects** are not reachable by any worker path; their disposition is still the owner's.

## 6. What this plan deliberately does not claim

Running Stage D once proves that one object was erased through the Storage API and that its result was recorded. It
does not prove that every future object will be, and it does not turn any remaining `deletion_queued` row into a
confirmed erasure. The gate line stays as it is: **"This is NOT a claim that erasure works."**

---

**Prepared 2026-11-11. Owner decision required before Stage A0.**
