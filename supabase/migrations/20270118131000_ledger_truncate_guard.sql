-- P03-100: neither evidence ledger can be emptied in one statement.
--
-- What was measured, on the development project, before this file was written:
--
--     has_table_privilege(role, <ledger>, 'truncate')     mls_device_key_history   storage_deletion_journal
--       anon / authenticated                                      false                     false
--       service_role                                               TRUE                       TRUE
--
-- Both ledgers already refuse UPDATE by trigger (`mls_device_key_history_append_only`, BEFORE UPDATE, EE023;
-- `storage_deletion_journal_append_only`, BEFORE UPDATE OR DELETE, MC026), and the journal had `update, delete`
-- revoked from service_role in 20270118122900. None of that covers TRUNCATE, which is the one statement that
-- empties a table without ever touching a row:
--
--   * row-level security does not apply to TRUNCATE;
--   * a FOR EACH ROW trigger does not fire for TRUNCATE, so neither guard above runs;
--   * 20270118124000:150 revoked ALL from `anon, authenticated` only — `service_role` was never named — and
--     20270118122900:45 revoked only `update, delete`. So the worker role can truncate both ledgers today.
--
-- A statement-level BEFORE TRUNCATE trigger is what closes it, and it is the half a grant cannot be trusted for:
-- measured on a scratch cluster (tools/p03-100-tests/ledger-truncate-guard.test.mjs), a revoke does not bind the
-- table owner (P3d) while the trigger refuses the owner too (P4). The revoke is kept as well, for the roles this
-- project uses — belt and tag, the same reasoning 20270118122900:43-44 already states for the journal.
--
-- Deliberately NOT done, each for a measured reason:
--
--   * `revoke delete … from service_role` on mls_device_key_history, which would look like the same fix and buy
--     nothing. A foreign-key cascade is executed with the *referencing table owner's* privileges, not the
--     caller's: observed directly (P6), a role holding NO delete on the child still removed the child row by
--     deleting the parent. So the child's ACL is not the control for cascade-driven deletion, and writing it
--     into this file as if it were is the kind of claim this repository already had to retract once (P03-096).
--     What the ledger's DELETE immunity actually rests on is `public.profiles` having no DELETE policy — both
--     client roles do hold DELETE on profiles (measured true), and only RLS stops them. P03-100's H8 ratchets
--     that, on the other table, rather than pretending the ledger's own grants do the work.
--   * widening the key-history guard to DELETE. A BEFORE DELETE row trigger *does* fire for a cascaded delete —
--     observed (P2): the refusal propagated up and aborted the parent delete, leaving the row behind. Because
--     `user_id … references public.profiles (id) on delete cascade` is the account-deletion path (P06-038), that
--     guard would make every account deletion fail. This is why this table guards UPDATE and not DELETE, and why
--     the journal can: it has zero outgoing foreign keys (measured), so no cascade can ever reach it.
--   * a new SQLSTATE. Each ledger reuses its existing guard function, so TRUNCATE is refused with the same
--     EE023 / MC026 the UPDATE path already produces and no (rpc, code) pair in MlsRemoteRejection changes.
--
-- Nothing in this repository truncates either table (zero `truncate` statements naming them in
-- supabase/migrations/), and DROP TABLE is not TRUNCATE (P4c), so schema replays and `supabase db reset` are
-- unaffected.

revoke truncate on public.mls_device_key_history from public, anon, authenticated, service_role;
revoke truncate on public.storage_deletion_journal from public, anon, authenticated, service_role;

drop trigger if exists mls_device_key_history_no_truncate on public.mls_device_key_history;
create trigger mls_device_key_history_no_truncate
    before truncate on public.mls_device_key_history
    for each statement execute function public.mls_device_key_history_is_append_only();

drop trigger if exists storage_deletion_journal_no_truncate on public.storage_deletion_journal;
create trigger storage_deletion_journal_no_truncate
    before truncate on public.storage_deletion_journal
    for each statement execute function public.storage_deletion_journal_immutable();
