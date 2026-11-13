-- P06-069 support — the registry must not keep claiming bytes the catalog no longer has.
--
-- THE OBSERVATION THAT PRODUCED THIS FILE (AUDIT-139). On 2026-11-11 the owner set and then replaced a group photo in a real
-- group. Nine seconds after the first object was created, the client deleted it through the Storage API
-- (`OfflineFirstGroupRepository.updateGroupPhoto` → `media.delete(oldPath)`) — a client-side erasure that ADR 0070 forbids.
-- The journal caught it (row 40, `deleted_by_role = supabase_storage_admin`, `physical_state = unknown`), but the registry row
-- stayed at `uploaded` with `in_catalog = 0`. The drift was repaired by hand: `reconcile_registry_physical_state` dry → real,
-- `would_repair 1` → `repaired 1`.
--
-- WHY HAND REPAIR IS NOT ENOUGH. The gap between the delete and the repair is a window in which every read of the registry is
-- wrong in the direction that matters: `uploaded` means "bytes exist and a holder references them", and it was false. Several
-- such windows in a day is exactly how an audit loses trust in the table it relies on. The reconcile function stays — it is how
-- historical drift gets fixed — but new drift should not need a human to notice it.
--
-- WHAT THIS FILE DOES — one trigger, one read-only status function, nothing else:
--   * `record_catalog_removal_physical_state()` fires AFTER DELETE on `storage.objects` and sets `physical_state = 'missing'`,
--     `physical_checked_at = now()` on the matching registry row. It changes **no lifecycle state**, edits **no reference**,
--     writes **no journal row** (the journal trigger already records the event), and deletes nothing. It is deliberately silent
--     about *who* deleted the object: the journal answers that, and a registry trigger that guessed intent would be inventing a
--     claim.
--   * `catalog_deletion_trigger_status()` reports whether the two `storage.objects` triggers are still installed and whether any
--     registry row currently claims bytes that are absent. Both triggers live on a platform-owned table, so this is the
--     self-check P00-101 asks for: a platform upgrade that drops them shows up as a read, not as silent drift.
--
-- WHAT IT DOES NOT DO. It does not stop a client from deleting an object — that is P06-069's client change and, above it, the
-- RLS DELETE policy on `storage.objects` for the `chat-media` bucket that still permits it (`20261009120000_media_messages.sql`).
-- It does not decide whether a `missing` object should be queued; marking and the worker own that. And it does not make
-- `physical_state` a verified claim: 'missing' means the catalog has no such row, which is exactly what this trigger observed.

create or replace function public.record_catalog_removal_physical_state()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    -- No exception is raised here, on purpose: this runs inside Storage API deletes, and a registry repair must never make a
    -- legitimate delete fail. The journal is the fail-closed path; this one is best-effort truth maintenance.
    update public.attachment_objects a
       set physical_state      = 'missing',
           physical_checked_at = now()
     where a.bucket_id    = old.bucket_id
       and a.object_path  = old.name
       and a.physical_state is distinct from 'missing'
       -- A confirmed erasure already knows its bytes are gone; re-stating it would rewrite history for no gain.
       and a.lifecycle_state <> 'deleted_confirmed';

    return null;
end;
$$;

comment on function public.record_catalog_removal_physical_state() is
    'P06-069 support: a catalog delete makes the registry row say physical_state = missing. No lifecycle change, no reference '
    'edit, no journal write, no exception — the journal trigger records the event and this only stops the registry from '
    'claiming bytes that are gone.';

revoke execute on function public.record_catalog_removal_physical_state() from public, anon, authenticated;

-- AFTER DELETE, row-level, alongside the existing journal trigger. FRAGILITY, same as that one: `storage.objects` is owned by
-- supabase_storage_admin and managed by the platform, so an upgrade may drop this trigger. P00-101 requires an explicit re-check
-- after any platform upgrade, and `catalog_deletion_trigger_status()` below is how the re-check is performed.
drop trigger if exists registry_physical_state_objects_delete on storage.objects;

create trigger registry_physical_state_objects_delete
    after delete on storage.objects
    for each row
    execute function public.record_catalog_removal_physical_state();

create or replace function public.catalog_deletion_trigger_status()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    -- Two questions, both answerable in one read: are the guards still installed, and is anything drifted right now?
    select jsonb_build_object(
        'journal_trigger_present', exists (
            select 1 from pg_trigger t
             where t.tgrelid = 'storage.objects'::regclass
               and t.tgname  = 'journal_objects_delete'
               and not t.tgisinternal
        ),
        'physical_state_trigger_present', exists (
            select 1 from pg_trigger t
             where t.tgrelid = 'storage.objects'::regclass
               and t.tgname  = 'registry_physical_state_objects_delete'
               and not t.tgisinternal
        ),
        'registry_rows', (select count(*) from public.attachment_objects),
        -- The drift this file exists to prevent: a row that claims bytes present while the catalog has none.
        'rows_claiming_absent_bytes', (
            select count(*)
              from public.attachment_objects a
             where a.physical_state = 'present'
               and not exists (
                   select 1 from storage.objects o
                    where o.bucket_id = a.bucket_id
                      and o.name     = a.object_path
               )
        ),
        -- And the weaker form: not yet observed either way, but already absent. Reconciled by P06-034's function.
        'rows_unknown_while_absent', (
            select count(*)
              from public.attachment_objects a
             where a.physical_state = 'unknown'
               and not exists (
                   select 1 from storage.objects o
                    where o.bucket_id = a.bucket_id
                      and o.name     = a.object_path
               )
        ),
        'generated_at', now()
    );
$$;

comment on function public.catalog_deletion_trigger_status() is
    'P00-101 self-check for the two storage.objects triggers: reports whether they are still installed after a platform upgrade, '
    'and whether any registry row claims bytes the catalog does not have. Read-only.';

revoke execute on function public.catalog_deletion_trigger_status() from public, anon, authenticated;
grant execute on function public.catalog_deletion_trigger_status() to service_role;
