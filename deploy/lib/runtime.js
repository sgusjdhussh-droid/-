"use strict";
var __create = Object.create;
var __defProp = Object.defineProperty;
var __getOwnPropDesc = Object.getOwnPropertyDescriptor;
var __getOwnPropNames = Object.getOwnPropertyNames;
var __getProtoOf = Object.getPrototypeOf;
var __hasOwnProp = Object.prototype.hasOwnProperty;
var __export = (target, all) => {
  for (var name in all)
    __defProp(target, name, { get: all[name], enumerable: true });
};
var __copyProps = (to, from, except, desc) => {
  if (from && typeof from === "object" || typeof from === "function") {
    for (let key of __getOwnPropNames(from))
      if (!__hasOwnProp.call(to, key) && key !== except)
        __defProp(to, key, { get: () => from[key], enumerable: !(desc = __getOwnPropDesc(from, key)) || desc.enumerable });
  }
  return to;
};
var __toESM = (mod, isNodeMode, target) => (target = mod != null ? __create(__getProtoOf(mod)) : {}, __copyProps(
  // If the importer is in node compatibility mode or this is not an ESM
  // file that has been converted to a CommonJS file using a Babel-
  // compatible transform (i.e. "__esModule" has not been set), then set
  // "default" to the CommonJS "module.exports" for node compatibility.
  isNodeMode || !mod || !mod.__esModule ? __defProp(target, "default", { value: mod, enumerable: true }) : target,
  mod
));
var __toCommonJS = (mod) => __copyProps(__defProp({}, "__esModule", { value: true }), mod);

// src/runtime.ts
var runtime_exports = {};
__export(runtime_exports, {
  buildRepository: () => buildRepository,
  createRuntime: () => createRuntime
});
module.exports = __toCommonJS(runtime_exports);
var import_node_http = require("node:http");
var import_ws2 = require("ws");

// src/app.ts
var import_express = __toESM(require("express"), 1);
var import_cors = __toESM(require("cors"), 1);

// src/auth.ts
var import_jsonwebtoken = __toESM(require("jsonwebtoken"), 1);
function signSession(userId, secret, ttlDays) {
  return import_jsonwebtoken.default.sign({ sub: userId }, secret, {
    expiresIn: `${ttlDays}d`,
    issuer: "hamama",
    audience: "hamama-client"
  });
}
function verifySession(token, secret) {
  if (!token) return null;
  try {
    const payload = import_jsonwebtoken.default.verify(token, secret, {
      issuer: "hamama",
      audience: "hamama-client"
    });
    if (typeof payload === "string" || !payload.sub) return null;
    return String(payload.sub);
  } catch {
    return null;
  }
}
function bearerFrom(header) {
  const raw = Array.isArray(header) ? header[0] : header;
  if (!raw) return void 0;
  const match = /^Bearer\s+(.+)$/i.exec(raw.trim());
  return match?.[1];
}

// src/identity.ts
var import_node_crypto = require("node:crypto");
var PSEUDONYM_A = [
  "\u0646\u062C\u0645\u0629",
  "\u063A\u064A\u0648\u0645",
  "\u0641\u0642\u0645\u0629",
  "\u0628\u0639\u0648\u0636\u0629",
  "\u0646\u0633\u0631",
  "\u0635\u0642\u0631",
  "\u0644\u0627\u0645\u0627",
  "\u0638\u0628\u064A",
  "\u0632\u0631\u0642\u0627\u0621",
  "\u0642\u0645\u0631",
  "\u0634\u0645\u0633",
  "\u0646\u062C\u064A\u0644",
  "\u0632\u0647\u0631\u0629",
  "\u0646\u062E\u0644\u0629",
  "\u064A\u0645\u0627\u0645\u0629",
  "\u062D\u0645\u0627\u0645\u0629"
];
var PSEUDONYM_B = [
  "\u0647\u0627\u062F\u064A\u0629",
  "\u062E\u0641\u064A\u0641\u0629",
  "\u0635\u0628\u0627\u062D\u064A\u0629",
  "\u0633\u0627\u0643\u0646\u0629",
  "\u0635\u063A\u064A\u0631\u0629",
  "\u0628\u062D\u0631\u064A\u0629",
  "\u062C\u0628\u0644\u064A\u0629",
  "\u0644\u064A\u0644\u064A\u0629",
  "\u062F\u0627\u0641\u0626\u0629",
  "\u0631\u0642\u064A\u0642\u0629",
  "\u0633\u0631\u064A\u0639\u0629",
  "\u0641\u0636\u064A\u0629",
  "\u0630\u0647\u0628\u064A\u0629",
  "\u0628\u064A\u0636\u0627\u0621",
  "\u062E\u0636\u0631\u0627\u0621",
  "\u0648\u0631\u062F\u064A\u0629"
];
function generatePseudonym() {
  const a = PSEUDONYM_A[(0, import_node_crypto.randomInt)(PSEUDONYM_A.length)];
  const b = PSEUDONYM_B[(0, import_node_crypto.randomInt)(PSEUDONYM_B.length)];
  return `${a} ${b}`;
}
function sanitizePseudonym(raw, min, max) {
  const value = raw.replace(/[\u0000-\u001F\u007F\u200B-\u200F\u202A-\u202E]/g, "").replace(/\s+/g, " ").trim();
  if (value.length < min || value.length > max) return null;
  if (/https?:|www\.|@[A-Za-z0-9_]{2,}/i.test(value)) return null;
  return value;
}
function newDeviceSecret() {
  return (0, import_node_crypto.randomBytes)(32).toString("base64url");
}
function hashDeviceSecret(secret, pepper) {
  return (0, import_node_crypto.createHash)("sha256").update(pepper).update(":").update(secret).digest("hex");
}
function avatarSeedFrom(hash) {
  return parseInt(hash.slice(0, 8), 16) % 1e3;
}

// src/protocol.ts
var LIMITS = {
  bodyMax: 2e3,
  pseudonymMin: 3,
  pseudonymMax: 24,
  messagePerMinute: 6,
  reportsPerDay: 20,
  historyPage: 80
};

// src/safety.ts
var CRISIS_PATTERNS = [
  // MSA / formal
  /انتحار|أنتحر|الانتحار|أنهي حياتي|أنهي حيا(?:ت|ة)ي|مش عايز أعيش|لا أريد العيش/,
  // Egyptian
  /هقتل نفسي|هأنهي حياتي|عايز أموت|مش قادر أكمل|مفيش فايدة من حياتي|خلصت خلاص/,
  // Gulf / Levant
  /بدي أموت|بده يموت|أريد أن أموت|بموت من جوا|ما بتحمل الحياة|تعبت من الحياة/,
  // Arabizi
  /(?:3awez|3ayez|badde|bade) (?:amout|amoot)|(?:mosh|mesh) (?:3ayesh|3aish)|kill my ?self|suicidal?/i,
  // Indirect but high-signal
  /مش هتفرق لو اختفيت|حد هيحس لو مشيت|أخر مرة تكلم(?:ي|وا) معايا/
];
var URGENT_PATTERNS = [/الليلة|دلوقتي|حالاً|حالا|النهاردة|now|tonight/i];
function detectCrisis(text) {
  if (!text) return { crisis: false, urgent: false, matches: [] };
  const matches = [];
  for (const [i, re] of CRISIS_PATTERNS.entries()) {
    if (re.test(text)) matches.push(`crisis:${i}`);
  }
  const urgent = matches.length > 0 && URGENT_PATTERNS.some((re) => re.test(text));
  return { crisis: matches.length > 0, urgent, matches };
}
function autoFlagForReview(signal) {
  if (signal.urgent) return "self_harm";
  if (signal.crisis) return "self_harm";
  return null;
}
var RateLimiter = class {
  constructor(limit, windowMs) {
    this.limit = limit;
    this.windowMs = windowMs;
  }
  limit;
  windowMs;
  hits = /* @__PURE__ */ new Map();
  /** Records a hit. Returns 0 when allowed, else seconds until the next slot. */
  take(key, now = Date.now()) {
    const cutoff = now - this.windowMs;
    const list = (this.hits.get(key) ?? []).filter((t) => t > cutoff);
    if (list.length >= this.limit) {
      const oldest = list[0];
      this.hits.set(key, list);
      return Math.max(1, Math.ceil((oldest + this.windowMs - now) / 1e3));
    }
    list.push(now);
    this.hits.set(key, list);
    return 0;
  }
  /** Frees memory for users who left. */
  prune(now = Date.now()) {
    const cutoff = now - this.windowMs;
    for (const [key, list] of this.hits) {
      const kept = list.filter((t) => t > cutoff);
      if (kept.length === 0) this.hits.delete(key);
      else this.hits.set(key, kept);
    }
  }
};
function scrubPII(text) {
  return text.replace(/(?<![\w-])\+?\d(?:[\s-]?\d){9,14}(?![\w-])/g, "\u2022\u2022\u2022\u2022\u2022").replace(/[\w.+-]+@[\w-]+\.[\w.]{2,}/g, "\u2022\u2022\u2022@\u2022\u2022\u2022");
}

// src/app.ts
function createApp(deps) {
  const { repo, config } = deps;
  const app = (0, import_express.default)();
  app.disable("x-powered-by");
  app.set("trust proxy", config.trustProxy);
  app.use(import_express.default.json({ limit: "64kb" }));
  app.use(
    (0, import_cors.default)({
      origin(origin, cb) {
        if (!origin || config.corsOrigins.includes(origin)) return cb(null, true);
        return cb(null, false);
      },
      credentials: true
    })
  );
  app.use((_req, res, next) => {
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("Referrer-Policy", "no-referrer");
    res.setHeader("Cache-Control", "no-store");
    next();
  });
  app.get("/health", async (_req, res) => {
    let db = false;
    let dbError = null;
    try {
      await repo.init();
      db = true;
    } catch (err) {
      db = false;
      dbError = err instanceof Error ? err.message : String(err);
    }
    const storageOk = !config.isProd || repo.kind === "postgres";
    const healthy = db && storageOk;
    res.status(healthy ? 200 : 503).json({
      ok: healthy,
      service: "hamama",
      version: "0.1.0",
      storage: repo.kind,
      databaseReachable: db,
      ...dbError ? { databaseError: dbError } : {},
      ...storageOk ? {} : { storageError: "production requires the postgres store" },
      onlineNow: deps.hub()?.onlineCount() ?? 0,
      uptimeSeconds: Math.round(process.uptime()),
      time: (/* @__PURE__ */ new Date()).toISOString()
    });
  });
  app.post("/api/session", async (req, res) => {
    const body = req.body ?? {};
    let secret = typeof body.deviceSecret === "string" ? body.deviceSecret.trim() : "";
    let minted = false;
    if (!secret) {
      secret = newDeviceSecret();
      minted = true;
    } else if (!/^[A-Za-z0-9_-]{20,128}$/.test(secret)) {
      res.status(400).json({ error: "bad_device_secret" });
      return;
    }
    const desired = typeof body.pseudonym === "string" ? sanitizePseudonym(body.pseudonym, LIMITS.pseudonymMin, LIMITS.pseudonymMax) : null;
    if (body.pseudonym && !desired) {
      res.status(400).json({ error: "bad_pseudonym" });
      return;
    }
    const deviceHash = hashDeviceSecret(secret, config.devicePepper);
    const firstContactName = desired ?? generatePseudonym();
    const user = await repo.upsertUser({
      deviceHash,
      pseudonym: firstContactName,
      avatarSeed: avatarSeedFrom(deviceHash)
    });
    const token = signSession(user.id, config.jwtSecret, config.sessionTtlDays);
    res.json({
      token,
      user,
      /** Present only the first time; the client must store it and never log it. */
      deviceSecret: minted ? secret : void 0,
      storage: repo.kind
    });
  });
  app.get("/api/lobby", async (_req, res) => {
    const [rooms, crisis] = await Promise.all([repo.listRooms(), repo.crisisResources(null)]);
    res.json({
      rooms,
      crisis,
      /** Rendered as the first-run explainer. Kept server-side so it can change
       *  without shipping a store update. */
      intro: {
        titleAr: "\u062D\u0645\u0627\u0645\u0629",
        taglineAr: "\u0645\u0643\u0627\u0646 \u062A\u062A\u0643\u0644\u0645 \u0641\u064A\u0647 \u0645\u0646 \u063A\u064A\u0631 \u0645\u0627 \u062D\u062F \u064A\u0639\u0631\u0641 \u0645\u064A\u0646 \u0627\u0646\u062A.",
        stepsAr: [
          "\u0645\u0641\u064A\u0634 \u0627\u0633\u0645 \u0648\u0644\u0627 \u0631\u0642\u0645 \u0648\u0644\u0627 \u0625\u064A\u0645\u064A\u0644. \u0627\u0646\u062A \u0627\u0633\u0645 \u0645\u0633\u062A\u0639\u0627\u0631 \u0628\u0633\u060C \u0648\u062A\u0642\u062F\u0631 \u062A\u063A\u064A\u0651\u0631\u0647 \u0648\u0642\u062A \u0645\u0627 \u062A\u062D\u0628.",
          "\u0641\u064A \u0645\u0643\u0627\u0646 \u0648\u0627\u062D\u062F \u0645\u0641\u062A\u0648\u062D \u0644\u0644\u0643\u0644. \u0627\u0644\u0644\u064A \u0628\u062A\u062D\u0633\u0647 \u0628\u062A\u0642\u0648\u0644\u0647\u060C \u0648\u0627\u0644\u0628\u0627\u0642\u064A \u064A\u0633\u0645\u0639\u0643 \u0648\u064A\u0633\u0627\u0639\u062F\u0643.",
          "\u0645\u0627\u0641\u064A\u0634 \u062A\u0633\u062C\u064A\u0644\u060C \u0645\u0627\u0641\u064A\u0634 \u0623\u0631\u0634\u064A\u0641 \u0634\u062E\u0635\u064A. \u0627\u0644\u0644\u064A \u0628\u062A\u0631\u0633\u0644\u0647 \u0628\u064A\u0648\u0635\u0644 \u0644\u0644\u063A\u0631\u0641\u0629 \u0628\u0633.",
          "\u0644\u0648 \u062D\u0633\u064A\u062A \u0625\u0646 \u0627\u0644\u0648\u0636\u0639 \u062E\u0637\u0631 \u0639\u0644\u0649 \u0646\u0641\u0633\u0643\u060C \u0641\u064A \u0623\u0631\u0642\u0627\u0645 \u0645\u0633\u0627\u0639\u062F\u0629 \u062C\u0648\u0647 \u0627\u0644\u062A\u0637\u0628\u064A\u0642. \u0627\u0637\u0644\u0628\u0647\u0627."
        ],
        rulesAr: [
          "\u0645\u0645\u0646\u0648\u0639 \u0623\u064A \u0628\u064A\u0627\u0646\u0627\u062A \u0634\u062E\u0635\u064A\u0629: \u0623\u0631\u0642\u0627\u0645\u060C \u0625\u064A\u0645\u064A\u0644\u0627\u062A\u060C \u062D\u0633\u0627\u0628\u0627\u062A.",
          "\u0645\u0645\u0646\u0648\u0639 \u0627\u0644\u062A\u0646\u0645\u0631 \u0623\u0648 \u0627\u0644\u062A\u0647\u062F\u064A\u062F. \u0627\u0644\u0628\u0644\u0627\u063A\u0627\u062A \u0628\u062A\u0648\u0635\u0644\u0646\u0627 \u0648\u0646\u0631\u0627\u062C\u0639\u0647\u0627.",
          "\u0627\u0644\u062D\u062F \u0627\u0644\u0623\u062F\u0646\u0649 \u0644\u0644\u0639\u0645\u0631: 15 \u0633\u0646\u0629."
        ]
      }
    });
  });
  app.get("/api/history", async (req, res) => {
    const room = await repo.defaultRoom();
    const limit = Math.min(Number(req.query.limit) || LIMITS.historyPage, 200);
    const afterId = typeof req.query.afterId === "string" ? req.query.afterId : void 0;
    if (afterId && !/^\d{1,19}$/.test(afterId)) {
      res.status(400).json({ error: "bad_after_id" });
      return;
    }
    const result = await repo.history(room.id, { afterId, limit });
    res.json(result);
  });
  app.post("/api/check", (req, res) => {
    const text = typeof req.body?.text === "string" ? req.body.text : "";
    const signal = detectCrisis(text);
    res.json({ crisis: signal.crisis, urgent: signal.urgent });
  });
  const requireAdmin = (req, res, next) => {
    const provided = req.header("x-admin-token") ?? "";
    if (!config.adminToken || provided !== config.adminToken) {
      res.status(401).json({ error: "admin_required" });
      return;
    }
    next();
  };
  app.get("/api/admin/reports", requireAdmin, async (req, res) => {
    const status = req.query.status || "open";
    const allowed = ["open", "reviewing", "actioned", "dismissed", "all"];
    if (!allowed.includes(status)) {
      res.status(400).json({ error: "bad_status" });
      return;
    }
    const reports = await repo.listReports(status, 200);
    res.json({ reports });
  });
  app.post("/api/admin/reports/:id", requireAdmin, async (req, res) => {
    const body = req.body ?? {};
    const allowed = ["open", "reviewing", "actioned", "dismissed"];
    if (!body.status || !allowed.includes(body.status)) {
      res.status(400).json({ error: "bad_status" });
      return;
    }
    await repo.setReportStatus(req.params.id, body.status);
    res.json({ ok: true });
  });
  app.post("/api/admin/messages/:id/:action", requireAdmin, async (req, res) => {
    const action = req.params.action;
    if (action !== "hide" && action !== "restore" && action !== "remove") {
      res.status(400).json({ error: "bad_action" });
      return;
    }
    const next = action === "hide" ? "hidden" : action === "restore" ? "visible" : "removed";
    await repo.setModeration(req.params.id, next);
    deps.hub()?.broadcast({ t: "message:removed", id: req.params.id, moderation: next });
    res.json({ ok: true, moderation: next });
  });
  app.post("/api/admin/ban", requireAdmin, async (req, res) => {
    const body = req.body ?? {};
    if (!body.userId || typeof body.banned !== "boolean") {
      res.status(400).json({ error: "bad_request" });
      return;
    }
    await repo.setBan(body.userId, body.banned, body.reason);
    res.json({ ok: true });
  });
  app.get("/api/me", async (req, res) => {
    const userId = verifySession(bearerFrom(req.headers.authorization), config.jwtSecret);
    if (!userId) {
      res.status(401).json({ error: "unauthenticated" });
      return;
    }
    const user = await repo.getUser(userId);
    if (!user) {
      res.status(404).json({ error: "not_found" });
      return;
    }
    res.json({ user });
  });
  app.use((_req, res) => res.status(404).json({ error: "not_found" }));
  app.use((err, _req, res, _next) => {
    console.error("[http] unhandled", err);
    res.status(500).json({ error: "server_error" });
  });
  return app;
}

// src/hub.ts
var import_ws = require("ws");
var RoomHub = class {
  constructor(deps) {
    this.deps = deps;
    this.limiter = new RateLimiter(LIMITS.messagePerMinute, 6e4);
  }
  deps;
  conns = /* @__PURE__ */ new Map();
  byUser = /* @__PURE__ */ new Map();
  limiter;
  heartbeat = null;
  /* ── lifecycle ───────────────────────────────────────────────────────────── */
  start() {
    this.heartbeat = setInterval(() => {
      for (const conn of this.conns.values()) {
        if (!conn.alive) {
          conn.ws.terminate();
          continue;
        }
        conn.alive = false;
        try {
          conn.ws.ping();
        } catch {
          conn.ws.terminate();
        }
      }
      this.limiter.prune();
    }, 3e4);
  }
  stop() {
    if (this.heartbeat) clearInterval(this.heartbeat);
    this.heartbeat = null;
  }
  onlineCount() {
    return this.conns.size;
  }
  /* ── connection ──────────────────────────────────────────────────────────── */
  async attach(ws, userId) {
    const user = await this.deps.repo.getUser(userId);
    if (!user) {
      this.send(ws, { t: "error", code: "unknown_user", messageAr: "\u0627\u0644\u062C\u0644\u0633\u0629 \u0627\u0646\u062A\u0647\u062A\u060C \u0627\u0641\u062A\u062D \u0627\u0644\u062A\u0637\u0628\u064A\u0642 \u062A\u0627\u0646\u064A." });
      ws.close(4001, "unknown user");
      return;
    }
    const room = await this.deps.repo.defaultRoom();
    const conn = { ws, user, roomId: room.id, typing: false, alive: true };
    this.conns.set(ws, conn);
    const set = this.byUser.get(user.id) ?? /* @__PURE__ */ new Set();
    set.add(ws);
    this.byUser.set(user.id, set);
    ws.on("pong", () => {
      conn.alive = true;
    });
    ws.on("message", (data) => void this.onFrame(conn, data.toString()));
    ws.on("close", () => this.detach(ws));
    ws.on("error", () => this.detach(ws));
    const crisis = await this.deps.repo.crisisResources(null);
    this.send(ws, {
      t: "ready",
      me: user,
      room,
      onlineCount: this.conns.size,
      crisis
    });
    void this.deps.repo.touchUser(user.id);
    this.broadcastPresence();
  }
  detach(ws) {
    const conn = this.conns.get(ws);
    if (!conn) return;
    this.conns.delete(ws);
    const set = this.byUser.get(conn.user.id);
    set?.delete(ws);
    if (set && set.size === 0) this.byUser.delete(conn.user.id);
    if (conn.typing) this.broadcast({ t: "typing", userId: conn.user.id, pseudonym: conn.user.pseudonym, typing: false }, ws);
    this.broadcastPresence();
  }
  /* ── frames ──────────────────────────────────────────────────────────────── */
  async onFrame(conn, raw) {
    let frame;
    try {
      frame = JSON.parse(raw);
    } catch {
      this.send(conn.ws, { t: "error", code: "bad_json", messageAr: "\u0631\u0633\u0627\u0644\u0629 \u063A\u064A\u0631 \u0645\u0641\u0647\u0648\u0645\u0629." });
      return;
    }
    const banned = await this.isBanned(conn.user.id);
    if (banned && frame.t !== "join") {
      this.send(conn.ws, { t: "error", code: "banned", messageAr: "\u062A\u0645 \u0625\u064A\u0642\u0627\u0641 \u062D\u0633\u0627\u0628\u0643." });
      return;
    }
    try {
      switch (frame.t) {
        case "join":
          return await this.onJoin(conn, frame.afterId);
        case "send":
          return await this.onSend(conn, frame);
        case "react":
          return await this.onReact(conn, frame);
        case "typing":
          return this.onTyping(conn, frame.typing);
        case "report":
          return await this.onReport(conn, frame);
        case "rotate":
          return await this.onRotate(conn, frame.pseudonym);
        case "rtc:offer":
        case "rtc:answer":
        case "rtc:ice":
          return this.onRtc(conn, frame);
        default:
          this.send(conn.ws, { t: "error", code: "unknown_frame", messageAr: "\u0637\u0644\u0628 \u063A\u064A\u0631 \u0645\u0639\u0631\u0648\u0641." });
      }
    } catch (err) {
      console.error("[hub] frame failed", frame.t, err);
      this.send(conn.ws, { t: "error", code: "server_error", messageAr: "\u062D\u0635\u0644 \u062E\u0637\u0623\u060C \u062C\u0631\u0651\u0628 \u062A\u0627\u0646\u064A." });
    }
  }
  async onJoin(conn, afterId) {
    const { messages, truncated } = await this.deps.repo.history(conn.roomId, {
      afterId,
      limit: LIMITS.historyPage
    });
    const mine = messages.map((m) => ({
      ...m,
      reactions: m.reactions.map((r) => ({ ...r, mine: false }))
    }));
    this.send(conn.ws, { t: "history", messages: mine, truncated });
  }
  async onSend(conn, frame) {
    const raw = typeof frame.body === "string" ? frame.body : "";
    const body = scrubPII(raw).trim();
    if (!body) {
      this.send(conn.ws, { t: "error", code: "empty", messageAr: "\u0627\u0643\u062A\u0628 \u062D\u0627\u062C\u0629 \u0627\u0644\u0623\u0648\u0644." });
      return;
    }
    if (body.length > LIMITS.bodyMax) {
      this.send(conn.ws, {
        t: "error",
        code: "too_long",
        messageAr: `\u0627\u0644\u0631\u0633\u0627\u0644\u0629 \u0637\u0648\u064A\u0644\u0629 \u0623\u0648\u064A (\u0627\u0644\u062D\u062F ${LIMITS.bodyMax} \u062D\u0631\u0641).`
      });
      return;
    }
    if (!frame.clientId || typeof frame.clientId !== "string") {
      this.send(conn.ws, { t: "error", code: "no_client_id", messageAr: "\u0645\u0639\u0631\u0651\u0641 \u0627\u0644\u0631\u0633\u0627\u0644\u0629 \u0646\u0627\u0642\u0635." });
      return;
    }
    const wait = this.limiter.take(conn.user.id);
    if (wait > 0) {
      this.send(conn.ws, {
        t: "error",
        code: "rate_limited",
        messageAr: `\u0627\u0633\u062A\u0646\u0649 ${wait} \u062B\u0627\u0646\u064A\u0629 \u0642\u0628\u0644 \u0645\u0627 \u062A\u0628\u0639\u062A \u062A\u0627\u0646\u064A.`,
        retryAfter: wait
      });
      return;
    }
    const recent = await this.deps.repo.countRecentEvents(conn.user.id, "message", 60);
    if (recent >= LIMITS.messagePerMinute) {
      this.send(conn.ws, {
        t: "error",
        code: "rate_limited",
        messageAr: "\u0628\u062A\u0628\u0639\u062A \u0628\u0633\u0631\u0639\u0629 \u0623\u0648\u064A\u060C \u062E\u062F \u0646\u0641\u0633 \u0648\u0627\u0631\u062C\u0639.",
        retryAfter: 60
      });
      return;
    }
    const signal = detectCrisis(body);
    const message = await this.deps.repo.insertMessage({
      roomId: conn.roomId,
      authorId: conn.user.id,
      kind: "text",
      body,
      replyTo: frame.replyTo ?? null,
      clientId: frame.clientId
    });
    await this.deps.repo.recordEvent(conn.user.id, "message");
    this.broadcast({ t: "message", message });
    if (conn.typing) this.onTyping(conn, false);
    const flag = autoFlagForReview(signal);
    if (flag && message.id) {
      await this.deps.repo.insertReport({
        messageId: message.id,
        reporterId: null,
        reason: flag,
        note: `auto:${signal.matches.join(",")}${signal.urgent ? ":urgent" : ""}`
      });
      this.deps.onCrisisFlag?.({ messageId: message.id, userId: conn.user.id });
      const crisis = await this.deps.repo.crisisResources(null);
      this.send(conn.ws, {
        t: "error",
        code: "support_available",
        messageAr: "\u0625\u062D\u0646\u0627 \u0633\u0627\u0645\u0639\u064A\u0646\u0643. \u0627\u0644\u0644\u064A \u0628\u062A\u062D\u0633\u0647 \u062A\u0642\u064A\u0644 \u0648\u0645\u0634 \u0644\u0627\u0632\u0645 \u062A\u0639\u062F\u0651\u064A \u0628\u064A\u0647 \u0644\u0648\u062D\u062F\u0643. \u0644\u0648 \u0641\u064A \u062E\u0637\u0631 \u0639\u0644\u0649 \u0646\u0641\u0633\u0643 \u062F\u0644\u0648\u0642\u062A\u064A\u060C \u0643\u0644\u0645 \u062D\u062F \u0645\u0646 \u0627\u0644\u0623\u0631\u0642\u0627\u0645 \u062F\u064A: " + crisis.map((c) => `${c.labelAr}: ${c.contact}`).join(" \u2014 ")
      });
    }
  }
  async onReact(conn, frame) {
    const emoji = String(frame.emoji ?? "").slice(0, 8);
    if (!emoji || !frame.messageId) return;
    const wait = this.limiter.take(`react:${conn.user.id}`);
    if (wait > 0) return;
    const updated = await this.deps.repo.toggleReaction(String(frame.messageId), conn.user.id, emoji);
    if (updated) this.broadcast({ t: "message", message: updated });
  }
  onTyping(conn, typing) {
    const next = Boolean(typing);
    if (conn.typing === next) return;
    conn.typing = next;
    this.broadcast(
      { t: "typing", userId: conn.user.id, pseudonym: conn.user.pseudonym, typing: next },
      conn.ws
    );
  }
  async onReport(conn, frame) {
    const allowed = /* @__PURE__ */ new Set(["harassment", "self_harm", "spam", "hate", "sexual", "violence", "other"]);
    if (!allowed.has(frame.reason)) {
      this.send(conn.ws, { t: "error", code: "bad_reason", messageAr: "\u0633\u0628\u0628 \u0627\u0644\u0625\u0628\u0644\u0627\u063A \u063A\u064A\u0631 \u0645\u0639\u0631\u0648\u0641." });
      return;
    }
    const recent = await this.deps.repo.countRecentEvents(conn.user.id, "report", 86400);
    if (recent >= LIMITS.reportsPerDay) {
      this.send(conn.ws, { t: "error", code: "rate_limited", messageAr: "\u0628\u0644\u0651\u063A\u062A \u0643\u062A\u064A\u0631 \u0627\u0644\u0646\u0647\u0627\u0631\u062F\u0629." });
      return;
    }
    await this.deps.repo.insertReport({
      messageId: frame.messageId,
      reporterId: conn.user.id,
      reason: frame.reason,
      note: frame.note ? String(frame.note).slice(0, 500) : null
    });
    await this.deps.repo.recordEvent(conn.user.id, "report");
    this.send(conn.ws, { t: "error", code: "report_received", messageAr: "\u0648\u0635\u0644\u0646\u0627 \u0628\u0644\u0627\u063A\u0643\u060C \u0634\u0643\u0631\u0627\u064B \u0625\u0646\u0643 \u0628\u062A\u0633\u0627\u0639\u062F \u062A\u062D\u0627\u0641\u0638 \u0639\u0644\u0649 \u0627\u0644\u0645\u0643\u0627\u0646." });
  }
  async onRotate(conn, pseudonym) {
    const desired = pseudonym ? sanitizePseudonym(pseudonym, LIMITS.pseudonymMin, LIMITS.pseudonymMax) : null;
    if (pseudonym && !desired) {
      this.send(conn.ws, {
        t: "error",
        code: "bad_pseudonym",
        messageAr: `\u0627\u0644\u0627\u0633\u0645 \u0644\u0627\u0632\u0645 \u064A\u0643\u0648\u0646 \u0628\u064A\u0646 ${LIMITS.pseudonymMin} \u0648${LIMITS.pseudonymMax} \u062D\u0631\u0641 \u0648\u0645\u0646 \u063A\u064A\u0631 \u0631\u0648\u0627\u0628\u0637.`
      });
      return;
    }
    const finalName = desired ?? generatePseudonym();
    const user = await this.deps.repo.setPseudonym(
      conn.user.id,
      finalName,
      avatarSeedFrom(finalName + conn.user.id)
    );
    conn.user = user;
    this.send(conn.ws, { t: "identity", me: user });
  }
  onRtc(conn, frame) {
    const targets = this.byUser.get(frame.to);
    if (!targets) {
      this.send(conn.ws, { t: "error", code: "peer_offline", messageAr: "\u0627\u0644\u0637\u0631\u0641 \u0627\u0644\u062A\u0627\u0646\u064A \u0645\u0634 \u0645\u0648\u062C\u0648\u062F." });
      return;
    }
    for (const ws of targets) {
      this.send(ws, {
        t: frame.t,
        from: conn.user.id,
        pseudonym: conn.user.pseudonym,
        sdp: frame.sdp,
        candidate: frame.candidate
      });
    }
  }
  /* ── plumbing ────────────────────────────────────────────────────────────── */
  async isBanned(userId) {
    if (this.deps.repo.kind !== "postgres") return false;
    const user = await this.deps.repo.getUser(userId);
    return Boolean(user?.banned_at);
  }
  broadcastPresence() {
    this.broadcast({ t: "presence", onlineCount: this.conns.size });
  }
  broadcast(frame, except) {
    const payload = JSON.stringify(frame);
    for (const [ws] of this.conns) {
      if (ws === except) continue;
      if (ws.readyState === import_ws.WebSocket.OPEN) ws.send(payload);
    }
  }
  pushToUser(userId, frame) {
    const payload = JSON.stringify(frame);
    for (const ws of this.byUser.get(userId) ?? []) {
      if (ws.readyState === import_ws.WebSocket.OPEN) ws.send(payload);
    }
  }
  send(ws, frame) {
    if (ws.readyState === import_ws.WebSocket.OPEN) ws.send(JSON.stringify(frame));
  }
};

// src/repository-memory.ts
var import_node_crypto2 = require("node:crypto");
var DEFAULT_ROOM = {
  id: "00000000-0000-4000-8000-000000000001",
  slug: "general",
  titleAr: "\u0627\u0644\u063A\u0631\u0641\u0629 \u0627\u0644\u0639\u0627\u0645\u0629",
  introAr: "\u0643\u0644\u0646\u0627 \u0647\u0646\u0627 \u0645\u062C\u0647\u0648\u0644\u064A\u0646. \u0627\u062D\u0643\u064A \u0627\u0644\u0644\u064A \u0645\u0636\u0627\u064A\u0642\u0643\u060C \u0648\u0627\u0633\u0645\u0639 \u062D\u062F \u062A\u0627\u0646\u064A.",
  isDefault: true
};
var MemoryRepository = class {
  kind = "memory";
  users = /* @__PURE__ */ new Map();
  byDevice = /* @__PURE__ */ new Map();
  messages = [];
  nextId = 1n;
  reactions = /* @__PURE__ */ new Map();
  // msgId → emoji → users
  reports = [];
  events = [];
  crisis = [
    { id: 1, countryCode: "EG", labelAr: "\u062E\u0637 \u0646\u062C\u062F\u0629 \u0627\u0644\u0635\u062D\u0629 \u0627\u0644\u0646\u0641\u0633\u064A\u0629 (\u0645\u0635\u0631)", contact: "08008880700", url: null },
    { id: 2, countryCode: "SA", labelAr: "\u0627\u0644\u0627\u0633\u062A\u0634\u0627\u0631\u0627\u062A \u0627\u0644\u0646\u0641\u0633\u064A\u0629 (\u0627\u0644\u0633\u0639\u0648\u062F\u064A\u0629)", contact: "937", url: null }
  ];
  async init() {
  }
  async upsertUser(input) {
    const existing = this.byDevice.get(input.deviceHash);
    if (existing) {
      const user2 = this.users.get(existing);
      user2.lastSeenAt = (/* @__PURE__ */ new Date()).toISOString();
      return this.publicUser(user2);
    }
    const now = (/* @__PURE__ */ new Date()).toISOString();
    const user = {
      id: (0, import_node_crypto2.randomUUID)(),
      deviceHash: input.deviceHash,
      pseudonym: input.pseudonym,
      avatarSeed: input.avatarSeed,
      createdAt: now,
      lastSeenAt: now,
      trustScore: 0,
      mutedUntil: null
    };
    this.users.set(user.id, user);
    this.byDevice.set(input.deviceHash, user.id);
    return this.publicUser(user);
  }
  async getUser(id) {
    const u = this.users.get(id);
    return u ? this.publicUser(u) : null;
  }
  async findUserByPseudonym(pseudonym) {
    for (const u of this.users.values()) if (u.pseudonym === pseudonym) return this.publicUser(u);
    return null;
  }
  async setPseudonym(userId, pseudonym, avatarSeed) {
    const u = this.users.get(userId);
    if (!u) throw new Error("user not found");
    u.pseudonym = pseudonym;
    u.avatarSeed = avatarSeed;
    return this.publicUser(u);
  }
  async touchUser() {
  }
  async defaultRoom() {
    return DEFAULT_ROOM;
  }
  async listRooms() {
    return [DEFAULT_ROOM];
  }
  async history(roomId, opts) {
    const after = opts.afterId ? BigInt(opts.afterId) : null;
    const all = this.messages.filter((m) => m.roomId === roomId && m.moderation !== "removed").filter((m) => after === null ? true : m.id > after).sort((a, b) => a.id < b.id ? 1 : -1);
    const truncated = all.length > opts.limit;
    const page = all.slice(0, opts.limit).reverse();
    return { messages: page.map((m) => this.toMessage(m)), truncated };
  }
  async getMessage(id) {
    const row = this.messages.find((m) => m.id === BigInt(id));
    return row ? this.toMessage(row) : null;
  }
  async insertMessage(input, moderation = "visible") {
    const duplicate = input.clientId ? this.messages.find((m) => m.authorId === input.authorId && m.clientId === input.clientId) : void 0;
    if (duplicate) return this.toMessage(duplicate);
    const row = {
      id: this.nextId++,
      roomId: input.roomId,
      authorId: input.authorId,
      kind: input.kind,
      body: input.body,
      mediaUrl: input.mediaUrl ?? null,
      replyTo: input.replyTo ?? null,
      clientId: input.clientId,
      moderation,
      createdAt: (/* @__PURE__ */ new Date()).toISOString()
    };
    this.messages.push(row);
    return this.toMessage(row);
  }
  async setModeration(messageId, state) {
    const row = this.messages.find((m) => m.id === BigInt(messageId));
    if (row) row.moderation = state;
  }
  async toggleReaction(messageId, userId, emoji) {
    let byEmoji = this.reactions.get(messageId);
    if (!byEmoji) {
      byEmoji = /* @__PURE__ */ new Map();
      this.reactions.set(messageId, byEmoji);
    }
    const users = byEmoji.get(emoji) ?? /* @__PURE__ */ new Set();
    if (users.has(userId)) users.delete(userId);
    else users.add(userId);
    if (users.size === 0) byEmoji.delete(emoji);
    else byEmoji.set(emoji, users);
    return this.getMessage(messageId);
  }
  async insertReport(input) {
    const dup = this.reports.some(
      (r) => r.messageId === input.messageId && r.reporterId === input.reporterId
    );
    if (dup) return;
    this.reports.push({
      id: (0, import_node_crypto2.randomUUID)(),
      messageId: input.messageId,
      reporterId: input.reporterId,
      reason: input.reason,
      note: input.note ?? null,
      status: "open",
      createdAt: (/* @__PURE__ */ new Date()).toISOString()
    });
  }
  async listReports(status, limit) {
    return this.reports.filter((r) => status === "all" || r.status === status).sort((a, b) => {
      const aw = a.reason === "self_harm" ? 0 : 1;
      const bw = b.reason === "self_harm" ? 0 : 1;
      return aw - bw || (a.createdAt < b.createdAt ? 1 : -1);
    }).slice(0, limit).map((r) => {
      const msg = this.messages.find((m) => m.id === BigInt(r.messageId));
      const author = msg ? this.users.get(msg.authorId) : void 0;
      return {
        id: r.id,
        messageId: r.messageId,
        reporterId: r.reporterId,
        reason: r.reason,
        note: r.note,
        status: r.status,
        createdAt: r.createdAt,
        messageExcerpt: msg?.body?.slice(0, 140) ?? null,
        authorPseudonym: author?.pseudonym ?? null
      };
    });
  }
  async setReportStatus(reportId, status) {
    const r = this.reports.find((x) => x.id === reportId);
    if (r) r.status = status;
  }
  async countRecentEvents(userId, action, windowSeconds) {
    const cutoff = Date.now() - windowSeconds * 1e3;
    return this.events.filter((e) => e.userId === userId && e.action === action && e.at > cutoff).length;
  }
  async recordEvent(userId, action) {
    this.events.push({ userId, action, at: Date.now() });
  }
  async setBan(userId, banned) {
    const u = this.users.get(userId);
    if (u) u.banned = banned;
  }
  async crisisResources(countryCode) {
    return countryCode ? this.crisis.filter((c) => c.countryCode === countryCode) : this.crisis;
  }
  /* ── helpers ─────────────────────────────────────────────────────────────── */
  publicUser(u) {
    const { ...rest } = u;
    return { ...rest };
  }
  toMessage(row) {
    const author = this.users.get(row.authorId);
    const parent = row.replyTo ? this.messages.find((m) => m.id === BigInt(row.replyTo)) : void 0;
    const parentAuthor = parent ? this.users.get(parent.authorId) : void 0;
    const byEmoji = this.reactions.get(String(row.id)) ?? /* @__PURE__ */ new Map();
    return {
      id: String(row.id),
      roomId: row.roomId,
      kind: row.kind,
      body: row.body,
      mediaUrl: row.mediaUrl,
      author: author ? { id: author.id, pseudonym: author.pseudonym, avatarSeed: author.avatarSeed } : null,
      replyTo: parent ? {
        id: String(parent.id),
        excerpt: parent.body.slice(0, 120),
        pseudonym: parentAuthor?.pseudonym ?? "\u0645\u062C\u0647\u0648\u0644"
      } : null,
      reactions: [...byEmoji.entries()].map(([emoji, users]) => ({ emoji, count: users.size, mine: false })).sort((a, b) => b.count - a.count),
      moderation: row.moderation,
      createdAt: row.createdAt,
      editedAt: null
    };
  }
};

// src/repository-pg.ts
var import_node_crypto3 = require("node:crypto");
var import_pg = __toESM(require("pg"), 1);
var { Pool } = import_pg.default;
function toUser(r) {
  return {
    id: String(r.id),
    pseudonym: String(r.pseudonym),
    avatarSeed: Number(r.avatar_seed ?? 0),
    createdAt: new Date(String(r.created_at)).toISOString(),
    lastSeenAt: new Date(String(r.last_seen_at)).toISOString(),
    trustScore: Number(r.trust_score ?? 0),
    mutedUntil: r.muted_until ? new Date(String(r.muted_until)).toISOString() : null
  };
}
function toRoom(r) {
  return {
    id: String(r.id),
    slug: String(r.slug),
    titleAr: String(r.title_ar),
    introAr: String(r.intro_ar),
    isDefault: Boolean(r.is_default)
  };
}
var PgRepository = class {
  kind = "postgres";
  pool;
  constructor(connectionString) {
    this.pool = new Pool({
      connectionString,
      max: 10,
      idleTimeoutMillis: 3e4,
      // Supabase terminates idle connections; keep ours short-lived.
      connectionTimeoutMillis: 1e4,
      ssl: connectionString.includes("localhost") ? void 0 : { rejectUnauthorized: false }
    });
  }
  async init() {
    const { rows } = await this.pool.query("select 1 as ok");
    if (!rows.length) throw new Error("database did not answer");
  }
  async close() {
    await this.pool.end();
  }
  /* ── Users ───────────────────────────────────────────────────────────────── */
  async upsertUser(input) {
    const { rows } = await this.pool.query(
      `insert into hamama.users (device_hash, pseudonym, avatar_seed)
       values ($1, $2, $3)
       on conflict (device_hash) do update set last_seen_at = now()
       returning *`,
      [input.deviceHash, input.pseudonym, input.avatarSeed]
    );
    return toUser(rows[0]);
  }
  async getUser(id) {
    const { rows } = await this.pool.query("select * from hamama.users where id = $1", [id]);
    return rows[0] ? toUser(rows[0]) : null;
  }
  async findUserByPseudonym(pseudonym) {
    const { rows } = await this.pool.query(
      "select * from hamama.users where pseudonym = $1 order by last_seen_at desc limit 1",
      [pseudonym]
    );
    return rows[0] ? toUser(rows[0]) : null;
  }
  async setPseudonym(userId, pseudonym, avatarSeed) {
    const { rows } = await this.pool.query(
      `update hamama.users set pseudonym = $2, avatar_seed = $3, last_seen_at = now()
       where id = $1 returning *`,
      [userId, pseudonym, avatarSeed]
    );
    return toUser(rows[0]);
  }
  async touchUser(userId) {
    await this.pool.query("update hamama.users set last_seen_at = now() where id = $1", [userId]);
  }
  /* ── Rooms ───────────────────────────────────────────────────────────────── */
  async defaultRoom() {
    const { rows } = await this.pool.query(
      "select * from hamama.rooms where is_default order by created_at limit 1"
    );
    if (!rows[0]) throw new Error("no default room \u2014 run the seed migration");
    return toRoom(rows[0]);
  }
  async listRooms() {
    const { rows } = await this.pool.query("select * from hamama.rooms order by created_at");
    return rows.map(toRoom);
  }
  /* ── Messages ────────────────────────────────────────────────────────────── */
  /**
   * One query for the feed plus two aggregation passes (reactions, reply
   * targets) instead of N+1. Runs in a single snapshot.
   */
  async history(roomId, opts) {
    const afterId = opts.afterId ? BigInt(opts.afterId) : null;
    const { rows } = await this.pool.query(
      `select m.*, u.pseudonym, u.avatar_seed
         from hamama.messages m
         left join hamama.users u on u.id = m.author_id
        where m.room_id = $1
          and m.moderation <> 'removed'
          and ($2::bigint is null or m.id > $2)
        order by m.id desc
        limit $3`,
      [roomId, afterId === null ? null : afterId.toString(), opts.limit + 1]
    );
    const truncated = rows.length > opts.limit;
    const page = rows.slice(0, opts.limit).reverse();
    const messages = await this.decorate(page, roomId);
    return { messages, truncated };
  }
  async getMessage(id) {
    const { rows } = await this.pool.query(
      `select m.*, u.pseudonym, u.avatar_seed
         from hamama.messages m left join hamama.users u on u.id = m.author_id
        where m.id = $1`,
      [id]
    );
    if (!rows[0]) return null;
    const [message] = await this.decorate(rows, String(rows[0].room_id));
    return message ?? null;
  }
  async insertMessage(input, moderation = "visible") {
    const { rows } = await this.pool.query(
      `insert into hamama.messages (room_id, author_id, kind, body, media_url, reply_to, client_id, moderation)
       values ($1,$2,$3,$4,$5,$6,$7,$8)
       on conflict (author_id, client_id) where client_id is not null do update
         set body = hamama.messages.body
       returning id`,
      [
        input.roomId,
        input.authorId,
        input.kind,
        input.body,
        input.mediaUrl ?? null,
        input.replyTo ?? null,
        input.clientId,
        moderation
      ]
    );
    const message = await this.getMessage(String(rows[0].id));
    if (!message) throw new Error("inserted message vanished");
    return message;
  }
  async setModeration(messageId, state) {
    await this.pool.query("update hamama.messages set moderation = $2 where id = $1", [
      messageId,
      state
    ]);
  }
  async toggleReaction(messageId, userId, emoji) {
    const del = await this.pool.query(
      "delete from hamama.reactions where message_id=$1 and user_id=$2 and emoji=$3",
      [messageId, userId, emoji]
    );
    if (del.rowCount === 0) {
      await this.pool.query(
        `insert into hamama.reactions (message_id, user_id, emoji) values ($1,$2,$3)
         on conflict do nothing`,
        [messageId, userId, emoji]
      );
    }
    return this.getMessage(messageId);
  }
  /** Attaches reactions + reply previews to a page of rows. */
  async decorate(rows, roomId) {
    void roomId;
    if (rows.length === 0) return [];
    const ids = rows.map((r) => String(r.id));
    const replyIds = [...new Set(rows.map((r) => r.reply_to).filter(Boolean).map(String))];
    const [reactions, replies] = await Promise.all([
      this.pool.query(
        `select message_id, emoji, count(*)::int as count
           from hamama.reactions where message_id = any($1::bigint[])
          group by message_id, emoji order by count desc`,
        [ids]
      ),
      replyIds.length ? this.pool.query(
        `select m.id, left(coalesce(m.body,''), 120) as excerpt, u.pseudonym
               from hamama.messages m left join hamama.users u on u.id = m.author_id
              where m.id = any($1::bigint[])`,
        [replyIds]
      ) : Promise.resolve({ rows: [] })
    ]);
    const byMsg = /* @__PURE__ */ new Map();
    for (const r of reactions.rows) {
      const key = String(r.message_id);
      const list = byMsg.get(key) ?? [];
      list.push({ emoji: String(r.emoji), count: Number(r.count) });
      byMsg.set(key, list);
    }
    const replyMap = new Map(
      replies.rows.map((r) => [String(r.id), { id: String(r.id), excerpt: String(r.excerpt), pseudonym: String(r.pseudonym ?? "\u0645\u062C\u0647\u0648\u0644") }])
    );
    return rows.map((r) => ({
      id: String(r.id),
      roomId: String(r.room_id),
      kind: String(r.kind),
      body: String(r.body ?? ""),
      mediaUrl: r.media_url ? String(r.media_url) : null,
      author: r.author_id ? { id: String(r.author_id), pseudonym: String(r.pseudonym ?? "\u0645\u062C\u0647\u0648\u0644"), avatarSeed: Number(r.avatar_seed ?? 0) } : null,
      replyTo: r.reply_to ? replyMap.get(String(r.reply_to)) ?? null : null,
      reactions: (byMsg.get(String(r.id)) ?? []).map((x) => ({ ...x, mine: false })),
      moderation: String(r.moderation),
      createdAt: new Date(String(r.created_at)).toISOString(),
      editedAt: r.edited_at ? new Date(String(r.edited_at)).toISOString() : null
    }));
  }
  /* ── Reports ─────────────────────────────────────────────────────────────── */
  async insertReport(input) {
    await this.pool.query(
      `insert into hamama.reports (message_id, reporter_id, reason, note)
       values ($1,$2,$3,$4) on conflict (message_id, reporter_id) do nothing`,
      [input.messageId, input.reporterId, input.reason, input.note ?? null]
    );
  }
  async listReports(status, limit) {
    const { rows } = await this.pool.query(
      `select r.*, left(coalesce(m.body,''),140) as excerpt, u.pseudonym
         from hamama.reports r
         join hamama.messages m on m.id = r.message_id
         left join hamama.users u on u.id = m.author_id
        where ($1 = 'all' or r.status = $1)
        order by (r.reason = 'self_harm') desc, r.created_at desc
        limit $2`,
      [status, limit]
    );
    return rows.map((r) => ({
      id: String(r.id),
      messageId: String(r.message_id),
      reporterId: r.reporter_id ? String(r.reporter_id) : null,
      reason: String(r.reason),
      note: r.note ? String(r.note) : null,
      status: String(r.status),
      createdAt: new Date(String(r.created_at)).toISOString(),
      messageExcerpt: r.excerpt ? String(r.excerpt) : null,
      authorPseudonym: r.pseudonym ? String(r.pseudonym) : null
    }));
  }
  async setReportStatus(reportId, status) {
    await this.pool.query(
      `update hamama.reports set status = $2,
         resolved_at = case when $2 in ('actioned','dismissed') then now() else null end
       where id = $1`,
      [reportId, status]
    );
  }
  /* ── Rate limiting + moderation ──────────────────────────────────────────── */
  async countRecentEvents(userId, action, windowSeconds) {
    const { rows } = await this.pool.query(
      `select count(*)::int as n from hamama.rate_events
        where user_id=$1 and action=$2 and created_at > now() - ($3 || ' seconds')::interval`,
      [userId, action, windowSeconds]
    );
    return Number(rows[0]?.n ?? 0);
  }
  async recordEvent(userId, action) {
    await this.pool.query("insert into hamama.rate_events (user_id, action) values ($1,$2)", [
      userId,
      action
    ]);
  }
  async setBan(userId, banned, reason) {
    await this.pool.query(
      `update hamama.users set banned_at = case when $2 then now() else null end,
         banned_reason = $3 where id = $1`,
      [userId, banned, reason ?? null]
    );
  }
  async crisisResources(countryCode) {
    const { rows } = await this.pool.query(
      `select * from hamama.crisis_resources
        where $1::text is null or country_code = $1
        order by country_code`,
      [countryCode]
    );
    return rows.map((r) => ({
      id: Number(r.id),
      countryCode: String(r.country_code),
      labelAr: String(r.label_ar),
      contact: String(r.contact),
      url: r.url ? String(r.url) : null
    }));
  }
  /** Convenience for the admin token check — no schema coupling. */
  static newId() {
    return (0, import_node_crypto3.randomUUID)();
  }
};

// src/runtime.ts
async function buildRepository(config) {
  if (!config.databaseUrl) {
    if (!config.allowMemoryFallback) {
      throw new Error("DATABASE_URL is not set and ALLOW_MEMORY_FALLBACK=false");
    }
    console.warn(
      "[hamama] \u26A0  No DATABASE_URL \u2014 running on the in-memory store.\n         Data is lost on restart. Fine for a demo, never for production."
    );
    const repo2 = new MemoryRepository();
    await repo2.init();
    return repo2;
  }
  const repo = new PgRepository(config.databaseUrl);
  await repo.init();
  console.log("[hamama] connected to PostgreSQL");
  return repo;
}
async function createRuntime(config) {
  const repo = await buildRepository(config);
  let hubRef = null;
  const app = createApp({ repo, config, hub: () => hubRef });
  const server = (0, import_node_http.createServer)(app);
  const wss = new import_ws2.WebSocketServer({
    noServer: true,
    handleProtocols: (protocols) => protocols.has("hamama") ? "hamama" : false
  });
  const hub = new RoomHub({
    repo,
    config,
    onCrisisFlag: ({ messageId, userId }) => {
      console.warn(`[safety] distress flagged on message ${messageId} by ${userId}`);
    }
  });
  hubRef = hub;
  hub.start();
  server.on("upgrade", (req, socket, head) => {
    const url = new URL(req.url ?? "/", `http://${req.headers.host ?? "localhost"}`);
    if (url.pathname !== "/ws") {
      socket.destroy();
      return;
    }
    let token = bearerFrom(req.headers.authorization);
    const protoHeader = req.headers["sec-websocket-protocol"];
    const protos = (Array.isArray(protoHeader) ? protoHeader.join(",") : protoHeader ?? "").split(",").map((s) => s.trim()).filter(Boolean);
    if (!token && protos[0] === "hamama" && protos[1]) token = protos[1];
    if (!token) token = url.searchParams.get("token") ?? void 0;
    const userId = verifySession(token, config.jwtSecret);
    if (!userId) {
      socket.write("HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n");
      socket.destroy();
      return;
    }
    wss.handleUpgrade(req, socket, head, (ws) => {
      void hub.attach(ws, userId);
    });
  });
  const close = async () => {
    hub.stop();
    wss.close();
    if (repo.kind === "postgres") await repo.close();
  };
  return { app, server, repo, hub, close };
}
// Annotate the CommonJS export names for ESM import in node:
0 && (module.exports = {
  buildRepository,
  createRuntime
});
