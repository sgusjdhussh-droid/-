// Live probe of Wesal's instant-delivery path, driven by the OFFICIAL
// Supabase client. Two purposes:
//   1. prove the server path works end to end (message -> trigger ->
//      realtime.send -> websocket ping),
//   2. print the exact wire frames the official client speaks, so the
//      Android client can mirror them without guessing.
//
// Usage: node scripts/realtime_probe.mjs

import crypto from "node:crypto";
import { createClient } from "@supabase/supabase-js";

const BASE_URL = "https://rwxfdtlsllzdgxrujcsb.supabase.co";
const ANON_KEY =
  "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." +
  "eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InJ3eGZkdGxzbGx6ZGd4cnVqY3NiIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTE5MjEyOTgsImV4cCI6MjEwNzQ5NzI5OH0." +
  "WHKZXHsKpA9EuizJFTivOHOQKgxETKzotkrmGceMN80";

const FRAMES = [];
const SENT = [];
function note(line) {
  console.log(line);
  FRAMES.push(line);
}
function emitAnnotation(title, body) {
  const clean = body.replace(/%/g, "%25").replace(/\r/g, "%0D").replace(/\n/g, "%0A");
  console.log(`::error title=${title}::${clean.slice(0, 3800)}`);
}

// --- capture the raw websocket traffic -------------------------------
const NativeWS = globalThis.WebSocket;
globalThis.WebSocket = class extends NativeWS {
  constructor(url, protocols) {
    super(url, protocols);
    note(`[ws open] ${url}`);
    this.addEventListener("message", (e) => note(`[ws<-] ${e.data}`));
    this.addEventListener("close", (e) => note(`[ws close] code=${e.code} reason=${e.reason}`));
    this.addEventListener("error", () => note("[ws error]"));
  }
  send(data) {
    note(`[ws->] ${data}`);
    SENT.push(String(data));
    return super.send(data);
  }
};

async function rpc(name, body) {
  const res = await fetch(`${BASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: ANON_KEY,
      Authorization: `Bearer ${ANON_KEY}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
  if (!res.ok) throw new Error(`rpc ${name} HTTP ${res.status}: ${(await res.text()).slice(0, 200)}`);
  return res.json();
}

async function main() {
  const token = crypto.randomUUID().replace(/-/g, "");
  const topic = `nt:${token}`;
  const code = "CI-RT-" + crypto.randomUUID().slice(0, 8).toUpperCase();
  const room = crypto.createHash("sha256").update(`wesal:v1:room:${code}`).digest("hex");
  const devA = "ci_rt_a_" + crypto.randomUUID().slice(0, 8);
  const devB = "ci_rt_b_" + crypto.randomUUID().slice(0, 8);
  const phone = "+2015" + Array.from({ length: 8 }, () => Math.floor(Math.random() * 10)).join("");
  const phoneHash = crypto.createHash("sha256").update(`wesal:v3:phone:${phone}`).digest("hex");
  const authHash = crypto.createHash("sha256").update(`wesal:v3:auth:${crypto.randomUUID()}${crypto.randomUUID()}`).digest("hex");
  let r = await rpc("wesal_register_phone", {
    p_phone_hash: phoneHash, p_phone_display: phone, p_display_name: "CI Realtime",
    p_account_id: devA, p_auth_token_hash: authHash, p_identity_pub_spki: "R".repeat(120),
    p_pin_verifier_hash: null, p_priv_backup_enc: null,
  });
  if (r.ok !== true) throw new Error(`register sender failed: ${JSON.stringify(r)}`);

  note(`[setup] room=${room.slice(0, 12)}… token=${token.slice(0, 8)}…`);

  r = await rpc("wesal_create_room", {
    p_room_hash: room,
    p_device_id: devA,
    p_display_name_enc: "enc_a",
  });
  if (r.ok !== true) throw new Error(`create failed: ${JSON.stringify(r)}`);
  r = await rpc("wesal_join_room", {
    p_room_hash: room,
    p_device_id: devB,
    p_display_name_enc: "enc_b",
  });
  if (r.ok !== true) throw new Error(`join failed: ${JSON.stringify(r)}`);
  r = await rpc("wesal_set_notify_token", {
    p_room_hash: room,
    p_device_id: devB,
    p_token: token,
  });
  if (r.ok !== true) throw new Error(`set_notify_token failed: ${JSON.stringify(r)}`);
  note("[setup] room + notify token ready ✅");

  const supabase = createClient(BASE_URL, ANON_KEY, {
    realtime: { params: { eventsPerSecond: 10 } },
  });

  let ping = null;
  const channel = supabase
    .channel(topic, {
      config: {
        broadcast: { ack: false, self: false },
        presence: { key: "" },
        postgres_changes: [],
        private: false,
      },
    })
    .on("broadcast", { event: "msg" }, (payload) => {
      note(`[PING] ${JSON.stringify(payload)}`);
      ping = payload;
    })
    .on("broadcast", { event: "*" }, (payload) => {
      note(`[PING-ANY] ${JSON.stringify(payload)}`);
    });

  const status = await new Promise((resolve) => {
    channel.subscribe((s) => resolve(s));
  });
  note(`[subscribe] status=${status}`);
  if (status !== "SUBSCRIBED") {
    emitAnnotation("Realtime probe FAILED", `subscribe status=${status}\n` + FRAMES.slice(-6).join("\n"));
    throw new Error(`subscribe status=${status}`);
  }

  r = await rpc("wesal_send_message", {
    p_room_hash: room,
    p_device_id: devA,
    p_client_msg_id: "msg_rt_" + crypto.randomUUID().slice(0, 8),
    p_msg_type: "text",
    p_payload_enc: "iv_ct",
    p_presence: true,
    p_phone_hash: phoneHash,
    p_auth_token_hash: authHash,
  });
  if (r.ok !== true) throw new Error(`send failed: ${JSON.stringify(r)}`);
  note("[setup] message sent ✅");

  const deadline = Date.now() + 25000;
  while (Date.now() < deadline && !ping) {
    await new Promise((r2) => setTimeout(r2, 250));
  }

  const evidence = FRAMES.slice(-6).join("\n");
  if (ping) {
    emitAnnotation("Realtime probe OK", "PING RECEIVED\nSENT:\n" + SENT.join("\n") + "\n" + evidence);
    note("REALTIME_PING_OK");
    process.exit(0);
  }
  emitAnnotation("Realtime probe FAILED", "NO PING\nSENT:\n" + SENT.join("\n") + "\n" + evidence);
  throw new Error("no realtime ping received");
}

main().catch((err) => {
  console.log(`REALTIME_PROBE_FAILED: ${err.message}`);
  emitAnnotation("Realtime probe ERROR", `${err.message}\n` + FRAMES.slice(-6).join("\n"));
  process.exit(1);
});
