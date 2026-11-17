-- P02-039: record *who* retired a device key, without recording anything secret to do it with.
--
-- WHAT WAS MEASURED BEFORE WRITING THIS. `revoke_mls_device`, as its winning definition stood in
-- 20270118130400, set `lifecycle = 'revoked'` and `retired_at = now()`, and the recorder trigger appended a
-- `revoked` row to `mls_device_key_history`. So *when* a key left service and *what it was* are already
-- recorded — the missing half is the acceptance's other two nouns: *which account and which device initiated
-- it*. `retired_at` is set by the same statement that retires the row, so a reader cannot tell a revocation the
-- owner made from one a background writer made, and nothing at all identifies the session it was made from.
-- Those fields did not exist anywhere in the schema: `select`ing the JWT claims other than `sub` appears in no
-- migration in this repository (measured), so the server had no notion of the caller's session even to log it.
--
-- WHY A NEW TABLE INSTEAD OF NEW COLUMNS ON `mls_devices`. `mls_devices` has a peer read policy — every
-- participant of a shared conversation can already read every row of it (that policy is what makes the
-- directory usable) — so an actor column added there would be a *peer-visible* record of which account and
-- which session a key was retired from. Nothing needs that, and it is precisely the kind of detail that turns
-- an audit field into a disclosure. A separate table with no policies and no grants is readable only by its
-- owner and by an administrator running SQL, which is what "can be investigated" means for this box.
--
-- WHY THE RECORD IS WRITTEN BY THE RPC, NOT BY A TRIGGER ON `mls_devices`. The recorder trigger sees row
-- transitions and nothing else; the actor is a property of the *request*, and only the request's own frame
-- still has the session and role claims set. A trigger would also have to re-derive the caller, which is how an audit table ends up recording the table owner (`postgres`) on every background write
-- and looking authoritative while it is an artifact of who ran the statement.
--
-- WHY `actor_role` IS STORED EVEN THOUGH IT CANNOT VARY YET. Because `revoke_mls_device` reaches
-- `authenticated` and nobody else (20270118123900 revokes the default PUBLIC grant and re-grants one role, and the
-- harness measures that a service-role call to the function is refused with 42501), the column is constant for now.
-- It is still evidence rather than decoration: it records which role the *call* arrived on, so a reader checking a
-- revocation is not inferring that from the shape of the API — and the day a second role is granted execute, the
-- records start saying so by themselves instead of quietly becoming wrong.
--
-- WHY `actor_user_id = user_id` IS A CHECK CONSTRAINT AND NOT JUST AN OBSERVATION. Today the RPC scopes the
-- revocation to `auth.uid()`, so the two are always equal — which is exactly why storing both is worth the
-- column: the row is evidence that equality was *enforced at the time*, not inferred afterwards from the shape
-- of the API. The CHECK makes it structural: the table cannot store a cross-account revocation, so a future
-- second writer (a worker, an admin tool) has to amend the constraint on purpose and say what it is doing in
-- `channel`, instead of quietly reusing a column that was always self-scoped.
--
-- WHY THE SESSION VALUE IS READ THROUGH THE FUNCTION THAT ALREADY READS IT. `public.current_auth_session_id()`
-- (from 20261101120000) returns `auth.jwt() ->> 'session_id'` when it is a uuid and NULL otherwise — its own
-- comment names the cases: a service-role token, or an environment with the claim disabled. Reusing it instead of
-- inventing a claim read buys three things at once: the audit's session id and `device_sessions.auth_session_id`
-- are the same extraction, so the join that names the installation works by construction rather than by hope; the
-- NULL-when-malformed behaviour is already a shipped, already-deployed contract (verified present on the live
-- project today, alongside `auth.uid`/`auth.role`/`auth.jwt`); and no new column can make the audited operation
-- fail, because the function never raises. `actor_role` uses `auth.role()` for the same family reason: its only
-- failure mode is a malformed claims JSON, and the `auth.uid()` call four lines above would already have failed on
-- that, so it cannot be the thing that breaks a revocation.
--
-- WHY THE INITIATING DEVICE IS COPIED IN RATHER THAN ONLY JOINED. The acceptance names the initiating
-- *account and device*, and `device_sessions` already maps a session to an installation, so the defensible question
-- is why store `actor_device_id` at all. Because that mapping is not durable: `device_sessions` rows are the app's
-- own reporting, and a session row that is deleted (or a `device_id` that was never reported — the column is
-- nullable there too) would leave a record that names an account and a session but no device, and the reader could
-- not tell "no device existed" from "the row is gone". So the value is copied at the moment of the revocation,
-- which is what an audit row is for, and the join stays available for everything else about that installation.
-- It stays nullable for the same reason as the session id: a device that cannot be named is recorded as unnamed.
--
-- WHY THE AUDIT INSERT IS NOT WRAPPED IN A HANDLER. A `begin/exception/ignore` around it would keep
-- revocations succeeding while the trail silently stopped being written — an audit table that is sometimes
-- empty is worse than an obviously absent one, because it invites a reader to trust a zero. So the insert runs in
-- the same transaction as the retirement, under the lock the row is read with, and it is written so that nothing
-- in the table can reject it by accident: the only CHECK on the actor columns is the equality the function
-- guarantees by construction (`actor_user_id` is `v_user`, and `v_user` is the scope of the read that found the
-- row), `prior_lifecycle` can only be one of the two states the retirement predicate accepts, `channel` is a
-- literal, and there is no foreign key to the session table — a session row is deleted on sign-out and the audit
-- has to outlive it.
--
-- WHAT THIS DOES NOT CHANGE, measured rather than promised. `revoke_mls_device` keeps its signature, its
-- `returns void`, both of its refusals (`EE401`, `EE022`) and their SQLSTATEs, the `pending_approval`/`active`
-- predicate that decides what may be retired, and the single write to `mls_devices` — so the directory read, the
-- fan-out view and the ledger append behave exactly as before. The mechanism inside changes from "UPDATE, then
-- read `row_count`" to "locking read, then UPDATE by id", because the record needs the row's id and its prior
-- state, and a `for update` read is what makes the pair describe one row rather than whatever matched twice.
-- No Kotlin file was touched: nothing a client decodes gained or lost a field.
--
-- WHAT IT DOES NOT SURVIVE. `user_id ... on delete cascade` mirrors `mls_device_key_history`: the trail
-- outlives the retirement of a device row, not the deletion of an account, and that is the same limit the
-- ledger already has — measured, because the ledger's own header says its keyless `device_row_id` is what
-- survives while `user_id` cascades. Making an audit row outlive erasure is a retention decision (ADR 0036 and
-- the P06 erasure work own it), not something this box can take unilaterally by adding a column.

-- ---------------------------------------------------------------------------------------------
-- 1. The table
-- ---------------------------------------------------------------------------------------------

create table public.mls_device_revocation_audit (
    -- Identity, not a uuid, for the same reason the ledger uses one: the order of these rows is evidence.
    id bigint generated always as identity primary key,

    -- No foreign key on purpose, and it is the ledger's reasoning: a record of a retirement must outlive the
    -- directory row it describes, and a cascade here would delete the evidence with the row.
    device_row_id uuid not null,
    user_id uuid not null references public.profiles (id) on delete cascade,

    -- Denormalised identity, so an administrator reading this table alone can tell which device generation left
    -- service without also holding the (possibly gone) directory row.
    device_id text not null,
    key_version integer not null,
    prior_lifecycle text not null,

    -- The initiator. `actor_user_id` is the account whose credentials retired the row; the equality below is
    -- the constraint the header argues for, not decoration.
    actor_user_id uuid not null,
    actor_role text,
    actor_auth_session_id uuid,
    -- Copied, not joined: see the header. Nullable, and NULL means "no session row named a device", which the
    -- reader cannot distinguish from a deleted one without going and looking — so it is recorded as unnamed here.
    actor_device_id text,

    -- Which path wrote the record. One value today, deliberately: a second writer (an admin tool, a worker that
    -- retires keys of its own) then has to widen a CHECK constraint in a migration a reviewer sees, rather than
    -- invent a string in code nobody greps for.
    channel text not null default 'rpc',

    revoked_at timestamptz not null default now(),

    constraint mls_device_revocation_audit_prior_lifecycle_known check (
        prior_lifecycle in ('pending_approval', 'active')
    ),
    constraint mls_device_revocation_audit_channel_known check (channel = 'rpc'),
    constraint mls_device_revocation_audit_actor_is_the_owner check (actor_user_id = user_id),
    -- A presence rule, not the no-material rule: "no key material here" is a property of the *column set*, which
    -- no CHECK on one column can express. It is enforced where it can be — `tools/verify-revocation-audit.py`
    -- refuses a column whose name looks like key material — because `leaf_public_key`, `signing_key_fingerprint`
    -- and `binding_signature` live in the ledger, which is where a reader goes for *what* the key was. This table
    -- answers *who retired it*, and a fingerprint or signature copied in here would be a second copy of a
    -- secret-shaped value with a different reader set.
    constraint mls_device_revocation_audit_device_id_present check (device_id <> '')
);

comment on table public.mls_device_revocation_audit is
    'P02-039: who retired which device key, when, from which session and which installation. No key material. Append-only by trigger; '
    'no client grant and no RLS policy, so it is readable only by an administrator or the table owner. Written by '
    'revoke_mls_device in the same transaction as the retirement, by the function rather than by a trigger, because '
    'the actor is a property of the request.';
comment on column public.mls_device_revocation_audit.device_row_id is
    'The mls_devices row this record describes. Keyless on purpose: the evidence must outlive the row.';
comment on column public.mls_device_revocation_audit.actor_user_id is
    'auth.uid() at the moment of the revocation. Constrained equal to user_id, so the table cannot hold a '
    'cross-account revocation without an explicit decision.';
comment on column public.mls_device_revocation_audit.actor_role is
    'The JWT role the call arrived on, from auth.role(). It can only be the authenticated role while the grants of '
    '20270118123900 are the only ones in force, and it is stored rather than inferred so that a future grant to a '
    'different role shows up in the data by itself.';
comment on column public.mls_device_revocation_audit.actor_auth_session_id is
    'The GoTrue session that issued the call, by public.current_auth_session_id(): NULL for a service-role token '
    'or where the claim is disabled. Join to device_sessions.auth_session_id to name the installation; that row '
    'may already be gone, which is a limit of this field, not of this table.';
comment on column public.mls_device_revocation_audit.actor_device_id is
    'The installation id the caller''s session carried on public.device_sessions at the moment of the revocation, '
    'copied rather than joined because that mapping is not durable. NULL when the session named none.';
comment on column public.mls_device_revocation_audit.channel is
    'Which code path wrote the record. Exactly one value today; widening it is a constraint change on purpose.';

-- ---------------------------------------------------------------------------------------------
-- 2. Nobody may edit it, and nobody outside the database may read it
-- ---------------------------------------------------------------------------------------------

alter table public.mls_device_revocation_audit enable row level security;

-- No `create policy` here, and that is the design, not an omission: RLS with zero policies returns nothing to
-- any role that is not a superuser or the table owner, so the account whose device was retired cannot enumerate
-- which of its own sessions did it from a client token either. `tools/verify-directory-trust-doc.py` counts this
-- table among the ones a client cannot read, and its report is where the README's numbers come from.
revoke all on public.mls_device_revocation_audit from public, anon, authenticated, service_role;

create function public.mls_device_revocation_audit_is_append_only()
returns trigger
language plpgsql
as $$
begin
    -- A bare unconditional refusal, with no data access in the body, and no SECURITY DEFINER and no pinned
    -- search_path either: both would be an authority with nothing to use it on. This mirrors
    -- `mls_device_key_history_is_append_only` deliberately, because a guard that reads is a guard whose
    -- search_path and grants suddenly matter (rule H6 of tools/verify-mls-key-history-ledger.py spells out why),
    -- and because a direct call from a client is refused at compile time with 0A000, not by this body.
    raise exception 'mls_device_revocation_audit is append-only' using errcode = 'EE034';
end;
$$;

comment on function public.mls_device_revocation_audit_is_append_only() is
    'P02-039: refuses every UPDATE of a revocation audit row. DELETE is deliberately not refused, because the '
    'account-deletion cascade must still be able to erase; no client or worker holds the privilege anyway '
    '(measured below), and TRUNCATE is refused by a statement-level trigger, since it is the one statement that '
    'empties a table without touching a row.';

drop trigger if exists mls_device_revocation_audit_no_update on public.mls_device_revocation_audit;
create trigger mls_device_revocation_audit_no_update
    before update on public.mls_device_revocation_audit
    for each row execute function public.mls_device_revocation_audit_is_append_only();

drop trigger if exists mls_device_revocation_audit_no_truncate on public.mls_device_revocation_audit;
create trigger mls_device_revocation_audit_no_truncate
    before truncate on public.mls_device_revocation_audit
    for each statement execute function public.mls_device_revocation_audit_is_append_only();

-- The privileges that make "no client grant is needed to be safe" unnecessary rather than assumed. This is
-- P03-100's lesson applied before the fact rather than after it: on this project a new table in `public` can
-- arrive with `service_role` privileges already attached, and TRUNCATE is not covered by an UPDATE/DELETE
-- refusal or by RLS.
revoke truncate, update, delete on public.mls_device_revocation_audit from public, anon, authenticated, service_role;

-- ---------------------------------------------------------------------------------------------
-- 3. The RPC that writes it — the 20270118130400 body, with the record added
-- ---------------------------------------------------------------------------------------------

create or replace function public.revoke_mls_device(p_device_id text, p_key_version integer)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user uuid := auth.uid();
    v_row_id uuid;
    v_prior text;
    v_actor_device text;
    -- Read once, used twice: the same value goes into the session lookup and into the record, so the two cannot
    -- disagree about which session made the call even in principle.
    v_session uuid := public.current_auth_session_id();
begin
    if v_user is null then
        raise exception 'EE401 not_authenticated' using errcode = 'EE401';
    end if;

    perform 'p02-039:begin'; -- P02-039: the delta marker; see tools/verify-revocation-audit.py
    -- The row is read under a lock first, for two reasons that are not about speed. `device_row_id` and
    -- `prior_lifecycle` have to describe the exact row the UPDATE below retires, and which row that was is not
    -- knowable afterwards without a second read; and holding the lock across the UPDATE and the audit insert is
    -- what makes the pair indivisible, so a reader never finds a retired row with no record or a record with no
    -- retired row. What may be retired did not change: the four predicates 20270118130400 put in its WHERE clause
    -- are here unchanged, so an already-retired row still answers EE022 rather than getting a fresh timestamp.
    select d.id, d.lifecycle
      into v_row_id, v_prior
      from public.mls_devices d
     where d.user_id = v_user
       and d.device_id = p_device_id
       and d.key_version = p_key_version
       and d.lifecycle in ('pending_approval', 'active')
     for update;

    if v_row_id is null then
        raise exception 'EE022 device_not_found' using errcode = 'EE022';
    end if;

    -- The initiating installation. Read after the eligibility check and before the write, so a refused call never
    -- touches the session table at all; nothing is written there, and RLS is irrelevant because this function runs
    -- as its owner.
    select s.device_id
      into v_actor_device
      from public.device_sessions s
     where s.user_id = v_user
       and s.auth_session_id = v_session;

    -- Redundant by construction — the lock above guarantees both scopes — and kept anyway: a write that is
    -- self-scoped does not depend on the read before it having been the only possible reader, and
    -- `tools/verify-mls-revoke-claims.py` pins the app's confirmation copy to the lifecycle predicate *this*
    -- statement carries. `where id = v_row_id` is what makes the record and the retirement describe one row.
    update public.mls_devices
       set lifecycle = 'revoked',
           retired_at = now()
     where id = v_row_id
       and user_id = v_user
       and lifecycle in ('pending_approval', 'active');

    -- No exception handler: see the header. The actor values not derived from `v_user` come from the request
    -- frame while it still exists, through helpers that return NULL rather than raise.
    insert into public.mls_device_revocation_audit (
        device_row_id, user_id, device_id, key_version, prior_lifecycle,
        actor_user_id, actor_role, actor_auth_session_id, actor_device_id, channel
    ) values (
        v_row_id, v_user, p_device_id, p_key_version, v_prior,
        v_user,
        nullif(auth.role(), ''),
        v_session,
        v_actor_device,
        'rpc'
    );
    perform 'p02-039:end';
end;
$$;

comment on function public.revoke_mls_device(text, integer) is
    'P02-012/P02-013/P02-039: retires one of the calling account''s own MLS device rows and appends a '
    'revocation audit record naming the initiating account, role, session and installation. Signature, refusal '
    'codes and the rows it may retire are unchanged from 20270118130400; it does not evict the device from an MLS '
    'group, which is a separate path (P02-039 records the act, P02-026 owns the eviction).';

-- No `grant execute` here on purpose. The signature is unchanged from 20270118123900/20270118130400, so the
-- `authenticated` EXECUTE already attached to that identity is still attached — the reason 20270118130400 replaced
-- these functions with the same argument lists instead of new ones. Re-granting would advertise a change where
-- there is none, and dropping the grant would take one away.
