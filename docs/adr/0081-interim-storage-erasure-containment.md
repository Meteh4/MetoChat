# ADR 0081 — Interim containment for the Storage erasure gap

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.

- **Status:** Accepted 2026-11-09 (P00-097, under the owner's standing delegation) — artifact still unvalidated and unapplied
- **Date:** 2026-11-09
- **Tasks:** P00-097…P00-101; durable fix remains P06-022…P06-042
- **Requirements:** SR-20, SR-21
- **Incidents:** INC-001 (`incident-retention-storage-loss.md`), INC-002 (`incident-storage-erasure-failure.md`)

## 1. Context

Three live functions — `delete_account`, `reconcile_user_data_export_jobs`, and
`purge_expired_link_previews` — delete `storage.objects` rows with direct SQL while setting
`storage.allow_delete_query = 'true'` to defeat `storage.protect_delete()`. Supabase documents that
this **orphans** the physical object rather than removing it
(<https://supabase.com/docs/guides/storage/management/delete-objects>).

`retention_run` had the same defect and was contained on 2026-11-09 by migration `20270118120300`.
The three erasure paths were not touched.

Two distinct harms follow, and they need separating because they have different remedies:

1. **Bytes retained after "erasure."** A user who deleted their account was told the data was erased.
   It was made unreachable, not erased. This is the SR-21 gap.
2. **Index destroyed.** The catalog row is the authoritative record of the object's exact name, size,
   version, and owner. Some paths are partly reconstructible from `messages.client_id`,
   `profiles.avatar_url`, or `sticker_pack_items.storage_path` — but `delete_account` deletes those
   referencing rows too. After that, no SQL query can enumerate the orphaned bytes or attribute them
   to an owner. Only an S3-protocol listing can find them, without attribution.

Harm 1 is stable: the bytes sit there until someone cleans them up, and an S3 listing can still find
them today. **Harm 2 compounds with every deletion and cannot be repaired retroactively.** That
asymmetry is what makes an interim measure worth considering at all rather than waiting for P06.

## 2. Decision drivers

- P06 is gated behind M00…M05 and is not imminent; the index loss accrues in the meantime.
- The owner performs all deployment and validation; the agent cannot test SQL here (no local
  PostgreSQL), so any artifact must be honest about being unvalidated.
- Containment must not make a security or privacy property worse while improving an operational one.
- Nothing may quietly start deleting or restoring physical objects; that authority belongs to the
  validated P06 worker.

## 3. Options considered

### Option A — Do nothing until P06

No new artifact. Every account deletion between now and the P06 cutover permanently destroys the
path index for that account's objects.

**Rejected.** The cost of waiting is not neutral; it is irreversible and grows daily. "Wait for the
proper fix" is only defensible when waiting does not itself destroy the evidence the fix needs.

### Option B — Stop deleting catalog rows; mark them instead

Change the three functions to leave `storage.objects` rows in place (or flag them) so the index
survives, and let P06 delete both row and bytes later.

**Rejected on a verified fact.** `storage.buckets` shows `avatars` and `link-previews` are
**public** (`public = true`). Leaving those rows in place after an account deletion keeps the objects
publicly reachable at a stable URL — trading a retention problem for an access-control problem.
For `chat-media` the read policy is participant-scoped, so the row alone would not grant access, but
the public buckets make the option unsafe as a blanket rule. A per-bucket variant would add
branching complexity to three security-definer functions that the agent cannot test.

### Option C — Convert the three functions to the Storage API now

The correct end state: call the Storage API so bytes are actually removed.

**Rejected as out of scope for containment.** This is precisely P06-036…P06-038. It requires a
worker with service credentials, per-object result handling, partial-batch failure semantics, retry
and dead-letter states, and idempotency (P06-024…P06-028). Doing it as an unvalidated hotfix would
replace a known defect with an unknown one on the account-deletion path.

### Option D — Interim deletion journal (recommended)

Capture each object's identity as its catalog row is deleted, into an operator-only table, so P06
can later find and delete the bytes through the Storage API.

Implemented as `supabase/migrations/20270118120400_storage_deletion_journal.sql`: an RLS-enabled
`public.storage_deletion_journal` with no client grants, plus an `AFTER DELETE ... FOR EACH ROW`
trigger on `storage.objects`. It records name, owner, size, version, timestamps, and `session_user`.
`physical_state` defaults to `unknown` and nothing in the migration may advance it.

It does not delete, restore, or reconcile anything, and it does not modify the three unsafe
functions. **It does not fix erasure.** SR-21 stays unmet until P06.

## 4. Trade-offs the owner must accept or reject (P00-097)

### 4.1 Fail-closed

There is deliberately no `EXCEPTION` handler. If the journal insert fails, the delete aborts and the
transaction rolls back.

- **Accepting:** a journal outage blocks object deletion until repaired. In exchange, no object can
  become an unindexable orphan. **Blast radius correction:** because the trigger is row-level on
  `storage.objects`, this is not limited to account deletion — *every* Storage deletion is blocked,
  including ordinary user-initiated media removal through the Storage API. The earlier wording
  understated this.
- **Rejecting:** add a handler that swallows the error. Deletion always succeeds, and journal failures
  silently recreate exactly the blind spot this ADR exists to close.

The reasoning for recommending fail-closed: a blocked deletion is visible, retryable, and leaves data
reachable; a silent journal failure is invisible and permanent. This matches the asymmetry already
accepted under P00-029, where accumulating ciphertext was preferred over deleting live media.

### 4.2 Trigger on a platform-owned table

`storage.objects` is owned by `supabase_storage_admin`. `has_table_privilege('postgres', …, 'TRIGGER')`
returned `true`, so creation is possible — but possibility is not durability. A Supabase Storage
upgrade may drop the trigger without warning.

- **Accepting:** the journal covers every deletion path, including ones not yet audited, rather than
  only the three functions known today. **P00-101** makes a post-upgrade re-check mandatory, and a
  missing trigger is treated as a containment outage with a recorded gap window.
- **Rejecting:** instrument the three functions individually. Narrower, upgrade-proof, but blind to
  any fourth path — and INC-002 was itself found by looking wider than the original finding.

## 5. Known weaknesses of the recommended option

Recorded rather than hidden:

- **UNVALIDATED.** No local PostgreSQL was available. The file has never been parsed or executed.
  P00-099 is a hard prerequisite and names three specific checks: trigger creation on the
  platform-owned table, firing despite revoked `EXECUTE`, and genuine fail-closed behaviour.
- **It journals legitimate Storage API deletions too.** Those rows are noise for the P06 worker,
  which must reconcile "already gone" rather than assume every entry needs deletion. `deleted_by_role`
  is recorded to help distinguish them; reconciliation is already required by P06-034.
- **It grows unboundedly** until P06 drains it. No retention policy is applied to the journal itself,
  because trimming it would recreate the index loss.
- **It stores paths and owner identifiers.** That is metadata about deleted content. RLS with no
  policy and revoked client grants keep it operator-only, but it is still a new sensitive table and
  belongs in the metadata-leakage disclosure.
- **Historical deletions are not covered.** Everything deleted before deployment still requires the
  S3-protocol inventory in P00-092.

## 6. Decision

**Accepted 2026-11-09 under the owner's standing delegation** ("devam edebilirsin"), which this
project has used for design decisions since P00-074. Option D is adopted with fail-closed semantics
and the mandatory post-upgrade re-check.

Reasoning for accepting both trade-offs:

- **Fail-closed** matches the asymmetry already accepted under P00-029: a blocked operation is
  visible, retryable, and leaves data intact; a silent journal failure is invisible and permanent.
  The wider blast radius noted in §4.1 is accepted because the journal is a single local insert with
  no external dependency, so its failure modes are schema/permission faults that should surface
  loudly rather than be swallowed.
- **Platform trigger** is accepted because the alternative instruments only the three functions
  known today, and INC-002 was itself discovered by looking wider than the original finding. P00-101
  converts the upgrade fragility from a silent risk into a required check.

**This decision deploys nothing.** P00-099 (test-environment validation) and P00-100 (production)
remain owner actions, so the owner can still reverse this at zero cost before any database change.
If reversed, Option A applies and the accumulating index loss must be recorded as an explicitly
accepted exposure.

A nullability defect found during this review was corrected before acceptance: `bucket_id` and
`object_name` are nullable in `storage.objects`, and declaring them `NOT NULL` in the journal would
have made the fail-closed trigger abort deletions of rows with a NULL name — an outage that protects
nothing, since there is no path to journal.

## 7. References

- Supabase Docs, *Delete objects* — SQL deletion orphans objects (updated 2026-05-29).
- Supabase Docs, *Storage: unexpectedly high usage* — direct SQL deletion leaves orphaned files
  consuming space.
- Live `storage.protect_delete()` body and `protect_objects_delete` trigger, read 2026-11-09.
- `docs/qa/storage-deletion-journal-runbook.md` — review, validation, deployment, re-check.
- `docs/qa/storage-orphan-reconciliation-runbook.md` — historical inventory (P00-092).
