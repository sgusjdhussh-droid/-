-- Removing a friend for good.
--
-- The friendship of two people is a row in wesal_friend_requests with
-- the status 'accepted'. Until now there was no way to take that row
-- away: the friend stayed a friend for ever, and the only way out was
-- to block — which is not the same thing (a block says "you may not
-- talk to me", a removal says "we are not friends any more").
--
-- This function takes the friendship away for good:
--   * the accepted row becomes 'removed' — wesal_list_friends does not
--     answer with that person any more;
--   * a pending request between the two is dropped as well, so the
--     person cannot come back with the same old request;
--   * the removal is remembered in wesal_removed_friends, so the app
--     on every device of that person keeps the person out of the
--     friends list and out of the suggestions.
--
-- The person is NOT blocked: a removal is not a ban. The user can
-- still start a new conversation with them by their number.

-- The status of a friendship now has a fourth value: 'removed'. The
-- old check only knew 'pending', 'accepted' and 'declined', so the
-- removal would have been refused by the database itself.
alter table public.wesal_friend_requests
    drop constraint if exists wesal_friend_requests_status_check;
alter table public.wesal_friend_requests
    add constraint wesal_friend_requests_status_check
    check (status in ('pending', 'accepted', 'declined', 'removed'));

create table if not exists public.wesal_removed_friends (
    phone_hash       text not null,
    removed_hash     text not null,
    removed_at       timestamptz not null default now(),
    primary key (phone_hash, removed_hash)
);

create index if not exists wesal_removed_friends_removed_idx
    on public.wesal_removed_friends (removed_hash);

alter table public.wesal_removed_friends enable row level security;

-- The function is called with the anon key and checks the account
-- itself, so the table stays closed for everybody else.
create or replace function public.wesal_remove_friend(
    p_phone_hash        text,
    p_auth_token_hash   text,
    p_target_phone_hash text
)
    returns jsonb
    language plpgsql
    security definer
    set search_path to 'public', 'pg_temp'
as $$
declare
    v_n int := 0;
begin
    if not exists (
        select 1 from public.wesal_users
        where phone_hash = p_phone_hash
          and auth_token_hash = p_auth_token_hash
    ) then
        return jsonb_build_object('ok', false, 'error', 'unauthorized');
    end if;

    if p_target_phone_hash is null
       or p_target_phone_hash = ''
       or p_target_phone_hash = p_phone_hash then
        return jsonb_build_object('ok', false, 'error', 'self_phone');
    end if;

    -- The friendship goes away.
    update public.wesal_friend_requests
       set status = 'removed',
           responded_at = now()
     where status = 'accepted'
       and ((from_hash = p_phone_hash and to_hash = p_target_phone_hash)
         or (from_hash = p_target_phone_hash and to_hash = p_phone_hash));
    get diagnostics v_n = row_count;

    -- A pending request between the two is dropped too, so the person
    -- does not come back with the same old request.
    update public.wesal_friend_requests
       set status = 'removed',
           responded_at = now()
     where status = 'pending'
       and ((from_hash = p_phone_hash and to_hash = p_target_phone_hash)
         or (from_hash = p_target_phone_hash and to_hash = p_phone_hash));

    -- And the removal is remembered, so every device keeps the person
    -- out of the friends list.
    insert into public.wesal_removed_friends (phone_hash, removed_hash)
    values (p_phone_hash, p_target_phone_hash)
    on conflict do nothing;

    return jsonb_build_object('ok', true, 'removed', v_n);
end;
$$;

-- The list of the people that were removed: the app asks for it so
-- the removed friend does not show up again, even after a sync.
create or replace function public.wesal_list_removed_friends(
    p_phone_hash      text,
    p_auth_token_hash text
)
    returns jsonb
    language plpgsql
    security definer
    set search_path to 'public', 'pg_temp'
as $$
begin
    if not exists (
        select 1 from public.wesal_users
        where phone_hash = p_phone_hash
          and auth_token_hash = p_auth_token_hash
    ) then
        return jsonb_build_object('ok', false, 'error', 'unauthorized');
    end if;

    return jsonb_build_object(
        'ok', true,
        'removed', coalesce((
            select jsonb_agg(r.removed_hash)
            from public.wesal_removed_friends r
            where r.phone_hash = p_phone_hash
        ), '[]'::jsonb)
    );
end;
$$;
