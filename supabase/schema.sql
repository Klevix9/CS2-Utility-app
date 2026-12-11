-- CS2 Utility accounts: run once in the Supabase SQL editor (Dashboard → SQL → New query).
-- Guests never touch this; it only stores data for signed-in players.

-- One row per player per map: their own lineups and starred lineup ids.
create table if not exists public.map_data (
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  map_id text not null,
  lineups jsonb not null default '[]'::jsonb,
  favourites text not null default '',
  updated_at timestamptz not null default now(),
  primary key (user_id, map_id)
);

alter table public.map_data enable row level security;
-- Newer Supabase projects don't grant API access to new tables; the policy below still limits rows.
grant select, insert, update, delete on public.map_data to authenticated;

drop policy if exists "Players manage their own map data" on public.map_data;
create policy "Players manage their own map data" on public.map_data
  for all to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);

-- The server sets the time, so devices with a wrong clock can't win every sync.
create or replace function public.touch_updated_at() returns trigger
language plpgsql set search_path = '' as $$
begin
  new.updated_at := now();
  return new;
end $$;

drop trigger if exists map_data_touch on public.map_data;
create trigger map_data_touch before insert or update on public.map_data
  for each row execute function public.touch_updated_at();

-- Aim screenshots, stored as screenshots/<user id>/<file>.
insert into storage.buckets (id, name, public)
values ('screenshots', 'screenshots', false)
on conflict (id) do nothing;

drop policy if exists "Players read own screenshots" on storage.objects;
create policy "Players read own screenshots" on storage.objects for select to authenticated
  using (bucket_id = 'screenshots' and (storage.foldername(name))[1] = (select auth.uid())::text);

drop policy if exists "Players add own screenshots" on storage.objects;
create policy "Players add own screenshots" on storage.objects for insert to authenticated
  with check (bucket_id = 'screenshots' and (storage.foldername(name))[1] = (select auth.uid())::text);

drop policy if exists "Players replace own screenshots" on storage.objects;
create policy "Players replace own screenshots" on storage.objects for update to authenticated
  using (bucket_id = 'screenshots' and (storage.foldername(name))[1] = (select auth.uid())::text);

drop policy if exists "Players delete own screenshots" on storage.objects;
create policy "Players delete own screenshots" on storage.objects for delete to authenticated
  using (bucket_id = 'screenshots' and (storage.foldername(name))[1] = (select auth.uid())::text);

-- In-app account deletion (required by both app stores). The app deletes the
-- player's screenshots through the Storage API first; this removes the account,
-- and map_data goes with it (on delete cascade).
create or replace function public.delete_account() returns void
language sql security definer set search_path = '' as $$
  delete from auth.users where id = auth.uid();
$$;

revoke execute on function public.delete_account() from public, anon;
grant execute on function public.delete_account() to authenticated;
