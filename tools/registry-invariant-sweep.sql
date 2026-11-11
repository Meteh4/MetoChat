-- Read-only registry consistency sweep (2026-11-11).
--
-- Run as service_role in the SQL editor or via the connector. It writes nothing: every statement is a SELECT. The point is to
-- catch a lifecycle contradiction between tables that each look fine alone — a reference with no object, an object claimed
-- uploaded with no bytes, a row that can never move because it still holds a reference nobody will release.
--
-- Result of the 2026-11-11 run is in docs/qa/registry-invariant-sweep-2026-11-11.md: everything zero except
-- `uploaded_but_absent = 5` (4 permanent sticker tombstones + 1 expired export that led to P06-038's backlog pass).
--
-- REVISED 2026-11-11: `deletable_but_referenced` asked `message_attachments` only, so it could not see a group photo, avatar or sticker
-- in a deletion state — the three classes whose references are held elsewhere. It now asks the reference table, and the message-level
-- question survives below as its own check because it catches a different fault (a missing reference row). The hole, the fix and the
-- live re-run are in docs/qa/registry-sweep-2026-11-11-deletable-fix.md.

select 'total_objects' as check, count(*)::text as value from public.attachment_objects
union all
-- A reference the registry cannot resolve: the message points at an object nobody registered.
select 'dangling_references', count(*)::text from public.message_attachments a
 where a.storage_path is not null
   and not exists (select 1 from public.attachment_objects o where o.object_path = a.storage_path)
union all
select 'dangling_thumbnails', count(*)::text from public.message_attachments a
 where a.thumbnail_path is not null
   and not exists (select 1 from public.attachment_objects o where o.object_path = a.thumbnail_path)
union all
-- "Uploaded" is a claim about bytes. This counts the rows where the claim is false.
select 'uploaded_but_absent', count(*)::text from public.attachment_objects o
 where o.lifecycle_state = 'uploaded'
   and not exists (select 1 from storage.objects s where s.bucket_id = o.bucket_id and s.name = o.object_path)
union all
-- The mirror image, and the more dangerous one: a confirmed deletion whose bytes are still there.
select 'confirmed_but_present', count(*)::text from public.attachment_objects o
 where o.lifecycle_state = 'deleted_confirmed'
   and exists (select 1 from storage.objects s where s.bucket_id = o.bucket_id and s.name = o.object_path)
union all
-- A deletable object that something still points at: the retention predicate is supposed to make this impossible.
--
-- This asks the REFERENCE TABLE, not `message_attachments`. Until 2026-11-11 it only joined the latter, which meant the check was
-- blind to every other holder: a live group photo (`conversation_group_photo`), an avatar (`profile_avatar`) or a sticker
-- (`sticker_pack_item`) marked for deletion would have passed it silently, because those classes never appear in
-- `message_attachments`. Since the registry became the authority for every retained class
-- (`20270118120500` … `20270118121300`), the reference table is the only place that answers the question for all of them.
select 'deletable_but_referenced', count(*)::text from public.attachment_objects o
 where o.lifecycle_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed', 'deleted_confirmed', 'quarantined')
   and exists (select 1 from public.attachment_object_references r where r.object_id = o.id)
union all
-- The old check, kept rather than replaced: it is narrower but it also fires when the reference row itself is MISSING, which the
-- check above cannot see. A message that names a deletable object with no reference row is a capture failure, not a reference one,
-- and losing that distinction would have made the rewrite look like strictly more coverage when it is different coverage.
select 'deletable_but_linked_by_message', count(*)::text from public.attachment_objects o
 where o.lifecycle_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed', 'deleted_confirmed', 'quarantined')
   and exists (select 1 from public.message_attachments a
                where (a.storage_path = o.object_path or a.thumbnail_path = o.object_path)
                  and not exists (select 1 from public.attachment_object_references r where r.object_id = o.id))
union all
select 'expired_reservations', count(*)::text from public.attachment_objects
 where lifecycle_state = 'reserved' and reservation_expires_at < now()
union all
select 'queued_backlog', count(*)::text from public.attachment_objects
 where lifecycle_state in ('deletion_queued', 'deletion_failed')
union all
-- Bytes nobody registered: the class retention cannot reason about at all.
select 'unregistered_storage_rows', count(*)::text from storage.objects s
 where s.bucket_id in ('chat-media', 'sticker-library')
   and not exists (select 1 from public.attachment_objects o
                    where o.bucket_id = s.bucket_id and o.object_path = s.name)
union all
select 'policy_violation_positions', count(*)::text from public.message_attachments
 where position not between 0 and 9
union all
-- Reference rows held by export jobs that are already expired or failed: the row can never move while they exist.
-- P06-038's backlog pass (supabase/migrations/20270118123400) releases exactly these.
select 'stale_export_references', count(*)::text from public.attachment_object_references r
  join public.dsar_export_jobs j on r.reference_class = 'dsar_export_job' and j.id::text = r.reference_id
 where j.status in ('expired', 'failed');
