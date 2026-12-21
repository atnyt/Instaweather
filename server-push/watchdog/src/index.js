// Independent watchdog (v2): cron every 1 min, reads main worker's
// heartbeat + last weather run straight from shared D1.
// Down = heartbeat older than 90s (main writes it every minute),
// or weather check older than 12 min while heartbeat lives.
// Alert once per episode, recovery notice once. Direct FCM push
// when this worker has its own FCM secrets (set by Asif in the
// dashboard: FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY —
// same values as main worker); until then falls back to main
// /alert-down + /alert-ok (works while main HTTP is alive, which
// covers cron-chain death; whole-Cloudflare outage is covered by
// the external email healthcheck, not by this worker).
// Device token is read from D1 sync inside the worker, never logged.
const MAIN = "https://instaweather-push.pallobhasan62.workers.dev";
const HB_STALE_MS = 90 * 1000;
const RUN_STALE_MS = 12 * 60 * 1000;

async function kvGet(env, k) {
  try {
    const r = await env.DB.prepare("SELECT v FROM kv WHERE k=?").bind(k).first();
    return r ? JSON.parse(r.v) : null;
  } catch { return null; }
}
async function kvPut(env, k, v) {
  try {
    await env.DB.prepare(
      "INSERT INTO kv(k,v,exp) VALUES(?,?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v, exp=excluded.exp")
      .bind(k, JSON.stringify(v), Date.now() + 30 * 24 * 3600 * 1000).run();
  } catch {}
}

// ---- direct FCM (same pattern as main worker) ----
function b64url(s) {
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
function b64urlBytes(b) {
  let s = ""; for (const x of b) s += String.fromCharCode(x);
  return b64url(s);
}
async function importKey(pem) {
  const body = pem.replace(/\\n/g, "\n")
    .replace("-----BEGIN PRIVATE KEY-----", "")
    .replace("-----END PRIVATE KEY-----", "").replace(/\s/g, "");
  const der = Uint8Array.from(atob(body), c => c.charCodeAt(0));
  return crypto.subtle.importKey("pkcs8", der.buffer,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
}
async function sendDirect(env, title, body, type) {
  if (!env.FCM_PROJECT_ID || !env.FCM_CLIENT_EMAIL || !env.FCM_PRIVATE_KEY)
    return { ok: false, error: "own FCM secrets not set" };
  const sync = await kvGet(env, "sync");
  const token = (sync && sync.token) || env.DEVICE_TOKEN;
  if (!token) return { ok: false, error: "no device token" };
  const now = Math.floor(Date.now() / 1000);
  const unsigned = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" })) + "." +
    b64url(JSON.stringify({
      iss: env.FCM_CLIENT_EMAIL,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600,
    }));
  const key = await importKey(env.FCM_PRIVATE_KEY);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key,
    new TextEncoder().encode(unsigned));
  const jwt = unsigned + "." + b64urlBytes(new Uint8Array(sig));
  const tr = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
    body: "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=" + jwt,
  });
  const td = await tr.json();
  if (!td.access_token) return { ok: false, error: "oauth failed" };
  const message = {
    token,
    notification: { title, body },
    data: { type, alertId: type + "-" + Date.now().toString(36), title, body },
    android: { priority: "HIGH", ttl: "3600s",
      notification: { channel_id: "alerts", sound: "default", tag: "server-down" } },
  };
  const res = await fetch(
    "https://fcm.googleapis.com/v1/projects/" + env.FCM_PROJECT_ID + "/messages:send",
    { method: "POST",
      headers: { Authorization: "Bearer " + td.access_token, "content-type": "application/json" },
      body: JSON.stringify({ message }) });
  return { ok: res.ok, status: res.status };
}

async function notify(env, down, reason) {
  const title = down ? "Instaweather server problem" : "Instaweather server back";
  const body = down
    ? "Weather server check stopped. Always-on started on your phone."
    : "Weather server is working again. Always-on off.";
  const type = down ? "server_down" : "server_ok";
  // Direct push first (works even if main worker is gone).
  try {
    const r = await sendDirect(env, title, body, type);
    if (r.ok) return { alerted: true, via: "direct" };
  } catch {}
  // Fallback: main worker sends it (cron dead but HTTP alive).
  try {
    const r = await env.MAIN.fetch(MAIN + (down ? "/alert-down" : "/alert-ok"), {
      method: "POST",
      headers: { "x-test-secret": env.TEST_SECRET || "", "content-type": "application/json" },
      body: JSON.stringify({ reason }), signal: AbortSignal.timeout(10000),
    });
    return { alerted: r.ok, via: "main" };
  } catch { return { alerted: false, via: "none" }; }
}

async function check(env, simulate) {
  const now = Date.now();
  let down = false, reason = "";
  if (simulate) { down = true; reason = "simulated"; }
  else {
    const hb = await kvGet(env, "heartbeat");
    const last = await kvGet(env, "lastrun");
    const hbAge = hb && hb.at ? now - hb.at : null;
    const runAge = last && last.at ? now - Date.parse(last.at) : null;
    if (hbAge == null) {
      // Heartbeat not started yet (main not redeployed): fall back
      // to weather-run age so we never false-alarm during rollout.
      if (runAge == null || runAge > RUN_STALE_MS) { down = true; reason = "no heartbeat, last run age " + runAge; }
    } else if (hbAge > HB_STALE_MS) {
      // Pre-alarm direct verify: one /health call; a fresh heartbeat
      // there means D1 read lag, not a dead server -> no false alarm.
      let fresh = false;
      try {
        const r = await fetch(MAIN + "/health", { signal: AbortSignal.timeout(5000) });
        const h = await r.json();
        fresh = h && h.heartbeatAgeSec != null && h.heartbeatAgeSec <= 90;
      } catch {}
      if (!fresh) { down = true; reason = "heartbeat age " + Math.round(hbAge / 1000) + "s"; }
    }
    else if (runAge != null && runAge > RUN_STALE_MS) { down = true; reason = "weather check age " + Math.round(runAge / 1000) + "s"; }
  }
  const st = (await kvGet(env, "watchdog-state")) || {};
  let result = { alerted: false, via: null };
  if (down && !st.down) result = await notify(env, true, reason);
  else if (!down && st.down) result = await notify(env, false, "recovered");
  else if (simulate) result = await notify(env, true, reason);
  const next = { lastCheck: now, down, reason,
    lastAlert: result.alerted && down ? now : (st.lastAlert || null),
    via: result.via || st.via || null,
    directPushConfigured: !!(env.FCM_PROJECT_ID && env.FCM_CLIENT_EMAIL && env.FCM_PRIVATE_KEY) };
  await kvPut(env, "watchdog-state", next);
  return { ok: true, ...next, alerted: result.alerted };
}

export default {
  async scheduled(e, env, ctx) {
    ctx.waitUntil((async () => {
      await check(env, false);
      if (env.WATCHDOG) { // DO alarm 10s chain, cron re-arms it
        const stub = env.WATCHDOG.get(env.WATCHDOG.idFromName("main"));
        await stub.fetch("https://watchdog/start").catch(() => {});
      }
    })());
  },
  async fetch(req, env) {
    const u = new URL(req.url);
    if (u.pathname === "/status") {
      const st = await kvGet(env, "watchdog-state");
      return Response.json({ ok: true, ...(st || {}),
        directPushConfigured: !!(env.FCM_PROJECT_ID && env.FCM_CLIENT_EMAIL && env.FCM_PRIVATE_KEY) });
    }
    if (u.pathname === "/simulate-down") {
      if (!env.TEST_SECRET || req.headers.get("x-test-secret") !== env.TEST_SECRET)
        return Response.json({ ok: false, error: "forbidden" }, { status: 403 });
      return Response.json(await check(env, true));
    }
    return new Response("Instaweather watchdog");
  },
};

// Watchdog Durable Object: alarm every 10s runs the same check, so
// detection = 90s limit + at most ~10s (+1-2s direct verify).
export class WatchdogDO {
  constructor(state, env) { this.state = state; this.env = env; }
  async fetch() {
    const cur = await this.state.storage.getAlarm();
    if (!cur || cur < Date.now()) await this.state.storage.setAlarm(Date.now() + 1000);
    return new Response("ok");
  }
  async alarm() {
    try { await check(this.env, false); } catch {}
    await this.state.storage.setAlarm(Date.now() + 10000);
  }
}
