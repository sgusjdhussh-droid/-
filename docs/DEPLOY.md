# Deploying Hamama

Everything up to the deploy button is done and verified. What is left is
clicking it once, and then running the verification that proves it from outside.

## What already exists

| Piece | Where | State |
|---|---|---|
| PostgreSQL | Supabase `bjhtnyguoopxkpcaujvi`, eu-west-1, PG 17.12 | Created. `hamama` schema applied: 7 tables, RLS forced, `general` room, 2 crisis rows. |
| Backend | this repo, `server/` | Boots, tested. |
| Deployable build | `deploy/` (Vercel), `server/Dockerfile` (any container host) | Both verified locally against the real tree. |
| Vercel project | `hamama-api` (`prj_aB1osM42YAvKh2SjAVCbd3IxbJ8A`), root dir `deploy` | Created, 8 env vars set. **No deployment yet.** |

## The one manual step

The Vercel project exists but has no deployment: the API connector cannot pass
the deployment payload it asks for, and the git integration needs a GitHub
"Login Connection" on the Vercel account. So:

1. Open <https://vercel.com/as-projects-0f48bfdb/hamama-api>.
2. Connect the repository `sgusjdhussh-droid/-` (branch `arena/ad19e747-repo`)
   if Vercel prompts for it, then **Deploy**. Settings are already correct
   (root directory `deploy`, no build command, env vars present).

If the git connection is refused, deploy from a checkout instead:

```bash
cd deploy
npm i -g vercel
vercel link --project hamama-api
vercel deploy --prod
```

## Then prove it

Nothing in this project may be called "working" until these pass from a machine
that is not the sandbox that built it:

```bash
BASE=https://hamama-api.vercel.app

# 1. HTTPS + database, from the internet
curl -sS -i $BASE/health
# expect HTTP 200 and {"ok":true,...,"storage":"postgres","databaseReachable":true}
# 503 means the database is unreachable — do not proceed.

# 2. WebSocket, from the internet
node scripts/verify-remote.mjs $BASE
```

`scripts/verify-remote.mjs` performs the whole conversation over the public
internet: mints two independent identities, opens two WebSockets, sends A→B and
B→A, replies to a message, reacts, and re-reads history. It prints a pass/fail
line per step and exits non-zero on the first failure.

There is also a workflow for this — Actions → **Verify a deployment** → Run
workflow → paste the URL. It runs the same checks and keeps the output as an
artifact, so the result is verifiable by someone else.

## Point the app at it

Only after step 1 returns 200 with `"storage":"postgres"`:

Actions → **Hamama — test & build** → Run workflow → `api_base` =
`https://hamama-api.vercel.app`. The workflow refuses to publish an APK that
contains `10.0.2.2` or `localhost`.

## Free-tier limits, stated plainly

- **Vercel Hobby**: 300 s maximum function duration, so a WebSocket is torn down
  after five minutes and the client reconnects. Fine for chat, visible as a
  brief reconnect. Active-CPU billing means idle sockets are cheap, but it is
  metered — the free allowance is not infinite.
- **Supabase free**: the project pauses after 7 days of low activity, which
  takes the API down with it (the API then answers 503, by design). Plan is
  shared per organisation; this project is separate from the Wesal one, so
  load in one does not pause the other, but the two-count limit on free
  projects applies.
- **No cost so far.** Anything always-on (no cold start, no 5-minute socket
  limit) needs a paid tier; that needs approval before it is switched on.
