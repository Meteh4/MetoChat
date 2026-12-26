-- P03-049 (residual): a group member should not receive a Welcome addressed to someone else.
--
-- `get_mls_group_commit_events` returned `e.welcome` to every participant of the conversation. The payload is
-- OpenMLS-encrypted to the recipient's KeyPackage, so this is not a plaintext leak — but it is every member
-- downloading every other member's invitation ciphertext, plus the recipient device list, on every catch-up
-- page. The client never asked for it: `MlsDeviceLifecycleCoordinator.joinAcceptedEventInternal` decodes
-- `event.welcome` only inside `if (localEpoch == null)`, i.e. only for the installation that has no group yet and
-- is joining from a Welcome. Every existing member transfers bytes it cannot read and cannot use.
--
-- So the column is now redacted to NULL unless the caller is the event's sender, or the event names no
-- recipients at all, or one of the caller's own devices is in `recipient_device_ids`:
--
--   * the empty-recipient shape stays visible to everyone, because that is exactly what the client assumes
--     (`targetedToThisDevice = recipientDeviceIds.isEmpty() || contains(deviceId)`) — redacting it would break
--     joining for a shape the row legitimately means "for the group";
--   * visibility is decided per *device*, not per account: a Welcome in `recipient_device_ids` is decryptable by
--     whoever holds that device's key, so a caller whose device appears in another account's row still sees it.
--     Measured on this project: the `&&` (array overlap) form and the `EXISTS (… d.user_id = me and
--     d.device_id = any(e.recipient_device_ids))` form agree on all 20 cells of a 4-event × 5-caller truth table,
--     including the caller with no device rows at all and a recipient id that matches no device; `&&` is what
--     ships because it reads the caller's device array once instead of running a subquery per row.
--   * the `mls_devices` read is scoped by `d.user_id = me` in the query itself. It has to be: this function is
--     `security definer`, so it bypasses the table's own RLS, and the owner role can see every device row. The
--     filter is the security boundary here, not the policy.
--
-- The byte budget moves with the redaction, and that is not a micro-optimisation. `running_bytes` used to sum
-- `char_length(commit) + char_length(welcome)` for every row; once a Welcome can be redacted, charging the page
-- for bytes the caller will never receive lets *other* members' oversized invitations crowd out the one page
-- element that this device actually needs — an invitee whose Welcome never arrives, with an empty page that
-- looks like "caught up". The sum now counts the redacted length (`else 0`).
--
-- A rewrite that edits the inner select list can leave the outer projection naming a column that no longer
-- exists, and plpgsql does NOT resolve that at `create or replace` time — the function is created and every call
-- fails. Caught by running the body on a scratch clone, not by reading it: see the `42703` note in P03-096's
-- roadmap entry. R7 of tools/verify-mls-group-commit-paging.py is that class as a rule.
--
-- Same signature as the current definition, so this is a `create or replace` and NOT a drop-and-recreate: P03-095
-- measured that changing the argument list is what creates the ambiguous-overload failure (`42725`), and here the
-- argument list is unchanged.

create or replace function public.get_mls_group_commit_events(
    p_conversation_id uuid,
    p_after_epoch bigint default 0,
    p_limit integer default 32
) returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit text,
    commit_hash text,
    welcome text,
    sender_user_id uuid,
    sender_device_id text,
    recipient_device_ids text[],
    accepted_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    my_devices text[];
    max_page constant integer := 64;
    max_response_bytes constant bigint := 8388608;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;

    if p_limit is null or p_limit < 1 or p_limit > max_page then
        raise exception 'group_commit_page_invalid' using errcode = 'EE029';
    end if;

    if not exists (
        select 1 from public.conversation_participants cp
        join public.conversations c on c.id = cp.conversation_id
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
          and c.kind = 'group'
          and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- Own devices, read once. `coalesce` matters: a member whose devices are all gone has an empty array, and
    -- NULL && text[] is NULL, which would silently turn the third disjunct unknown for every row.
    select coalesce(array_agg(d.device_id), '{}')
      into my_devices
      from public.mls_devices d
     where d.user_id = me;

    return query
    select o.id, o.group_id, o.epoch, o.commit, o.commit_hash,
           case when o.welcome_for_me then o.welcome end,
           o.sender_user_id, o.sender_device_id, o.recipient_device_ids, o.accepted_at
      from (
        select e.id, e.group_id, e.epoch, e.commit, e.commit_hash, e.welcome,
               e.sender_user_id, e.sender_device_id, e.recipient_device_ids, e.accepted_at,
               (e.sender_user_id = me
                or cardinality(e.recipient_device_ids) = 0
                or e.recipient_device_ids && my_devices) as welcome_for_me,
               row_number() over (order by e.epoch asc) as page_row,
               sum(char_length(e.commit)
                   + (case when (e.sender_user_id = me
                                 or cardinality(e.recipient_device_ids) = 0
                                 or e.recipient_device_ids && my_devices)
                           then char_length(e.welcome) else 0 end))
                   over (order by e.epoch asc rows between unbounded preceding and current row) as running_bytes
          from public.mls_group_commit_events e
         where e.conversation_id = p_conversation_id
           and e.epoch > greatest(coalesce(p_after_epoch, 0), 0)
      ) o
     where o.page_row <= p_limit
       and (o.running_bytes <= max_response_bytes or o.page_row = 1)
     order by o.epoch asc;
end;
$$;

comment on function public.get_mls_group_commit_events(uuid, bigint, integer) is
    'Bounded page of MLS group Commit events above p_after_epoch for one caller (P03-049/P03-096). At most '
    'max_page rows and roughly max_response_bytes of payload per call, oldest epoch first; a lone oversized '
    'first row is returned anyway so the caller''s cursor can advance. An empty result means caught up; a '
    'non-empty result means ask again. `welcome` is NULL unless the caller sent the event, the event names no '
    'recipients, or one of the caller''s own devices is a named recipient (P03-096); the byte budget counts only '
    'what the caller receives. p_limit outside 1..max_page raises EE029.';

notify pgrst, 'reload schema';
