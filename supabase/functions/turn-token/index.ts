// Wesal TURN token minter: short-lived Cloudflare TURN credentials.
// Auth = the app's own phone_hash + auth_token_hash (validated by the
// wesal_turn_allow RPC, which also enforces rate limits: 10/hour per
// user, 150/hour per IP). Cloudflare secrets live ONLY here.
import { createClient } from "jsr:@supabase/supabase-js@2";

Deno.serve(async (req) => {
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ ok: false, error: "method" }), { status: 405 });
  }
  let body: Record<string, string> = {};
  try { body = await req.json(); } catch { /* handled below */ }
  const phoneHash = body.phone_hash ?? "";
  const tokenHash = body.auth_token_hash ?? "";
  if (!phoneHash || !tokenHash) {
    return new Response(JSON.stringify({ ok: false, error: "bad_request" }), { status: 400 });
  }
  const ip = (req.headers.get("x-forwarded-for") ?? "").split(",")[0].trim();

  const supabase = createClient(
    Deno.env.get("SUPABASE_URL") ?? "",
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
  );
  const { data: allow, error: rpcErr } = await supabase.rpc("wesal_turn_allow", {
    p_phone_hash: phoneHash,
    p_auth_token_hash: tokenHash,
    p_ip: ip,
  });
  if (rpcErr || !allow?.ok) {
    const code = allow?.error === "unauthorized" ? 401 : 429;
    return new Response(JSON.stringify({ ok: false, error: allow?.error ?? "denied" }), { status: code });
  }

  const keyId = Deno.env.get("CLOUDFLARE_TURN_KEY_ID") ?? "";
  const apiToken = Deno.env.get("CLOUDFLARE_TURN_API_TOKEN") ?? "";
  if (!keyId || !apiToken) {
    return new Response(JSON.stringify({ ok: false, error: "turn_not_configured" }), { status: 501 });
  }

  const cf = await fetch(
    `https://rtc.live.cloudflare.com/v1/turn/keys/${keyId}/credentials/generate`,
    {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${apiToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ ttl: 12 * 3600 }),
    },
  );
  if (!cf.ok) {
    return new Response(JSON.stringify({ ok: false, error: "cloudflare_failed" }), { status: 502 });
  }
  const creds = await cf.json();
  return new Response(JSON.stringify({ ok: true, iceServers: creds.iceServers, ttl: 12 * 3600 }), {
    headers: { "Content-Type": "application/json" },
  });
});
