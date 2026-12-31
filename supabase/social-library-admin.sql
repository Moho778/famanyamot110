-- Faman Yamat: social library and admin user list
-- Run once in Supabase SQL Editor. Safe to re-run.

alter table public.profiles add column if not exists email text;
drop policy if exists "Profiles are readable by signed-in users" on public.profiles;
drop policy if exists "Users can read their own profile" on public.profiles;
create policy "Users can read their own profile"
  on public.profiles for select to authenticated
  using (id = auth.uid());
create unique index if not exists profiles_username_ci_unique
  on public.profiles (lower(username));

create table if not exists public.track_reactions (
  track_id uuid not null references public.tracks(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  reaction text not null check (reaction in ('like','dislike')),
  created_at timestamptz not null default now(),
  primary key (track_id, user_id)
);
alter table public.track_reactions enable row level security;
grant select on public.track_reactions to anon, authenticated;
grant insert, update, delete on public.track_reactions to authenticated;

drop policy if exists "Reactions readable for approved tracks" on public.track_reactions;
create policy "Reactions readable for approved tracks"
  on public.track_reactions for select to anon, authenticated
  using (exists (
    select 1 from public.tracks t
    where t.id = track_id and t.status = 'approved'
  ));

drop policy if exists "Users manage their own reactions" on public.track_reactions;
create policy "Users manage their own reactions"
  on public.track_reactions for all to authenticated
  using (user_id = auth.uid() and exists (
    select 1 from public.tracks t where t.id = track_id and t.status = 'approved'
  ))
  with check (user_id = auth.uid() and exists (
    select 1 from public.tracks t where t.id = track_id and t.status = 'approved'
  ));

create or replace function public.admin_list_users()
returns table (
  id uuid,
  username text,
  email text,
  role text,
  created_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  ) then
    raise exception 'admin access required' using errcode = '42501';
  end if;

  return query
    select p.id, p.username, p.email, p.role, p.created_at
    from public.profiles p
    order by p.created_at desc;
end;
$$;

revoke all on function public.admin_list_users() from public;
grant execute on function public.admin_list_users() to authenticated;

-- Keep profile email in sync for newly registered users.
create or replace function public.handle_new_user_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  requested_username text;
begin
  requested_username := coalesce(
    nullif(left(trim(new.raw_user_meta_data ->> 'username'), 32), ''),
    split_part(coalesce(new.email, 'user'), '@', 1)
  );

  insert into public.profiles (id, email, username)
  values (new.id, new.email, requested_username)
  on conflict (id) do update
    set email = excluded.email;

  return new;
end;
$$;

drop trigger if exists on_auth_user_profile_created on auth.users;
create trigger on_auth_user_profile_created
after insert on auth.users
for each row execute procedure public.handle_new_user_profile();

update public.profiles p
set email = u.email
from auth.users u
where u.id = p.id and p.email is distinct from u.email;
