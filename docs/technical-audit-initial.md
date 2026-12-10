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

These are explicitly unverified rather than marked passed. The first code repair stopped Android OS backup from exporting the unencrypted identity/session preference file while preserving Wesal's explicit password-encrypted backup/import feature; a regression guard was added. A subsequent call-state repair prevents signaling-only empty-SDP calls from ever being reported as ACTIVE: outgoing attempts are refused with a clear message when no media engine is wired, and incoming offers are explicitly failed. It does not implement actual WebRTC audio; real call media remains unavailable and must be tested on devices. File-chunk authorization still requires a coordinated client/server migration and remains a security blocker. The CI emulator still times out, so installation/startup and the broad functional test matrix remain unverified. A subsequent local file-upload review found that `FileStorage.uploadEncryptedFile()` reported bytes read from disk before the corresponding batched HTTP upload had succeeded, allowing the UI to show misleading progress on a failed request. The implementation now advances progress only after a batch request succeeds, and a `UploadProgressTrackerTest` covers successful-byte accumulation, capping at total size, and a missing callback. `git diff --check` and a standalone Kotlin compile/run of the tracker checks passed. Initially, local Gradle/Android tests were blocked because the sandbox could not fetch Gradle 8.10.2 (`SSLHandshakeException` from `services.gradle.org`); subsequent GitHub Actions runs successfully executed the Kotlin unit tests and Debug APK build for the tracker and UI changes. After that verification succeeded in CI, follow-up UI inspection established that `ChatActivity.setSendProgress()` only changed the in-memory message model and intentionally skipped row rebinding, while the generic-file card always displayed a static upload label. The focused fix now rebinds only the affected bubble and displays the live percentage in the existing status line for file/image/video uploads. On commit `3466d53`, CI's `Run Kotlin unit tests` and Debug APK build/artifact steps passed; the emulator still timed out before installation/launch could be verified. A further file-download review found that `downloadChunks()` detected gaps/invalid chunks but returned only `false`; the caller treated every `false` as proof of a legacy attachment and silently tried the old bucket. A stale object at the same path could mask corrupted or unavailable current-format chunks. The code now distinguishes `NOT_FOUND` (the only outcome eligible for legacy fallback) from `FAILED` and `DOWNLOADED`, with a regression test for the fallback decision. CI run `48477381644` on commit `c5ab2e3` passed Kotlin unit tests, Debug APK assembly/upload, KVM setup, Android emulator boot/install/launch smoke test, and the live Supabase REST smoke test. This verifies the chunk-fallback and emulator/KVM fixes together; it does not cover end-to-end transfer of each media type or a physical device.
