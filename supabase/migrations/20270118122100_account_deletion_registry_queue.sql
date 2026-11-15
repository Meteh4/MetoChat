-- Copyright MetoChat contributors.
-- P06-036: account deletion must not bypass the physical-object lifecycle.
--
-- PROBLEM. `delete_account` erased objects by deleting their rows from `storage.objects` directly,
-- after lifting the platform's delete protection with `storage.allow_delete_query`. Supabase documents
-- that a SQL delete of a catalog row does not remove the bytes: it orphans them AND destroys the only
-- record of the object's name, size, version and owner. `docs/security/backend-drift-remediation-note.md`
-- §D6 counts exactly that in this function — "2 `storage.objects` DELETEs, 1 `allow_delete_query`
-- bypass" — and names P06-036 as the retiring task. For an account deletion the referencing rows go
-- too, so afterwards nothing in SQL knows which paths existed. SR-21 (account deletion as erasure)
-- stays unmet while this is true.
--
-- PROVENANCE, CHECKED BEFORE REWRITING. Replacing a deployed function from the repository is only
-- safe if the repository still describes it. The live definition was compared by CONTENT, not by hash
-- equality of raw text (the §7b/D4 false-drift trap): `pg_get_functiondef` is 8132 bytes with md5
-- `223a509fd1d8653260c7f0217a37eeab`, matching the owner-ratified §7a read of 2026-11-09 — the live
-- function has not changed since — and its `prosrc`, normalised by stripping line comments and
-- collapsing whitespace, is 7957 bytes with md5 `a07710b7e3a8aefcfad2abf6b2b6b818`, which is exactly
-- the normalised form of the 20270118120000 definition below. The live body is this file's body with
-- its comments removed. D3's "provenance unknown" was therefore resolved for this function before a
-- line was changed, and nothing here adopts unreviewed deployed code.
--
-- WHAT THIS FILE DOES — three additive changes to one function, and nothing else:
--   1. Removes `perform set_config('storage.allow_delete_query', 'true', true)`. With no catalog delete
--      left, the bypass has no purpose; leaving it would keep the protection switched off for the rest
--      of the transaction for nothing.
--   2. Removes both `delete from storage.objects` statements.
--   3. Adds, as the LAST statement before the account row itself is removed, an update that marks this
--      account's registry rows `deletion_eligible` when nothing references them. Deletion candidates
--      then go to the P06-024 worker, which is the only path allowed to erase bytes.
--
-- WHAT IT DOES NOT DO:
--   * It deletes no registry row. `attachment_object_references.object_id` is ON DELETE RESTRICT and
--     ADR 0070 requires the queue identity to survive the account until erasure is confirmed; the
--     registry has no foreign key to `profiles`, so the rows outlive their owner by design.
--   * It queues nothing that is still referenced, owned by nobody, or not committed. A row with a NULL
--     `owner_uuid` is an unknown historical object and is left for P06-034/P06-035 rather than being
--     attributed to a user by inference.
--   * It schedules nothing and opens no knob. The worker is not on a cron and both attachment knobs are
--     still `false`, so an account deletion today erases nothing; the queued rows wait for the owner's
--     marking/worker decision, which is the honest state rather than a hidden enablement.
--   * It does not backfill unregistered objects, decide `missing`/`failed` lifecycle (P06-034), or
--     touch DSAR (P06-038) and link-preview (P06-061) erasure paths.
--
-- Every statement outside the two replaced regions is byte-identical to 20270118120000, which the
-- accompanying test asserts rather than trusts.
--
-- THE ACCEPTANCE STILL NEEDS PRODUCTION: the box closes when the deployed function is read back and
-- shows no `storage.objects` write and no `allow_delete_query`, and when an account deletion has been
-- observed to queue rather than erase.

create or replace function public.delete_account(
    p_email text,
    p_code text
) returns void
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

    -- P06-036: the two direct `delete from storage.objects` statements that used to run here, and the
    -- `storage.allow_delete_query` bypass that made them possible, were removed. Account deletion no
    -- longer writes the Storage catalog at all: it queues this account's unreferenced registry objects
    -- at the very end of the transaction (below), and the authorized P06-024 worker performs the
    -- physical deletion later, through the Storage API. That worker is not scheduled and both knobs
    -- stay closed, so today an account deletion erases nothing and the queued rows wait.
    --
    -- What that costs, stated rather than implied: objects that were never registered (P06-035
    -- inventory, 19 rows at the time of writing) were previously deleted by the predicates removed
    -- above and are now left in place. That is the intended direction — no SQL path may erase bytes
    -- that no registry row accounts for — but it means those bytes persist until P06-035's inventory
    -- is reviewed and P06-034's reconciliation policy exists. Residue, visible and counted, was
    -- chosen over silent catalog destruction.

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
    -- P06-036: hand this account's surviving objects to the registry queue.
    --
    -- This runs LAST, after every relational holder the account had has been deleted above. Marking
    -- earlier would consult the reference table while the account's own messages, conversations,
    -- sticker items, exports and profile still existed, and every object would look referenced — the
    -- silent outcome would be "nothing to do", which is exactly the failure this box is about.
    --
    -- Only rows this account owns, only committed ones, and only when nothing at all still references
    -- them. Registry rows are NOT deleted: `attachment_object_references.object_id` is ON DELETE
    -- RESTRICT and ADR 0070 requires the queue identity to outlive the account until the worker
    -- confirms erasure. Rows with a NULL owner_uuid are deliberately untouched — an unknown historical
    -- object must not acquire an owner by implication (P06-034/P06-035).
    update public.attachment_objects a
       set lifecycle_state  = 'deletion_eligible',
           state_changed_at = now()
     where a.owner_uuid = me
       and a.lifecycle_state = 'uploaded'
       and a.deletion_confirmed_at is null
       and not exists (
           select 1
           from public.attachment_object_references r
           where r.object_id = a.id
       );

    delete from auth.users where id = me;
end;
$$;
