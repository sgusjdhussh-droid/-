# Wesal social system audit and safe reset inventory

**Scope:** repository + read-only Supabase metadata/data-count inspection. No database mutation, storage operation, migration, user listing, or deletion was performed. This is an engineering checkpoint, not a claim that the requested overhaul is complete.

## Confirmed critical gaps

### Friend-request consent is not enforced end-to-end

- `PeopleActivity.sendRequest()` reports “وتقدر تراسله على طول” after sending a request; this is misleading and contradicts consent.
- Discover row actions and several phone/contact flows call `DmLauncher.ensureDmRoom()` / `wesal_open_dm_by_phone` directly.
- The live `wesal_open_dm_by_phone` definition rejects a non-friend only when the target is private. For a public account it creates the DM room and memberships before acceptance.
- The live authenticated `wesal_send_message` overload validates the caller credentials and then delegates to the room sender. The room sender checks membership and blocks, but the inspected definition does not require an accepted friendship.
- `wesal_send_friend_request` and `wesal_respond_friend_request` exist, but the inspected request RPC accepts no initial-message field. `wesal_list_friend_requests` returns name/about/key/time but no avatar or first-message preview.

**Consequence:** hiding the compose button alone would not solve this. A coordinated, backward-compatible server change is required before claiming approval enforcement. It must preserve approved legacy DMs, block bypass through every send RPC, make requests race-safe/idempotent, and define how the encrypted first message is transferred only after acceptance. No such migration was deployed or prepared for production in this task.

### Statuses

- Current live `wesal_post_status` and `wesal_list_statuses` restrict status keys and reads to accepted friends (plus the owner) and remove blocked pairs; expiry is server-enforced.
- No public-status audience/visibility field was found in the reviewed status RPC/table shape. Public discovery therefore needs an explicit opt-in schema/API change and tests before it can be enabled.
- `StatusesActivity.fetchFresh()` refreshes from cache/server but does not expose distinct loading, retry, and network/server-error states in the inspected method.

### Groups

- A group creation sheet and server RPC already exist. The sheet validates a name, selection, disables its button while the RPC is in-flight, and only opens the group after an RPC success response.
- The sheet had no selected-member count; its client required selecting two friends, although the server accepts one selected member plus the creator. The client selection minimum is corrected in this checkpoint and now shows the selected count.
- The live `wesal_create_group` validates account existence and encrypted key payloads but does not verify accepted friendship or blocks for each invitee. It also has no idempotency token beyond rejecting an already-used room hash. Group photo selection/upload is absent from the create sheet.

### Profile and avatar coverage

- Home `RoomsAdapter` already resolves user/group avatar bitmaps from `LocalStore` cache; `MainActivity` requests uncached group avatars.
- The shared `PeopleAdapter` renders a base64 avatar field, but request-list RPC results do not include one. `GroupsActivity` rows do not populate group photo bytes, so group rows render a generated gradient/letter fallback.
- Avatar fetching/decoding is not yet unified across all screens; the shared people adapter decodes base64 on its bind path. No end-to-end storage upload/RLS or cache-invalidation integration test was run here.

## Production inventory (read-only aggregate counts; checked 2026-12-11)

These are counts only; no names, phone numbers, message contents, object paths, or secrets were queried.

| Object | Count |
|---|---:|
| `public.wesal_users` | 2,187 |
| `auth.users` | 0 |
| `public.wesal_dms` | 618 |
| `public.wesal_messages` | 3,727 |
| `public.wesal_friend_requests` | 245 |
| `public.wesal_groups` | 214 |
| `public.wesal_statuses` | 7 |
| `storage.objects` total | 20 |
| `storage.objects` in `voice-app` | 6 |
| `storage.objects` in `wesal-files` | 14 |

The application currently maintains its own `wesal_users` account rows; `auth.users` returned zero, so do not assume Supabase Auth records represent these accounts. This query does not determine which `wesal_users` account is an administrator. The owner must identify the account to preserve before any reset plan is finalized.

### Foreign-key dependency snapshot

Nine public-schema FK columns were returned:

- `wesal_blocks.blocked_hash` and `.blocker_hash` → `wesal_users.phone_hash` (CASCADE)
- `wesal_dms.created_by_hash`, `.user_a_hash`, `.user_b_hash` → `wesal_users.phone_hash` (CASCADE)
- `wesal_dms.room_hash` → `wesal_rooms.room_hash` (CASCADE)
- `wesal_members.room_hash` → `wesal_rooms.room_hash` (CASCADE)
- `wesal_messages.room_hash` → `wesal_rooms.room_hash` (CASCADE)
- `wesal_status_keys.status_id` → `wesal_statuses.id` (CASCADE)

This is not a complete cleanup dependency graph: some tables have no declared FK, and storage objects / scheduled jobs / extensions / Realtime publications / RPC side effects also need review. `wesal_friend_requests` itself showed no declared FK in this snapshot.

## Reset safety plan (not executed)

1. Identify and explicitly preserve the admin account and any service/CI accounts; determine how account identity maps to external systems.
2. Inventory every public table, view, trigger, function, FK, RLS policy, scheduled job, Realtime publication, and Storage bucket/object count, including tables not prefixed `wesal_`.
3. Take a recoverable database backup and separately export Storage objects plus object metadata; verify restore on an isolated staging project.
4. Define the exact deletion set and retention set, especially the admin row, Auth users (currently count 0), migration history, secrets, buckets, and operational configuration.
5. Generate a dry-run report listing table/object counts and FK delete order; require a human review and explicit approval.
6. Run the reviewed script only on a dedicated staging clone with test data, verify constraints/RLS/app sign-in, then produce a second before/after diff.
7. Do not run a Production deletion until the owner approves the report and confirms a tested backup/restore.

There is one Supabase branch named `wesal-controlled-functional-test`, marked `with_data: false` and non-persistent; it is the only branch returned. It is not a populated staging clone suitable for this reset test. No cleanup script was created because the complete schema, bucket semantics, admin identity, and verified restore target are not yet established.

## Work still required before calling the overhaul complete

- Approval-gated, backward-compatible friendship request/message schema and RPC changes; initial encrypted request note, preview/avatar, duplicate/rate-limit/blocked/private cases, and concurrency tests.
- Route every discover/contact/new-DM path through consent-aware flows while preserving already accepted and grandfathered conversations.
- Public status opt-in, per-status audience/privacy checks at write and read, distinct loading/error/retry UI, and integration coverage.
- Group membership authorization, robust idempotency/retry semantics, selected-member UX, group photo picker/upload, and consistent group avatar refresh.
- Shared image loader with off-main-thread decode, version/ETag cache invalidation, fallback, retry, storage permission checks, and coverage across screens.
- Integration/RLS tests on a populated isolated staging environment; current Supabase preview branch has no data.
- Device/Android tests for RTL, compact/large screens, dark/light themes, large lists, offline/reconnect, and actual image upload/view.

**Production safety:** no migration or data deletion was executed. The live database was queried only for aggregate counts, schema metadata, and function definitions relevant to the requested audit.
