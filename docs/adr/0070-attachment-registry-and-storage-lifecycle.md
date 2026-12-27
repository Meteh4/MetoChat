# ADR 0070 — Attachment registry and Storage lifecycle

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.

- **Status:** Proposed (draft; not approved or implemented)
- **Date:** 2026-11-09
- **Task:** P06-001; implementation and acceptance remain P06-002…P06-064
- **Related:** ADR 0078 §3, ADR 0081, INC-001 and INC-002
- **Implementation note (2026-11-09, does not change the status above):** under the owner's narrow P06
  implementation exception, exactly six artifacts now exist — P06-002's
  `supabase/migrations/20270118120500_attachment_object_registry.sql`, which creates
  `public.attachment_objects`; P06-003's
  `supabase/migrations/20270118120600_attachment_object_references.sql`, which creates
  `public.attachment_object_references` **empty**; P06-009's
  `supabase/migrations/20270118120700_attachment_reference_capture.sql`, which adds the capture
  primitives, a commit-time guard on `message_attachments` and a gate table seeded **closed**; and
  P06-004's `supabase/migrations/20270118120800_attachment_registry_backfill.sql`, which adds the
  `physical_state` / `physical_checked_at` columns and a batched, self-contained backfill of **message
  attachments only** that is never invoked by the file itself; and P06-005's
  `supabase/migrations/20270118120900_group_photo_registration.sql`, which registers
  `conversations.group_photo_path` objects (`object_class group_photo`) and their
  `conversation_group_photo` references through a capture trigger on the **same closed gate**, plus a
  batched backfill the file never invokes; and P06-006's
  `supabase/migrations/20270118121000_remaining_media_class_registration.sql`, which registers the four
  remaining classes — `avatar`, `sticker`, `dsar_export` and `link_preview` — with their five reference
  holders (`profile_avatar`, `sticker_pack_item`, `dsar_export_job`, `link_preview_cache`,
  `link_preview_message`) through five capture triggers on the **same closed gate**, a URL discriminator
  that refuses to invent an object identity for an external URL, and a per-class batched backfill the file
  never invokes. None has ever been executed anywhere and
  none is deployed; applying each is a separate owner approval, and running any backfill is a further
  separate approval. The six are **order-dependent** — P06-003's `on delete restrict` foreign key targets
  P06-002's table, P06-009's functions and triggers reference both, P06-004 alters P06-002's table
  while inserting into P06-003's, and P06-005 and P06-006 each depend on all four of those.

  Together they implement the *expand* step, a closed gate and a backfill mechanism that has **never been
  run**; nothing else: no lifecycle transition, no reservation flow or expiry, no eligibility rule, no
  queue, lease or worker, no Storage API call, and no expiry/grace/retry value. In particular P06-009's
  guard is **not** this ADR's "reference commit in the same transaction" invariant in force — it is the
  mechanism for it, disabled, because `send_message` does not yet capture — and P06-004's registry rows,
  were the backfill run, would assert only `physical_state = 'unknown'`, never that bytes exist. Every
  decision in §Open decisions therefore remains open and unapproved, including whether a committed message
  may reference an object still in `reserved` and what a `missing`/`failed` physical state implies for
  lifecycle. The Status line stays *Proposed*.

## Context and boundary

The current retention orphan predicate did not cover all live references. Direct SQL deletion
of `storage.objects` in account, export and link-preview cleanup can remove the catalog entry
without confirming removal of physical bytes. The retention guard removes its unsafe sweep, not
these other paths. The proposed interim journal (ADR 0081) preserves identities but is not a
physical deletion solution and is not deployed. The owner now prioritizes the permanent lifecycle
instead of deploying that interim journal. This ADR is a design proposal, not evidence of an
applied migration, physical erasure, or a passed manual check.

## Options

1. **Keep direct SQL deletion:** rejected; metadata loss is not proof of physical deletion.
2. **Interim journal only:** preserves information for future reconciliation but does not remove
   bytes or repair authorization, races, and shared references; not the permanent solution.
3. **Registry, reference model, transactional queue and Storage API worker:** proposed. Higher
   implementation and operations cost is justified by per-object outcomes, retry, and preserving
   authoritative metadata until deletion is confirmed. A worker is not authorized to bypass the
   reference model or the owner's enablement gate.

## Proposed inventory and ownership

The bucket names describe repository migrations, not an independently verified current deployment.
A physical identity is `(bucket, path, generation)` or another immutable Storage version identity;
the exact generation representation must be verified against the deployed Storage API before the
worker is enabled. Paths must not be reused while a deletion is pending: a stale retry must never
remove a later upload at the same path. A random immutable object identifier belongs in the registry;
owner identity may need a retained non-secret service-side deletion subject after account removal.
Do not log message content, keys, access tokens or secret URLs.

| Class | Current source / object class | Reference owner and proposed lifetime |
| --- | --- | --- |
| Message attachments and derivatives | `chat-media`; `message_attachments`, message/conversation and sealed attachment paths | Each committed message/derivative is an explicit reference; shared references are independent. Retain while any authorized reference exists. A hidden view is not deletion. |
| Group photos | Conversation `group_photo_path`, potentially in `chat-media` | The conversation owns the current reference; replacement removes the old reference atomically and never makes the new one a candidate. |
| Avatars | `avatars` bucket / profile reference | Profile owns the reference. Public-bucket reachability must be handled explicitly during account deletion; keeping a catalog row is not equivalent to access revocation. |
| Sticker backups | `sticker-library`, packs and pack items | Pack/item references retain the object; shared or restored pack behavior requires explicit policy and manual verification. |
| Data exports | `dsar-exports` and export-job reference | Authorized export job owns a private temporary artifact; expiry and account deletion queue cleanup, with access expiry and physical confirmation recorded separately. |
| Link previews | `link-previews` and preview cache records | Preview object/cache references and expiry are distinct from message media. Public reachability and URL metadata require P05 privacy review and P06-061. |
| Incomplete uploads and scratch | Upload reservations in Storage; local plaintext/ciphertext scratch, thumbnails and transcodes | Server reservations are owner-bound and expire only under an explicit safe policy; local scratch is device-owned and follows P01 cache/erase rules, not the server object registry. Never infer an object is safe to delete merely from a missing message row. |

Historical or unclassifiable objects are **unknown/quarantined**, not deletion candidates. Backfill
must preserve independently discoverable references, never guess ownership or assume a missing
catalog row proves bytes are gone. Existing recipient exports, screenshots and local plaintext copies
are outside the server's erasure control.

## Proposed lifecycle and concurrency

1. Create an owner-bound upload reservation with a fresh, non-reused path. Upload completion and
   metadata verification transition it to uploaded; a partial upload is not a committed attachment.
2. Commit the registry reference with the message, conversation, export or other owner mutation in
   the same server transaction. A missing, unauthorized or mismatched object fails closed. Multiple
   references can point to one object; ownership and audience are not inferred from a single row.
3. Retention or user action removes only the appropriate reference. Under a transaction and lock,
   mark an object eligible only after all authoritative references are absent, the grace/expiry
   policy permits it, and the object generation still matches. Claiming an object for deletion must
   prevent concurrent new references to it; a new upload uses a new path. Unknown and incomplete
   migrations fail closed. Signed URLs and public caches have their own expiry/invalidation limits.
4. An authorized server-only worker leases queued work and invokes the **Supabase Storage API**,
   never direct SQL against `storage.objects`. Credentials never reach clients or logs. Capture each
   object's API outcome individually; ambiguous, partial, unauthorized or failed responses are not
   success. Keep the registry and queue identity durable until physical deletion is confirmed under
   the documented Storage API semantics. A not-found response requires a documented reconciliation
   policy, not an unconditional claim that the intended generation was erased.
5. Retry idempotently with bounded backoff, lease expiry and dead-letter/owner-visible failure state.
   A worker crash between API call and confirmation is reconciled without deleting a different object.
   Re-check the immutable generation/claim and reference invariant at each safe boundary. Provide
   redacted dry-run counts and explicit owner-controlled enablement. Leave the existing retention
   containment closed until M06 evidence and P06-056 approval.

A SQL transaction cannot atomically commit a network Storage API call. The queue, lease, per-object
result and reconciliation are the proposed bridge; no distributed atomicity is claimed. Account
relational deletion must not destroy the only queue identity before the worker succeeds. Account
requests with surviving shared references require the explicit P06-037 owner policy before behavior
is implemented; account deletion cannot promise removal of recipient-held copies.

## Pre-implementation review: capture before destructive relational changes

This section is a **proposal derived from repository SQL**, not a deployed fix, runtime
observation, approval to implement P06 early, or physical-erasure evidence. The live
`delete_account` text was separately inventoried under P00-022b; its simple normalized
comparison has semantic limitations. Recheck the actual deployed definitions and all callers
before designing a migration.

- `20270118120000_restore_qr_e2ee.sql` clears some surviving group-photo paths before
  its Storage catalog deletes; its account-deletion predicate then identifies objects using
  owner fields, path segments, deleted conversation IDs and message attachment references.
  Later it deletes export jobs, profile and `auth.users`. An eventual replacement must capture
  and durably record object identities **before** clearing or cascading away the only references
  used for discovery. Do not assume that just looking at the remaining profile, messages or
  Storage owner field after auth deletion can reconstruct the original set.
- `20261031120000_dsar_data_export.sql` changes ready jobs to expired and collects their paths
  for the same operation. Any conversion must transactionally preserve each non-null path before
  a retry can see only the already-expired state or account deletion removes the job. Its
  all-account expiry behavior and authorization must be reviewed, not accidentally narrowed.
- `20261106120100_link_preview_hardening.sql` deletes cache entries and derives candidate paths
  from the removed rows, while checking remaining message and cache references. A future queue
  must preserve these candidates atomically with the source-row mutation and re-evaluate the full
  authoritative reference invariant; expiration of one cache row alone is not deletion permission.

A proposed invariant is **capture/queue + relational transition commit together or neither does**;
network deletion happens later. Durable queue records must survive account deletion and failures
without storing credentials or message content. This does not justify retaining personal data
indefinitely: scope, access, retention period and eventual purge need an owner-approved policy.
Before any production rollout, an owner-run synthetic failure/retry exercise must verify each
ordering and cascade, including rollback before commit and restart after commit. Such an exercise
can delete or alter production data and requires separate explicit approval per destructive action.
The existing INC-002 paths remain unsafe until a validated replacement is deployed.

## Cryptographic, platform and backend consequences

Per ADR 0078 §3, each new encrypted object uses a random content key carried inside the MLS message
for the committed audience. Forwarding re-wraps for the new audience. Metadata, push payloads, queue
and Storage must not contain the plaintext content key. Media access can outlive MLS epoch secrets
through retained keys or backups; deleting an epoch is not media erasure. Manifest authentication,
truncation handling and protected scratch remain P06-012…P06-021 and P01, not this draft.

KMP clients need reservation, typed failure, durable retry and local cache coordination. Supabase
needs additive registry/reference/queue migrations, RLS/grants, a server-side worker and observability.
Schema rollout is expand → compatible clients → gated writes → reviewed contract; legacy data and
rollback must remain readable. Reverting code or a migration cannot restore physically deleted bytes.
Changing definitions in Git is not deployment. Existing public buckets, signed URLs and caches mean
access revocation and byte erasure are different outcomes.

## Open decisions and release evidence

Owner approval is required for shared-history policy, public-object revocation, expiry/grace values,
queue authority, handling of permanent failures and production enablement. No numerical retry,
retention or URL lifetime is implied here. P06 remains dependent on M00, P01 and stable P03/P04
contracts for implementation of protected new media. This draft does not waive those prerequisites.

Before release the owner must manually validate synthetic active references and group photos,
interrupted uploads, unauthorized access, partial API failures/retry, object path reuse/races,
account deletion with shared references, export and link-preview cleanup, dry-run, and physical
confirmation on each claimed platform/environment. Each destructive operation requires its own
explicit owner approval. P06-043…P06-064 and M06 remain unchecked until actual evidence exists.
