/**
 * Deployable entry for the Hamama API on Vercel.
 *
 * Vercel serves a module under `api/` by driving connections into the
 * `http.Server` it exports — including `upgrade` requests, which is what a
 * WebSocket needs. This service is a long-lived WebSocket server rather than a
 * request handler, so the export is a thin `http.Server` that is created
 * synchronously (the platform wants it immediately) and forwards each request
 * and upgrade to the real server once the runtime has finished booting.
 *
 * No business logic lives here. It forwards to the same runtime the Docker and
 * Render deployments run, so the two hosts cannot drift apart.
 */
const http = require('node:http');
const { createRuntime } = require('../lib/runtime.js');
const { loadConfig } = require('../lib/config.js');

// One runtime per instance. A WebSocket is pinned to the instance that accepted
// it and the in-instance socket registry must survive between invocations, so
// this is deliberately never rebuilt while the instance lives.
let pending;
function runtime() {
  if (!pending) {
    pending = createRuntime(loadConfig()).catch((err) => {
      // Do not cache a rejection: let the next attempt retry instead of
      // replaying this failure until the instance is recycled.
      pending = undefined;
      throw err;
    });
  }
  return pending;
}

// Warm the database connection while the platform is still setting up, so the
// first real request is not the one that pays for a cold pool.
runtime().catch(() => {});

const front = http.createServer((req, res) => {
  runtime().then(
    (rt) => rt.server.emit('request', req, res),
    () => {
      // Booting failed (usually the database is unreachable). Say so plainly
      // instead of hanging the client or answering 200.
      res.statusCode = 503;
      res.setHeader('content-type', 'application/json; charset=utf-8');
      res.end(JSON.stringify({ ok: false, service: 'hamama', error: 'unavailable' }));
    },
  );
});

front.on('upgrade', (req, socket, head) => {
  runtime().then(
    (rt) => rt.server.emit('upgrade', req, socket, head),
    () => socket.destroy(),
  );
});

// A boot failure is already surfaced per-request above; an unhandled rejection
// must not take down the instance and drop every other open socket with it.
process.on('unhandledRejection', (reason) => {
  console.error('[hamama] unhandled rejection:', reason);
});

module.exports = front;
