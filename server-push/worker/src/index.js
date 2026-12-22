// Instaweather server-push Worker — Cloudflare free tier, cron */5 * * * *.
// Mirrors the app alert rules/text/thresholds in WeatherEngine.java as
// closely as a server can (no radar, no moon notice — those stay on
// the phone). NO secrets in code; everything comes from Worker env:
//
//   Required: FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY (PEM,
//             \n escaped ok), DEVICE_TOKEN (app FCM token), TEST_SECRET
//   Optional location: LAT, LON, PLACE_NAME (app /sync overrides)
//   Optional source keys (absent = that source silently skipped):
//             WEATHERAPI_KEY, OPENWEATHER_KEY, RAINBOW_KEY,
//             XWEATHER_CLIENT_ID, XWEATHER_CLIENT_SECRET,
//             GOOGLE_WEATHER_KEY
//
// State (sync, baseline, dedupe, source cache, quota ledger) lives in
// D1 (binding DB, table kv) when bound — persistent across colos.
// Falls back to the Cache API when DB is not bound (per-colo,
// evictable, best-effort). D1 chosen over KV: free KV allows only
// 1,000 writes/day and cron state writes exceed that; D1 free allows
// far more. Optional HEALTHCHECK_URL (or HEALTHCHECK_PING_URL) env: pinged after each cron run
// (dead-man switch; absent = skipped).
//
// Endpoints:
//   GET  /health     public status JSON (no secrets, no coordinates)
//   POST /test       header x-test-secret == TEST_SECRET -> test push
//   POST /wake-test  same auth -> silent data push {type:"loc"}
//   POST /alert-down watchdog (x-test-secret) -> DATA-ONLY control
//   POST /alert-ok   push {type:server_down|server_ok, controlId, ts,
//                    title, body} in data, NO notification payload
//                    (app renders it; emergency weather alerts keep
//                    their notification payload). Optional body
//                    {controlId, ts, title, body} reuses that exact
//                    control (watchdog fallback/resend); simulate:true
//                    sends without writing any control state.
//   POST /ack        header x-app-secret == device token (env
//                    DEVICE_TOKEN or stored sync token), JSON
//                    {controlId, type, ts} -> marks control acked.
//                    Unknown/simulated controlId: 200 ignored.
//   POST /sync       header x-app-secret must equal the current device
//                    token (env DEVICE_TOKEN or the stored token).
//                    Body JSON: {lat, lon, name, token,
//                    route:{lat,lon,name} | null, departure}
//                    departure = epoch ms or ISO string. On token
//                    rotation the app sends the OLD token in the
//                    header and the NEW token in the body.
//
// FCM priority: HIGH only sev2/sev3 alerts + server_down; NORMAL
// for loc/pending_wake/sev1/server_ok/test. collapse_key on loc
// ("loc") and control pushes ("control"). Unacked pending alerts
// repush: sev3 at +10/+30 min, sev2 once at +30 min (test keys
// excluded). Main source (Open-Meteo) failing 2 checks in a row =
// one sev2 source_down alert + healthchecks /fail ping; recovery
// sends a sev1 source_ok notice. Open-Meteo calls are counted in
// the quota ledger (10,000/day): blend lightens to 3 models at
// >=90% and skips at >=100%; the main call is never stopped.
//
// v3.85 BMD CAP: official feed cap.bmd.gov.bd/api/cap/rss.xml
// polled 15-min (ETag conditional GET, exponential backoff on
// failure, GUID dedupe, sender/expiry/area validated). Any BMD
// failure is silent: the normal weather system is the fallback.
// v3.85 FCM delivery mapa: delivery/<alertId> ledger records
// created/sent/FCM-ok/received/shown/sound/stopped times; ack
// stages update it. POST /delivery-stats (device auth) returns
// recent alerts + latency aggregates + likely delay cause.
//
// Control state: D1/Cache key "control-last" {controlId, type, ts,
// title, body, ackedAt, attempts, lastSentAt, lastAttemptAt}
// (attempts = FCM-accepted sends), shared with the watchdog worker
// via the same D1. No ack within ~3 min -> same controlId resent,
// max 3 resends, only while state still matches (watchdog checks
// every 10s; this worker's 1-min cron is the backup resender).

const DEFAULT_LAT = 23.5596; // Muktarpur, Munshiganj (saved place)
const DEFAULT_LON = 90.5268;
const DEFAULT_NAME = "Muktarpur, Munshiganj";
const VGHS_LAT = 23.8433, VGHS_LON = 90.3978;
const MODELS = ["ecmwf_ifs", "gfs_seamless", "icon_seamless", "jma_seamless",
  "ukmo_seamless", "meteofrance_seamless", "gem_seamless",
  "cma_grapes_global", "ecmwf_aifs025"];
// Quota ledger caps = SERVER share only, so app+server together stay
// inside each free limit (balance, neither side starves):
//  rainbow    free 10,000/mo shared: server 5,000 (10-min tier
//             ~4,320/mo) + app ~4,320 = ~8,640 total.
//  weatherapi free 100,000/mo: server 45,000 (15-min tier ~2,880).
//  openweather classic free: server 45,000 (15-min tier ~2,880).
//  xweather   free 15,000 accesses/mo, lightning poll = 10 accesses,
//             server-only (app polling off): 1,350 polls = 13,500.
//  google     Demo 100/day shared: server 45/day cap (hourly tier
//             ~24/day) + app guard 45/day = <=90 total.
// At >=90% of a cap only ESSENTIAL sources keep calling (rain
// nowcast + lightning); sky-vote sources pause and serve stale
// cache, so quota can never silently run out mid-period.
const QUOTA = {
  rainbow:     { cap: 5000,  period: "month", essential: true },
  weatherapi:  { cap: 45000, period: "month", essential: false },
  openweather: { cap: 45000, period: "month", essential: false },
  xweather:    { cap: 900,  period: "month", essential: true }, // v3.83 partition: server 900 + app local reserve 450 + safety 150 = 1500 polls
  google:      { cap: 45,    period: "day",   essential: false },
  // openmeteo free 10,000/day: COUNTED only (ledgerCount), never
  // ledgerAllow-gated, so the main call can never be stopped by
  // the guard. At >=90% the 9-model blend lightens to 3 models,
  // at >=100% blend skips; main + route + AQI keep counting.
  openmeteo:   { cap: 10000, period: "day",   essential: true },
};
const QUOTA_GUARD = 0.9;
// Control push (server_down/server_ok) — keep in sync with
// watchdog/src/index.js.
const CONTROL_TTL_SEC = 900;
const CONTROL_RESEND_AFTER_MS = 3 * 60 * 1000;
const CONTROL_MAX_RESENDS = 3;

let ENV = null;
export default {
  async scheduled(event, env, ctx) {
    ENV = env;
    // Cron every 1 min: heartbeat each minute (watchdog detects a
    // dead chain in ~90s), full weather check every 5 min as before
    // (quota unchanged). Self-heal: if the last weather run is
    // >12 min old (missed cron), run it now regardless of minute.
    ctx.waitUntil((async () => {
      await cachePut("heartbeat", { at: Date.now() }, 3600).catch(() => {});
      await ensureHeartbeat(env).catch(() => {}); // DO alarm 20s chain
      // Backup ack-resender (watchdog is primary, every 10s): if a
      // control push got no ack in ~3 min, resend same controlId.
      await maybeResendControl(env).catch(() => {});
      // Unacked sev2/sev3 pending repush (+10/+30, +30) each minute.
      await maybeRepushPending(env).catch(() => {});
      await materializeDelayedPending().catch(() => {}); // v3.58 delayed test
      await maybePollBmdCap(env).catch(() => {}); // v3.85 BMD CAP
      const min = new Date().getUTCMinutes();
      let due = min % 5 === 0;
      let fast = false;
      if (!due) {
        // Super-fast risk mode (v3.55): previous check saw
        // thunder/rain/lightning/route risk, so check every
        // 1 min until risk clears. Daily cap 360 fast runs
        // (6h) so quota can never run away.
        const rm = await cacheGet("riskmode").catch(() => null);
        if (rm && rm.until > Date.now()) {
          const dayKey = "riskday/" + new Date().toISOString().slice(0, 10);
          const used = (await cacheGet(dayKey).catch(() => null)) || { n: 0 };
          if (used.n < 360) {
            due = true; fast = true;
            await cachePut(dayKey, { n: used.n + 1 }, 2 * 24 * 3600).catch(() => {});
          }
        }
      }
      if (!due) {
        const last = await cacheGet("lastrun").catch(() => null);
        if (!last || !last.at || Date.now() - Date.parse(last.at) > 12*60*1000) due = true;
      }
      if (due) {
        const lock = await claimRunCheck().catch(() => null);
        if (lock) {
          let ok = false;
          try { ok = await runCheck(env, fast) !== false; }
          catch (e) {
            await saveLastRun(Date.now(), { runCheck: "err:" +
              String(e && e.message || e).slice(0, 80) }, []).catch(() => {});
          } finally { await releaseRunCheck(lock).catch(() => {}); }
          if (ok) await pingHealth(env);
        }
      }
    })().catch(() => {}));
  },
  async fetch(req, env) {
    ENV = env;
    const url = new URL(req.url);
    try {
      if (url.pathname === "/health") {
        if (req.method !== "GET") return json({ ok: false, error: "GET only" }, 405);
        return health(env);
      }
      if (url.pathname === "/simulate") {
        // Fake rain/thunder through the same alert text/title path.
        // No source calls (no quota), no state writes (no dedupe or
        // baseline pollution); type "sim" maps to no local alert key
        // in the app, so real alerts are never suppressed by a test.
        if (!env.TEST_SECRET || !safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET))
          return json({ ok: false, error: "forbidden" }, 403);
        const sync = await cacheGet("sync");
        const token = (sync && sync.token) || env.DEVICE_TOKEN;
        if (!token) return json({ ok: false, error: "no device token" }, 500);
        const place = (sync && sync.name) || env.PLACE_NAME || DEFAULT_NAME;
        const now = Date.now(), code = 95, temp = 17;
        const fresh = [
          { key: "thunder", sev: 3, text: "Thunderstorm happening now. If you are outside, go to a safe place." },
          { key: "heavy_rain", sev: 3, text: "Heavy rain falling. Roads may flood, move carefully." },
        ];
        const idem = req.headers.get("idempotency-key") || "";
        if (idem) { const prev = await cacheGet("simidem/"+idem).catch(()=>null);
          if (prev) return json({ ok:true, duplicate:true, alertId: prev.alertId }); }
        const title = "Emergency";
        const body = fresh.map(a => a.text).join("\n") +
          `\n${place} - now ${temp}°C, ${condition(code)} (Test)`;
        const r = await sendPush(env, token, {
          title, body,
          data: { type: "sim", alertId: idem ? "sim-"+idem.slice(0,64) : "sim-" + now.toString(36),
            key: "sim", keys: "sim", sev: "3", title, body, ts: String(now) },
          tag: "sim",
        });
        if (idem && r.ok) await cachePut("simidem/"+idem, { alertId: "sim-"+idem.slice(0,64), at: now }, 3600).catch(()=>{});
        return json({ ...r, simulated: fresh.map(a => a.key) }, r.ok ? 200 : 502);
      }
      if (url.pathname === "/test" || url.pathname === "/wake-test") {
        if (!env.TEST_SECRET || !safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET))
          return json({ ok: false, error: "forbidden" }, 403);
        const sync = await cacheGet("sync");
        const token = (sync && sync.token) || env.DEVICE_TOKEN;
        if (!token) return json({ ok: false, error: "no device token" }, 500);
        const r = url.pathname === "/test"
          ? await sendPush(env, token, {
              title: "Instaweather test", body: "Server push is working.",
              data: { type: "test", alertId: "test-" + Date.now().toString(36) },
            })
          : await sendPush(env, token, { data: { type: "loc", ts: String(Date.now()) } });
        return json(r, r.ok ? 200 : 502);
      }
      if (url.pathname === "/alert-down" || url.pathname === "/alert-ok") {
        // Watchdog control push (data-only, see alertControl).
        return alertControl(req, env, url.pathname === "/alert-down");
      }
      if (url.pathname === "/ack") return ack(req, env);
      if (url.pathname === "/pending-alerts") return pendingList(req, env);
      if (url.pathname === "/delivery-stats") return deliveryStats(req, env);
      if (url.pathname === "/pending-test") return pendingTest(req, env);
      if (url.pathname === "/pending-test-delayed") return pendingTestDelayed(req, env);
      if (url.pathname === "/sync") {
        if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
        return sync(req, env);
      }
      return new Response("Instaweather push server");
    } catch (e) {
      return json({ ok: false, error: String(e && e.message || e) }, 500);
    }
  },
};

// ---------------- endpoints ----------------

async function cacheGetRO(name) {
  if (ENV && ENV.DB) {
    try {
      const row = await ENV.DB.prepare("SELECT v, exp FROM kv WHERE k = ?")
        .bind(name).first();
      if (row) return row.exp > Date.now() ? JSON.parse(row.v) : null;
    } catch {}
  }
  try {
    const r = await caches.default.match(cacheKey(name));
    return r ? await r.json() : null;
  } catch { return null; }
}
async function health(env) {
  const last = await cacheGetRO("lastrun").catch(() => null);
  const hb = await cacheGetRO("heartbeat").catch(() => null);
  const lastRunAgeSec = last && last.at
    ? Math.max(0, Math.round((Date.now() - Date.parse(last.at)) / 1000)) : null;
  const heartbeatAgeSec = hb && hb.at
    ? Math.max(0, Math.round((Date.now() - hb.at) / 1000)) : null;
  const bmd = await cacheGetRO("bmdcap").catch(() => null);
  const dsum = deliverySummary(
    (await cacheGetRO("delivery-recent").catch(() => null)) || []);
  return json({
    ok: true,
    bmdCap: bmd ? { lastPollAgeSec: bmd.lastPollAt
        ? Math.max(0, Math.round((Date.now() - bmd.lastPollAt) / 1000)) : null,
      fails: bmd.fails || 0, lastAlertAt: bmd.lastAlertAt || null } : null,
    delivery: dsum,
    down: (heartbeatAgeSec == null && lastRunAgeSec == null)
      || (heartbeatAgeSec != null && heartbeatAgeSec > 90)
      || (lastRunAgeSec != null && lastRunAgeSec > 720),
    time: new Date().toISOString(),
    lastRunAgeSec,
    heartbeatAgeSec,
    healthcheckConfigured: !!(env.HEALTHCHECK_URL || env.HEALTHCHECK_PING_URL),
  });
}
const RUNCHECK_LOCK_MS = 240 * 1000;
let runCheckInFlight = false;
async function claimRunCheck() {
  if (!ENV || !ENV.DB) {
    if (runCheckInFlight) return null;
    runCheckInFlight = true; return { mem: true };
  }
  await dbInit();
  const now = Date.now();
  const row = await ENV.DB.prepare("SELECT v FROM kv WHERE k = ?")
    .bind("runcheck-lock").first();
  if (row) { try { if ((JSON.parse(row.v).until || 0) > now) return null; } catch {} }
  const v = JSON.stringify({ owner: crypto.randomUUID(), until: now + RUNCHECK_LOCK_MS });
  const exp = now + RUNCHECK_LOCK_MS + 60000;
  const r = row
    ? await ENV.DB.prepare("UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
        .bind(v, exp, "runcheck-lock", row.v).run()
    : await ENV.DB.prepare("INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) ON CONFLICT(k) DO NOTHING")
        .bind("runcheck-lock", v, exp).run();
  return (r && r.meta && r.meta.changes === 1) ? { v } : null;
}
async function releaseRunCheck(lock) {
  if (!lock) return;
  if (lock.mem) { runCheckInFlight = false; return; }
  await ENV.DB.prepare("UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
    .bind(JSON.stringify({ owner: null, until: 0 }), Date.now() + 60000,
      "runcheck-lock", lock.v).run();
}

// ---------------- control push (server_down / server_ok) ----------------
// Data-only: sendPush is called WITHOUT title, so no notification
// payload is attached; title/body travel in data for the app to
// render. Emergency weather alerts still pass title (visible).

function newControl(down, simulate) {
  return {
    controlId: (simulate ? "sim-" : down ? "down-" : "ok-") +
      crypto.randomUUID(),
    type: down ? "server_down" : "server_ok",
    ts: Date.now(),
    title: down ? "Instaweather server problem" : "Instaweather server back",
    body: down
      ? "Weather server check stopped. Always-on started on your phone."
      : "Weather server is working again. Always-on off.",
    ackedAt: null, attempts: 0, lastSentAt: null, lastAttemptAt: null,
  };
}
function controlSummary(c) {
  if (!c) return null;
  return {
    controlId: c.controlId, type: c.type, ts: c.ts,
    acked: !!c.ackedAt, ackedAt: c.ackedAt || null,
    attempts: c.attempts || 0,
    resends: Math.max(0, (c.attempts || 0) - 1),
    lastSentAt: c.lastSentAt || null,
    pendingAck: !c.ackedAt && (c.attempts || 0) > 0,
  };
}
// Read-modify-write "control-last" with a conditional UPDATE on the
// old value when D1 is bound, so watchdog, this worker and an
// incoming /ack cannot overwrite each other (an ack landing
// mid-resend is never lost; only one worker wins a resend claim).
// mutator(cur) returns the next record or null to leave untouched.
// Cache fallback (no D1) is best-effort read-modify-write.
async function updateControl(mutator) {
  if (ENV && ENV.DB) {
    for (let i = 0; i < 4; i++) {
      let row;
      try {
        await dbInit();
        row = await ENV.DB.prepare("SELECT v, exp FROM kv WHERE k = ?")
          .bind("control-last").first();
      } catch { return { value: null, changed: false }; }
      const cur = row && !(row.exp && row.exp <= Date.now())
        ? JSON.parse(row.v) : null;
      const next = mutator(cur ? { ...cur } : null);
      if (!next) return { value: cur, changed: false };
      const exp = Date.now() + 30 * 24 * 3600 * 1000;
      try {
        const r = row
          ? await ENV.DB.prepare("UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
              .bind(JSON.stringify(next), exp, "control-last", row.v).run()
          : await ENV.DB.prepare(
              "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) ON CONFLICT(k) DO NOTHING")
              .bind("control-last", JSON.stringify(next), exp).run();
        if (r && r.meta && r.meta.changes === 1)
          return { value: next, changed: true };
      } catch { return { value: cur, changed: false }; }
    }
    return { value: await cacheGet("control-last").catch(() => null),
      changed: false };
  }
  const cur = await cacheGet("control-last").catch(() => null);
  const next = mutator(cur ? { ...cur } : null);
  if (!next) return { value: cur, changed: false };
  await cachePut("control-last", next, 30 * 24 * 3600);
  return { value: next, changed: true };
}
async function recordControlSent(controlId) {
  const now = Date.now();
  await updateControl(cur =>
    cur && cur.controlId === controlId
      ? { ...cur, attempts: (cur.attempts || 0) + 1,
          lastSentAt: now, lastAttemptAt: now }
      : null);
}
function sendControlPush(env, token, control) {
  return sendPush(env, token, {
    ttlSec: CONTROL_TTL_SEC,
    data: { type: control.type, controlId: control.controlId,
      alertId: control.controlId, title: control.title, body: control.body,
      ts: String(control.ts) },
  });
}

// POST /alert-down | /alert-ok (watchdog, x-test-secret auth).
// Body may carry {controlId, ts, title, body} to reuse that exact
// control (fallback after direct failure, or ack-resend); without
// it a fresh control is created. simulate:true sends an ephemeral
// control and writes NO state (simulation isolation).
async function alertControl(req, env, down) {
  if (!env.TEST_SECRET || !safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET))
    return json({ ok: false, error: "forbidden" }, 403);
  let body = {};
  const text = await req.text().catch(() => "");
  if (text) {
    if (text.length > 2048) return json({ ok: false, error: "too large" }, 413);
    try { body = JSON.parse(text); }
    catch { return json({ ok: false, error: "bad json" }, 400); }
  }
  const type = down ? "server_down" : "server_ok";
  if (body.type && body.type !== type)
    return json({ ok: false, error: "type mismatch" }, 400);
  const sync = await cacheGet("sync");
  const token = (sync && sync.token) || env.DEVICE_TOKEN;
  if (!token) return json({ ok: false, error: "no device token" }, 500);
  const givenId = typeof body.controlId === "string" &&
    /^[A-Za-z0-9-]{1,128}$/.test(body.controlId) ? body.controlId : null;
  const givenTs = typeof body.ts === "number" && body.ts > 0 &&
    body.ts <= Date.now() + 5 * 60 * 1000 ? Math.round(body.ts) : null;

  if (body.simulate === true) {
    const control = { ...newControl(down, true),
      ...(givenId ? { controlId: givenId } : {}),
      ...(givenTs ? { ts: givenTs } : {}) };
    if (typeof body.title === "string") control.title = body.title.slice(0, 120);
    if (typeof body.body === "string") control.body = body.body.slice(0, 500);
    const r = await sendControlPush(env, token, control);
    return json({ ...r, simulated: true, controlId: control.controlId,
      type, ts: control.ts }, r.ok ? 200 : 502);
  }

  const now = Date.now();
  let control = null, alreadyAcked = false, alreadySent = false;
  await updateControl(cur => {
    alreadyAcked = false; alreadySent = false;
    if (givenId && cur && cur.controlId === givenId && cur.type === type) {
      control = cur;
      if (cur.ackedAt) { alreadyAcked = true; return null; }
      // FCM-accepted <3 min ago (e.g. watchdog retry after a lost
      // response): do not burn a resend; ack-resend path covers it.
      if ((cur.attempts || 0) > 0 &&
          now - (cur.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS) {
        alreadySent = true; return null;
      }
      control = { ...cur, lastAttemptAt: now };
      return control;
    }
    control = { ...newControl(down, false), lastAttemptAt: now };
    if (givenId) control.controlId = givenId;
    if (givenTs) control.ts = givenTs;
    if (typeof body.title === "string") control.title = body.title.slice(0, 120);
    if (typeof body.body === "string") control.body = body.body.slice(0, 500);
    return control;
  });
  if (!control) return json({ ok: false, error: "state unavailable" }, 503);
  if (alreadyAcked)
    return json({ ok: true, acked: true, controlId: control.controlId,
      type, ts: control.ts });
  if (alreadySent)
    return json({ ok: true, alreadySent: true, controlId: control.controlId,
      type, ts: control.ts });
  const r = await sendControlPush(env, token, control);
  if (r.ok) await recordControlSent(control.controlId);
  return json({ ...r, controlId: control.controlId, type, ts: control.ts },
    r.ok ? 200 : 502);
}

// ---------------- pending alerts (v3.54) ----------------
// Every real alert is stored pending until the app acks it was
// shown. Screen off / app frozen: push may not arrive, pending
// stays. App open: POST /pending flushes pending + new check.
// Expiry sev3 6h, sev2 3h, sev1 1h; max 20 rows, expired pruned.
function pendingExpiryMs(sev) {
  return (sev >= 3 ? 6 : sev === 2 ? 3 : 1) * 3600 * 1000;
}
let pendingReady = false;
async function pendingInit() {
  if (!ENV || !ENV.DB) return false;
  if (pendingReady) return true;
  await dbInit();
  await ENV.DB.prepare(
    "CREATE TABLE IF NOT EXISTS pending_alerts (" +
    "alertId TEXT PRIMARY KEY, key TEXT, title TEXT, body TEXT," +
    " sev INTEGER, createdAt INTEGER, expiresAt INTEGER, ackedAt INTEGER)"
  ).run();
  // Migration-safe: ADD COLUMN throws if it already exists.
  for (const col of ["repushCount INTEGER", "lastPushAt INTEGER"]) {
    try {
      await ENV.DB.prepare(
        "ALTER TABLE pending_alerts ADD COLUMN " + col).run();
    } catch {}
  }
  pendingReady = true;
  return true;
}
async function pendingStore(a) {
  const now = Date.now();
  const row = { ...a, createdAt: a.createdAt || now,
    expiresAt: (a.createdAt || now) + pendingExpiryMs(a.sev || 1),
    repushCount: a.repushCount || 0, lastPushAt: a.lastPushAt || null };
  if (await pendingInit().catch(() => false)) {
    await ENV.DB.prepare("DELETE FROM pending_alerts WHERE expiresAt <= ?")
      .bind(now).run();
    await ENV.DB.prepare(
      "INSERT INTO pending_alerts (alertId,key,title,body,sev,createdAt,expiresAt,ackedAt,repushCount,lastPushAt)" +
      " VALUES (?,?,?,?,?,?,?,NULL,?,?) ON CONFLICT(alertId) DO NOTHING")
      .bind(row.alertId, row.key || "", row.title || "", row.body || "",
        row.sev || 1, row.createdAt, row.expiresAt,
        row.repushCount, row.lastPushAt).run();
    // Cap 20 newest unacked.
    await ENV.DB.prepare(
      "DELETE FROM pending_alerts WHERE ackedAt IS NULL AND alertId NOT IN" +
      " (SELECT alertId FROM pending_alerts WHERE ackedAt IS NULL" +
      "  ORDER BY createdAt DESC LIMIT 20)").run();
    return true;
  }
  // Cache fallback: single kv list.
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const kept = list.filter(x => x.expiresAt > now && x.alertId !== row.alertId);
  kept.push(row);
  await cachePut("pending-list", kept.slice(-20), 7 * 24 * 3600);
  return true;
}
async function pendingRows() {
  const now = Date.now();
  if (await pendingInit().catch(() => false)) {
    await ENV.DB.prepare("DELETE FROM pending_alerts WHERE expiresAt <= ?")
      .bind(now).run();
    const r = await ENV.DB.prepare(
      "SELECT alertId,key,title,body,sev,createdAt,expiresAt,repushCount,lastPushAt" +
      " FROM pending_alerts WHERE ackedAt IS NULL ORDER BY createdAt ASC")
      .all();
    return (r && r.results) || [];
  }
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  return list.filter(x => x.expiresAt > now)
    .map(x => ({ repushCount: 0, lastPushAt: null, ...x }));
}
async function pendingAck(alertId) {
  if (await pendingInit().catch(() => false)) {
    const r = await ENV.DB.prepare(
      "UPDATE pending_alerts SET ackedAt = ? WHERE alertId = ? AND ackedAt IS NULL")
      .bind(Date.now(), alertId).run();
    return !!(r && r.meta && r.meta.changes === 1);
  }
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const kept = list.filter(x => x.alertId !== alertId);
  if (kept.length === list.length) return false;
  await cachePut("pending-list", kept, 7 * 24 * 3600);
  return true;
}
// Unacked repush: sev3 at +10 and +30 min, sev2 once at +30 min,
// sev1 never. Claim-before-send (conditional UPDATE on the old
// repushCount) so overlapping crons cannot double-send; a failed
// send rolls the count back but keeps lastPushAt, spacing the
// retry >=5 min. Test pendings are never repushed (they exist to
// prove the no-push app-open flush).
async function pendingClaimRepush(alertId, from, to, now) {
  if (await pendingInit().catch(() => false)) {
    const r = await ENV.DB.prepare(
      "UPDATE pending_alerts SET repushCount = ?, lastPushAt = ?" +
      " WHERE alertId = ? AND ackedAt IS NULL" +
      " AND COALESCE(repushCount, 0) = ?")
      .bind(to, now, alertId, from).run();
    return !!(r && r.meta && r.meta.changes === 1);
  }
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const x = list.find(v => v.alertId === alertId);
  if (!x || (x.repushCount || 0) !== from) return false;
  x.repushCount = to; x.lastPushAt = now;
  await cachePut("pending-list", list, 7 * 24 * 3600);
  return true;
}
async function pendingUnclaimRepush(alertId, claimed, backTo) {
  if (await pendingInit().catch(() => false)) {
    await ENV.DB.prepare(
      "UPDATE pending_alerts SET repushCount = ?" +
      " WHERE alertId = ? AND ackedAt IS NULL AND repushCount = ?")
      .bind(backTo, alertId, claimed).run();
    return;
  }
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const x = list.find(v => v.alertId === alertId);
  if (x && x.repushCount === claimed) {
    x.repushCount = backTo;
    await cachePut("pending-list", list, 7 * 24 * 3600);
  }
}
async function maybeRepushPending(env) {
  const now = Date.now();
  const rows = await pendingRows().catch(() => []);
  if (!rows.length) return { repushed: 0 };
  const sync = await cacheGet("sync").catch(() => null);
  const token = (sync && sync.token) || env.DEVICE_TOKEN;
  if (!token) return { repushed: 0 };
  let n = 0;
  for (const row of rows) {
    if ((row.sev || 1) < 2) continue;
    if (row.key === "pending_test" ||
        row.key === "pending_delayed_test") continue;
    const age = now - row.createdAt;
    // Stage reached by age; a late first check sends once and
    // jumps straight to that stage (no back-to-back duplicates).
    const stage = row.sev >= 3
      ? (age >= 30*60*1000 ? 3 : age >= 10*60*1000 ? 2 : age >= 2*60*1000 ? 1 : 0)
      : (age >= 30 * 60 * 1000 ? 1 : 0);
    const done = row.repushCount || 0;
    if (!stage || done >= stage) continue;
    if (row.lastPushAt && now - row.lastPushAt < (row.sev>=3?90*1000:5*60*1000)) continue;
    if (!(await pendingClaimRepush(row.alertId, done, stage, now)
        .catch(() => false))) continue;
    const r = await sendPush(env, token, {
      title: row.title, body: row.body,
      ttlSec: Math.max(60, Math.floor((row.expiresAt - now) / 1000)),
      data: { type: "alert", alertId: row.alertId, key: row.key || "",
        keys: row.key || "", sev: String(row.sev), title: row.title,
        body: row.body, ts: String(row.createdAt),
        repush: String(stage) },
      tag: row.key || "instaweather",
    }).catch(() => ({ ok: false }));
    await recordDelivery(row.alertId, { key: row.key, sev: row.sev,
      createdAt: row.createdAt, sentAt: now, fcmOk: !!r.ok,
      repush: stage }).catch(() => {});
    if (r.ok) n++;
    else await pendingUnclaimRepush(row.alertId, stage, done)
      .catch(() => {});
  }
  return { repushed: n };
}
async function deviceAuthed(req, env) {
  const stored = await cacheGet("sync");
  const header = req.headers.get("x-app-secret") || "";
  return (env.DEVICE_TOKEN && safeEq(header, env.DEVICE_TOKEN)) ||
    (stored && stored.token && safeEq(header, stored.token));
}
// POST /pending: app-open flush source. Auth = device token.
async function pendingList(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  await materializeDelayedPending().catch(() => {});
  const rows = await pendingRows();
  return json({ ok: true, pending: rows, count: rows.length });
}
// POST /pending-test: create a pending alert with NO push, so
// only the app-open flush can deliver it (Test page proof).
async function pendingTest(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  const now = Date.now();
  const alertId = "pending-test-" + now.toString(36);
  await pendingStore({ alertId, key: "pending_test", sev: 2,
    title: "Pending alert test",
    body: "This alert stayed pending on the server and arrived when you opened the app. Pending + new works.",
    createdAt: now });
  return json({ ok: true, alertId, createdAt: now });
}
// POST /pending-test-delayed (v3.58): schedule a pending alert
// 2 minutes later, NO push. User removes+locks first, pending
// is created while locked (DO alarm 20s / cron 1min / next
// pending fetch materializes it), unlock screen-on flush is
// the proof. Not in pending_alerts before due, so an early
// flush can never deliver it before lock.
async function pendingTestDelayed(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  const now = Date.now();
  const dueAt = now + 120 * 1000;
  const alertId = "pending-delayed-" + now.toString(36);
  await cachePut("pending-delayed", { alertId, dueAt }, 3600);
  return json({ ok: true, alertId, scheduledAt: dueAt, delaySec: 120 });
}
async function materializeDelayedPending() {
  const d = await cacheGet("pending-delayed").catch(() => null);
  if (!d || !d.alertId || !d.dueAt || d.dueAt > Date.now()) return false;
  await pendingStore({ alertId: d.alertId, key: "pending_delayed_test", sev: 2,
    title: "Delayed pending test",
    body: "This pending alert was created on the server while your screen was locked. Screen on/unlock flush works.",
    createdAt: d.dueAt });
  await cachePut("pending-delayed", { alertId: "", dueAt: 0 }, 60);
  // v3.64 delayed silent wake: data-only push (no notification
  // payload, no sound) so the app prefetches the pending alert
  // into its local queue while locked, sev1/2 held for the
  // screen-on instant. Same as real-alert FCM pre-delivery.
  try {
    const sync = await cacheGet("sync");
    const token = (sync && sync.token) || (ENV && ENV.DEVICE_TOKEN);
    if (ENV && token) await sendPush(ENV, token, {
      data: { type: "pending_wake", alertId: d.alertId,
        ts: String(Date.now()) }, ttlSec: 3600 });
  } catch {}
  return true;
}

// POST /ack: app confirms a control push. Auth x-app-secret must
// equal the device token (env DEVICE_TOKEN or stored sync token,
// same token check as /sync). Unknown/simulated/stale controlId is
// ignored with 200 so the app does not retry and real state is
// never faked; duplicate ack keeps the first ackedAt.
async function ack(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  let body;
  try {
    const text = await req.text();
    if (text.length > 2048) return json({ ok: false, error: "too large" }, 413);
    body = JSON.parse(text);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  const stored = await cacheGet("sync");
  const header = req.headers.get("x-app-secret") || "";
  const authed = (env.DEVICE_TOKEN && safeEq(header, env.DEVICE_TOKEN)) ||
    (stored && stored.token && safeEq(header, stored.token));
  if (!authed) return json({ ok: false, error: "forbidden" }, 403);
  // Alert ack (v3.54 pending): app showed this alert, drop it
  // from the pending store. Same auth as control ack.
  if (body.type === "alert" && typeof body.alertId === "string"
      && body.alertId.length > 0 && body.alertId.length <= 200) {
    const stage = ["received","sound","stopped","shown"].includes(body.stage) ? body.stage : "shown";
    await cachePut("ackledger/" + body.alertId, { stage, at: Date.now() }, 7*24*3600).catch(()=>{});
    await deliveryAck(body.alertId, stage,
      typeof body.ts === "number" ? body.ts : null).catch(() => {});
    const removed = stage === "received" ? false : await pendingAck(body.alertId).catch(() => false);
    return json({ ok: true, acked: removed, alertId: body.alertId, stage });
  }
  const controlId = typeof body.controlId === "string" ? body.controlId : "";
  const type = body.type;
  if (!controlId || controlId.length > 128 ||
      (type !== "server_down" && type !== "server_ok"))
    return json({ ok: false, error: "bad control" }, 400);
  let acked = false;
  const { value } = await updateControl(cur => {
    acked = false;
    if (!cur || cur.controlId !== controlId || cur.type !== type) return null;
    acked = true;
    return cur.ackedAt ? null : { ...cur, ackedAt: Date.now() };
  });
  if (!acked) return json({ ok: true, acked: false, ignored: true });
  return json({ ok: true, acked: true, controlId, type,
    ackedAt: value ? value.ackedAt : null });
}

// Backup ack-resender, run from the 1-min cron (watchdog primary).
// Same rule: no ack in ~3 min, same controlId, max 3 resends, only
// while state still matches. This cron just wrote the heartbeat, so
// "still down" is judged by weather-run age (>12 min stale), the
// same run-stale rule as /health and the watchdog.
async function maybeResendControl(env) {
  const cur = await cacheGet("control-last").catch(() => null);
  if (!cur || cur.ackedAt) return { resent: false };
  const now = Date.now();
  if ((cur.attempts || 0) < 1 || (cur.attempts || 0) > CONTROL_MAX_RESENDS)
    return { resent: false };
  if (now - (cur.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS)
    return { resent: false };
  const last = await cacheGet("lastrun").catch(() => null);
  const runAge = last && last.at ? now - Date.parse(last.at) : null;
  const weatherStale = runAge == null || runAge > 12 * 60 * 1000;
  const matches = cur.type === "server_down" ? weatherStale
    : cur.type === "server_ok" && !weatherStale;
  if (!matches) return { resent: false };
  // Atomic claim: only one of main/watchdog resends this control.
  let claimed = null;
  const { changed } = await updateControl(c => {
    claimed = null;
    if (!c || c.controlId !== cur.controlId || c.ackedAt) return null;
    if ((c.attempts || 0) < 1 || (c.attempts || 0) > CONTROL_MAX_RESENDS)
      return null;
    if (now - (c.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS) return null;
    if (now - (c.lastAttemptAt || 0) < 60000) return null;
    claimed = { ...c, lastAttemptAt: now };
    return claimed;
  });
  if (!changed || !claimed) return { resent: false };
  const sync = await cacheGet("sync");
  const token = (sync && sync.token) || env.DEVICE_TOKEN;
  if (!token) return { resent: false };
  const r = await sendControlPush(env, token, claimed);
  if (r.ok) await recordControlSent(claimed.controlId);
  return { resent: !!r.ok, controlId: claimed.controlId };
}

async function sync(req, env) {
  let body;
  try {
    const text = await req.text();
    if (text.length > 8192) return json({ ok: false, error: "too large" }, 413);
    body = JSON.parse(text);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  const stored = await cacheGet("sync");
  const header = req.headers.get("x-app-secret") || "";
  // Token-as-auth: header must match env DEVICE_TOKEN or stored token.
  // (No shared secret in the APK — anything embedded is extractable.)
  const authed = (env.DEVICE_TOKEN && safeEq(header, env.DEVICE_TOKEN)) ||
    (stored && stored.token && safeEq(header, stored.token)) ||
    (env.APP_SECRET && safeEq(header, env.APP_SECRET));
  if (!authed) return json({ ok: false, error: "forbidden" }, 403);

  const lat = num(body.lat), lon = num(body.lon);
  if (!validLatLon(lat, lon)) return json({ ok: false, error: "bad lat/lon" }, 400);
  const token = typeof body.token === "string" && body.token.length >= 20
    ? body.token : (stored && stored.token) || env.DEVICE_TOKEN;
  let route = null;
  const r = body.route;
  if (r && validLatLon(num(r.lat), num(r.lon))) {
    route = { lat: num(r.lat), lon: num(r.lon),
      name: String(r.name || "destination").slice(0, 80) };
  } else if (validLatLon(num(body.routeLat), num(body.routeLon))) {
    route = { lat: num(body.routeLat), lon: num(body.routeLon),
      name: String(body.routeName || "destination").slice(0, 80) };
  }
  let departure = 0;
  if (typeof body.departure === "number") departure = body.departure;
  else if (typeof body.departure === "string") departure = Date.parse(body.departure) || 0;
  else if (typeof body.departureMs === "number") departure = body.departureMs;

  const prev = stored || {};
  const routeSame = JSON.stringify(prev.route || null) === JSON.stringify(route) &&
    (prev.departure || 0) === departure;
  await cachePut("sync", {
    lat, lon,
    name: String(body.name || DEFAULT_NAME).slice(0, 80),
    token, route, departure,
    routeSetAt: route ? (routeSame && prev.routeSetAt ? prev.routeSetAt : Date.now()) : 0,
    at: Date.now(),
  }, 30 * 24 * 3600);
  await cachePut("token-dead", null, 1).catch(() => {}); // fresh sync revives
  return json({ ok: true });
}

// ---------------- main check (cron, every 5 min) ----------------

async function runCheck(env, fast) {
  const now = Date.now();
  const sync = await cacheGet("sync");
  const lat = sync ? sync.lat : (num(env.LAT) ?? DEFAULT_LAT);
  const lon = sync ? sync.lon : (num(env.LON) ?? DEFAULT_LON);
  const place = (sync && sync.name) || env.PLACE_NAME || DEFAULT_NAME;
  const token = (sync && sync.token) || env.DEVICE_TOKEN;
  const locKey = lat.toFixed(3) + "," + lon.toFixed(3);
  const sources = {};
  // Night tier-down 02:00-04:00 Asia/Dhaka (Asif's suggestion): slow
  // non-urgent quota sources a bit, never stop them completely (they
  // may still be needed); emergency thunder/lightning/
  // rain checks (Open-Meteo main+blend, Xweather, route, TAF fog)
  // keep running every 5 min.
  const dhakaHour = (new Date(now).getUTCHours() + 6) % 24;
  const night = dhakaHour >= 2 && dhakaHour < 4;
  if (night) sources.nightTierDown = true;

  // Hourly silent location wake (data-only, no notification).
  const hourKey = new Date(now).toISOString().slice(0, 13);
  if (new Date(now).getUTCMinutes() < 10 && token &&
      !(await cacheGet("locwake/" + hourKey))) {
    const wr = await sendPush(env, token, { data: { type: "loc", ts: String(now) } })
      .catch(() => null);
    if (wr && wr.ok) await cachePut("locwake/" + hourKey, { at: now }, 2 * 3600);
  }

  // Tier 1: Open-Meteo main + 9-model blend + AQI every 5 min.
  // Fast risk mode (1 min): main only, blend skipped (9 calls
  // saved per fast run); tiered sources stay cached.
  if (fast) sources.fastRisk = true;
  // Open-Meteo ledger guard: count main+blend attempts in one
  // increment before the parallel fetch (no RMW race). >=90% of
  // 10,000/day: blend lightens 9 -> 3 models; >=100%: blend
  // skips. The main call is NEVER stopped by the guard. AQI and
  // route calls count themselves in fetchAqi/routeAlerts.
  const omUsed = await ledgerUsed("openmeteo").catch(() => 0);
  const blendModels = fast || omUsed >= QUOTA.openmeteo.cap ? null
    : omUsed >= QUOTA.openmeteo.cap * QUOTA_GUARD
      ? MODELS.slice(0, 3) : MODELS;
  if (blendModels && blendModels.length < MODELS.length)
    sources.blendLightened = blendModels.length;
  await ledgerCount("openmeteo",
    1 + (blendModels ? blendModels.length : 0)).catch(() => 0);
  sources.openMeteoCallsToday = omUsed + 1 +
    (blendModels ? blendModels.length : 0);
  const [main, blend, aqi] = await Promise.all([
    fetchMain(lat, lon).catch(() => null),
    blendModels ? fetchBlend(lat, lon, blendModels).catch(() => null)
      : Promise.resolve(null),
    tiered("aqi", locKey, (night ? 60 : 15) * 60, () => fetchAqi(lat, lon)).catch(() => null),
  ]);
  sources.openMeteo = main ? "ok" : "err";
  sources.blend = fast ? "skipped-fast"
    : !blendModels ? "skipped-quota" : (blend ? "ok" : "err");
  // Source-down episode: 2 consecutive main failures -> one sev2
  // alert + healthchecks /fail; first success after -> recovery.
  await noteMainSource(env, !!main, token, place, now).catch(() => {});
  if (!main) { await saveLastRun(now, sources, []); return false; }

  let { temp, feels, code, precip, gust, cloudCover } = main;
  if (blend) {
    if (blend.temp != null && Math.abs(blend.temp - temp) <= 3) temp = blend.temp;
    if (blend.codeVote >= 0) code = blend.codeVote;
    if (blend.precip > precip) precip = blend.precip;
    if (blend.gust > gust) gust = blend.gust;
    if (blend.cloudMean >= 0) {
      cloudCover = blend.cloudMean;
      if (code <= 3) {
        code = cloudCode(code, cloudCover);
        if (code < 2 && blend.cloudyVotes >= 1 && cloudCover >= 30) code = 2;
      }
    }
    // Main-model-only thunderstorm against the blend field is not
    // emergency proof (app: thunderConfirmed).
    if (isThunder(code) && !thunderConfirmed(blend.thunderVotes, blend.answered))
      code = (precip >= 0.1 || blend.precip >= 0.1) ? 63 : 3;
  }
  // Fast mode has no blend vote: main-only thunder needs real
  // rain proof, else it waits for the next full 5-min check.
  if (fast && isThunder(code) && precip < 0.5)
    code = precip >= 0.1 ? 63 : 3;
  if (code <= 3 && cloudCover >= 0) code = cloudCode(code, cloudCover);
  if (code === 45 || code === 48) code = 3; // model fog alone is not proof

  // Tier 2 (15 min): measured sky/fog votes. Only matter for sky codes
  // (app does the same), plus TAF dense-fog forecast.
  let fogNow = false, fogTaf = false;
  if (code <= 3) {
    const [metar, extra] = await Promise.all([
      tiered("metar", locKey, (night ? 60 : 15) * 60, () => fetchMetar(lat, lon)).catch(() => null),
      extraSkyVote(env, lat, lon, locKey, sources, night).catch(() => null),
    ]);
    sources.metar = metar ? "ok" : "err:" + (tierErrors.metar || "?");
    if ((metar && metar.fog) || (extra && extra.fog)) { code = 45; fogNow = true; }
    else {
      if (metar && metar.sky >= 2 && metar.sky > code) code = metar.sky;
      if (extra && extra.sky > code) code = extra.sky;
    }
  }
  const taf = await tiered("taf", "vghs", 15 * 60, () => fetchTaf()).catch(() => null);
  sources.taf = taf ? "ok" : "err:" + (tierErrors.taf || "?");
  if (taf && tafDenseFogSoon(taf, now, lat, lon)) fogTaf = true;

  // Hourly / next-2h aggregates from the main forecast.
  const agg = aggregates(main, now);
  let { rainProbNext, rainAmtNext, thunderNext, gustNext, tempIn3h,
        minutelyRain, minutelyProbNext } = agg;
  gustNext = Math.max(gustNext, gust);

  // Tier 3 (10 min, key only): Rainbow nowcast replaces minutely rain.
  if (env.RAINBOW_KEY) {
    const rb = await tiered("rainbow", locKey, (night ? 30 : 10) * 60,
      () => fetchRainbow(env, lat, lon), "rainbow").catch(() => null);
    sources.rainbow = rb ? "ok" : "err/skip";
    if (rb) {
      const total = rb.reduce((a, b) => a + b, 0);
      if (!(total < 0.05 && minutelyRain >= 1.0)) {
        minutelyRain = total;
        if (minutelyRain >= 0.5) minutelyProbNext = Math.max(minutelyProbNext, 80);
      }
    }
  }

  const prev = await cacheGet("baseline/" + locKey);
  const hasPrev = !!prev;
  const recent = hasPrev && now - prev.at <= 45 * 60 * 1000;
  const wasRaining = hasPrev && (isRainCode(prev.code) || prev.precip >= 0.1);
  const nowRaining = isRainCode(code) || precip >= 0.1;
  const alerts = [];

  // Route emergency/departure first (app priority), from /sync route.
  if (sync && sync.route && !routeExpired(sync, now) &&
      (!fast || (sync.departure > now &&
        sync.departure - now <= 3 * 3600 * 1000))) {
    const ra = await routeAlerts(sync, now, prev).catch(() => []);
    alerts.push(...ra);
  }

  // Real lightning within 15 km (Xweather, risk-gated, capped).
  if (env.XWEATHER_CLIENT_ID && env.XWEATHER_CLIENT_SECRET) {
    const risk = lightningRiskLevel(code, thunderNext, nowRaining,
      rainProbNext, minutelyProbNext, gustNext);
    const la = await lightningAlert(env, lat, lon, risk, now).catch(() => null);
    sources.xweather = risk > 0 ? (la ? "alert" : "polled/none") : "gated";
    if (la) alerts.push(la);
  }

  if (isThunder(code))
    alerts.push({ key: "thunder", sev: 3, text: "Thunderstorm happening now. If you are outside, go to a safe place." });
  else if (thunderNext)
    alerts.push({ key: "thunder", sev: 2, text: "Thunderstorm may arrive within the next 2 hours." });

  if (!nowRaining && (rainProbNext >= 70 ||
      (minutelyRain >= 0.5 && minutelyProbNext >= 50) ||
      (rainAmtNext >= 1.0 && rainProbNext >= 50))) {
    const sev = (rainProbNext >= 80 || rainAmtNext >= 5) ? 3 : 2;
    alerts.push({ key: "rain_start", sev,
      text: `Rain is coming suddenly. Chance of rain in the next 2 hours: ${rainProbNext}%. Take an umbrella.` });
  }
  if (nowRaining && !wasRaining && recent)
    alerts.push({ key: "rain_now", sev: 2, text: `Rain has started. Now: ${condition(code)}.` });
  if (wasRaining && !nowRaining && rainProbNext < 30 && recent)
    alerts.push({ key: "rain_stop", sev: 1, text: `Rain has stopped. Sky now: ${condition(code)}.` });
  if (code === 65 || code === 82)
    alerts.push({ key: "heavy_rain", sev: 3, text: "Heavy rain falling. Roads may flood, move carefully." });

  if (recent && Math.abs(temp - prev.temp) >= 3.0) {
    const dir = temp > prev.temp ? "risen" : "dropped";
    alerts.push({ key: "temp_change", sev: 2,
      text: `Temperature suddenly ${dir}. Now ${Math.round(temp)}°C, was ${Math.round(prev.temp)}°C.` });
  } else if (Math.abs(tempIn3h - temp) >= 6.0) {
    const dir = tempIn3h > temp ? "rise" : "drop";
    alerts.push({ key: "temp_swing", sev: 1,
      text: `Temperature will suddenly ${dir} in the next 3 hours. Now ${Math.round(temp)}°C, later about ${Math.round(tempIn3h)}°C.` });
  }

  if (feels >= 40 && (!hasPrev || prev.feels < 40))
    alerts.push({ key: "heat", sev: 3, text: `Extreme heat. Feels like ${Math.round(feels)}°C. Drink water, avoid the sun.` });
  else if (feels >= 38 && (!hasPrev || prev.feels < 38))
    alerts.push({ key: "heat", sev: 2, text: `Heat suddenly increased. Feels like ${Math.round(feels)}°C.` });

  const lastGustNext = hasPrev ? prev.gustNext : -1;
  if (gustNext >= 50 && lastGustNext < 50)
    alerts.push({ key: "wind", sev: 3, text: `Stormy wind coming. Gusts about ${Math.round(gustNext)} km/h.` });
  else if (gustNext >= 40 && lastGustNext < 40)
    alerts.push({ key: "wind", sev: 2, text: `Strong wind suddenly. Gusts about ${Math.round(gustNext)} km/h.` });

  if (code === 45 && (!hasPrev || prev.code !== 45))
    alerts.push({ key: "fog", sev: 2, text: "Dense fog. Be careful on the road." });
  if (fogTaf)
    alerts.push({ key: "fog_taf", sev: 2, text: "Dense fog is forecast in the coming hours. Be careful on the road." });

  const aqiVal = aqi != null ? aqi : (hasPrev ? prev.aqi : -1);
  if (aqiVal > 200 && hasPrev && prev.aqi <= 200)
    alerts.push({ key: "aqi", sev: 3, text: `Air is very unhealthy. AQI ${aqiVal}. Wear a mask outside.` });
  else if (aqiVal > 150 && hasPrev && prev.aqi <= 150 && prev.aqi !== -1)
    alerts.push({ key: "aqi", sev: 2, text: `Air quality turned unhealthy. AQI ${aqiVal}. A mask is a good idea outside.` });

  // Long gap / first run: only current-danger (sev 3), not "sudden".
  let pool = (!hasPrev || !recent) ? alerts.filter(a => a.sev >= 3) : alerts;

  // Dedupe: same key inside its window unless severity increased.
  // Windows mirror the app; Cache TTL enforces them (2h default).
  const fresh = [];
  for (const a of pool) {
    const seen = await cacheGet("alert/" + locKey + "/" + a.key);
    if (seen && a.sev <= seen.sev) continue;
    fresh.push(a);
  }

  let delivered = true;
  if (fresh.length && token) {
    const anyEmerg = fresh.some(a => a.sev >= 3);
    const title = anyEmerg ? "Emergency" : "Weather suddenly changed";
    const body = fresh.map(a => a.text).join("\n") +
      `\n${place} - now ${Math.round(temp)}°C, ${condition(code)}`;
    const alertId = fresh.map(a => a.key).join("+") + "-" +
      Math.max(...fresh.map(a => a.sev)) + "-" + now.toString(36);
    const maxSev = Math.max(...fresh.map(a => a.sev));
    // Pending first: even if this push never arrives (screen
    // off / frozen), app open flushes it until expiry/ack.
    await pendingStore({ alertId, key: fresh[0].key, title, body,
      sev: maxSev, createdAt: now, lastPushAt: now }).catch(() => {});
    const r = await sendPush(env, token, {
      title, body, ttlSec: pendingExpiryMs(maxSev) / 1000,
      data: { type: "alert", alertId, key: fresh[0].key,
        keys: fresh.map(a => a.key).join(","),
        sev: String(Math.max(...fresh.map(a => a.sev))),
        title, body, ts: String(now) },
      tag: fresh[0].key,
    }).catch(e => ({ ok: false, error: String(e) }));
    delivered = !!r.ok;
    sources.push = delivered ? "sent" : "failed";
    await recordDelivery(alertId, { key: fresh[0].key, sev: maxSev,
      createdAt: now, sentAt: Date.now(), fcmOk: delivered })
      .catch(() => {});
  } else if (fresh.length) {
    // No token yet: still pending, app open after sync flushes.
    const maxSev = Math.max(...fresh.map(a => a.sev));
    const anyEmerg = fresh.some(a => a.sev >= 3);
    const title = anyEmerg ? "Emergency" : "Weather suddenly changed";
    const body = fresh.map(a => a.text).join("\n") +
      `\n${place} - now ${Math.round(temp)}°C, ${condition(code)}`;
    const alertId = fresh.map(a => a.key).join("+") + "-" +
      maxSev + "-" + now.toString(36);
    await pendingStore({ alertId, key: fresh[0].key, title, body,
      sev: maxSev, createdAt: now }).catch(() => {});
    delivered = true;
    sources.push = "pending-no-token";
    await recordDelivery(alertId, { key: fresh[0].key, sev: maxSev,
      createdAt: now, sentAt: null, fcmOk: false, noToken: true })
      .catch(() => {});
  }

  // Baseline + dedupe written only after delivery (app rule), so a
  // failed push does not burn the alert.
  if (delivered) {
    await cachePut("baseline/" + locKey, {
      temp, feels, code, precip, aqi: aqiVal, gustNext, at: now,
      departAlertFor: fresh.some(a => a.key === "route_departure")
        ? (sync ? sync.departure || 0 : 0)
        : (prev ? prev.departAlertFor || 0 : 0),
    }, 7 * 24 * 3600);
    for (const a of fresh) {
      const window = (a.key === "rain_start" || a.key === "temp_swing") ? 6 * 3600
        : a.key === "lightning" ? 20 * 60 : 2 * 3600;
      await cachePut("alert/" + locKey + "/" + a.key, { sev: a.sev, at: now }, window);
    }
  }
  // Arm/clear 1-min risk mode for the next cron minutes.
  const routeWindow = !!(sync && sync.route && sync.departure > now &&
    sync.departure - now <= 3 * 3600 * 1000);
  const riskNow = isThunder(code) || thunderNext || nowRaining ||
    rainProbNext >= 50 || minutelyProbNext >= 50 || gustNext >= 40 ||
    routeWindow;
  if (riskNow) {
    await cachePut("riskmode", { until: now + 15 * 60 * 1000,
      why: isThunder(code) ? "thunder" : thunderNext ? "thunder-next"
        : nowRaining ? "raining" : routeWindow ? "route" : "rain-risk" },
      3600).catch(() => {});
    sources.riskMode = true;
  } else {
    await cachePut("riskmode", { until: 0 }, 60).catch(() => {});
  }
  await saveLastRun(now, sources, fresh.map(a => a.key), { code, temp: Math.round(temp) });
  return true;
}

// Main-source episode tracker (kv "source-down" {fails, alertedAt,
// alertId}). State is written BEFORE the alert push so a crash or
// overlapping cron cannot re-alert the same episode; the pending
// store + sev2 repush cover a push that never arrives. Recovery
// acks the source_down pending so it is not repushed after the
// source is back. kv read-modify-write is not atomic: two truly
// simultaneous runChecks could double-count a failure (cron runs
// are 1 min apart, main fetch times out at 9s, so overlap is not
// expected in practice).
async function noteMainSource(env, ok, token, place, now) {
  const st = (await cacheGet("source-down").catch(() => null)) ||
    { fails: 0 };
  if (ok) {
    if (st.alertedAt) {
      const alertId = "source-ok-" + now.toString(36);
      const title = "Weather source back";
      const body = "Open-Meteo is answering again. " +
        `Server weather checks are normal.\n${place}`;
      await pendingStore({ alertId, key: "source_ok", title, body,
        sev: 1, createdAt: now, lastPushAt: now }).catch(() => {});
      if (st.alertId) await pendingAck(st.alertId).catch(() => {});
      await cachePut("source-down", { fails: 0, at: now },
        7 * 24 * 3600).catch(() => {});
      if (token) await sendPush(env, token, {
        title, body, ttlSec: 3600,
        data: { type: "alert", alertId, key: "source_ok",
          keys: "source_ok", sev: "1", title, body, ts: String(now) },
        tag: "source_ok",
      }).then(r => recordDelivery(alertId, { key: "source_ok", sev: 1,
        createdAt: now, sentAt: Date.now(), fcmOk: !!(r && r.ok) }))
        .catch(() => {});
    } else if (st.fails) {
      await cachePut("source-down", { fails: 0, at: now },
        7 * 24 * 3600).catch(() => {});
    }
    return;
  }
  const fails = (st.fails || 0) + 1;
  const next = { ...st, fails, at: now };
  const alertNow = fails >= 2 && !st.alertedAt;
  let alertId = null, title = null, body = null;
  if (alertNow) {
    alertId = "source-down-" + now.toString(36);
    title = "Weather source problem";
    body = `Main weather source (Open-Meteo) failed ${fails} ` +
      "checks in a row. Server alerts may be delayed until it " +
      `recovers.\n${place}`;
    next.alertedAt = now;
    next.alertId = alertId;
  }
  await cachePut("source-down", next, 7 * 24 * 3600).catch(() => {});
  if (!alertNow) return;
  await pendingStore({ alertId, key: "source_down", title, body,
    sev: 2, createdAt: now, lastPushAt: now }).catch(() => {});
  if (token) await sendPush(env, token, {
    title, body, ttlSec: pendingExpiryMs(2) / 1000,
    data: { type: "alert", alertId, key: "source_down",
      keys: "source_down", sev: "2", title, body, ts: String(now) },
    tag: "source_down",
  }).then(r => recordDelivery(alertId, { key: "source_down", sev: 2,
      createdAt: now, sentAt: Date.now(), fcmOk: !!(r && r.ok) }))
      .catch(() => {});
  await pingHealthFail(env).catch(() => {});
}

async function saveLastRun(now, sources, alertKeys, extra) {
  await cachePut("lastrun", { at: new Date(now).toISOString(), sources,
    alerts: alertKeys, ...(extra || {}) }, 7 * 24 * 3600).catch(() => {});
}

function routeExpired(sync, now) {
  if (sync.departure > 0) return now > sync.departure + 3 * 3600 * 1000;
  return sync.routeSetAt > 0 && now > sync.routeSetAt + 24 * 3600 * 1000;
}

async function routeAlerts(sync, now, prev) {
  const out = [];
  const rLat = sync.route.lat, rLon = sync.route.lon, rName = sync.route.name;
  const homeLat = sync.lat, homeLon = sync.lon;
  const pts = [[rLat, rLon]];
  if (distKm(homeLat, homeLon, rLat, rLon) > 15)
    pts.push([(homeLat + rLat) / 2, (homeLon + rLon) / 2]);
  const departAt = sync.departure || 0;
  const departWindow = departAt > now && departAt - now <= 3 * 3600 * 1000;
  let emerg = null, emergSev = 0, departWhy = null, departSev = 0;
  for (const [pLat, pLon] of pts) {
    const u = "https://api.open-meteo.com/v1/forecast?latitude=" + pLat +
      "&longitude=" + pLon +
      "&current=temperature_2m,weather_code,precipitation,wind_gusts_10m" +
      "&hourly=weather_code,precipitation_probability,precipitation,wind_gusts_10m" +
      "&timezone=Asia%2FDhaka&forecast_days=2";
    await ledgerCount("openmeteo", 1).catch(() => 0);
    const root = await fetchJson(u).catch(() => null);
    if (!root || !root.current) continue;
    const cur = root.current, h = root.hourly || {};
    const c = cur.weather_code ?? 3;
    let g = cur.wind_gusts_10m || 0;
    const prc = cur.precipitation || 0, t = cur.temperature_2m || 0;
    let prob = 0, thNext = false;
    const ht = h.time || [], hc = h.weather_code || [],
      hp = h.precipitation_probability || [], hg = h.wind_gusts_10m || [],
      hpr = h.precipitation || [];
    const idx = ht.findIndex(x => x.startsWith((cur.time || "").slice(0, 13)));
    if (idx >= 0) for (let i = idx; i < Math.min(idx + 2, ht.length); i++) {
      prob = Math.max(prob, hp[i] || 0);
      if (isThunder(hc[i])) thNext = true;
      g = Math.max(g, hg[i] || 0);
    }
    if (departWindow) {
      let di = -1;
      for (let i = 0; i < ht.length; i++) {
        const tms = parseDhakaIso(ht[i]);
        if (tms > 0 && departAt < tms + 3600 * 1000) { di = i; break; }
      }
      if (di >= 0) {
        let dprob = 0, dth = false, dgust = 0, dprec = 0, dcode = -1;
        for (let i = di; i < Math.min(di + 2, ht.length); i++) {
          dprob = Math.max(dprob, hp[i] || 0);
          if (isThunder(hc[i])) dth = true;
          if (dcode < 0 && hc[i] != null) dcode = hc[i];
          dgust = Math.max(dgust, hg[i] || 0);
          dprec += hpr[i] || 0;
        }
        const depTime = new Date(departAt).toLocaleTimeString("en-US",
          { timeZone: "Asia/Dhaka", hour: "2-digit", minute: "2-digit" });
        let dw = null, ds = 0;
        if (dth) { dw = `Thunderstorm on your route to ${rName} around your ${depTime} departure.`; ds = 4; }
        else if (dcode === 65 || dcode === 82 || dprec >= 2) { dw = `Heavy rain on your route to ${rName} around your ${depTime} departure.`; ds = 3; }
        else if (dgust >= 40) { dw = `Strong wind on your route to ${rName} around your ${depTime} departure. Gusts about ${Math.round(dgust)} km/h.`; ds = 2; }
        else if (dprob >= 80) { dw = `Rain is very likely on your route to ${rName} around your ${depTime} departure (${dprob}%).`; ds = 1; }
        if (dw && ds > departSev) { departWhy = dw; departSev = ds; }
      }
    }
    let why = null, wsev = 0;
    if (isThunder(c) || thNext) { why = `Thunderstorm on your route to ${rName}.`; wsev = 4; }
    else if (c === 65 || c === 82 || prc >= 2) { why = `Heavy rain on your route to ${rName}.`; wsev = 3; }
    else if (g >= 40) { why = `Strong wind on your route to ${rName}. Gusts about ${Math.round(g)} km/h.`; wsev = 2; }
    else if (prob >= 80) { why = `Rain is very likely on your route to ${rName} in the next 2 hours (${prob}%).`; wsev = 1; }
    if (why && wsev > emergSev) { emerg = `${why} Now ${Math.round(t)}°C, ${condition(c)}.`; emergSev = wsev; }
  }
  if (departWhy && (!prev || prev.departAlertFor !== departAt))
    out.push({ key: "route_departure", sev: 3, text: departWhy });
  if (emerg) out.push({ key: "route_emergency", sev: 3, text: emerg });
  return out;
}

// ---------------- sources ----------------

async function fetchMain(lat, lon) {
  const u = "https://api.open-meteo.com/v1/forecast?latitude=" + lat +
    "&longitude=" + lon +
    "&current=temperature_2m,apparent_temperature,precipitation,weather_code,cloud_cover,wind_gusts_10m" +
    "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,wind_gusts_10m" +
    "&minutely_15=precipitation,precipitation_probability,weather_code" +
    "&timezone=Asia%2FDhaka&forecast_days=2";
  const root = await fetchJson(u);
  const cur = root.current;
  if (!cur || cur.temperature_2m == null || cur.weather_code == null ||
      cur.precipitation == null || cur.wind_gusts_10m == null || !cur.time)
    throw new Error("main nodata");
  return {
    temp: cur.temperature_2m,
    feels: cur.apparent_temperature ?? cur.temperature_2m,
    code: cur.weather_code, precip: cur.precipitation,
    gust: cur.wind_gusts_10m, cloudCover: cur.cloud_cover ?? -1,
    curTime: cur.time, hourly: root.hourly || {}, minutely: root.minutely_15 || {},
  };
}

function aggregates(main, now) {
  const h = main.hourly;
  const ht = h.time || [], hTemp = h.temperature_2m || [],
    hProb = h.precipitation_probability || [], hPrec = h.precipitation || [],
    hCode = h.weather_code || [], hGust = h.wind_gusts_10m || [];
  const idx = ht.findIndex(x => x.startsWith(main.curTime.slice(0, 13)));
  let rainProbNext = 0, rainAmtNext = 0, thunderNext = false, gustNext = main.gust;
  let tempIn3h = main.temp;
  if (idx >= 0) {
    for (let i = idx; i < Math.min(idx + 2, ht.length); i++) {
      rainProbNext = Math.max(rainProbNext, hProb[i] || 0);
      rainAmtNext += hPrec[i] || 0;
      if (isThunder(hCode[i])) thunderNext = true;
      gustNext = Math.max(gustNext, hGust[i] || 0);
    }
    if (idx + 3 < hTemp.length && hTemp[idx + 3] != null) tempIn3h = hTemp[idx + 3];
  }
  // Minutely: precipitation at T is the preceding 15 min; prorate
  // clock buckets into the next 60 min from now (app logic).
  let minutelyRain = 0, minutelyProbNext = 0;
  const mt = main.minutely.time || [], mp = main.minutely.precipitation || [],
    mprob = main.minutely.precipitation_probability || [];
  for (let i = 0; i < mt.length && i < mp.length; i++) {
    const endMs = parseDhakaIso(mt[i]);
    if (!endMs) continue;
    const startMs = endMs - 15 * 60 * 1000;
    if (endMs <= now || startMs >= now + 3600 * 1000) continue;
    const prob = mprob[i] || 0;
    if (prob > minutelyProbNext && endMs > now) minutelyProbNext = prob;
    const ov = Math.min(endMs, now + 3600 * 1000) - Math.max(startMs, now);
    if (ov > 0) minutelyRain += (mp[i] || 0) * (ov / (15 * 60 * 1000));
  }
  return { rainProbNext, rainAmtNext, thunderNext, gustNext, tempIn3h,
    minutelyRain, minutelyProbNext };
}

async function fetchBlend(lat, lon, models) {
  const list = models && models.length ? models : MODELS;
  const results = await Promise.all(list.map(async m => {
    try {
      const u = "https://api.open-meteo.com/v1/forecast?latitude=" + lat +
        "&longitude=" + lon +
        "&current=temperature_2m,weather_code,cloud_cover,precipitation,wind_gusts_10m" +
        "&models=" + m + "&timezone=Asia%2FDhaka";
      const cur = (await fetchJson(u)).current;
      if (!cur || cur.temperature_2m == null) return null;
      return { temp: cur.temperature_2m, code: cur.weather_code ?? -1,
        precip: cur.precipitation || 0, gust: cur.wind_gusts_10m || 0,
        cloud: cur.cloud_cover ?? -1 };
    } catch { return null; }
  }));
  const ok = results.filter(Boolean);
  if (ok.length < 2) return null;
  const temps = ok.map(x => x.temp).sort((a, b) => a - b);
  const precs = ok.map(x => x.precip).sort((a, b) => a - b);
  const gusts = ok.map(x => x.gust).sort((a, b) => a - b);
  let medT = temps[Math.floor(temps.length / 2)];
  if (temps[temps.length - 1] - temps[0] > 7) medT = null; // disagree: keep main
  const thunderVotes = ok.filter(x => isThunder(x.code)).length;
  const heavyVotes = ok.filter(x => x.code === 65 || x.code === 82).length;
  const rainVotes = ok.filter(x => isRainCode(x.code)).length;
  const cloudyVotes = ok.filter(x => x.code === 3).length;
  const codeVote = thunderVote(thunderVotes, ok.length) ? 95
    : heavyVotes >= 2 ? 65 : rainVotes >= 3 ? 63 : -1;
  const clouds = ok.map(x => x.cloud).filter(c => c >= 0).sort((a, b) => a - b);
  let cloudMean = -1;
  if (clouds.length) {
    const lo = clouds.length >= 6 ? 1 : 0;
    const hi = clouds.length >= 6 ? clouds.length - 1 : clouds.length;
    cloudMean = clouds.slice(lo, hi).reduce((a, b) => a + b, 0) / (hi - lo);
  }
  return { temp: medT, codeVote, precip: precs[Math.floor(precs.length / 2)],
    gust: gusts[Math.floor(gusts.length / 2)], answered: ok.length,
    cloudMean, cloudyVotes, thunderVotes };
}

async function fetchAqi(lat, lon) {
  await ledgerCount("openmeteo", 1).catch(() => 0);
  const u = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" +
    lat + "&longitude=" + lon + "&current=pm2_5,us_aqi&timezone=Asia%2FDhaka";
  const cur = (await fetchJson(u)).current;
  if (!cur || cur.us_aqi == null) throw new Error("aqi nodata");
  return cur.us_aqi;
}

async function fetchMetar(lat, lon) {
  try {
    const bbox = [lat - 0.9, lon - 0.9, lat + 0.9, lon + 0.9]
      .map(x => x.toFixed(2)).join(",");
    const arr = await fetchJson(
      "https://aviationweather.gov/api/data/metar?bbox=" + bbox + "&format=json");
    let best = 1e9, bestO = null;
    for (const o of Array.isArray(arr) ? arr : []) {
      if (!validLatLon(o.lat, o.lon)) continue;
      const obs = (o.obsTime || 0) * 1000;
      if (!obs || Date.now() - obs > 90 * 60 * 1000) continue;
      const d = distKm(lat, lon, o.lat, o.lon);
      if (d < best) { best = d; bestO = o; }
    }
    if (!bestO || best > 90) throw new Error("metar nodata");
    const cover = bestO.cover || "";
    let sky = -1;
    if (["CLR", "SKC", "NSC"].includes(cover)) sky = 0;
    else if (cover === "FEW") sky = 1;
    else if (cover === "SCT") sky = 2;
    else if (cover === "BKN" || cover === "OVC") sky = 3;
    const fog = (bestO.wxString || "").includes("FG") &&
      (bestO.visib ?? 99) < 0.62 && best < 40;
    return { sky, fog: fog ? 1 : 0 };
  } catch (e) {
    // Fallback: NOAA tgftp raw METAR text for VGHS (Dhaka).
    if (distKm(lat, lon, VGHS_LAT, VGHS_LON) > 90) throw e;
    const txt = await fetchText(
      "https://tgftp.nws.noaa.gov/data/observations/metar/stations/VGHS.TXT");
    const tok = txt.trim().split(/\s+/);
    const ti = tok.findIndex(t => /^[0-9]{6}Z$/.test(t));
    if (ti < 0) throw e;
    const obsMs = tafDayHourMs(+tok[ti].slice(0, 2), +tok[ti].slice(2, 4), Date.now()) +
      (+tok[ti].slice(4, 6)) * 60000;
    if (Date.now() - obsMs > 90 * 60 * 1000) throw new Error("metar stale");
    let sky = -1, visM = -1, fg = false;
    for (const t of tok.slice(ti + 1)) {
      if (/^(CLR|SKC|NSC)$/.test(t)) sky = Math.max(sky, 0);
      else if (/^FEW[0-9]/.test(t)) sky = Math.max(sky, 1);
      else if (/^SCT[0-9]/.test(t)) sky = Math.max(sky, 2);
      else if (/^(BKN|OVC)[0-9]/.test(t)) sky = Math.max(sky, 3);
      else if (/^[0-9]{4}$/.test(t)) visM = parseInt(t, 10);
      else if (t === "FG" || t === "+FG") fg = true;
    }
    const fog = fg && visM >= 0 && visM < 1000 &&
      distKm(lat, lon, VGHS_LAT, VGHS_LON) < 40;
    return { sky, fog: fog ? 1 : 0, via: "noaa" };
  }
}

async function fetchTaf() {
  try {
    const d = await fetchJson("https://aviationweather.gov/api/data/taf?ids=VGHS&format=json");
    const raw = Array.isArray(d) && d[0] ? d[0].rawTAF : null;
    if (!raw) throw new Error("taf nodata");
    return raw;
  } catch (e) {
    const txt = await fetchText(
      "https://tgftp.nws.noaa.gov/data/forecasts/taf/stations/VGHS.TXT");
    const i = txt.indexOf("TAF ");
    if (i < 0) throw e;
    return txt.slice(i).replace(/\s+/g, " ").trim();
  }
}

// BMD WIS2 SYNOP + WeatherAPI + OpenWeather + Google fog/sky votes
// (15 min tier; Google hourly). Fog needs measured visibility < 1 km:
// BMD alone only when fresh (<=2h) and near (<=40km), else 2 agree.
async function extraSkyVote(env, lat, lon, locKey, sources, night) {
  const src = [{ sky: -1, visM: -1, fog: 0 }, { sky: -1, visM: -1, fog: 0 },
               { sky: -1, visM: -1, fog: 0 }, { sky: -1, visM: -1, fog: 0 }];
  let bmdFreshNear = false;

  const jobs = [];
  jobs.push(tiered("bmd", locKey, (night ? 60 : 15) * 60, () => fetchBmd(lat, lon))
    .then(r => { if (r) { src[0] = r.row; bmdFreshNear = r.freshNear; }
      sources.bmd = r ? "ok" : "err:" + (tierErrors.bmd || "?"); }).catch(() => { sources.bmd = "err:" + (tierErrors.bmd || "?"); }));
  if (env.WEATHERAPI_KEY) jobs.push(
    tiered("weatherapi", locKey, (night ? 60 : 15) * 60, () => fetchWeatherApi(env, lat, lon), "weatherapi")
      .then(r => { if (r) src[1] = r; sources.weatherapi = r ? "ok" : "err/skip"; })
      .catch(() => { sources.weatherapi = "err"; }));
  if (env.OPENWEATHER_KEY) jobs.push(
    tiered("openweather", locKey, (night ? 60 : 15) * 60, () => fetchOpenWeather(env, lat, lon), "openweather")
      .then(r => { if (r) src[2] = r; sources.openweather = r ? "ok" : "err/skip"; })
      .catch(() => { sources.openweather = "err"; }));
  if (env.GOOGLE_WEATHER_KEY) jobs.push(
    tiered("google", locKey, (night ? 120 : 60) * 60, () => fetchGoogle(env, lat, lon), "google")
      .then(r => { if (r) src[3] = r; sources.google = r ? "ok" : "err/skip"; })
      .catch(() => { sources.google = "err"; }));
  await Promise.all(jobs);

  const fogVotes = src.filter(v => v.fog === 1).length;
  const fog = (fogVotes >= 2 || (src[0].fog === 1 && bmdFreshNear)) ? 1 : 0;
  let sky = src[0].sky >= 0 ? src[0].sky : -1;
  const agreed = agreedSky([src[1].sky, src[2].sky, src[3].sky]);
  if (agreed >= 0) sky = Math.max(sky, agreed);
  return { sky, fog };
}

async function fetchBmd(lat, lon) {
  const since = new Date(Date.now() - 6 * 3600 * 1000).toISOString().slice(0, 19) + "Z";
  const u = "https://wis2node.bmd.gov.bd/oapi/collections/urn:wmo:md:bd-bmd:synop/items" +
    "?limit=600&sortby=-reportTime&f=json&bbox=" +
    [lon - 0.7, lat - 0.6, lon + 0.7, lat + 0.6].map(x => x.toFixed(3)).join(",") +
    "&datetime=" + encodeURIComponent(since + "/..");
  const feats = (await fetchJson(u)).features || [];
  const stations = new Map();
  for (const f of feats) {
    const p = f.properties, g = f.geometry;
    if (!p || !g || !g.coordinates) continue;
    if (!["horizontal_visibility", "cloud_cover_total", "present_weather"].includes(p.name))
      continue;
    const [slo, sla] = g.coordinates;
    if (!validLatLon(sla, slo)) continue;
    const rep = Date.parse(p.reportTime || "");
    if (!rep || Date.now() - rep > 4 * 3600 * 1000) continue;
    const d = distKm(lat, lon, sla, slo);
    if (d > 60) continue;
    const id = p.wigos_station_identifier || ("geo:" + Math.round(sla*1000) + "," + Math.round(slo*1000));
    let st = stations.get(id);
    if (!st) { st = { d, rep: 0, visM: -1, visRep: 0, cloud: -1, cloudRep: 0, fogDesc: 0 }; stations.set(id, st); }
    if (p.name === "horizontal_visibility" && p.value != null && rep >= st.visRep) {
      st.visM = p.value; st.visRep = rep; st.rep = Math.max(st.rep, rep);
    } else if (p.name === "cloud_cover_total" && p.value != null && rep >= st.cloudRep) {
      st.cloud = p.value; st.cloudRep = rep; st.rep = Math.max(st.rep, rep);
    } else if (p.name === "present_weather" &&
        String(p.description || "").toUpperCase().includes("FOG")) st.fogDesc = 1;
  }
  let best = null;
  for (const st of stations.values())
    if ((st.visM >= 0 || st.cloud >= 0) && (!best || st.d < best.d)) best = st;
  if (!best) throw new Error("bmd nodata");
  return {
    row: { sky: best.cloud >= 0 ? cloudCode(0, best.cloud) : -1,
      visM: best.visM,
      fog: (best.visM >= 0 && best.visM < 1000) || best.fogDesc ? 1 : 0 },
    freshNear: best.d <= 40 && Date.now() - best.rep <= 2 * 3600 * 1000,
  };
}

async function fetchWeatherApi(env, lat, lon) {
  const u = "https://api.weatherapi.com/v1/current.json?key=" +
    encodeURIComponent(env.WEATHERAPI_KEY) + "&q=" + lat + "," + lon + "&aqi=no";
  const cur = (await fetchJson(u)).current;
  if (!cur) throw new Error("weatherapi nodata");
  const visM = cur.vis_km != null ? cur.vis_km * 1000 : -1;
  return { sky: cur.cloud != null ? cloudCode(0, cur.cloud) : -1, visM,
    fog: visM >= 0 && visM < 1000 ? 1 : 0 };
}

async function fetchOpenWeather(env, lat, lon) {
  // Classic free Current Weather only, never One Call.
  const u = "https://api.openweathermap.org/data/2.5/weather?lat=" + lat +
    "&lon=" + lon + "&appid=" + encodeURIComponent(env.OPENWEATHER_KEY) +
    "&units=metric";
  const root = await fetchJson(u);
  const visM = root.visibility != null ? root.visibility : -1;
  return { sky: root.clouds && root.clouds.all != null ? cloudCode(0, root.clouds.all) : -1,
    visM, fog: visM >= 0 && visM < 1000 ? 1 : 0 };
}

async function fetchGoogle(env, lat, lon) {
  const u = "https://weather.googleapis.com/v1/currentConditions:lookup?key=" +
    encodeURIComponent(env.GOOGLE_WEATHER_KEY) +
    "&location.latitude=" + lat + "&location.longitude=" + lon +
    "&unitsSystem=METRIC";
  const root = await fetchJson(u);
  let visM = -1;
  if (root.visibility && root.visibility.distance != null) {
    const d = root.visibility.distance;
    visM = root.visibility.unit === "MILES" ? d * 1609.34 : d * 1000;
  }
  const type = root.weatherCondition ? root.weatherCondition.type || "" : "";
  const fog = visM >= 0 ? visM < 1000 : type.toUpperCase().includes("FOG");
  return { sky: root.cloudCover != null ? cloudCode(0, root.cloudCover) : -1,
    visM, fog: fog ? 1 : 0 };
}

async function fetchRainbow(env, lat, lon) {
  const u = "https://api.rainbow.ai/nowcast/v1/precip-global/" + lon + "/" + lat;
  const root = await fetchJson(u, { "Ocp-Apim-Subscription-Key": env.RAINBOW_KEY });
  const data = root.forecast || [];
  if (!data.length) throw new Error("rainbow nodata");
  const nowSec = Math.floor(Date.now() / 1000);
  const b = [0, 0, 0, 0], seen = new Set();
  for (const o of data) {
    const t = o.timestampBegin || 0;
    if (!t) continue;
    let minute = Math.floor((t - nowSec) / 60);
    if (t < nowSec && nowSec - t < 60) minute = 0;
    if (minute < 0 || minute >= 60) continue;
    seen.add(minute);
    const rate = Math.max(0, o.precipRate || 0);
    b[Math.floor(minute / 15)] += rate / 60;
  }
  if (seen.size < 30) throw new Error("rainbow sparse");
  return b;
}

// Xweather lightning: risk-gated (5 min thunder risk / 10 min rain
// risk), monthly ledger cap, 401/429 stops polling for the month.
function lightningRiskLevel(code, thunderNext, nowRaining, rainProbNext, minutelyProb, gustNext) {
  if (isThunder(code) || thunderNext) return 2;
  if (nowRaining || rainProbNext >= 70 || minutelyProb >= 70 ||
      (rainProbNext >= 50 && gustNext >= 40)) return 1;
  return 0;
}

async function lightningAlert(env, lat, lon, risk, now) {
  if (risk <= 0) return null;
  const month = new Date(now).toISOString().slice(0, 7);
  const status = await cacheGet("xwstatus/" + month);
  if (status && (status.kind === "401" || status.kind === "429") &&
      now - (status.at || 0) < 24 * 3600 * 1000) return null;
  const last = await cacheGet("xwlast");
  const interval = risk >= 2 ? 5 * 60 * 1000 : 10 * 60 * 1000;
  if (last && now - last.at < interval) return null;
  // Ledger first: a failed poll still costs accesses.
  if (!(await ledgerAllow("xweather"))) return null;
  await cachePut("xwlast", { at: now }, 3600);
  const u = "https://data.api.xweather.com/lightning/closest?p=" + lat + "," + lon +
    "&radius=15km&limit=10&format=json&client_id=" +
    encodeURIComponent(env.XWEATHER_CLIENT_ID) + "&client_secret=" +
    encodeURIComponent(env.XWEATHER_CLIENT_SECRET);
  let body;
  try { body = await fetchJson(u); }
  catch (e) {
    const m = String(e && e.message || e);
    if (m.includes("401") || m.includes("403"))
      await cachePut("xwstatus/" + month, { kind: "401", at: now }, 40 * 24 * 3600);
    else if (m.includes("429"))
      await cachePut("xwstatus/" + month, { kind: "429", at: now }, 40 * 24 * 3600);
    return null;
  }
  const kind = lightningErrorKind(body);
  if (kind === "401" || kind === "429") {
    await cachePut("xwstatus/" + month, { kind, at: now }, 40 * 24 * 3600);
    return null;
  }
  const hit = parseLightning(body, now);
  if (!hit) return null;
  return { key: "lightning", sev: 3, text: lightningText(hit) };
}

function lightningErrorKind(root) {
  if (!root || typeof root !== "object") return "err";
  if (root.success) return "ok";
  const code = root.error ? String(root.error.code || "") : "";
  if (code.includes("warn_no_data")) return "ok";
  if (code.includes("invalid") || code.includes("unauthorized") || code.includes("auth"))
    return "401";
  if (code.includes("maxhits") || code.includes("limit") || code.includes("429"))
    return "429";
  return "err";
}

function parseLightning(root, now) {
  if (!root.success || !Array.isArray(root.response)) return null;
  let best = null, count = 0;
  for (const o of root.response) {
    const rel = o.relativeTo;
    if (!rel || rel.distanceKM == null) continue;
    let ageSec = -9999;
    if (o.ob) {
      if (o.ob.timestamp > 0) ageSec = Math.floor(now / 1000) - o.ob.timestamp;
      else if (o.ob.age != null) ageSec = o.ob.age;
    }
    const d = rel.distanceKM;
    if (d < 0 || d > 15 || ageSec < -120 || ageSec > 15 * 60) continue;
    count++;
    if (!best || d < best.d)
      best = { d, bearing: rel.bearing != null ? rel.bearing : -1 };
  }
  return best ? { ...best, count } : null;
}

function lightningText(hit) {
  const near = "about " + Math.max(1, Math.round(hit.d)) + " km" +
    (hit.bearing >= 0 ? " " + directionName(hit.bearing) : " away");
  const head = hit.count > 1
    ? `${hit.count} lightning strikes within 15 km. Nearest ${near}.`
    : `Lightning strike ${near} in the last few minutes.`;
  return head + " Stay indoors, away from open fields, trees and water.";
}

// ---------------- tiered cache + quota ledger ----------------

// Serve from Cache while fresh; otherwise fetch (counting against the
// source quota ledger when quotaName is given) and cache the result.
// Fetch errors are cached briefly as null so a dead source is not
// hammered every 5 min, but retries within the tier interval.
const tierErrors = {};
async function tiered(name, locKey, ttlSec, fetcher, quotaName) {
  const key = "src/" + name + "/" + locKey;
  const hit = await cacheGet(key);
  if (hit && Date.now() - hit.at < ttlSec * 1000) return hit.data;
  if (quotaName && !(await ledgerAllow(quotaName))) return (hit && Date.now()-hit.at < ttlSec*2000) ? hit.data : null; // v3.83 stale guard
  try {
    const data = await fetcher();
    await cachePut(key, { at: Date.now(), data }, ttlSec + 3600);
    return data;
  } catch (e) {
    tierErrors[name] = String(e && e.message || e);
    // Keep last good data; only move retry time. Quota sources back
    // off longer so a dead source cannot burn the monthly cap.
    const retryMs = quotaName ? Math.max(15 * 60 * 1000, ttlSec * 500)
                              : 5 * 60 * 1000;
    await cachePut(key, { at: Date.now() - ttlSec * 1000 + retryMs,
      data: hit ? hit.data : null }, ttlSec + 3600);
    return (hit && Date.now()-hit.at < ttlSec*2000) ? hit.data : null; // stale guard: >2x ttl never served as current
  }
}

// Count one attempt against the server-share cap; false = do not
// call. Hard stop at cap; at >=90% non-essential sources pause
// (stale cache is served by tiered()) so the last 10% is reserved
// for essential rain/lightning calls until the period resets.
async function ledgerAllow(name) {
  const q = QUOTA[name];
  if (!q) return true;
  const period = quotaPeriod(q.period);
  const key = "ledger/" + name + "/" + period;
  const cur = await cacheGet(key);
  const n = cur ? cur.n : 0;
  if (n >= q.cap) return false;
  if (!q.essential && n >= q.cap * QUOTA_GUARD) return false;
  await cachePut(key, { n: n + 1, since: (cur && cur.since) || Date.now() },
    40 * 24 * 3600);
  return true;
}
// Count-only ledger access (Open-Meteo): increments by n and
// returns the period total; never blocks the caller. Same
// "ledger/<name>/<period>" kv row as ledgerAllow, so /health
// quotaReport picks it up unchanged.
async function ledgerUsed(name) {
  const q = QUOTA[name];
  if (!q) return 0;
  const cur = await cacheGet("ledger/" + name + "/" +
    quotaPeriod(q.period));
  return cur ? cur.n || 0 : 0;
}
async function ledgerCount(name, n) {
  const q = QUOTA[name];
  if (!q || !n) return 0;
  const key = "ledger/" + name + "/" + quotaPeriod(q.period);
  const cur = await cacheGet(key);
  const total = (cur ? cur.n || 0 : 0) + n;
  await cachePut(key, { n: total, since: (cur && cur.since) || Date.now() },
    40 * 24 * 3600);
  return total;
}
function quotaPeriod(kind, nowMs) {
  const iso = new Date(nowMs || Date.now()).toISOString();
  return kind === "day" ? iso.slice(0, 10) : iso.slice(0, 7);
}
// Quota report for /health: used, cap, %, projected period-end
// total at current pace, and status. Projection is pace-based
// (used / elapsed fraction of period); early in a period it is
// noisy, so elapsedDays is included for honest reading.
async function quotaReport() {
  const now = Date.now();
  const d = new Date(now);
  const out = {};
  for (const [name, q] of Object.entries(QUOTA)) {
    const cur = await cacheGet("ledger/" + name + "/" + quotaPeriod(q.period, now));
    const used = cur ? cur.n : 0;
    let frac, elapsedDays;
    if (q.period === "day") {
      frac = (d.getUTCHours() * 3600 + d.getUTCMinutes() * 60 + d.getUTCSeconds()) / 86400;
      elapsedDays = frac;
    } else {
      const daysInMonth = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).getUTCDate();
      elapsedDays = d.getUTCDate() - 1 + d.getUTCHours() / 24;
      frac = elapsedDays / daysInMonth;
    }
    // Pace from when this ledger actually started counting (it may
    // have started mid-period), not from period start.
    const since = cur && cur.since ? cur.since : now;
    const countedDays = Math.max((now - since) / 86400000, 1 / 24);
    const periodDays = q.period === "day" ? 1
      : new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).getUTCDate();
    const remainingDays = Math.max(0, periodDays - elapsedDays);
    const projected = (used === 0 || countedDays < 0.25) ? used
      : Math.round(used + (used / countedDays) * remainingDays);
    const pct = Math.round(used / q.cap * 1000) / 10;
    out[name] = {
      used, cap: q.cap, pct, projected,
      essential: q.essential, period: q.period,
      elapsedDays: Math.round(elapsedDays * 10) / 10,
      status: used >= q.cap ? "exhausted"
        : pct >= 90 ? "guard90"
        : projected > q.cap ? "projected-over" : "ok",
    };
  }
  return out;
}

// ---------------- state: D1 primary, Cache fallback ----------------

async function pingHealth(env) {
  const hc = env.HEALTHCHECK_URL || env.HEALTHCHECK_PING_URL;
  if (!hc) return;
  try {
    const r = await fetch(hc, { method: "GET", signal: AbortSignal.timeout(5000) });
    await cachePut("healthcheck-last", { at: Date.now(), status: r.status }, 7 * 24 * 3600);
  } catch (e) {
    await cachePut("healthcheck-last",
      { at: Date.now(), status: 0, error: String(e && e.message || e).slice(0, 80) },
      7 * 24 * 3600).catch(() => {});
  }
}
// healthchecks.io fail signal for a source-down episode: GET
// <ping-url>/fail (URL itself is never logged or returned).
async function pingHealthFail(env) {
  const hc = env.HEALTHCHECK_URL || env.HEALTHCHECK_PING_URL;
  if (!hc) return;
  const base = hc.replace(/\/+$/, "");
  const failUrl = base.endsWith("/fail") ? base : base + "/fail";
  try {
    const r = await fetch(failUrl,
      { method: "GET", signal: AbortSignal.timeout(5000) });
    await cachePut("healthcheck-last",
      { at: Date.now(), status: r.status, fail: true }, 7 * 24 * 3600);
  } catch (e) {
    await cachePut("healthcheck-last",
      { at: Date.now(), status: 0, fail: true,
        error: String(e && e.message || e).slice(0, 80) },
      7 * 24 * 3600).catch(() => {});
  }
}
let dbReady = false;
async function dbInit() {
  if (dbReady || !ENV || !ENV.DB) return;
  await ENV.DB.prepare(
    "CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT, exp INTEGER)"
  ).run();
  dbReady = true;
}
function cacheKey(name) {
  return new Request("https://instaweather-push.internal/" + name);
}
async function cacheGet(name) {
  if (ENV && ENV.DB) {
    try {
      await dbInit();
      const row = await ENV.DB.prepare("SELECT v, exp FROM kv WHERE k = ?")
        .bind(name).first();
      if (row && row.exp > Date.now()) return JSON.parse(row.v);
      if (row) return null; // expired in D1: do not resurrect from Cache
    } catch { /* fall through to Cache */ }
  }
  try {
    const r = await caches.default.match(cacheKey(name));
    return r ? await r.json() : null;
  } catch { return null; }
}
async function cachePut(name, value, ttlSec) {
  if (ENV && ENV.DB) {
    try {
      await dbInit();
      await ENV.DB.prepare(
        "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) " +
        "ON CONFLICT(k) DO UPDATE SET v = excluded.v, exp = excluded.exp"
      ).bind(name, JSON.stringify(value), Date.now() + ttlSec * 1000).run();
      try { await caches.default.delete(cacheKey(name)); } catch {}
      return;
    } catch { /* fall through to Cache */ }
  }
  await caches.default.put(cacheKey(name), new Response(JSON.stringify(value), {
    headers: { "content-type": "application/json",
      "cache-control": "max-age=" + ttlSec },
  }));
}

// ---------------- FCM ----------------


// ---------------- v3.85 BMD CAP + FCM delivery mapa ----------------
const BMD_RSS = "https://cap.bmd.gov.bd/api/cap/rss.xml";
const BMD_POLL_MS = 15 * 60 * 1000;
function xmlTag(xml, tag) {
  const m = xml.match(new RegExp("<(?:cap:)?" + tag + "(?:\\s[^>]*)?>([\\s\\S]*?)</(?:cap:)?" + tag + ">"));
  return m ? xmlUnescape(m[1].trim()) : "";
}
function xmlTags(xml, tag) {
  const out = [], re = new RegExp("<(?:cap:)?" + tag + "(?:\\s[^>]*)?>([\\s\\S]*?)</(?:cap:)?" + tag + ">", "g");
  let m; while ((m = re.exec(xml))) out.push(xmlUnescape(m[1].trim()));
  return out;
}
function xmlUnescape(t) {
  return String(t || "").replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, "$1")
    .replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'").replace(/&amp;/g, "&");
}
function bmdSev(severity) {
  const v = String(severity || "").toLowerCase();
  if (v === "extreme" || v === "severe") return 3;
  if (v === "moderate") return 2;
  return 1; // minor / unknown: quiet sev1, still official
}
function pointInPolygon(lat, lon, poly) {
  const pts = String(poly || "").trim().split(/\s+/).map(p => {
    const [la, lo] = p.split(",").map(Number); return [la, lo];
  }).filter(p => Number.isFinite(p[0]) && Number.isFinite(p[1]));
  if (pts.length < 3) return false;
  let inside = false;
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
    const [yi, xi] = pts[i], [yj, xj] = pts[j];
    if ((yi > lat) !== (yj > lat) &&
        lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}
// Pure validator (self-check mirrors these rules): returns
// {ok, sev, headline...} or {ok:false, why}. Never throws.
function validateBmdCap(xml, lat, lon, now) {
  try {
    const sender = xmlTag(xml, "sender").toLowerCase();
    const senderName = xmlTag(xml, "senderName");
    if (!sender.endsWith("@bmd.gov.bd") &&
        !/bangladesh meteorological department/i.test(senderName))
      return { ok: false, why: "sender" };
    if (xmlTag(xml, "status") !== "Actual") return { ok: false, why: "status" };
    const msgType = xmlTag(xml, "msgType");
    if (msgType !== "Alert" && msgType !== "Update")
      return { ok: false, why: "msgType" };
    const expires = Date.parse(xmlTag(xml, "expires"));
    if (!Number.isFinite(expires) || expires <= now)
      return { ok: false, why: "expired" };
    const areas = xmlTags(xml, "areaDesc");
    const polys = xmlTags(xml, "polygon");
    const relevant = areas.some(a => /dhaka/i.test(a)) ||
      polys.some(p => pointInPolygon(lat, lon, p)) ||
      polys.some(p => pointInPolygon(23.7465, 90.3760, p)); // Dhanmondi
    if (!relevant) return { ok: false, why: "area" };
    const headline = xmlTag(xml, "headline");
    if (!headline) return { ok: false, why: "headline" };
    return { ok: true, sev: bmdSev(xmlTag(xml, "severity")),
      event: xmlTag(xml, "event"), headline,
      description: xmlTag(xml, "description"),
      instruction: xmlTag(xml, "instruction"),
      expires, areas };
  } catch { return { ok: false, why: "parse" }; }
}
async function maybePollBmdCap(env) {
  const now = Date.now();
  const st = (await cacheGet("bmdcap").catch(() => null)) ||
    { seen: [], fails: 0, nextPollAt: 0 };
  if (st.nextPollAt && now < st.nextPollAt) return { skipped: true };
  const sync = await cacheGet("sync").catch(() => null);
  const lat = sync ? sync.lat : (num(env.LAT) ?? DEFAULT_LAT);
  const lon = sync ? sync.lon : (num(env.LON) ?? DEFAULT_LON);
  const token = (sync && sync.token) || env.DEVICE_TOKEN;
  try {
    const headers = { "User-Agent": "Instaweather/3.85 (personal weather app)" };
    if (st.etag) headers["If-None-Match"] = st.etag;
    if (st.lastModified) headers["If-Modified-Since"] = st.lastModified;
    const res = await fetch(BMD_RSS,
      { headers, signal: AbortSignal.timeout(10000) });
    if (res.status === 304) {
      await cachePut("bmdcap", { ...st, fails: 0, lastPollAt: now,
        nextPollAt: now + BMD_POLL_MS }, 30 * 24 * 3600);
      return { notModified: true };
    }
    if (!res.ok) throw new Error("HTTP " + res.status);
    const rss = await res.text();
    if (rss.length > 512 * 1024) throw new Error("rss too large");
    const items = [];
    for (const chunk of rss.split(/<item>/).slice(1)) {
      const guid = xmlTag(chunk, "guid"), link = xmlTag(chunk, "link");
      const pub = Date.parse(xmlTag(chunk, "pubDate"));
      if (guid && link) items.push({ guid, link, pub });
    }
    const seen = new Set(st.seen || []);
    const fresh = items.filter(i => !seen.has(i.guid));
    // Newest first; only recent items may alert (first-deploy
    // flood guard), older/expired are just marked seen.
    fresh.sort((a, b) => (b.pub || 0) - (a.pub || 0));
    let alerted = 0;
    for (const item of fresh) {
      seen.add(item.guid);
      if (alerted >= 2) continue;
      if (!item.pub || now - item.pub > 48 * 3600 * 1000) continue;
      let u; try { u = new URL(item.link); } catch { continue; }
      if (u.protocol !== "https:" || u.hostname !== "cap.bmd.gov.bd" ||
          !u.pathname.startsWith("/api/cap/")) continue;
      const capRes = await fetch(u.toString(), {
        headers: { "User-Agent": headers["User-Agent"] },
        signal: AbortSignal.timeout(10000) }).catch(() => null);
      if (!capRes || !capRes.ok) continue;
      const xml = await capRes.text().catch(() => "");
      if (!xml || xml.length > 512 * 1024) continue;
      const v = validateBmdCap(xml, lat, lon, now);
      if (!v.ok) continue;
      const alertId = "bmd-" + item.guid.slice(0, 64);
      const title = v.sev >= 3 ? "Emergency" : "BMD warning";
      const body = (v.headline +
        (v.instruction ? "\n" + v.instruction : "") +
        "\nSource: Bangladesh Meteorological Department (BMD)")
        .slice(0, 900);
      await pendingStore({ alertId, key: "bmd_cap", title, body,
        sev: v.sev, createdAt: now, lastPushAt: now }).catch(() => {});
      let fcmOk = false;
      if (token) {
        const r = await sendPush(env, token, {
          title, body, ttlSec: pendingExpiryMs(v.sev) / 1000,
          data: { type: "alert", alertId, key: "bmd_cap",
            keys: "bmd_cap", sev: String(v.sev), title, body,
            ts: String(now) },
          tag: "bmd_cap",
        }).catch(() => ({ ok: false }));
        fcmOk = !!r.ok;
      }
      await recordDelivery(alertId, { key: "bmd_cap", sev: v.sev,
        createdAt: now, sentAt: token ? Date.now() : null,
        fcmOk, noToken: !token }).catch(() => {});
      alerted++;
      st.lastAlertAt = now;
    }
    await cachePut("bmdcap", { ...st, seen: [...seen].slice(-100),
      fails: 0, lastPollAt: now, nextPollAt: now + BMD_POLL_MS,
      etag: res.headers.get("etag") || st.etag || null,
      lastModified: res.headers.get("last-modified") || st.lastModified || null },
      30 * 24 * 3600);
    return { alerted, fresh: fresh.length };
  } catch (e) {
    // Backoff 15/30/60/120 min; silent fallback, no alert.
    const fails = (st.fails || 0) + 1;
    const wait = Math.min(120, 15 * Math.pow(2, Math.min(fails - 1, 3))) * 60 * 1000;
    await cachePut("bmdcap", { ...st, fails, lastPollAt: now,
      nextPollAt: now + wait, lastError: String(e && e.message || e).slice(0, 80) },
      30 * 24 * 3600).catch(() => {});
    return { error: true, fails };
  }
}
// Delivery ledger: one kv record per alert + recent index (50).
async function recordDelivery(alertId, patch) {
  if (!alertId) return;
  const now = Date.now();
  const cur = (await cacheGet("delivery/" + alertId).catch(() => null)) || {};
  const next = { ...cur, alertId,
    key: patch.key || cur.key || "", sev: patch.sev || cur.sev || 1,
    createdAt: cur.createdAt || patch.createdAt || now,
    sentAt: patch.sentAt !== undefined ? patch.sentAt : (cur.sentAt || null),
    fcmOk: patch.fcmOk !== undefined ? patch.fcmOk : (cur.fcmOk || false),
    noToken: patch.noToken || cur.noToken || false,
    attempts: (cur.attempts || 0) + (patch.sentAt ? 1 : 0),
    repushes: (cur.repushes || 0) + (patch.repush ? 1 : 0),
    receivedAt: cur.receivedAt || null, shownAt: cur.shownAt || null,
    soundAt: cur.soundAt || null, stoppedAt: cur.stoppedAt || null };
  await cachePut("delivery/" + alertId, next, 14 * 24 * 3600);
  const recent = (await cacheGet("delivery-recent").catch(() => null)) || [];
  const kept = recent.filter(x => x.alertId !== alertId);
  kept.push(next);
  await cachePut("delivery-recent", kept.slice(-50), 14 * 24 * 3600);
}
async function deliveryAck(alertId, stage, deviceTs) {
  const now = Date.now();
  const cur = (await cacheGet("delivery/" + alertId).catch(() => null)) ||
    { alertId, createdAt: null, attempts: 0 };
  const field = stage === "received" ? "receivedAt"
    : stage === "sound" ? "soundAt"
    : stage === "stopped" ? "stoppedAt" : "shownAt";
  if (!cur[field]) cur[field] = now; // first ack wins
  if (deviceTs) cur.deviceTs = deviceTs;
  await cachePut("delivery/" + alertId, cur, 14 * 24 * 3600);
  const recent = (await cacheGet("delivery-recent").catch(() => null)) || [];
  const i = recent.findIndex(x => x.alertId === alertId);
  if (i >= 0) recent[i] = { ...recent[i], ...cur };
  else recent.push(cur);
  await cachePut("delivery-recent", recent.slice(-50), 14 * 24 * 3600);
}
function deliveryCause(d, now) {
  if (d.noToken) return "no-token";
  if (d.sentAt && !d.fcmOk && !d.receivedAt) return "fcm-failed";
  if (!d.receivedAt)
    return now - (d.createdAt || now) > 30 * 60 * 1000
      ? "no-ack (frozen/offline?)" : "waiting";
  const lat = d.receivedAt - (d.sentAt ?? d.createdAt ?? d.receivedAt);
  if (lat > 5 * 60 * 1000) return "slow-delivery (freeze/network)";
  if (d.shownAt && d.shownAt - d.receivedAt > 5 * 60 * 1000)
    return "shown-late (screen-off hold)";
  return "fast";
}
function deliverySummary(recent) {
  const now = Date.now();
  const week = (recent || []).filter(d => d.createdAt &&
    now - d.createdAt < 7 * 24 * 3600 * 1000);
  const lats = week.filter(d => d.receivedAt && (d.sentAt || d.createdAt))
    .map(d => d.receivedAt - (d.sentAt || d.createdAt))
    .filter(x => x >= 0).sort((a, b) => a - b);
  const pct = q => lats.length
    ? Math.round(lats[Math.min(lats.length - 1, Math.floor(q * lats.length))] / 1000)
    : null;
  return { last7d: week.length,
    received: week.filter(d => d.receivedAt).length,
    shown: week.filter(d => d.shownAt).length,
    fcmFailed: week.filter(d => d.sentAt && !d.fcmOk).length,
    medianLatencySec: pct(0.5), p90LatencySec: pct(0.9) };
}
async function deliveryStats(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  const recent = (await cacheGet("delivery-recent").catch(() => null)) || [];
  const now = Date.now();
  return json({ ok: true, summary: deliverySummary(recent),
    recent: recent.slice(-20).reverse().map(d => ({ ...d,
      latencySec: d.receivedAt && (d.sentAt || d.createdAt)
        ? Math.round((d.receivedAt - (d.sentAt || d.createdAt)) / 1000) : null,
      cause: deliveryCause(d, now) })) });
}

async function sendPush(env, token, msg) {
  if (!env.FCM_PROJECT_ID || !env.FCM_CLIENT_EMAIL || !env.FCM_PRIVATE_KEY)
    return { ok: false, error: "FCM secrets not set" };
  const access = await getAccessToken(env);
  // Priority split: HIGH only sev2/sev3 alerts and server_down;
  // NORMAL for loc, pending_wake, sev1, server_ok, test (a NORMAL
  // data push may wait for the next device wake — intended for
  // non-urgent wakes, saves the HIGH quota for real alerts).
  // collapse_key: only the newest loc / control push is kept by
  // FCM while the device is offline. msg.priority / msg.collapseKey
  // override the derivation when a caller needs to force it.
  const data = msg.data || {};
  const sev = parseInt(data.sev, 10);
  const high = msg.priority ? msg.priority === "HIGH"
    : data.type === "server_down" || sev >= 2;
  const collapseKey = msg.collapseKey ||
    (data.type === "loc" ? "loc"
      : (data.type === "server_down" || data.type === "server_ok")
        ? "control" : null);
  const message = { token, data,
    android: { priority: high ? "HIGH" : "NORMAL",
      ttl: (msg.ttlSec ? msg.ttlSec : 3600) + "s",
      ...(collapseKey ? { collapse_key: collapseKey } : {}) } };
  if (msg.title) {
    message.notification = { title: msg.title, body: msg.body };
    message.android.notification = { channel_id: "alerts", sound: "default",
      tag: msg.tag || "instaweather" };
  }
  const sendOne = async (m) => {
    const res = await fetch(
      `https://fcm.googleapis.com/v1/projects/${env.FCM_PROJECT_ID}/messages:send`,
      { method: "POST",
        headers: { Authorization: `Bearer ${access}`, "content-type": "application/json" },
        body: JSON.stringify({ message: m }), signal: AbortSignal.timeout(10000) });
    const text = await res.text();
    if (!res.ok && (text.includes("UNREGISTERED") || text.includes("registration-token-not-registered")))
      await cachePut("token-dead", { at: Date.now() }, 30 * 24 * 3600).catch(() => {});
    return { ok: res.ok, status: res.status, body: text.slice(0, 300) };
  };
  // v3.83 dual-track sev3: notification track (system tray even if
  // guest frozen) + data track (app wakes, sound loop). Same
  // alertId/tag, app dedupe by alertId prevents double buzz.
  if (sev >= 3 && msg.title && data.alertId) {
    const dataMsg = { token, data: { ...data, track: "data" },
      android: { priority: "HIGH", ttl: message.android.ttl } };
    const notifMsg = { ...message, data: { ...data, track: "notif" } };
    const [a, b] = await Promise.all([sendOne(notifMsg), sendOne(dataMsg)]);
    return { ok: a.ok || b.ok, status: a.status, dual: true,
      notifOk: a.ok, dataOk: b.ok, body: (a.body||"").slice(0,150) };
  }
  return sendOne(message);
}

let cachedToken = null, cachedExp = 0;
async function getAccessToken(env) {
  if (cachedToken && Date.now() < cachedExp - 60000) return cachedToken;
  const now = Math.floor(Date.now() / 1000);
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = b64url(JSON.stringify({
    iss: env.FCM_CLIENT_EMAIL,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600,
  }));
  const unsigned = `${header}.${claim}`;
  const key = await importKey(env.FCM_PRIVATE_KEY);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key,
    new TextEncoder().encode(unsigned));
  const jwt = `${unsigned}.${b64urlBytes(new Uint8Array(sig))}`;
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
    body: `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${jwt}`,
    signal: AbortSignal.timeout(10000),
  });
  const d = await res.json();
  if (!d.access_token) throw new Error("oauth failed");
  cachedToken = d.access_token;
  cachedExp = Date.now() + d.expires_in * 1000;
  return cachedToken;
}

async function importKey(pem) {
  const clean = pem.replace(/\\n/g, "\n").replace(/-----[^-]+-----/g, "").replace(/\s/g, "");
  const der = Uint8Array.from(atob(clean), c => c.charCodeAt(0));
  return crypto.subtle.importKey("pkcs8", der,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
}
function b64url(s) {
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
function b64urlBytes(b) {
  let s = ""; b.forEach(x => s += String.fromCharCode(x)); return b64url(s);
}

// ---------------- shared rules (mirror WeatherEngine.java) ----------------

function condition(code) {
  if (code === 0) return "Clear Sky";
  if (code === 1) return "Mostly Clear";
  if (code === 2) return "Partly Cloudy";
  if (code === 3) return "Cloudy";
  if (code === 45 || code === 48) return "Fog";
  if (code === 51 || code === 53 || code === 55) return "Drizzle";
  if (code === 56 || code === 57) return "Freezing Drizzle";
  if (code === 61) return "Light Rain";
  if (code === 63) return "Moderate Rain";
  if (code === 65) return "Heavy Rain";
  if (code === 66 || code === 67) return "Freezing Rain";
  if (code === 71 || code === 73 || code === 75 || code === 77) return "Snow";
  if (code === 80) return "Light Rain Showers";
  if (code === 81) return "Rain Showers";
  if (code === 82) return "Violent Rain Showers";
  if (code === 85 || code === 86) return "Snow Showers";
  if (code === 95) return "Thunderstorm";
  if (code === 96 || code === 99) return "Thunderstorm with Hail";
  return "Changing Weather";
}
const isRainCode = c => (c >= 51 && c <= 67) || (c >= 80 && c <= 82) || c >= 95;
const isThunder = c => c === 95 || c === 96 || c === 99;
const thunderVote = (votes, answered) =>
  votes >= 3 || (votes >= 2 && answered > 0 && votes * 2 >= answered);
const thunderConfirmed = (votes, answered) =>
  thunderVote(votes, answered) || answered < 4;

function cloudCode(code, cover) {
  if (code > 3 || cover < 0) return code;
  if (cover < 15) return 0;
  if (cover < 40) return 1;
  if (cover < 75) return 2;
  return 3;
}
function agreedSky(skies) {
  const v = skies.filter(s => s >= 0).sort((a, b) => a - b);
  if (!v.length) return -1;
  if (v.length === 1) return Math.min(v[0], 2);
  return v[v.length - 2];
}
function directionName(bearingDeg) {
  const names = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"];
  let b = bearingDeg % 360; if (b < 0) b += 360;
  return names[Math.floor((b + 22.5) / 45) % 8];
}
function distKm(la1, lo1, la2, lo2) {
  const dLa = (la2 - la1) * Math.PI / 180, dLo = (lo2 - lo1) * Math.PI / 180;
  const a = Math.sin(dLa / 2) ** 2 +
    Math.cos(la1 * Math.PI / 180) * Math.cos(la2 * Math.PI / 180) *
    Math.sin(dLo / 2) ** 2;
  return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

// TAF dense fog: FG (not -FG/VCFG) with visibility <=800m, group
// overlapping the next 12h, only within 60 km of VGHS. Port of the
// app's tafDenseFogSoon.
function tafGroupDenseFog(tok, from, to) {
  let fg = false, visM = -1;
  for (let i = from; i < to; i++) {
    const t = tok[i];
    if (t === "FG" || t === "+FG") fg = true;
    else if (/^[0-9]{4}$/.test(t)) visM = parseInt(t, 10);
    else if (t === "1/2SM" || t === "1/4SM" || t === "0SM") visM = 800;
    else if (t.endsWith("SM")) visM = 9999;
  }
  return fg && visM >= 0 && visM <= 800;
}
function tafDayHourMs(dd, hh, nowMs) {
  let best = 0, bestDiff = Infinity;
  const base = new Date(nowMs);
  for (let dm = -1; dm <= 1; dm++) {
    const ms = Date.UTC(base.getUTCFullYear(), base.getUTCMonth() + dm, dd, hh);
    const diff = Math.abs(ms - nowMs);
    if (diff < bestDiff) { bestDiff = diff; best = ms; }
  }
  return best;
}
function tafDenseFogSoon(rawTaf, nowMs, lat, lon) {
  try {
    if (!rawTaf || distKm(lat, lon, VGHS_LAT, VGHS_LON) > 60) return false;
    const tok = rawTaf.trim().split(/\s+/);
    let validFrom = 0, validTo = 0;
    for (const t of tok) {
      if (/^[0-9]{4}\/[0-9]{4}$/.test(t)) {
        validFrom = tafDayHourMs(+t.slice(0, 2), +t.slice(2, 4), nowMs);
        validTo = tafDayHourMs(+t.slice(5, 7), +t.slice(7, 9), nowMs);
        if (validTo <= validFrom) validTo += 24 * 3600 * 1000;
        break;
      }
    }
    if (!validFrom) return false;
    const horizon = nowMs + 12 * 3600 * 1000;
    const groups = [];
    let start = 0;
    for (let i = 1; i < tok.length; i++) {
      const t = tok[i];
      if (t === "BECMG" || t === "TEMPO" || /^FM[0-9]{6}$/.test(t) ||
          /^PROB[0-9]{2}$/.test(t)) {
        groups.push([start, i]); start = i;
      }
    }
    groups.push([start, tok.length]);
    const periodOf = (a, b) => {
      for (let i = a; i < Math.min(b, a + 3); i++) {
        if (/^[0-9]{4}\/[0-9]{4}$/.test(tok[i])) {
          const f = tafDayHourMs(+tok[i].slice(0, 2), +tok[i].slice(2, 4), nowMs);
          let t2 = tafDayHourMs(+tok[i].slice(5, 7), +tok[i].slice(7, 9), nowMs);
          if (t2 <= f) t2 += 24 * 3600 * 1000;
          return [f, t2];
        }
      }
      return null;
    };
    for (let g = 0; g < groups.length; g++) {
      const [a, b] = groups[g];
      let gFrom = validFrom, gTo = validTo;
      if (g > 0) {
        const head = tok[a];
        if (/^FM[0-9]{6}$/.test(head)) {
          gFrom = tafDayHourMs(+head.slice(2, 4), +head.slice(4, 6), nowMs) +
            (+head.slice(6, 8)) * 60000;
        } else {
          const p = periodOf(a, b);
          if (p) [gFrom, gTo] = p;
        }
      } else if (groups.length > 1) {
        const [na, nb] = groups[1];
        const head = tok[na];
        if (/^FM[0-9]{6}$/.test(head))
          gTo = tafDayHourMs(+head.slice(2, 4), +head.slice(4, 6), nowMs) +
            (+head.slice(6, 8)) * 60000;
        else {
          const p = periodOf(na, nb);
          if (p) gTo = p[0];
        }
      }
      if (gTo <= nowMs || gFrom > horizon) continue;
      if (tafGroupDenseFog(tok, a, b)) return true;
    }
    return false;
  } catch { return false; }
}

// ---------------- small helpers ----------------

async function fetchJson(u, headers) {
  const res = await fetch(u, {
    headers: { "User-Agent": "Instaweather/3.41 (personal weather app)", ...(headers || {}) },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.json();
}
async function fetchText(u) {
  const res = await fetch(u, {
    headers: { "User-Agent": "Instaweather/3.41 (personal weather app)" },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.text();
}
function num(v) {
  const n = typeof v === "number" ? v : parseFloat(v);
  return Number.isFinite(n) ? n : null;
}
function validLatLon(lat, lon) {
  return lat != null && lon != null && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 &&
    !(lat === 0 && lon === 0);
}
// Open-Meteo Asia/Dhaka local ISO ("2026-12-21T22:15") -> epoch ms.
function parseDhakaIso(s) {
  if (!s || s.length < 16) return 0;
  const ms = Date.parse(s.slice(0, 16) + ":00+06:00");
  return Number.isFinite(ms) ? ms : 0;
}
function safeEq(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length)
    return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}
function json(obj, status) {
  return new Response(JSON.stringify(obj), {
    status: status || 200, headers: { "content-type": "application/json" },
  });
}

// Heartbeat Durable Object: alarm every 20s writes heartbeat time to
// shared D1 (no weather source, quota zero). Cron (1 min) re-arms it
// if the alarm chain ever dies. Watchdog limit stays 90s, so ~4.5
// missed heartbeats are needed before alarm = false alarm near zero.
export class HeartbeatDO {
  constructor(state, env) { this.state = state; this.env = env; }
  async fetch() { await this.arm(); return new Response("ok"); }
  async arm() {
    const cur = await this.state.storage.getAlarm();
    if (!cur || cur < Date.now()) await this.state.storage.setAlarm(Date.now() + 1000);
  }
  async alarm() {
    ENV = this.env;
    try { await cachePut("heartbeat", { at: Date.now() }, 3600); } catch {}
    try { await materializeDelayedPending(); } catch {} // v3.58
    finally {
      try { await this.state.storage.setAlarm(Date.now() + 20000); }
      catch {} // cron (1 min) re-arms if this ever fails
    }
  }
}
async function ensureHeartbeat(env) {
  if (!env.HEARTBEAT) return;
  const stub = env.HEARTBEAT.get(env.HEARTBEAT.idFromName("main"));
  await stub.fetch("https://heartbeat/start");
}
