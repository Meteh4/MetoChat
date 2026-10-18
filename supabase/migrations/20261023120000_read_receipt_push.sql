-- Copyright MetoChat contributors.
-- =============================================================================================
-- Read receipts reach the reader's other devices (ADR 0023).
--
-- A chat read on the phone must not stay in the notification panel of the tablet, and a chat
-- answered from the notification panel must not keep its badge on the other phone. The read
-- cursor (`conversation_participants.last_read_at`, written by `mark_conversation_read`) is the
-- one place that knows a conversation was read, so a trigger on it forwards the event to the
-- `send-push` Edge Function — identifiers only, like every other notification event. The function
-- sends a **silent** push to every phone of that account: Android drops the conversation's
-- notification, iOS drops it and lowers the app badge. Nothing is shown.
--
-- Best effort, like the other notification triggers: `dispatch_notification_push` swallows every
-- error, so a read receipt never fails because a push provider was down. Accounts without a phone
-- registered for push skip the round trip altogether.
-- =============================================================================================

create or replace function public.handle_conversation_read_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    -- Only a cursor that moved is a read; other updates of the row (mute, clear) are not.
    if new.last_read_at is not distinct from old.last_read_at then
        return null;
    end if;

    -- Nothing to dismiss anywhere without a phone registered for push (desktop has no channel).
    if not exists (
        select 1
        from public.device_tokens d
        where d.user_id = new.user_id
          and d.platform in ('android', 'ios')
    ) then
        return null;
    end if;

    perform public.dispatch_notification_push(
        jsonb_build_object(
            'type', 'conversation_read',
            'conversation_id', new.conversation_id,
            'user_id', new.user_id
        )
    );
    return null;
end;
$$;

drop trigger if exists conversation_participants_after_read_notify on public.conversation_participants;
create trigger conversation_participants_after_read_notify
    after update of last_read_at on public.conversation_participants
    for each row execute function public.handle_conversation_read_notification();

revoke execute on function public.handle_conversation_read_notification() from public, anon, authenticated;
