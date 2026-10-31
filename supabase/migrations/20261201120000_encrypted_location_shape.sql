-- Make a location's coordinates part of its sealed payload, not public message columns.
--
-- `messages_body_by_kind` already permits a sealed location without `body`, and both encrypted
-- send RPCs store only ciphertext. The old `messages_location_by_kind` nonetheless required public
-- latitude/longitude for *every* live location, making encrypted locations impossible to send
-- without leaking coordinates. Preserve the original plaintext and tombstone rules; for every
-- sealed row, regardless of chat type or rollout flag, require all location columns to be NULL.
--
-- The drop/add is ONE atomic ALTER TABLE statement. Validation fails and keeps the old constraint
-- if any existing sealed row has public coordinates. Do not delete or rewrite those rows here:
-- inspect them on staging, obtain separate approval for test-data cleanup, and retry afterward.
-- Read-only preflight: select count(*) from public.messages where is_encrypted
--                      and (latitude is not null or longitude is not null or location_label is not null);
-- This is a schema-compatibility fix for the current sealed envelope, not a protocol selection,
-- a release-mode requirement to encrypt every message, or permission to disable verification.

alter table public.messages
    drop constraint messages_location_by_kind,
    add constraint messages_location_by_kind check (
        (latitude is null) = (longitude is null)
        and (kind = 'location' and deleted_at is null and not is_encrypted) = (latitude is not null)
        and (latitude is null or latitude between -90 and 90)
        and (longitude is null or longitude between -180 and 180)
        and (location_label is null or (latitude is not null and char_length(location_label) between 1 and 200))
    );

comment on constraint messages_location_by_kind on public.messages is
    'Plaintext locations require coordinates; encrypted rows and tombstones keep location columns NULL.';

notify pgrst, 'reload schema';
