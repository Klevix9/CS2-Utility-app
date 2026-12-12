-- CS2 Utility team groups: run once in the Supabase SQL editor, after schema.sql.
-- Safe to run again. Players join a group with a 6-character code; the leader picks
-- an execute and every member's app is told their role live (Realtime on `groups`).
--
-- Also turn on Authentication → Sign In / Providers → "Allow anonymous sign-ins", so
-- friends can join a group without an email code (see docs/ACCOUNTS_SETUP.md).

create table if not exists public.groups (
  id uuid primary key default gen_random_uuid(),
  code text not null unique,
  leader_id uuid not null references auth.users (id) on delete cascade,
  map_id text,
  execute_id text,
  -- role id -> member user id
  assignments jsonb not null default '{}'::jsonb,
  -- bumped by every call, so each call prompts everyone once
  call_seq int not null default 0,
  go_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.group_members (
  group_id uuid not null references public.groups (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  name text not null check (char_length(name) between 1 and 24),
  joined_at timestamptz not null default now(),
  primary key (group_id, user_id)
);
-- Layout calls (role claiming + synced timer). Added after the first release, so add the
-- columns on older setups too.
alter table public.groups add column if not exists plan jsonb;
alter table public.groups add column if not exists phase text;
alter table public.groups add column if not exists claim_until timestamptz;

create index if not exists group_members_user_idx on public.group_members (user_id);

alter table public.groups enable row level security;
alter table public.group_members enable row level security;
-- Newer Supabase projects don't grant API access to new tables; the policies below still limit rows.
-- Read only: every write goes through the functions.
grant select on public.groups, public.group_members to authenticated;

-- Security definer so the policies below don't recurse into group_members' own policy.
create or replace function public.is_group_member(gid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from public.group_members m where m.group_id = gid and m.user_id = (select auth.uid()));
$$;
revoke execute on function public.is_group_member(uuid) from public, anon;
grant execute on function public.is_group_member(uuid) to authenticated;

-- Members can read their group and its members. All writes go through the functions below.
drop policy if exists "Members read their group" on public.groups;
create policy "Members read their group" on public.groups for select to authenticated
  using (public.is_group_member(id));

drop policy if exists "Members read their group's members" on public.group_members;
create policy "Members read their group's members" on public.group_members for select to authenticated
  using (public.is_group_member(group_id));

-- touch_updated_at() comes from schema.sql.
drop trigger if exists groups_touch on public.groups;
create trigger groups_touch before update on public.groups
  for each row execute function public.touch_updated_at();

-- Internal: remove a player from a group, hand leadership to the longest-standing
-- member, delete the group when it's empty, and wake the others' apps.
create or replace function public._leave_group(gid uuid, uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare next_leader uuid;
begin
  delete from public.group_members where group_id = gid and user_id = uid;
  select user_id into next_leader from public.group_members where group_id = gid order by joined_at limit 1;
  if next_leader is null then
    delete from public.groups where id = gid;
  else
    update public.groups
      set leader_id = case when leader_id = uid then next_leader else leader_id end
      where id = gid;
  end if;
end $$;
revoke execute on function public._leave_group(uuid, uuid) from public, anon, authenticated;

-- Creates a group with a fresh code and the caller as leader; leaves any other group.
create or replace function public.create_group(p_name text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
  gid uuid;
  new_code text;
  old record;
begin
  if uid is null then raise exception 'Not signed in'; end if;
  if char_length(trim(coalesce(p_name, ''))) = 0 then raise exception 'Enter a name'; end if;
  -- Housekeeping: groups nobody touched for two days are gone.
  delete from public.groups where updated_at < now() - interval '2 days';
  for old in select group_id from public.group_members where user_id = uid loop
    perform public._leave_group(old.group_id, uid);
  end loop;
  for i in 1..20 loop
    new_code := (select string_agg(substr('ABCDEFGHJKMNPQRSTUVWXYZ23456789', 1 + floor(random() * 31)::int, 1), '')
                 from generate_series(1, 6));
    begin
      insert into public.groups (code, leader_id) values (new_code, uid) returning id into gid;
      exit;
    exception when unique_violation then
      gid := null;
    end;
  end loop;
  if gid is null then raise exception 'Could not make a group code, try again'; end if;
  insert into public.group_members (group_id, user_id, name) values (gid, uid, left(trim(p_name), 24));
  return gid;
end $$;

-- Joins by code (case and spaces ignored); leaves any other group. Rejoining just renames.
create or replace function public.join_group(p_code text, p_name text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
  gid uuid;
  old record;
begin
  if uid is null then raise exception 'Not signed in'; end if;
  if char_length(trim(coalesce(p_name, ''))) = 0 then raise exception 'Enter a name'; end if;
  select id into gid from public.groups
    where code = upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g'))
    for update;
  if gid is null then raise exception 'No group with that code'; end if;
  if exists (select 1 from public.group_members where group_id = gid and user_id = uid) then
    update public.group_members set name = left(trim(p_name), 24) where group_id = gid and user_id = uid;
  else
    if (select count(*) from public.group_members where group_id = gid) >= 5 then
      raise exception 'That group is full (5 players)';
    end if;
    for old in select group_id from public.group_members where user_id = uid loop
      perform public._leave_group(old.group_id, uid);
    end loop;
    insert into public.group_members (group_id, user_id, name) values (gid, uid, left(trim(p_name), 24));
  end if;
  update public.groups set updated_at = now() where id = gid;
  return gid;
end $$;

create or replace function public.leave_group(p_group uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform public._leave_group(p_group, auth.uid());
end $$;

-- Leader only: remove another member.
create or replace function public.kick_member(p_group uuid, p_user uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from public.groups where id = p_group and leader_id = auth.uid()) then
    raise exception 'Only the leader can do that';
  end if;
  if p_user = auth.uid() then raise exception 'Use leave instead'; end if;
  perform public._leave_group(p_group, p_user);
end $$;

-- Leader only: send an execute to the team. p_execute null clears the call.
create or replace function public.call_execute(p_group uuid, p_map text, p_execute text, p_assignments jsonb) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from public.groups where id = p_group and leader_id = auth.uid()) then
    raise exception 'Only the leader can do that';
  end if;
  if jsonb_typeof(coalesce(p_assignments, '{}'::jsonb)) <> 'object' then
    raise exception 'Bad assignments';
  end if;
  update public.groups
    set map_id = p_map, execute_id = p_execute,
        assignments = case when p_execute is null then '{}'::jsonb else coalesce(p_assignments, '{}'::jsonb) end,
        go_at = null, call_seq = call_seq + 1,
        plan = null, phase = null, claim_until = null
    where id = p_group;
end $$;

-- Leader only: start the team timer. GO is 5 seconds from now (server clock); bumping
-- call_seq pops the prompt up again on every phone, with each player's countdown.
create or replace function public.start_timer(p_group uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from public.groups where id = p_group and leader_id = auth.uid() and execute_id is not null) then
    raise exception 'Only the leader can do that';
  end if;
  update public.groups set go_at = now() + interval '5 seconds', call_seq = call_seq + 1 where id = p_group;
end $$;

-- The server's clock, so phones can line their countdowns up with go_at.
create or replace function public.server_time() returns timestamptz
language sql stable set search_path = '' as $$ select now() $$;

revoke execute on function public.start_timer(uuid) from public, anon;
grant execute on function public.start_timer(uuid) to authenticated;
revoke execute on function public.server_time() from public, anon;
grant execute on function public.server_time() to authenticated;

revoke execute on function public.create_group(text) from public, anon;
revoke execute on function public.join_group(text, text) from public, anon;
revoke execute on function public.leave_group(uuid) from public, anon;
revoke execute on function public.kick_member(uuid, uuid) from public, anon;
revoke execute on function public.call_execute(uuid, text, text, jsonb) from public, anon;
grant execute on function public.create_group(text) to authenticated;
grant execute on function public.join_group(text, text) to authenticated;
grant execute on function public.leave_group(uuid) to authenticated;
grant execute on function public.kick_member(uuid, uuid) to authenticated;
grant execute on function public.call_execute(uuid, text, text, jsonb) to authenticated;

-- ---------------------------------------------------------------------------------------
-- Layout calls: the captain sends a layout (p_plan: name, source, roles[{id, name, lineups,
-- offset}], countdown, staggered). Everyone gets 7 seconds to claim a position; then any member's app
-- calls finish_claims, which hands the rest out at random. The captain starts the timer:
-- go_at is when the last util is due; earlier throws count down to go_at + their offset.
-- When it's over, any member's app calls end_layout and the group is back to idle.

-- Captain only: call a layout. Clears earlier claims and opens the claim window.
create or replace function public.call_layout(p_group uuid, p_map text, p_plan jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare n int;
begin
  if not exists (select 1 from public.groups where id = p_group and leader_id = auth.uid()) then
    raise exception 'Only the leader can do that';
  end if;
  if jsonb_typeof(p_plan) <> 'object' or jsonb_typeof(p_plan -> 'roles') <> 'array' then
    raise exception 'Bad layout';
  end if;
  n := jsonb_array_length(p_plan -> 'roles');
  if n < 1 or n > 10 then raise exception 'A layout needs 1 to 10 positions'; end if;
  if octet_length(p_plan::text) > 200000 then raise exception 'Layout too big'; end if;
  update public.groups
    set map_id = p_map, execute_id = p_plan ->> 'source', plan = p_plan,
        assignments = '{}'::jsonb, phase = 'claiming',
        claim_until = now() + interval '7 seconds', go_at = null, call_seq = call_seq + 1
    where id = p_group;
end $$;

-- Member: claim a position while the window is open (first come, first served).
-- A player holds one claimed position; claiming another drops the first. p_role null = unclaim.
create or replace function public.claim_role(p_group uuid, p_role text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
  g public.groups;
  a jsonb;
  k text;
begin
  if not public.is_group_member(p_group) then raise exception 'Not in that group'; end if;
  select * into g from public.groups where id = p_group for update;
  if g.phase is distinct from 'claiming' or now() >= g.claim_until then
    raise exception 'Picking is over';
  end if;
  if p_role is not null and not exists (select 1 from jsonb_array_elements(g.plan -> 'roles') r where r ->> 'id' = p_role) then
    raise exception 'No such position';
  end if;
  a := g.assignments;
  if p_role is not null and a ? p_role and a ->> p_role <> uid::text
     and exists (select 1 from public.group_members m where m.group_id = p_group and m.user_id::text = a ->> p_role) then
    raise exception 'Someone took that one';
  end if;
  for k in select key from jsonb_each_text(a) where value = uid::text loop
    a := a - k;
  end loop;
  if p_role is not null then a := a || jsonb_build_object(p_role, uid::text); end if;
  update public.groups set assignments = a where id = p_group;
end $$;

-- Member: once the window has closed, hand out the free positions. The app sends its pick in
-- p_assignments (core TeamLayouts.distribute: nearby throws go to the same player). It's used
-- only if it covers every position with players still here and keeps every claim; otherwise
-- free positions go at random to players without one, then to those with the fewest.
-- Safe to call twice: the first call wins.
drop function if exists public.finish_claims(uuid);
create or replace function public.finish_claims(p_group uuid, p_assignments jsonb default null) returns void
language plpgsql security definer set search_path = '' as $$
declare
  g public.groups;
  a jsonb := '{}'::jsonb;
  r record;
  pick uuid;
  ok boolean;
begin
  if not public.is_group_member(p_group) then raise exception 'Not in that group'; end if;
  select * into g from public.groups where id = p_group for update;
  if g.phase is distinct from 'claiming' or now() < g.claim_until then return; end if;
  -- Keep claims by players who are still here.
  select coalesce(jsonb_object_agg(e.key, e.value), '{}'::jsonb) into a
    from jsonb_each_text(g.assignments) e
    where exists (select 1 from public.group_members m where m.group_id = p_group and m.user_id::text = e.value);
  ok := p_assignments is not null and jsonb_typeof(p_assignments) = 'object'
    and not exists (select 1 from jsonb_array_elements(g.plan -> 'roles') x
                    where not exists (select 1 from public.group_members m
                                      where m.group_id = p_group and m.user_id::text = p_assignments ->> (x ->> 'id')))
    and not exists (select 1 from jsonb_each_text(a) e where p_assignments ->> e.key is distinct from e.value);
  if ok then
    select jsonb_object_agg(x ->> 'id', p_assignments ->> (x ->> 'id')) into a
      from jsonb_array_elements(g.plan -> 'roles') x;
  else
    for r in select x ->> 'id' as id from jsonb_array_elements(g.plan -> 'roles') x
             where not (a ? (x ->> 'id')) order by random() loop
      select m.user_id into pick from public.group_members m
        where m.group_id = p_group
        order by (select count(*) from jsonb_each_text(a) e where e.value = m.user_id::text), random()
        limit 1;
      exit when pick is null;
      a := a || jsonb_build_object(r.id, pick::text);
    end loop;
  end if;
  update public.groups set assignments = a, phase = 'ready', call_seq = call_seq + 1 where id = p_group;
end $$;

-- Captain only: start the synced timer. go_at = when the last util is due. p_staggered false =
-- one shared timer for everyone (saved in plan.staggered so every app counts the same way).
drop function if exists public.start_layout(uuid);
create or replace function public.start_layout(p_group uuid, p_staggered boolean default true) returns void
language plpgsql security definer set search_path = '' as $$
declare
  g public.groups;
  secs int;
begin
  select * into g from public.groups where id = p_group and leader_id = auth.uid() for update;
  if g.id is null then raise exception 'Only the leader can do that'; end if;
  if g.phase is distinct from 'ready' then raise exception 'Positions are not set yet'; end if;
  secs := least(greatest(coalesce((g.plan ->> 'countdown')::int, 10), 3), 60);
  update public.groups
    set phase = 'running', go_at = now() + make_interval(secs => secs), call_seq = call_seq + 1,
        plan = jsonb_set(plan, '{staggered}', to_jsonb(coalesce(p_staggered, true)))
    where id = p_group;
end $$;

-- Member: the layout is over (a moment after the last util); back to idle, still a team.
create or replace function public.end_layout(p_group uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_group_member(p_group) then raise exception 'Not in that group'; end if;
  update public.groups
    set plan = null, phase = null, claim_until = null, go_at = null, execute_id = null, assignments = '{}'::jsonb
    where id = p_group and phase = 'running' and go_at + interval '2 seconds' <= now();
end $$;

revoke execute on function public.call_layout(uuid, text, jsonb) from public, anon;
revoke execute on function public.claim_role(uuid, text) from public, anon;
revoke execute on function public.finish_claims(uuid, jsonb) from public, anon;
revoke execute on function public.start_layout(uuid, boolean) from public, anon;
revoke execute on function public.end_layout(uuid) from public, anon;
grant execute on function public.call_layout(uuid, text, jsonb) to authenticated;
grant execute on function public.claim_role(uuid, text) to authenticated;
grant execute on function public.finish_claims(uuid, jsonb) to authenticated;
grant execute on function public.start_layout(uuid, boolean) to authenticated;
grant execute on function public.end_layout(uuid) to authenticated;

-- Live updates: apps subscribe to their group's row; any change makes them re-read it.
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime')
     and not exists (select 1 from pg_publication_tables
                     where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'groups') then
    alter publication supabase_realtime add table public.groups;
  end if;
end $$;
