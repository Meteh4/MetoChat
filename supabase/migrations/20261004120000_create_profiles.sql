-- Copyright MetoChat contributors.
-- Public user profiles, one row per auth user.
-- Created automatically on sign-up (email or OAuth) by the trigger below.

create table public.profiles (
    id uuid primary key references auth.users (id) on delete cascade,
    display_name text check (display_name is null or char_length(display_name) between 2 and 32),
    avatar_url text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

comment on table public.profiles is 'Public profile data of each MetoChat user.';

alter table public.profiles enable row level security;

-- Signed-in users can see profiles (needed to show chat participants).
create policy "Profiles are readable by signed-in users"
    on public.profiles for select
    to authenticated
    using (true);

-- Users can only update their own profile.
create policy "Users can update their own profile"
    on public.profiles for update
    to authenticated
    using ((select auth.uid()) = id)
    with check ((select auth.uid()) = id);

-- Keep updated_at current.
create function public.set_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

create trigger profiles_set_updated_at
    before update on public.profiles
    for each row execute function public.set_updated_at();

-- Create the profile row when a user signs up.
-- Email sign-up stores `display_name` in user metadata; Google/Apple provide `full_name` or `name`.
create function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    raw_name text := nullif(trim(coalesce(
        new.raw_user_meta_data ->> 'display_name',
        new.raw_user_meta_data ->> 'full_name',
        new.raw_user_meta_data ->> 'name'
    )), '');
begin
    insert into public.profiles (id, display_name, avatar_url)
    values (
        new.id,
        case when char_length(raw_name) between 2 and 32 then raw_name else null end,
        new.raw_user_meta_data ->> 'avatar_url'
    );
    return new;
end;
$$;

create trigger on_auth_user_created
    after insert on auth.users
    for each row execute function public.handle_new_user();
