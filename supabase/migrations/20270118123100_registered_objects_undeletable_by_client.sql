-- P06-069 §5 decision (2026-11-11): a **registered** object cannot be deleted by a signed-in client.
--
-- THE HOLE, STATED EXACTLY. The `chat-media` delete policy was written to protect *sent attachments*:
--
--     using (bucket_id = 'chat-media' and owner_id = auth.uid()
--            and not exists (select 1 from public.message_attachments a
--                            where a.storage_path = objects.name or a.thumbnail_path = objects.name))
--
-- A group photo has a registry row and no `message_attachments` row, so the predicate was satisfied and the client could
-- delete it — which is precisely what happened on 2026-11-11 (journal row 40): the app erased a replaced photo through the
-- Storage API and left the registry claiming bytes the catalog no longer had. The trigger in `20270118123000` makes the
-- registry truthful after that fact; this migration removes the fact.
--
-- THE THREE OPTIONS THAT WERE CONSIDERED, and why this one:
--   1. **A reservation-scoped time window** — allow deletes only while an upload reservation is live and unexpired. Precise,
--      but it couples the Storage policy to `reservation_expires_at` and would still permit deleting an object that got
--      registered between the check and the delete.
--   2. **A service-role cleanup endpoint** — move the client's cleanup behind a function that decides. Correct in principle,
--      but it adds a new remote call on every cancelled upload and a new way for a client to ask the server to erase bytes,
--      which is the shape ADR 0070 is trying to remove.
--   3. **The registry decides** (chosen): a delete is permitted only when the object has **no registry row at all**. An
--      unregistered object is, by definition, one no lifecycle path has claimed — a cancelled or failed upload. A registered
--      object belongs to the lifecycle, and the worker is the only thing allowed to erase it.
--
-- SCOPE, DELIBERATELY NARROW. Only `chat-media`. The same pattern exists for `avatars` and `sticker-library`, but their clients
-- still delete replaced objects directly, and narrowing their policies now would break avatar and sticker replacement in a way
-- nobody has tested. Those buckets are recorded as follow-ups on the same box rather than silently half-changed.
--
-- THE ONE FLOW THIS WILL CONSTRAIN LATER, stated now so it is not discovered as a breakage. Today the app uploads chat media
-- directly, so an abandoned upload has no registry row and remains deletable — the behaviour this policy preserves. When the
-- client adopts the reservation path (P06-011), an abandoned upload will have a `reserved` row and its delete will be refused.
-- The correct exit at that point is `release_upload_reservation`, not a wider policy: the reservation exists precisely so that
-- cleanup is decided by the registry rather than by whoever holds the path.
--
-- WHAT THIS DOES NOT DO. It does not stop an upload from creating an object and abandoning it; that object stays unregistered
-- and therefore deletable, which is the orphan case P06-035 counts. It does not change the worker, which runs as
-- `service_role` and bypasses RLS. And it does not make the client's `media.delete` call disappear — that is the Kotlin change
-- in `docs/qa/p06-069-client-erasure-spec.md`. This is the server refusing, so that a client that forgets still cannot erase.

create or replace function public.catalog_object_is_registered(p_bucket_id text, p_object_name text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    -- `authenticated` holds no privilege on the registry, and a policy predicate runs as the caller, so the question is asked
    -- through a definer function with a two-argument signature that can only answer this one thing.
    select exists (
        select 1
          from public.attachment_objects a
         where a.bucket_id   = p_bucket_id
           and a.object_path = p_object_name
    );
$$;

comment on function public.catalog_object_is_registered(text, text) is
    'P06-069: true when the object has a registry row. Used by the chat-media delete policy so a signed-in client can clean up '
    'an abandoned upload but can never erase a lifecycle-managed object.';

revoke execute on function public.catalog_object_is_registered(text, text) from public, anon;
grant execute on function public.catalog_object_is_registered(text, text) to authenticated, service_role;

-- Replaces the policy with the same ownership predicate plus the registry guard. The `message_attachments` clause is kept:
-- historical objects can carry that row without a registry row, and dropping the older guard to add the newer one would
-- reopen the hole it was written for.
drop policy if exists "Senders can delete their unsent chat media" on storage.objects;

create policy "Senders can delete their unsent chat media"
    on storage.objects for delete
    to authenticated
    using (
        bucket_id = 'chat-media'
        and owner_id = (select auth.uid())::text
        and not exists (
            select 1
            from public.message_attachments a
            where a.storage_path = objects.name
               or a.thumbnail_path = objects.name
        )
        -- P06-069: a registered object is lifecycle-managed. Only the worker erases those, through the Storage API, after the
        -- registry says the bytes should go.
        and not public.catalog_object_is_registered(bucket_id, name)
    );
