-- Copyright MetoChat contributors.
-- Profile editing (ADR 0017): a first name, a last name and a bio on `profiles`, and a public
-- `avatars` bucket for the profile photos the app uploads.
--
-- `display_name` stays what every RPC and every client reads; once a user has entered a first
-- name the trigger below keeps it equal to "first name last name", so older clients and the
-- server's own functions need no change. Accounts from before this migration keep their
-- sign-up display name until the user edits their profile.

alter table public.profiles
    add column first_name text,
    add column last_name text,
    add column bio text;

comment on column public.profiles.first_name is 'Given name the user entered; null until they edited their profile.';
comment on column public.profiles.last_name is 'Family name the user entered; optional.';
comment on column public.profiles.bio is 'A short text the user wrote about themselves (at most 140 characters).';

alter table public.profiles
    add constraint profiles_first_name_check
        check (first_name is null or char_length(first_name) between 2 and 32),
    add constraint profiles_last_name_check
        check (last_name is null or char_length(last_name) between 1 and 32),
    add constraint profiles_bio_check
        check (bio is null or char_length(bio) between 1 and 140);

-- The display name is now "first name last name": up to 32 + 1 + 32 characters.
alter table public.profiles drop constraint if exists profiles_display_name_check;
alter table public.profiles
    add constraint profiles_display_name_check
        check (display_name is null or char_length(display_name) between 2 and 65);

-- Keep display_name in line with the names the user entered. Only once a first name exists:
-- a profile from sign-up keeps its display name (and the sign-up trigger stays as it is).
create function public.sync_profile_display_name()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
    if new.first_name is not null then
        new.display_name = trim(new.first_name || ' ' || coalesce(new.last_name, ''));
    end if;
    return new;
end;
$$;

create trigger profiles_sync_display_name
    before insert or update of first_name, last_name, display_name on public.profiles
    for each row execute function public.sync_profile_display_name();

-- Profile photos: public (the app shows them everywhere a user appears, and OAuth avatars are
-- public URLs already), 2 MiB per file, images only. The app re-encodes a photo as JPEG
-- (maximum 512 px) before uploading, uploads to a fresh path per change and deletes the previous
-- object afterwards, so URLs can be cached forever.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'avatars',
    'avatars',
    true,
    2097152,
    array['image/jpeg', 'image/png', 'image/webp']
)
on conflict (id) do update
set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

-- Paths are `<user_id>/<photo_id>.jpg`: users write only inside their own first-level folder.
-- Reading needs no policy: the bucket is public.
create policy "Users can upload their own avatar"
    on storage.objects for insert
    to authenticated
    with check (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );

create policy "Users can replace their own avatar"
    on storage.objects for update
    to authenticated
    using (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    )
    with check (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );

create policy "Users can delete their own avatar"
    on storage.objects for delete
    to authenticated
    using (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = (select auth.uid())::text
    );
