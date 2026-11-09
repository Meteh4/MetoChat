-- Copyright MetoChat contributors.
-- INC-002 containment: preserve the object path index before it is destroyed.
--
-- PROBLEM
--   Four functions were found deleting `storage.objects` rows with direct SQL while bypassing
--   `storage.protect_delete`. Supabase documents that this does NOT remove the physical object;
--   it orphans it (https://supabase.com/docs/guides/storage/management/delete-objects).
--   `retention_run` was contained by 20270118120300. Three erasure paths remain:
--   `delete_account`, `reconcile_user_data_export_jobs`, `purge_expired_link_previews`.
--
--   Deleting the catalog row destroys the authoritative record of the object's exact name,
--   size, version and owner. Some paths are partly reconstructible from other tables while those
--   rows survive (`messages.client_id`, `profiles.avatar_url`, `sticker_pack_items.storage_path`).
--   But `delete_account` removes those referencing rows too, so after an account deletion nothing
--   in SQL knows which paths existed. From that point only an S3-protocol listing can enumerate
--   the bytes, with no owner attribution. That index loss is ongoing and effectively irreversible.
--
-- WHAT THIS DOES
--   Journals every deleted object's identity BEFORE the row disappears, so P06 can later
--   delete the physical bytes through the Storage API and confirm the result.
--
-- WHAT THIS DOES NOT DO
--   * It does not delete, restore, or reconcile any physical object.
--   * It does not change the three unsafe functions; the erasure defect is NOT fixed here.
--   * It does not make account deletion an erasure. SR-21 stays unmet until P06.
--   * It is not the P06 registry. It is a loss-prevention journal for the interim.
--
-- FAIL-CLOSED BY DESIGN
--   If the journal insert fails, the DELETE fails and the transaction rolls back. That is
--   deliberate: a blocked deletion leaves the object reachable and retryable, while a silent
--   journal failure creates a permanently unindexable orphan. The cost is that a journal outage
--   blocks account deletion until repaired. Owner approval of this trade-off is P00-097.
--
-- VALIDATION STATUS: SYNTAX-PARSED, NEVER EXECUTED. Checked with libpg_query (pglast v8.7, PG 18.6
--   grammar) on both the SQL and plpgsql passes; both clean. Method and limits:
--   docs/qa/sql-static-parse-check.md. A parse does not resolve objects, privileges, or behaviour.
--   This file has still not been run anywhere. The owner must apply it to a test environment first
--   (P00-099) and verify: trigger creation privilege on a platform-owned table, that revoked EXECUTE
--   does not prevent trigger firing for client roles, and the fail-closed behavior.
--
-- Design rationale, rejected alternatives, and known weaknesses: docs/adr/0081-interim-storage-erasure-containment.md.
-- Applying this file is a separate owner action. Nothing here is deployed by the agent.

create table if not exists public.storage_deletion_journal (
    id                bigserial primary key,
    -- Nullable to match storage.objects, where bucket_id and name are both nullable. A NOT NULL
    -- here would make the fail-closed trigger abort the deletion of a row with a NULL name, which
    -- is a pointless outage: there is no path to journal, and blocking the delete protects nothing.
    bucket_id         text,
    object_name       text,
    object_id         uuid,
    owner_uuid        uuid,
    owner_id_text     text,
    object_version    text,
    size_bytes        bigint,
    mime_type         text,
    object_created_at timestamptz,
    deleted_at        timestamptz not null default now(),
    deleted_by_role   text        not null,
    -- 'confirmed' means the Storage API reported the physical object gone. Nothing in this
    -- migration ever sets it; only the future P06 worker may.
    physical_state    text        not null default 'unknown',
    physical_checked_at timestamptz,
    constraint storage_deletion_journal_state_check
        check (physical_state in ('unknown', 'confirmed', 'missing', 'failed'))
);

comment on table public.storage_deletion_journal is
    'INC-002 containment. Identity of storage.objects rows deleted while physical deletion is unconfirmed. Not an erasure record. Drained by the P06 Storage API worker.';

comment on column public.storage_deletion_journal.physical_state is
    'unknown = bytes may still exist. Only the P06 worker may advance this after a Storage API result.';

create index if not exists storage_deletion_journal_pending_idx
    on public.storage_deletion_journal (bucket_id, deleted_at)
    where physical_state = 'unknown';

create index if not exists storage_deletion_journal_name_idx
    on public.storage_deletion_journal (bucket_id, object_name);

-- This journal holds object paths and owner identifiers. It is operator-only: no client role
-- may read or write it, and it is not exposed through PostgREST.
alter table public.storage_deletion_journal enable row level security;

revoke all on public.storage_deletion_journal from public, anon, authenticated;
revoke all on sequence public.storage_deletion_journal_id_seq from public, anon, authenticated;

-- No policies are created. With RLS enabled and no policy, only the table owner and
-- superuser-equivalent roles bypass it. The trigger below runs as the owner.

create or replace function public.record_storage_object_deletion()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    insert into public.storage_deletion_journal (
        bucket_id, object_name, object_id, owner_uuid, owner_id_text,
        object_version, size_bytes, mime_type, object_created_at, deleted_by_role
    )
    values (
        old.bucket_id,
        old.name,
        old.id,
        old.owner,
        old.owner_id,
        old.version,
        case when old.metadata ->> 'size' ~ '^[0-9]+$'
             then (old.metadata ->> 'size')::bigint end,
        old.metadata ->> 'mimetype',
        old.created_at,
        -- session_user, NOT current_user: inside SECURITY DEFINER, current_user is the
        -- function owner, which would record 'postgres' for every deletion and lose the actor.
        session_user
    );

    -- Deliberately no EXCEPTION handler: see FAIL-CLOSED BY DESIGN above.
    return old;
end;
$$;

comment on function public.record_storage_object_deletion() is
    'INC-002 containment trigger. Fail-closed: a journal failure aborts the delete rather than orphaning bytes with no index.';

revoke execute on function public.record_storage_object_deletion() from public, anon, authenticated;

-- AFTER DELETE, row-level: fires only once storage.protect_delete (BEFORE, statement-level) has
-- already permitted the statement, so it does not weaken that guard. It also captures legitimate
-- Storage API deletions; `deleted_by_role` records which role performed the delete so the P06
-- worker can distinguish them, and reconciliation handles bytes that are already gone.
-- `deleted_by_role` therefore records `session_user` (the connected role), not the definer.
--
-- FRAGILITY: `storage.objects` is owned by supabase_storage_admin and managed by the platform.
-- A Supabase Storage upgrade may drop this trigger. P00-101 requires an explicit re-check after
-- any platform upgrade; the journal is not self-healing.
drop trigger if exists journal_objects_delete on storage.objects;

create trigger journal_objects_delete
    after delete on storage.objects
    for each row
    execute function public.record_storage_object_deletion();
