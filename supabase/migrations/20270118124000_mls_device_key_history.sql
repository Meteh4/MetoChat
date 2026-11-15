-- =============================================================================================
-- P02-015 — append-only key history, so a client can see that a key *changed*
-- =============================================================================================
--
-- Why a second table when `mls_devices` already has `key_version`
-- -------------------------------------------------------------
-- A row in `mls_devices` says what is true **now**. When a device rotates its key, the old row is
-- replaced and the previous fingerprint leaves the directory — the client then sees a new key and
-- has nothing to compare it against except its own checkpoint. That is enough to *detect* a change
-- and not enough to *investigate* one: "was this an approved rotation or a substitution?" needs the
-- previous entry, and the previous entry was overwritten.
--
-- This table keeps the previous entries. Every state transition on `mls_devices` is copied here by
-- a trigger, so the write paths stay exactly as they were: the RPCs do not know this table exists,
-- and there is no new way for a client to write key material.
--
-- What this is not
-- ----------------
-- It is **not** transparency logging. There is no independent publisher, no Merkle tree, no
-- external witness, and no promise that a compromised server cannot rewrite this table — the
-- operator holds the same database. What it buys is that an honest server does not *lose* the
-- previous entry, and that a client can show a person "this device used to have these keys". A
-- client that needs more than that needs an external witness, which does not exist here and is not
-- claimed here (P02-035 says the same thing about revocation).
--
-- Typed error codes:
--   EE023 key_history_append_only

-- ---------------------------------------------------------------------------------------------
-- 1. The history
-- ---------------------------------------------------------------------------------------------

create table public.mls_device_key_history (
    -- Identity, not a uuid: order is the point, and insertion order is the only order that cannot
    -- be reinterpreted.
    id bigint generated always as identity primary key,

    -- No foreign key on purpose. A history entry must outlive the row it describes: if a device row
    -- is ever hard-deleted (erasure), the record of what it published is still the answer to "what
    -- key did this device have". A cascade here would delete the evidence with the row.
    device_row_id uuid not null,
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    key_version integer not null,
    ciphersuite text not null,
    signing_key_fingerprint text not null,
    leaf_public_key text not null,
    binding_signature text not null,
    lifecycle text not null,
    change_kind text not null,
    recorded_at timestamptz not null default now(),

    constraint mls_device_key_history_change_kind check (
        change_kind in ('registered', 'approved', 'revoked', 'rotated', 'updated')
    ),
    constraint mls_device_key_history_fingerprint_shape check (
        length(signing_key_fingerprint) between 8 and 256
    )
);

comment on table public.mls_device_key_history is
    'Append-only record of every state a device published (P02-015). Copied by trigger from mls_devices; no client write path. This is not an independent transparency log and must not be described as one.';
comment on column public.mls_device_key_history.change_kind is
    'registered | approved | revoked | rotated | updated — what the transition was, not what the row now is.';
comment on column public.mls_device_key_history.device_row_id is
    'The mls_devices row this entry describes. Deliberately not a foreign key: history must outlive erasure of the row.';

create index mls_device_key_history_device_idx
    on public.mls_device_key_history (user_id, device_id, id);

-- ---------------------------------------------------------------------------------------------
-- 2. Append-only, enforced rather than documented
-- ---------------------------------------------------------------------------------------------

create function public.mls_device_key_history_is_append_only()
returns trigger
language plpgsql
as $$
begin
    -- An update would let the operator rewrite what a device published, which is the one thing
    -- this table exists to prevent. Deletion is left to the owner role because erasure (account
    -- deletion, P06-038) is the only legitimate removal, and no client can reach it: the DML
    -- grants below are revoked and RLS has no delete policy.
    raise exception 'EE023 key_history_append_only';
end;
$$;

create trigger mls_device_key_history_append_only
    before update on public.mls_device_key_history
    for each row execute function public.mls_device_key_history_is_append_only();

comment on function public.mls_device_key_history_is_append_only() is
    'Refuses every UPDATE with EE023. Rows may be deleted only by the table owner (erasure path); no client grant or RLS policy allows it.';

-- ---------------------------------------------------------------------------------------------
-- 3. Recording transitions — the only write path
-- ---------------------------------------------------------------------------------------------

create function public.mls_device_key_history_record()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_kind text;
begin
    if tg_op = 'INSERT' then
        v_kind := 'registered';
    elsif new.lifecycle is distinct from old.lifecycle then
        v_kind := case new.lifecycle
                      when 'active' then 'approved'
                      when 'revoked' then 'revoked'
                      when 'replaced' then 'rotated'
                      else 'updated'
                  end;
    elsif new.key_version is distinct from old.key_version
          or new.signing_key_fingerprint is distinct from old.signing_key_fingerprint then
        v_kind := 'rotated';
    else
        -- e.g. activated_at stamps; nothing a client should have to interpret.
        v_kind := 'updated';
    end if;

    insert into public.mls_device_key_history (
        device_row_id, user_id, device_id, key_version, ciphersuite,
        signing_key_fingerprint, leaf_public_key, binding_signature, lifecycle, change_kind
    ) values (
        new.id, new.user_id, new.device_id, new.key_version, new.ciphersuite,
        new.signing_key_fingerprint, new.leaf_public_key, new.binding_signature, new.lifecycle, v_kind
    );

    return new;
end;
$$;

create trigger mls_devices_key_history
    after insert or update on public.mls_devices
    for each row execute function public.mls_device_key_history_record();

comment on function public.mls_device_key_history_record() is
    'Copies every mls_devices transition into the append-only history (P02-015). SECURITY DEFINER with a pinned search_path, like the RPCs.';

-- ---------------------------------------------------------------------------------------------
-- 4. Reads only, and only to the accounts that could already read the device
-- ---------------------------------------------------------------------------------------------

alter table public.mls_device_key_history enable row level security;

revoke all on public.mls_device_key_history from anon, authenticated;
grant select on public.mls_device_key_history to authenticated;

create policy "A device can read its own account's key history"
    on public.mls_device_key_history for select
    to authenticated
    using (auth.uid() = user_id);

-- Same shape as the directory's peer policy: a client that can see a peer's device must be able to
-- see that device's previous keys, or it can detect a change and never inspect one.
create policy "Conversation participants can read peer key history"
    on public.mls_device_key_history for select
    to authenticated
    using (exists (
        select 1
        from public.conversation_participants me
        join public.conversation_participants peer
          on peer.conversation_id = me.conversation_id
        where me.user_id = auth.uid()
          and peer.user_id = mls_device_key_history.user_id
    ));
