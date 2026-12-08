// Wesal AI — live model availability probe.
//
// WHY: the app must never claim a model it cannot prove. The `ai-chat`
// function answers with a coarse `provider` ("gemini" / "groq") because it
// walks a ladder of models until one answers. This additive function reports
// that ladder AND which models are reachable right now (a tiny 1-token
// probe each), so the app can show the truth: the exact model name, whether
// it is up, and which one would serve the next answer.
//
// It never touches user data and never returns any secret: only model ids,
// reachability and timings.
//
// Query: ?quick=1 → probe only the first model of each ladder (cheaper).
// Query: ?refresh=1 → ignore the 5-minute in-memory cache.

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, GET, OPTIONS",
};

// Same ladders the ai-chat function walks, in the same order.
const GROQ_MODELS = [
  "openai/gpt-oss-120b",
  "qwen/qwen3.8-27b",
  "openai/gpt-oss-20b",
  "allam-2-7b",
];
const GEMINI_MODELS = [
  "gemini-3.5-flash-lite",
  "gemini-3-flash-preview",
  "gemini-flash-latest",
  "gemma-4-31b-it",
  "gemini-2.5-flash",
];
// The order ai-chat prefers: Gemini first, Groq second.
const PROVIDER_ORDER = ["gemini", "groq"];

type ModelResult = {
  model: string;
  ok: boolean;
  ms: number;
  note?: string;
};

let cached: { at: number; payload: unknown } | null = null;
const CACHE_MS = 5 * 60_000;

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs: number,
): Promise<Response> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function probeGroq(model: string, key: string): Promise<ModelResult> {
  const started = Date.now();
  try {
    const res = await fetchWithTimeout(
      "https://api.groq.com/openai/v1/chat/completions",
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "Authorization": `Bearer ${key}` },
        body: JSON.stringify({
          model,
          messages: [{ role: "user", content: "ping" }],
          max_tokens: 1,
        }),
      },
      9000,
    );
    const ms = Date.now() - started;
    if (!res.ok) {
      let note = `HTTP ${res.status}`;
      try {
        const raw = (await res.json()) as { error?: { message?: string } };
        if (raw?.error?.message) note = raw.error.message.slice(0, 120);
      } catch { /* keep the status note */ }
      return { model, ok: false, ms, note };
    }
    return { model, ok: true, ms };
  } catch (e) {
    return { model, ok: false, ms: Date.now() - started, note: String(e).slice(0, 120) };
  }
}

async function probeGemini(model: string, key: string): Promise<ModelResult> {
  const started = Date.now();
  try {
    const res = await fetchWithTimeout(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent?key=${encodeURIComponent(key)}`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          contents: [{ role: "user", parts: [{ text: "ping" }] }],
          generationConfig: { maxOutputTokens: 1 },
        }),
      },
      9000,
    );
    const ms = Date.now() - started;
    if (!res.ok) {
      let note = `HTTP ${res.status}`;
      try {
        const raw = (await res.json()) as { error?: { message?: string } };
        if (raw?.error?.message) note = raw.error.message.slice(0, 120);
      } catch { /* keep the status note */ }
      return { model, ok: false, ms, note };
    }
    return { model, ok: true, ms };
  } catch (e) {
    return { model, ok: false, ms: Date.now() - started, note: String(e).slice(0, 120) };
  }
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: cors });
  }
  const url = new URL(req.url);
  const quick = url.searchParams.get("quick") === "1";
  const refresh = url.searchParams.get("refresh") === "1";

  if (!refresh && cached && Date.now() - cached.at < CACHE_MS) {
    return new Response(JSON.stringify(cached.payload), {
      headers: { ...cors, "Content-Type": "application/json" },
    });
  }

  const groqKey = Deno.env.get("GROQ_API_KEY") ?? "";
  const geminiKey = Deno.env.get("GEMINI_API_KEY") ?? "";

  const providers: Record<string, { configured: boolean; models: ModelResult[] }> = {};

  // Gemini first (that is the order ai-chat uses), then Groq.
  if (geminiKey) {
    const list = quick ? GEMINI_MODELS.slice(0, 1) : GEMINI_MODELS;
    const models: ModelResult[] = [];
    for (const model of list) models.push(await probeGemini(model, geminiKey));
    providers.gemini = { configured: true, models };
  } else {
    providers.gemini = { configured: false, models: [] };
  }

  if (groqKey) {
    const list = quick ? GROQ_MODELS.slice(0, 1) : GROQ_MODELS;
    const models: ModelResult[] = [];
    for (const model of list) models.push(await probeGroq(model, groqKey));
    providers.groq = { configured: true, models };
  } else {
    providers.groq = { configured: false, models: [] };
  }

  // The model that would serve the next answer: first provider in the
  // server's order that has a reachable model.
  let serving: { provider: string; model: string } | null = null;
  for (const provider of PROVIDER_ORDER) {
    const hit = providers[provider]?.models.find((m) => m.ok);
    if (hit) {
      serving = { provider, model: hit.model };
      break;
    }
  }

  const payload = {
    ok: true,
    checked_at: Date.now(),
    serving,
    providers,
    // Voice + transcription models the server uses (declared, not probed:
    // a TTS probe would spend real quota for nothing).
    voice_model: "gemini-2.5-flash-preview-tts",
    transcribe_model: "whisper-large-v3-turbo",
  };

  cached = { at: Date.now(), payload };

  return new Response(JSON.stringify(payload), {
    headers: { ...cors, "Content-Type": "application/json" },
  });
});
