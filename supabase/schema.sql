-- CS2 Utility accounts: run once in the Supabase SQL editor (Dashboard → SQL → New query).
-- Guests never touch this; it only stores data for signed-in players.

-- One row per player per map: their own lineups, starred lineup ids, and per-item sync state.
create table if not exists public.map_data (
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  map_id text not null,
  lineups jsonb not null default '[]'::jsonb,
  favourites text not null default '',
  sync_state jsonb not null default '{}'::jsonb,
  version bigint not null default 0,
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

-- The server sets the time and monotonic version, so devices with a wrong clock can't win every sync.
create or replace function public.touch_updated_at() returns trigger
language plpgsql set search_path = '' as $$
begin
  new.updated_at := now();
  if tg_op = 'INSERT' then
    new.version := greatest(coalesce(new.version, 1), 1);
  elsif coalesce(new.version, 0) <= coalesce(old.version, 0) then
    new.version := coalesce(old.version, 0) + 1;
  end if;
  return new;
end $$;

drop trigger if exists map_data_touch on public.map_data;
create trigger map_data_touch before insert or update on public.map_data
  for each row execute function public.touch_updated_at();

-- Optimistic-concurrency (CAS) map save used by conflict-safe clients.
create or replace function public.sync_save_map(
  p_map_id text,
  p_expected_version bigint,
  p_lineups jsonb,
  p_favourites text,
  p_sync_state jsonb
) returns table (
  applied boolean,
  map_id text,
  lineups jsonb,
  favourites text,
  sync_state jsonb,
  version bigint,
  updated_at timestamptz
)
language plpgsql
security invoker
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_row public.map_data%rowtype;
begin
  if v_uid is null then
    raise exception 'Not authenticated';
  end if;

  select * into v_row
  from public.map_data m
  where m.user_id = v_uid and m.map_id = p_map_id
  for update;

  if not found then
    if p_expected_version = 0 then
      begin
        insert into public.map_data (user_id, map_id, lineups, favourites, sync_state, version)
        values (v_uid, p_map_id, coalesce(p_lineups, '[]'::jsonb), coalesce(p_favourites, ''), coalesce(p_sync_state, '{}'::jsonb), 1)
        returning * into v_row;

        return query select true, v_row.map_id, v_row.lineups, v_row.favourites, v_row.sync_state, v_row.version, v_row.updated_at;
        return;
      exception when unique_violation then
        select * into v_row
        from public.map_data m
        where m.user_id = v_uid and m.map_id = p_map_id
        for update;
      end;
    else
      return query select false, p_map_id, '[]'::jsonb, ''::text, '{}'::jsonb, 0::bigint, null::timestamptz;
      return;
    end if;
  end if;

  if v_row.version <> p_expected_version then
    return query select false, v_row.map_id, v_row.lineups, v_row.favourites, v_row.sync_state, v_row.version, v_row.updated_at;
    return;
  end if;

  update public.map_data m
  set lineups = coalesce(p_lineups, '[]'::jsonb),
      favourites = coalesce(p_favourites, ''),
      sync_state = coalesce(p_sync_state, '{}'::jsonb),
      version = v_row.version + 1
  where m.user_id = v_uid and m.map_id = p_map_id
  returning * into v_row;

  return query select true, v_row.map_id, v_row.lineups, v_row.favourites, v_row.sync_state, v_row.version, v_row.updated_at;
end $$;

revoke execute on function public.sync_save_map(text, bigint, jsonb, text, jsonb) from public, anon;
grant execute on function public.sync_save_map(text, bigint, jsonb, text, jsonb) to authenticated;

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
