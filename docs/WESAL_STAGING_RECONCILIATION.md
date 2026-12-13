# Wesal staging readiness — migration and environment reconciliation

**Checkpoint:** `8414d36` (`arena/73910536-repo`)
**Result:** Staging is **not ready**. No Supabase project was created, renamed, migrated, or written to during this reconciliation. Production was queried read-only for metadata only. No user data was copied.

## 1. Inventory of repository migrations

There are 14 SQL files (3,502 lines total):

| File | Reviewed contents / noteworthy effects |
|---|---|
| `20261205_instant_delivery_realtime.sql` | Alters member token state; replaces ping/token functions; drops/recreates a message trigger; grants access to Realtime schema/messages. |
| `20261208_instant_typing_realtime.sql` | Creates typing-counter table with RLS; updates memberships and counter rows; exposes a definer RPC. |
| `20261209_event_driven_delivery.sql` | Push-device/settings tables, seed insert, trigger/RPCs, message sync; updates push state; drops old function overloads and `wesal_users.notify_token`. |
| `20261210051908_lock_down_rate_limits.sql` | Enables RLS and revokes table privileges. |
| `20261210052217_require_auth_for_message_send.sql` | Replaces message-send overload, revokes legacy execution, grants authenticated-token overload to API roles. |
| `20261210_account_signals.sql` | Creates account-signal table/index and replaces delivery/push/send/sync logic; updates rows and drops old functions/column. |
| `20261211_friend_removal.sql` | Drops/re-adds a status constraint; creates removed-friend table/index and RPCs. |
| `20261211_statuses_friends_only.sql` | Replaces friends/status RPCs; deletes expired statuses/keys; adjusts grants. |
| `20261212_account_settings.sql` | Creates account-settings table and set/get RPCs. |
| `20261212_status_auto_expiry.sql` | Replaces status RPCs, deletes expired status/key rows, installs scheduled cleanup and service-role grants. |
| `20261213_presence_and_block_direction.sql` | Replaces send/sync/DM/list RPCs and presence/block-direction checks; creates/updates DM/member state. |
| `20261214_message_views_and_self_guards.sql` | Creates view/event tables and index; replaces view/react/status-event RPCs; includes cleanup deletes. |
| `20261215090000_secure_file_chunk_access.sql` | Creates owner table, backfills owners from existing chunks, revokes direct grants, adds authenticated chunk RPC and delete path. |
| `20261215090001_store_avatar_source_url.sql` | Adds avatar URL column; drops/replaces avatar function overloads; sets grants. |

These files are not a clean bootstrap set: they assume foundational Wesal tables/types/functions already exist. Several contain `DROP`, `DELETE`, data `UPDATE`/backfill, trigger replacement, or privilege changes. They must not be replayed as a guessed sequence against production or an empty database.

## 2. Production migration manifest (read-only)

Supabase reports **63** rows in `supabase_migrations.schema_migrations`. The complete `(version, name)` inventory returned by the connected Supabase API is below. It is a manifest only; Supabase does not return the original SQL text in this result.

| Version | Migration name | Same-named SQL in this checkout? |
|---|---|---|
| 20261128223811 | `blade_duel_guest_matchmaking_20261128` | No |
| 20261128223959 | `blade_duel_combat_poll_20261128` | No |
| 20261128225326 | `blade_duel_named_rooms_20261128` | No |
| 20261205161936 | `wa_chat_schema` | No |
| 20261205162933 | `wa_send_only_while_friends` | No |
| 20261205163106 | `create_hams_chat_tables` | No |
| 20261205230904 | `create_wesal_two_party_chat` | No |
| 20261205234344 | `add_wesal_auto_pairing` | No |
| 20261206001904 | `add_wesal_phone_friends` | No |
| 20261206011310 | `fix_register_phone_display_format` | No |
| 20261206014540 | `add_wesal_group_chats` | No |
| 20261206015618 | `fix_group_room_max_members` | No |
| 20261206015714 | `fix_group_members_role_unique` | No |
| 20261206015746 | `allow_sticker_messages` | No |
| 20261206023258 | `add_privacy_controls` | No |
| 20261206031255 | `add_wesal_statuses` | No |
| 20261206032228 | `add_wesal_edit_message` | No |
| 20261206115531 | `add_discover_friends_status_social` | No |
| 20261206122205 | `add_public_avatars` | No |
| 20261206122209 | `avatars_in_lists` | No |
| 20261206122217 | `avatars_in_directory_and_dms` | No |
| 20261206122223 | `avatar_ver_in_my_dms` | No |
| 20261206134207 | `group_avatars_and_status_likers` | No |
| 20261206143359 | `recording_presence` | No |
| 20261206150608 | `group_admin_tools` | No |
| 20261206150636 | `group_admin_tools_fix` | No |
| 20261206150649 | `admins_only_send_gate` | No |
| 20261206150706 | `admins_only_send_gate_fix` | No |
| 20261206155154 | `private_accounts_gate` | No |
| 20261206161114 | `group_admin_powers` | No |
| 20261206172501 | `hide_ci_test_accounts` | No |
| 20261206181831 | `server_scheduled_and_away` | No |
| 20261206181906 | `fix_away_once_condition` | No |
| 20261206193029 | `honor_hide_last_seen_everywhere` | No |
| 20261206193112 | `mask_presence_in_check_unread` | No |
| 20261206200037 | `check_unread_partner_last_read` | No |
| 20261206223808 | `wesal_file_messages_storage` | No |
| 20261206224428 | `wesal_file_delete_policy` | No |
| 20261206234244 | `allow_file_message_type` | No |
| 20261207002705 | `wesal_file_chunks` | No |
| 20261207105208 | `ghost_mode_and_location_msgtype` | No |
| 20261207105219 | `ghost_mode_lookup_contacts` | No |
| 20261207105636 | `allow_location_msg_type_rpc` | No |
| 20261207122000 | `group_pulse_aggregate` | No |
| 20261207123604 | `group_pulse_mutual_contacts` | No |
| 20261207133736 | `turn_rate_limit` | No |
| 20261207134859 | `call_ping_msg_type_and_cleanup` | No |
| 20261207151437 | `call_signal_msg_type` | No |
| 20261207162857 | `music_msg_type_allowlist` | No |
| 20261208120609 | `instant_typing_realtime` | Yes; file version prefix differs |
| 20261208121034 | `instant_typing_realtime_iso_timestamps` | No |
| 20261208230016 | `statuses_friends_only` | Yes; file version prefix differs |
| 20261208230021 | `post_status_friends_only` | No; likely related to combined local status file, not byte-mapped |
| 20261208230025 | `list_statuses_friends_only` | No; likely related to combined local status file, not byte-mapped |
| 20261208232027 | `status_auto_expiry` | Yes; file version prefix differs |
| 20261209113307 | `message_views_and_self_guards` | Yes; file version prefix differs |
| 20261209113617 | `message_view_many` | No; local file may consolidate changes, exact mapping unknown |
| 20261209114303 | `message_view_room_scope` | No; local file may consolidate changes, exact mapping unknown |
| 20261210051908 | `lock_down_rate_limits` | Yes |
| 20261210052217 | `require_auth_for_message_send` | Yes |
| 20261210122132 | `secure_file_chunk_access` | Yes; repository file is versioned `20261215090000` |
| 20261210123051 | `hamama_core_schema` | No |
| 20261210125332 | `store_avatar_source_url` | Yes; repository file is versioned `20261215090001` |

**Missing-source assessment:** By migration name, 55 of 63 history entries have no same-named SQL file in this checkout. Some may have been consolidated into later local files or represented by `hamama_core_schema`; that cannot be assumed without source SQL. The foundational migrations that create the baseline Wesal tables are not present in the repository. Current staging bootstrap therefore cannot be reproduced faithfully from this checkout.

## 3. Git history and backup search

- `git log --all -- supabase` shows only the same 14 migration paths and edits; available branches are `main` and `arena/73910536-repo`, with no tags or backup branch containing the missing source.
- Repository/workspace scan found no SQL dump, `.dump`, compressed SQL backup, or Supabase CLI backup; matches were only Android backup-policy files.
- `git fsck --no-reflogs --unreachable` found an unreachable prior code commit and SQL blobs. The SQL blobs are older revisions of `20261210_account_signals.sql` and `20261214_message_views_and_self_guards.sql`; byte comparisons show they differ from current versions, but they are not the missing bootstrap migrations. No original SQL for the other missing history entries was recovered.
- The Supabase migration table stores only version and name here. It does not contain the executed source text, so it cannot serve as an original-SQL backup.

## 4. Read-only comparison with live production schema

Read-only metadata queries against production found:

- 25 `wesal_*` base tables, all with RLS enabled.
- 3 explicit `pg_policies` entries, all for `wesal_file_chunks` (`SELECT`, `INSERT`, `DELETE`); direct-table policies do not describe all RPC-mediated access.
- 46 indexes across `wesal_*` tables.
- Key RPCs exist with SECURITY DEFINER: registration, DM opening, sync/unread, file chunks, and avatar get/set. Both current 8-argument and legacy 6-argument send-message overloads exist; `anon`/`authenticated` cannot execute the legacy overload, while the authenticated-token overload is executable.
- File-chunk RPC and avatar RPC signatures match current app calls, but this does not establish the original migration SQL or equality of all function bodies, policies, triggers, storage policies, and grants.

A full schema/RPC/policy/index/grant export-and-diff against all 63 migration sources is **not possible yet**, because the original SQL sources for most entries are absent. No production DDL, migration, or write was executed for this reconciliation.

## 5. Staging project decision

- The earlier `wesal-controlled-functional-test` branch response claimed `with_data=false`, but the branch cannot be resolved by the available project/database endpoints; it is not a usable isolated staging backend.
- The separate project `hamama` was inspected read-only: zero public base tables, zero Auth users, zero migrations, and Realtime reported `db_connected=false`. It was not renamed or modified because it may belong to another purpose and is not a ready Wesal backend.
- No new project named **Wesal Staging** was created. Creating an empty project before recovering/reviewing the missing foundational SQL would not meet the requested schema-matching criterion, and the available provisioning flow also requires an initial database password input. No password was requested or placed in this report.

## 6. Additional source search (2026-12-05 follow-up)

The earlier Git/PR/artifact search was incomplete. This follow-up expanded it, without changing local migration files or contacting production for writes:

- Fetched remote tags (`git fetch --tags origin`): 148 tags are now locally visible, including many `wesal-v*` releases. Scanning reachable tag objects found migration SQL beyond the 14 files in this checkout, notably `20261211_friend_removal.sql`, `20261213_presence_and_block_direction.sql`, `20261214_message_views_and_self_guards.sql`, `20261212_account_settings.sql`, and two later `20261215...` files. These are useful recovery candidates, but tags point at later commits and do not by themselves prove the files correspond to the live 63-row history or are safe to apply.
- The GitHub branches endpoint previously showed additional remote refs. Recursive-tree checks found one unrelated `server/db/migrations/0001_core.sql` on one ref: its contents declare a `hamama` schema and identify a different Supabase project, so it is not a Wesal bootstrap source. Another ref contains eight later Wesal migration files, none a foundational bootstrap; the rest of the tested refs did not expose matching migration/dump paths.
- PR #2 was closed, not merged. Its files API includes 12 migration paths (the 12 files introduced at that stage, not all 63 history entries); local tag/object history provides further migration candidates. PR file-list evidence is not proof of review/production execution or original-source identity. The GitHub PR file response also lists the SQL blob SHAs, allowing an auditable content comparison; no automated byte/semantic comparison to all 63 live entries has yet been completed.
- Enumerating all Actions artifact names found APK release artifacts and unrelated build artifacts; none named for SQL, migration, database, backup, dump, or Supabase. This is only a name-based negative result—artifact payloads were not downloaded, so embedded SQL cannot be ruled out.
- Supabase SQL snippets contain an old `Lamma Chat` schema script for `profiles/chat_rooms/messages`, not the Wesal schema. It is not a valid bootstrap candidate.
- GitHub releases yielded no assets with SQL/database/backup/migration-like names. No project backup or database dump was recovered.

**Revised assessment:** some previously unavailable migration sources can be recovered from tags/PR history, so the earlier blanket “not in Git” conclusion must not be repeated. However, exact mapping of all 63 executed migrations remains unproven, the foundational source is still not recovered, and no complete live-schema/content comparison has been performed. Do not mark any of these candidates “restored” solely because a similarly named file exists; verify exact SQL/blob provenance and content first.

## 7. Readiness decision and next prerequisites

Staging is **not ready**. The blocker is missing canonical migration source, not a known migration failure. Do not apply the 14 local files as a bootstrap, do not reconstruct migrations from live definitions, and do not use production as a test target.

To proceed safely, recover the original SQL files from the project owner's Supabase CLI history/backup or another verified source; establish exact version-to-file mappings and review every DDL/data/privilege change; then provision a new empty Supabase project with separate credentials, apply the verified migrations only there, and run isolated smoke/account tests against that project. No production cleanup is proposed or performed.
