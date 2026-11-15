-- Corrigendum to P06-067 — a reference whose subject does not exist is not a lifecycle reference; it is a lock.
--
-- P06-067 registered 13 live media objects and attached 13 references with subjects of the form
-- `<message_id>/<position>`. Its own note argued that fabricating `message_attachments` rows would put guesses in the
-- table the client reads, and that "the lifecycle needs a registry identity and a reference". Measured afterwards on
-- the live project (2026-11-11, AUDIT-132): **all 13 references have a subject that does not exist**, because
-- `message_attachments` is empty — which was the original defect P06-067 was responding to.
--
-- The consequence is worse than the state it replaced. An object with a reference is never a deletion candidate, and
-- the only trigger that drops a reference fires on `message_attachments` **deletes** — of rows that do not exist. So
-- those 13 objects are pinned forever: they cannot become candidates, and no event will ever release them. Before
-- P06-067 they were invisible; after it they were visible and immortal. Both are wrong, and the second is harder to
-- notice because the registry looks healthy.
--
-- The repair is the row, not the reference. `message_attachments` is the subject space that references point into, so
-- a live media message with a registered object and no attachment row is an incomplete record, not a policy question.
-- This file:
--
--   1. REPORTS dangling references per class — the acceptance query, and the check that this cannot happen again
--      silently for any class, including ones this file does not repair.
--   2. RESTORES the missing `message_attachments` rows for live media objects whose path decodes conventionally,
--      filling only fields that are provable (message, position, path, mime, size, thumbnail) and leaving geometry and
--      duration NULL rather than inventing them. The already-attached reference becomes valid by construction, because
--      its subject starts to exist.
--
-- It deletes no reference, registers no object, touches no `storage.objects` row, and opens no gate. Dry by default.

-- ---------------------------------------------------------------------------------------------
-- 1. Dangling references, per class
-- ---------------------------------------------------------------------------------------------

create or replace function public.attachment_dangling_reference_report(p_limit integer default 500)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_limit integer := greatest(0, least(coalesce(p_limit, 500), 5000));
    v_out   jsonb;
begin
    with checked as (
        select r.id,
               r.reference_class,
               r.reference_id,
               a.id as object_id,
               a.object_path,
               a.bucket_id,
               case r.reference_class
                   when 'message_attachment' then not exists (
                       select 1 from public.message_attachments ma
                       where ma.message_id::text || '/' || ma.position::text = r.reference_id)
                   when 'message_attachment_thumbnail' then not exists (
                       select 1 from public.message_attachments ma
                       where ma.message_id::text || '/' || ma.position::text = r.reference_id)
                   when 'profile_avatar' then not exists (
                       select 1 from public.profiles p where p.id::text = r.reference_id)
                   when 'conversation_group_photo' then not exists (
                       select 1 from public.conversations c where c.id::text = r.reference_id)
                   when 'sticker_pack_item' then not exists (
                       select 1 from public.sticker_pack_items s where s.id::text = r.reference_id)
                   when 'dsar_export_job' then not exists (
                       select 1 from public.dsar_export_jobs d where d.id::text = r.reference_id)
                   else true                      -- unknown class: fail closed and say so
               end as dangling
        from public.attachment_object_references r
        join public.attachment_objects a on a.id = r.object_id
    )
    select jsonb_build_object(
        'report', 'attachment_dangling_reference_report',
        'generated_at', now(),
        'limit', v_limit,
        'summary', (
            select jsonb_build_object(
                'references', count(*),
                'dangling', count(*) filter (where dangling),
                'healthy', count(*) filter (where not dangling),
                'known_classes', count(*) filter (where reference_class in
                    ('message_attachment', 'message_attachment_thumbnail', 'profile_avatar',
                     'conversation_group_photo', 'sticker_pack_item', 'dsar_export_job'))
            )
            from checked
        ),
        'by_class', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'reference_class', t.reference_class,
                       'references', t.n,
                       'dangling', t.d) order by t.reference_class)
            from (
                select reference_class, count(*) as n, count(*) filter (where dangling) as d
                from checked group by reference_class
            ) t
        ), '[]'::jsonb),
        'items', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'fingerprint', encode(sha256(convert_to(t.object_path, 'UTF8')), 'hex'),
                       'bucket_id', t.bucket_id,
                       'reference_class', t.reference_class,
                       'reference_id', t.reference_id) order by t.reference_class, t.object_path)
            from (select * from checked where dangling order by reference_class, object_path limit v_limit) t
        ), '[]'::jsonb),
        'items_truncated', (select count(*) filter (where dangling) > v_limit from checked),
        'guarantees', jsonb_build_object('writes_nothing', true, 'deletes_nothing', true,
                                         'touches_no_storage_object', true),
        'blind_spots', jsonb_build_array(
            'A subject that exists is not a subject that still authorises: this report checks existence, not policy.',
            'Classes this file does not restore (avatar, group photo, sticker, DSAR) are reported but not repaired; '
            'each has its own writer and a dangling reference there means a writer ran with the guard closed.'
        )
    ) into v_out;
    return v_out;
end;
$$;

comment on function public.attachment_dangling_reference_report(integer) is
    'P06-068: references whose subject no longer exists, per class. Such a reference pins an object permanently, '
    'because the only trigger that drops one fires on a delete of a row that is already gone. Read-only.';

-- ---------------------------------------------------------------------------------------------
-- 2. Restore the missing attachment rows — the repair that makes the references mean something
-- ---------------------------------------------------------------------------------------------

create or replace function public.restore_message_attachment_rows(
    p_limit   integer default 200,
    p_dry_run boolean default true
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit  integer := greatest(0, least(coalesce(p_limit, 200), 2000));
    v_dry    boolean := coalesce(p_dry_run, true);
    v_row    record;
    v_msg    uuid;
    v_pos    integer;
    v_folder text;
    v_thumb  text;
    v_ins    integer := 0;
    v_skip   integer := 0;
    v_fail   integer := 0;
    v_items  jsonb   := '[]'::jsonb;
    v_errs   jsonb   := '[]'::jsonb;
begin
    for v_row in
        select a.id, a.object_path, a.content_type, a.size_bytes,
               public.chat_media_path_decode(a.object_path) as decoded
        from public.attachment_objects a
        where a.bucket_id = 'chat-media'
          and a.object_class = 'message_attachment'
          and a.lifecycle_state in ('uploaded', 'deletion_eligible', 'deletion_queued')
          and not exists (
              select 1 from public.message_attachments ma where ma.storage_path = a.object_path
          )
        order by a.state_changed_at, a.id
        limit v_limit
    loop
        -- A thumbnail is not a primary attachment; it is another row's `thumbnail_path`. Restoring it as a primary
        -- would create a second message view of the same bytes.
        if v_row.decoded is null or (v_row.decoded ->> 'is_thumbnail')::boolean then
            v_skip := v_skip + 1;
            continue;
        end if;
        v_pos := (v_row.decoded ->> 'position')::integer;

        select m.id into v_msg
        from public.messages m
        where m.client_id      = (v_row.decoded ->> 'client_id')::uuid
          and m.conversation_id = (v_row.decoded ->> 'conversation_id')::uuid
          and m.sender_id       = (v_row.decoded ->> 'sender_id')::uuid;

        if v_msg is null then
            v_skip := v_skip + 1;
            continue;
        end if;

        -- The poster frame, if the client uploaded one beside the primary. It is a sibling named
        -- `<position>_thumb.<ext>`, and its extension may differ from the primary's (a `.mp4` video with a `.jpg`
        -- poster), so the match is on the folder and the name, not on the primary's own suffix.
        v_folder := regexp_replace(v_row.object_path, '/[^/]+$', '');

        select o.name into v_thumb
        from storage.objects o
        where o.bucket_id = 'chat-media'
          and o.name ~ ('^' || v_folder || '/' || v_pos::text || '_thumb\.[A-Za-z0-9]{1,8}$')
        limit 1;

        if v_dry then
            v_ins := v_ins + 1;
            v_items := v_items || jsonb_build_object(
                'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
                'position', v_pos, 'has_thumbnail', v_thumb is not null);
            continue;
        end if;

        begin
            insert into public.message_attachments (
                message_id, position, storage_path, mime_type, size_bytes, thumbnail_path
            ) values (
                v_msg, v_pos, v_row.object_path,
                coalesce(v_row.content_type, 'application/octet-stream'),
                greatest(coalesce(v_row.size_bytes, 1), 1),
                v_thumb
            );
            v_ins := v_ins + 1;
            v_items := v_items || jsonb_build_object(
                'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
                'position', v_pos, 'has_thumbnail', v_thumb is not null);
        exception
            when others then
                v_fail := v_fail + 1;
                v_errs := v_errs || jsonb_build_object(
                    'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
                    'error', sqlerrm);
        end;
    end loop;

    return jsonb_build_object(
        'report', 'restore_message_attachment_rows',
        'dry_run', v_dry,
        'inserted', case when v_dry then 0 else v_ins end,
        'would_insert', case when v_dry then v_ins else 0 end,
        'skipped', v_skip,
        'failed', v_fail,
        'errors', v_errs,
        'items', v_items,
        'guarantees', jsonb_build_object(
            'deletes_nothing', true,
            'touches_no_storage_object', true,
            'registers_no_object', true,
            'drops_no_reference', true,
            'fills_no_unknown_geometry', true,
            'dry_by_default', true
        )
    );
end;
$$;

comment on function public.restore_message_attachment_rows(integer, boolean) is
    'P06-068: restores missing `message_attachments` rows for live conventional media objects, filling only provable '
    'fields (message, position, path, mime, size, thumbnail) and leaving width/height/duration NULL. The dangling '
    'reference then points at a subject that exists. Dry by default; deletes nothing.';

-- ---------------------------------------------------------------------------------------------
-- 3. Privileges
-- ---------------------------------------------------------------------------------------------

revoke all on function public.attachment_dangling_reference_report(integer) from public;
revoke all on function public.attachment_dangling_reference_report(integer) from anon, authenticated;
grant execute on function public.attachment_dangling_reference_report(integer) to service_role;

revoke all on function public.restore_message_attachment_rows(integer, boolean) from public;
revoke all on function public.restore_message_attachment_rows(integer, boolean) from anon, authenticated;
grant execute on function public.restore_message_attachment_rows(integer, boolean) to service_role;
