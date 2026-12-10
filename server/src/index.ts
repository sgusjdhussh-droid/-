/**
 * Hamama server entrypoint: Express for HTTP, ws for the room, one process.
 *
 * Boot order matters — the repository is proven healthy before we accept a single
 * socket, so a misconfigured DATABASE_URL fails loudly instead of half-working.
 */
import { createServer } from 'node:http';
import { WebSocketServer } from 'ws';
import { createApp } from './app.js';
import { bearerFrom, verifySession } from './auth.js';
import { loadConfig } from './config.js';
import { RoomHub } from './hub.js';
import { MemoryRepository } from './repository-memory.js';
import { PgRepository } from './repository-pg.js';
import type { Repository } from './repository.js';

async function buildRepository(): Promise<Repository> {
  const config = loadConfig();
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

async function main(): Promise<void> {
  const config = loadConfig();
  const repo = await buildRepository();

  let hubRef: RoomHub | null = null;
  const app = createApp({ repo, config, hub: () => hubRef });
  const server = createServer(app);

  // `handleProtocols` echoes 'hamama' so a browser client that offered
  // ['hamama', '<token>'] gets a valid handshake back.
  const wss = new WebSocketServer({
    noServer: true,
    handleProtocols: (protocols) => (protocols.has('hamama') ? 'hamama' : false),
  });
  hubRef = new RoomHub({
    repo,
    config,
    onCrisisFlag: ({ messageId, userId }) => {
      console.warn(`[safety] distress flagged on message ${messageId} by ${userId}`);
    },
  });
  hubRef.start();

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
      void hubRef!.attach(ws, userId);
    });
  });

  server.listen(config.port, '0.0.0.0', () => {
    console.log(
      `[hamama] listening on 0.0.0.0:${config.port}  (storage=${repo.kind}, ${config.isProd ? 'production' : 'development'})`,
    );
  });

  const shutdown = async (signal: string) => {
    console.log(`[hamama] ${signal} — shutting down`);
    hubRef?.stop();
    wss.close();
    server.close(() => {
      void (async () => {
        if (repo instanceof PgRepository) await repo.close();
        process.exit(0);
      })();
    });
    setTimeout(() => process.exit(1), 8000).unref();
  };
  process.on('SIGTERM', () => void shutdown('SIGTERM'));
  process.on('SIGINT', () => void shutdown('SIGINT'));
}

main().catch((err) => {
  console.error('[hamama] fatal:', err);
  process.exit(1);
});
