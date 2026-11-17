-- P02-038: give the MLS conversation device directory a size limit, so a large device set cannot
-- produce an unbounded response.
--
-- WHAT WAS MEASURED BEFORE THIS FILE WAS WRITTEN (all of it read from this repository, on
-- 2026-11-16; nothing here is a guess about production load):
--
--   * `get_mls_conversation_devices` (20270118124700) answers with
--       conversation_participants (conversation_id = $1) join mls_devices (user_id = participant)
--     with **no lifecycle predicate and no row bound**, ordered `d.user_id, d.device_id,
--     d.key_version desc`. So the row count is the sum over participants of *every device row that
--     account ever had* — `active`, `pending_approval`, and every `revoked` / `replaced` /
--     `legacy_only` generation, because `mls_devices` is never pruned (the only `delete from
--     public.mls_devices` in the whole migration history is the account-level cascade). The
--     participant factor is NOT the unbounded term: group membership is capped at 100 by both write
--     paths (`invited_count + 1 > 100` in `create_group_conversation`, `existing_member_count +
--     new_member_count > 100` in `add_group_members`, both `MC015 group_too_many_members`,
--     20261015120800) and `mls_conversation_groups` CHECKs `leaf_count between 1 and 150`. The
--     unbounded term is the per-account history length, and it is unbounded on its own, not as a
--     side effect of a missing index: `mls_devices_identity_unique (user_id, device_id,
--     key_version)` and `conversation_participants_pkey (conversation_id, user_id)` already serve
--     this join.
--   * The client cannot absorb it either: `MlsDeviceDirectorySource.loadConversationDevices` decodes
--     every row into an entry and refuses (`DirectoryRowUnrecognized`) on the first row it cannot
--     interpret; `MlsDeviceLifecycleCoordinator` treats a failed read as "unavailable" and returns
--     without proceeding. That refusal-on-partial behaviour is the property this file must not break.
--
-- WHY THE BOUND IS A REFUSAL AND NOT A PAGE. The box's title says "bounded directory-fetch
-- pagination and response-size limits"; its acceptance says "a large device set cannot cause
-- unbounded client/server work". This file delivers the acceptance and deliberately does not page
-- the response. The set this RPC returns is the input to a *commit* decision — who joins the group —
-- and a page is a set that looks complete while being partial. That failure is already owned by
-- 20270118124700's own comment, by the client's "a filtered row is indistinguishable from a device
-- the directory never had" note, and by `tools/verify-mls-directory-completeness.py`, whose D3
-- requires this RPC to stay one unbounded, deterministically ordered statement. So the size limit
-- is placed *in front of* the answer: count the rows the read would return, and if there are more
-- than the ceiling, refuse with a typed error and return nothing at all. Bounded work, no partial
-- truth.
--
-- THE NUMBER. `10000` rows, stated once, in `public.mls_directory_row_limit()`, so the ceiling is a
-- value the repository owns rather than a literal repeated at every call site. It is derived, not
-- picked:
--
--     100 participants (the shipped MC015 cap) x 100 device-generation rows per participant
--
-- 100 rows per account is ~12 days at the absolute worst case P02-036 + P02-037 permit (8 new
-- devices and 4 key versions per device per rolling 24h) and far more than an honest account ever
-- accumulates, because the shipped client never rotates (`own?.version ?: 1` — recorded while
-- closing P02-037): an honest account grows by roughly one row per installed device.
--
-- What it buys in bytes was measured rather than estimated: `tools/p02-038-tests/` serialises this
-- projection to JSON per row and gets 250 bytes, so the ceiling bounds a maximal answer near 2.4 MB.
-- That is a floor on the real figure, not the figure — the harness's `signing_key_fingerprint` values
-- are shorter than production's — and the number the box actually cares about is the row count, which
-- is exact. It is a safety valve, not a product limit: the group that reaches it is already broken,
-- and the correct follow-up is pruning `mls_devices` history or narrowing this read to the generations
-- the client can actually use — both of which change what the directory *is* and are therefore not
-- slipped in beside a count.
--
-- WHAT THIS DOES NOT BOUND, and why that is deliberate: `get_mls_key_packages` also has no row
-- bound. It is left alone because a valve there fires in *normal* operation — the publish ceiling is
-- 40 unclaimed packages per (device, key_version) by design (P03-019), so a healthy large group
-- legitimately reads thousands of rows, and refusing it would turn good mailbox hygiene into "cannot
-- Add anyone". Its growth is rate-bounded upstream instead. `get_mls_device_key_history` is read
-- per device, not per conversation. Widening this valve to more RPCs is a change to be derived from
-- measurement, like this one was, not extended by analogy.

-- The ceiling. `language sql` + `immutable` + a locked search path so the planner may inline it, and
-- so the value cannot be redefined underneath a running query without a migration.
create or replace function public.mls_directory_row_limit()
returns integer
language sql
immutable
set search_path = ''
as $$
    select 10000
$$;

comment on function public.mls_directory_row_limit() is
    'P02-038: the largest row count public.get_mls_conversation_devices will answer with. Above it the '
    'read refuses (EE035 mls_directory_too_large) instead of truncating, because this set decides who '
    'joins an MLS group and a partial answer would read as a complete one. 100 participants (the '
    'MC015 group cap) x 100 device-generation rows each; raising it is a migration, not a client flag.';

-- Not client-callable, on purpose. The platform's default privileges would otherwise hand `authenticated` a
-- function whose only effect is to advertise — and, to anyone who later mistakes it for a knob, move — the
-- server's own ceiling. `get_mls_conversation_devices` is `security definer` and is the owner of this function,
-- so the read keeps calling it while no client can. `tools/verify-directory-trust-doc.py` D1 lists every MLS
-- function `authenticated` may execute, and this line is what keeps a valve from becoming a row in that table.
revoke all on function public.mls_directory_row_limit() from public, anon, authenticated;

-- The read itself, redefined with exactly one inserted block. Everything outside that block is
-- verbatim from 20270118124700_mls_conversation_device_checkpoint.sql: the signature, the six
-- returned columns and their order, the two existing refusals, the join, the ordering, the
-- attributes. `create or replace` therefore keeps the existing `revoke all ... from public, anon` /
-- `grant execute ... to authenticated` from that file and needs no ACL re-application; no argument
-- was added, so no caller recompiles.
create or replace function public.get_mls_conversation_devices(p_conversation_id uuid)
returns table (
    user_id uuid,
    device_id text,
    key_version integer,
    ciphersuite text,
    signing_key_fingerprint text,
    lifecycle text
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    directory_rows integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if not exists (
        select 1
          from public.conversation_participants cp
          join public.conversations c on c.id = cp.conversation_id
         where cp.conversation_id = p_conversation_id
           and cp.user_id = me
           and c.kind = 'group'
           and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- p02-038:begin — size the answer before producing it. The probe is bounded by the ceiling
    -- itself (`limit ceiling + 1`), so detecting an oversized directory costs at most one row more
    -- than the ceiling allows and never scans the whole history; the `+ 1` is what lets `>` below
    -- distinguish "exactly at the ceiling" (answered) from "over it" (refused). The from/join/where
    -- is the answer's own, copied — counting a different predicate than the one returned would make
    -- the valve guard the wrong number, which is what
    -- tools/verify-directory-fetch-bound.py pins.
    select count(*)
      into directory_rows
      from (
        select 1
          from public.conversation_participants cp
          join public.mls_devices d on d.user_id = cp.user_id
         where cp.conversation_id = p_conversation_id
         limit public.mls_directory_row_limit() + 1
      ) oversized;
    if directory_rows > public.mls_directory_row_limit() then
        raise exception 'mls_directory_too_large' using errcode = 'EE035';
    end if;
    -- p02-038:end

    return query
    select d.user_id,
           d.device_id,
           d.key_version,
           d.ciphersuite,
           d.signing_key_fingerprint,
           d.lifecycle
      from public.conversation_participants cp
      join public.mls_devices d on d.user_id = cp.user_id
     where cp.conversation_id = p_conversation_id
     order by d.user_id, d.device_id, d.key_version desc;
end;
$$;

comment on function public.get_mls_conversation_devices(uuid) is
    'Returns public MLS device identities and lifecycle states for an authenticated participant; private '
    'keys and group state never cross the RPC boundary. The answer is complete or refused: above '
    'public.mls_directory_row_limit() rows the call fails with EE035 rather than returning a prefix '
    '(P02-038), and a caller must treat that refusal as "directory unavailable", never as "no devices".';

notify pgrst, 'reload schema';
