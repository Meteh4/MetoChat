# Backend drift and containment — remediation note (P00-028)

> **Historical record (ADR 0087, 2026-12-27).** End-to-end encryption/MLS was removed: messages are stored plaintext server-side and locally (database v25; migration `20270119120000_plaintext_messaging.sql`). This dated record is retained as evidence of the removed design and no longer describes current behaviour; its measurements were made against the pre-removal tree/project.


- **Task:** P00-028 — document observed backend drift and containment options from owner-supplied evidence only.
- **Date:** 2026-11-09
- **Sources:** `docs/qa/p00b-backend-inventory-runbook.md` §7a (**owner-ratified 2026-11-09**) and §7b;
  `docs/security/incident-retention-storage-loss.md` (INC-001);
  `docs/security/incident-storage-erasure-failure.md` (INC-002);
  `docs/qa/isolated-test-environment-runbook.md`; roadmap entries P00-021, P00-022a–e, P00-023a/b,
  P00-026a–d, P00-086, P00-096.
- **Status:** written by the agent from ratified reads. **This note implies no production change.** Nothing
  here was executed, deployed, applied or tested against any database while writing it.
- **Acceptance check:** unknown live facts remain **Unknown** (§4) and no production change is implied (§6).

---

## 0. What this note is, and what it is not

It is a consolidated statement of where the **live backend** and the **repository** were observed to differ
on 2026-11-09, what has been contained, what has not, and what each remaining exposure costs to contain.

It is **not**: a security assessment, an erasure or recovery claim, a test result, an approval, or a
deployment plan. It does not check any OWNER box. Where the evidence does not exist, this note says
Unknown rather than reasoning from what would be expected.

**Evidence rule applied.** The owner ratified runbook §7a on 2026-11-09 and that ratification **lifts the
P00-028 blocker for those values only**. P00-021, P00-022a–e, P00-023a/b and P00-026a–d are therefore
usable as evidence. **P00-024, P00-025 and P00-027 are not covered by the ratification**, have no
owner-accepted evidence, and every fact belonging to them stays Unknown below. No agent-observed read is
treated as owner manual acceptance anywhere in this note except where the owner explicitly reviewed and
accepted it (P00-021, P00-023a/b).

---

## 1. Evidence basis

| Evidence | State | Timestamp of record | Usable here? |
| --- | --- | --- | --- |
| §7a live function definitions (10 rows, `definition_md5` + `body_len`) | Owner-ratified | observed 2026-11-09 13:42 UTC | **Yes** |
| §7a deployed Edge Function identity (3 rows) | Owner-ratified | observed 2026-11-09 13:42 UTC | **Yes** |
| P00-021 migration ledger (77 entries, head `20270118120300`) | Owner-reviewed and accepted | observed 18:42:09 UTC | **Yes** |
| P00-023a scheduler config (`retention-daily`, `0 3 * * *`) | Owner accepted delegated read | 2026-11-09 | **Yes** |
| P00-023b latest run results (10 runs, no error flag) | Owner accepted delegated read | 2026-11-09 | **Yes** |
| INC-001 §2/§6 containment observations | Agent connector reads; owner applied the change | 2026-11-09, 11:40 and 15:20 UTC | Yes, as *recorded observations* — not as owner manual acceptance of P00-087/P00-088 |
| INC-002 §4 blast radius, §4a ratchet baseline | Static repository analysis + live inventory | 2026-11-09 | **Yes** |
| §7b hash-comparison trap | Verified against the dev environment | 2026-11-09 | **Yes** |
| P00-024 Storage deletion protection behaviour | Partial production read only; no synthetic-object test | — | **No — Unknown** |
| P00-025 sealed media / group-photo reference inventory | No evidence | — | **No — Unknown** |
| P00-027 client builds that can write legacy/group ciphertext | One device observed, baseline incomplete | 2026-11-09 | **No — Unknown** |
| P00-092 physical Storage inventory vs catalog | Not an independent physical inventory; owner deferred | — | **No — Unknown** |

---

## 2. Observed drift

### D1 — `retention_run` changed under us, and was contained (resolved drift)

| | Before containment | After containment |
| --- | --- | --- |
| `md5(pg_get_functiondef)` | `31178a6117b6aaeab07ecff0c0f9ebd7` | `9e8fee2800075a171e38d80ace4bed1c` |
| Definition length | 3935 chars | 2351 chars |
| Executable `DELETE FROM storage.objects` | **present** (regex-tested) | **absent** |
| `allow_delete_query` bypass | **present** | **absent** |
| `storage_cleanup_contained` marker | absent | **present** |

The live body had been deleting `chat-media` objects whose names matched none of the reference columns,
with a reference set that protected nothing (INC-001 §2.2, §2.5). The guard
(`20270118120300_retention_storage_safety_guard.sql`) removed the sweep and preserved tombstone TTL
cleanup. Config brake `retention_storage_orphan_cleanup_enabled` is `false`;
`retention_storage_reference_model_verified` is `false` (closed, as designed).

**Independent confirmation, not a re-statement:** §7a's ratified P00-022a row (`9e8fee28…`, 2351) matches
INC-001 §6's post-containment read. Two observations at different times agree, so the guard was still live
and unmodified as of 13:42 UTC.

### D2 — "local tree ≠ applied ledger" now means two different things

| When | Applied | Local | Meaning |
| --- | --- | --- | --- |
| INC-001 §2.1 | 76, head `20270118120200` | 77 | **Accidental drift** — the reviewed guard was missing from production while the destructive definition was live and armed |
| INC-001 §6 / P00-021 | 77, head `20270118120300` | 77 | Converged |
| After P06-002 (2026-11-09) | **77, head `20270118120300`** (unchanged) | **79** | **Deliberate** — journal `20270118120400` and registry `20270118120500` are written but unapplied |

The 76-vs-77 gap was corroborated independently at the time: `retention_config_key_check` still permitted
only two config keys, and the guard adds a third. That corroboration is what turned a count mismatch into a
finding rather than a suspicion.

**Why this matters operationally.** The same signal — local count above applied count — now covers both an
accident and a decision, so a count alone can no longer distinguish them. The Stage A scripts therefore
keep an explicit unapplied list (`UNAPPLIED` / `UNAPPLIED_VERSIONS`) and an expected count
(`EXPECTED_TOTAL=79`) in one place, and were updated in the same commit that added the registry
(AUDIT-073). Left un-updated, the next Stage A run would have aborted on the count; had only the count been
bumped, the dry run would have listed **78** pending and installed an unapproved table into the test
project. **Any further unapplied migration must update those values in the same commit.**

### D3 — Provenance is not established for 9 of the 10 live functions

§7a records identity, and states plainly that *"a hash proves identity, not provenance"*: matching each
definition to the repository revision that produced it is still the owner's step for nine of the ten
functions.

**`delete_account` moved from Unknown to matched on 2026-11-11 (AUDIT-115), by content rather than by
hash.** This is the first provenance question this note has been able to close, and the method matters
more than the result. Three readings were taken of the live function: `pg_get_functiondef` is **8 132**
bytes with md5 **`223a509fd1d8653260c7f0217a37eeab`**, identical to §7a's ratified row, so the deployed
function has not changed since 2026-11-09; its `prosrc` is **7 959** bytes (`58d50b02…`); and that
`prosrc`, normalised by stripping line comments and collapsing whitespace, is **7 957** bytes with md5
**`a07710b7e3a8aefcfad2abf6b2b6b818`** — which is exactly the normalised form of
`20270118120000_restore_qr_e2ee.sql` (also 7 957) and of `20261031120000`. The 3 590-byte gap between the
file's 11 549 and the live 7 959 is **entirely the fifteen in-file comments**. The live body is this
repository body with its comments stripped, not an unknown revision.

Two traps were confirmed on the way and are worth recording because both manufacture drift that does not
exist: comparing the repo file (11 549) against `prosrc` (7 959) reads as a huge divergence when the text
is identical in substance (D4's comment-stripping), and comparing `prosrc` (**7 959**) against §7a's
`pg_get_functiondef` (**8 132**) manufactures a phantom 173-character difference because the two readings
are different renderings of the same function (D4 again, different axis). Always normalise, and always
compare like for like.

That provenance was then *re-established*, not merely inherited: P06-036 replaced the body on 2026-11-11 and
the deployed `prosrc` afterwards is **13 012** characters with md5 **`cb5d8ab89416cbad58be0c091fcfa7e2`**,
identical to the committed file with no normalisation applied. For this function the question is now closed in
both directions — what ran before the change was the repository's body with its comments stripped, and what runs
after the change is the repository's body exactly.

So for the three key functions (`publish_device_key`, `get_peer_device_key`, `save_key_backup`), the three
group functions (`publish_group_key_deliveries`, `get_group_key_deliveries`, `get_group_key_snapshot`) and
both enforcement functions (`enforce_group_message_encryption`, `enforce_message_security_on_update`),
**"live matches repository" is still Unknown**. `delete_account` is the exception and is now matched.
`retention_run` has two agreeing reads (D1), which is identity rather than provenance; `delete_account` is
the only function whose *provenance* is settled. All 10 rows returned, which is itself the useful part: §7a notes a *missing* function would have been
a finding.

### D4 — A raw-hash drift check reports drift that is not there

§7b, verified while building the dev environment: comparing §7a's production `definition_md5` values
byte-for-byte against a project rebuilt from the same migrations reports **15 differences out of 150**, and
**every one is false** — 13 differ only by comments and whitespace (production stores bodies minified),
2 only by whitespace, and `rls_auto_enable` is Supabase's own function, which varies with platform patch
level. After stripping comments and whitespace, **all 149 application functions match exactly**.

Consequence for this note: any future drift check must compare against **production only**, or normalise
both sides first. The cause of the comment stripping is **Unknown**; the logic equivalence is verified.

### D5 — Edge Function content drift is undetectable for two of three functions

| Function | Version | Status | `verify_jwt` | Content hash |
| --- | --- | --- | --- | --- |
| `send-push` | 28 | ACTIVE | false | `ezbr_sha256` `bda91c783d9b5c9516a7bd466238ddfdb5de56ff2ee933b81e8daad4dc8750fa` (not asserted to be a source-file hash) |
| `unfurl-link` | 14 | ACTIVE | false | **none returned — Unknown** |
| `export-user-data` | 13 | ACTIVE | false | **none returned — Unknown** |

For `unfurl-link` and `export-user-data` only the version number exists, so **whether the deployed code
matches the repository source is Unknown** and cannot be checked by re-reading. The local file's hash was
deliberately not substituted for the missing server value.

`verify_jwt = false` on all three is **by design and not a finding**: each validates its caller in source —
`send-push` requires `x-metochat-push-secret` (`index.ts:76`); the other two accept that shared secret or an
`Authorization: Bearer` JWT and return 401 otherwise (`index.ts:1679–1691`, `:72–83`) — matching ADR 0013
and the trust-boundary matrix. P00-026c: no custom account-related Edge Function is deployed; Auth is
Supabase-managed.

### D6 — No function erases a Storage object through SQL any more — and nothing has been proven erased (INC-002)

Per the ratchet baseline in `tools/verify-storage-erasure.py`, judging each function's **latest** definition:

| Function | `storage.objects` DELETEs | `allow_delete_query` bypasses | Retiring task |
| --- | ---: | ---: | --- |
| `delete_account` | **0** | **0** | **retired by `20270118122100` (P06-036), deployed and verified live 2026-11-11** |
| `reconcile_user_data_export_jobs` | **0** | **0** | **retired by `20270118122200` (P06-038), deployed and verified live 2026-11-11** |
| `purge_expired_link_previews` | **0** | **0** | **retired by `20270118122300` (P06-061), deployed and verified live 2026-11-11** |
| `retention_run` | 0 | 0 | contained by `20270118120300` |

Supabase documents that a SQL delete from `storage.objects` does **not** remove the physical object: it
orphans the bytes and destroys the catalog row that was the authoritative record of the object's name,
size, version and owner. For `delete_account` the referencing rows are removed too, so after an account
deletion **nothing in SQL knows which paths existed** — from that point only an S3-protocol listing can
enumerate the bytes, with no owner attribution. That index loss is ongoing and effectively irreversible.

**The three retiring tasks completed on 2026-11-11, one migration each, each deployed and read back.**

* **`delete_account`** — `20270118122100` (ledger **95**). Removes both catalog DELETEs and the bypass, and marks the
  account's unreferenced registry rows `deletion_eligible` as the last statement before `auth.users` — after every
  relational holder is gone, so the reference check sees the account's real departure rather than its mid-flight
  state. Live `prosrc` 13 012 chars / `cb5d8ab89416cbad58be0c091fcfa7e2`, byte-identical to the committed body.
* **`reconcile_user_data_export_jobs`** — `20270118122200` (ledger **96**). Releases the expired export's reference
  through `drop_object_references` explicitly, so a closed `attachment_reference_guard_enabled` cannot strand it,
  and queues the archive. Live `prosrc` 5 206 / `d24448a9…`.
* **`purge_expired_link_previews`** — `20270118122300` (ledger **97**). Derives each thumbnail's path with
  `attachment_path_from_public_url` instead of a regexp that kept query strings — a thumbnail whose URL carried
  `?v=2` could never have matched its own registry row, while the catalog delete erased it anyway — releases the
  cache-side reference explicitly, and queues the thumbnails nothing references. Live `prosrc` 5 266 /
  `4bbdbbee…`.

**The ratchet tightened by its own rule, three times, and is now EMPTY.** It fails when a listed function becomes
safe, so each entry could only leave with its task named, and each has a pin test asserting both halves. It now
reports **OK (184 functions, 0 known-unsafe baselined)**. No count was ever edited, and P00-104 keeps the non-SQL
surface at zero.

**What that buys, and what it does not.** The defect recorded here was that erasure happened by the wrong
mechanism: the catalog row was destroyed and the bytes survived, unattributable and unfindable. No SQL path does
that any more — every path hands its objects to the registry queue. And on 2026-11-11 the queue was exercised for the
first time with the knob open: one unreferenced link-preview thumbnail (**5 978** bytes, unreferenced by any live
message and by any cache row) was registered, queued, erased **by the Storage API** and recorded — the worker
answered `confirmed 1, http_status 200, recorded true`, the catalog row disappeared, the registry row stayed and
became `deleted_confirmed` with `physical_state = 'confirmed'` at 09:04:51 UTC, and `storage_objects_written` /
`registry_rows_deleted` were `0 / 0`. **So one object has now been proven erased, through the only mechanism allowed
to erase.** What remains unproven is narrower and different: none of the three retiring functions has been observed
end to end — no account deletion, no export expiry, no scheduled purge has produced a queue entry yet. The mechanism that erases is the P06-024 worker, which is deployed and **unscheduled**, with
`retention_attachment_worker_enabled` still `false`; a row in `deletion_queued` cannot even be reclaimed because
there is no lease recovery (P06-027), and one has been stuck in that state since the 2026-11-11 probe. SR-21
(account deletion as erasure) is therefore no longer *bypassed* and still not *delivered*.

**Two consequences, stated rather than discovered.** Unregistered objects that the removed predicates used to
delete — 19 at the last inventory (P06-035) — are now left in place, because no SQL path may erase bytes no
registry row accounts for. And until the marking/worker path opens, all three functions queue and erase nothing.

**Registry and journal are deployed, not artefacts.** `20270118120400` (journal) and `20270118120500` (registry) are
in the ledger and carry live rows (25 registry, 25 journal). The journal is not drained by the owner's
`registry_only` scope decision and stays `physical_state = 'unknown'`. What is missing is not an artifact; it is a
schedule, a secret and an open knob.

### D7 — Containment is verified by definition, not yet by execution

The newest `retention_run_log` row was still `2026-11-09 03:00 UTC` at the 15:20 UTC re-read — it ran
**before** containment at 11:40, and no scheduled run has happened since. Cumulative totals were unchanged
at **16 runs / 72 orphan rows deleted**; P00-023b's owner-accepted read records the latest run as completed
with no error flag and **2** Storage orphan rows deleted (the last run's contribution to that 72). The three
live media objects queued by §2.7 were all present, each with exactly one live message reference.

So the surviving media is evidence that the guard **removed** the DELETE, not evidence that a scheduled run
has been **observed to skip** it. The first real test is the `2026-11-10 03:00 UTC` run: **P00-088 stays open**
until that row exists and reads `storage_orphans_deleted = 0`. P00-087/P00-088 remain unchecked because
connector reads are not owner manual acceptance.

A recorded false positive belongs here: `definition ilike '%storage.objects%'` still returns **true** on the
contained function, because the guard carries the comment *"No storage.objects DELETE is executed here."* A
substring match over a body containing comments is not a safety test; the runbook was corrected to a regex
over the executable statement plus the containment marker.

### D8 — Process drift: the recorded decision was not the action taken

P00-086 selected **Option A** (the one-row config brake) and explicitly **retained** the P00-033/P00-034
test-environment gate. What was applied was the **durable guard, deployed directly to production** — the
only project — i.e. production-first with no isolated environment. The owner ratified the deviation under
**P00-096** (accepted because the app is not publicly released). That rationale limits user-facing blast
radius; it does **not** retroactively satisfy P00-033/P00-034, whose purpose was to avoid an unvalidated
destructive change against the only copy of real data. **Those boxes stay open.**

Two consequences are now real rather than procedural: P00-055 was raised in priority, an isolated dev
project exists, and Stage A has been applied to it (77 migrations, set-compared against production's ledger
with zero difference in either direction). The next change therefore has somewhere valid to run, and the
deviation need not repeat.

### D9 — Prior loss is not undone by containment

72 orphan rows were deleted across 16 runs before containment. Still Unknown: whether those objects are
recoverable; **which** objects they were (the log stores counts only, no paths — unrecoverable from the
log); whether backups or PITR cover the window (plan-dependent, not inspected); whether affected users still
hold local copies (device-side, not inspected); whether any bucket other than `chat-media` is affected (only
`chat-media` was examined, and the live predicate was scoped to it).

The bytes plausibly survive as orphans, because a SQL delete does not remove them — but whether Supabase's
own orphan scanner has since removed them is **Unknown**. **PITR is the wrong tool**: it restores catalog
rows, not bytes, and the bytes are the part that plausibly survived. The authoritative check is an
S3-protocol listing diffed against the catalog (`docs/qa/storage-orphan-reconciliation-runbook.md`,
**P00-092**, feeding P00-089). The attempted endpoint-vs-catalog diff is **not** an independent physical
inventory, so physical state remains Unknown; the owner has deferred that procedure for now. It is neither
completed nor N/A.

---

## 3. Containment options by exposure

| # | Exposure | State now | Options | Cost / consequence |
| --- | --- | --- | --- | --- |
| 1 | Retention sweep deleting referenced `chat-media` | **Contained by definition** (D1, D7) | (a) Wait for the `2026-11-10 03:00 UTC` run and close P00-088 on `storage_orphans_deleted = 0`. (b) Re-arm the brake. | (a) is free and is the only thing that converts definitional containment into observed containment. (b) would re-introduce the exact defect; **do not** |
| 2 | Three erasure paths orphaning bytes and destroying the path index (D6) | **Not contained**; ongoing and partly irreversible | (a) Interim journal `20270118120400`: P00-097 decision → P00-099 test env → P00-100 production. (b) Permanent: P06 registry + Storage API deletion worker, then P06-036/P06-038/P06-061 rewrites. (c) Do nothing. | (a) preserves identity going forward but deletes/restores nothing, does not fix erasure, and is fail-closed — a journal outage blocks account deletion. (b) is the owner's stated priority and the only option that makes deletion an erasure; the registry artifact now exists but is unapplied. (c) continues index loss on every account deletion, export reconciliation and preview expiry |
| 3 | Physical orphan inventory (D9) | **Unknown** | Run P00-092's S3-protocol listing against the catalog. | Owner deferred as laborious. Until it runs, no count of orphaned bytes can be stated and **no erasure, loss or recovery claim is possible** — including any claim that containment recovered anything |
| 4 | Provenance of 9 live functions (D3) | **Unknown** | Owner matches each `definition_md5` to the producing revision, comparing against production only or normalising comments/whitespace first (D4). | Read-only, no deploy. Without it, "live matches repository" cannot be asserted for `delete_account` or any key/group/enforcement function |
| 5 | Edge Function content for 2 of 3 (D5) | **Unknown**, and not recoverable by re-reading | Record deployed source hashes at deploy time going forward; until then rely on version numbers only. | No retroactive fix exists — the server returned no hash. A redeploy would produce one |
| 6 | Storage deletion protection behaviour (P00-024) | **Unknown** — partial production read only (`protect_objects_delete`, statement-level BEFORE DELETE trigger, `tgenabled=O`) | Synthetic-object test in a non-production environment. | Not answerable by a connector query. Not covered by the §7a ratification |
| 7 | Sealed media / group-photo reference inventory (P00-025) | **Unknown**, no evidence | Synthetic test conversations, then inventory references. | Owner skipped for now; neither completed nor N/A. Blocks distinguishing a referenced live object from a genuinely unreferenced candidate — which is exactly the ambiguity P06-002's registry exists to remove |
| 8 | Client compatibility baseline (P00-027) | **Unknown**; one device observed (`versionName=1.0`, `versionCode=1`, minSdk 24, targetSdk 37) | Identify every build/account that can write legacy and group ciphertext. | Two delegated read-only aggregates exist but do not make a baseline: `device_sessions` held 2 unrevoked Android and 5 unrevoked iOS rows reporting app version `1.0` (client-reported, possibly stale, possibly several sessions per device, not proof of live Auth sessions or installed builds); and among non-deleted non-system message rows joined to their conversation, direct chats had **366** rows flagged encrypted with non-null ciphertext and nonce and **0** not flagged, with no group row in that filtered result. Neither identifies Git revision, signing identity, accounts or ciphertext-writing capability. Not covered by the §7a ratification |

---

## 4. What must remain Unknown

Recorded explicitly so that no later reader upgrades an absence of evidence into a fact:

1. **P00-024** — deployed Storage deletion protections and version behaviour. Not ratified, no
   synthetic-object test performed.
2. **P00-025** — sealed message media and group-photo references. No evidence of any kind.
3. **P00-027** — which client builds/accounts can write legacy and group ciphertext. One device observed;
   no baseline. The message-row aggregate returned **no group row at all** in its filtered result, so
   nothing is known about group ciphertext writers from it either way.
4. **P00-092** — the physical object inventory versus the catalog, therefore the number of orphaned bytes
   and whether the 72 deleted objects' bytes still exist.
5. **Provenance** of the 9 functions in D3 — live-to-revision correspondence.
6. **Deployed content** of `unfurl-link` and `export-user-data`.
7. **Observed post-containment execution** — no scheduled run has been seen since the guard went live
   (P00-088).
8. **Recoverability, identity, backup/PITR coverage, device-side copies and other-bucket impact** of the 72
   prior deletions (D9).
9. **The cause** of production's comment/whitespace stripping (D4) — logic equivalence is verified, the
   mechanism is not.

---

## 5. Sequencing consistent with the owner's stated priority

The owner prioritised the **permanent** fix for `delete_account` and Storage erasure over distributing the
interim journal to production. This note records that ordering rather than proposing a different one:

1. **P06-002 registry** — artifact written 2026-11-09, unapplied. Precondition for every later deletion
   decision, because it makes object identity independent of the rows that reference it.
2. **P06-003 / P06-009** — reference table, and committing references in the same server transaction as the
   message/conversation change that uses them. Without P06-009 a committed protected message could still
   point at an unregistered, therefore deletable, object.
3. **P06-004 backfill** — artifact written 2026-11-09, unapplied and **never run**. Until it runs, the
   registry and reference table are empty and protect nothing that already exists: every media message ever
   sent has a `message_attachments` row and no registry row, which keeps "no references found"
   indistinguishable from "nothing registered yet". It covers message attachments only; group photos are
   P06-005 and the remaining classes P06-006.
4. **P06-036 / P06-038 / P06-061** — replace the three direct-SQL erasure paths with registry transitions
   plus a Storage API worker that confirms physical removal. This is the step that makes deletion an erasure
   and meets SR-21.
5. **The journal** (`20270118120400`) stays what it always was: interim loss-prevention for the window
   before step 4 lands, requiring P00-097 (fail-closed trade-off), P00-099 (test environment) and P00-100
   (production) as separate owner decisions. It is not the permanent solution and is not presented as one.
6. **P00-088** — observe the `2026-11-10 03:00 UTC` run, which converts exposure 1 from definitional to
   observed containment.
7. **ADR 0070 remains Proposed.** Its open decisions (shared-history policy, public-object revocation,
   expiry/grace values, queue authority, permanent failure handling, production enablement) are owner
   decisions and are not resolved by anything in this note. No expiry, grace, retry or URL-lifetime value is
   asserted here.

Steps 1–3 are now written code and nothing more: four unapplied migrations whose runtime behaviour has never
been observed, because a syntax parse cannot resolve a constraint name, fire a deferred trigger or prove a
batch cursor makes progress. **`docs/qa/p06-isolated-verification-runbook.md`** is the owner-run procedure
that converts those open assumptions into observations in the disposable dev project — probes for the
deferred trigger and revoked-EXECUTE question, for both `on conflict on constraint` targets, for the
backfill's selection and progress, and optionally for the guard with the gate open. It touches no
production system, and the agent runs none of it.

---

## 6. Boundary

- The agent executed nothing against any database while writing this note: no write, no DDL, no deployment,
  no destructive step, no migration applied. Every value quoted is a read that was already recorded.
- **No production change is implied, recommended or authorised by this document.** Each option in §3 names
  the separate owner decision that would be required before it could happen.
- This note checks no OWNER box. P00-024, P00-025, P00-027, P00-087, P00-088, P00-092, P00-033 and P00-034
  all remain open.
- Containment of the retention sweep is **not** a claim that erasure works, that the 72 lost objects are
  recoverable, or that any physical object has been deleted or preserved. `product-claims-policy.md` §5's
  prohibition on erasure claims is unaffected by anything here.
- Values are point-in-time. A changed `definition_md5` on a later read means the definition moved since the
  2026-11-09 13:42 UTC observation; §7a's own instruction is to re-run and compare before relying on a hash.

---

## 7. Closure status of P00-028

The acceptance criteria are met: unknown live facts remain Unknown (§4) and no production change is implied
(§6). The task's blocker, however, was **owner ratification of the P00-021…P00-027 evidence**, and the
owner's 2026-11-09 ratification covered §7a **only** — P00-021, P00-022a–e, P00-023a/b, P00-026a–d.
**P00-024, P00-025 and P00-027 were explicitly not covered and were directed to stay Unknown.**

The note is therefore written and complete on the ratified evidence, and the box is **left unchecked**
because the blocker is only partly discharged — not because work remains on the note. It closes on either of
two owner statements, and no further agent work is needed for either:

- the owner accepts that P00-024/P00-025/P00-027 have no evidence and that this note correctly records those
  facts as Unknown, which discharges the blocker as written; **or**
- the owner supplies evidence for any of the three, and §1/§2/§4 are updated from it.

Until then this is recorded as **artifact complete, blocker partly discharged**, so that neither the note's
existence nor the missing ratification is lost.
