-- Hamama core schema (mirror of the migration applied to Supabase
-- project rwxfdtlsllzdgxrujcsb as `hamama_core_schema`).
--
-- Design notes
--  * Everything lives in the `hamama` schema, which is revoked from `anon` and
--    `authenticated`. Only the Node backend (service_role) may touch it.
--  * RLS is enabled AND forced as defence in depth.
--  * `users.device_hash` is sha256(pepper + client secret). No phone, no email,
--    no OAuth subject is ever stored, so an account cannot be traced to a person
--    from this database alone.
--  * Messages reference the author by uuid so moderation can act on an account
--    without ever knowing who it is.

create schema if not exists hamama;

create table if not exists hamama.users (
  id uuid primary key default gen_random_uuid(),
  device_hash text not null unique,
  pseudonym text not null,
  avatar_seed integer not null default (floor(random()*1000))::int,
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  trust_score integer not null default 0,
  muted_until timestamptz,
  banned_at timestamptz,
  banned_reason text
);

create table if not exists hamama.rooms (
  id uuid primary key default gen_random_uuid(),
  slug text not null unique,
  title_ar text not null,
  intro_ar text not null,
  is_default boolean not null default false,
  created_at timestamptz not null default now()
);

create table if not exists hamama.messages (
  id bigint generated always as identity primary key,
  room_id uuid not null references hamama.rooms(id) on delete cascade,
  author_id uuid references hamama.users(id) on delete set null,
  kind text not null default 'text' check (kind in ('text','image','voice','system')),
  body text,
  media_url text,
  reply_to bigint references hamama.messages(id) on delete set null,
  client_id uuid,
  moderation text not null default 'visible' check (moderation in ('visible','hidden','removed')),
  created_at timestamptz not null default now(),
  edited_at timestamptz,
  deleted_at timestamptz,
  constraint body_or_media check (body is not null or media_url is not null),
  constraint body_len check (body is null or char_length(body) <= 2000)
);

-- Makes a retried send idempotent instead of duplicating the message.
create unique index if not exists messages_client_id_uniq
  on hamama.messages(author_id, client_id) where client_id is not null;

-- Feed pagination is always "newest in this room".
create index if not exists messages_room_feed
  on hamama.messages(room_id, created_at desc, id desc);

create table if not exists hamama.reactions (
  message_id bigint not null references hamama.messages(id) on delete cascade,
  user_id uuid not null references hamama.users(id) on delete cascade,
  emoji text not null check (char_length(emoji) <= 8),
  created_at timestamptz not null default now(),
  primary key (message_id, user_id, emoji)
);

create table if not exists hamama.reports (
  id bigint generated always as identity primary key,
  message_id bigint not null references hamama.messages(id) on delete cascade,
  reporter_id uuid references hamama.users(id) on delete set null,
  reason text not null check (reason in ('harassment','self_harm','spam','hate','sexual','violence','other')),
  note text,
  status text not null default 'open' check (status in ('open','reviewing','actioned','dismissed')),
  created_at timestamptz not null default now(),
  resolved_at timestamptz
);

create unique index if not exists reports_one_per_user
  on hamama.reports(message_id, reporter_id);
create index if not exists reports_open
  on hamama.reports(status, created_at desc);

-- Durable rate-limit ledger. The in-process limiter absorbs floods; this is the
-- authority that survives a restart or a second process.
create table if not exists hamama.rate_events (
  id bigint generated always as identity primary key,
  user_id uuid not null references hamama.users(id) on delete cascade,
  action text not null,
  created_at timestamptz not null default now()
);
create index if not exists rate_events_user
  on hamama.rate_events(user_id, action, created_at desc);

create table if not exists hamama.crisis_resources (
  id serial primary key,
  country_code text not null,
  label_ar text not null,
  contact text not null,
  url text
);

-- Seed: the one public room plus starting crisis lines.
insert into hamama.rooms (slug, title_ar, intro_ar, is_default) values
 ('general', 'الغرفة العامة',
  'كلنا هنا مجهولين. احكي اللي مضايقك، واسمع حد تاني. ممنوع أي بيانات شخصية.',
  true)
on conflict (slug) do nothing;

insert into hamama.crisis_resources (country_code, label_ar, contact, url) values
 ('EG', 'خط نجدة الصحة النفسية (مصر)', '08008880700', null),
 ('SA', 'الاستشارات النفسية (السعودية)', '937', null)
on conflict do nothing;

-- ── Lockdown ────────────────────────────────────────────────────────────────
revoke all on schema hamama from anon, authenticated;
revoke all on all tables in schema hamama from anon, authenticated;
revoke all on all sequences in schema hamama from anon, authenticated;
alter default privileges in schema hamama revoke all on tables from anon, authenticated;
alter default privileges in schema hamama revoke all on sequences from anon, authenticated;

alter table hamama.users enable row level security;
alter table hamama.rooms enable row level security;
alter table hamama.messages enable row level security;
alter table hamama.reactions enable row level security;
alter table hamama.reports enable row level security;
alter table hamama.rate_events enable row level security;
alter table hamama.crisis_resources enable row level security;

alter table hamama.users force row level security;
alter table hamama.messages force row level security;
alter table hamama.reports force row level security;
