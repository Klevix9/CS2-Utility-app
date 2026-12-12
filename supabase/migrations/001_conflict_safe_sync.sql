-- Migration 001: Upgrade existing Supabase map_data table for conflict-safe per-lineup sync.
-- Run manually in Supabase Dashboard -> SQL Editor before releasing updated clients.
-- Safe to run multiple times and backward-compatible with older clients.

alter table public.map_data
  add column if not exists sync_state jsonb not null default '{}'::jsonb;

alter table public.map_data
  add column if not exists version bigint not null default 0;

update public.map_data
set version = 1
where version = 0;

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
