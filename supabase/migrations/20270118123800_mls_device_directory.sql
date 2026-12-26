-- =============================================================================================
-- P02-009 / P02-010 — the new-protocol device directory, added beside the legacy one
-- =============================================================================================
--
-- What this migration is for
-- --------------------------
-- The legacy directory (`public.device_keys`, 20261111120000) says one thing: "this account has
-- a device with this public key". It cannot say which *version* of that key it is, whether the
-- device was ever approved, or whether it stopped being a device. Every P02 rule needs those, so
-- ADR 0065 §3/§5's five device states need a table that can hold them.
--
-- Additive on purpose (P02-009). `public.device_keys` is **not** altered, renamed or dropped, and
-- no row is copied: a client that predates this migration keeps reading exactly what it reads
-- today, which is the acceptance. Nothing here is a migration of the legacy directory; the two
-- live side by side until the old clients are gone, and deleting the legacy rows is its own
-- decision with its own authorisation.
--
-- What P02-010 adds
-- -----------------
-- An identity is `(user_id, device_id, key_version)` and it is unique. Two rows for the same
-- triple would be two devices claiming one identity, which is the failure this box names. Above
-- that, two partial indexes keep the *states* honest:
--   * at most one **active** row per device — a device cannot be approved twice;
--   * a signing key belongs to at most one pending-or-active row — a copied key cannot sit in two
--     accounts, and a rotated key must be a new row rather than a second active one.
--
-- What this migration deliberately does not do
-- --------------------------------------------
-- No insert/update/delete grants for `authenticated`. Registration, approval and revocation go
-- through validated RPCs with the possession proof of P02-005 (P02-011…P02-013); until those
-- exist, this table is read-only to clients, which fails closed rather than open.

-- ---------------------------------------------------------------------------------------------
-- 1. The table
-- ---------------------------------------------------------------------------------------------

create table public.mls_devices (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,

    -- The client's local identifier (P02-002): a canonical lowercase UUID v4, and nothing else.
    -- The check is repeated here because the client is not the last line of defence.
    device_id text not null,

    -- Which generation of this device's leaf key the row describes. A rotated key is a new
    -- version of the same device, never a new device.
    key_version integer not null default 1,

    -- ADR 0064 selected exactly one ciphersuite; a row naming another is refused rather than
    -- re-interpreted, because a downgrade must not read as the same credential.
    ciphersuite text not null,

    -- A stable fingerprint of the leaf signature public key, so an approval or a proof can be
    -- bound to *this* key and not merely to this device id (P02-008).
    signing_key_fingerprint text not null,

    -- The leaf signature public key itself (raw/base64 as the client publishes it).
    leaf_public_key text not null,

    -- ADR 0065 §3: the signed account/device/key/ciphersuite binding, carried in the credential
    -- identity. Stored so a reader can recompute and verify it (P02-004).
    binding_signature text not null,

    -- One of ADR 0065 §5's five states. `pending_approval` is the default: a row that arrives any
    -- other way would be a row that skipped the owner's decision.
    lifecycle text not null default 'pending_approval',

    created_at timestamptz not null default now(),
    -- Set when the owner approved the device; kept afterwards as the record of what happened.
    activated_at timestamptz,
    -- Set when the device left service (revoked, replaced or legacy-only).
    retired_at timestamptz,

    constraint mls_devices_device_id_is_v4 check (
        device_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    constraint mls_devices_key_version_positive check (key_version >= 1),
    constraint mls_devices_ciphersuite_selected check (
        ciphersuite = 'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519'
    ),
    constraint mls_devices_lifecycle_known check (
        lifecycle in ('pending_approval', 'active', 'revoked', 'replaced', 'legacy_only')
    ),
    constraint mls_devices_active_is_activated check (
        lifecycle <> 'active' or activated_at is not null
    ),
    constraint mls_devices_retired_is_timestamped check (
        lifecycle not in ('revoked', 'replaced', 'legacy_only') or retired_at is not null
    ),
    constraint mls_devices_material_not_blank check (
        signing_key_fingerprint <> '' and leaf_public_key <> '' and binding_signature <> ''
    ),

    -- P02-010: one identity, one row.
    constraint mls_devices_identity_unique unique (user_id, device_id, key_version)
);

comment on table public.mls_devices is
    'New-protocol (MLS) device directory, ADR 0065. One row per account/device/key-version. Additive beside the legacy public.device_keys, which is untouched. Read-only to clients: writes belong to validated RPCs (P02-011…P02-013).';
comment on column public.mls_devices.lifecycle is
    'pending_approval | active | revoked | replaced | legacy_only. Only active may send or be a recipient (P02-006).';
comment on column public.mls_devices.signing_key_fingerprint is
    'Fingerprint of the leaf signature key. An approval and a possession proof are bound to it, not only to device_id (P02-008).';

-- ---------------------------------------------------------------------------------------------
-- 2. At most one active row per device, and one owner per signing key (P02-010)
-- ---------------------------------------------------------------------------------------------

create unique index mls_devices_one_active_per_device
    on public.mls_devices (user_id, device_id)
    where lifecycle = 'active';

create unique index mls_devices_one_open_row_per_key
    on public.mls_devices (signing_key_fingerprint)
    where lifecycle in ('pending_approval', 'active');

comment on index public.mls_devices_one_active_per_device is
    'A device is approved once. A second active row for the same device would be a second sender identity.';
comment on index public.mls_devices_one_open_row_per_key is
    'A signing key belongs to one pending-or-active row: a copied key cannot sit in two accounts, and a rotation is a new row.';

-- ---------------------------------------------------------------------------------------------
-- 3. Reads only — writes belong to RPCs that validate a proof (P02-011…P02-013)
-- ---------------------------------------------------------------------------------------------

alter table public.mls_devices enable row level security;

-- Start from nothing, then hand back exactly the read the directory needs. Supabase's default
-- grants give `authenticated` full DML on a new table in `public`, which is why this is explicit.
revoke all on public.mls_devices from anon, authenticated;
grant select on public.mls_devices to authenticated;

create policy "A device can read its own account's directory"
    on public.mls_devices for select
    to authenticated
    using (auth.uid() = user_id);

-- Same shape as the legacy directory's peer policy: the sender needs the recipient's device
-- records before the first message exists, so this cannot be derived from public.messages.
create policy "Conversation participants can read peer devices"
    on public.mls_devices for select
    to authenticated
    using (exists (
        select 1
        from public.conversation_participants me
        join public.conversation_participants peer
          on peer.conversation_id = me.conversation_id
        where me.user_id = auth.uid()
          and peer.user_id = mls_devices.user_id
    ));

-- ---------------------------------------------------------------------------------------------
-- 4. Self-assertion, so a partial application fails here rather than in a probe
-- ---------------------------------------------------------------------------------------------

do $$
declare
    missing text;
begin
    select string_agg(expected, ', ')
      into missing
      from (
            select 'constraint mls_devices_identity_unique' as expected
             where not exists (
                       select 1 from pg_constraint
                        where conname = 'mls_devices_identity_unique')
            union all
            select 'index mls_devices_one_active_per_device'
             where not exists (
                       select 1 from pg_indexes
                        where schemaname = 'public'
                          and indexname = 'mls_devices_one_active_per_device')
            union all
            select 'index mls_devices_one_open_row_per_key'
             where not exists (
                       select 1 from pg_indexes
                        where schemaname = 'public'
                          and indexname = 'mls_devices_one_open_row_per_key')
           ) absent;

    if missing is not null then
        raise exception 'mls_device_directory incomplete: missing %', missing;
    end if;

    -- The legacy directory must still be there and still be writable by its owner: this
    -- migration is additive, and a dropped legacy table would be a silent migration of it.
    if not exists (select 1 from information_schema.tables
                    where table_schema = 'public' and table_name = 'device_keys') then
        raise exception 'legacy public.device_keys is missing: this migration must be additive';
    end if;
end
$$;
