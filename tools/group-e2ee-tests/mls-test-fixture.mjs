import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

// Isolated PostgreSQL engine, with only the existing chat/session tables used by the real
// migrations. No fake SQL logic: all MLS directory and transport functions/triggers run as written.
export async function createMlsDb({
  withWelcomes = false, withActivation = false, withNotifications = false, withExport = false,
  withCommits = false, withGroupRemovals = false, withGroupAdditions = false,
  withGroupRoles = false, withPendingState = false, withNamedGroupBirth = false,
  withSelfLeave = false, withImmediateLeave = false, withRejoinExitBoundary = false,
  withHistoryBackup = false,
} = {}) {
  if ((withSelfLeave || withImmediateLeave || withRejoinExitBoundary) && !withGroupRoles) {
    throw new Error("self-leave requires group roles in fixture");
  }
  if (withImmediateLeave && !withSelfLeave) throw new Error("immediate leave requires self-leave migrations");
  if (withRejoinExitBoundary && !withImmediateLeave) {
    throw new Error("rejoin exit boundary requires immediate leave migration");
  }
  const db = new PGlite();
  const includeNotifications = withNotifications || withExport;
  const includeCommits = withCommits || withGroupRemovals || withGroupAdditions ||
    withGroupRoles || withPendingState;
  const includeGroupRemovals = withGroupRemovals || withGroupAdditions ||
    withGroupRoles || withPendingState;
  const includeGroupAdditions = withGroupAdditions || withGroupRoles || withPendingState;
  const includeActivation = withActivation || includeNotifications || includeCommits;
  await db.exec(`
create role anon;
create role authenticated;
create role service_role;
create schema auth;
create schema storage;
create table storage.buckets(
    id text primary key, name text not null, public boolean not null,
    file_size_limit bigint, allowed_mime_types text[]
);
create table storage.objects(bucket_id text not null, name text not null);
alter table storage.objects enable row level security;
grant usage on schema storage to authenticated;
grant insert, select on storage.objects to authenticated;
create function storage.foldername(text) returns text[] language sql immutable as $$
    select (string_to_array($1,'/'))[1:3]
$$;
create function public.chat_media_conversation_id(text) returns uuid language sql immutable as $$
    select (string_to_array($1,'/'))[1]::uuid
$$;

create table public.profiles(id uuid primary key);
create table public.friendships(requester_id uuid not null, addressee_id uuid not null, status text not null);
create table public.user_blocks(blocker_id uuid not null, blocked_id uuid not null, unblocked_at timestamptz);
create function public.users_block_each_other(uuid,uuid) returns boolean language sql stable as $$
    select exists (select 1 from public.user_blocks b where b.unblocked_at is null and
        ((b.blocker_id=$1 and b.blocked_id=$2) or (b.blocker_id=$2 and b.blocked_id=$1)))
$$;
create table auth.sessions(id uuid primary key, user_id uuid not null);
create table public.device_sessions(
    user_id uuid not null, auth_session_id uuid not null, device_id text, revoked_at timestamptz
);
create table public.conversations(
    id uuid primary key default gen_random_uuid(), kind text not null default 'group',
    direct_key text unique, created_by uuid,
    group_sender_key_version integer not null default 1,
    title text, group_photo_path text, last_message_at timestamptz
);
create table public.conversation_participants(
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    user_id uuid not null references public.profiles(id) on delete cascade,
    joined_at timestamptz not null default now(), role text not null default 'member',
    last_read_at timestamptz, cleared_at timestamptz, hidden_at timestamptz,
    archived_at timestamptz, muted_until timestamptz,
    primary key(conversation_id,user_id)
);
create table public.messages(
    id uuid primary key, conversation_id uuid not null references public.conversations(id),
    sender_id uuid, created_at timestamptz not null default now(),
    kind text not null, body text, ciphertext text, nonce text, sender_key_id text,
    signature text, group_epoch integer, is_encrypted boolean not null default false,
    reply_to_id uuid, deleted_at timestamptz, latitude double precision, longitude double precision,
    location_label text, link_preview jsonb
);
create table public.message_hidden(user_id uuid not null, message_id uuid not null references public.messages(id));
create table public.push_events(event jsonb not null);
create table public.device_tokens(user_id uuid not null, platform text not null);
create table public.read_signals(conversation_id uuid not null);
create function public.dispatch_notification_push(jsonb) returns void language sql as $$
    insert into public.push_events(event) values ($1);
$$;
create table public.message_attachments(
    message_id uuid not null references public.messages(id), storage_path text not null
);
create function auth.uid() returns uuid language sql stable as $$
    select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
create function public.is_conversation_participant(uuid) returns boolean language sql stable security definer as $$
    select exists (select 1 from public.conversation_participants cp
        where cp.conversation_id=$1 and cp.user_id=auth.uid())
$$;
create policy "Participants can upload chat media into their own folder"
    on storage.objects for insert to authenticated
    with check (bucket_id='chat-media' and
        (storage.foldername(name))[2]=(select auth.uid())::text and
        array_length(storage.foldername(name),1)=3 and
        public.is_conversation_participant(public.chat_media_conversation_id(name)));
create function public.require_auth_session() returns uuid language plpgsql stable as $$
declare session_id uuid := nullif(current_setting('request.jwt.claim.session_id', true), '')::uuid;
begin
    if not exists (select 1 from auth.sessions s where s.id = session_id and s.user_id = auth.uid()) then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;
    return session_id;
end;
$$;
create function public.broadcast_signal(text, text, jsonb) returns void language plpgsql as $$ begin end; $$;
create function public.signal_conversation_participants(uuid) returns void language sql as $$
    insert into public.read_signals(conversation_id) values ($1);
$$;
  `);
  if (includeNotifications) {
    // The live schema already has the legacy group invite trigger. Its old version would
    // dispatch a plaintext invitation during MLS group creation; the new migration replaces it.
    await db.exec(`
create function public.handle_group_membership_notification()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if exists (select 1 from public.conversations c
               where c.id = new.conversation_id and c.kind = 'group') then
        perform public.dispatch_notification_push(jsonb_build_object(
            'type', 'group_member_added', 'conversation_id', new.conversation_id,
            'member_id', new.user_id, 'actor_id', auth.uid()
        ));
    end if;
    return null;
end;
$$;
create trigger conversation_participants_after_insert_notify
    after insert on public.conversation_participants
    for each row execute function public.handle_group_membership_notification();
    `);
  }
  if (withGroupRemovals || withGroupAdditions || withGroupRoles) {
    await db.exec("alter table public.conversation_participants add column group_key_membership_token uuid not null default gen_random_uuid()");
    // Reuse the REAL earlier membership-version trigger. The isolated fixture omits the older
    // sender-key delivery tables, so it cannot apply that entire legacy migration verbatim.
    const versionSql = await readFile(new URL("../../supabase/migrations/20261121120000_group_key_delivery.sql", import.meta.url), "utf8");
    const start = versionSql.indexOf("create function public.bump_group_key_epoch_on_membership_change()");
    const end = versionSql.indexOf("-- A changed recipient identity", start);
    if (start < 0 || end <= start) throw new Error("production membership version trigger not found");
    await db.exec(versionSql.slice(start, end));
  }
  if (withGroupRoles) {
    // Reuse the production AFTER UPDATE role trigger, rather than a fake signal. This
    // verifies that an exact retry does not emit a second participant refresh.
    const groupSql = await readFile(new URL("../../supabase/migrations/20261015120600_restore_group_conversations.sql", import.meta.url), "utf8");
    const start = groupSql.indexOf("create or replace function public.handle_group_role_changed()");
    const end = groupSql.indexOf("create or replace function public.handle_group_title_changed()", start);
    if (start < 0 || end <= start) throw new Error("production role signal trigger not found");
    await db.exec(groupSql.slice(start, end));
  }
  for (const name of [
    "20261202120000_mls_device_key_packages.sql",
    "20261203120000_mls_application_transport.sql",
    ...(withWelcomes || withNamedGroupBirth || includeActivation ? [
      "20261204120000_mls_initial_welcomes.sql",
      "20261205120000_mls_pending_legacy_guards.sql",
      "20261206120000_mls_client_routing_requirement.sql",
    ] : []),
    ...(includeActivation ? [
      "20261207120000_mls_initial_activation.sql",
      "20261208120000_mls_forward_inbox.sql",
    ] : []),
    ...(includeNotifications ? ["20261210120000_mls_notifications_and_reads.sql"] : []),
    "20261211120000_mls_key_package_availability.sql",
    ...(includeCommits ? ["20261212120000_mls_encrypted_media.sql"] : []),
    ...(withExport ? ["20261213120000_mls_opaque_export.sql"] : []),
    ...(includeCommits ? [
      "20261218120000_mls_epoch_commit_transport.sql",
      "20261219120000_mls_membership_state_roster.sql",
    ] : []),
    ...(includeGroupRemovals ? ["20261220120000_mls_group_removal.sql"] : []),
    ...(includeGroupAdditions ? ["20261221120000_mls_group_addition.sql"] : []),
    ...(withGroupRoles ? ["20261222120000_mls_group_roles.sql"] : []),
    ...(withGroupRoles || withPendingState ? ["20261223120000_mls_pending_state.sql"] : []),
    ...(includeGroupAdditions ? ["20261224120000_mls_application_intent_guard.sql"] : []),
    ...(withWelcomes || withNamedGroupBirth || includeActivation ? ["20261225120000_mls_routing_batch.sql"] : []),
    ...(withNamedGroupBirth ? ["20261226120000_mls_idempotent_named_group_birth.sql"] : []),
    "20261227120000_mls_sender_role_at_delivery.sql",
    ...(includeNotifications ? ["20261228120000_mls_silent_action_notifications.sql"] : []),
    ...(includeCommits ? ["20261231120000_mls_pending_commit_inbox.sql"] : []),
    ...(withWelcomes || withNamedGroupBirth || includeActivation ? [
      "20270101120000_mls_initial_welcome_inbox_recovery.sql",
    ] : []),
    ...(includeCommits ? ["20270102120000_mls_epoch_welcome_inbox_recovery.sql"] : []),
    ...(withSelfLeave ? [
      "20270103120000_mls_atomic_group_multi_add.sql",
      "20270104120000_mls_atomic_epoch_package_claims.sql",
      "20270105120000_mls_atomic_initial_package_claims.sql",
      "20270106120000_mls_explicit_direct_reopen.sql",
      "20270107120000_mls_group_revision_isolation.sql",
      "20270108120000_mls_group_self_leave.sql",
      "20270109120000_mls_group_last_member_shutdown.sql",
    ] : []),
    ...(withImmediateLeave ? ["20270110120000_mls_group_immediate_self_leave.sql"] : []),
    ...(withRejoinExitBoundary ? ["20270111120000_mls_group_rejoin_exit_boundary.sql"] : []),
    ...(includeActivation ? ["20270112120000_mls_initial_sender_activation.sql"] : []),
    ...(withHistoryBackup ? ["20270113120000_mls_history_backup.sql"] : []),
    ...(includeCommits ? ["20270115120000_mls_late_epoch_delivery.sql"] : []),
    ...(includeCommits ? ["20270116120000_mls_offline_rotation_activation.sql"] : []),
    ...(includeCommits ? ["20270117120000_mls_membership_liveness.sql"] : []),
  ]) {
    await db.exec(await readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8"));
  }
  return db;
}
