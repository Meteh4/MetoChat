-- Copyright MetoChat contributors.
-- Make a push configuration that is missing say so.
--
-- `dispatch_notification_push` is best-effort by design: it must never fail the write that triggered
-- it, so it catches everything. That also made it **silent** — with no Vault secrets, no pg_net
-- extension, or a failing `net.http_post`, every sign of push disappeared at once: no Edge Function
-- log, nothing in FCM, not even a row in `net._http_response`. The only way to tell "the chain broke"
-- from "there was nothing to send" was to suspect the database first.
--
-- The same function, with the missing configuration in the database log (Dashboard > Logs):
--
--     warning: push: notification_push_url / notification_push_secret are missing in Vault;
--              nothing was sent for message
--
-- It keeps its promise — the write still succeeds — and the reason is one line of log away.

create or replace function public.dispatch_notification_push(p_event jsonb)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    endpoint text;
    secret text;
begin
    select decrypted_secret into endpoint
    from vault.decrypted_secrets
    where name = 'notification_push_url';

    select decrypted_secret into secret
    from vault.decrypted_secrets
    where name = 'notification_push_secret';

    if endpoint is null or secret is null then
        raise warning
            'push: notification_push_url / notification_push_secret are missing in Vault; '
            'nothing was sent for % (supabase/README.md §5 step 4)',
            p_event ->> 'type';
        return;
    end if;

    perform net.http_post(
        url := endpoint,
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'x-metochat-push-secret', secret
        ),
        body := p_event,
        timeout_milliseconds := 5000
    );
exception when others then
    -- Never fail the write that triggered the notification.
    raise warning 'dispatch_notification_push(%) failed: %', p_event ->> 'type', sqlerrm;
end;
$$;

revoke execute on function public.dispatch_notification_push(jsonb) from public, anon, authenticated;
