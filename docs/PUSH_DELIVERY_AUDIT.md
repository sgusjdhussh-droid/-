# Wesal Android delivery / call UI audit

**Status as of this worktree:** changes are being prepared on `arena/73910536-repo`; Android build and device-level verification are still pending. Production and Staging have not been modified and no real push was sent.

## Current code changes prepared for this branch

- FCM registration stores the local token together with its account ID. `PushRegistrationPolicy` only skips registration when the phone account is registered and both cached values match the current token/account. Unit tests cover same account, account change with same token, token rotation and missing registration inputs; these Android tests have not run yet.
- Phone logout now awaits a best-effort server unregister before clearing account credentials and local token cache, and warns if the request fails. This sequencing has not been tested on device/server. The local exported SQL snapshot for `wesal_unregister_push_token` deletes by `device_id` after validating the account auth hash; scope the deletion by both account and device in the live RPC as defense-in-depth. The snapshot is not proof of the live function definition.
- Chat and AI voice-call entry points are hidden and their UI listeners removed; the AI call overlay is hidden. `CallActivity` now declines an inbound offer, stops ringing, and finishes before rendering the call screen. Historical local `call_log` rows are filtered out of the visible chat list. Technical call implementation/layouts are retained. This is code-level only; no Android runtime test has confirmed that no call surface flashes.
- Nearby-device pairing was relabeled “انضمام” (it initiates pairing, not a phone call). Ordinary voice replies remain available.

## Read-only live Supabase observations

The Production project was inspected read-only; secret values were not retrieved.

- Edge Function `wesal-push` is ACTIVE (version 3). Its code returns `pushed: 0, reason: "no_credentials"` if no `service_account` setting exists. This masks a missing required configuration as a normal successful outcome and should be changed to an explicit health/configuration error in a separately reviewed deployment.
- `wesal_push_settings` contains `push_key` only; no `service_account` row was present. `wesal_push_devices` had zero registered tokens at inspection time.
- `wesal_push_devices` and `wesal_push_settings` have RLS enabled and no explicit policies were returned by `pg_policies`. Registration/unregistration appear intended to use RPCs, not direct client table access.
- Export snapshots show `wesal_register_push_token` validates the account auth hash and upserts by device ID, assigning the supplied account. These are static export observations, not proof of live RPC implementation.

A Firebase administrator must provision a dedicated minimal-permission FCM service identity, enable FCM HTTP v1 for the correct Firebase project, and securely set the `service_account` setting in the intended environment through an approved secret-handling channel. Do not put its JSON/private key in the app, repository, chat or tickets. No configuration has been changed here.

## Tests actually run in this environment

- `git diff --check`: passed.
- XML parsing for `activity_chat.xml`, `activity_ai_chat.xml`, and `activity_call.xml`: passed.
- Source assertions for hidden call entry views and early exit from `CallActivity`: passed. These are static assertions, not UI automation.
- `python3 -m unittest scripts.test_android_backup_policy scripts.test_smoke_test_guard scripts.test_scheduled_rpc_security_contract scripts.test_supabase_probe_target -v`: 17 tests passed; Android backup-policy check passed. These are Python repository tests, not Android app tests.
- `PushRegistrationPolicyTest` and the Android Gradle unit suite: not run.
- No app install, emulator interaction, two-account/two-device flow, notification delivery, image/tap validation, or real-device test has been performed.

## Android build investigation

- The project requests Java 17, Gradle wrapper 8.10.2, and Android `compileSdk` 35.
- A Java 17 runtime from the PyPI `jdk4py` wheel was placed in `/tmp`, but it lacks `javac`; it is not a full JDK. Android API 35 `android.jar` was fetched via sparse GitHub checkout, but no Android build-tools/AAPT2/sdkmanager/emulator were present.
- The Gradle wrapper with Java 17 failed TLS while fetching Gradle 8.10.2 from `services.gradle.org`; the redirected distribution host is outside the allowed network egress. No local Android build ran.
- GitHub Actions run `49374469752` checked out only remote source SHA `a9f769e38b683a922e76461755a694d96896e629` (pre-current-worktree edits). Its JDK setup, unit tests, Debug APK build and artifact upload succeeded. The separate auth emulator job failed during its boot/test step. This does not validate the current edits.
- Downloading that old APK artifact also failed: GitHub redirected to `productionresultssa6.blob.core.windows.net`, which is outside the allowed egress hosts.
- The current source edits are not yet on the remote branch; the workflow_dispatch workflow checks out the branch commit and accepts no source archive. A new cloud build must run against a commit containing these edits. Even then, the current environment may not be able to retrieve the artifact unless an allowed download route is available.

## Release decision

Not complete. There is no APK built from the current edits, and no actual test of account switching, token registration/unregistration, call UI suppression, or the user-facing notification acceptance criteria. Production/Staging were not changed. Do not treat the prior remote APK or the passing Python tests as a release candidate.
