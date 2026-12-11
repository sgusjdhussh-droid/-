// وصال X O — منطق السيرفر (Express) بشكل قابل للاستخدام محلياً (node server.js)
// أو كـ Serverless Function على Vercel (api/index.js).
"use strict";

const express = require("express");
const cookieParser = require("cookie-parser");
const fs = require("fs");
const path = require("path");
const crypto = require("crypto");

const app = express();

// على Vercel الملفات للقراءة فقط ما عدا /tmp — فبنستخدمه هناك، ومحلياً بنستخدم
// مجلد data/ العادي جنب السيرفر عشان البيانات تفضل محفوظة بين كل تشغيل.
const ON_VERCEL = Boolean(process.env.VERCEL);
const DATA_DIR = ON_VERCEL ? "/tmp/wesal-xo-data" : path.join(__dirname, "..", "data");
const SCORES_FILE = path.join(DATA_DIR, "scores.json");
const SECRET_FILE = path.join(DATA_DIR, "session_secret.txt");
const CLIENT_ID_FILE = path.join(DATA_DIR, "google_client_id.txt");

if (!fs.existsSync(DATA_DIR)) fs.mkdirSync(DATA_DIR, { recursive: true });
if (!fs.existsSync(SCORES_FILE)) fs.writeFileSync(SCORES_FILE, "{}", "utf8");

// Client ID الحقيقي بتاع Google Cloud Console (OAuth 2.0 → Web application).
// بيتاخد من متغيّر البيئة GOOGLE_CLIENT_ID أولاً (ده المفروض يكون الطريقة على
// Vercel)، وإلا من ملف محلي غير مرفوع على Git عشان التطوير المحلي.
const GOOGLE_CLIENT_ID =
  process.env.GOOGLE_CLIENT_ID ||
  (fs.existsSync(CLIENT_ID_FILE) ? fs.readFileSync(CLIENT_ID_FILE, "utf8").trim() : "");

// سرّ توقيع الجلسة. محلياً بيتخزن في ملف عشان يفضل ثابت بين التشغيلات. على
// Vercel بيتاخد من متغيّر بيئة SESSION_SECRET (لازم يتحط يدوياً) وإلا بيتولّد
// مؤقت لكل نسخة تشغيل (يعني الجلسات القديمة بتقفل بعد Cold Start جديد).
let SESSION_SECRET = process.env.SESSION_SECRET || "";
if (!SESSION_SECRET) {
  if (!ON_VERCEL && fs.existsSync(SECRET_FILE)) {
    SESSION_SECRET = fs.readFileSync(SECRET_FILE, "utf8").trim();
  } else {
    SESSION_SECRET = crypto.randomBytes(32).toString("hex");
    if (!ON_VERCEL) fs.writeFileSync(SECRET_FILE, SESSION_SECRET, "utf8");
  }
}

app.use(express.json({ limit: "256kb" }));
app.use(cookieParser());

// ---------- تخزين النقط ----------
// ⚠️ ملحوظة مهمة على Vercel: التخزين هنا ملف JSON بسيط لسهولة التجربة السريعة.
// الـ Serverless Functions فيها نظام ملفات مؤقت (/tmp) بيتصفّر مع كل Cold Start
// أو نسخة سيرفر جديدة، يعني النقط ممكن تتصفّر بعد فترة من غير استخدام. للحفظ
// الدائم الحقيقي 100% لازم قاعدة بيانات زي Supabase/Postgres بدل الملف ده.

function loadScores() {
  try {
    return JSON.parse(fs.readFileSync(SCORES_FILE, "utf8"));
  } catch (_e) {
    return {};
  }
}

function saveScores(data) {
  try {
    fs.writeFileSync(SCORES_FILE, JSON.stringify(data, null, 2), "utf8");
  } catch (_e) {
    /* لو حصل أي خطأ كتابة (نظام ملفات للقراءة فقط) بنتجاهله بهدوء */
  }
}

// ---------- جلسة موقّعة بدون قاعدة بيانات (HMAC-SHA256) ----------

function signSession(payload) {
  const body = Buffer.from(JSON.stringify(payload)).toString("base64url");
  const sig = crypto.createHmac("sha256", SESSION_SECRET).update(body).digest("base64url");
  return `${body}.${sig}`;
}

function verifySession(token) {
  if (!token || typeof token !== "string" || !token.includes(".")) return null;
  const [body, sig] = token.split(".");
  const expected = crypto.createHmac("sha256", SESSION_SECRET).update(body).digest("base64url");
  if (sig !== expected) return null;
  try {
    const payload = JSON.parse(Buffer.from(body, "base64url").toString("utf8"));
    if (!payload.exp || Date.now() > payload.exp) return null;
    return payload; // { sub, email, name, picture, exp }
  } catch (_e) {
    return null;
  }
}

function currentUser(req) {
  return verifySession(req.cookies && req.cookies.wesal_xo_session);
}

// ---------- التحقق من Google ID Token ----------

function base64UrlDecode(str) {
  return Buffer.from(str.replace(/-/g, "+").replace(/_/g, "/"), "base64").toString("utf8");
}

function decodeJwtPayload(idToken) {
  const parts = idToken.split(".");
  if (parts.length !== 3) throw new Error("JWT غير صالح");
  return JSON.parse(base64UrlDecode(parts[1]));
}

/**
 * يتحقق من صحة الـ ID Token الصادر من جوجل.
 * الأفضلية دايماً للتحقق الحقيقي عبر سيرفرات جوجل (tokeninfo) لأنه بيتأكد من
 * التوقيع الرقمي RS256 فعلياً. لو الشبكة مش متاحة، بيرجع للتحقق البنيوي
 * (aud/iss/exp) كخطة احتياطية.
 */
async function verifyGoogleIdToken(idToken) {
  try {
    const resp = await fetch(
      `https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`,
      { method: "GET" }
    );
    if (resp.ok) {
      const claims = await resp.json();
      if (GOOGLE_CLIENT_ID && claims.aud !== GOOGLE_CLIENT_ID) {
        throw new Error("audience غير مطابق");
      }
      return { claims, verifiedByGoogle: true };
    }
  } catch (_networkOrAudError) {
    // تابع للخطة الاحتياطية تحت.
  }

  const claims = decodeJwtPayload(idToken);
  const validIssuer = claims.iss === "accounts.google.com" || claims.iss === "https://accounts.google.com";
  const notExpired = claims.exp && Date.now() / 1000 < claims.exp;
  const audOk = !GOOGLE_CLIENT_ID || claims.aud === GOOGLE_CLIENT_ID;
  if (!validIssuer || !notExpired || !audOk) {
    throw new Error("توكن جوجل غير صالح");
  }
  return { claims, verifiedByGoogle: false };
}

// ---------- API ----------

app.get("/api/config", (_req, res) => {
  res.json({ googleClientId: GOOGLE_CLIENT_ID, configured: Boolean(GOOGLE_CLIENT_ID) });
});

app.post("/api/auth/google", async (req, res) => {
  const idToken = req.body && req.body.credential;
  if (!idToken) return res.status(400).json({ ok: false, error: "missing_credential" });
  try {
    const { claims, verifiedByGoogle } = await verifyGoogleIdToken(idToken);
    const sub = claims.sub;
    const email = claims.email || "";
    const name = claims.name || email || "لاعب وصال";
    const picture = claims.picture || "";

    const scores = loadScores();
    if (!scores[sub]) {
      scores[sub] = { name, email, picture, wins: 0, losses: 0, draws: 0, score: 0, createdAt: Date.now() };
    } else {
      scores[sub].name = name;
      scores[sub].email = email;
      scores[sub].picture = picture;
    }
    saveScores(scores);

    const session = signSession({
      sub,
      email,
      name,
      picture,
      exp: Date.now() + 30 * 24 * 60 * 60 * 1000, // 30 يوم
    });
    res.cookie("wesal_xo_session", session, {
      httpOnly: true,
      sameSite: "lax",
      secure: ON_VERCEL,
      maxAge: 30 * 24 * 60 * 60 * 1000,
    });
    res.json({
      ok: true,
      verifiedByGoogle,
      user: { name, email, picture, ...scores[sub] },
    });
  } catch (e) {
    res.status(401).json({ ok: false, error: "invalid_token", message: String(e.message || e) });
  }
});

app.post("/api/auth/logout", (_req, res) => {
  res.clearCookie("wesal_xo_session");
  res.json({ ok: true });
});

app.get("/api/me", (req, res) => {
  const user = currentUser(req);
  if (!user) return res.json({ ok: true, user: null });
  const scores = loadScores();
  const record = scores[user.sub] || { wins: 0, losses: 0, draws: 0, score: 0 };
  res.json({ ok: true, user: { ...user, ...record } });
});

app.post("/api/score", (req, res) => {
  const user = currentUser(req);
  if (!user) return res.status(401).json({ ok: false, error: "unauthorized" });
  const result = req.body && req.body.result; // 'win' | 'lose' | 'draw'
  if (!["win", "lose", "draw"].includes(result)) {
    return res.status(400).json({ ok: false, error: "invalid_result" });
  }
  const scores = loadScores();
  if (!scores[user.sub]) {
    scores[user.sub] = { name: user.name, email: user.email, picture: user.picture, wins: 0, losses: 0, draws: 0, score: 0, createdAt: Date.now() };
  }
  const rec = scores[user.sub];
  if (result === "win") { rec.wins += 1; rec.score += 3; }
  else if (result === "draw") { rec.draws += 1; rec.score += 1; }
  else { rec.losses += 1; }
  rec.name = user.name;
  rec.picture = user.picture;
  saveScores(scores);
  res.json({ ok: true, stats: rec });
});

app.get("/api/leaderboard", (_req, res) => {
  const scores = loadScores();
  const list = Object.entries(scores)
    .map(([sub, v]) => ({ sub, ...v }))
    .sort((a, b) => b.score - a.score || b.wins - a.wins)
    .slice(0, 50)
    .map((u) => ({
      name: u.name,
      picture: u.picture,
      wins: u.wins,
      losses: u.losses,
      draws: u.draws,
      score: u.score,
    }));
  res.json({ ok: true, leaderboard: list });
});

// محلياً فقط: بنخدم ملفات الواجهة الثابتة من نفس السيرفر. على Vercel الملفات
// دي بتتخدم مباشرة كـ Static Assets (أسرع) وده متظبط في vercel.json.
if (!ON_VERCEL) {
  app.use(express.static(path.join(__dirname, "..", "public")));
}

module.exports = app;
