# Wesal notification and Android delivery audit — current release candidate

## Latest cloud build

- Branch: `arena/73910536-repo`
- Source commit built: `fb53465d1cd8e7ef3b7029cdd8769e26219cf325`
- GitHub Actions run: https://github.com/sgusjdhussh-droid/-/actions/runs/49398908728
- Unit tests + Debug APK job: succeeded. `testDebugUnitTest`, backup privacy check, `assembleDebug`, and artifact upload passed.
- Auth emulator job: succeeded after fixing the smoke test's ambiguous “Sign in” selector and making the reduced-motion check locale-independent. The run installed the APK and passed the auth-screen smoke flow on an Android emulator. This does not constitute an end-to-end test of all Wesal features or real FCM delivery.
- APK artifact: `Wesal-debug-apk-49398908728`, artifact ID `16811128278`, GitHub download page: https://github.com/sgusjdhussh-droid/-/actions/runs/49398908728/artifacts/16811128278 (requires access to the repository). Downloading the artifact from this agent environment failed because the URL redirects to a GitHub Actions blob-storage host outside the allowed network egress.

## Code changes in this branch

- FCM registration caches the token with its account ID. Registration is skipped only if the current phone account is registered and both token and account ID match. Android unit tests cover same account, account change with unchanged token, token rotation, and missing inputs; those tests passed in the cloud `testDebugUnitTest` job.
- Phone logout now awaits a best-effort server unregister while old account credentials are still available, clears cached token state, then logs out. The UI warns if the RPC fails. This sequencing passed compilation/unit suite but has not been exercised against live Supabase or on two devices.
- Call UI entry points in chat/AI are hidden and their listeners removed. Inbound calls are declined and `CallActivity` exits before rendering. Historical local call log rows are hidden in the chat list. The call signalling/backend code and XML resources are retained. No independent automated test verifies these behaviors beyond compilation/source checks.
- Nearby-device pairing is labeled “انضمام”; ordinary AI voice replies remain enabled.
- The emulator smoke test now clicks the exact “Sign in” button rather than a title containing that substring, and the follow-up reduced-motion test accepts either Arabic or English UI text.

## Production/staging: read-only findings

No Production or Staging change was made, and no live notification was sent.

- Production Edge Function `wesal-push` was ACTIVE, version 3, at inspection time. Its code returns `pushed: 0, reason: "no_credentials"` if no `service_account` setting exists, masking missing FCM setup as a normal successful response.
- Production `wesal_push_settings` contained `push_key` only; there was no `service_account` row. `wesal_push_devices` had zero registered tokens at inspection time.
- Both push tables had RLS enabled and no explicit policies were returned by `pg_policies`. The expected client path is via RPC, not direct table access.
- Local SQL export snapshots show registration validates account auth hash and upserts by device ID. The unregistration snapshot deletes by `device_id` only after auth validation; scope deletion by both account and device in the live function as defense-in-depth. The export is not proof of current live RPC source.

A Firebase administrator still needs to provision a minimally scoped FCM service identity, enable FCM HTTP v1 for the correct Firebase project, and add the service-account JSON to `wesal_push_settings` through an approved secure admin channel. Keep that private key out of the app, repository, chat and tickets. This task has not read or changed any secret.

## Verification actually performed

- 17 repository Python tests and Android backup-policy check passed in the agent environment.
- Static XML/source assertions passed locally.
- On GitHub Actions at the exact source SHA above: Android unit tests, Debug APK build/upload, APK installation on emulator, auth-screen smoke test and reduced-motion UI check all passed.
- Not tested: two real user accounts/two devices, token registration/unregistration against live RPC, push delivery/isolation, closed-app/locked-screen delivery, sender image correctness, notification tap-through to the intended room, or all other app screens/features.

## Remaining release limitations

This is a cloud-built Debug APK for installation/testing, not a release-signed production package. The APK artifact can be downloaded from the Actions artifact page above; agent-side retrieval was blocked by network policy. The user's phone test remains necessary. The full application acceptance criteria are not yet met because no real two-device push test has run and Production has no Firebase service account/device registrations. No claim is made that notifications currently work.
