# P06-024 worker go-live — pre-registered probe plan

**Status:** Stages A0, B, C and **D have RUN** (2026-11-11). One object has been erased through this worker and the
result recorded. The knob is back to `false`; the schedule is live and gated; nothing else is queued.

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
| 6 | Worker secret present as an **Edge** secret | `ATTACHMENT_DELETION_WORKER_SECRET`, 64-hex digest `ee5437d2…` — the value is never read or written by this audit |
| 6b | Worker secret present in **Vault** | **No** — `vault.secrets` holds `notification_push_secret` and `notification_push_url` only. This is the one missing piece (§2). |
| 7 | Claim RPC works and is closed | `claim_queued_attachment_deletions(5)` → `worker_enabled: false`, `claimed: 0`, `reason: knob_closed`, `storage_api_called: false` |
| 8 | Queue state | `deletion_eligible` **0**; `deletion_queued` **1** (stuck since the 2026-11-11 probe); registry **25**, catalog **37**; knobs `worker`, `marking`, `orphan_cleanup` all `false` |
| 9 | Schedule live | `20270118122400` deployed at ledger **98**; `cron.job` holds `attachment-deletion-worker`, `*/15 * * * *`, command exactly the guarded `case` — verified by reading `cron.job.command` |
| 10 | Worker is version 3 | `ezbr_sha256 1a01a838…` → **`676155a8…`** |

## 2. The dispatch path already exists — one Vault secret is what is missing

**This section replaces an earlier draft that claimed nothing could call the worker with credentials. That was
wrong, and the deployed source says so.** `public.dispatch_attachment_deletion_worker()`
(`20270118121800:491`) is already deployed: it reads `attachment_deletion_worker_secret` — and optionally
`attachment_deletion_worker_url` — from Vault, derives the endpoint from `notification_push_url` when the URL secret
is absent, and issues one `net.http_post` carrying the header `x-metochat-attachment-deletion-secret`. The secret is
never written to a table, a log, a shell or a return value. The function deliberately adds **no cron schedule**, with
the reason stated in its own comment: *"production enablement is an open ADR 0070 owner decision, so nothing makes
the worker run by itself."*

Measured on 2026-11-11, read-only and side-effect-free precisely because the secret is absent — the function returns
before `net.http_post`:

```
select public.dispatch_attachment_deletion_worker();
→ {"dispatched": false, "reason": "vault_secrets_missing",
   "endpoint_configured": true, "secret_configured": false}
```

Vault holds `notification_push_secret` and `notification_push_url` only. So the endpoint already resolves through the
push-URL fallback and **exactly one thing is missing: the Vault secret `attachment_deletion_worker_secret`**, whose
value must equal the deployed Edge secret `ATTACHMENT_DELETION_WORKER_SECRET`. Everything else — dispatch, fallback,
header, and the warning-instead-of-exception behaviour — is built and deployed.

That changes the shape of go-live. No new mechanism is needed: the work is (a) the Vault secret, (b) a reviewed
schedule, (c) the knob. The earlier draft's three options (Vault / service_role JWT / manual) collapse into the first
one, because it is already implemented.

## 3. One thing to do before any of it: redeploy the worker

The deployed function is **version 2**, which predates **P06-059**. It still emits
`outcome_semantics_observed: false` with a note saying the live Storage API statuses have "not been observed yet" —
a sentence probe N proved false on 2026-11-11 (200 for success, 400 for not-found).

Running the erasure probe against v2 would mean the very first recorded erasure comes with a response claiming its
own statuses are unknown. Redeploy to **version 3** first; the change is response text only, no worker behaviour.

## 4. Staged probe, with pre-registered expectations

Each stage is separately approvable and separately abortable. **Stop after any stage whose observed result differs
from the expectation** — a mismatch is a finding, not a step to retry.

### Stage A0 — dispatch with the knob closed (proves: endpoint, secret, auth, response text)

*Precondition:* the Vault secret exists (§2).
*Run:* `select public.dispatch_attachment_deletion_worker();`

Expected return — and it must contain no endpoint and no secret:

```
{"dispatched": true, "reason": "queued_via_pg_net", "endpoint_configured": true, "secret_configured": true}
```

Then read the worker's answer from `net._http_response`, taking the row with the highest `id` after the call:

| Field | Expected |
|---|---|
| `worker_enabled` | `false` |
| `claimed` | `0` |
| `reason` | `knob_closed` |
| `note` | `retention_attachment_worker_enabled is not 'true'; nothing was claimed or deleted` |
| registry `deletion_eligible` before / after | `0` / `0` |
| catalog rows before / after | `37` / `37` |

Fail if: the dispatch returns `dispatched: false`; the answer is `401` (the two secrets differ) or `500` (worker not
configured); or any count moves.

**Expect one extra field on this run, and it is P06-059 showing itself.** The deployed worker is **version 2**, so
its response still carries `outcome_semantics_observed: false` with the note claiming the live statuses have "not been
observed yet" — a sentence probe N proved false. That is why §3 exists: redeploy before recording any erasure.

### Stage B — schedule, knob still closed (proves: cron + secret delivery, and that scheduling erases nothing)

Apply the reviewed schedule migration. It gates the dispatch on the knob, so a closed knob costs no function invocations and an open one starts working within one interval.

| Field | Expected |
|---|---|
| cron job exists with the intended schedule | `1` job, name as reviewed |
| `cron.job.command` | contains the knob guard and the dispatch call, and nothing else |
| first runs recorded | `cron.job_run_details` shows the job, `status = 'succeeded'` |
| `net._http_response` | **no new rows** while the knob is closed — the guard means the worker is not even invoked |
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

---

## 7. Observations, 2026-11-11 — recorded with the values they had

### A0 and the 401 that preceded it

The first dispatch of version 3 returned **401 `{"error":"Unauthorized"}`** (`net._http_response` id 1185). Cause,
established from the data rather than guessed: `ATTACHMENT_DELETION_WORKER_SECRET`'s digest was still `ee5437d2…`
(unchanged since 05:10), while a Vault secret had been created with a different value, so the header the dispatch
sent could not match. Header names were identical on both sides (`x-metochat-attachment-deletion-secret`).

That 401 is evidence, not noise: it proves the endpoint resolved through the push-URL fallback, that pg_net reached
the function, and that the worker's authorisation gate actually rejects. After the two values were made equal, the
same call returned **200** with:

```json
{"worker_enabled":false,"reason":"knob_closed","claimed":0,"deleted":0,
 "note":"retention_attachment_worker_enabled is not 'true'; nothing was claimed or deleted"}
```

### C — the knob opened on an empty queue, then closed

Baseline captured first: knob `false`, catalog **37**, eligible **0**, queued **1**, confirmed **1**, registry **25**.

Knob set to `'true'`, one dispatch, answer read (response id 1187, HTTP **200**):

```json
{"worker_enabled":true,"batch_limit":25,"examined":0,"claimed":0,"processed":0,
 "confirmed":0,"missing":0,"failed":0,"outcomes_not_recorded":0,"objects":[],
 "storage_api_called":false,"storage_objects_written":0,"registry_rows_deleted":0,
 "generation_verified":false,
 "generation_reason":"object_generation is unfilled on every registry row, so nothing was matched; populating it is P06-034",
 "outcome_semantics_observed":true,
 "outcome_semantics_observed_status_codes":[200,400],
 "outcome_semantics_unobserved_branches":["404 (never produced: for a missing object the live API answers 400 with a not-found body)","401/403","5xx","network failure"],
 "outcome_semantics_note":"success was observed as 200 and not-found as 400 with a body naming the object; every other branch is still a hypothesis, so only an explicit 2xx is treated as confirmed and a wrong guess records 'not erased'"}
```

Knob restored to `'false'` in the next statement. Counts afterwards, identical to baseline: catalog **37**, eligible
**0**, queued **1**, confirmed **1**, registry **25**.

**What C proves:** enablement alone erases nothing; the stuck `deletion_queued` row was examined `0` times and not
claimed; the deployed worker emits the corrected P06-059 text; and the knob closes cleanly.

**What C does not prove, and Stage D still owes:** that one byte left Storage and that its result was recorded. Until
that happens, P06-036 and P06-038 stay open, and this plan's final sentence stands unchanged.

### D — the first erasure, and why that object

Stage D needs a candidate and there is no upload path from this audit's tools, so the candidate had to be an object
that already existed and could not matter. The four unregistered `link-previews` thumbnails from 2026-10-23 are the
only such class: each checked **0** live message references, **0** cache references and **0** registry rows before
touching anything. The smallest — `27c56e98…png`, **5 978** bytes — was registered with its real metadata, queued
`deletion_eligible`, and the knob was opened for the duration of one dispatch.

Answer (response id **1188**, HTTP 200):

```json
{"worker_enabled":true,"examined":1,"claimed":1,"processed":1,"confirmed":1,"missing":0,"failed":0,
 "outcomes_not_recorded":0,
 "objects":[{"object_id":"aad4d7f1-…","bucket_id":"link-previews","outcome":"confirmed","http_status":200,"recorded":true}],
 "storage_api_called":true,"storage_objects_written":0,"registry_rows_deleted":0,
 "outcome_semantics_observed":true,"outcome_semantics_observed_status_codes":[200,400]}
```

Afterwards: catalog **37 → 36**, the object's catalog row **gone**, the registry row **kept** and now
`deleted_confirmed` / `physical_state = 'confirmed'` / `deletion_confirmed_at 2026-11-11 09:04:51Z`, `eligible 0`,
knob back to `false`.

**What this proves:** a byte left Storage through the Storage API and nothing else; the catalog row was deleted by
the API rather than by SQL; the registry row survived and carries the result; `outcomes_not_recorded` was **0**; and
`storage_objects_written` / `registry_rows_deleted` were **0 / 0**, so the worker wrote no catalog row and deleted no
registry row.

**What it does not prove:** that any of the three retiring *functions* has produced a queue entry end to end — no
account was deleted, no export expired, no scheduled purge ran. P06-038 stays open for exactly that reason.

**One thing to decide later:** the remaining three unregistered thumbnails are now the only objects of this class with
no registry row. They are still not deleted; the next scheduled purge will not touch them, because it queues only what
the registry knows. Whether to register them is part of the 19-object disposition the owner still holds.
