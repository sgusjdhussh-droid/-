# 🕊 حمامة — Hamama

**مكان تتكلم فيه من غير ما حد يعرف مين انت.**

An anonymous, single-room community messenger for young people who feel alone or
had a bad day — built so they can vent, be heard, and get help from each other,
with nobody able to find out who they are.

> Status: **Phase 1 shipped** (identity + room + moderation primitives). Voice
> rooms, deployment and a staffed moderation rota are tracked in Linear.

---

## 1. Why this architecture

The product's core promise is *anonymity*, so the architecture starts from the
database and works outward:

| Concern | Decision | Why |
|---|---|---|
| Account | A 32-byte device secret the phone generates and keeps in Keystore. The server stores `sha256(pepper + secret)`. | There is no phone number, email or password, so a database dump cannot be reversed into a person. Lose the phone, lose the account — that is the stated trade-off. |
| Identity display | A generated Arabic pseudonym (`نجمة هادية`), rotatable at any moment. | Nobody can build a profile on a pseudonym the user can shed. |
| Schema access | `hamama` schema revoked from `anon`/`authenticated`, RLS **enabled and forced**. Only the Node backend (`service_role`) reads or writes. | The phone and browser never speak SQL to Supabase, so a leaked anon key exposes nothing. |
| Realtime | One WebSocket room, flat broadcast. | The product is literally one shared conversation. Shard this layer later if it ever needs it. |
| Transport | The device secret is never sent after the first exchange; a short JWT stands in. | The long-lived credential stays on the device. |
| Calls | Server relays SDP/ICE only, never media. | Peer-to-peer means we cannot record a call, even by accident. |

## 2. What exists

```
server/            Node.js + TypeScript API + WebSocket room hub
  src/protocol.ts      wire contract (imported by web, mirrored by Kotlin)
  src/identity.ts      pseudonyms, device hashing, peppers
  src/safety.ts        crisis detection, PII scrubbing, rate limiter
  src/repository*.ts   one interface, Postgres + in-memory implementations
  src/hub.ts           the room: fan-out, presence, typing, reactions
  src/app.ts           HTTP: session, lobby, history, admin queue
  db/migrations/       the schema, exactly as applied to Supabase
  test/                unit tests
  scripts/smoke.mjs    live end-to-end checks against a running server

web-admin/         React + TypeScript + Vite — web client AND moderation console
  src/useRoom.ts       socket lifecycle, backoff, incremental re-sync
  src/Intro.tsx        the first-run explainer
  src/Room.tsx         the room
  src/Admin.tsx        the moderation queue

android/hamama/    Kotlin + Jetpack Compose client (module `:hamama`)
  net/RoomClient.kt    OkHttp socket as a cold Flow, with backoff
  data/IdentityStore   EncryptedSharedPreferences — the secret IS the account
  ui/                  Intro + Room screens, Material 3, RTL

.github/workflows/hamama.yml   server tests · web build · APK artifact
```

## 3. Running it

```bash
# Backend (no database needed — falls back to an in-memory store)
cd server && npm install && npm run dev          # http://localhost:8787

# Web client + admin console
cd web-admin && npm install && npm run dev       # http://localhost:5173
#   room:  http://localhost:5173
#   admin: http://localhost:5173/#admin

# Tests
cd server && npm test && node scripts/smoke.mjs  # smoke needs the server running
```

### With the real database

```bash
cd server && cp .env.example .env
# fill DATABASE_URL (Supabase → Settings → Database), JWT_SECRET, DEVICE_PEPPER, ADMIN_TOKEN
npm run dev
```

Generate secrets with:

```bash
node -e "console.log(require('crypto').randomBytes(48).toString('base64url'))"
```

### Android

```bash
cd android
gradle :hamama:assembleDebug
# point at a deployed API:
gradle :hamama:assembleRelease -Phamama.apiBase=https://api.example.com
```

## 4. The wire protocol

Client → server: `join`, `send`, `react`, `typing`, `report`, `rotate`, and the
three WebRTC signalling frames.

Server → client: `ready`, `history`, `message`, `message:removed`, `presence`,
`typing`, `identity`, `error`, and the signalling frames.

Two details that matter in practice:

- **Idempotent sends.** Every `send` carries a client-generated UUID. A retry
  after a network blip hits a unique index on `(author_id, client_id)` and
  returns the original row instead of duplicating the message.
- **Incremental re-join.** A reconnecting client sends `join { afterId }` with the
  last id it saw, so it receives only the gap, not the whole room.

## 5. Safety model

Safety is a feature with tests, not a policy page.

**Crisis detection** (`safety.ts`) recognises acute distress in Egyptian, Gulf and
Levantine Arabic plus Arabizi. It is intentionally narrow and tuned against
false positives: `عندي امتحان ومش قادر أذاكر` is *not* flagged.

When it does fire:

1. The message is **still delivered**. Hamama never silences a person who is
   hurting — that is the opposite of the product.
2. A support card is shown privately to the author, with crisis-line numbers.
3. A `self_harm` ticket enters the moderation queue, sorted ahead of everything
   else.

**PII scrubbing** masks phone numbers and emails before storage. It is
conservative: a phone number must be a standalone 10–15 digit token, so dates,
prices, scores and IDs in an innocent message are left alone.

**Rate limiting** is two-layer: an in-process window absorbs floods, and a
Postgres `rate_events` ledger is the authority across restarts and processes.

**Moderation** is human. The admin console shows the queue, prioritises
self-harm, and can hide, remove, or dismiss. Nothing auto-hides.

> ⚠️ **Open risk:** the queue is built but not yet *staffed* (ANT-5). An auto-flag
> that nobody reads is worse than no flag, because it implies care that is not
> there. This must be resolved before public launch.

## 6. Test coverage

| Layer | How | Count |
|---|---|---|
| Pure logic | `node --test` — crisis detection, scrubbing, limiter, identity, sessions, repository contract | 28 |
| Live end-to-end | `scripts/smoke.mjs` against a running server — two sockets, delivery, distress card, PII, auth rejection | 14 checks |
| Rendering | server-side render of `Intro` and `Admin` | 8 checks |
| Static | `tsc --noEmit` on server and web | clean |
| Build | `vite build` | clean |
| Database | schema applied to Supabase, real row round-trip, RLS verified | ✓ |

## 7. Deliberate non-goals

- **No profile, no friends list, no DMs.** The anonymity guarantee weakens the
  moment you can accumulate relationships on a fixed identity.
- **No message history per user.** There is no "my messages" archive; the room is
  the record.
- **No read receipts or online-per-user presence.** Aggregate online count only.
- **No analytics SDK.** Nothing to fingerprint.

## 8. Cost

| Service | Now | At launch |
|---|---|---|
| Supabase | free (already provisioned, eu-west-1) | free → $25/mo if realtime/DB pressure |
| Vercel | — | free (Hobby) |
| API host (Fly/Railway/Render) | — | ~$5–7/mo |
| **Total** | **$0** | **~$0–7/mo** |

Monetisation (light ads, optional shop, business accounts) is specified but
**not implemented** — see ANT-6 and the roadmap.
