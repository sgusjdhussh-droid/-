/** Reads and validates environment configuration once, at boot. */
export interface Config {
  port: number;
  isProd: boolean;
  databaseUrl: string | null;
  jwtSecret: string;
  devicePepper: string;
  adminToken: string | null;
  corsOrigins: string[];
  allowMemoryFallback: boolean;
  sessionTtlDays: number;
  limits: { messagesPerMinute: number; reportsPerDay: number };
  /**
   * Express `trust proxy` setting. A managed host puts a proxy in front of the
   * process, so the socket address is never the real client. 1 means "trust the
   * first hop". Set to 0 to disable when the process is exposed directly.
   */
  trustProxy: number;
}

function int(raw: string | undefined, fallback: number): number {
  const n = Number(raw);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : fallback;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const isProd = env.NODE_ENV === 'production';
  const databaseUrl = env.DATABASE_URL?.trim() || null;

  // In production a missing database or secret is fatal. We refuse to boot into
  // a state where the anonymity promise silently degrades to in-memory storage.
  if (isProd) {
    if (!databaseUrl) throw new Error('DATABASE_URL is required in production');
    if (!env.JWT_SECRET || env.JWT_SECRET.length < 32) {
      throw new Error('JWT_SECRET must be at least 32 characters in production');
    }
    if (!env.DEVICE_PEPPER || env.DEVICE_PEPPER.length < 16) {
      throw new Error('DEVICE_PEPPER must be at least 16 characters in production');
    }
  }

  return {
    port: int(env.PORT, 8787),
    isProd,
    databaseUrl,
    // Dev-only fallbacks so `npm run dev` works with an empty .env.
    jwtSecret: env.JWT_SECRET || 'dev-only-insecure-secret-do-not-ship-this-value',
    devicePepper: env.DEVICE_PEPPER || 'dev-only-pepper',
    adminToken: env.ADMIN_TOKEN?.trim() || null,
    corsOrigins: (env.CORS_ORIGINS ?? 'http://localhost:5173')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean),
    allowMemoryFallback: env.ALLOW_MEMORY_FALLBACK !== 'false',
    sessionTtlDays: int(env.SESSION_TTL_DAYS, 30),
    trustProxy: int(env.TRUST_PROXY_HOPS, 1),
    limits: {
      messagesPerMinute: int(env.MESSAGES_PER_MINUTE, 6),
      reportsPerDay: int(env.REPORTS_PER_DAY, 20),
    },
  };
}
