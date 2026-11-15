-- Copyright MetoChat contributors.
-- P06-061: link-preview temporary objects must have an owner, an expiry and a cleanup path that does not
-- bypass the physical-object lifecycle.
--
-- PROBLEM. `purge_expired_link_previews` expired cache rows and then erased the thumbnails by deleting their
-- rows from `storage.objects` after lifting `storage.protect_delete` with `storage.allow_delete_query`.
-- Drift note §D6 is down to this one function: "1 `storage.objects` DELETE, 1 `allow_delete_query` bypass".
-- It is the last SQL erasure path in the database, and it is the reason the P06-024 worker cannot yet be
-- described as the only way bytes leave Storage.
--
-- PROVENANCE, CHECKED BEFORE REWRITING. The live definition was compared to the repository by content: live
-- `prosrc` is **1683** bytes — the same length as the committed body, comments included — and normalised
-- (comments stripped, whitespace collapsed) it is **1301** bytes / md5
-- **`082f4678701d175943ebe46a866845ce`**, exactly the normalised form of `20261106120100`. Nothing here
-- adopts unreviewed deployed code.
--
-- WHAT THIS FILE DOES — one replacement inside one function, and nothing else:
--   * removes the `allow_delete_query` bypass and the `delete from storage.objects` it enabled;
--   * derives each thumbnail's object path with `attachment_path_from_public_url` — the same helper the
--     capture trigger uses — instead of a regexp that kept any query string and therefore could never match
--     the registry row it was looking for;
--   * releases the cache-side reference explicitly, so a closed `attachment_reference_guard_enabled` cannot
--     leave a thumbnail referenced forever;
--   * queues the thumbnails that nothing references any more as `deletion_eligible`, which is the state the
--     P06-024 worker leases and `record_attachment_deletion_outcome` completes. The two `not exists`
--     URL-substring subqueries are replaced by the reference count the registry already maintains;
--   * keeps the batch bound, the `for update skip locked` behaviour and the return value (rows deleted from
--     the cache) unchanged.
--
-- THE ACCEPTANCE, IN ITS OWN TERMS. "Temporary preview data has an owner, expiry, and Storage API/local
-- cleanup path": the owner is the `link_preview_cache`/`link_preview_message` reference and the registry row
-- capture creates (P06-006); the expiry is `expires_at` plus this purge; the cleanup path is the queue and
-- the worker's Storage API call. All three now exist without SQL writing the catalog.
--
-- WHAT IT DOES NOT DO:
--   * It erases nothing. Until the worker is scheduled and `retention_attachment_worker_enabled` is opened,
--     expired thumbnails keep their bytes — findable, queued and attributable instead of orphaned.
--   * It does not delete registry rows, journal rows or unregistered thumbnails. A path with no registry row
--     is counted and warned about, never deleted.
--   * It does not change what the cache table holds: expired rows are still deleted, and the function still
--     returns how many it deleted.
--
-- THE ACCEPTANCE STILL NEEDS PRODUCTION: the box closes when the deployed function shows no `storage.objects`
-- write and no bypass, and — for the erasure half — when a purge has been observed to queue and the worker to
-- record the outcome.

create or replace function public.purge_expired_link_previews(
    p_batch_limit integer default 50
) returns integer
language plpgsql
security definer
set search_path = ''
as $$declare
    v_deleted      integer := 0;
    v_doomed_hashes text[];
    v_orphan_paths  text[];
    v_hash          text;
    v_queued        integer := 0;
    v_unregistered  integer := 0;
begin
    -- P06-061: this function used to expire cache rows and then delete the thumbnails by their catalog
    -- rows, after lifting `storage.protect_delete`:
    --
    --     perform set_config('storage.allow_delete_query', 'true', true);
    --     delete from storage.objects o
    --     where o.bucket_id = 'link-previews'
    --       and o.name = any (v_orphan_names)
    --       and not exists (... live message ...)
    --       and not exists (... unexpired cache row ...);
    --
    -- Supabase documents that a catalog delete does not remove the bytes; it orphans them and destroys the
    -- only SQL record of their identity. The two `not exists` subqueries also re-implemented, by matching a
    -- URL substring, a question the registry answers exactly: `20270118121000:607-609` says so in the
    -- capture function's own words — a reference count is "exactly what a reference count answers and what
    -- purge_expired_link_previews currently re-implements with two not-exists subqueries".
    --
    -- This version asks the registry instead, and erases nothing.

    -- 1. Which cache rows have expired, and which object paths they name. The path is derived by the same
    -- helper the capture side uses, not by a regexp: `attachment_path_from_public_url` strips a query string
    -- or fragment (the client's avatar fixtures really do carry `?v=2`, AvatarPathTest.kt:19) and refuses
    -- anything outside the first-party bucket. The old regexp kept the query string, so an expired preview
    -- whose URL had one could never have matched its own registry row.
    select coalesce(array_agg(distinct d.url_hash), '{}'::text[]),
           coalesce(array_agg(distinct d.object_path) filter (where d.object_path is not null), '{}'::text[])
      into v_doomed_hashes, v_orphan_paths
      from (
          select c.url_hash,
                 public.attachment_path_from_public_url(c.preview ->> 'image_url', 'link-previews') as object_path
          from public.link_preview_cache c
          where c.expires_at <= now()
          order by c.expires_at asc
          -- The batch bound is unchanged: a purge must stay bounded whatever the caller passes.
          limit least(greatest(coalesce(p_batch_limit, 50), 1), 200)
          for update skip locked
      ) d;

    if cardinality(v_doomed_hashes) > 0 then
        -- 2. End the cache-side reference explicitly. The capture trigger does this on DELETE too, but it
        -- returns early when `attachment_reference_guard_enabled` is not 'true', and an expiry sweep that
        -- silently kept a reference whenever a gate was closed would leave the thumbnail queued behind a
        -- reference nobody would ever drop again. Releasing twice is idempotent.
        foreach v_hash in array v_doomed_hashes loop
            perform public.drop_object_references('link_preview_cache', v_hash);
        end loop;

        delete from public.link_preview_cache c
        where c.url_hash = any (v_doomed_hashes);

        get diagnostics v_deleted = row_count;

        -- 3. Queue the thumbnails nothing references any more. A message that still shows the preview holds
        -- its own `link_preview_message` reference, so it is excluded here without a URL substring test —
        -- and when that message is deleted or edited, its trigger drops the reference and the retention
        -- marking path (P06-023) can pick the object up from there.
        update public.attachment_objects o
           set lifecycle_state  = 'deletion_eligible',
               state_changed_at = now()
         where o.bucket_id = 'link-previews'
           and o.object_class = 'link_preview'
           and o.object_path = any (v_orphan_paths)
           and o.lifecycle_state = 'uploaded'
           and o.deletion_confirmed_at is null
           and not exists (
               select 1
               from public.attachment_object_references r
               where r.object_id = o.id
           );

        get diagnostics v_queued = row_count;

        -- Thumbnails with no registry row (the four the P06-035 inventory counts) are NOT deleted. Nothing in
        -- SQL may erase bytes no registry row accounts for. They are announced instead, because a purge that
        -- quietly erased nothing would otherwise report success.
        select count(*)
          into v_unregistered
          from unnest(v_orphan_paths) as p(path)
         where not exists (
             select 1
             from public.attachment_objects o
             where o.bucket_id = 'link-previews'
               and o.object_path = p.path
         );

        if v_unregistered > 0 then
            raise warning
                'purge_expired_link_previews: % thumbnail(s) have no registry row and were NOT deleted (P06-061)',
                v_unregistered;
        end if;

        -- v_queued is not logged: the registry row is the durable record, and the physical outcome is
        -- written later by `record_attachment_deletion_outcome`.
        perform v_queued;
    end if;

    return v_deleted;
end;
$$;
