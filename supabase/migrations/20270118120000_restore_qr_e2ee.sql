-- Remove the MLS experiment while retaining QR-era E2EE, notifications, the chat UI, and
-- the independent starred-message cursor migration. All user-authored new messages must be
-- sealed (verified QR direct or signed sender-key group), not silently sent as plaintext.
--
-- The former MLS migrations are absent from the repo. This migration reconciles a deployed
-- project, including its ledger. It is also safe on a fresh QR-only schema. Delete the
-- `mls-media` objects AND bucket through the Storage API FIRST: direct storage table DELETE
-- would orphan physical bytes. This script aborts if any MLS media or bucket remains.
-- Keep auth.users, QR device keys, friendships, profile/sticker/media buckets, APNs secrets,
-- and every non-MLS migration. Conversations that contain MLS protocol state are deleted:
-- a QR client cannot decrypt their opaque MLS wires or safely re-use their client IDs.

-- Fail before changing any schema if physical MLS media cleanup has not completed.
do $$
begin
    if exists (select 1 from storage.objects where bucket_id = 'mls-media')
       or exists (select 1 from storage.buckets where id = 'mls-media') then
        raise exception 'Delete MLS media and bucket via the Storage API before the QR rollback';
    end if;
end;
$$;

-- Pre-existing table triggers installed solely for MLS (including its global write guards).
-- Never remove the QR sender-key rotation, notification, edit, or attachment triggers.
do $$
declare
    item record;
begin
    for item in
        select n.nspname, c.relname, t.tgname
        from pg_catalog.pg_trigger t
        join pg_catalog.pg_class c on c.oid = t.tgrelid
        join pg_catalog.pg_namespace n on n.oid = c.relnamespace
        where not t.tgisinternal and n.nspname in ('public', 'storage')
          and c.relname not like 'mls_%'
          and (t.tgname like '%mls%' or t.tgname like '%first_release%')
    loop
        execute format('drop trigger %I on %I.%I', item.tgname, item.nspname, item.relname);
    end loop;
end;
$$;

-- Only conversations born under or activated into MLS are unsafe to carry into QR.
-- Their cascaded opaque wires and sessions are removed; accounts and non-MLS chats survive.
do $$
begin
    if to_regclass('public.mls_conversation_sessions') is not null then
        execute 'delete from public.conversations where id in '
             || '(select conversation_id from public.mls_conversation_sessions)';
    end if;
    if exists (
        select 1 from information_schema.columns
        where table_schema = 'public' and table_name = 'conversations'
          and column_name = 'mls_from_creation'
    ) then
        execute 'delete from public.conversations where mls_from_creation';
    end if;
end;
$$;

-- Restore every QR function that the MLS migrations replaced. In particular, keep DSAR
-- account erasure, Chats/Archive, old read receipts, group invites, badge and key rotation.
-- bump_group_key_epoch_on_device_key_change (from 20261121120000_group_key_delivery.sql)
create or replace function public.bump_group_key_epoch_on_device_key_change()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    affected_group uuid;
    old_user uuid;
    new_user uuid;
    rotate boolean := false;
begin
    if tg_op = 'INSERT' then
        new_user := new.user_id;
        rotate := true;
    elsif tg_op = 'DELETE' then
        old_user := old.user_id;
        rotate := true;
    else
        old_user := old.user_id;
        new_user := new.user_id;
        rotate := old.user_id is distinct from new.user_id or old.public_key is distinct from new.public_key;
        if not rotate and old.created_at is distinct from new.created_at then
            select exists (select 1 from public.device_keys dk
                where dk.user_id = new.user_id and dk.id <> new.id and dk.public_key <> new.public_key) into rotate;
        end if;
    end if;
    if rotate then
        -- Stable ordering reduces deadlocks for users who belong to several groups.
        for affected_group in
            select c.id from public.conversations c
            where c.kind = 'group' and exists (
                select 1 from public.conversation_participants cp
                where cp.conversation_id = c.id and (cp.user_id = old_user or cp.user_id = new_user)
            ) order by c.id for update of c
        loop
            update public.conversations set group_sender_key_version = group_sender_key_version + 1 where id = affected_group;
        end loop;
    end if;
    if tg_op = 'DELETE' then return old; else return new; end if;
end;
$$;

-- delete_account (from 20261031120000_dsar_data_export.sql)
create or replace function public.delete_account(
    p_email text,
    p_code text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_email text := lower(btrim(coalesce(p_email, '')));
    v_code text := regexp_replace(coalesce(p_code, ''), '[[:space:]]+', '', 'g');
    v_user_email text;
    v_reauth_token text;
    v_reauth_sent_at timestamptz;
    v_token_hash text;
    v_username text;
    v_display_label text;
    v_deleted_conversations uuid[] := '{}'::uuid[];
    v_surviving_groups uuid[] := '{}'::uuid[];
    v_affected_conversations uuid[] := '{}'::uuid[];
    v_conv record;
    v_conv_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    select lower(btrim(coalesce(u.email, ''))), u.reauthentication_token, u.reauthentication_sent_at
    into v_user_email, v_reauth_token, v_reauth_sent_at
    from auth.users u
    where u.id = me
    for update;

    if not found then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    if v_email = '' or v_user_email = '' or v_email <> v_user_email then
        raise exception 'account_deletion_email_mismatch' using errcode = 'MC022';
    end if;

    if v_code !~ '^[0-9]{6,10}$' then
        raise exception 'account_deletion_invalid_code' using errcode = 'MC023';
    end if;

    v_token_hash := encode(
        extensions.digest(convert_to(v_user_email || v_code, 'UTF8'), 'sha224'),
        'hex'
    );

    if not (
        (
            coalesce(v_reauth_token, '') <> ''
            and v_reauth_token = v_token_hash
            and v_reauth_sent_at is not null
            and v_reauth_sent_at >= now() - interval '15 minutes'
        )
        or exists (
            select 1
            from auth.one_time_tokens ott
            where ott.user_id = me
              and ott.token_type = 'reauthentication_token'::auth.one_time_token_type
              and ott.token_hash = v_token_hash
              and ott.created_at >= now() - interval '15 minutes'
        )
    ) then
        raise exception 'account_deletion_invalid_code' using errcode = 'MC023';
    end if;

    select p.username, coalesce(nullif(btrim(p.display_name), ''), '@' || p.username)
    into v_username, v_display_label
    from public.profiles p
    where p.id = me;

    -- Lock every conversation the user participates in (deterministic order avoids deadlocks).
    for v_conv in
        select c.id, c.kind
        from public.conversations c
        where exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = c.id
              and cp.user_id = me
        )
        order by c.id
        for update
    loop
        if v_conv.kind = 'direct' or not exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv.id
              and cp.user_id <> me
        ) then
            v_deleted_conversations := array_append(v_deleted_conversations, v_conv.id);
            perform public.signal_conversation_participants(v_conv.id);
            perform public.broadcast_signal(
                'conversation:' || v_conv.id,
                'messages_changed',
                jsonb_build_object('conversation_id', v_conv.id)
            );
        else
            v_surviving_groups := array_append(v_surviving_groups, v_conv.id);
        end if;
    end loop;

    -- Collect all surviving conversations whose messages, reactions, or poll votes change.
    select coalesce(array_agg(distinct sub.conversation_id), '{}'::uuid[])
    into v_affected_conversations
    from (
        select unnest(v_surviving_groups) as conversation_id
        union
        select m.conversation_id
        from public.messages m
        where m.conversation_id <> all (v_deleted_conversations)
          and (
              m.sender_id = me
              or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label)
          )
        union
        select m.conversation_id
        from public.message_reactions r
        join public.messages m on m.id = r.message_id
        where r.user_id = me
          and m.conversation_id <> all (v_deleted_conversations)
        union
        select m.conversation_id
        from public.message_poll_votes v
        join public.messages m on m.id = v.message_id
        where v.user_id = me
          and m.conversation_id <> all (v_deleted_conversations)
    ) sub;

    -- Leave surviving group conversations and promote the longest-standing member if no admin remains.
    foreach v_conv_id in array v_surviving_groups
    loop
        delete from public.conversation_participants cp
        where cp.conversation_id = v_conv_id
          and cp.user_id = me;

        if exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv_id
        ) and not exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv_id
              and cp.role = 'admin'
        ) then
            update public.conversation_participants
            set role = 'admin'
            where conversation_id = v_conv_id
              and user_id = (
                  select cp.user_id
                  from public.conversation_participants cp
                  where cp.conversation_id = v_conv_id
                  order by cp.joined_at asc, cp.user_id asc
                  limit 1
              );
        end if;
    end loop;

    -- Clear group photo references that point into the deleting user's Storage folder.
    update public.conversations c
    set group_photo_path = null
    where c.kind = 'group'
      and c.group_photo_path is not null
      and c.id <> all (v_deleted_conversations)
      and (storage.foldername(c.group_photo_path))[2] = me::text;

    -- Allow direct deletion from `storage.objects` within this transaction (`storage.protect_delete`).
    perform set_config('storage.allow_delete_query', 'true', true);

    delete from storage.objects o
    where o.bucket_id in ('avatars', 'sticker-library', 'dsar-exports')
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[1] = me::text
      );

    delete from storage.objects o
    where o.bucket_id = 'chat-media'
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[2] = me::text
          or (storage.foldername(o.name))[1] = any (
              select d::text from unnest(v_deleted_conversations) as d
          )
          or exists (
              select 1
              from public.message_attachments a
              join public.messages m on m.id = a.message_id
              where m.sender_id = me
                and (a.storage_path = o.name or a.thumbnail_path = o.name)
          )
      );

    -- Record PII-free sync tombstones for messages removed from surviving conversations.
    insert into public.message_tombstones (message_id, conversation_id, deleted_at)
    select m.id, m.conversation_id, now()
    from public.messages m
    where m.conversation_id <> all (v_deleted_conversations)
      and (
          m.sender_id = me
          or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label)
      )
    on conflict (message_id) do update
        set deleted_at = excluded.deleted_at;

    -- Scrub reply quotes on surviving messages that quoted any message being removed.
    update public.messages quoting
    set reply_to_id = null,
        updated_at = now()
    where quoting.reply_to_id is not null
      and quoting.conversation_id <> all (v_deleted_conversations)
      and exists (
          select 1
          from public.messages target
          where target.id = quoting.reply_to_id
            and (
                target.sender_id = me
                or public.is_system_event_for_user(target.kind, target.body, me, v_username, v_display_label)
            )
      );

    -- Bump `updated_at` on surviving messages where the user reacted or voted in a poll.
    update public.messages m
    set updated_at = now()
    where m.conversation_id <> all (v_deleted_conversations)
      and m.sender_id <> me
      and (
          exists (
              select 1
              from public.message_reactions r
              where r.message_id = m.id
                and r.user_id = me
          )
          or exists (
              select 1
              from public.message_poll_votes v
              where v.message_id = m.id
                and v.user_id = me
          )
      );

    delete from public.message_reactions where user_id = me;
    delete from public.message_poll_votes where user_id = me;
    delete from public.message_stars where user_id = me;
    delete from public.message_hidden where user_id = me;

    -- Hard-delete the user's messages and membership system events naming the user.
    delete from public.messages m
    where m.sender_id = me
       or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label);

    -- Delete direct conversations and now-empty group conversations in full.
    if cardinality(v_deleted_conversations) > 0 then
        delete from public.conversations c
        where c.id = any (v_deleted_conversations);
    end if;

    -- Refresh `last_message_at` and signal surviving affected conversations.
    foreach v_conv_id in array v_affected_conversations
    loop
        if exists (select 1 from public.conversations c where c.id = v_conv_id) then
            update public.conversations c
            set last_message_at = (
                select max(m.created_at)
                from public.messages m
                where m.conversation_id = c.id
            )
            where c.id = v_conv_id;

            perform public.broadcast_signal(
                'conversation:' || v_conv_id,
                'messages_changed',
                jsonb_build_object('conversation_id', v_conv_id)
            );
            perform public.signal_conversation_participants(v_conv_id);
        end if;
    end loop;

    -- Emit Realtime UPDATE events before hard-deleting relationship rows so connected peers'
    -- RLS-filtered Postgres Changes subscriptions (`friendshipChanges`, `blockChanges`) fire
    -- immediately and evict the deleted user from local caches (`20261025120000_user_relationships.sql`).
    update public.user_blocks
    set unblocked_at = now()
    where (blocker_id = me or blocked_id = me)
      and unblocked_at is null;

    update public.friendships
    set status = 'declined',
        responded_at = now()
    where (requester_id = me or addressee_id = me)
      and status <> 'declined';

    -- Erase DSAR exports, push tokens, preferences, sticker backups, reports, blocks, friendships, profile, and auth user.
    delete from public.dsar_export_jobs where user_id = me;
    delete from public.device_tokens where user_id = me;
    delete from public.notification_preferences where user_id = me;
    delete from public.sticker_pack_items where user_id = me;
    delete from public.sticker_packs where user_id = me;
    delete from public.user_reports where reporter_id = me or reported_id = me;
    delete from public.user_blocks where blocker_id = me or blocked_id = me;
    delete from public.friendships where requester_id = me or addressee_id = me;
    delete from public.conversation_participants where user_id = me;
    delete from public.profiles where id = me;
    delete from auth.users where id = me;
end;
$$;

-- delete_conversation (from 20261028120000_conversation_archive.sql)
create or replace function public.delete_conversation(p_conversation_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    -- The read cursor is left alone: the peer must not see "seen" ticks for unread messages.
    update public.conversation_participants
    set cleared_at = now(), hidden_at = now(), archived_at = null
    where conversation_id = p_conversation_id
      and user_id = me;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- Hidden messages before the cut are covered by cleared_at now.
    delete from public.message_hidden h
    using public.messages m
    where h.user_id = me
      and m.id = h.message_id
      and m.conversation_id = p_conversation_id;

    perform public.broadcast_signal(
        'inbox:' || me,
        'conversations_changed',
        jsonb_build_object('conversation_id', p_conversation_id)
    );
end;
$$;

-- get_unread_message_count (from 20261016120000_notifications.sql)
create or replace function public.get_unread_message_count(p_user_id uuid)
returns integer
language sql
stable
security definer
set search_path = ''
as $$
    select least(
        coalesce(sum(unread.total), 0),
        99
    )::integer
    from public.conversation_participants participant
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = participant.conversation_id
              and m.sender_id <> participant.user_id
              and m.deleted_at is null
              and (participant.last_read_at is null or m.created_at > participant.last_read_at)
              and (participant.cleared_at is null or m.created_at > participant.cleared_at)
            limit 100
        ) unread_messages
    ) unread
    where participant.user_id = p_user_id;
$$;

-- handle_group_membership_notification (from 20261016120000_notifications.sql)
create or replace function public.handle_group_membership_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    is_group boolean;
begin
    select c.kind = 'group' into is_group
    from public.conversations c
    where c.id = new.conversation_id;

    if not coalesce(is_group, false) then
        return null;
    end if;

    perform public.dispatch_notification_push(
        jsonb_build_object(
            'type', 'group_member_added',
            'conversation_id', new.conversation_id,
            'member_id', new.user_id,
            'actor_id', auth.uid()
        )
    );
    return null;
end;
$$;

-- mark_conversation_read (from 20261008200000_messaging.sql)
create or replace function public.mark_conversation_read(p_conversation_id uuid, p_last_message_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    read_up_to timestamptz;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    select m.created_at into read_up_to
    from public.messages m
    where m.id = p_last_message_id
      and m.conversation_id = p_conversation_id;

    if read_up_to is null then
        return;
    end if;

    update public.conversation_participants cp
    set last_read_at = read_up_to
    where cp.conversation_id = p_conversation_id
      and cp.user_id = me
      and (cp.last_read_at is null or cp.last_read_at < read_up_to);
end;
$$;

-- MLS-only Storage policies, functions and transport tables. The single non-MLS
-- get_starred_messages_page function is intentionally retained.
drop policy if exists "Members can read MLS ciphertext media" on storage.objects;
drop policy if exists "Members can upload MLS ciphertext media into their own folder" on storage.objects;

do $$
declare
    signatures text[];
    signature text;
begin
    -- Materialize signatures before CASCADE can drop a function later in the cursor.
    select array_agg(p.oid::regprocedure::text) into signatures
    from pg_catalog.pg_proc p
    join pg_catalog.pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public' and (
        p.proname like '%mls%'
        or p.proname in (
            'legacy_chat_media_allowed',
            'purge_first_release_legacy_sidecars_on_delete',
            'reject_first_release_legacy_message_write',
            'reject_first_release_legacy_sidecar_write',
            'reject_first_release_legacy_storage_write',
            'reject_first_release_plain_group_metadata'
        )
    );
    foreach signature in array coalesce(signatures, '{}'::text[]) loop
        -- All non-MLS dependencies were removed above/restored to their QR definitions.
        execute format('drop function if exists %s cascade', signature);
    end loop;
end;
$$;

do $$
declare
    item record;
begin
    for item in
        select c.relname as table_name
        from pg_catalog.pg_class c
        join pg_catalog.pg_namespace n on n.oid = c.relnamespace
        where n.nspname = 'public' and c.relkind = 'r' and c.relname like 'mls_%'
    loop
        execute format('drop table if exists public.%I cascade', item.table_name);
    end loop;
end;
$$;

alter table public.conversations drop column if exists mls_from_creation;
alter table public.conversation_participants
    drop column if exists mls_join_delivery_order,
    drop column if exists mls_read_delivery_order,
    drop column if exists mls_clear_delivery_order;

-- The MLS bucket was removed through the Storage API before this migration. Other buckets stay.

-- Restore exactly the pre-MLS chat-media upload policy, with participant and folder checks.
-- New clients upload encrypted bytes; no unverified direct/group draft reaches this policy.
drop policy if exists "Participants can upload chat media into their own folder" on storage.objects;
create policy "Participants can upload chat media into their own folder"
    on storage.objects for insert to authenticated
    with check (
        bucket_id = 'chat-media'
        and (storage.foldername(name))[2] = (select auth.uid())::text
        and array_length(storage.foldername(name), 1) = 3
        and public.is_conversation_participant(public.chat_media_conversation_id(name))
    );

-- A new QR group must be sealed from birth. Existing QR groups (if any) rotate once on
-- enablement. The admin rollout switch may never disable encryption in this release.
alter table public.conversations alter column group_e2ee_enabled set default true;
update public.conversations
set group_e2ee_enabled = true,
    group_sender_key_version = group_sender_key_version + 1
where kind = 'group' and not group_e2ee_enabled;

create or replace function public.set_group_e2ee_enabled(p_group_id uuid, p_enabled boolean)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    previous boolean;
begin
    if p_enabled is distinct from true then
        raise exception 'group_encryption_required' using errcode = 'EG013';
    end if;
    select c.group_e2ee_enabled into previous
    from public.conversations c where c.id = p_group_id and c.kind = 'group' for update;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if not previous then
        update public.conversations
        set group_e2ee_enabled = true, group_sender_key_version = group_sender_key_version + 1
        where id = p_group_id;
    end if;
    return previous;
end;
$$;
revoke execute on function public.set_group_e2ee_enabled(uuid, boolean)
    from public, anon, authenticated;

-- A privileged legacy RPC is not a plaintext back door if an older client calls it.
-- Server-authored group membership events are metadata, not user-authored chat content.
create function public.reject_qr_plaintext_message()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.kind <> 'system' and new.deleted_at is null
       and new.is_encrypted is distinct from true then
        raise exception 'encrypted_message_required' using errcode = 'EE008';
    end if;
    return new;
end;
$$;
revoke execute on function public.reject_qr_plaintext_message() from public, anon, authenticated;
create trigger messages_qr_ciphertext_guard
    before insert or update on public.messages
    for each row execute function public.reject_qr_plaintext_message();

-- Re-open only the QR RPC entry points revoked by the MLS cutover. Plaintext message
-- insert/update is still rejected by the ciphertext trigger above. No obsolete overloads
-- exist in this deployment; these are the exact deployed signatures.
grant execute on function public.add_group_members(uuid,uuid[]) to authenticated;
grant execute on function public.create_direct_conversation(uuid) to authenticated;
grant execute on function public.create_group_conversation(text,uuid[]) to authenticated;
grant execute on function public.create_poll(uuid,uuid,text,text[],boolean,uuid) to authenticated;
grant execute on function public.edit_encrypted_message(uuid,text,text,text) to authenticated;
grant execute on function public.edit_group_encrypted_message(uuid,text,text,text,text,integer) to authenticated;
grant execute on function public.edit_message(uuid,text) to authenticated;
grant execute on function public.forward_message(uuid,uuid,uuid) to authenticated;
grant execute on function public.leave_group_conversation(uuid) to authenticated;
grant execute on function public.publish_group_key_deliveries(uuid,integer,jsonb) to authenticated;
grant execute on function public.publish_group_sender_key(uuid,text,text,integer) to authenticated;
grant execute on function public.remove_group_member(uuid,uuid) to authenticated;
grant execute on function public.rename_group_conversation(uuid,text) to authenticated;
grant execute on function public.rotate_group_sender_keys(uuid) to authenticated;
grant execute on function public.search_messages(uuid,text,timestamptz,uuid,integer) to authenticated;
grant execute on function public.search_my_conversations(text,timestamptz,uuid,boolean,boolean,integer) to authenticated;
grant execute on function public.search_my_group_conversations(text,uuid,timestamptz,uuid,integer) to authenticated;
grant execute on function public.send_encrypted_message(uuid,uuid,text,text,text,public.message_kind) to authenticated;
grant execute on function public.send_group_encrypted_message(uuid,uuid,text,text,text,text,integer,public.message_kind) to authenticated;
grant execute on function public.send_message(uuid,uuid,public.message_kind,text,jsonb,jsonb,uuid,jsonb,boolean) to authenticated;
grant execute on function public.set_encrypted_poll_ballot(uuid,text,text,text,text,integer) to authenticated;
grant execute on function public.set_group_member_role(uuid,uuid,text) to authenticated;
grant execute on function public.set_group_photo(uuid,text) to authenticated;
grant execute on function public.set_message_reaction(uuid,text) to authenticated;
grant execute on function public.vote_poll(uuid,uuid[]) to authenticated;

comment on function public.delete_account(text, text) is
    'Permanently deletes the signed-in user''s account and all associated data (including DSAR exports) after verifying their email and reauthentication OTP code (ADR 0036, ADR 0037).';
comment on function public.get_starred_messages_page(timestamptz, uuid, integer) is
    'Visible stars for the authenticated user, strictly before a (created_at, id) cursor.';

-- Keep the non-MLS composite starred cursor (20261214120000) in both Git and the ledger;
-- remove ONLY the 46 MLS migration records. A fresh QR project has none to delete.
delete from supabase_migrations.schema_migrations
where version between '20261202120000' and '20270117120000'
  and (name like 'mls_%' or name = 'account_deletion_mls_group_exit');

notify pgrst, 'reload schema';
