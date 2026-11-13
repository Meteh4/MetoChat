-- P06-026 support — the erasure journal is append-only by construction, not by convention.
--
-- P06-026's acceptance is that metadata loss cannot hide an object whose physical deletion failed. The registry side of
-- that is already structural: no code path deletes an `attachment_objects` row except `sweep_expired_upload_reservations`,
-- and that one refuses any row with a reference or with a catalog object (so bytes may exist), re-checks its own
-- predicate at delete time, and never touches a row that has entered the deletion path. Verified live 2026-11-11
-- (AUDIT-133): 0 rows at `reserved`, and all 6 registry rows whose catalog object is absent but which are not confirmed
-- erasures are still present — including the dead letter — so nothing has been hidden by removing its record.
--
-- The journal side was weaker. `storage_deletion_journal` had its grants revoked from public/anon/authenticated, but
-- **no trigger** stopped an UPDATE or a DELETE by a role that can reach it. "Append-only" was therefore a naming
-- convention and a documentation claim, not a property of the database. A journal that can be edited cannot be
-- evidence, and the whole point of keeping a row per erasure is that the row is not the registry's opinion but the
-- record of an event.
--
-- This file makes it structural: a BEFORE UPDATE OR DELETE trigger that raises, and the UPDATE/DELETE privileges
-- revoked from the roles this project uses. INSERT and SELECT are untouched — the worker must still append.

create or replace function public.storage_deletion_journal_immutable()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    -- The message names the operation and nothing else: a journal row is an event, so there is no correct edit and no
    -- correct deletion. Allowing a "correction" would only move the question to who gets to correct it.
    raise exception 'storage_deletion_journal is append-only: % is not permitted', tg_op
        using errcode = 'MC026';
end;
$$;

comment on function public.storage_deletion_journal_immutable() is
    'P06-026: refuses UPDATE and DELETE on the erasure journal. A row is the record of an event; there is no correct '
    'edit, and a journal that can be edited is not evidence.';

drop trigger if exists storage_deletion_journal_append_only on public.storage_deletion_journal;
create trigger storage_deletion_journal_append_only
    before update or delete on public.storage_deletion_journal
    for each row
    execute function public.storage_deletion_journal_immutable();

-- Belt as well as tag: the trigger is the enforcement, the revoke is the ordinary privilege surface, and having both
-- means a future role granted casually still cannot edit history.
revoke update, delete on public.storage_deletion_journal from public, anon, authenticated, service_role;
grant insert, select on public.storage_deletion_journal to service_role;
