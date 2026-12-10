#!/usr/bin/env node
/**
 * Two-device delivery test.
 *
 * Creates two INDEPENDENT anonymous identities (as two separate phones would),
 * connects both over WebSocket, and proves messages cross in both directions,
 * including a reply-to and a reaction.
 *
 * Run against any environment:
 *   SMOKE_BASE=https://hamama-api.onrender.com node scripts/two-device.mjs
 *
 * This is the script to run after deploying, and again from a phone on mobile
 * data, because it exercises the same path a real client does.
 */
import { WebSocket } from 'ws';

const BASE = process.env.SMOKE_BASE ?? 'http://127.0.0.1:8787';
const WS = BASE.replace(/^http/, 'ws') + '/ws';

let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'ok  ' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
  if (!ok) failures++;
};

const post = async (path, body) => {
  const res = await fetch(BASE + path, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body ?? {}),
  });
  return { status: res.status, body: await res.json().catch(() => ({})) };
};

function connect(token) {
  const ws = new WebSocket(WS, { headers: { Authorization: `Bearer ${token}` } });
  const frames = [];
  ws.on('message', (d) => frames.push(JSON.parse(d.toString())));
  return new Promise((resolve, reject) => {
    ws.on('open', () => resolve({ ws, frames }));
    ws.on('error', reject);
    setTimeout(() => reject(new Error('socket did not open')), 8000);
  });
}

const waitFor = (fn, ms = 6000) =>
  new Promise((resolve, reject) => {
    const started = Date.now();
    const tick = () => {
      const v = fn();
      if (v) return resolve(v);
      if (Date.now() - started > ms) return reject(new Error('timed out'));
      setTimeout(tick, 50);
    };
    setTimeout(tick, 50);
  });

// Two separate phones: two separate sessions, no shared secret.
const a = (await post('/api/session', {})).body;
const b = (await post('/api/session', {})).body;

check('device A got a distinct identity', !!a.user?.id && a.user.id !== b.user?.id,
  `${a.user?.pseudonym}`);
check('device B got a distinct identity', !!b.user?.id, `${b.user?.pseudonym}`);

const A = await connect(a.token);
const B = await connect(b.token);
check('both devices connected over WebSocket', A.ws.readyState === 1 && B.ws.readyState === 1);

// A -> B
A.ws.send(JSON.stringify({
  t: 'send', kind: 'text', body: 'رسالة من الجهاز الأول', clientId: crypto.randomUUID(),
}));
const seenByB = await waitFor(() =>
  B.frames.find((f) => f.t === 'message' && f.message?.body === 'رسالة من الجهاز الأول'));
check('A -> B delivered', !!seenByB, `seen by ${b.user.pseudonym}`);

// B -> A, as a reply
B.ws.send(JSON.stringify({
  t: 'send', kind: 'text', body: 'رد من الجهاز التاني',
  clientId: crypto.randomUUID(), replyTo: String(seenByB.message.id),
}));
const seenByA = await waitFor(() =>
  A.frames.find((f) => f.t === 'message' && f.message?.body === 'رد من الجهاز التاني'));
check('B -> A delivered', !!seenByA, `seen by ${a.user.pseudonym}`);
const rt = seenByA?.message?.replyTo;
check('reply-to preserved with author context',
  String(rt?.id) === String(seenByB.message.id) && !!rt?.pseudonym,
  rt ? `quotes ${rt.pseudonym}: "${String(rt.excerpt).slice(0, 18)}"` : 'no replyTo');

// reaction crosses
A.ws.send(JSON.stringify({ t: 'react', messageId: String(seenByB.message.id), emoji: '🤍' }));
const reacted = await waitFor(() =>
  B.frames.find((f) => f.t === 'message' && f.message?.id === seenByB.message.id &&
    Object.keys(f.message?.reactions ?? {}).length > 0));
check('reaction propagates', !!reacted);

// history is readable after the fact (a phone that reconnects sees it)
const hist = await fetch(`${BASE}/api/history?roomId=${encodeURIComponent(seenByB.message.roomId ?? '')}`,
  { headers: { authorization: `Bearer ${a.token}` } });
const histBody = await hist.json().catch(() => ({}));
check('history endpoint answers', hist.status === 200,
  `${(histBody.messages ?? []).length} messages`);

A.ws.close();
B.ws.close();

console.log(`\n${failures === 0 ? 'ALL TWO-DEVICE CHECKS PASSED' : failures + ' FAILED'}`);
process.exit(failures ? 1 : 0);
