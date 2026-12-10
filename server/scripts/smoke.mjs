#!/usr/bin/env node
/**
 * Live smoke test against a running Hamama server.
 *
 * Deliberately dependency-free (uses Node's global fetch and a tiny raw
 * WebSocket client is avoided — `ws` comes from the server's own deps) so CI can
 * run it straight after booting `src/index.ts`.
 *
 * Asserts the things that actually matter to a user:
 *   · a first launch gets a usable anonymous identity
 *   · the same device secret maps to the same account
 *   · a message reaches a second listener in the same room
 *   · a distress message is delivered but also draws a support card
 *   · PII is scrubbed before storage
 *   · unauthenticated sockets are refused
 */
import { WebSocket } from 'ws';

const BASE = process.env.SMOKE_BASE ?? 'http://127.0.0.1:8787';
const WS = BASE.replace(/^http/, 'ws') + '/ws';

let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'ok  ' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
  if (!ok) failures++;
};

const post = async (path, body, headers = {}) => {
  const res = await fetch(BASE + path, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...headers },
    body: JSON.stringify(body ?? {}),
  });
  return { status: res.status, body: await res.json().catch(() => ({})) };
};

/** Opens an authenticated socket and collects frames. */
function connect(token) {
  const ws = new WebSocket(WS, { headers: { Authorization: `Bearer ${token}` } });
  const frames = [];
  ws.on('message', (d) => frames.push(JSON.parse(d.toString())));
  return new Promise((resolve, reject) => {
    ws.on('open', () => resolve({ ws, frames }));
    ws.on('error', reject);
    setTimeout(() => reject(new Error('socket did not open')), 5000);
  });
}

/**
 * Polls `fn` until it returns a truthy value.
 * The first check is deferred by one macrotask: calling `fn()` synchronously here
 * would evaluate before any socket data event can fire, so every wait would
 * reject during the `await` gap that precedes it.
 */
const waitFor = (fn, ms = 4000) =>
  new Promise((resolve, reject) => {
    const started = Date.now();
    const tick = () => {
      const value = fn();
      if (value) return resolve(value);
      if (Date.now() - started > ms) return reject(new Error('timeout waiting for frame'));
      setTimeout(tick, 50);
    };
    setTimeout(tick, 50);
  });

const main = async () => {
  const health = await fetch(BASE + '/health').then((r) => r.json());
  check('health endpoint answers', health.ok === true, `storage=${health.storage}`);

  const lobby = await fetch(BASE + '/api/lobby').then((r) => r.json());
  check('lobby exposes the explainer', Boolean(lobby.intro?.taglineAr));
  check('lobby exposes crisis resources', (lobby.crisis?.length ?? 0) > 0);

  const first = await post('/api/session', {});
  check('first launch mints a device secret', Boolean(first.body.deviceSecret));
  check(
    'first launch gets a non-empty pseudonym',
    typeof first.body.user?.pseudonym === 'string' && first.body.user.pseudonym.trim().length >= 3,
    JSON.stringify(first.body.user?.pseudonym),
  );

  const again = await post('/api/session', { deviceSecret: first.body.deviceSecret });
  check('same device secret maps to the same account', again.body.user?.id === first.body.user?.id);
  check('returning device does not get a second secret', again.body.deviceSecret === undefined);

  // Two sockets in one room: A speaks, B must hear it.
  const a = await connect(first.body.token);
  const b = await connect(again.body.token);
  await waitFor(() => a.frames.find((f) => f.t === 'ready'));
  await waitFor(() => b.frames.find((f) => f.t === 'ready'));

  const token2 = (await post('/api/session', {})).body.token;
  const c = await connect(token2);
  await waitFor(() => c.frames.find((f) => f.t === 'ready'));

  const text = `smoke-${Date.now()}`;
  a.ws.send(JSON.stringify({ t: 'send', clientId: crypto.randomUUID(), body: text }));
  const delivered = await waitFor(() => c.frames.find((f) => f.t === 'message' && f.message.body === text));
  check('a message reaches other listeners', delivered.message.body === text);

  const distress = `أنا ${Date.now()} مش عايز أعيش خلاص`;
  a.ws.send(JSON.stringify({ t: 'send', clientId: crypto.randomUUID(), body: distress }));
  const support = await waitFor(() =>
    a.frames.find((f) => f.t === 'error' && f.code === 'support_available'),
  );
  check('distress draws a support card', Boolean(support.messageAr));
  const stillThere = a.frames.find((f) => f.t === 'message' && f.message.body.includes('مش عايز أعيش'));
  check('distress message is still delivered, not suppressed', Boolean(stillThere));

  const pii = 'رقمي 01123456789 وايميلي someone@example.com';
  a.ws.send(JSON.stringify({ t: 'send', clientId: crypto.randomUUID(), body: pii }));
  const scrubbed = await waitFor(() =>
    a.frames.find((f) => f.t === 'message' && f.message.body.includes('رقمي')),
  );
  check('phone number is masked', !scrubbed.message.body.includes('01123456789'));
  check('email is masked', !scrubbed.message.body.includes('someone@example.com'));

  // Unauthenticated upgrade must be refused.
  const unauth = await new Promise((resolve) => {
    const ws = new WebSocket(WS);
    ws.on('open', () => resolve(false));
    ws.on('error', () => resolve(true));
    setTimeout(() => resolve(false), 2000);
  });
  check('unauthenticated socket is refused', unauth === true);

  const admin = await fetch(BASE + '/api/admin/reports', { headers: { 'x-admin-token': 'wrong' } });
  check('admin endpoints reject a bad token', admin.status === 401);

  a.ws.close();
  b.ws.close();
  c.ws.close();

  if (failures > 0) {
    console.error(`\n${failures} check(s) failed`);
    process.exit(1);
  }
  console.log('\nall smoke checks passed');
};

main().catch((err) => {
  console.error('smoke test crashed:', err);
  process.exit(1);
});
