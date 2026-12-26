-- Copyright MetoChat contributors.
-- Short-lived, one-use encrypted relay for linking an installation to an account's E2EE identity (ADR 0052).
--
-- The QR contains a random token, request id, and target's public key. The source device encrypts the
-- account identity bundle to that target key. Supabase stores only the AEAD envelope and expires it
-- after three minutes. The target consumes it once and installs the key locally with a new installation id.
--
-- New error codes: EE011 invalid_device_link, EE012 device_link_expired, EE013 device_link_consumed.

create table public.device_link_requests (
    request_id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles(id) on delete cascade,
    token_hash text not null,
    target_public_key text not null,
    ciphertext text,
    nonce text,
    sender_key_id text,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    consumed_at timestamptz,
    constraint device_link_token_hash_not_blank check (token_hash <> ''),
    constraint device_link_public_key_not_blank check (target_public_key <> ''),
    constraint device_link_payload_exclusive check (
        (ciphertext is null and nonce is null and sender_key_id is null)
        or (ciphertext is not null and ciphertext <> '' and nonce is not null and nonce <> ''
            and sender_key_id is not null and sender_key_id <> '')
    )
);

create index device_link_requests_expiry_idx
    on public.device_link_requests (expires_at);

comment on table public.device_link_requests is
    'One-use, short-lived AEAD ciphertext relay for device linking. Never stores key-bundle plaintext.';

alter table public.device_link_requests enable row level security;
-- No client policies: access is only through the owner-checked RPCs below.

create function public.create_device_link_request(p_token text, p_target_public_key text)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    request uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_token is null or char_length(p_token) < 40 or char_length(p_token) > 64
        or p_target_public_key is null or char_length(p_target_public_key) < 80
        or char_length(p_target_public_key) > 512
    then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;

    -- Retain expired rows long enough for waiting targets to observe a clean timeout; prune later.
    delete from public.device_link_requests where expires_at < now() - interval '1 day';
    if (select count(*) from public.device_link_requests
        where user_id = me and consumed_at is null and expires_at > now()) >= 4
        or (select count(*) from public.device_link_requests
            where user_id = me and created_at > now() - interval '10 minutes') >= 10
    then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;

    insert into public.device_link_requests (user_id, token_hash, target_public_key, expires_at)
    values (
        me,
        encode(extensions.digest(convert_to(p_token, 'UTF8'), 'sha256'), 'hex'),
        p_target_public_key,
        now() + interval '3 minutes'
    )
    returning request_id into request;

    return request;
end;
$$;

create function public.complete_device_link_request(
    p_request_id uuid,
    p_token text,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    link public.device_link_requests;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_request_id is null or p_token is null or char_length(p_token) < 40 or char_length(p_token) > 64
        or p_ciphertext is null or char_length(p_ciphertext) = 0 or char_length(p_ciphertext) > 16384
        or p_nonce is null or char_length(p_nonce) = 0 or char_length(p_nonce) > 256
        or p_sender_key_id is null or char_length(p_sender_key_id) = 0 or char_length(p_sender_key_id) > 128
    then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;
    if not exists (
        select 1 from public.device_keys dk
        where dk.user_id = me and dk.fingerprint = p_sender_key_id
    ) then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;

    select * into link
    from public.device_link_requests r
    where r.request_id = p_request_id and r.user_id = me
    for update;

    if link.request_id is null or link.expires_at <= now() then
        raise exception 'device_link_expired' using errcode = 'EE012';
    end if;
    if link.token_hash <> encode(extensions.digest(convert_to(p_token, 'UTF8'), 'sha256'), 'hex') then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;
    if link.consumed_at is not null or link.ciphertext is not null then
        raise exception 'device_link_consumed' using errcode = 'EE013';
    end if;

    update public.device_link_requests
    set ciphertext = p_ciphertext,
        nonce = p_nonce,
        sender_key_id = p_sender_key_id
    where request_id = p_request_id;
end;
$$;

create function public.consume_device_link_request(p_request_id uuid, p_token text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    link public.device_link_requests;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_request_id is null or p_token is null or char_length(p_token) < 40 or char_length(p_token) > 64 then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;

    select * into link
    from public.device_link_requests r
    where r.request_id = p_request_id and r.user_id = me
    for update;

    if link.request_id is null then
        raise exception 'device_link_expired' using errcode = 'EE012';
    end if;
    if link.token_hash <> encode(extensions.digest(convert_to(p_token, 'UTF8'), 'sha256'), 'hex') then
        raise exception 'invalid_device_link' using errcode = 'EE011';
    end if;
    if link.consumed_at is not null then
        raise exception 'device_link_consumed' using errcode = 'EE013';
    end if;
    if link.expires_at <= now() then
        return null;
    end if;
    if link.ciphertext is null then
        return null;
    end if;

    update public.device_link_requests set consumed_at = now() where request_id = p_request_id;
    return jsonb_build_object(
        'ciphertext', link.ciphertext,
        'nonce', link.nonce,
        'sender_key_id', link.sender_key_id
    );
end;
$$;

revoke execute on function public.create_device_link_request(text, text) from public, anon;
revoke execute on function public.complete_device_link_request(uuid, text, text, text, text) from public, anon;
revoke execute on function public.consume_device_link_request(uuid, text) from public, anon;
grant execute on function public.create_device_link_request(text, text) to authenticated;
grant execute on function public.complete_device_link_request(uuid, text, text, text, text) to authenticated;
grant execute on function public.consume_device_link_request(uuid, text) to authenticated;
