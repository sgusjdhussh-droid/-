# Wesal Functional Audit — Initial Findings

**Checkpoint:** `44e26c6` (`arena/73910536-repo`)
**Status:** Initial static and server-side read-only audit; not a complete end-to-end acceptance test.

## Scope completed

- Enumerated the Android application package (127 Kotlin source files) and searched for explicit TODO/stub/unsupported markers.
- Inspected the real-time delivery path in `MainActivity`, `DeliveryCoordinator`, and `NotificationHelper`, including unread-room updates and retry/coalescing handling.
- Matched the app's configured Supabase project (`rwxfdtlsllzdgxrujcsb`) to the connected Supabase project.
- Read service health, migration history, required RPC signatures, and function execution privileges. No database writes or migrations were performed.
- Reviewed the most recent CI result for this checkpoint: unit tests, debug APK verification, Android emulator smoke test, and Supabase REST RPC smoke test all passed.

## Findings

1. **Voice calls are not implemented in production.** `CallManager.engine` is initialized to `null`; `ChatActivity.startOutgoingCall()` truthfully refuses to start a call, and `WebRtcEngine` contains seven `TODO()` methods that would throw if invoked. This limitation is currently surfaced to the user; it is not a silent working-looking control. Real call/audio verification requires a real device and a production media engine.
2. **The live delivery path is present in code.** Realtime signals request a coalesced delivery; the home safety loop uses configured intervals (12 seconds in FAST mode; longer in other modes); `NotificationHelper` refreshes DM/group state and unread counts. CI exercised build/emulator and a REST/RPC smoke test, but did not prove two real accounts exchanged messages end-to-end.
3. **Supabase services are healthy at audit time.** Auth, database, Realtime, REST, and Storage all reported `ACTIVE_HEALTHY`.
4. **Required core objects exist.** Read-only database inspection confirmed the account, message, room, membership, friend-request, and file-upload-owner tables, as well as the app-facing registration, send-message, avatar, and file-chunk RPC signatures.
5. **The unauthenticated legacy message-send overload is not executable by `anon`.** The authenticated overload is executable; this matches the current app call shape.
6. **Migration-history discrepancy needs owner review before schema changes.** The connected project's migration-history listing does not include the repository's newest `20261215090000_secure_file_chunk_access` entry, while the corresponding owner table and RPC are present in the live schema. This may reflect an out-of-band/manual deployment or migration-history drift. No migration was applied or altered during this audit. Reconcile history carefully before deploying further schema changes.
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
