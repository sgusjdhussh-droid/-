-- The preferences of the account.
--
-- The profile (the name, the "about", the picture) was already on the
-- server; the SETTINGS were not. That meant a new phone started with
-- the defaults: the fast delivery was gone, the dark mode was gone,
-- the colours of the status bubbles were gone.
--
-- This table keeps the preferences of the account, so they follow the
-- account and not the phone. The PIN of the app lock and the key of
-- the chat lock are NOT here: they never leave the device.
--
-- The table is closed for everybody (row level security on, no policy
-- for the anon role): the functions below check the account itself.

create table if not exists public.wesal_account_settings (
    phone_hash   text primary key,
    settings     jsonb not null default '{}'::jsonb,
    updated_at   timestamptz not null default now()
);

alter table public.wesal_account_settings enable row level security;

-- Saves the preferences of the account.
create or replace function public.wesal_set_account_settings(
    p_phone_hash      text,
    p_auth_token_hash text,
    p_settings        jsonb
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

    insert into public.wesal_account_settings (phone_hash, settings, updated_at)
    values (p_phone_hash, coalesce(p_settings, '{}'::jsonb), now())
    on conflict (phone_hash)
    do update set settings = excluded.settings,
                  updated_at = now();

    return jsonb_build_object('ok', true);
end;
$$;

-- Reads the preferences of the account.
create or replace function public.wesal_get_account_settings(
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
        'settings', coalesce((
            select s.settings
            from public.wesal_account_settings s
            where s.phone_hash = p_phone_hash
        ), '{}'::jsonb)
    );
end;
$$;
