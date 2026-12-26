-- Copyright MetoChat contributors.
-- Group photo paths and membership events need a dedicated system message kind.
-- Keep this migration isolated so PostgreSQL commits the enum value before functions reference it.

alter type public.message_kind add value if not exists 'system';

alter table public.conversations
    add column if not exists group_photo_path text;
