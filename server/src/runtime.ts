/**
 * Assembling the Hamama service, independent of how it is hosted.
 *
 * There are two hosts and they disagree about one thing only: who calls
 * `listen()`. A long-lived container owns its port and listens itself; a
 * function host owns the port and wants the bare `http.Server` handed back so
 * it can drive connections into it. Everything else — the repository, the HTTP
 * app, the WebSocket upgrade path — is identical, so it lives here once rather
 * than being duplicated per host and drifting apart.
 */
import { createServer, type Server } from 'node:http';
import { WebSocketServer } from 'ws';
import type { Express } from 'express';
import { createApp } from './app.js';
import { bearerFrom, verifySession } from './auth.js';
import type { Config } from './config.js';
import { RoomHub } from './hub.js';
import { MemoryRepository } from './repository-memory.js';
import { PgRepository } from './repository-pg.js';
import type { Repository } from './repository.js';

export interface HamamaRuntime {
  app: Express;
  server: Server;
  repo: Repository;
  hub: RoomHub;
  /** Releases the DB pool and stops the hub's timers. */
  close: () => Promise<void>;
}

export async function buildRepository(config: Config): Promise<Repository> {
  if (!config.databaseUrl) {
    if (!config.allowMemoryFallback) {
      throw new Error('DATABASE_URL is not set and ALLOW_MEMORY_FALLBACK=false');
    }
    console.warn(
      '[hamama] ⚠  No DATABASE_URL — running on the in-memory store.\n' +
        '         Data is lost on restart. Fine for a demo, never for production.',
    );
    const repo = new MemoryRepository();
    await repo.init();
    return repo;
  }
  const repo = new PgRepository(config.databaseUrl);
  await repo.init();
  console.log('[hamama] connected to PostgreSQL');
  return repo;
}

/**
 * Builds the whole service. Does not bind a port — the caller decides that.
 *
 * Idempotent per process: a function host may run this on a cold start, and a
 * container calls it once at boot.
 */
export async function createRuntime(config: Config): Promise<HamamaRuntime> {
  const repo = await buildRepository(config);

  let hubRef: RoomHub | null = null;
  const app = createApp({ repo, config, hub: () => hubRef });
  const server = createServer(app);

  // `handleProtocols` echoes 'hamama' so a browser client that offered
  // ['hamama', '<token>'] gets a valid handshake back.
  const wss = new WebSocketServer({
    noServer: true,
    handleProtocols: (protocols) => (protocols.has('hamama') ? 'hamama' : false),
  });

  const hub = new RoomHub({
    repo,
    config,
    onCrisisFlag: ({ messageId, userId }) => {
      console.warn(`[safety] distress flagged on message ${messageId} by ${userId}`);
    },
  });
  hubRef = hub;
  hub.start();

  /**
   * Upgrade is authenticated before a socket is handed over. Anonymous does not
   * mean unauthenticated: every socket maps to exactly one user row.
   *
   * A browser `WebSocket` cannot set request headers, so the token is accepted
   * from three places, in order of preference:
   *   1. the `Authorization: Bearer` header (native clients — Android, tools)
   *   2. `Sec-WebSocket-Protocol: hamama,<token>` (browsers, no URL leakage)
   *   3. `?token=` query param (last resort; never used by our own clients)
   */
  server.on('upgrade', (req, socket, head) => {
    const url = new URL(req.url ?? '/', `http://${req.headers.host ?? 'localhost'}`);
    if (url.pathname !== '/ws') {
      socket.destroy();
      return;
    }

    let token = bearerFrom(req.headers.authorization);
    const protoHeader = req.headers['sec-websocket-protocol'];
    const protos = (Array.isArray(protoHeader) ? protoHeader.join(',') : (protoHeader ?? ''))
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    if (!token && protos[0] === 'hamama' && protos[1]) token = protos[1];
    if (!token) token = url.searchParams.get('token') ?? undefined;

    const userId = verifySession(token, config.jwtSecret);
    if (!userId) {
      socket.write('HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n');
      socket.destroy();
      return;
    }
    // The spec requires the server to echo the chosen subprotocol, or the
    // browser closes the connection. `ws` reads its own options, so it is
    // configured with the single protocol we accept.
    wss.handleUpgrade(req, socket, head, (ws) => {
      void hub.attach(ws, userId);
    });
  });

  const close = async () => {
    hub.stop();
    wss.close();
    if (repo.kind === 'postgres') await (repo as PgRepository).close();
  };

  return { app, server, repo, hub, close };
}
