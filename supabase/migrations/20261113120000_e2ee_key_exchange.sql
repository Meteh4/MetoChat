-- Copyright MetoChat contributors.
-- E2EE key exchange and key backup (ADR 0048).
--
-- Complements `20261111120000_e2ee_messaging.sql`, which created `device_keys` and the encrypted
-- message columns/RPCs. This migration adds the two things the client needs to actually run the
-- protocol end to end:
--
--   1. RPCs to publish this device's public key and to read a conversation peer's public key.
--      The table is RLS-protected (owner writes, participants read); the functions exist because
--      the id of the caller is `auth.uid()` server-side and must never be taken from the client.
--   2. `key_backups`: the user's own key bundle, sealed with a password-derived key on the device.
--      The server stores opaque ciphertext; losing the password means losing E2EE history, which
--      is the point — nobody else, including this server, can open it.
--
-- New error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EE009 invalid_device_key   EE010 invalid_key_backup

-- ---------------------------------------------------------------------------------------------
-- 1. Public device keys: publish and fetch
-- ---------------------------------------------------------------------------------------------

-- Publishes (or replaces) the caller's device key. Idempotent so the client can re-publish on
-- every start: a reinstall produces a new key pair and must overwrite the old row.
create function public.publish_device_key(
    p_device_id text,
    p_public_key text,
    p_fingerprint text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_device_id is null or p_device_id = ''
        or p_public_key is null or p_public_key = ''
        or p_fingerprint is null or p_fingerprint = ''
    then
        raise exception 'invalid_device_key' using errcode = 'EE009';
    end if;
    -- A P-256 public key is 87 Base64url characters; the limits leave room for other encodings
    -- without letting a client store arbitrary blobs in a key column.
    if char_length(p_device_id) > 128
        or char_length(p_public_key) > 512
        or char_length(p_fingerprint) > 128
    then
        raise exception 'invalid_device_key' using errcode = 'EE009';
    end if;

    insert into public.device_keys (user_id, device_id, public_key, fingerprint)
    values (me, p_device_id, p_public_key, p_fingerprint)
    on conflict on constraint device_keys_user_id_device_id_key do update
        set public_key = excluded.public_key,
            fingerprint = excluded.fingerprint,
            created_at = now();
end;
$$;

-- The public key the caller must seal messages with for `p_user_id`: the newest device key of a
-- user they share a conversation with (`null` when that user has not published one yet).
--
-- `security definer` with its own participant check, because the function must answer for a
-- conversation row the caller can only see through `conversation_participants`, and it must not
-- become a directory of every user's key.
create function public.get_peer_device_key(p_user_id uuid)
returns text
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    key text;
begin
    if auth.uid() is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_user_id is null then
        raise exception 'invalid_device_key' using errcode = 'EE009';
    end if;
    if p_user_id <> auth.uid() and not exists (
        select 1
        from public.conversation_participants me
        join public.conversation_participants peer
          on peer.conversation_id = me.conversation_id
        where me.user_id = auth.uid()
          and peer.user_id = p_user_id
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    select dk.public_key
    into key
    from public.device_keys dk
    where dk.user_id = p_user_id
    order by dk.created_at desc
    limit 1;

    return key;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 2. Key backups (opaque ciphertext, one per user)
-- ---------------------------------------------------------------------------------------------

create table public.key_backups (
    user_id uuid primary key references public.profiles (id) on delete cascade,
    -- Sealed on the device with PBKDF2-SHA256(backup password) → AES-256-GCM. Opaque here.
    encrypted_key_bundle text not null,
    -- Salt and IV live inside `encrypted_key_bundle` / `salt`; both are public by design.
    salt text not null,
    version integer not null default 1,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint key_backups_bundle_not_blank check (encrypted_key_bundle <> ''),
    constraint key_backups_salt_not_blank check (salt <> '')
);

comment on table public.key_backups is
    'A user''s E2EE key bundle, sealed with a password-derived key on their device. The server '
    'cannot open it: losing the backup password loses E2EE history (ADR 0048 §2.9).';

alter table public.key_backups enable row level security;

create policy "Owner can read and write own key backup"
    on public.key_backups for all
    to authenticated
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

-- One backup per user: saving again replaces it.
create function public.save_key_backup(
    p_encrypted_key_bundle text,
    p_salt text,
    p_version integer default 1
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_encrypted_key_bundle is null or p_encrypted_key_bundle = ''
        or p_salt is null or p_salt = ''
        or p_version is null or p_version < 1
    then
        raise exception 'invalid_key_backup' using errcode = 'EE010';
    end if;
    -- The bundle is a handful of keys, never a file.
    if char_length(p_encrypted_key_bundle) > 65536 or char_length(p_salt) > 256 then
        raise exception 'invalid_key_backup' using errcode = 'EE010';
    end if;

    insert into public.key_backups (user_id, encrypted_key_bundle, salt, version)
    values (me, p_encrypted_key_bundle, p_salt, p_version)
    on conflict (user_id) do update
        set encrypted_key_bundle = excluded.encrypted_key_bundle,
            salt = excluded.salt,
            version = excluded.version,
            updated_at = now();
end;
$$;

-- The caller's backup, or no row. `setof` keeps "no backup yet" an empty result instead of a
-- null composite the client would have to special-case.
create function public.get_my_key_backup()
returns setof public.key_backups
language sql
stable
security definer
set search_path = ''
as $$
    select kb.*
    from public.key_backups kb
    where kb.user_id = auth.uid();
$$;

create function public.delete_my_key_backup()
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
    if auth.uid() is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    delete from public.key_backups where user_id = auth.uid();
end;
$$;

revoke execute on function public.publish_device_key(text, text, text) from public, anon;
revoke execute on function public.get_peer_device_key(uuid) from public, anon;
revoke execute on function public.save_key_backup(text, text, integer) from public, anon;
revoke execute on function public.get_my_key_backup() from public, anon;
revoke execute on function public.delete_my_key_backup() from public, anon;

grant execute on function public.publish_device_key(text, text, text) to authenticated;
grant execute on function public.get_peer_device_key(uuid) to authenticated;
grant execute on function public.save_key_backup(text, text, integer) to authenticated;
grant execute on function public.get_my_key_backup() to authenticated;
grant execute on function public.delete_my_key_backup() to authenticated;

-- The key directory and the backup list are small and per-user; no index beyond the primary keys
-- and the (user_id, device_id) uniqueness of `device_keys` is needed.

notify pgrst, 'reload schema';
