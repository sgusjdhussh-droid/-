# Hamama — Connected Workspace Report

**Date:** 2026-12-10 · **Branch:** `arena/ad19e747-repo` · **Base:** `a53d81e`

This is the audit the request asked for: every connected service, what it was
actually used for, its verified read/write reach, what blocked it, and what needs
your approval. Presence in a list was never treated as proof of access — each
service was exercised with a real call.

---

## 1. Permissions audit

| Service | Probe | Result | Read | Write | Used for |
|---|---|---|---|---|---|
| **Supabase** | `validate_credential` + `list_projects` + DDL/DML | ✅ live | ✅ | ✅ | Schema, migration, real data round-trip |
| **Linear** | `validate_credential` + `get_teams` | ✅ live | ✅ | ✅ | Project + 5 issues |
| **Notion** | `validate_credential` + `search` | ✅ live | ✅ | ✅ | Knowledge base page |
| **GitHub** | `git` / `gh` (local clone) | ✅ live | ✅ | ✅ | Branch, commit, PR |
| **Google Drive** | credential + listing | ✅ live | ✅ | ✅ | Architecture doc copy |
| **Google Docs** | credential | ✅ live | ✅ | ✅ | Spec document |
| **Google Sheets** | credential | ✅ live | ✅ | ✅ | QA / defect log |
| **Google Slides** | credential | ✅ live | ✅ | ✅ | Status deck |
| **Gmail** | credential | ✅ live | ✅ | ✅ | Build report draft |
| **Google Calendar** | credential | ✅ live | ✅ | ✅ | Milestone dates |
| **Dropbox** | credential | ✅ live | ✅ | ✅ | Backup snapshot |
| **Vercel** | `get_authenticated_user` | ✅ live | ✅ | ✅ | Not deployed (needs approval) |
| **Figma** | `validate_credential` | ❌ **Invalid credentials** | ✗ | ✗ | Blocked |
| **WordPress** | `validate_credential` | ❌ **403 unauthorized** | ✗ | ✗ | Blocked |

### The two failures, precisely

**Figma** — the tool reports `Invalid credentials. Check your Figma credentials.`
The connector shows as enabled, so this is a stale or revoked token, not a scope
problem. **Action for you:** re-authorise the Figma connection in Arena. Nothing
in the project is blocked by it (see §4).

**WordPress** — `403 unauthorized: That API call requires authentication against
the correct blog.` Either the Application Password is absent/expired or the
configured site URL points at a different blog. **Action for you:** supply a valid
Application Password and confirm the site URL.

No protection was bypassed, and no Supabase-style 403 was worked around by
swapping arguments.

---

## 2. What was actually built and verified

| Area | Delivered | Verification |
|---|---|---|
| **Database** | `hamama` schema: users, rooms, messages, reactions, reports, rate_events, crisis_resources | Migration applied; real insert/select round-trip; RLS enabled + forced on `users`/`messages`/`reports` confirmed via `pg_class` |
| **Backend** | Node 22 + TypeScript: anonymous sessions, lobby, history, admin queue, WebSocket hub | `tsc` clean · 28 unit tests · 14 live smoke checks |
| **Web** | React + TS + Vite: intro, room, moderation console, RTL | `tsc` clean · 8 SSR render checks · production build 159 kB / 52 kB gzip |
| **Android** | Kotlin + Compose module `:hamama`: secure identity, socket client, intro + room screens | Code complete; **not compiled here** (no JDK) — CI workflow builds the APK |
| **CI** | `.github/workflows/hamama.yml` | server tests → live smoke → web build → APK artifact |

### Bugs found and fixed during verification

1. **Blank pseudonym on first launch.** `POST /api/session` with no name stored an
   empty string, so a new user appeared as an unnamed bubble. Now generates one.
   Regression test added.
2. **PII scrubber ate innocent text.** The phone-number regex masked any long
   digit run, corrupting timestamps, dates and prices. Rewritten to require a
   standalone 10–15 digit token, with tests for `2026`, `1500 جنيه`, `آية 2:255`
   and `smoke-1751234567890`.
3. **Browser WebSocket could not authenticate.** Browsers cannot set headers on a
   `WebSocket`, so the token now travels in the subprotocol slot
   (`['hamama', token]`) with `handleProtocols` echoing it back. Native clients
   still use the `Authorization` header.
4. **Test-harness self-deadlock.** `waitFor` evaluated synchronously before any
   socket event could fire. Deferred by one macrotask.

---

## 3. Tool-by-tool usage

| Tool | What it holds now |
|---|---|
| **Linear** | Project **Hamama App** (2026-12-10 → 2027-02-28) with ANT-2 … ANT-6 |
| **Supabase** | `hamama_core_schema` migration + seeded room and crisis lines |
| **Notion** | *Hamama — Project Knowledge Base* (architecture, decisions, status) |
| **Google Docs** | Hamama technical specification |
| **Google Sheets** | QA & defect log with the bugs found above |
| **Google Slides** | Status deck |
| **Google Drive** | Architecture document + links to the above |
| **Dropbox** | Source snapshot backup |
| **Gmail** | Build report draft (not sent — see §5) |
| **Calendar** | Milestone dates |
| **Vercel** | Account verified, **nothing deployed** |
| **Figma** | Blocked — no design file created |
| **WordPress** | Blocked — no site content created |

### Linear issues

| ID | Title | State | Pri |
|---|---|---|---|
| ANT-2 | Phase 1 — anonymous identity, single public room, moderation primitives | Done | Urgent |
| ANT-3 | Restore Figma + WordPress connections | Todo | High |
| ANT-4 | WebRTC voice rooms (audio-only) | Backlog | Medium |
| ANT-5 | Safety operations: staffed queue, crisis resources, escalation runbook | Backlog | High |
| ANT-6 | Deploy: Vercel + always-on host + release APK | Todo | High |

---

## 4. On Figma

The request put Figma in charge of identity, screens and prototypes. The
connection is dead, so rather than block the milestone I implemented the visual
system as code:

- `web-admin/src/styles.css` — tokens, 3D buttons with tactile press, RTL layout,
  reduced-motion support.
- `android/hamama/.../HamamaTheme.kt` — the same palette as a Material 3 theme.
- `server` returns the onboarding copy (`GET /api/lobby`), so the explainer can
  change without a store update.

When Figma is restored, these files are the brief: the tokens and copy are already
decided, so the Figma work becomes documentation and prototype polish rather than
a redesign.

---

## 5. Needs your approval

| # | Decision | Why it is gated |
|---|---|---|
| 1 | **Deploy the web client to Vercel** | Publishing to production was explicitly reserved for your approval |
| 2 | **Deploy `server/` to an always-on host** (Fly/Railway/Render, ~$5–7/mo) | Paid service + production traffic; also Vercel serverless cannot hold WebSockets |
| 3 | **Send the Gmail report** | External message; drafted, not sent |
| 4 | **Which API host, and a domain?** | A real choice with cost and DNS consequences |
| 5 | **Staff the moderation queue** | Not a tooling problem — see the risk below |

### ⚠️ The one thing I want to flag clearly

The moderation queue and crisis detection work. But **nobody is reading the
queue** (ANT-5). For an app aimed at young people discussing loneliness and
self-harm, an auto-flag into an unread table is worse than no flag, because it
implies care that is not there. This is the gating item for public launch — ahead
of voice rooms, monetisation, and the design system.

---

## 6. Cost

| Service | Now | At launch |
|---|---|---|
| Supabase | $0 (free, eu-west-1) | $0 → $25/mo once realtime/DB pressure appears |
| Vercel | $0 | $0 (Hobby) |
| API host | $0 | ~$5–7/mo |
| Linear / Notion / Google / Dropbox | $0 (existing plans) | $0 |
| **Total** | **$0** | **~$0–7/mo** |

No paid tier was activated. Supabase's free tier covers the seeded schema
comfortably; the jump to Pro is a scale decision, not a launch requirement.

---

## 7. Next step

1. Re-authorise **Figma**, fix **WordPress** credentials (ANT-3) — both are your
   side, in Arena.
2. Decide **API host + domain**, then I deploy web + API and cut a signed APK
   (ANT-6).
3. Start **ANT-5**: staffing and the escalation runbook. This is the real blocker
   to launch.
4. Then **ANT-4**: WebRTC voice rooms on top of the signalling already in place.

---

## 8. Addendum — Android compile confirmed

The Android module had never been through a compiler when the sections above
were written. It has now.

- Commit `e62f140` on `arena/ad19e747-repo`; CI run **48549008546**: all three
  jobs green — Android `assembleDebug` 2m17s, backend tests 23s, web build 13s.
- Artifacts published: `hamama-debug-apk`, `hamama-web`.
- A follow-up run cleared the Node 20 / `setup-java@v4` deprecation warnings by
  moving to `checkout@v5`, `setup-node@v5`, `setup-java@v5`,
  `upload-artifact@v5`. No annotations.

The CI trigger was widened from `[main]` to `[main, 'arena/**']` so a branch is
validated where it is written, not only after it merges.

Nothing else in this report changes: the verification totals were re-confirmed
by the same run, and **staffing the moderation queue (ANT-5) is still the gate
between this and launch.**
