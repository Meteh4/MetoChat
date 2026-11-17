-- P03-097: the public MLS projection may not exist unless the canonical ledger row does.
--
-- `public.mls_messages` is the ledger P03-055 budgets (its AFTER INSERT trigger charges the per-conversation
-- quota) and P03-040/P03-042..044 deduplicate and confirm against. `public.messages` is the projection every
-- client actually reads — one RLS policy, the fetch path, the fan-out. `send_mls_message` writes the projection
-- and, measured from `pg_proc.prosrc` on this project, **never reads the ledger**: it is the only function in the
-- deployed schema that sets `messages.mls_transport`, and it has no `mls_messages` reference at all. The existing
-- guard on that table, `enforce_group_message_encryption`, proves a row *looks* like an MLS message (`EM015` for
-- the wrong conversation kind, missing digest shape, and so on) — shape, not provenance. So "commit to the ledger
-- first, then project" was an invariant carried by a comment in `MlsOutgoingMessageSender` and by the client's
-- call order, and an authenticated member calling `send_mls_message` directly could fill the read path with
-- MLS-shaped rows that the budget, the conflict arbiter, and the confirmation step never see.
--
-- This migration makes the server hold the line, for every writer, present and future:
--
--   * keyed on `new.mls_transport is not null`, so the other five writers (`send_message`, `send_encrypted_message`,
--     `send_group_encrypted_message`, `forward_message`, `create_poll` — all measured `copies_mls = false`) are
--     untouched, and forwarding an MLS conversation's message cannot be broken by this rule;
--   * matched on **all three** of `(conversation_id, sender_id, client_id)`, not two: a ledger row from a different
--     sender sharing the same client id must not authorize this sender's projection;
--   * `security definer` with a locked search path because `mls_messages` has RLS enabled, zero policies and no
--     client grants — a non-definer trigger would raise `42501` inside every legitimate `send_mls_message` call,
--     turning the fix into an outage;
--   * refuses as ``EE031``, not the ``EE030`` that ``consume_mls_write_budget`` already owns. This refusal is
--     raised while inserting into ``public.messages`` and that one while inserting into ``public.mls_messages``,
--     so one code would make ``MlsRemoteRejection`` report a projection with no ledger row as "your conversation
--     reached its write cap" — a different problem with a different fix. ``EE031`` is the first free number in the
--     ``EE`` sequence across all 137 applied migrations;
--   * **BEFORE INSERT**, deliberately the opposite of P03-055's AFTER choice. -055 charges a counter and must not
--     charge rows `on conflict do nothing` discards; this rule *prevents* a row, so it has to run before the
--     insert is attempted. The interaction that follows is handled explicitly below.
--
-- The retry exemption, which is why the rule is not just "ledger row must exist". The projection's own conflict
-- target is `messages_sender_client_key`, and a BEFORE trigger fires for rows that `on conflict do nothing` then
-- discards (measured in P03-055). So a re-send of an already-projected message runs this check even though it
-- will insert nothing — and if ledger retention ever prunes the canonical row first, that harmless idempotent
-- retry would start failing with EE031 forever. An existing projection row for the same
-- (conversation, sender, client) is therefore accepted: it can only have been written by a call that already
-- passed this gate, so it carries the provenance rather than laundering a new row.

create or replace function public.require_mls_canonical_ledger_row()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    admitted boolean;
begin
    if new.mls_transport is null then
        return new;
    end if;

    select exists (
               select 1 from public.mls_messages m
                where m.conversation_id = new.conversation_id
                  and m.sender_id = new.sender_id
                  and m.client_id = new.client_id
           )
           -- An idempotent re-send of a row this gate already admitted; see the header.
        or exists (
               select 1 from public.messages p
                where p.conversation_id = new.conversation_id
                  and p.sender_id = new.sender_id
                  and p.client_id = new.client_id
                  and p.mls_transport is not null
           )
      into admitted;

    if admitted then
        return new;
    end if;

    raise exception 'mls_projection_without_canonical_row' using errcode = 'EE031';
end;
$$;

-- Nobody calls this by name; only the trigger may. Restated rather than assumed, because a client-executable
-- definer trigger function would let a caller test the gate for a victim's client id and learn, from the refusal
-- or its absence, whether a projection row already exists.
revoke all on function public.require_mls_canonical_ledger_row() from public, anon, authenticated;

drop trigger if exists messages_projection_requires_ledger_row on public.messages;
create trigger messages_projection_requires_ledger_row
    before insert on public.messages
    for each row execute function public.require_mls_canonical_ledger_row();

comment on function public.require_mls_canonical_ledger_row() is
    'BEFORE INSERT guard on public.messages (P03-097): a row carrying mls_transport must already have a canonical '
    'mls_messages row for the same (conversation_id, sender_id, client_id), or an existing projection row for it '
    '(idempotent re-send). Refuses with EE031 mls_projection_without_canonical_row. Trigger-only: not executable '
    'by anon/authenticated. No client arm maps EE031: MlsRemoteRejection.classify falls back to Unclassified, which is retryable, so a refused send keeps its pending attempt and re-drives through commit_mls_message instead of being told a quota it did not hit.';

notify pgrst, 'reload schema';
