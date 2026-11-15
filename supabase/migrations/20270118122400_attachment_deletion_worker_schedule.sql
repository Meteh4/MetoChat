-- Copyright MetoChat contributors.
-- P06-024: schedule the attachment deletion worker — the last step between "queues correctly" and "erases".
--
-- WHAT THIS FILE DOES: exactly one thing. It registers one pg_cron job that calls the already-deployed
-- `public.dispatch_attachment_deletion_worker()`, which posts one pg_net request to the worker with the shared
-- secret read from Vault. It adds no erasure logic, no new function, no new privilege and no secret.
--
-- WHY IT IS SAFE TO SCHEDULE A WORKER THAT DELETES BYTES. The job is gated on the knob, in the command text:
--
--     select case
--              when (select value from public.retention_config
--                    where key = 'retention_attachment_worker_enabled') = 'true'
--              then public.dispatch_attachment_deletion_worker()
--            end;
--
-- With the knob closed — its state today — the job runs, evaluates the guard, and **does not invoke the worker at
-- all**: no function invocation, no pg_net request, no warning from the dispatch function about a missing Vault
-- secret. When the owner opens the knob, the path starts working within one interval and needs no further
-- deployment. The guard is in the command rather than in this migration so that it stays visible in `cron.job`
-- to anyone auditing the schedule, and so that closing the knob takes effect without touching cron.
--
-- WHY THE KNOB AND NOT THE SECRET. Gating on the Vault secret would make the schedule appear only after the secret
-- exists, which means the schedule itself could not be reviewed and deployed beforehand. Gating on the knob keeps one
-- authoritative switch — the same one `claim_queued_attachment_deletions` already refuses to work without — and
-- leaves the secret as a separate, auditable Vault entry whose value never enters this repository.
--
-- INTERVAL. Every 15 minutes. The worker caps itself at 25 objects per invocation and claims nothing while the knob
-- is closed, so the only cost of a short interval is a no-op evaluation; the only cost of a long one is latency
-- between an object becoming eligible and its bytes leaving Storage. Fifteen minutes is an operational choice, not a
-- retention policy value — the owner can change it with one `cron.schedule` call, and nothing else depends on it.
--
-- WHAT THIS FILE DOES NOT DO:
--   * It does not open the knob, add the Vault secret, redeploy the worker or invoke it. Those are the owner's
--     steps, in the order given in `docs/qa/p06-worker-golive-probe-plan.md`.
--   * It does not enable retention marking. `retention_attachment_marking_enabled` stays `false`, so the queue this
--     job drains is still only filled by the three migrations that retired the SQL erasure paths.
--   * It adds no retry, backoff, dead-letter or lease recovery (P06-027). A crashed invocation still strands its
--     claims in `deletion_queued`, and this schedule will skip them forever, as it must: claiming only
--     `deletion_eligible` is what makes a stuck row visible instead of silently re-deleted.
--
-- THE ACCEPTANCE THIS FILE CONTRIBUTES TO: "service credentials remain server-only and every result is checked."
-- The credentials stay in Vault and in the Edge environment; this schedule carries none. The checking is P06-024's
-- and P06-028's, unchanged.

do $$
declare
    v_schedule text := '*/15 * * * *';
    v_command  text := $job$select case
        when (select value from public.retention_config
              where key = 'retention_attachment_worker_enabled') = 'true'
        then public.dispatch_attachment_deletion_worker()
    end;$job$;
begin
    if not exists (select 1 from pg_extension where extname = 'pg_cron') then
        -- Same posture as the retention schedule: an unconfigured optional path is a notice, never an exception,
        -- because raising here would fail a migration over an extension the project may have chosen not to install.
        raise notice 'pg_cron is not installed; the attachment deletion worker is not scheduled. Run: SELECT cron.schedule(''attachment-deletion-worker'', ''*/15 * * * *'', <the guarded command in this file>);';
        return;
    end if;

    -- `cron.schedule` replaces a job with the same name, so applying this migration again is idempotent rather
    -- than a second job racing the first.
    perform cron.schedule('attachment-deletion-worker', v_schedule, v_command);

    raise notice 'attachment deletion worker scheduled as % (inert until retention_attachment_worker_enabled = true)', v_schedule;
end
$$;

comment on function public.dispatch_attachment_deletion_worker() is
    'P06-024/P06-061: queues ONE asynchronous pg_net POST to the attachment deletion worker. The shared secret '
    'stays in Vault, so it never appears in a table, a log, a shell or a return value. Scheduled by '
    '20270118122400 as attachment-deletion-worker every 15 minutes, gated on '
    'retention_attachment_worker_enabled so a closed knob costs no invocation at all. Returns whether it '
    'dispatched; never returns the secret or the endpoint. A missing secret is a warning and a false result, '
    'not an exception. service_role only.';
