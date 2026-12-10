#!/usr/bin/env node
/**
 * Verifies a deployed Hamama from the public internet.
 *
 * The point of this script is that it does not trust anything local. It talks to
 * a real https URL, mints real sessions, opens real WebSockets, and fails loudly
 * if a message does not arrive. Run it after every deployment; a deployment
 * that has not been through it is not known to work.
 *
 *   node scripts/verify-remote.mjs https://hamama-api.vercel.app
 *
 * Requires the `ws` package (already a dependency of server/). Exit code is
 * non-zero on the first failure so CI can gate on it.
 */
import { randomBytes } from 'node:crypto';
import { createRequire } from 'node:module';

// Resolve `ws` from the server package, which is where it is declared, so this
// script works from the repository root without a second install.
const require = createRequire(import.meta.url);
const tryRequire = (id) => {
  for (const from of [import.meta.url, new URL('../server/package.json', import.meta.url)]) {
    try {
      return createRequire(from)(id);
    } catch {
      /* try the next root */
    }
  }
  return null;
};
const WebSocket = tryRequire('ws');
if (!WebSocket) {
  console.error('Missing dependency: run `npm i` in server/ (ws is declared there).');
  process.exit(2);
}

const base = (process.argv[2] || process.env.BASE_URL || '').replace(/\/+$/, '');
if (!base) {
  console.error('Usage: node scripts/verify-remote.mjs https://your-deployment.example');
  process.exit(2);
}
if (!/^https:\/\//.test(base) && !/^http:\/\/localhost/.test(base)) {
  console.error(`Refusing to test ${base}: use https:// so this proves the real TLS path.`);
  process.exit(2);
}
const wsBase = base.replace(/^http/, 'ws');

let checks = 0;
let failed = 0;
const ok = (label, detail = '') => {
  checks += 1;
  console.log(`  PASS  ${label}${detail ? ` — ${detail}` : ''}`);
};
const bad = (label, detail = '') => {
  checks += 1;
  failed += 1;
  console.log(`  FAIL  ${label}${detail ? ` — ${detail}` : ''}`);
};

async function json(path, init = {}) {
  const res = await fetch(`${base}${path}`, {
    ...init,
    headers: { 'content-type': 'application/json', ...(init.headers || {}) },
  });
  const text = await res.text();
  let body;
  try {
    body = JSON.parse(text);
  } catch {
    body = { raw: text.slice(0, 200) };
  }
  return { status: res.status, body };
}

/**
 * One socket, with a small frame queue so a test can await the next message
 * instead of racing a handler.
 */
function connect(token) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`${wsBase}/ws`, ['hamama', token], {
      handshakeTimeout: 15000,
    });
    const queue = [];
    const waiters = [];
    ws.on('message', (data) => {
      let msg;
      try {
        msg = JSON.parse(data.toString());
      } catch {
        return;
      }
      const w = waiters.shift();
      if (w) w(msg);
      else queue.push(msg);
    });
    ws.on('error', reject);
    ws.on('unexpected-response', (_req, res) => {
      reject(new Error(`upgrade refused with HTTP ${res.statusCode}`));
    });
    ws.on('open', () =>
      resolve({
        ws,
        send: (frame) => ws.send(JSON.stringify(frame)),
        next: (predicate, ms = 15000) =>
          new Promise((res2, rej2) => {
            const timer = setTimeout(() => rej2(new Error('timed out waiting for frame')), ms);
            const take = (m) => {
              if (!predicate || predicate(m)) {
                clearTimeout(timer);
                res2(m);
              } else {
                const w = waiters.shift();
                if (w) waiters.unshift(w);
              }
            };
            const idx = queue.findIndex((m) => !predicate || predicate(m));
            if (idx >= 0) {
              clearTimeout(timer);
              res2(queue.splice(idx, 1)[0]);
            } else {
              const orig = waiters.length;
              waiters.push((m) => {
                if (!predicate || predicate(m)) {
                  clearTimeout(timer);
                  res2(m);
                } else if (waiters.length === orig) {
                  // not ours: requeue and wait again
                  queue.push(m);
                }
              });
            }
          }),
        close: () => ws.close(),
      }),
    );
  });
}

async function mint() {
  const { status, body } = await json('/api/session', {
    method: 'POST',
    body: JSON.stringify({ deviceSecret: randomBytes(24).toString('base64url') }),
  });
  if (status !== 200 || !body.token) throw new Error(`session failed: HTTP ${status}`);
  return { token: body.token, user: body.user, deviceSecret: body.deviceSecret };
}

try {
  console.log(`\nVerifying ${base}\n`);

  // ── 1. Is there an HTTPS server, and is it really on the database? ──────────
  const health = await json('/health');
  const where = /^https:\/\//.test(base) ? 'from the public internet' : 'locally';
  if (health.status === 200 && health.body.ok === true) {
    ok(`/health reachable ${where}`, `HTTP ${health.status}`);
  } else {
    bad('/health', `HTTP ${health.status} ${JSON.stringify(health.body).slice(0, 160)}`);
  }
  if (health.body.storage === 'postgres') {
    ok('serving from PostgreSQL, not the in-memory store');
  } else {
    bad(
      'storage backend',
      `storage=${health.body.storage} — production must be postgres, or data vanishes on restart`,
    );
  }
  if (health.body.databaseReachable === true) ok('database reachable');
  else bad('database reachable', String(health.body.databaseError ?? 'unknown'));

  // ── 2. Two independent identities ──────────────────────────────────────────
  const a = await mint();
  const b = await mint();
  if (a.token && b.token && a.user?.id !== b.user?.id) {
    ok('two independent identities minted', `${a.user?.pseudonym} / ${b.user?.pseudonym}`);
  } else {
    bad('identity separation', 'two sessions resolved to the same user');
  }
  const lobby = await json('/api/lobby', { headers: { authorization: `Bearer ${a.token}` } });
  if (lobby.status === 200 && lobby.body.rooms?.some((r) => r.isDefault)) {
    ok('lobby served', `${lobby.body.rooms.length} room(s), crisis rows: ${lobby.body.crisis?.length}`);
  } else {
    bad('lobby', `HTTP ${lobby.status}`);
  }

  // ── 3. WebSocket over the public internet ──────────────────────────────────
  let sa;
  let sb;
  try {
    sa = await connect(a.token);
    ok('WebSocket A established over TLS');
  } catch (err) {
    bad('WebSocket A', err.message);
    throw err;
  }
  try {
    sb = await connect(b.token);
    ok('WebSocket B established over TLS');
  } catch (err) {
    bad('WebSocket B', err.message);
    throw err;
  }

  // ── 4. Delivery in both directions ─────────────────────────────────────────
  const markerA = `verify-A-${randomBytes(4).toString('hex')}`;
  const markerB = `verify-B-${randomBytes(4).toString('hex')}`;

  // Frames are tagged `t`, not `type` (server/src/protocol.ts).
  const uuid = () =>
    (randomBytes(16).toString('hex').replace(
      /^(.{8})(.{4})(.{4})(.{4})(.{12})$/,
      '$1-$2-$3-$4-$5',
    ));
  sa.send({ t: 'send', clientId: uuid(), body: markerA });
  const gotA = await sb.next((m) => JSON.stringify(m).includes(markerA));
  if (gotA) ok('A → B delivered');
  else bad('A → B delivery');

  sb.send({ t: 'send', clientId: uuid(), body: markerB });
  const gotB = await sa.next((m) => JSON.stringify(m).includes(markerB));
  if (gotB) ok('B → A delivered');
  else bad('B → A delivery');

  // ── 5. History survives a reconnect (i.e. it is in the database) ───────────
  sa.close();
  sb.close();
  await new Promise((r) => setTimeout(r, 400));
  const history = await json('/api/history?limit=30', {
    headers: { authorization: `Bearer ${b.token}` },
  });
  const seen = JSON.stringify(history.body);
  if (history.status === 200 && seen.includes(markerA) && seen.includes(markerB)) {
    ok('both messages readable from history after disconnect (persisted)');
  } else {
    bad('history persistence', `HTTP ${history.status}`);
  }

  // ── 6. Admin surface is not open ───────────────────────────────────────────
  const admin = await json('/api/admin/reports');
  if (admin.status === 401 || admin.status === 403) ok('admin queue requires a token', `HTTP ${admin.status}`);
  else bad('admin queue is exposed', `HTTP ${admin.status}`);

  console.log(`\n${checks - failed}/${checks} checks passed\n`);
  process.exit(failed === 0 ? 0 : 1);
} catch (err) {
  console.error(`\nABORTED: ${err.message}`);
  console.log(`\n${checks - failed}/${checks} checks passed before the abort\n`);
  process.exit(1);
}
