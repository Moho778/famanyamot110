-- Faman Yamat: allow likes/dislikes without signing in.
-- Run once in Supabase SQL Editor. Existing signed-in reactions are preserved.

alter table public.track_reactions
  add column if not exists visitor_id text;

update public.track_reactions
set visitor_id = 'user:' || user_id::text
where visitor_id is null and user_id is not null;

alter table public.track_reactions
  alter column user_id drop not null;

create unique index if not exists track_reactions_track_visitor_unique
  on public.track_reactions (track_id, visitor_id);

grant select on public.track_reactions to anon, authenticated;
grant insert, update, delete on public.track_reactions to anon, authenticated;

drop policy if exists "Reactions readable for approved tracks" on public.track_reactions;
drop policy if exists "Users manage their own reactions" on public.track_reactions;
drop policy if exists "Anyone can read approved track reactions" on public.track_reactions;
drop policy if exists "Visitors can add reactions" on public.track_reactions;
drop policy if exists "Visitors can update their reactions" on public.track_reactions;
drop policy if exists "Visitors can delete their reactions" on public.track_reactions;

create policy "Anyone can read approved track reactions"
on public.track_reactions
for select
to anon, authenticated
using (
  exists (
    select 1 from public.tracks t
    where t.id = track_id and t.status = 'approved'
  )
);

create policy "Visitors can add reactions"
on public.track_reactions
for insert
to anon, authenticated
with check (
  visitor_id is not null
  and length(visitor_id) between 16 and 100
  and exists (
    select 1 from public.tracks t
    where t.id = track_id and t.status = 'approved'
  )
);

create policy "Visitors can update their reactions"
on public.track_reactions
for update
to anon, authenticated
using (
  visitor_id is not null
  and length(visitor_id) between 16 and 100
  and exists (
    select 1 from public.tracks t
    where t.id = track_id and t.status = 'approved'
  )
)
with check (
  visitor_id is not null
  and length(visitor_id) between 16 and 100
  and exists (
    select 1 from public.tracks t
    where t.id = track_id and t.status = 'approved'
  )
);

create policy "Visitors can delete their reactions"
on public.track_reactions
for delete
to anon, authenticated
using (
  visitor_id is not null
  and length(visitor_id) between 16 and 100
  and exists (
    select 1 from public.tracks t
    where t.id = track_id and t.status = 'approved'
  )
);
