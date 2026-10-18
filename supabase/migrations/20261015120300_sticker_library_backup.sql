-- Copyright MetoChat contributors.
-- Private per-account sticker-library backups. The local Room library remains the offline source
-- of truth; these tables and Storage objects are only a recoverable cloud copy.

create table public.sticker_packs (
    id uuid primary key,
    user_id uuid not null references auth.users (id) on delete cascade,
    name text not null check (char_length(name) between 1 and 40),
    created_at_millis bigint not null check (created_at_millis >= 0),
    updated_at_millis bigint not null check (updated_at_millis >= 0),
    is_deleted boolean not null default false,
    constraint sticker_packs_id_user_key unique (id, user_id)
);

create index sticker_packs_user_id_id_idx on public.sticker_packs (user_id, id);

alter table public.sticker_packs enable row level security;

revoke all on public.sticker_packs from public, anon;
grant select, insert, update on public.sticker_packs to authenticated;

create policy "Users can read their own sticker packs"
    on public.sticker_packs for select
    to authenticated
    using (user_id = (select auth.uid()));

create policy "Users can create their own sticker packs"
    on public.sticker_packs for insert
    to authenticated
    with check (user_id = (select auth.uid()));

create policy "Users can update their own sticker packs"
    on public.sticker_packs for update
    to authenticated
    using (user_id = (select auth.uid()))
    with check (user_id = (select auth.uid()));

create table public.sticker_pack_items (
    id uuid primary key,
    user_id uuid not null references auth.users (id) on delete cascade,
    pack_id uuid not null,
    name text not null check (char_length(name) between 1 and 96),
    storage_path text not null,
    mime_type text not null check (mime_type in ('image/png', 'image/webp')),
    size_bytes bigint not null check (size_bytes between 1 and 5242880),
    position integer not null check (position >= 0),
    updated_at_millis bigint not null check (updated_at_millis >= 0),
    is_deleted boolean not null default false,
    constraint sticker_pack_items_pack_owner_fkey
        foreign key (pack_id, user_id)
        references public.sticker_packs (id, user_id)
        on delete cascade,
    constraint sticker_pack_items_storage_path_check check (
        storage_path = user_id::text || '/' || pack_id::text || '/' || id::text ||
            (case mime_type when 'image/png' then '.png' when 'image/webp' then '.webp' end)
    )
);

create index sticker_pack_items_user_id_id_idx on public.sticker_pack_items (user_id, id);
create index sticker_pack_items_pack_position_idx on public.sticker_pack_items (pack_id, position, id);

alter table public.sticker_pack_items enable row level security;

revoke all on public.sticker_pack_items from public, anon;
grant select, insert, update on public.sticker_pack_items to authenticated;

create policy "Users can read their own sticker backups"
    on public.sticker_pack_items for select
    to authenticated
    using (user_id = (select auth.uid()));

create policy "Users can create their own sticker backups"
    on public.sticker_pack_items for insert
    to authenticated
    with check (user_id = (select auth.uid()));

create policy "Users can update their own sticker backups"
    on public.sticker_pack_items for update
    to authenticated
    using (user_id = (select auth.uid()))
    with check (user_id = (select auth.uid()));

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'sticker-library',
    'sticker-library',
    false,
    5242880,
    array['image/png', 'image/webp']
)
on conflict (id) do update
set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

create policy "Users can read their own sticker files"
    on storage.objects for select
    to authenticated
    using (
        bucket_id = 'sticker-library'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );

create policy "Users can upload their own sticker files"
    on storage.objects for insert
    to authenticated
    with check (
        bucket_id = 'sticker-library'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );

create policy "Users can replace their own sticker files"
    on storage.objects for update
    to authenticated
    using (
        bucket_id = 'sticker-library'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    )
    with check (
        bucket_id = 'sticker-library'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );

create policy "Users can delete their own sticker files"
    on storage.objects for delete
    to authenticated
    using (
        bucket_id = 'sticker-library'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );
