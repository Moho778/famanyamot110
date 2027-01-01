-- Split the public playlist by Telegram source channel.
-- Run once in Supabase SQL Editor before deploying the updated telegram-channel function.
alter table public.tracks
  add column if not exists channel_key text not null default 'famanyamot110';

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conname = 'tracks_channel_key_check'
      and conrelid = 'public.tracks'::regclass
  ) then
    alter table public.tracks
      add constraint tracks_channel_key_check
      check (channel_key in ('famanyamot110', 'famanyamot128'));
  end if;
end $$;

create index if not exists tracks_channel_status_created_idx
  on public.tracks(channel_key, status, created_at desc);

-- Existing approved tracks and uploads made through the old workflow remain
-- in the first channel because the new column defaults to famanyamot110.
