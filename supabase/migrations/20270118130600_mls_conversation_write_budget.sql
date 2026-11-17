-- P03-055: bound per-conversation MLS write volume, not just the size of one payload.
--
-- What was already true, measured rather than assumed: every MLS write path caps ONE row.
-- `commit_mls_message` refuses `char_length(p_mls_transport) > 1400000`, `mls_group_commit_events`
-- carries `char_length(commit) <= 6000000` and `char_length(welcome) <= 6000000` as table checks,
-- and `publish_mls_key_package` refuses packages over 400000 characters. What nothing bounded was
-- HOW MANY such rows one conversation could take in a window. Application messages are the open
-- path: `commit_mls_message` only requires the message to name the *current* epoch, and an
-- application message never advances it — so one member of a 150-leaf group can append a 1.4 MB
-- envelope per send forever, and every accepted row is fanned out to every other member through
-- Realtime. That is the box's "unbounded database/Realtime work", and the multiplier is the group
-- size, so the per-row cap cannot be the answer.
--
-- The group-commit path is deliberately NOT budgeted here, because it is already bounded
-- structurally and adding a second bound would only create false refusals: `mls_group_commit_events`
-- is unique on (conversation_id, group_id, epoch), so a commit-event row cannot be duplicated or
-- padded without advancing the epoch, which is real protocol work with real KeyPackage
-- consumption — bounded by the 64-package batch limit, the 150-leaf ceiling, and the 40-row
-- mailbox ceiling of 20270118130100.
--
-- Why a trigger instead of a check inside the RPC: the budget has to cover *every* writer of the
-- table, including ones this repository has not written yet, and an RPC-internal check would also
-- have to be re-derived for every future caller. It is also what makes the enforcement honest about
-- size: the trigger counts the bytes the row actually stores (`mls_transport` plus its digest),
-- which is what the database and the Realtime fan-out pay for, not what the caller declared.
--
-- Why AFTER INSERT and not BEFORE. Measured on the development project before this file was
-- written, on a throwaway `public.tmp_p03_055_*` clone: PostgreSQL fires a BEFORE INSERT trigger for
-- a row that `on conflict do nothing` then discards. `commit_mls_message` resolves a retried send
-- through exactly that path (`mls_messages_conversation_client_key`), so a BEFORE trigger would
-- charge a client for re-sending a message whose response it never received — an idempotent retry
-- would consume quota it never used, and a lost-response retry loop at the ceiling would lock the
-- conversation for a minute. An AFTER INSERT trigger never fires for a discarded row: only a write
-- that actually happened is charged. The same test showed a refusal leaves nothing behind (the row
-- and its own charge roll back together), so this is a bound on committed volume, which is the
-- quantity the box is about.
--
-- The numbers: 600 messages and 64 MiB of stored transport per conversation per minute. A
-- 150-leaf group where every member sends one message every two seconds is ~75 messages/minute, so
-- the count is ~8x the loudest plausible human aggregate; 64 MiB is ~46 maximum-size envelopes, and
-- a normal 4 KB ciphertext (~5.4 KB base64) could not reach it in 11,000 messages. A conversation
-- that trips either number is being written by automation, not typed in. The budget is shared by the
-- whole conversation on purpose — that is what makes it a bound rather than a per-attacker allowance
-- multiplied by group size — and the fixed one-minute window means a burst straddling an edge can
-- see 2x, which is the standard fixed-window trade-off and is why the caps are set with headroom.

create table public.mls_conversation_write_budget (
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    window_start timestamptz not null default now(),
    writes integer not null,
    bytes bigint not null,

    -- No message content, no identity: two counters and the start of their window. The cascade
    -- with `conversations` is the whole erasure story, which is why no retention job is needed here.
    constraint mls_conversation_write_budget_pkey primary key (conversation_id),
    constraint mls_conversation_write_budget_writes_range check (writes between 0 and 100000),
    constraint mls_conversation_write_budget_bytes_range check (bytes between 0 and 1073741824)
);

comment on table public.mls_conversation_write_budget is
    'Server-internal fixed-window write budget per conversation (P03-055). It stores only a counter and a window start, so it holds no user data and is erased by the conversation cascade.';
comment on column public.mls_conversation_write_budget.writes is
    'Rows inserted into public.mls_messages for this conversation inside the current window. Reset to 1 when window_start falls outside the window.';
comment on column public.mls_conversation_write_budget.bytes is
    'Characters of stored transport (plus digest) those rows carry, counted from the row the trigger fired for, not from a caller-declared length.';

alter table public.mls_conversation_write_budget enable row level security;

-- Clients never read or write the budget: RLS has no policies, and the table is revoked outright so
-- a client cannot lower its own ceiling by deleting a row.
revoke all on public.mls_conversation_write_budget from anon, authenticated, public;

create or replace function public.consume_mls_write_budget(
    p_conversation_id uuid,
    p_bytes bigint
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    max_writes constant integer := 600;
    max_bytes constant bigint := 67108864;
    used_writes integer;
    used_bytes bigint;
begin
    -- One statement, one row, indexed by the primary key: the window reset and the charge happen in
    -- the same atomic upsert, so there is no read-then-write race in which two senders both see a
    -- fresh window. Concurrent writers of the same conversation serialise on this row; that is the
    -- nature of a shared budget, and `commit_mls_message` already takes a group-row lock for its
    -- epoch check, so no new lock ordering is introduced.
    insert into public.mls_conversation_write_budget as b (conversation_id, window_start, writes, bytes)
    values (p_conversation_id, now(), 1, greatest(coalesce(p_bytes, 0), 0))
    on conflict (conversation_id) do update
    set window_start = case
                           when b.window_start < now() - interval '1 minute' then now()
                           else b.window_start
                       end,
        writes = case
                     when b.window_start < now() - interval '1 minute' then 1
                     else b.writes + 1
                 end,
        bytes = case
                    when b.window_start < now() - interval '1 minute' then greatest(coalesce(p_bytes, 0), 0)
                    else b.bytes + greatest(coalesce(p_bytes, 0), 0)
                end
    returning b.writes, b.bytes into used_writes, used_bytes;

    if used_writes > max_writes or used_bytes > max_bytes then
        raise exception 'mls_write_quota_exceeded' using errcode = 'EE028';
    end if;
end;
$$;

comment on function public.consume_mls_write_budget(uuid, bigint) is
    'Charges one conversation write to the current window and refuses with EE028 when the window budget is exceeded. Trigger-only: not executable by anon or authenticated.';

revoke all on function public.consume_mls_write_budget(uuid, bigint) from public, anon, authenticated;

create or replace function public.charge_mls_message_write_budget()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform public.consume_mls_write_budget(
        NEW.conversation_id,
        char_length(NEW.mls_transport) + char_length(NEW.mls_message_digest)
    );
    return new;
end;
$$;

comment on function public.charge_mls_message_write_budget() is
    'AFTER INSERT budget charge for public.mls_messages (P03-055). AFTER, so a retried send discarded by on conflict do nothing is not charged; the refusal it raises rolls the row back, so a refused write leaves nothing in the table, the WAL, or Realtime.';

revoke all on function public.charge_mls_message_write_budget() from public, anon, authenticated;

create trigger mls_messages_conversation_write_budget
    after insert on public.mls_messages
    for each row execute function public.charge_mls_message_write_budget();

notify pgrst, 'reload schema';
