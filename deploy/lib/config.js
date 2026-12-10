"use strict";
var __defProp = Object.defineProperty;
var __getOwnPropDesc = Object.getOwnPropertyDescriptor;
var __getOwnPropNames = Object.getOwnPropertyNames;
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
var __toCommonJS = (mod) => __copyProps(__defProp({}, "__esModule", { value: true }), mod);

// src/config.ts
var config_exports = {};
__export(config_exports, {
  loadConfig: () => loadConfig
});
module.exports = __toCommonJS(config_exports);
function int(raw, fallback) {
  const n = Number(raw);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : fallback;
}
function loadConfig(env = process.env) {
  const isProd = env.NODE_ENV === "production";
  const databaseUrl = env.DATABASE_URL?.trim() || null;
  if (isProd) {
    if (!databaseUrl) throw new Error("DATABASE_URL is required in production");
    if (!env.JWT_SECRET || env.JWT_SECRET.length < 32) {
      throw new Error("JWT_SECRET must be at least 32 characters in production");
    }
    if (!env.DEVICE_PEPPER || env.DEVICE_PEPPER.length < 16) {
      throw new Error("DEVICE_PEPPER must be at least 16 characters in production");
    }
  }
  return {
    port: int(env.PORT, 8787),
    isProd,
    databaseUrl,
    // Dev-only fallbacks so `npm run dev` works with an empty .env.
    jwtSecret: env.JWT_SECRET || "dev-only-insecure-secret-do-not-ship-this-value",
    devicePepper: env.DEVICE_PEPPER || "dev-only-pepper",
    adminToken: env.ADMIN_TOKEN?.trim() || null,
    corsOrigins: (env.CORS_ORIGINS ?? "http://localhost:5173").split(",").map((s) => s.trim()).filter(Boolean),
    allowMemoryFallback: env.ALLOW_MEMORY_FALLBACK !== "false",
    sessionTtlDays: int(env.SESSION_TTL_DAYS, 30),
    trustProxy: int(env.TRUST_PROXY_HOPS, 1),
    limits: {
      messagesPerMinute: int(env.MESSAGES_PER_MINUTE, 6),
      reportsPerDay: int(env.REPORTS_PER_DAY, 20)
    }
  };
}
// Annotate the CommonJS export names for ESM import in node:
0 && (module.exports = {
  loadConfig
});
