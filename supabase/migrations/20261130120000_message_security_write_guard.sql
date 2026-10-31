-- Pre-release E2EE downgrade hardening (ADR 0058).
--
-- The group rollout guard on `messages` checks INSERT only. A legacy plaintext row created before
-- a group was enabled could still be edited later by an old client, putting *new* plaintext in an
-- encrypted group. Also, a future SECURITY DEFINER writer could turn an already sealed row back
-- into plaintext through UPDATE. A row could also be moved from a direct chat into an encrypted
-- group, bypassing the INSERT guard. This trigger refuses all three without changing existing rows.
--
-- Metadata-only updates (reactions/read sync) remain possible. Delete-for-everyone remains a
-- content-clearing tombstone, including for an encrypted row. Server-authored `system` membership
-- events remain exempt, but an ordinary user row cannot be relabelled as `system` to bypass the
-- guard. Disabled pre-release groups and legacy direct chats retain their current behavior.
--
-- The pre-existing INSERT guard read the flag without locking the conversation. In parallel with
-- enablement it could see the old flag and commit a plaintext insert *after* the flag turned on.
-- A modified writer could also put a plaintext location or link preview beside a signed ciphertext
-- because the previous group guard checked only the signature, epoch and `is_encrypted` flag.
-- Reject these mixed-content group INSERTs, without changing or deleting existing rows.
-- Serialize INSERT with the rollout switch, too. The AFTER INSERT signal updates the conversation
-- row, so use FOR NO KEY UPDATE rather than a shared row lock that would deadlock two insertions
-- trying to upgrade it. Group ciphertext sends already lock this row FOR UPDATE in their RPC.
--
-- This is NOT the first-release universal ciphertext-only rule: it does not prevent old clients
-- from uploading a plaintext Storage object or inserting plaintext in a disabled group/direct chat.
-- The protocol, universal INSERT/UPDATE rules, and release data audit remain separate gates.

create or replace function public.enforce_group_message_encryption()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    select c.kind, c.group_e2ee_enabled into conversation_kind, encryption_enabled
    from public.conversations c where c.id = new.conversation_id for no key update;
    if conversation_kind = 'group' and encryption_enabled and new.kind <> 'system' and (
        not new.is_encrypted or new.signature is null or new.group_epoch is null
        or new.body is not null
        or new.latitude is not null or new.longitude is not null or new.location_label is not null
        or new.link_preview is not null
    ) then
        raise exception 'group_encryption_required' using errcode = 'EG013';
    end if;
    if new.group_epoch is not null and conversation_kind is distinct from 'group' then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    return new;
end;
$$;

revoke execute on function public.enforce_group_message_encryption() from public, anon, authenticated;

create function public.enforce_message_security_on_update()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    -- No UPDATE may move a plaintext direct/disabled-group row into an enabled group, relabel
    -- a user row as a system event, or cosmetically change its confidentiality classification.
    -- Existing plaintext cannot become private retroactively; existing ciphertext cannot be
    -- downgraded. Every legitimate RPC edits content in place or deletes it without changing
    -- the sender, conversation, client id, message kind, or encryption marker.
    if new.conversation_id is distinct from old.conversation_id
        or new.sender_id is distinct from old.sender_id
        or new.client_id is distinct from old.client_id
        or new.kind is distinct from old.kind
        or new.is_encrypted is distinct from old.is_encrypted
        or (old.deleted_at is not null and new.deleted_at is null)
    then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;

    -- Once ciphertext has been stored, never introduce unsealed content or remove a group seal,
    -- even if a group rollout flag is later disabled. Approved edits replace ciphertext only.
    if old.is_encrypted then
        if (old.group_epoch is not null and (new.group_epoch is null or new.signature is null))
            or (old.group_epoch is null and (new.group_epoch is not null or new.signature is not null))
            or (new.deleted_at is null and (
                (new.body is distinct from old.body and new.body is not null)
                or (new.latitude is distinct from old.latitude and new.latitude is not null)
                or (new.longitude is distinct from old.longitude and new.longitude is not null)
                or (new.location_label is distinct from old.location_label and new.location_label is not null)
                or (new.reply_to_id is distinct from old.reply_to_id and new.reply_to_id is not null)
                or (new.link_preview is distinct from old.link_preview and new.link_preview is not null)
            ))
        then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        -- A deletion must erase content, not merely set the tombstone marker. The existing CHECK
        -- constraint enforces this too, but the guard keeps the rule explicit across RPC changes.
        if new.deleted_at is not null and (
            new.body is not null or new.ciphertext is not null or new.nonce is not null
            or new.sender_key_id is not null or new.latitude is not null or new.longitude is not null
            or new.location_label is not null or new.link_preview is not null
        ) then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        -- Before rollout, an encrypted group row could exist without group authentication.
        -- Do not let a new edit of that old unsigned ciphertext bypass the enabled-group rule.
        -- Metadata refresh and deletion of such a row do not introduce new content.
        if old.group_epoch is null and new.deleted_at is null and (
            new.ciphertext is distinct from old.ciphertext
            or new.nonce is distinct from old.nonce
            or new.sender_key_id is distinct from old.sender_key_id
        ) then
            select c.kind into conversation_kind
            from public.conversations c where c.id = old.conversation_id;
            if conversation_kind = 'group' then
                select c.group_e2ee_enabled into encryption_enabled
                from public.conversations c where c.id = old.conversation_id for share nowait;
                if encryption_enabled then
                    raise exception 'group_encryption_required' using errcode = 'EG013';
                end if;
            end if;
        end if;
        return new;
    end if;

    -- Erasure needs no group flag: deletion cannot introduce content and must remain possible
    -- even during a send. The same content-clearing rule applies to every plaintext tombstone.
    if new.deleted_at is not null then
        if new.body is not null or new.ciphertext is not null or new.nonce is not null
            or new.sender_key_id is not null or new.latitude is not null or new.longitude is not null
            or new.location_label is not null or new.link_preview is not null
            or new.reply_to_id is not null
        then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        return new;
    end if;
    if old.kind = 'system' then
        return new;
    end if;

    -- Metadata refresh and content erasure add no plaintext. Avoid a conversation lock for
    -- those UPDATEs: a send may hold that row while waiting on a reply FK to this message,
    -- which an edit RPC already locked with FOR UPDATE. A second lock here could deadlock.
    if not (
        (new.body is distinct from old.body and new.body is not null)
        or (new.latitude is distinct from old.latitude and new.latitude is not null)
        or (new.longitude is distinct from old.longitude and new.longitude is not null)
        or (new.location_label is distinct from old.location_label and new.location_label is not null)
        or (new.reply_to_id is distinct from old.reply_to_id and new.reply_to_id is not null)
        or (new.link_preview is distinct from old.link_preview and new.link_preview is not null)
        or (new.link_preview_suppressed is distinct from old.link_preview_suppressed
            and not new.link_preview_suppressed)
    ) then
        return new;
    end if;

    -- Only a new/changed plaintext value in a group needs the rollout decision. A fast failure
    -- on lock contention is fail-closed and breaks the opposite lock order (message first in
    -- edit_message, conversation first in send_message's INSERT guard). The caller can retry.
    select c.kind into conversation_kind
    from public.conversations c where c.id = old.conversation_id;
    if conversation_kind is distinct from 'group' then
        return new;
    end if;
    select c.group_e2ee_enabled into encryption_enabled
    from public.conversations c where c.id = old.conversation_id for share nowait;
    if encryption_enabled then
        raise exception 'group_encryption_required' using errcode = 'EG013';
    end if;
    return new;
end;
$$;

revoke execute on function public.enforce_message_security_on_update() from public, anon, authenticated;

create trigger messages_security_update_guard
before update on public.messages
for each row execute function public.enforce_message_security_on_update();

comment on function public.enforce_message_security_on_update() is
    'Prevents ciphertext downgrades and new plaintext edits in enabled groups while allowing erasure and metadata updates.';
comment on function public.enforce_group_message_encryption() is
    'Locks group inserts against rollout and refuses mixed plaintext, except system events.';

notify pgrst, 'reload schema';
