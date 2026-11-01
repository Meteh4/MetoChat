-- Server-side DSAR export of opaque MLS wires, never plaintext or device private keys.
-- The service-role worker can request ONLY a currently participating account's post-join and
-- post-clear feed. Do not reuse the legacy messages table: MLS messages live in a separate
-- append-only transport and are not visible through get_starred_messages or legacy export RPCs.
-- A service-role token alone is powerful; the worker must first authenticate the export job and
-- pass its user_id, never a user_id supplied by the request body. This function also enforces
-- current membership and both order-based boundaries inside EACH page query so a stale worker
-- snapshot cannot export wires sent after a member leaves or before their latest join.
-- The server cannot decrypt these wires or recover the owner's native SQLCipher/OS keys.

create function public.export_mls_application_messages(
    p_user_id uuid,
    p_conversation_id uuid,
    p_after_delivery_order bigint default null,
    p_limit integer default 200
)
returns setof public.mls_application_messages
language plpgsql stable security definer set search_path = '' as $$
begin
    if p_user_id is null or p_conversation_id is null or
        (p_after_delivery_order is not null and p_after_delivery_order < 1) or
        p_limit is null or p_limit not between 1 and 200
    then
        raise exception 'invalid_mls_export_cursor' using errcode = 'ML028';
    end if;
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = p_user_id
    ) then
        raise exception 'mls_export_membership_required' using errcode = 'ML006';
    end if;
    return query
    select m.* from public.mls_application_messages m
    join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        and cp.user_id = p_user_id
    where m.conversation_id = p_conversation_id and
        m.delivery_order > greatest(
            cp.mls_join_delivery_order, cp.mls_clear_delivery_order,
            coalesce(p_after_delivery_order, 0)
        )
    order by m.delivery_order asc
    limit p_limit;
end;
$$;
revoke execute on function public.export_mls_application_messages(uuid, uuid, bigint, integer)
    from public, anon, authenticated;
grant execute on function public.export_mls_application_messages(uuid, uuid, bigint, integer)
    to service_role;

comment on function public.export_mls_application_messages(uuid, uuid, bigint, integer) is
    'Service-role DSAR worker only: current member, post-join/clear ordered opaque MLS wires. Never returns MLS private keys or decrypted content.';
notify pgrst, 'reload schema';
