-- A first-public-release client must not create new legacy direct or group conversations.
-- create_direct_conversation and create_group_conversation respectively establish a chat
-- without MLS and store the requested group title in plaintext. Even if a later client sends
-- ciphertext, this would permanently mix protocols and violate MLS-from-birth. Preserve the
-- existing functions for administrative compatibility and historical data, but remove ALL
-- unauthenticated/authenticated PostgREST execute privileges. Do not revoke deletion/erasure.
--
-- Only create_mls_direct_conversation and create_mls_group_conversation can create a new
-- user chat. They still cannot activate messaging without a native, verified Welcome group;
-- the latter does not accept a plaintext group title. No client should display these
-- functions as a complete group-creation feature until encrypted metadata is implemented.
revoke execute on function public.create_direct_conversation(uuid)
    from public, anon, authenticated;
revoke execute on function public.create_group_conversation(text, uuid[])
    from public, anon, authenticated;

-- Old group-management functions change the server roster without an authenticated MLS Commit,
-- or accept plaintext title/photo metadata. There are no production legacy groups to support;
-- leave the definitions for historical/admin compatibility but stop old clients invoking them.
-- Erasure/deletion operations outside this set (e.g. delete messages and remove a group photo)
-- remain available. A dedicated MLS leave/Commit flow must be built before group management
-- is re-enabled; do not grant these functions back as a shortcut.
revoke execute on function public.rename_group_conversation(uuid, text)
    from public, anon, authenticated;
revoke execute on function public.set_group_photo(uuid, text)
    from public, anon, authenticated;
revoke execute on function public.add_group_members(uuid, uuid[])
    from public, anon, authenticated;
revoke execute on function public.remove_group_member(uuid, uuid)
    from public, anon, authenticated;
revoke execute on function public.set_group_member_role(uuid, uuid, text)
    from public, anon, authenticated;
revoke execute on function public.leave_group_conversation(uuid)
    from public, anon, authenticated;
notify pgrst, 'reload schema';
