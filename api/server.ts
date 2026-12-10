/**
 * Function-host entrypoint (Vercel).
 *
 * Vercel drives connections into an exported `http.Server` instead of letting
 * the app bind a port, so this file only assembles the runtime and exports the
 * server. It imports the *compiled* server (server/dist) so the platform does
 * not need any special TypeScript resolution for a cross-directory import;
 * `vercel.json` builds that first.
 *
 * The HTTP app and the WebSocket upgrade handler are the same code the
 * container entrypoint uses — see server/src/runtime.ts — so the two hosts
 * cannot drift apart.
 *
 * The runtime is cached across invocations on purpose: a WebSocket is pinned to
 * the function instance that accepted it, and the socket registry has to
 * survive between requests for a room to work at all.
 */
import type { Server } from 'node:http';
import { loadConfig } from '../server/dist/config.js';
import { createRuntime, type HamamaRuntime } from '../server/dist/runtime.js';

declare global {
  // eslint-disable-next-line no-var
  var __hamama: Promise<HamamaRuntime> | undefined;
}

function runtime(): Promise<HamamaRuntime> {
  globalThis.__hamama ??= createRuntime(loadConfig()).catch((err: unknown) => {
    // Drop the rejected promise so the next invocation retries instead of
    // replaying this failure forever.
    globalThis.__hamama = undefined;
    throw err;
  });
  return globalThis.__hamama;
}

const rt = await runtime();
const server: Server = rt.server;

export default server;
