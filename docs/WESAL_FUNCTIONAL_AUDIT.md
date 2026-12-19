# Wesal Functional Audit — Initial Findings

**Initial checkpoint:** `44e26c6`; controlled-testing checkpoint: `8250030` (`arena/73910536-repo`)
**Status:** Initial static and server-side read-only audit plus controlled-environment provisioning attempt; not a complete end-to-end acceptance test.

## Scope completed

- Enumerated the Android application package (127 Kotlin source files) and searched for explicit TODO/stub/unsupported markers.
- Inspected the real-time delivery path in `MainActivity`, `DeliveryCoordinator`, and `NotificationHelper`, including unread-room updates and retry/coalescing handling.
- Matched the app's configured Supabase project (`rwxfdtlsllzdgxrujcsb`) to the connected Supabase project.
- Read service health, migration history, required RPC signatures, and function execution privileges. During the initial `44e26c6` audit, no database writes or migrations were performed.
- Reviewed the most recent CI result for this checkpoint: unit tests, debug APK verification, Android emulator smoke test, and Supabase REST RPC smoke test all passed.

## Findings

1. **Voice calls are not implemented in production.** `CallManager.engine` is initialized to `null`; `ChatActivity.startOutgoingCall()` truthfully refuses to start a call, and `WebRtcEngine` contains seven `TODO()` methods that would throw if invoked. This limitation is currently surfaced to the user; it is not a silent working-looking control. Real call/audio verification requires a real device and a production media engine.
2. **The live delivery path is present in code.** Realtime signals request a coalesced delivery; the home safety loop uses configured intervals (12 seconds in FAST mode; longer in other modes); `NotificationHelper` refreshes DM/group state and unread counts. CI exercised build/emulator and a REST/RPC smoke test, but did not prove two real accounts exchanged messages end-to-end.
3. **Supabase services are healthy at audit time.** Auth, database, Realtime, REST, and Storage all reported `ACTIVE_HEALTHY`.
4. **Required core objects exist.** Read-only database inspection confirmed the account, message, room, membership, friend-request, and file-upload-owner tables, as well as the app-facing registration, send-message, avatar, and file-chunk RPC signatures.
5. **The unauthenticated legacy message-send overload is not executable by `anon`.** The authenticated overload is executable; this matches the current app call shape.
6. **Migration version discrepancy needs reconciliation before schema changes.** Read-only inspection of `supabase_migrations.schema_migrations` shows the live project recorded `secure_file_chunk_access` as version `20261210122132`, while this checkout names its corresponding file `20261215090000_secure_file_chunk_access.sql`. Likewise, live history has `store_avatar_source_url` at `20261210125332`, while this checkout uses `20261215090001_store_avatar_source_url.sql`. The expected table/RPCs exist in the live schema. This is evidence of version/name drift (possibly renumbering), not proof that the SQL bodies are identical. Do not replay either migration until exact SQL and effects are reconciled. No production migration or data write was performed.
7. **Two-account real-world testing is not yet performed.** No dedicated test identities or test phone numbers were supplied. I did not create accounts or send messages into user data without a controlled test-account plan.

## Verification record

- CI workflow run for `44e26c6`: `https://github.com/sgusjdhussh-droid/-/actions/runs/48795426261`
- CI: Kotlin unit tests — passed.
- CI: Debug APK verification — passed; artifact `Wesal-debug-apk`.
- CI: Android emulator smoke test — passed.
- CI: Supabase REST/RPC smoke test — passed.
- Connected Supabase health — Auth, DB, Realtime, REST, Storage healthy.
- Connected Supabase read-only queries — table/RPC existence and grants checked.
- No local code, database, or user-data changes were made during this audit pass.

## Not yet verified / remaining work

- Register/recover accounts on two controlled test identities and exercise an actual DM in both directions, including offline/reconnect, read/delivery receipts, and unread badges.
- Exercise upload/download of profile avatars, chat images, and files with low memory/network interruption, then verify the remote object and UI rendering.
- Walk every screen/control on a physical Android device; static string searches are not a substitute for full UI coverage.
- Reconcile Supabase migration-history drift with the project owner before any migration deployment.
- Implement and validate real WebRTC calling only if voice calls are in scope for release; current production behavior is explicitly unavailable.
- Run a fresh CI build after any repair commit and verify the delivered APK artifact/signature. The existing run is for the checkpoint above, not a future repair.

## Controlled-test attempt from `8250030`

A Supabase branch was requested as a no-data test environment. The tool reported branch `wesal-controlled-functional-test` with `with_data=false`, `persistent=false`, status `FUNCTIONS_DEPLOYED`. However, the branch does not appear in the project branch list; branch detail/health/database calls using the returned UUID fail (`404` / invalid project ref), and the returned `project_ref` is the production parent. Therefore it is **not safely addressable for app testing**. The other separate Supabase project (`hamama`, ref `bjhtnyguoopxkpcaujvi`) was inspected read-only: it has 0 public base tables and 0 Auth users, but no migrations and Realtime reports `db_connected=false`, so it is not ready as a Wesal test backend. This checkout contains only 14 migration files, while production history has 63 entries. The missing foundation/history source must be obtained and reviewed before a matching schema can be safely constructed; no migration was applied to either project.

**Production-test incident:** the manually dispatched workflow below ran the existing live REST/RPC smoke script and Kotlin live tests against the hard-coded production project. Inspection of the exact `623d77e` sources shows these tests register random phone-formatted CI accounts and create rooms, messages, DMs, group membership/key rows, friend requests, status rows/events, account signal rows, and a test avatar. This violated the no-production-write constraint. These had CI display labels, but the phone strings were valid-looking and cannot be proven unassigned; no raw phone strings, hashes, tokens, or message contents are included here. The read-only time-window query below found 24 `CI ...` user rows. I made **no attempt to clean up**; that would add more production writes/deletes without reviewed exact IDs and an approved cleanup plan. No production migration was run. The test harness was then changed to refuse production and require an explicitly configured isolated project.

A fresh CI run was manually dispatched for commit `8250030`: `https://github.com/sgusjdhussh-droid/-/actions/runs/48797054694`. Kotlin unit tests, APK build/signature/archive verification, emulator smoke test, and Supabase REST/RPC smoke test passed. Debug APK artifact is `Wesal-debug-apk` (artifact archive 12,308,837 bytes; verified APK 13,914,850 bytes; SHA-256 `540ff957e1a78a7246546cce6b524c38064701b9a94e0647c70c0590e60104ca`). Release steps were skipped because this is not `main`; this is not a Release APK and no signing changes were made.

### Requested functional test matrix

| Function | Result | Proven issue / repair | Evidence | Not tested / why |
|---|---|---|---|---|
| Create conversation between two accounts | Blocked | No repair; safe, addressable test backend unavailable | No-data branch request result; no DB writes | Requires a test branch with usable URL/keys and two synthetic identities |
| Text send/receive, real-time delivery | Not exercised | No defect proven; no repair claimed | Existing CI REST/RPC smoke test passed | CI smoke test is not a second account receiving in the app |
| Read receipts and unread count | Not exercised | No defect proven; no repair claimed | Unit tests/emulator smoke test passed | No two-device/device-to-device session |
| Offline reconnect and duplicate/loss behavior | Not exercised | No defect proven; no repair claimed | Code path inspected only | Requires network controls and two usable app sessions |
| Image/file upload and cross-account display | Not exercised | No defect proven; no repair claimed | RPC signatures/table existence and Storage health checked | No safe app-connected test storage/account, no image created |
| Profile avatar set/change/old-object cleanup | Not exercised | No defect proven; no repair claimed | Live avatar RPC signatures exist | No account test; cleanup policy was not exercised |
| Register/login/logout/recovery/restart persistence | Not exercised | No defect proven; no repair claimed | CI tests only | No dedicated test phone identities; no real app login session |
| Supabase service health / core objects | Passed, infrastructure-only | No repair needed based on read-only checks | Auth/DB/Realtime/REST/Storage healthy on production; required objects/signatures present | Does not establish app-level end-to-end correctness |
| Release APK | Not produced | No repair | Debug APK built and verified on `8250030` | Workflow only builds/releases signed Release on `main` |

**Safety / incident handling:** Production test writes occurred in workflow `48797054694`; do not infer production was untouched. No cleanup was attempted. No Supabase migration/schema change was run. The returned no-data branch resource was not used because its database endpoint could not be resolved by the available connector.

### Read-only production evidence for run `48797054694`

The GitHub run window was `2026-12-11 13:56:28Z` through `14:02:20Z`. Read-only SQL was restricted to aggregate counts/time windows and CI display labels; no phone numbers, auth hashes, or message payloads were selected.

| Table/record type | Rows created in the run window (read-only count) | Interpretation |
|---|---:|---|
| `wesal_users` with `display_name LIKE 'CI %'` | 24 | Synthetic test-account rows remain; no account cleanup exists in the test script. Some generated phone strings are valid-looking, so unassigned status is not provable. |
| `wesal_rooms` | 9 | Mix of DM/test rooms and temporary room-based smoke tests; member departures do not prove room-row removal. |
| `wesal_messages` | 11 | 10 text, 1 sticker; no rows in this time window had `is_deleted=true`. The script attempted one message deletion, but row counts alone cannot reconstruct every RPC outcome. |
| `wesal_dms` | 5 | DM relationships created by phone-DM/privacy/edit/social/signal paths. |
| `wesal_groups` / `wesal_group_keys` | 1 / 3 | One test group and three wrapped-key rows. |
| `wesal_members` joined in window | 18 | Includes temporary and persistent memberships; exact remaining membership state is not inferred from join count alone. |
| `wesal_friend_requests` | 2 | Test friendship requests; script does not globally remove them. |
| `wesal_statuses` / `wesal_status_events` | 1 / 2 | One status row remained in the window; one test flow deletes its status, another social flow does not. |
| `wesal_account_signals` | 4 | Test notification/signal subscriptions were inserted and no cleanup is defined. |
| `wesal_file_chunks` / `wesal_file_upload_owners` | 0 / 0 | File-chunk flow calls delete and asserts `not_found`; aggregate window query found no residual chunk/owner rows. |

These are window-scoped creation counts, not a guarantee that every counted row is still live now or that every production change is captured. The workflow logs were not downloadable (GitHub log endpoint returned EOF), so RPC-by-RPC outcomes are not independently confirmed from logs. No exact account identifiers were queried or exposed.

### Cleanup behavior found in the exact `623d77e` test sources

- `test_messaging_flow` calls `wesal_delete_message` on its first text and, in `finally`, calls `wesal_leave_room` for the two joined devices. It does not delete its registered sender accounts or explicitly remove the room row.
- `test_auto_pairing_flow` cancels both pairing sessions and calls `wesal_leave_room` for both devices in `finally`; no phone-account cleanup applies to that test.
- `test_instant_typing_flow` leaves both room members in `finally`; it does not explicitly delete the room.
- `test_statuses_flow` calls `wesal_delete_status` for the status it creates, but does not remove the registered accounts/friendship rows. `test_social_discover_flow` creates a separate status/social events and has no equivalent cleanup.
- `test_file_chunks_flow` calls the chunk RPC `delete` and asserts subsequent `not_found`; the DB aggregate query found no chunk or owner rows.
- `test_profile_avatar_flow` sets and reads an avatar, validates a rejected host, then clears avatar bytes/URL. It leaves the registered CI user row.
- `RealtimeSignalLiveTest` and `ReadReceiptLiveTest` shut down their sockets in `finally`, but their source has no account/room/message cleanup. `TypingSignalLiveTest` leaves its two temporary members and shuts down the socket.
- The phone-DM, group, privacy, status-social, edit-message, account-signal, and avatar flows do not globally remove their synthetic accounts or all related records. This matches the aggregate rows above; no cleanup was attempted now.

## Test-harness safety repair (`fcff8c3`)

- Removed the CI setting that enabled live Kotlin tests against the production URL. These tests create remote test accounts/rooms when enabled.
- Removed the production URL and anon key from `scripts/smoke_test_supabase.py`. It now requires explicit test-only URL, project ref, anon key, and `WESAL_TEST_SUPABASE_ALLOW_WRITES=1`; it rejects the production project and mismatched URL/ref.
- CI now runs five unit tests for this refusal guard. Its live RPC write test is gated on explicit isolated-project secrets; no test backend was addressable during this round.
- Local guard tests (5), Python compile, Android backup-policy check, YAML parse, and `git diff --check` passed.
- CI run for `fcff8c3`: `https://github.com/sgusjdhussh-droid/-/actions/runs/48798378648`. The guard test, Kotlin test task, debug APK verification, and emulator smoke test passed. Release build skipped on the Arena branch. APK size: 13,914,850 bytes; SHA-256: `26ef60bf8a53463eb992d3cd6df596a59733a11a88a28c1203fc65fb8e5ed3bc`; artifact `Wesal-debug-apk` archive: 12,308,839 bytes. Log download returned EOF, so the exact console line proving the isolated RPC step was skipped could not be retrieved; no isolated-project secrets were configured or added by this work.
