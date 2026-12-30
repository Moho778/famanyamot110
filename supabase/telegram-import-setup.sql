-- Idempotency log for Telegram channel imports
create table if not exists public.telegram_imports (
  id bigint generated always as identity primary key,
  chat_id text not null,
  message_id bigint not null,
  track_id uuid references public.tracks(id) on delete set null,
  created_at timestamptz not null default now(),
  unique (chat_id, message_id)
);
alter table public.telegram_imports enable row level security;
revoke all on public.telegram_imports from anon, authenticated;
