# P04-059 group ID rotation — rejected draft, NOT a migration

This draft is preserved for design review only. **Do not deploy, execute, or wire a client to it.**
No SQL migration implementing rotation is present in the migration ledger. The draft below is
not a safe reboot protocol and does not satisfy P04-059. It was removed from the migration path
before any deployment, commit or push.

## Blocking findings from source inspection (2026-11-24)

1. The initial backfill covers only rows present at migration time. `get_or_create_mls_group`
   subsequently creates new group bindings without inserting a generation, so event and echo
   writes for new groups would fail the new foreign key. Initial creation must atomically create
   the initial generation and enforce collision handling against retired IDs.
2. A separate rotate RPC immediately changes the current binding before the first reboot commit
   and Welcome are accepted. A crash, timeout, failed key-package claim or invalid commit can
   leave the conversation on a new generation without a usable accepted commit. A successful
   response lost in transit also makes the retry fail. Design an atomic, idempotent commit-and-
   rotation protocol with recoverable receipts; include concurrency and failure semantics.
3. `get_mls_group_commit_events` pages across the conversation, filters on epoch/sequence and
   orders by `commit_seq` without a generation filter. Reusing sequence 1 creates ties, mixes
   histories and breaks strict pagination; a cursor for an old generation can hide the new one.
   Client catch-up and staged Welcome lookup also require a generation-aware transition and
   compatible cursor, including old clients and outstanding acknowledgements.
4. The draft leaves `leaf_count` from the prior group on the new binding; the accept RPC adds
   claimed KeyPackages to it, producing an incorrect count and potentially refusing valid
   reboot commits. The new generation needs an independently correct leaf accounting rule.
5. The draft's claimed permanent retirement is false after conversation deletion, because the
   ledger rows cascade with that conversation. Choose explicit deletion and retention semantics;
   do not claim global forever-uniqueness with the current schema.
6. A participant's active device alone can switch the binding. Review authorization, abuse,
   two-attempt enforcement and history/visibility boundaries against ADR 0078, rather than
   assuming a client-only attempt counter is a server authorization policy. The server cannot
   verify MLS semantics simply because it accepted opaque bytes.
7. Pending local provider flushes, lost RPC responses, concurrent rotations/commits, historical
   echo publication, message binding and two-device generation discovery need explicit tests.
   No database integration, Kotlin/Rust build, live deployment or device validation was run here.

The next implementation must solve these together; a static gate passing is not runtime evidence.
The draft is retained solely to avoid losing the analysis and is intentionally outside
`supabase/migrations/`.

## Rejected SQL draft (reference only)

```sql
-- ADR 0078 §2 reboot fork recovery (P04-059): the group-id rotation the Delivery Service owes.
--
-- WHAT WAS MEASURED BEFORE WRITING THIS. `accept_mls_group_commit` (winning body
-- 20270118131700) binds every commit to the conversation's *current* id: it locks the
-- `mls_conversation_groups` row and raises `wrong_mls_group` (EM017) unless the caller's
-- `p_group_id` equals it. ADR 0078 §2 defines `reboot` recovery as a clean-slate group under a
-- NEW id with group-context extensions migrated and everyone re-invited, so without a rotation
-- RPC a reboot attempt cannot even lodge its first commit: the staging is discarded, the
-- client-side 2-attempt bound is spent, and the conversation stays blocked. That gap is the
-- "EM017 backend gap" recorded under P04-059; `readd` (same id, fresh leaves) never needed it.
--
-- WHY ROTATION NEVER REWRITES A CHILD ROW. `mls_group_commit_events` and
-- `mls_group_state_echoes` both carried `group_id ... references mls_conversation_groups
-- (group_id) on delete cascade`, i.e. history rows were labelled with the *current* id by
-- foreign key. Rebinding `mls_conversation_groups.group_id` under those FKs would either be
-- refused while any history exists (NO ACTION on update) or, with a cascade rewrite, relabel
-- every past commit — and history is read-only by ADR 0078 §2 and by the P04-002 acceptance
-- (a legacy conversation cannot be relabelled). So the labels become immutable where they are
-- written: the two foreign keys are re-pointed at an insert-only ledger keyed by
-- `(conversation_id, group_id)`, and only the one column the EM017 binding compares against —
-- the conversation's current id — is updated. Old events keep their old id forever; new
-- reboot events get the new id and start `commit_seq` at 1 under it (the sequence allocator is
-- per `(conversation_id, group_id)`, so epoch 1 with `claimed_prior_epoch = 0` is accepted by
-- the existing first-event rules, and the client's receipt match — same rules as the membership
-- path — is satisfied without touching the accept body).
--
-- WHY THE LEDGER KEEPS EVERY ID EVER USED GLOBALLY UNIQUE. `mls_conversation_groups.group_id`
-- was `unique`, but an id that has left the current column would otherwise become available to
-- another conversation later; a `unique (group_id)` on the ledger retires ids permanently, so a
-- rotation can never hand two conversations the same label. The taken-id case and every other
-- malformed request raise `invalid_mls_group_id` (EM025 — free before this migration), while a
-- mismatched expectation keeps the binding's own `wrong_mls_group` (EM017): the refusal the
-- commit path already teaches the client is the same refusal rotation gives.
--
-- WHY THE ATTEMPT BOUND STAYS CLIENT-SIDE. The durable 2-attempt cap lives in
-- `MlsForkRecoveryCoordinator` beside the user's confirmation; the server's audit here is the
-- generation ordinal, which records *how often* a conversation rotated without pretending to
-- own a policy decision the device makes with its local incident state.
--
-- WHY `rotated_by` HAS NO FOREIGN KEY. The revocation audit
-- (20270118131400_mls_revocation_audit.sql) stores its initiator as a plain `uuid not null`
-- for the same reason: a profile deletion must never be blocked by an audit label, and the row
-- itself already dies with the conversation through `on delete cascade`. The column records
-- which account's credentials performed the rotation; it is evidence, not a constraint.

create table if not exists public.mls_group_generations (
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    group_id text not null,
    generation integer not null,
    rotated_by uuid not null,
    created_at timestamptz not null default now(),
    constraint mls_group_generations_pkey primary key (conversation_id, group_id),
    constraint mls_group_generations_group_id_unique unique (group_id),
    constraint mls_group_generations_group_id_nonempty check (group_id <> '' and char_length(group_id) <= 512),
    constraint mls_group_generations_generation_positive check (generation >= 1)
);

alter table public.mls_group_generations enable row level security;
revoke all on public.mls_group_generations from anon, authenticated;

-- Every conversation already in use earns generation 1 under its current id; `on conflict
-- do nothing` keeps a re-applied migration from double-counting ordinals.
insert into public.mls_group_generations (conversation_id, group_id, generation, rotated_by)
select g.conversation_id, g.group_id, 1, g.created_by
  from public.mls_conversation_groups g
on conflict do nothing;

-- Re-point both child FKs at the ledger. The constraint names stay identical, so every
-- catalog reader and pin that keys on `..._group_id_fkey` keeps its handle; the parent and the
-- on-delete behaviour are what change: labels follow the ledger (no action), never a rebinding
-- of the current id, and only a conversation delete can remove history.
alter table public.mls_group_commit_events
    drop constraint mls_group_commit_events_group_id_fkey;
alter table public.mls_group_commit_events
    add constraint mls_group_commit_events_group_id_fkey
    foreign key (conversation_id, group_id)
    references public.mls_group_generations (conversation_id, group_id);

alter table public.mls_group_state_echoes
    drop constraint mls_group_state_echoes_group_id_fkey;
alter table public.mls_group_state_echoes
    add constraint mls_group_state_echoes_group_id_fkey
    foreign key (conversation_id, group_id)
    references public.mls_group_generations (conversation_id, group_id);

-- The rotation RPC. Same security-definer envelope as the commit gateway: participant of a
-- group conversation with the flag on (EE007), an active device of the caller (EE025), the
-- expected current id under a row lock (EM017), then one ledger insert and the single-column
-- rebind. Idempotent from the caller's view only through failure: a second call with the same
-- new id is refused as taken, and the client's attempt bound decides whether that matters.
create function public.rotate_mls_group_id(
    p_conversation_id uuid,
    p_expected_group_id text,
    p_new_group_id text,
    p_sender_device_id text
)
returns table (
    group_id text,
    generation integer,
    rotated_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    current_group text;
    next_generation integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_conversation_id is null
       or p_expected_group_id is null or p_expected_group_id = '' or char_length(p_expected_group_id) > 512
       or p_new_group_id is null or p_new_group_id = '' or char_length(p_new_group_id) > 512
       or p_new_group_id = p_expected_group_id
       or p_sender_device_id is null
       or p_sender_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    then
        raise exception 'invalid_mls_group_id' using errcode = 'EM025';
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
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me
          and d.device_id = p_sender_device_id
          and d.lifecycle = 'active'
    ) then
        raise exception 'device_not_active' using errcode = 'EE025';
    end if;
    -- Well-formed but unavailable: any id any conversation has ever used is retired for good.
    -- A cross-conversation race here surfaces as the ledger's unique violation, which is still
    -- a refusal — the caller fails closed either way.
    if exists (
        select 1 from public.mls_group_generations gg
         where gg.group_id = p_new_group_id
    ) then
        raise exception 'invalid_mls_group_id' using errcode = 'EM025';
    end if;
    -- The binding itself: the expected id must still be the current one, checked under the
    -- same row lock the commit path takes, so a rotation cannot race a concurrent commit's
    -- view of the group.
    select g.group_id into current_group
      from public.mls_conversation_groups g
     where g.conversation_id = p_conversation_id
       for update;
    if current_group is null or current_group <> p_expected_group_id then
        raise exception 'wrong_mls_group' using errcode = 'EM017';
    end if;
    select coalesce(max(gg.generation), 0) + 1 into next_generation
      from public.mls_group_generations gg
     where gg.conversation_id = p_conversation_id;
    insert into public.mls_group_generations (conversation_id, group_id, generation, rotated_by)
    values (p_conversation_id, p_new_group_id, next_generation, me);
    update public.mls_conversation_groups g
       set group_id = p_new_group_id
     where g.conversation_id = p_conversation_id;
    return query
    select p_new_group_id, next_generation, now();
end;
$$;

revoke all on function public.rotate_mls_group_id(uuid, text, text, text) from public, anon;
grant execute on function public.rotate_mls_group_id(uuid, text, text, text) to authenticated;

```
