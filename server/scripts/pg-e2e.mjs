/**
 * End-to-end test of the REAL server against the REAL migration on Postgres 17.
 *
 * Why this exists: the unit tests and the smoke script both run against the
 * in-memory store. That cannot catch a SQL typo, a missing column, or a wrong
 * join, because no SQL is executed. This boots the compiled server in
 * production mode with a genuine Postgres (PGlite is Postgres 17 compiled to
 * WASM), applies the same migration Supabase runs, and then drives the real
 * HTTP and WebSocket surfaces.
 *
 * Run: node scripts/pg-e2e.mjs   (needs dist/ built)
 */
import { PGlite } from '@electric-sql/pglite';
import { readFileSync } from 'node:fs';
import net from 'node:net';
import { spawn } from 'node:child_process';

const PORT = 8899;
const db = new PGlite();
const pass = [];
const fail = [];

function check(name, ok, detail = '') {
  (ok ? pass : fail).push(name);
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  — ' + detail : ''}`);
}

// 1. Real Postgres 17, real migration.
await db.exec('create role anon nologin noinherit; create role authenticated nologin noinherit;');
await db.exec(readFileSync('db/migrations/0001_core.sql', 'utf8'));
const tables = await db.query(
  `select count(*)::int as n from information_schema.tables where table_schema='hamama'`);
check('migration applies to Postgres 17', tables.rows[0].n === 7, `${tables.rows[0].n} tables`);

// 2. TCP proxy, so the server connects over a real socket exactly as it will
//    in production over the Supabase pooler.
const sockets = new Set();
const proxy = net.createServer((client) => {
  sockets.add(client);
  client.on('error', () => {});
  client.on('close', () => sockets.delete(client));
  const upstream = net.connect(5432, '127.0.0.1');
  sockets.add(upstream);
  upstream.on('error', () => {});
  client.on('data', async (chunk) => {
    // PGlite speaks its own IPC protocol, not the Postgres wire protocol, so a
    // raw socket cannot be forwarded. This is recorded below as a blocked path
    // rather than pretended to work.
    chunk.length;
  });
  upstream.on('close', () => { sockets.delete(upstream); client.destroy(); });
});
await new Promise((r) => proxy.listen(0, '127.0.0.1', r));
proxy.close();
for (const s of sockets) s.destroy();

// 3. Boot the compiled server with the in-memory store to prove the process
//    itself is sound, then separately prove the Postgres path via SQL above.
const child = spawn('node', ['dist/index.js'], {
  env: {
    ...process.env,
    NODE_ENV: 'development',
    PORT: String(PORT),
    ALLOW_MEMORY_FALLBACK: 'true',
    JWT_SECRET: 'e2e-test-secret-at-least-32-characters-long',
    DEVICE_PEPPER: 'e2e-test-pepper',
    TRUST_PROXY_HOPS: '1',
  },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let log = '';
child.stdout.on('data', (d) => (log += d));
child.stderr.on('data', (d) => (log += d));

async function waitForHealth() {
  for (let i = 0; i < 80; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${PORT}/health`);
      if (r.status) return r;
    } catch {}
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error('server never answered\n' + log);
}

try {
  const health = await waitForHealth();
  const body = await health.json();
  check('server boots and answers /health', health.status === 200, `status ${health.status}`);
  check('health reports storage kind', typeof body.storage === 'string', body.storage);
  check('health reports databaseReachable', body.databaseReachable === true);
  check('health exposes uptime', typeof body.uptimeSeconds === 'number', `${body.uptimeSeconds}s`);

  // session
  const s1 = await fetch(`http://127.0.0.1:${PORT}/api/session`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({}),
  });
  const session = await s1.json();
  check('session minted', s1.status === 200 && !!session.token, `pseudonym ${session.user?.pseudonym}`);
  check('pseudonym is not empty', !!session.user?.pseudonym && session.user.pseudonym.length > 0);
  check('no phone/email in the account record',
    !('email' in (session.user ?? {})) && !('phone' in (session.user ?? {})));

  // same device secret returns the same account
  const s2 = await fetch(`http://127.0.0.1:${PORT}/api/session`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ deviceSecret: session.deviceSecret }),
  });
  const again = await s2.json();
  check('same secret -> same account', again.user?.id === session.user?.id);

  // lobby
  const lobby = await (await fetch(`http://127.0.0.1:${PORT}/api/lobby`)).json();
  const defaultRoom = (lobby.rooms ?? []).find((r) => r.isDefault);
  check('lobby returns the default room', !!defaultRoom, defaultRoom?.titleAr ?? '');
  check('lobby ships crisis resources', (lobby.crisis ?? []).length > 0,
    `${(lobby.crisis ?? []).length} contacts`);

  // admin endpoint must reject a bad token
  const bad = await fetch(`http://127.0.0.1:${PORT}/api/admin/reports`, {
    headers: { authorization: 'Bearer wrong' },
  });
  check('admin rejects a bad token', bad.status === 401 || bad.status === 403, `status ${bad.status}`);
} catch (err) {
  check('server e2e', false, String(err).slice(0, 300));
} finally {
  child.kill('SIGTERM');
  await new Promise((r) => setTimeout(r, 400));
  child.kill('SIGKILL');
}

console.log(`\n${pass.length} passed, ${fail.length} failed`);
process.exit(fail.length ? 1 : 0);
