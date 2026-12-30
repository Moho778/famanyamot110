-- Faman Yamat: database foundation
-- Run this file once in Supabase SQL Editor.
-- After the admin account registers, promote that account using the SQL note at the end.

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  username text unique not null,
  role text not null default 'user' check (role in ('user','admin')),
  created_at timestamptz not null default now()
);

create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  requested_username text;
begin
  requested_username := coalesce(
    nullif(trim(new.raw_user_meta_data ->> 'username'), ''),
    split_part(new.email, '@', 1)
  );
  insert into public.profiles (id, username)
  values (new.id, left(requested_username, 32))
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute procedure public.handle_new_user();

create table if not exists public.tracks (
  id uuid primary key default gen_random_uuid(),
  title text not null,
  storage_path text not null,
  submitted_by uuid references public.profiles(id) on delete set null,
  status text not null default 'pending' check (status in ('pending','approved','rejected')),
  views_count bigint not null default 0 check (views_count >= 0),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references public.profiles(id) on delete set null
);

create index if not exists tracks_status_created_idx
  on public.tracks(status, created_at desc);
create index if not exists tracks_submitter_idx
  on public.tracks(submitted_by, created_at desc);

create table if not exists public.comments (
  id uuid primary key default gen_random_uuid(),
  track_id uuid not null references public.tracks(id) on delete cascade,
  user_id uuid references public.profiles(id) on delete set null,
  body text not null check (char_length(body) between 1 and 1000),
  created_at timestamptz not null default now()
);
create index if not exists comments_track_created_idx
  on public.comments(track_id, created_at desc);

create table if not exists public.track_reactions (
  track_id uuid not null references public.tracks(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  reaction text not null check (reaction in ('like','dislike')),
  created_at timestamptz not null default now(),
  primary key (track_id, user_id)
);

alter table public.profiles enable row level security;
alter table public.tracks enable row level security;
alter table public.comments enable row level security;
alter table public.track_reactions enable row level security;

drop policy if exists "Profiles are readable by signed-in users" on public.profiles;
create policy "Profiles are readable by signed-in users"
  on public.profiles for select to authenticated using (true);

drop policy if exists "Users can update their own profile" on public.profiles;
create policy "Users can update their own profile"
  on public.profiles for update to authenticated
  using (auth.uid() = id) with check (auth.uid() = id and role = 'user');

drop policy if exists "Approved tracks are public" on public.tracks;
create policy "Approved tracks are public"
  on public.tracks for select to anon, authenticated using (status = 'approved');

drop policy if exists "Users can submit pending tracks" on public.tracks;
create policy "Users can submit pending tracks"
  on public.tracks for insert to authenticated
  with check (submitted_by = auth.uid() and status = 'pending');

drop policy if exists "Users can read their own submissions" on public.tracks;
create policy "Users can read their own submissions"
  on public.tracks for select to authenticated using (submitted_by = auth.uid());

drop policy if exists "Admins can read all tracks" on public.tracks;
create policy "Admins can read all tracks"
  on public.tracks for select to authenticated
  using (exists (select 1 from public.profiles p where p.id = auth.uid() and p.role = 'admin'));

drop policy if exists "Comments on approved tracks are public" on public.comments;
create policy "Comments on approved tracks are public"
  on public.comments for select to anon, authenticated
  using (exists (select 1 from public.tracks t where t.id = track_id and t.status = 'approved'));

drop policy if exists "Signed-in users can comment on approved tracks" on public.comments;
create policy "Signed-in users can comment on approved tracks"
  on public.comments for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (select 1 from public.tracks t where t.id = track_id and t.status = 'approved')
  );

drop policy if exists "Users can delete their own comments" on public.comments;
create policy "Users can delete their own comments"
  on public.comments for delete to authenticated using (user_id = auth.uid());

drop policy if exists "Reactions are readable for approved tracks" on public.track_reactions;
create policy "Reactions are readable for approved tracks"
  on public.track_reactions for select to anon, authenticated
  using (exists (select 1 from public.tracks t where t.id = track_id and t.status = 'approved'));

drop policy if exists "Users can add or change their own reaction" on public.track_reactions;
create policy "Users can add or change their own reaction"
  on public.track_reactions for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (select 1 from public.tracks t where t.id = track_id and t.status = 'approved')
  );

drop policy if exists "Users can update their own reaction" on public.track_reactions;
create policy "Users can update their own reaction"
  on public.track_reactions for update to authenticated
  using (user_id = auth.uid())
  with check (
    user_id = auth.uid()
    and exists (select 1 from public.tracks t where t.id = track_id and t.status = 'approved')
  );

drop policy if exists "Users can remove their own reaction" on public.track_reactions;
create policy "Users can remove their own reaction"
  on public.track_reactions for delete to authenticated using (user_id = auth.uid());

-- Public storage remains the destination for approved audio only.
-- Pending submissions are stored in this private bucket.
insert into storage.buckets (id, name, public)
values ('submissions', 'submissions', false)
on conflict (id) do update set public = false;

drop policy if exists "Users upload their own submission files" on storage.objects;
create policy "Users upload their own submission files"
  on storage.objects for insert to authenticated
  with check (
    bucket_id = 'submissions'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

drop policy if exists "Users read their own submission files" on storage.objects;
create policy "Users read their own submission files"
  on storage.objects for select to authenticated
  using (
    bucket_id = 'submissions'
    and (
      (storage.foldername(name))[1] = auth.uid()::text
      or exists (select 1 from public.profiles p where p.id = auth.uid() and p.role = 'admin')
    )
  );

drop policy if exists "Users delete their own pending files" on storage.objects;
create policy "Users delete their own pending files"
  on storage.objects for delete to authenticated
  using (
    bucket_id = 'submissions'
    and (storage.foldername(name))[1] = auth.uid()::text
  );

-- Count a play/view for an approved track. Repeated calls are intentionally
-- counted; the frontend should call this once when playback starts.
create or replace function public.record_track_view(track_uuid uuid)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
  updated_count bigint;
begin
  update public.tracks
     set views_count = views_count + 1
   where id = track_uuid and status = 'approved'
   returning views_count into updated_count;
  return coalesce(updated_count, 0);
end;
$$;

revoke all on function public.record_track_view(uuid) from public;
grant execute on function public.record_track_view(uuid) to anon, authenticated;

-- Admin promotion (run only after the intended admin has registered):
-- update public.profiles set role = 'admin' where username = 'moho';
