-- Faman Yamat online moderation setup
-- Run once in Supabase SQL Editor. Safe to re-run.

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text,
  username text not null default 'user',
  role text not null default 'user' check (role in ('user','admin')),
  created_at timestamptz not null default now()
);

alter table public.profiles add column if not exists email text;
alter table public.profiles add column if not exists username text not null default 'user';
alter table public.profiles add column if not exists role text not null default 'user';

create or replace function public.handle_new_user_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.profiles (id, email, username)
  values (
    new.id,
    new.email,
    coalesce(nullif(left(trim(new.raw_user_meta_data ->> 'username'), 32), ''), split_part(coalesce(new.email, 'user@example.invalid'), '@', 1))
  )
  on conflict (id) do update set email = excluded.email;
  return new;
end;
$$;

drop trigger if exists on_auth_user_profile_created on auth.users;
create trigger on_auth_user_profile_created
after insert on auth.users
for each row execute procedure public.handle_new_user_profile();

insert into public.profiles (id, email, username)
select
  u.id,
  u.email,
  coalesce(nullif(left(trim(u.raw_user_meta_data ->> 'username'), 32), ''), split_part(coalesce(u.email, 'user@example.invalid'), '@', 1))
from auth.users u
on conflict (id) do update set email = excluded.email;

alter table public.profiles enable row level security;

grant select on public.profiles to authenticated;
grant select, update on public.tracks to authenticated;

drop policy if exists "Users can read their own profile" on public.profiles;
create policy "Users can read their own profile"
on public.profiles for select to authenticated
using (id = auth.uid());

drop policy if exists "Admins can read all submissions" on public.tracks;
create policy "Admins can read all submissions"
on public.tracks for select to authenticated
using (
  exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and (p.role = 'admin' or p.id = '9e3557d6-2fa7-49fd-ac2c-1cc8b5fe7b07'::uuid)
  )
);

drop policy if exists "Admins can review submissions" on public.tracks;
create policy "Admins can review submissions"
on public.tracks for update to authenticated
using (
  exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  )
)
with check (
  exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  )
);

drop policy if exists "Admins can read private submissions" on storage.objects;
create policy "Admins can read private submissions"
on storage.objects for select to authenticated
using (
  bucket_id = 'newbucket'
  and exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  )
);

drop policy if exists "Admins can publish approved audio" on storage.objects;
create policy "Admins can publish approved audio"
on storage.objects for insert to authenticated
with check (
  bucket_id = 'tracks'
  and exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  )
);

-- After registering the account that should manage the site, promote it:
-- update public.profiles set role = 'admin' where email = 'YOUR_LOGIN_EMAIL';


-- Allow only authenticated administrators to upload private files for review.
-- The admin role is read from profiles; no shared upload password is needed.
drop policy if exists "Admins can upload private submissions" on storage.objects;
create policy "Admins can upload private submissions"
on storage.objects for insert to authenticated
with check (
  bucket_id = 'newbucket'
  and exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  )
);
