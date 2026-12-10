/**
 * HTTP surface. Deliberately small: the room lives on the socket, HTTP exists for
 * the few things that must survive a reload — getting an identity, handing back
 * the lobby copy, and the admin moderation queue.
 */
import express, { type NextFunction, type Request, type Response } from 'express';
import cors from 'cors';
import type { Config } from './config.js';
import { bearerFrom, signSession, verifySession } from './auth.js';
import {
  avatarSeedFrom,
  generatePseudonym,
  hashDeviceSecret,
  newDeviceSecret,
  sanitizePseudonym,
} from './identity.js';
import { LIMITS } from './protocol.js';
import type { Repository } from './repository.js';
import type { RoomHub } from './hub.js';
import { detectCrisis } from './safety.js';

export interface AppDeps {
  repo: Repository;
  config: Config;
  hub: () => RoomHub | null;
}

export function createApp(deps: AppDeps): express.Express {
  const { repo, config } = deps;
  const app = express();
  app.disable('x-powered-by');

  // Behind a managed host (Render, Fly, Railway, Vercel) every request arrives
  // from the platform's proxy. Without this, Express sees the proxy's address as
  // the client for everyone, which makes per-IP behaviour meaningless and would
  // let one abuser's traffic be attributed to the whole platform.
  app.set('trust proxy', config.trustProxy);

  app.use(express.json({ limit: '64kb' }));
  app.use(
    cors({
      origin(origin, cb) {
        // Same-origin/no-origin (mobile clients, curl) is always allowed; the
        // browser is the only thing that can be abused cross-site.
        if (!origin || config.corsOrigins.includes(origin)) return cb(null, true);
        return cb(null, false);
      },
      credentials: true,
    }),
  );

  /** Basic hardening headers; the app is behind Vercel in production anyway. */
  app.use((_req, res, next) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Referrer-Policy', 'no-referrer');
    res.setHeader('Cache-Control', 'no-store');
    next();
  });

  /**
   * Health check.
   *
   * A health endpoint that returns 200 while the database is unreachable is
   * worse than none: every uptime monitor and deploy gate reads it as healthy.
   * So an unreachable database is a 503, and `ok` is false.
   *
   * In production, storage must be `postgres`. The in-memory store is reachable
   * by definition and would otherwise report a green check while losing every
   * message on restart, so it fails the check in production too.
   */
  app.get('/health', async (_req, res) => {
    let db = false;
    let dbError: string | null = null;
    try {
      await repo.init();
      db = true;
    } catch (err) {
      db = false;
      dbError = err instanceof Error ? err.message : String(err);
    }

    const storageOk = !config.isProd || repo.kind === 'postgres';
    const healthy = db && storageOk;

    res.status(healthy ? 200 : 503).json({
      ok: healthy,
      service: 'hamama',
      version: '0.1.0',
      storage: repo.kind,
      databaseReachable: db,
      ...(dbError ? { databaseError: dbError } : {}),
      ...(storageOk ? {} : { storageError: 'production requires the postgres store' }),
      onlineNow: deps.hub()?.onlineCount() ?? 0,
      uptimeSeconds: Math.round(process.uptime()),
      time: new Date().toISOString(),
    });
  });

  /**
   * POST /api/session
   * Body: { deviceSecret?: string, pseudonym?: string }
   *
   * First call: omit deviceSecret → we mint one and return it ONCE. The client
   * must persist it in Keychain/Keystore (Android) or localStorage (web demo).
   * Calling again with the same secret returns the same anonymous account.
   */
  app.post('/api/session', async (req, res) => {
    const body = (req.body ?? {}) as { deviceSecret?: unknown; pseudonym?: unknown };
    let secret = typeof body.deviceSecret === 'string' ? body.deviceSecret.trim() : '';
    let minted = false;

    if (!secret) {
      secret = newDeviceSecret();
      minted = true;
    } else if (!/^[A-Za-z0-9_-]{20,128}$/.test(secret)) {
      res.status(400).json({ error: 'bad_device_secret' });
      return;
    }

    const desired =
      typeof body.pseudonym === 'string'
        ? sanitizePseudonym(body.pseudonym, LIMITS.pseudonymMin, LIMITS.pseudonymMax)
        : null;
    if (body.pseudonym && !desired) {
      res.status(400).json({ error: 'bad_pseudonym' });
      return;
    }

    const deviceHash = hashDeviceSecret(secret, config.devicePepper);
    // The display name is only used when this device is seen for the first time;
    // `upsertUser` keeps the stored name for a returning device. It must never be
    // blank, so an unnamed first contact gets a generated pseudonym.
    const firstContactName = desired ?? generatePseudonym();
    const user = await repo.upsertUser({
      deviceHash,
      pseudonym: firstContactName,
      avatarSeed: avatarSeedFrom(deviceHash),
    });

    const token = signSession(user.id, config.jwtSecret, config.sessionTtlDays);
    res.json({
      token,
      user,
      /** Present only the first time; the client must store it and never log it. */
      deviceSecret: minted ? secret : undefined,
      storage: repo.kind,
    });
  });

  /** GET /api/lobby — the onboarding copy shown before anyone enters the room. */
  app.get('/api/lobby', async (_req, res) => {
    const [rooms, crisis] = await Promise.all([repo.listRooms(), repo.crisisResources(null)]);
    res.json({
      rooms,
      crisis,
      /** Rendered as the first-run explainer. Kept server-side so it can change
       *  without shipping a store update. */
      intro: {
        titleAr: 'حمامة',
        taglineAr: 'مكان تتكلم فيه من غير ما حد يعرف مين انت.',
        stepsAr: [
          'مفيش اسم ولا رقم ولا إيميل. انت اسم مستعار بس، وتقدر تغيّره وقت ما تحب.',
          'في مكان واحد مفتوح للكل. اللي بتحسه بتقوله، والباقي يسمعك ويساعدك.',
          'مافيش تسجيل، مافيش أرشيف شخصي. اللي بترسله بيوصل للغرفة بس.',
          'لو حسيت إن الوضع خطر على نفسك، في أرقام مساعدة جوه التطبيق. اطلبها.',
        ],
        rulesAr: [
          'ممنوع أي بيانات شخصية: أرقام، إيميلات، حسابات.',
          'ممنوع التنمر أو التهديد. البلاغات بتوصلنا ونراجعها.',
          'الحد الأدنى للعمر: 15 سنة.',
        ],
      },
    });
  });

  /** GET /api/history?afterId=&limit= */
  app.get('/api/history', async (req, res) => {
    const room = await repo.defaultRoom();
    const limit = Math.min(Number(req.query.limit) || LIMITS.historyPage, 200);
    const afterId = typeof req.query.afterId === 'string' ? req.query.afterId : undefined;
    if (afterId && !/^\d{1,19}$/.test(afterId)) {
      res.status(400).json({ error: 'bad_after_id' });
      return;
    }
    const result = await repo.history(room.id, { afterId, limit });
    res.json(result);
  });

  /** POST /api/check — client-side "is this a crisis message?" preview.
   *  Used by the composer to show gentle support before sending. */
  app.post('/api/check', (req, res) => {
    const text = typeof (req.body as { text?: unknown })?.text === 'string' ? (req.body as { text: string }).text : '';
    const signal = detectCrisis(text);
    res.json({ crisis: signal.crisis, urgent: signal.urgent });
  });

  /* ── Admin ───────────────────────────────────────────────────────────────── */

  const requireAdmin = (req: Request, res: Response, next: NextFunction) => {
    // Two ways in: the static admin token (ops), or a session whose user is an
    // admin — the column does not exist yet, so today it is token-only.
    const provided = req.header('x-admin-token') ?? '';
    if (!config.adminToken || provided !== config.adminToken) {
      res.status(401).json({ error: 'admin_required' });
      return;
    }
    next();
  };

  app.get('/api/admin/reports', requireAdmin, async (req, res) => {
    const status = (req.query.status as string) || 'open';
    const allowed = ['open', 'reviewing', 'actioned', 'dismissed', 'all'];
    if (!allowed.includes(status)) {
      res.status(400).json({ error: 'bad_status' });
      return;
    }
    const reports = await repo.listReports(status as never, 200);
    res.json({ reports });
  });

  app.post('/api/admin/reports/:id', requireAdmin, async (req, res) => {
    const body = (req.body ?? {}) as { status?: string };
    const allowed = ['open', 'reviewing', 'actioned', 'dismissed'];
    if (!body.status || !allowed.includes(body.status)) {
      res.status(400).json({ error: 'bad_status' });
      return;
    }
    await repo.setReportStatus(req.params.id!, body.status as never);
    res.json({ ok: true });
  });

  app.post('/api/admin/messages/:id/:action', requireAdmin, async (req, res) => {
    const action = req.params.action;
    if (action !== 'hide' && action !== 'restore' && action !== 'remove') {
      res.status(400).json({ error: 'bad_action' });
      return;
    }
    const next = action === 'hide' ? 'hidden' : action === 'restore' ? 'visible' : 'removed';
    await repo.setModeration(req.params.id!, next);
    deps.hub()?.broadcast({ t: 'message:removed', id: req.params.id!, moderation: next });
    res.json({ ok: true, moderation: next });
  });

  app.post('/api/admin/ban', requireAdmin, async (req, res) => {
    const body = (req.body ?? {}) as { userId?: string; banned?: boolean; reason?: string };
    if (!body.userId || typeof body.banned !== 'boolean') {
      res.status(400).json({ error: 'bad_request' });
      return;
    }
    await repo.setBan(body.userId, body.banned, body.reason);
    res.json({ ok: true });
  });

  /** Requires a session token; returns just the caller's own profile. */
  app.get('/api/me', async (req, res) => {
    const userId = verifySession(bearerFrom(req.headers.authorization), config.jwtSecret);
    if (!userId) {
      res.status(401).json({ error: 'unauthenticated' });
      return;
    }
    const user = await repo.getUser(userId);
    if (!user) {
      res.status(404).json({ error: 'not_found' });
      return;
    }
    res.json({ user });
  });

  app.use((_req, res) => res.status(404).json({ error: 'not_found' }));

  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  app.use((err: Error, _req: Request, res: Response, _next: NextFunction) => {
    console.error('[http] unhandled', err);
    res.status(500).json({ error: 'server_error' });
  });

  return app;
}
