// Independent watchdog: Durable Object alarm every 10s runs the
// check (1-min cron only re-arms the DO chain if it died), reads
// main worker's heartbeat + last weather run from shared D1.
// Down = heartbeat older than 90s (main writes it every minute),
// or weather check older than 12 min while heartbeat lives, and
// the down state must then persist DOWN_CONFIRM_MS (2 min)
// before the user is notified. Recovery needs 2 healthy
// samples before the server_ok notice. Alert once per episode,
// recovery notice once. Direct FCM push
// when this worker has its own FCM secrets (set in the dashboard:
// FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY —
// same values as main worker); until then falls back to main
// /alert-down + /alert-ok (works while main HTTP is alive, which
// covers cron-chain death; whole-Cloudflare outage is covered by
// the external email healthcheck, not by this worker).
// Device token is read from D1 sync inside the worker, never logged.
//
// Control pushes (server_down / server_ok) are DATA-ONLY: no FCM
// notification payload, so the app itself decides how to show them
// (visible emergency weather alerts keep their notification payload
// on the main worker). data = {type, controlId, ts, title, body,
// alertId=controlId}, collapse_key "control" (only the newest
// control survives offline queueing), HIGH priority for
// server_down / NORMAL for server_ok (same split as main), TTL 900s. The app acks with
// POST /ack (here and on main) header x-app-secret = APP_SECRET,
// JSON {controlId, type, ts}. Last control {controlId, type, ts,
// title, body, ackedAt, attempts, lastSentAt, lastAttemptAt} lives
// in shared D1 key "control-last" (attempts = FCM-accepted sends).
// No ack within ~3 min -> resend the SAME controlId, at most 3
// resends, only while the state still matches (still down for
// server_down, still ok for server_ok). Simulated down uses an
// ephemeral sim- controlId and never writes control state, so a
// simulation can neither suppress nor fake a real ack.
// Required secrets: FCM_PROJECT_ID, FCM_CLIENT_EMAIL,
// FCM_PRIVATE_KEY, TEST_SECRET and APP_SECRET (app ack/status
// auth; same value as main worker + app Safe field).
// Main worker URL from env (MAIN_URL var/secret) — the account's
// workers.dev subdomain is not hard-coded in the repo. The service
// binding (env.MAIN) routes by path, so the fallback host only
// matters for the public /health verify, which is skipped when
// MAIN_URL is unset.
function mainUrl(env) {
  return (env.MAIN_URL || "https://instaweather-push.pallobhasan62.workers.dev")
    .replace(/\/+$/, "");
}
const HB_STALE_MS = 90 * 1000;
const DOWN_CONFIRM_MS = 120 * 1000; // v4.17 flap fix: down must persist ~2min before user notify; app backup starts silently on its own health check
const SUSPECT_GAP_MS = 5 * 60 * 1000; // unobserved gap: suspect cannot confirm across it
const SUSPECT_MAX_MS = 30 * 60 * 1000; // suspect older than this is stale, re-confirm
const RECOVERY_SAMPLES = 2; // healthy samples before server_ok notice

// v4.19 suspect validation (pure, node-tested): a suspectSince
// from before an unobserved gap (watchdog itself was dead /
// state not checked), a future suspectSince (clock/state
// corruption), an inconsistent suspect after the last check, or
// a suspect older than SUSPECT_MAX_MS must NOT instant-confirm
// a down episode on the first new sample. It restarts the
// 2-min confirmation from now.
function validateSuspect(suspectSince, lastCheck, now) {
  if (!suspectSince || typeof suspectSince !== "number") return now;
  if (suspectSince > now) return now; // future: reset
  if (!lastCheck || now - lastCheck > SUSPECT_GAP_MS) return now;
  if (suspectSince > lastCheck) return now; // inconsistent
  if (now - suspectSince > SUSPECT_MAX_MS) return now; // expired
  return suspectSince;
}
// v4.19 recovery confirmation (pure): count consecutive healthy
// samples, resetting across an unobserved gap; ready only at
// RECOVERY_SAMPLES, so one lucky healthy blip during a flap
// never sends server_ok.
function nextHealthyCount(prevCount, lastCheck, now, healthy) {
  if (!healthy) return 0;
  if (!lastCheck || now - lastCheck > SUSPECT_GAP_MS) return 1;
  return (prevCount || 0) + 1;
}
function recoveryReady(healthyCount) {
  return (healthyCount || 0) >= RECOVERY_SAMPLES;
}
const RUN_STALE_MS = 12 * 60 * 1000;
// Pure health decision: returns a down reason or null. Future
// timestamps (age < -60s) and present-but-unparseable values are
// corruption = down; they used to read as fresh forever. One
// signal absent while the other is fresh stays not-down
// (rollout / single proof of life, mirrors worker + app).
function healthDownReason(hbAge, runAge) {
  if (hbAge != null && !Number.isFinite(hbAge)) return "heartbeat invalid";
  if (runAge != null && !Number.isFinite(runAge)) return "last run invalid";
  if (hbAge != null && hbAge < -60000) return "heartbeat in future";
  if (runAge != null && runAge < -60000) return "last run in future";
  if (hbAge == null && runAge == null) return "no heartbeat, no last run";
  if (hbAge == null && runAge > RUN_STALE_MS)
    return "no heartbeat, last run age " + runAge;
  if (hbAge != null && hbAge > HB_STALE_MS)
    return "heartbeat age " + Math.round(hbAge / 1000) + "s";
  if (runAge != null && runAge > RUN_STALE_MS)
    return "weather check age " + Math.round(runAge / 1000) + "s";
  return null;
}
// App epoch is a small episode counter; clamp out corruption.
function cleanEpoch(v) {
  return Number.isSafeInteger(v) && v >= 0 && v <= 10000000 ? v : null;
}
// Keep these in sync with worker/src/index.js.
const CONTROL_TTL = "900s";
const CONTROL_RESEND_AFTER_MS = 3 * 60 * 1000;
const CONTROL_MAX_RESENDS = 3;
const CONTROL_REUSE_MS = 30 * 60 * 1000;
// Failed sends back off + cap (attempts = accepted
// only; without this a dead FCM path retried every 60s
// forever). Keep in sync with worker/src/index.js.
const CONTROL_MAX_FAILED = 12;
const CONTROL_MAX_AGE_MS = 2 * 3600 * 1000;
function controlFailBackoffMs(failedAttempts) {
  return Math.min(15 * 60000,
    60000 * Math.pow(2, Math.min(Math.max(0,
      (failedAttempts || 1) - 1), 4)));
}
function controlRetryDue(cur, now) {
  if (!cur || cur.ackedAt) return false;
  if ((cur.failedAttempts || 0) >= CONTROL_MAX_FAILED)
    return false;
  if (cur.ts && now - cur.ts > CONTROL_MAX_AGE_MS &&
      (cur.attempts || 0) > 0) return false;
  return !(cur.nextRetryAt && now < cur.nextRetryAt);
}

async function kvGet(env, k) {
  try {
    const r = await env.DB.prepare("SELECT v, exp FROM kv WHERE k=?").bind(k).first();
    if (!r || (r.exp && r.exp <= Date.now())) return null;
    return JSON.parse(r.v);
  } catch { return null; }
}
// Strict read for the down decision: a DB error must not look like
// a dead main server (false alarm). Throws on read failure.
async function kvGetStrict(env, k) {
  const r = await env.DB.prepare("SELECT v, exp FROM kv WHERE k=?").bind(k).first();
  if (!r || (r.exp && r.exp <= Date.now())) return null;
  // Corrupt JSON is not a DB outage: treat as {} so the
  // cycle runs and the next kvPut rewrites the record,
  // instead of skipping every cycle forever. DB errors
  // above still throw (false-alarm guard).
  try { return JSON.parse(r.v); } catch { return {}; }
}
function safeEq(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return d === 0;
}
// Returns true only when persisted; a swallowed failure used
// to report ok:true while the transition state was lost (the
// next cycle then re-notified or never recorded recovery).
async function kvPut(env, k, v) {
  try {
    await env.DB.prepare(
      "INSERT INTO kv(k,v,exp) VALUES(?,?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v, exp=excluded.exp")
      .bind(k, JSON.stringify(v), Date.now() + 30 * 24 * 3600 * 1000).run();
    return true;
  } catch { return false; }
}

// ---- control state (shared D1 "control-last") ----
// Read-modify-write with a conditional UPDATE on the old value, so
// watchdog, main worker and an incoming /ack cannot overwrite each
// other (e.g. an ack landing mid-resend is never lost, and only one
// worker wins a resend claim). mutator(cur) returns the next record,
// or null/undefined to leave state untouched. Returns
// {value, changed} where value is the record after the call.
async function updateControl(env, mutator) {
  for (let i = 0; i < 4; i++) {
    let row;
    try {
      row = await env.DB.prepare("SELECT v, exp FROM kv WHERE k=?")
        .bind("control-last").first();
    } catch { return { value: null, changed: false, error: true }; }
    let cur = null;
    if (row && !(row.exp && row.exp <= Date.now())) {
      // Corrupt control JSON must not throw every cycle forever:
      // treat as absent; the conditional UPDATE on row.v below
      // then replaces it atomically.
      try { cur = JSON.parse(row.v); } catch { cur = null; }
    }
    const next = mutator(cur ? { ...cur } : null);
    if (!next) return { value: cur, changed: false };
    const exp = Date.now() + 30 * 24 * 3600 * 1000;
    try {
      const r = row
        ? await env.DB.prepare(
            "UPDATE kv SET v=?, exp=? WHERE k=? AND v=?")
            .bind(JSON.stringify(next), exp, "control-last", row.v).run()
        : await env.DB.prepare(
            "INSERT INTO kv(k,v,exp) VALUES(?,?,?) ON CONFLICT(k) DO NOTHING")
            .bind("control-last", JSON.stringify(next), exp).run();
      if (r && r.meta && r.meta.changes === 1)
        return { value: next, changed: true };
      // Lost the race: re-read and let mutator decide again.
    } catch { return { value: cur, changed: false, error: true }; }
  }
  return { value: await kvGet(env, "control-last"),
    changed: false, conflict: true };
}
// Generic CAS read-modify-write on one kv key (same
// conditional-UPDATE pattern as updateControl), for the
// sync record dead-token clear below.
async function updateKv(env, key, mutator) {
  for (let i = 0; i < 4; i++) {
    let row;
    try {
      row = await env.DB.prepare("SELECT v, exp FROM kv WHERE k=?")
        .bind(key).first();
    } catch { return { value: null, changed: false, error: true }; }
    let cur = null;
    if (row && !(row.exp && row.exp <= Date.now())) {
      try { cur = JSON.parse(row.v); } catch { cur = null; }
    }
    const next = mutator(cur ? { ...cur } : null);
    if (!next) return { value: cur, changed: false };
    const exp = Date.now() + 30 * 24 * 3600 * 1000;
    try {
      const r = row
        ? await env.DB.prepare(
            "UPDATE kv SET v=?, exp=? WHERE k=? AND v=?")
            .bind(JSON.stringify(next), exp, key, row.v).run()
        : await env.DB.prepare(
            "INSERT INTO kv(k,v,exp) VALUES(?,?,?) ON CONFLICT(k) DO NOTHING")
            .bind(key, JSON.stringify(next), exp).run();
      if (r && r.meta && r.meta.changes === 1)
        return { value: next, changed: true };
    } catch { return { value: cur, changed: false, error: true }; }
  }
  return { value: await kvGet(env, key),
    changed: false, conflict: true };
}
// v4.93 dead FCM token: same parse/hash/selection rule as
// the main worker (keep in sync). CAS-clear sync token only
// if it still equals the dead one; hash marker stops the
// DEVICE_TOKEN fallback and stale /sync resurrecting it.
function tokenHashPure(token) {
  let h1 = 1469598103934665603n, h2 = 1099511628211n;
  const t = String(token || "");
  for (let i = 0; i < t.length; i++) {
    const c = BigInt(t.charCodeAt(i));
    h1 = ((h1 ^ c) * 1099511628211n) & 0xffffffffffffffffn;
    h2 = ((h2 ^ (c + 0x9e37n)) * 1469598103934665603n)
      & 0xffffffffffffffffn;
  }
  return h1.toString(16) + "-" + h2.toString(16) + "-" + t.length;
}
function fcmDeadTokenPure(status, bodyText) {
  if (status !== 404 && status !== 403 && status !== 400)
    return false;
  let d = null;
  try { d = JSON.parse(bodyText || ""); } catch { return false; }
  const err = d && d.error;
  if (!err) return false;
  const codes = [err.status];
  if (Array.isArray(err.details))
    for (const x of err.details) if (x) codes.push(x.errorCode);
  // SENDER_ID_MISMATCH is not dead (wrong sender/project
  // config); only UNREGISTERED clears a token.
  if (codes.includes("UNREGISTERED")) return true;
  const msg = String(err.message || "");
  return codes.includes("INVALID_ARGUMENT") &&
    /registration token/i.test(msg) &&
    /(not a valid|invalid|unregistered)/i.test(msg);
}
const TOKEN_DEAD_TTL_MS = 7 * 24 * 3600 * 1000;
function tokenDeadActive(sync, nowMs) {
  if (!sync || !sync.tokenDeadHash) return false;
  const at = Number(sync.tokenDeadAt) || 0;
  const now = nowMs || Date.now();
  // 7-day marker expiry (same as main worker): a config fix
  // or wrongly-dead token resumes; a changed DEVICE_TOKEN
  // (different hash) resumes at once, still-dead re-marks.
  // Missing/non-finite/future timestamp = corrupt marker:
  // expired, so one retry re-marks with a sane time instead
  // of parking delivery forever.
  if (!Number.isFinite(at) || at <= 0 || at > now) return false;
  return now - at < TOKEN_DEAD_TTL_MS;
}
function syncToken(env, sync) {
  if (sync && sync.token) return sync.token;
  const fb = env && env.DEVICE_TOKEN;
  if (!fb) return null;
  if (tokenDeadActive(sync) &&
      tokenHashPure(fb) === sync.tokenDeadHash) return null;
  return fb;
}
async function clearDeadSyncToken(env, deadToken) {
  if (!deadToken) return false;
  const hash = tokenHashPure(deadToken);
  const now = Date.now();
  const r = await updateKv(env, "sync", cur => {
    // v4.94: sync absent -> dead-token marker only, never a
    // fabricated Dhaka place overriding main worker location
    if (!cur) return {
      token: null, tokenDeadAt: now, tokenDeadHash: hash,
      tokenDeadOnly: true, at: now };
    // Token already null but dead token came from the
    // DEVICE_TOKEN fallback: write the marker or the
    // fallback resurrects it on every send.
    if (!cur.token) return { ...cur, token: null,
      tokenDeadAt: now, tokenDeadHash: hash };
    if (cur.token !== deadToken) return null; // rotated: keep
    return { ...cur, token: null,
      tokenDeadAt: now, tokenDeadHash: hash };
  });
  return !!r.changed;
}
function controlSummary(c) {
  if (!c) return null;
  return {
    controlId: c.controlId, type: c.type, ts: c.ts,
    acked: !!c.ackedAt, ackedAt: c.ackedAt || null,
    attempts: c.attempts || 0,
    failedAttempts: c.failedAttempts || 0,
    resends: Math.max(0, (c.attempts || 0) - 1),
    lastSentAt: c.lastSentAt || null,
    pendingAck: !c.ackedAt && (c.attempts || 0) > 0,
  };
}
function newControl(down, simulate) {
  const type = down ? "server_down" : "server_ok";
  return {
    controlId: (simulate ? "sim-" : down ? "down-" : "ok-") +
      crypto.randomUUID(),
    type, ts: Date.now(),
    title: down ? "Instaweather server problem" : "Instaweather server back",
    body: down
      ? "Weather server check stopped. Backup check started on your phone."
      : "Weather server is working again. Backup check off.",
    ackedAt: null, attempts: 0, failedAttempts: 0,
    nextRetryAt: 0, lastSentAt: null, lastAttemptAt: null,
  };
}
// Reuse the stored control for a pending transition retry (same
// episode, unacked, fresh) so retries keep one controlId; otherwise
// start a new control. Returns the record to send.
async function getOrCreateControl(env, down) {
  const type = down ? "server_down" : "server_ok";
  const now = Date.now();
  const ho = await kvGet(env, "handover").catch(() => null);
  const epoch = ho ? cleanEpoch(ho.epoch) : null;
  let reused = false, ackedExisting = false, capped = false;
  let intendedWrite = false;
  const { value, changed } = await updateControl(env, cur => {
    reused = false; ackedExisting = false; capped = false;
    intendedWrite = false;
    if (cur && cur.type === type && cur.ackedAt &&
        cur.ts && now - cur.ts <= 10 * 60 * 1000) {
      // The phone already acked this transition (e.g. our state
      // persist failed after the ack): that IS delivery. Never
      // mint and send a second control for the same episode.
      ackedExisting = true;
      return null;
    }
    if (cur && cur.type === type && !cur.ackedAt &&
        cur.ts && now - cur.ts <= CONTROL_REUSE_MS) {
      // Reuse only inside the reuse window: an old unacked
      // control (state loss / new episode) reused forever
      // was deduped by the phone as already-seen and
      // never buzzed. Creation cap below bounds minting.
      if ((cur.attempts || 0) > CONTROL_MAX_RESENDS ||
          !controlRetryDue(cur, now)) {
        capped = true;
        return null;
      }
      reused = true; intendedWrite = true;
      return { ...cur, lastAttemptAt: now };
    }
    // Creation cap per type/window (flap storm): history
    // rides in the record, max 4 creations/type/hour.
    const creates = (cur && Array.isArray(cur.creates)
      ? cur.creates : []).filter(c => c &&
        now - (c.ts || 0) < 3600 * 1000);
    if (creates.filter(c => c.type === type).length >= 4) {
      capped = true;
      return null;
    }
    intendedWrite = true;
    return { ...newControl(down, false), lastAttemptAt: now,
      creates: [...creates, { type, ts: now }],
      ...(epoch != null ? { epoch } : {}) };
  });
  if (ackedExisting)
    return { control: null, reused: true, ackedExisting: true };
  if (capped) return { control: null, reused: true, capped: true };
  // A control whose state was not persisted must not be sent:
  // its ack could never match and attempts would not count.
  if (intendedWrite && !changed)
    return { control: null, reused: false, persistFailed: true };
  if (!value || value.type !== type || value.ackedAt)
    return { control: null, reused: false };
  return { control: value, reused };
}
async function recordControlSent(env, controlId) {
  const now = Date.now();
  const r = await updateControl(env, cur =>
    cur && cur.controlId === controlId
      ? { ...cur, attempts: (cur.attempts || 0) + 1,
          failedAttempts: 0, nextRetryAt: 0,
          lastSentAt: now, lastAttemptAt: now }
      : null);
  return !!r.changed;
}
async function recordControlFailed(env, controlId) {
  const now = Date.now();
  const r = await updateControl(env, cur => {
    if (!cur || cur.controlId !== controlId || cur.ackedAt)
      return null;
    const failed = (cur.failedAttempts || 0) + 1;
    return { ...cur, failedAttempts: failed,
      lastAttemptAt: now,
      nextRetryAt: now + controlFailBackoffMs(failed) };
  });
  return !!r.changed;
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
// v4.93 OAuth cache: the watchdog used to mint a fresh
// access token (JWT sign + token fetch) on EVERY direct
// send, including every 60s retry. Cache it in the isolate
// like the main worker: single-flight mint, keyed by client
// email, expiry from expires_in, 401 clears only if the
// cache still holds the token that failed, then one retry.
let cachedToken = null, cachedExp = 0, cachedTokenFor = null;
let tokenPromise = null, tokenPromiseFor = null;
async function getAccessToken(env) {
  if (cachedToken && cachedTokenFor === env.FCM_CLIENT_EMAIL &&
      Date.now() < cachedExp - 60000) return cachedToken;
  if (tokenPromise && tokenPromiseFor === env.FCM_CLIENT_EMAIL)
    return tokenPromise;
  tokenPromiseFor = env.FCM_CLIENT_EMAIL;
  tokenPromise = mintAccessToken(env).finally(() => {
    if (tokenPromiseFor === env.FCM_CLIENT_EMAIL) {
      tokenPromise = null; tokenPromiseFor = null;
    }
  });
  return tokenPromise;
}
async function mintAccessToken(env) {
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
    signal: AbortSignal.timeout(10000),
  });
  const td = await tr.json().catch(() => null);
  if (!td || !td.access_token) throw new Error("oauth failed");
  cachedToken = td.access_token;
  cachedTokenFor = env.FCM_CLIENT_EMAIL;
  cachedExp = Date.now() +
    (Number.isFinite(td.expires_in) ? td.expires_in : 3600) * 1000;
  return cachedToken;
}
// Data-only control push: NO notification payload (top-level or
// android), the app renders title/body from data itself.
async function sendDirect(env, control) {
  if (!env.FCM_PROJECT_ID || !env.FCM_CLIENT_EMAIL || !env.FCM_PRIVATE_KEY)
    return { ok: false, error: "own FCM secrets not set" };
  const sync = await kvGet(env, "sync");
  const token = syncToken(env, sync);
  if (!token) return { ok: false, error: "no device token",
    deadToken: tokenDeadActive(sync) };
  let access;
  try { access = await getAccessToken(env); }
  catch { return { ok: false, error: "oauth failed" }; }
  const message = {
    token,
    data: { type: control.type, controlId: control.controlId,
      alertId: control.controlId, eventId: control.controlId,
      title: control.title, body: control.body,
      ts: String(control.ts),
      ...(control.epoch != null
        ? { epoch: String(control.epoch) } : {}) },
    android: { priority: control.type === "server_down" ? "HIGH" : "NORMAL",
      ttl: CONTROL_TTL, collapse_key: "control" },
  };
  const sendOne = async (retried) => {
    const res = await fetch(
      "https://fcm.googleapis.com/v1/projects/" + env.FCM_PROJECT_ID + "/messages:send",
      { method: "POST",
        headers: { Authorization: "Bearer " + access, "content-type": "application/json" },
        body: JSON.stringify({ message }), signal: AbortSignal.timeout(10000) });
    const text = await res.text().catch(() => "");
    if (res.status === 401 && !retried) {
      if (cachedToken === access) {
        cachedToken = null; cachedExp = 0; cachedTokenFor = null;
      }
      access = await getAccessToken(env).catch(() => access);
      return sendOne(true);
    }
    return { ok: res.ok, status: res.status,
      deadToken: !res.ok && fcmDeadTokenPure(res.status, text) };
  };
  const r = await sendOne(false);
  if (r.deadToken) await clearDeadSyncToken(env, token);
  return r;
}

// Send one control: direct first (works even if main worker is
// gone), then main fallback carrying the SAME controlId/ts/title/
// body so both paths are one control. Whoever FCM-accepts records
// the send (main records its own fallback send). Simulate never
// touches control state on either worker.
async function sendControl(env, control, reason, simulate) {
  let directDead = false;
  try {
    const r = await sendDirect(env, control);
    directDead = !!r.deadToken;
    if (r.ok) {
      if (simulate) return { alerted: true, via: "direct" };
      if (await recordControlSent(env, control.controlId))
        return { alerted: true, via: "direct" };
      // Sent but not recorded: fall through to the main-worker
      // fallback with the SAME controlId so the send is recorded
      // there (app dedupes by controlId) instead of reporting a
      // success the resend cap cannot see.
    }
  } catch {}
  try {
    const r = await env.MAIN.fetch(
      mainUrl(env) + (control.type === "server_down" ? "/alert-down" : "/alert-ok"), {
        method: "POST",
        headers: { "x-test-secret": env.TEST_SECRET || "",
          "content-type": "application/json" },
        body: JSON.stringify({ reason, controlId: control.controlId,
          ts: control.ts, title: control.title, body: control.body,
          ...(control.epoch != null ? { epoch: control.epoch } : {}),
          simulate: !!simulate }),
        signal: AbortSignal.timeout(10000),
      });
    // Verify the fallback actually accepted THIS control: an
    // HTTP 200 for a stale/different control, or a body that
    // does not name our controlId/type, is not delivery.
    const body = await r.json().catch(() => null);
    const verified = r.ok && body && body.ok === true &&
      body.controlId === control.controlId &&
      body.type === control.type && body.stale !== true &&
      body.capped !== true;
    // v4.93: direct token dead and main fallback could not
    // deliver either (its token selection is dead-blocked
    // too): report dead-token so callers park retries
    // instead of storming every minute. If main delivered
    // via a different live token, verified wins above.
    // Main records its own failed send (502); recording
    // here too would double-count one attempt.
    if (!verified && !simulate && r.status !== 502)
      await recordControlFailed(env, control.controlId)
        .catch(() => {});
    if (!verified && directDead)
      return { alerted: false, via: "dead-token",
        deadToken: true, fallbackStatus: r.status };
    return { alerted: !!verified, via: "main",
      ...(verified ? {} : { fallbackRejected: true,
        fallbackStatus: r.status }) };
  } catch {
    if (!simulate)
      await recordControlFailed(env, control.controlId)
        .catch(() => {});
    return directDead
      ? { alerted: false, via: "dead-token", deadToken: true }
      : { alerted: false, via: "none" };
  }
}

// Telegram issue alert (owner only). Token/chat id live in
// Cloudflare secrets, never in code. Missing secrets = skip,
// the phone control path is unaffected. Called once per new
// control episode, so no per-check spam.
function fmtDuration(ms) {
  const sec = Math.max(0, Math.round(ms / 1000));
  const h = Math.floor(sec / 3600), m = Math.floor(sec % 3600 / 60);
  return h ? h + "h " + m + "m" : m ? m + "m " + (sec % 60) + "s" : sec + "s";
}
async function telegramNotify(env, down, reason, downSince) {
  if (!env.TG_BOT_TOKEN || !env.TG_CHAT_ID) return false;
  const time = new Date().toLocaleString("en-GB",
    { timeZone: "Asia/Dhaka", hour12: false });
  const text = down
    ? "🔴 Instaweather server down\nCause: " + reason +
      "\nTime: " + time + " +06"
    : "🟢 Instaweather server back\nTime: " + time + " +06" +
      (downSince ? "\nDown for: " + fmtDuration(Date.now() - downSince) : "");
  const health = env.MAIN_URL ? mainUrl(env) + "/health" : null;
  const body = { chat_id: env.TG_CHAT_ID, text };
  if (health) body.reply_markup = { inline_keyboard: [[
    { text: "Open health page", url: health }]] };
  try {
    const r = await fetch("https://api.telegram.org/bot" +
      env.TG_BOT_TOKEN + "/sendMessage", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(5000) });
    return r.ok;
  } catch { return false; }
}

async function notify(env, down, reason, downSince) {
  const got = await getOrCreateControl(env, down);
  if (got.ackedExisting)
    return { alerted: true, via: "already-acked", controlId: null };
  if (got.capped)
    return { alerted: false, via: "capped", capped: true,
      controlId: null };
  const { control } = got;
  if (!control) return { alerted: false, via: "none", controlId: null };
  // A previous attempt was FCM-accepted <3 min ago but its result
  // was lost (e.g. fallback response timeout): do not burn a resend
  // now; the ack-resend path retries after ~3 min if unacked.
  if (!control.ackedAt && (control.attempts || 0) > 0 &&
      Date.now() - (control.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS)
    return { alerted: true, via: "already-sent", controlId: control.controlId };
  const r = await sendControl(env, control, reason, false);
  if (!got.reused) await telegramNotify(env, down, reason, downSince);
  return { ...r, controlId: control.controlId };
}

// No ack within ~3 min: resend the same controlId, max 3 resends,
// only while the live state still matches the control type. The
// claim (lastAttemptAt, conditional update) stops main + watchdog
// resending the same control at once; failed sends do not count
// toward the 3 (attempts counts FCM-accepted sends only) but are
// throttled to one try per minute by the claim time.
async function maybeResendControl(env, down, st) {
  const now = Date.now();
  let claimed = null;
  const { value, changed } = await updateControl(env, cur => {
    if (!cur || cur.ackedAt) return null;
    const matches = cur.type === "server_down"
      ? down && !!st.down
      : cur.type === "server_ok" && !down && !st.down;
    if (!matches) return null;
    if ((cur.attempts || 0) < 1 ||
        (cur.attempts || 0) > CONTROL_MAX_RESENDS) return null;
    if (!controlRetryDue(cur, now)) return null;
    if (now - (cur.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS) return null;
    if (now - (cur.lastAttemptAt || 0) < 60000) return null;
    claimed = { ...cur, lastAttemptAt: now };
    return claimed;
  });
  if (!changed || !claimed) return { resent: false, control: controlSummary(value) };
  const r = await sendControl(env, claimed, "ack-resend", false);
  if (r.deadToken) {
    // Park the resend claim ~10 min: dead token will not
    // revive by retrying every minute.
    await updateControl(env, cur =>
      cur && cur.controlId === claimed.controlId && !cur.ackedAt
        ? { ...cur, lastAttemptAt: Date.now() + 9 * 60000 }
        : null).catch(() => {});
  }
  const after = await kvGet(env, "control-last");
  return { resent: r.alerted, via: r.via, control: controlSummary(after) };
}

async function check(env, simulate) {
  const now = Date.now();
  let down = false, reason = "";
  if (simulate) { down = true; reason = "simulated"; }
  else {
    let hb, last;
    try {
      hb = await kvGetStrict(env, "heartbeat");
      last = await kvGetStrict(env, "lastrun");
    } catch { return { ok: false, error: "state read failed, cycle skipped" }; }
    // Present-but-invalid timestamps yield NaN ages, which
    // healthDownReason counts as down; absent yields null.
    const hbAge = hb && hb.at != null
      ? (typeof hb.at === "number" ? now - hb.at : NaN) : null;
    const runAge = last && last.at != null
      ? now - Date.parse(last.at) : null;
    const downReason = healthDownReason(hbAge, runAge);
    if (downReason && hbAge != null && Number.isFinite(hbAge) &&
        hbAge > HB_STALE_MS) {
      // Pre-alarm direct verify: one /health call; a fresh heartbeat
      // there means D1 read lag, not a dead server -> no false alarm.
      // A negative (future) age is never "fresh".
      let fresh = false;
      try {
        if (!env.MAIN_URL) throw new Error("MAIN_URL unset, skip verify");
        const r = await fetch(mainUrl(env) + "/health", {
          headers: { "x-test-secret": env.TEST_SECRET || "" },
          signal: AbortSignal.timeout(5000) });
        const h = await r.json();
        fresh = h && h.heartbeatAgeSec != null &&
          h.heartbeatAgeSec >= 0 && h.heartbeatAgeSec <= 90 &&
          h.down !== true;
      } catch {}
      if (!fresh) { down = true; reason = downReason; }
    } else if (downReason) { down = true; reason = downReason; }
  }
  if (simulate) {
    // Test only: ephemeral sim- control, never write real state, so
    // a real outage after a simulation still alerts, no spurious
    // recovery is sent, and its ack matches nothing stored.
    const control = newControl(true, true);
    const r = await sendControl(env, control, reason, true);
    await telegramNotify(env, true, "test (simulate-down)");
    return { ok: true, simulated: true, down: true, reason,
      alerted: r.alerted, via: r.via, controlId: control.controlId };
  }
  let st;
  try { st = (await kvGetStrict(env, "watchdog-state")) || {}; }
  catch { return { ok: false, error: "state read failed, cycle skipped" }; }
  let result = { alerted: false, via: null };
  // Pending-alert retry: down is only recorded once the alert was
  // actually delivered; a failed notify retries (60s throttle)
  // instead of being forgotten forever. Same for recovery.
  // v4.17: confirmation window. First stale check only records
  // suspectSince; notify after DOWN_CONFIRM_MS of continuous down.
  const suspectSince = down && !st.down
    ? validateSuspect(st.suspectSince, st.lastCheck, now) : null;
  const downConfirmed = down && (st.down || (suspectSince && now - suspectSince >= DOWN_CONFIRM_MS));
  const wantDown = downConfirmed && !st.down;
  const healthyCount = nextHealthyCount(
    st.healthyCount, st.lastCheck, now, !down);
  const wantUp = !down && st.down && recoveryReady(healthyCount);
  // Attempt backoff: consecutive failed notifies retry at
  // 60s, 120s, 240s, 480s, then 15-min cap, instead of
  // hammering FCM/main every 60s for a whole outage.
  const notifyBackoffMs = Math.min(15 * 60000,
    60000 * Math.pow(2, Math.min(st.notifyFails || 0, 4)));
  if ((wantDown || wantUp) &&
      now - (st.lastAlertAttempt || 0) >= notifyBackoffMs)
    result = await notify(env, down, down ? reason : "recovered", st.downSince || null);
  // Steady state: ack-resend only (never in a transition cycle, so
  // a fresh down/ok control always wins over resending the old one).
  let resend = null;
  if (!wantDown && !wantUp) {
    try { resend = await maybeResendControl(env, down, st); } catch {}
  }
  // A capped control is NOT delivered: counting it as such
  // recorded a down/up transition the phone never heard
  // about. The transition stays pending and retries under
  // the notify backoff until a send/ack actually lands.
  const transitionDelivered = !!result.alerted;
  const confirmedDown = transitionDelivered ? down : !!st.down;
  const next = { lastCheck: now, down: confirmedDown,
    downSince: confirmedDown ? (st.downSince || suspectSince || now) : null, suspectSince: confirmedDown ? null : suspectSince,
    healthyCount: confirmedDown && down ? 0 : healthyCount,
    pendingDown: down && !confirmedDown,
    // Recovery is pending from the first healthy sample until
    // the server_ok notice is confirmed sent/acked, including
    // while the 60s notify throttle or a failed send retries.
    pendingUp: !down && confirmedDown, reason,
    // v4.93 dead token: park the next notify attempt ~10
    // min (future lastAlertAttempt) instead of every 60s.
    lastAlertAttempt: (wantDown || wantUp) && result.via
      ? (result.deadToken ? now + 9 * 60000 : now)
      : (st.lastAlertAttempt || null),
    notifyFails: result.via
      ? (transitionDelivered ? 0
        : result.deadToken ? (st.notifyFails || 0)
        : (st.notifyFails || 0) + 1)
      : (wantDown || wantUp ? (st.notifyFails || 0) : 0),
    lastAlert: result.alerted && down ? now : (st.lastAlert || null),
    via: result.via || st.via || null,
    directPushConfigured: !!(env.FCM_PROJECT_ID && env.FCM_CLIENT_EMAIL && env.FCM_PRIVATE_KEY) };
  const persisted = await kvPut(env, "watchdog-state", next);
  return { ok: persisted, ...(persisted ? {} :
      { error: "watchdog state persist failed" }),
    ...next, alerted: result.alerted,
    capped: !!result.capped,
    controlId: result.controlId || null,
    resent: !!(resend && resend.resent),
    control: resend ? resend.control
      : controlSummary(await kvGet(env, "control-last")) };
}

// POST /ack: app confirms a control push. Auth x-app-secret must
// equal APP_SECRET (v4.14; device token is never auth).
// Unknown/simulated/stale controlId is ignored with 200
// so the app does not retry and real state is never faked.
async function ack(req, env) {
  if (req.method !== "POST")
    return Response.json({ ok: false, error: "POST only" }, { status: 405 });
  // v4.94 auth before body (match main worker)
  const hdr0 = req.headers.get("x-app-secret") || "";
  if (!(env.APP_SECRET && safeEq(hdr0, env.APP_SECRET)))
    return Response.json({ ok: false, error: "forbidden" }, { status: 403 });
  let body;
  try {
    const text = await req.text();
    if (text.length > 2048)
      return Response.json({ ok: false, error: "too large" }, { status: 413 });
    body = JSON.parse(text);
    if (!body || typeof body !== "object" || Array.isArray(body))
      return Response.json({ ok: false, error: "bad json" }, { status: 400 });
  } catch { return Response.json({ ok: false, error: "bad json" }, { status: 400 }); }
  const header = req.headers.get("x-app-secret") || "";
  const authed = !!(env.APP_SECRET && safeEq(header, env.APP_SECRET));
  if (!authed)
    return Response.json({ ok: false, error: "forbidden" }, { status: 403 });
  const controlId = typeof body.controlId === "string" ? body.controlId : "";
  const type = body.type;
  if (!controlId || controlId.length > 128 ||
      (type !== "server_down" && type !== "server_ok"))
    return Response.json({ ok: false, error: "bad control" }, { status: 400 });
  let acked = false, ackWriteNeeded = false;
  const { value, changed, error, conflict } =
    await updateControl(env, cur => {
    acked = false; ackWriteNeeded = false;
    if (!cur || cur.controlId !== controlId || cur.type !== type) return null;
    acked = true;
    if (cur.ackedAt) return null;
    ackWriteNeeded = true;
    return { ...cur, ackedAt: Date.now() };
  });
  // v4.95 ack error return 503 (match main worker): a DB
  // error/conflict is not an unknown control.
  if (error || conflict)
    return Response.json({ ok: false, acked: false,
      error: "ack persist failed, retry" }, { status: 503 });
  if (!acked)
    return Response.json({ ok: true, acked: false, ignored: true });
  if (ackWriteNeeded && !changed)
    return Response.json({ ok: false, acked: false,
      error: "ack persist failed, retry" }, { status: 503 });
  return Response.json({ ok: true, acked: true, controlId, type,
    ackedAt: value ? value.ackedAt : null });
}

// Telegram commands (owner only): /status, /help via webhook.
// Secret header must match, chat id allowlist, others ignored.
async function tgSend(env, text) {
  await fetch("https://api.telegram.org/bot" + env.TG_BOT_TOKEN +
    "/sendMessage", { method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ chat_id: env.TG_CHAT_ID, text }),
    signal: AbortSignal.timeout(5000) }).catch(() => {});
}
async function tgStatusText(env) {
  const st = await kvGet(env, "watchdog-state");
  const hb = await kvGet(env, "heartbeat");
  const time = new Date().toLocaleString("en-GB",
    { timeZone: "Asia/Dhaka", hour12: false });
  // Quota read-only from shared D1 ledger (same keys as main).
  let quota = "unknown";
  try {
    const iso = new Date().toISOString();
    const caps = { rainbow: [5000, iso.slice(0, 7)],
      weatherapi: [45000, iso.slice(0, 7)],
      openweather: [45000, iso.slice(0, 7)],
      xweather: [900, iso.slice(0, 7)],
      google: [45, iso.slice(0, 10)],
      openmeteo: [10000, iso.slice(0, 10)] };
    const parts = [];
    for (const [name, [cap, period]] of Object.entries(caps)) {
      const row = await kvGet(env, "ledger/" + name + "/" + period);
      parts.push(name + " " + (row && row.n ? row.n : 0) + "/" + cap);
    }
    quota = parts.join(", ");
  } catch {}
  return "Instaweather status\nTime: " + time + " +06" +
    "\nServer: " + (st && st.down ? "DOWN" : "up") +
    "\nHeartbeat age: " + (hb && hb.at
      ? Math.round((Date.now() - hb.at) / 1000) + "s" : "unknown") +
    "\nLast alert: " + (st && st.lastAlert
      ? new Date(st.lastAlert).toLocaleString("en-GB",
        { timeZone: "Asia/Dhaka", hour12: false }) + " +06" : "none") +
    "\nQuota: " + quota;
}
async function tgWebhook(req, env) {
  const secret = env.TG_WEBHOOK_SECRET || env.TEST_SECRET || "";
  if (!secret || !safeEq(
      req.headers.get("x-telegram-bot-api-secret-token") || "", secret))
    return new Response("forbidden", { status: 403 });
  let body; try { body = await req.json(); } catch { return new Response("ok"); }
  const msg = body && body.message;
  if (!msg || String(msg.chat && msg.chat.id) !== String(env.TG_CHAT_ID))
    return new Response("ok");
  const cmd = String(msg.text || "").trim().split("@")[0];
  if (cmd === "/status") await tgSend(env, await tgStatusText(env));
  else if (cmd === "/help" || cmd === "/start")
    await tgSend(env, "Instaweather Alert bot\n/status - server status\n/help - this help");
  return new Response("ok");
}
async function tgSetup(req, env) {
  const given = req.headers.get("x-test-secret") || "";
  if (!((env.TEST_SECRET && safeEq(given, env.TEST_SECRET)) ||
        (env.TG_WEBHOOK_SECRET && safeEq(given, env.TG_WEBHOOK_SECRET))))
    return Response.json({ ok: false }, { status: 403 });
  const base = "https://api.telegram.org/bot" + env.TG_BOT_TOKEN;
  const hookUrl = new URL(req.url).origin + "/tg-webhook";
  const r1 = await fetch(base + "/setWebhook", { method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ url: hookUrl,
      secret_token: env.TG_WEBHOOK_SECRET || env.TEST_SECRET,
      allowed_updates: ["message"] }) });
  const r2 = await fetch(base + "/setMyCommands", { method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ commands: [
      { command: "status", description: "Server status" },
      { command: "help", description: "Help" }] }) });
  return Response.json({ ok: r1.ok && r2.ok,
    webhook: r1.ok, menu: r2.ok });
}

export default {
  async scheduled(e, env, ctx) {
    ctx.waitUntil((async () => {
      if (env.WATCHDOG) { // DO alarm 10s chain does the checks
        // (single instance = no cron/DO double-notify race);
        // cron only re-arms it if the chain died.
        const stub = env.WATCHDOG.get(env.WATCHDOG.idFromName("main"));
        await stub.fetch("https://watchdog/start").catch(() => {});
      } else {
        await check(env, false);
      }
    })());
  },
  async fetch(req, env) {
    const u = new URL(req.url);
    if (u.pathname === "/status") {
      if (req.method !== "GET")
        return Response.json({ ok: false, error: "GET only" },
          { status: 405 });
      const st = await kvGet(env, "watchdog-state");
      // Public shape minimal; detail behind x-test-secret or
      // x-app-secret = APP_SECRET (same auth as /ack).
      const header = req.headers.get("x-app-secret") || "";
      const authed = (env.TEST_SECRET &&
          safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET)) ||
        !!(env.APP_SECRET && safeEq(header, env.APP_SECRET));
      if (!authed)
        return Response.json({ ok: st ? !st.down : false,
          down: st ? !!st.down : null });
      // Auth-only diagnostics (v3.87): state/epoch/last handover
      // and synced place names only — never coordinates/token.
      const ho = await kvGet(env, "handover");
      const sy = await kvGet(env, "sync");
      return Response.json({ ok: st ? !st.down : false,
        ...(st || {}),
        state: (ho && ho.state) || "NORMAL",
        epoch: ho && ho.epoch != null ? ho.epoch : null,
        lastHandoverAt: (ho && ho.lastHandoverAt) || null,
        places: sy && Array.isArray(sy.places)
          ? sy.places.map(p => ({ id: p.id, name: p.name })) : [],
        locationOff: !!(sy && sy.locationOff),
        control: controlSummary(await kvGet(env, "control-last")),
        directPushConfigured: !!(env.FCM_PROJECT_ID && env.FCM_CLIENT_EMAIL && env.FCM_PRIVATE_KEY) });
    }
    if (u.pathname === "/ack") return ack(req, env);
    if (u.pathname === "/tg-webhook") return tgWebhook(req, env);
    if (u.pathname === "/tg-setup") return tgSetup(req, env);
    if (u.pathname === "/simulate-down") {
      if (req.method !== "POST")
        return Response.json({ ok: false, error: "POST only" },
          { status: 405 });
      if (!env.TEST_SECRET || !safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET))
        return Response.json({ ok: false, error: "forbidden" }, { status: 403 });
      return Response.json(await check(env, true));
    }
    return new Response("Instaweather watchdog");
  },
};

// Watchdog Durable Object: alarm every 10s runs the same check, so
// suspect detection = 90s limit + at most ~10s (+1-2s direct
// verify); user notify adds the 2-min DOWN_CONFIRM_MS window,
// recovery notice adds 2 healthy samples (~10-20s).
export class WatchdogDO {
  constructor(state, env) { this.state = state; this.env = env; }
  async fetch() {
    // Cron re-arm: do not pull the alarm forward while a check
    // is running (its alarm time is already past then, and a
    // second alarm would run check() concurrently with the
    // first — watchdog-state is a plain read-modify-write, so
    // overlapping checks could double-notify or lose the
    // transition). The running check re-arms the chain itself.
    if (!this.checking) {
      const cur = await this.state.storage.getAlarm();
      if (!cur || cur < Date.now()) await this.state.storage.setAlarm(Date.now() + 1000);
    }
    return new Response("ok");
  }
  async alarm() {
    if (this.checking) {
      try { await this.state.storage.setAlarm(Date.now() + 10000); }
      catch {}
      return;
    }
    this.checking = true;
    // Re-arm first so a slow check (notify timeouts) cannot
    // kill the 10s chain; the guard above keeps checks serial.
    try { await this.state.storage.setAlarm(Date.now() + 10000); }
    catch {} // cron (1 min) re-arms if this ever fails
    try { await check(this.env, false); } catch {}
    finally { this.checking = false; }
  }
}

// Pure helpers exported for node regression checks (no effect
// on the Worker runtime).
export { validateSuspect, nextHealthyCount, recoveryReady,
  healthDownReason, cleanEpoch, fcmDeadTokenPure,
  tokenHashPure, syncToken, tokenDeadActive,
  controlRetryDue, controlFailBackoffMs };
