# Wesal technical audit — initial findings

## Scope and evidence

This report was written before the first repairs. It documents the initial static/live-service audit and later receives only status updates. It examined the Android source/manifest/build configuration and existing unit tests; all tracked Supabase migration files and Edge Function inventory; live Supabase service health, migration history, and selected table/RLS metadata; and the existing GitHub Actions build evidence. It is not a claim that every screen, device size, account journey, and media-transfer combination has been exercised on physical devices.

Live Supabase project `rwxfdtlsllzdgxrujcsb` reported Auth, Postgres, Realtime, REST, and Storage as `ACTIVE_HEALTHY`. Its migration history includes the file-chunk storage and the later social/call/message changes. The local branch's recent CI run confirms JDK/Wrapper checks, `testDebugUnitTest`, and `assembleDebug` passed and a Debug artifact was uploaded; the Android emulator step failed to boot, so install/launch was not verified.

## Findings by severity

### P1 — Calls can present a false connected state; no media engine is wired

**Evidence:** `CallManager.startCall()` and `accept()` deliberately run in `engine == null` signalling-only mode, send empty SDP, and transition to `ACTIVE` after a timer. `WebRtcEngine.kt` has `TODO()` for every media operation and returns mock stats. No production caller attaches an engine. **Impact:** a user can see a call as active although no audio is being transmitted; mute/speaker/quality and network recovery cannot be real media controls. This is a product correctness issue, not a missing test alone.

### P1 — Android system backup exports account secrets in cleartext preferences

**Evidence:** `LocalStore` writes the account auth token and ECDH private key into ordinary `SharedPreferences`. `backup_rules.xml` and `data_extraction_rules.xml` explicitly include all shared preferences for cloud backup and device transfer, while the manifest sets `allowBackup=true`. **Impact:** OS-managed backup/transfer can copy reusable account credentials and private identity material outside the app's intended password-encrypted backup flow.

### P1 — File-chunk RLS authorizes by identifier format, not message ownership

**Evidence:** live `wesal_file_chunks` policies allow anon/authenticated SELECT, INSERT, and DELETE whenever room hash/message ID match simple regular expressions; the policies do not establish room membership, sender ownership, or an authorization token. The chunk table stores ciphertext, but a participant or anyone who obtains identifiers can read, replace, or delete chunk rows. **Impact:** attachment confidentiality still depends on end-to-end key secrecy, but attachment integrity/availability is not protected by per-sender authorization. A safe fix must preserve the current chunk protocol or coordinate client and database migration; changing only a SQL predicate would break uploads.

### P1 — Push delivery is configuration-dependent and unavailable in the checked-in build

**Evidence:** `PushManager` only enables FCM when `google-services.json` is present as an asset or a Firebase default app exists. The checked-in assets contain only a README placeholder, not Firebase config. **Impact:** the app can continue using Realtime and scheduled fallback while alive, but cannot rely on FCM to wake a force-stopped process. The configuration is project-specific and cannot be safely fabricated in source.

### P2 — CI builds but the Android runtime smoke test is blocked by emulator startup

**Evidence:** recent Actions runs passed Wrapper/JDK setup, Kotlin unit tests, Debug assembly, and artifact upload, then failed at “Timeout waiting for emulator to boot” on two Android emulator images. **Impact:** no CI-backed APK installation, process launch, orientation, permission, or crash-log test has passed. This is an infrastructure/test coverage blocker; it does not prove the APK itself crashes.

### P2 — Legacy passphrase derivation uses 10,000 PBKDF2 iterations

**Evidence:** `CryptoManager` documents and uses 10,000 iterations for legacy room passphrases and PIN-derived private-key backup encryption. New ECDH rooms do not rely on this password derivation. **Impact:** if an old low-entropy code or backup password is obtained with ciphertext, offline guessing is cheaper than with modern work factors. Increasing the value requires versioned cross-client compatibility and must not silently make old rooms unreadable.

## Areas not yet validated end-to-end

- Registration/login/logout and restore flows across a clean install and a second device.
- Real-time delivery, edits/deletes/reactions/read receipts across two signed-in devices and offline/reconnect conditions.
- Upload/download and decryption for image, video, audio, GIF, PDF, and arbitrary files; retry/resume/cancel; server-side chunk integrity.
- Friends/blocks/status/groups, notification states, permission prompts, call media, battery/data behavior, and keyboard/orientation/accessibility matrices.
- Per-screen UI interactions and Firebase push delivery in foreground/background/force-stopped states.

These are explicitly unverified rather than marked passed.

## Repairs and live verification since the initial findings

- **Android backup:** stopped OS backup/device transfer from exporting the unencrypted identity/session preferences while retaining Wesal's explicit encrypted backup/import path. Regression test and CI passed.
- **Calls:** prevented signaling-only calls from being reported as connected when no media engine is installed. Real WebRTC audio/video is still unavailable.
- **Rate-limit table:** live audit found `wesal_rate_limits` had RLS disabled and broad grants to `anon`/`authenticated`. Applied migration `20261210051908_lock_down_rate_limits.sql`; post-migration checks confirmed RLS on, direct anon/authenticated access revoked, `service_role` preserved, and the SECURITY DEFINER RPC remains owned by `postgres`. Its valid-account path was not invoked because that needs real user credentials.
- **File uploads:** progress previously counted bytes read before successful HTTP upload; it now counts confirmed batch success. The adapter also rebinds only the affected bubble to show the actual percentage. `UploadProgressTrackerTest` was added. CI passed Kotlin tests and Debug APK build for these changes.
- **File downloads:** distinguished missing chunk rows (eligible for legacy-format fallback) from failed/corrupt chunk downloads (must fail, not hide the fault by opening a stale legacy object). Regression test added.
- **Emulator smoke test:** adding the documented KVM permissions step fixed the prior boot timeout. CI run `48477381644` passed unit tests, Debug APK build/upload, KVM setup, emulator boot/install/launch smoke test, and live Supabase REST smoke test. The APK artifact was `Wesal-debug-apk` (ID `16369382025`, 11,921,064 bytes).

## Newly confirmed authorization issue — message-send RPC

Live inspection found the six-argument `public.wesal_send_message` RPC was executable by `anon` and `authenticated`, and trusted caller-provided `p_device_id` after checking membership. It did not verify the app's phone-account token, so a device ID was not sufficient proof of sender identity. Following the user's strict-update choice, migration `20261210052217_require_auth_for_message_send.sql` has been applied: a new eight-argument overload validates `phone_hash + auth_token_hash` and binds the account ID to `p_device_id`; execute permission on the old unauthenticated overload is revoked. Android callers now include the stored credentials. The web client has no phone-account credentials and is intentionally denied sending until it can authenticate. Live SQL checks confirmed the old overload is not executable by `anon`/`authenticated`, the secure overload is executable and SECURITY DEFINER, and a negative invalid-credential call returns `unauthorized` without inserting a message. The updated Kotlin live tests now register temporary CI accounts and send through the authenticated overload. CI run `48481133932` on commit `7b05381` passed `testDebugUnitTest`, Debug APK assembly/upload, KVM setup, emulator boot/install/launch smoke test, and the live Supabase REST smoke test. The separate realtime probe run `48479609245` passed its official-client, raw-protocol, and typing checks. Latest Debug artifact `Wesal-debug-apk` is ID `16370723424` (11,921,606 bytes). Older app builds using the old overload no longer send until updated. Android sends now fail locally with an explicit registration-required message if phone-account credentials are absent, before issuing a network request. The web client currently lacks phone-account credentials, so its send attempt is denied with an explicit Arabic unauthorized message rather than sent without authentication; a credentialed web flow remains unimplemented.

## Still unresolved / not yet validated

- `wesal_file_chunks` direct table access is revoked; migration `20261215090000_secure_file_chunk_access.sql` adds authenticated `wesal_file_chunks_rpc` operations, binds upload reservation/write/delete to the account token and room membership, and restricts reads to room members. Existing chunks are assigned ownership from their persisted sender message; unattached orphan chunks intentionally remain inaccessible. The Android client and smoke tests use the RPC. CI run `48544913362` passed Kotlin unit tests, Debug APK assembly, emulator boot/install/launch smoke test, and the complete live Supabase smoke suite, including authenticated chunk reserve/write/list/read/delete, invalid-token rejection, and anonymous direct-table denial. Debug artifact `Wesal-debug-apk` is ID `16403853871` (11,923,044 bytes). Older Android versions that still use direct table REST calls cannot transfer chunked attachments until upgraded.
- Real attachment transfer/decryption across all media types, retry/resume/cancel on multiple devices, and physical-device behavior remain untested.
- Real WebRTC engine is not wired; calls are safely rejected rather than falsely shown connected.
- FCM delivery from foreground/background/force-stop, and the rest of the registration, restore, social, notification, performance, accessibility, and screen-size matrix, remain unverified.
