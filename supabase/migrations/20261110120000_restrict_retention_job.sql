-- Server-wide cleanup is not a user setting. A security-definer RPC callable by every
-- authenticated account could delete other users' data. Keep execution for the database owner
-- (including pg_cron, scheduled as the owner), not API roles.
revoke execute on function public.retention_run() from public, anon, authenticated;

-- A global maintenance audit may include internal error messages and other accounts' counts.
-- It does not belong in the per-account Profile tab or the authenticated API.
revoke select on table public.retention_run_log from authenticated;

notify pgrst, 'reload schema';
