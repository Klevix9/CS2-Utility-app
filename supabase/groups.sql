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
        go_at = null, call_seq = call_seq + 1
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

-- Live updates: apps subscribe to their group's row; any change makes them re-read it.
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime')
     and not exists (select 1 from pg_publication_tables
                     where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'groups') then
    alter publication supabase_realtime add table public.groups;
  end if;
end $$;
