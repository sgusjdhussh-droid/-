/**
 * Long-lived-container entrypoint: this process owns a port and stays up.
 *
 * Used by `npm start`, the Dockerfile and Render. A function host (Vercel) uses
 * `api/server.ts` instead, which hands the bare http.Server to the platform.
 */
import { loadConfig } from './config.js';
import { createRuntime } from './runtime.js';

async function main(): Promise<void> {
  const config = loadConfig();
  const { server, repo, close } = await createRuntime(config);

  server.listen(config.port, '0.0.0.0', () => {
    console.log(
      `[hamama] listening on 0.0.0.0:${config.port}  (storage=${repo.kind}, ${config.isProd ? 'production' : 'development'})`,
    );
  });

  const shutdown = async (signal: string) => {
    console.log(`[hamama] ${signal} — shutting down`);
    server.close(() => {
      void (async () => {
        await close();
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
