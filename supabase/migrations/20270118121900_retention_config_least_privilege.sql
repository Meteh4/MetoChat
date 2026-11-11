-- P06-066: least privilege on the retention settings table — the cleanup knobs must not rest on
-- RLS alone.
--
-- WHAT WAS WRONG. `public.retention_config` is created by 20261108120000, which revoked everything
-- from `anon` and granted `SELECT` to `authenticated`. It did NOT revoke the write privileges that
-- Supabase's platform default privileges had already installed when the table was created, so
-- `authenticated` still holds INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES and TRIGGER. Nothing
-- exercises them: the only policy that could permit a write, `"No direct writes to retention
-- config"`, is `FOR ALL USING (false) WITH CHECK (false)`, and that was verified live during
-- P06-032. The consequence is not a vulnerability today — PostgREST exposes no path that these
-- grants would unlock, and it cannot issue `TRUNCATE` at all — it is that ONE control (a single RLS
-- policy) stood between a signed-in client and `retention_attachment_worker_enabled`, a setting
-- that enables physical deletion of objects. `TRUNCATE` is not subject to row-level security under
-- any circumstances, so for that privilege the policy was never the control it appeared to be.
--
-- WHAT THIS FILE DOES — grants only, no schema change, no behaviour change, no data change:
--   * Revokes INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES and TRIGGER on
--     `public.retention_config` from `authenticated`.
--   * Re-asserts the `anon` revoke from 20261108120000, so this file states the complete intended
--     privilege set rather than inheriting part of it silently.
--   * Re-grants `SELECT` to `authenticated`, which is all the client ever needed and all the read
--     policy was ever written for. Stated explicitly rather than assumed, because a `REVOKE ALL`
--     followed by an implicit "it still has select" is exactly the assumption that produced this
--     defect.
--   * Asserts the resulting state inside the same migration and raises if any write privilege
--     survives, so a deploy cannot half-succeed quietly. `has_table_privilege` reports the
--     EFFECTIVE privilege, so this also catches a write privilege arriving through role membership
--     rather than through a direct grant.
--
-- EVERY STATEMENT IS IDEMPOTENT. Re-applying this file changes nothing, and it cannot weaken the
-- table: it only removes privileges and re-grants `SELECT`.
--
-- DELIBERATELY NOT DONE, and why:
--   * No change to `"No direct writes to retention config"`. The policy stays exactly as it is, so
--     after this migration the knobs are guarded by TWO independent controls that must both fail,
--     instead of one. Removing it would trade defence in depth for tidiness.
--   * Nothing revoked from `postgres` (the owner) or `service_role`. Those are the authorized
--     server-side paths and the worker shares them; revoking there would break the only actors that
--     are supposed to change these settings. `tools/verify-retention-config-privileges.py` fails if
--     a future migration revokes from either.
--   * No `alter default privileges`. That would change the privilege set of every future table in
--     `public`, which is far beyond this box and would silently affect unrelated client access.
--     The platform default is a footgun worth recording, not a thing to fix from inside a leaf
--     migration.
--   * No change to how the knob is opened or read. P06-030 and P06-032 are already closed on
--     observed behaviour; this file does not touch them.
--
-- THE ACCEPTANCE IS NOT MET BY THIS FILE ALONE. P06-066 requires the resulting privilege set to be
-- read back from production, not from this text. Run the following after `supabase db push` and
-- expect authenticated = SELECT only:
--
--   select grantee, string_agg(privilege_type, ',' order by privilege_type)
--   from information_schema.role_table_grants
--   where table_schema = 'public' and table_name = 'retention_config'
--   group by grantee order by grantee;
--
-- and then confirm the knob still opens only through a privileged session, exactly as P06-032
-- recorded.

revoke insert, update, delete, truncate, references, trigger
    on public.retention_config
    from authenticated;

revoke all
    on public.retention_config
    from anon;

grant select
    on public.retention_config
    to authenticated;

do $$
begin
    -- Fail closed: at this point a signed-in client must be able to read the settings and nothing
    -- else. `has_table_privilege` with a list returns true if ANY listed privilege is held, so this
    -- one call covers all six.
    if has_table_privilege(
        'authenticated',
        'public.retention_config',
        'INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER'
    ) then
        raise exception
            '20270118121900: authenticated still holds a write privilege on retention_config';
    end if;

    if not has_table_privilege('authenticated', 'public.retention_config', 'SELECT') then
        raise exception
            '20270118121900: authenticated lost SELECT on retention_config, which the read policy and the owner reporting path require';
    end if;

    if has_table_privilege('anon', 'public.retention_config', 'SELECT, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER') then
        raise exception
            '20270118121900: anon holds a privilege on retention_config, which 20261108120000 revoked';
    end if;
end
$$;
