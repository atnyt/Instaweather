// Instaweather server-push Worker — Cloudflare free tier, cron */1 * * * *
// (heartbeat/control every minute, full weather check every 5 min,
// repush/BMD deferred to non-weather minutes — see scheduled()).
// Mirrors the app alert rules/text/thresholds in WeatherEngine.java as
// closely as a server can (no radar, no moon notice — those stay on
// the phone). NO secrets in code; everything comes from Worker env:
//
//   Required: FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY (PEM,
//             \n escaped ok), DEVICE_TOKEN (app FCM token), TEST_SECRET,
//             APP_SECRET (app auth for /sync, /ack, /handover,
//             /calendar-sync, /pending-*; same value in the app Safe
//             field and in the watchdog worker — without it every
//             app-auth endpoint returns 403)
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
//   GET  /health     public: {ok, down, heartbeatAgeSec,
//                    lastRunAgeSec} only. Detail (sources, BMD,
//                    delivery, quota) needs x-test-secret or
//                    x-app-secret = APP_SECRET.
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
//   POST /ack        header x-app-secret must equal APP_SECRET, JSON
//                    {controlId, type, ts} -> marks control acked.
//                    Unknown/simulated controlId: 200 ignored.
//   POST /sync       header x-app-secret must equal APP_SECRET.
//                    Body JSON: {lat, lon, name, token,
//                    route:{lat,lon,name} | null, departure}
//                    departure = epoch ms or ISO string. The FCM
//                    token in the body is only the delivery address.
//                    v3.87 adds (all optional, v3.86 body unchanged):
//                    places:[{id,name,lat,lon}] (dual saved places,
//                    max 2; aliases dualPlaces/savedPlaces),
//                    locationOff:bool, epoch, state. A field that is
//                    ABSENT preserves the stored value (an old app
//                    sync never wipes dual places/route/name);
//                    places:[] or route:null clears explicitly.
//                    Primary place keeps the full pipeline/cadence;
//                    each other dual place gets a light Open-Meteo
//                    -only check on the same 5-min cadence (no
//                    Rainbow/Xweather/other quota source, so the
//                    server caps 5000/900 are untouched), and its
//                    alert body/data name that place.
//   POST /handover   device auth. Outage journal on recovery:
//                    {epoch, state?, outageStartedAt, outageEndedAt,
//                    alerts:[{eventId, alertId?, key, keys, sev,
//                    place, placeId, lat?, lon?, firedAt}],
//                    quota:{rainbow:{used}, xweather:{used}}}
//                    (alias path /handover-journal). Fired keys are
//                    written into the server dedupe windows and any
//                    matching unacked pending is acked, so the
//                    server never re-fires the same sev3. Stale
//                    epoch (< stored) is ignored; equal epoch is an
//                    idempotent retry. Reply is the ack the app
//                    waits for before NORMAL: {ok, ack:true,
//                    accepted, stale, epoch, state:"NORMAL", ...}.
//
// v3.87 eventId: deterministic identity of one alert bundle =
// hash(place scope + sorted dedupe keys + sev + episode bucket),
// reused from a persisted event record while its dedupe window
// lives (failed-push retry / duplicate cron = same eventId).
// Every alert push + pending row carries eventId, key (first),
// keys + dedupeKeys (ALL bundle keys, comma-joined in FCM data,
// dedupeKeys also an array in pending JSON), place, placeId, so
// the app dedupes the whole bundle, not only the first key.
//
// FCM priority: HIGH only sev2/sev3 alerts + server_down; NORMAL
// for loc/pending_wake/sev1/server_ok/test. collapse_key on loc
// ("loc") and control pushes ("control"). Unacked pending alerts
// repush: sev3 at +1/+3/+10 min, sev2 at +2/+5 min (test keys
// excluded). Main source (Open-Meteo) failing 2 checks in a row =
// one sev2 source_down alert + healthchecks /fail ping; recovery
// sends a sev1 source_ok notice. Open-Meteo calls are counted in
// the quota ledger (10,000/day): blend lightens to 3 models at
// >=90% and skips at >=100%; the main call is never stopped.
//
// BMD CAP: official feed cap.bmd.gov.bd/api/cap/rss.xml polled
// 15-min (ETag conditional GET, backoff on failure, persisted GUID
// queue — seen only after validate+enqueue, sender/expiry/area
// validated). Any BMD failure is silent: the normal weather
// system is the fallback. Optional BMD_EXTRA_LAT/LON env adds a
// second relevance point.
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

// Generic fallback only (Dhaka centre). The real saved place comes
// from app /sync, or LAT/LON/PLACE_NAME env vars — never hard-code a
// personal coordinate/name in the repo.
const DEFAULT_LAT = 23.8103;
const DEFAULT_LON = 90.4125;
const DEFAULT_NAME = "Dhaka, Bangladesh";
const VGHS_LAT = 23.8433, VGHS_LON = 90.3978;
const MODELS = ["ecmwf_ifs", "gfs_seamless", "icon_seamless", "jma_seamless",
  "ukmo_seamless", "meteofrance_seamless", "gem_seamless",
  "cma_grapes_global", "ecmwf_aifs025"];
// Quota ledger caps = SERVER share only, so app+server together stay
// inside each free limit (balance, neither side starves):
//  rainbow    free 10,000/mo shared: server cap 5,000 (10-min tier
//             ~4,320/mo) + app cap 4,500 = 9,500 < 10,000 total.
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
const QUOTA_SLOW = 0.7; // >=70%: non-essential tiers slow x2
const QUOTA_RESERVE = 0.8; // last 20%: essential emergency only
// v4.19 emergency pace ceiling (pure, node-tested): emergency
// calls may use the reserve, but total monthly use may not run
// more than 15% of cap ahead of the elapsed-month pace, so a
// long thunder spell early in the month cannot exhaust the
// month. Sev3 stays allowed while inside this pace; beyond it
// tiered() serves stale / the main model still alerts.
function emergencyPaceOk(used, cap, elapsedFrac) {
  if (!cap || cap <= 0) return true;
  const frac = Math.max(0, Math.min(1, elapsedFrac || 0));
  // Day-1 spend guard: the old flat +15% let 15% of a monthly
  // cap burn on day 1. Allowance grows with pace: ~3% at
  // period start, ~63% mid-period, 100% only at period end.
  return used < Math.floor(cap *
    Math.min(1, frac * 1.2 + 0.03));
}
// v4.19 blend staleness for thunder (pure): age unknown or
// >10 min counts stale; a just-fetched blend (age 0) is fresh.
function blendStaleForThunder(ageMin) {
  return ageMin == null || ageMin > 10;
}
// v4.19 calibration evaluation window (pure): score a sample
// only 50-90 min after it was taken; older truth is expired.
// Temperature accuracy gate (pure, 2027-01-02): a blend-median
// jump >=3C in one check is NOT proof of a real sudden change
// (1 Jan: median 22->19 while app/station stayed 21). The jump
// is rejected and the last accepted value stays canonical
// unless fresh VGHS METAR confirms the same direction by >=2C
// (integer station temp; -1/+1 is uncertain = hold, flat or
// opposite = veto). METAR stale/unavailable: strict WeatherAPI
// backup only. No clamp/interpolation/artificial smoothing.
function tempGatePure(o) {
  const cand = o.candidate, acc = o.accepted, now = o.now;
  const hold = (reason, by) => ({ action: "hold", alert: false,
    canonical: acc, reason, verifiedBy: by || "" });
  if (!Number.isFinite(cand)) return hold("invalid-candidate");
  if (!Number.isFinite(acc) || !o.acceptedAt ||
      now - o.acceptedAt > 60 * 60 * 1000 ||
      (o.members !== undefined && o.members !== o.prevMembers))
    return { action: "reset", alert: false, canonical: cand,
      reason: "baseline-reset", verifiedBy: "" };
  const d = cand - acc;
  if (Math.abs(d) < 3.0)
    return { action: "accept", alert: false, canonical: cand,
      reason: "normal", verifiedBy: "" };
  const dir = d > 0 ? 1 : -1;
  const m = o.metar;
  if (m && Number.isFinite(m.temp) && m.obsMs &&
      now - m.obsMs <= 90 * 60 * 1000 && now - m.obsMs >= -5 * 60 * 1000 &&
      Number.isFinite(m.prevTemp) && m.prevObsMs &&
      m.obsMs - m.prevObsMs >= 15 * 60 * 1000 &&
      m.obsMs - m.prevObsMs <= 105 * 60 * 1000) {
    const md = (m.temp - m.prevTemp) * dir;
    if (md >= 2) return { action: "accept", alert: true,
      canonical: cand, reason: "metar-confirm",
      verifiedBy: "metar" };
    if (md >= 1) return hold("metar-uncertain", "metar");
    return hold("metar-veto", "metar");
  }
  const w = o.weatherapi;
  if (w && Number.isFinite(w.temp) && Number.isFinite(w.prevTemp) &&
      w.at && now - w.at <= 30 * 60 * 1000 &&
      now - w.at >= -5 * 60 * 1000 &&
      w.prevAt && now - w.prevAt >= 45 * 60 * 1000 &&
      now - w.prevAt <= 90 * 60 * 1000 && w.at > w.prevAt &&
      (w.temp - w.prevTemp) * dir >= 2.5 &&
      Math.abs(w.temp - cand) <= 2)
    return { action: "accept", alert: true, canonical: cand,
      reason: "weatherapi-confirm",
      verifiedBy: "weatherapi_fallback" };
  return hold("unverified-jump");
}
// Hold neighbours (pure): while a jump is held/vetoed the
// candidate feels must not cross heat thresholds and the
// forecast swing must not be measured from the held temp
// against a candidate forecast. Held feels = prev feels.
function tempGateHeldFeels(action, feels, prevFeels) {
  return action === "hold" && Number.isFinite(prevFeels)
    ? prevFeels : feels;
}
function tempGateSwingOk(action) { return action !== "hold"; }
// Secondary baseline keep (pure): a light place check must
// never clobber gate state a primary check wrote at the
// same locKey (waHist/METAR pair). Identity: preserved on
// hold/accept; a reset adopts "main" (this check's source)
// so the next secondary check can gate normally instead
// of resetting forever.
function secondaryBaselineKeep(prevRaw, action) {
  const p = prevRaw || {};
  return {
    blendMembers: action === "reset" ? "main"
      : (p.blendMembers || "main"),
    waHist: p.waHist, waTemp: p.waTemp, waTempAt: p.waTempAt,
    // Legacy primary baseline (code 45, no fog fields):
    // seed the episode + guard from its write time, or a
    // secondary rewrite would erase both and the return to
    // primary could re-alert the same fog episode. Seed
    // ONLY when fogState is absent (legacy) or already
    // confirmed (3): a likely (2) episode has never
    // alerted, and seeding its guard here would suppress
    // its first confirmed alert forever.
    fogState: p.fogState != null ? p.fogState
      : (p.code === 45 || p.code === 48) ? 3 : undefined,
    fogAlertAt: p.fogAlertAt != null ? p.fogAlertAt
      : (p.code === 45 || p.code === 48) &&
        (p.fogState == null || p.fogState === 3)
        ? p.at : undefined,
    // Fog recency must survive a secondary rewrite: the
    // light check refreshes baseline at=now without
    // evaluating fog, which defeated the long-gap store-2
    // path on return to primary.
    fogBaselineAt: p.fogBaselineAt > 0
      ? p.fogBaselineAt
      : (p.fogState != null || p.code === 45 || p.code === 48)
        ? p.at : undefined,
    metarTemp: p.metarTemp, metarObsMs: p.metarObsMs };
}
// WeatherAPI baseline history (pure): entries {temp, at} kept
// ~2h; the confirm baseline must be 45-90 min old, never a
// stale value of unknown age. Refreshed regularly through the
// tiered/quota path so a baseline exists before any trigger.
function waHistAdd(hist, temp, at, now) {
  const out = (Array.isArray(hist) ? hist : []).filter(e =>
    e && Number.isFinite(e.temp) && e.at &&
    now - e.at <= 120 * 60 * 1000 && e.at <= now + 5 * 60 * 1000);
  if (Number.isFinite(temp) && at &&
      (!out.length || at > out[out.length - 1].at + 5 * 60 * 1000))
    out.push({ temp, at });
  return out.slice(-16);
}
function waBaselinePick(hist, now) {
  let best = null;
  for (const e of (Array.isArray(hist) ? hist : [])) {
    if (!e || !Number.isFinite(e.temp) || !e.at) continue;
    const age = now - e.at;
    if (age >= 45 * 60 * 1000 && age <= 90 * 60 * 1000 &&
        (!best || e.at > best.at)) best = e;
  }
  return best;
}
// METAR pair rows (pure): VGHS only, never a nearer/newer
// other station; latest + previous 15-105 min earlier.
function metarPairPick(rows, lat, lon) {
  const vg = (Array.isArray(rows) ? rows : []).filter(o =>
    o && o.icaoId === "VGHS" && validLatLon(o.lat, o.lon) &&
    Number.isFinite(o.temp) && o.obsTime &&
    distKm(lat, lon, o.lat, o.lon) <= 90);
  if (!vg.length) return null;
  // Equal-obsTime duplicates: conflicting temps are
  // unknown (null), never JSON-order first-wins -- the
  // gate must not confirm/veto on row order. App parity.
  const byObs = new Map();
  for (const o of vg) {
    const cur = byObs.get(o.obsTime);
    if (!cur) byObs.set(o.obsTime, { temp: o.temp,
      conflict: false });
    else if (cur.temp !== o.temp) cur.conflict = true;
  }
  const times = [...byObs.keys()].sort((a, b) => b - a);
  const latestT = times[0], latest = byObs.get(latestT);
  const prevT = times.find(t =>
    latestT - t >= 15 * 60 && latestT - t <= 105 * 60);
  const prev = prevT != null ? byObs.get(prevT) : null;
  return { tempC: latest.conflict ? null : latest.temp,
    obsMs: latestT * 1000,
    prevTemp: prev && !prev.conflict ? prev.temp : undefined,
    // Conflicted prev is unknown as a PAIR: returning its
    // time alone let the caller pair it with a stored
    // temp from another observation (mixing).
    prevObsMs: prev && !prev.conflict ? prevT * 1000 : undefined };
}
// METAR usable for gate (pure): fresh latest AND a prev
// 15-105 min earlier (pair or stored baseline). A lone or
// future report must not block the WeatherAPI fallback.
function metarGateUsable(gm, prevRaw, now) {
  if (!gm || gm.tempC == null || !gm.obsMs) return false;
  const age = now - gm.obsMs;
  if (age > 90 * 60 * 1000 || age < -5 * 60 * 1000) return false;
  // Temp+time must come from the SAME observation:
  // gm pair together, else stored pair together.
  const prevTemp = gm.prevTemp != null ? gm.prevTemp
    : (prevRaw ? prevRaw.metarTemp : undefined);
  const prevObsMs = gm.prevTemp != null ? gm.prevObsMs
    : (prevRaw ? prevRaw.metarObsMs : 0);
  if (!Number.isFinite(prevTemp) || !prevObsMs) return false;
  const gap = gm.obsMs - prevObsMs;
  return gap >= 15 * 60 * 1000 && gap <= 105 * 60 * 1000;
}
function dhakaClock(ms) {
  const d = new Date(ms + 6 * 3600000);
  let h = d.getUTCHours(); const ap = h >= 12 ? "PM" : "AM";
  h = h % 12 || 12;
  return h + ":" + String(d.getUTCMinutes()).padStart(2, "0") + " " + ap;
}
function calibrationAgeOk(ageMs) {
  return ageMs >= 50 * 60 * 1000 && ageMs <= 90 * 60 * 1000;
}
// Control push (server_down/server_ok) — keep in sync with
// watchdog/src/index.js.
const CONTROL_TTL_SEC = 900;
const CONTROL_RESEND_AFTER_MS = 3 * 60 * 1000;
const CONTROL_MAX_RESENDS = 3;
// Failed (not FCM-accepted) control sends back off
// exponentially and stop after this many: attempts counts
// accepted sends only, so without a failure budget a dead
// FCM path was retried every ~60s indefinitely.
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

// ---------------- v3.87 event identity + places ----------------
// cyrb53: small deterministic string hash (no async crypto, same
// result in every isolate/colo and on retry).
function hashStr(s) {
  let h1 = 0xdeadbeef, h2 = 0x41c6ce57;
  for (let i = 0; i < s.length; i++) {
    const ch = s.charCodeAt(i);
    h1 = Math.imul(h1 ^ ch, 2654435761);
    h2 = Math.imul(h2 ^ ch, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^
    Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^
    Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  return (h2 >>> 0).toString(16).padStart(8, "0") +
    (h1 >>> 0).toString(16).padStart(8, "0");
}
// Dedupe window per key (seconds); mirrors the app windows used
// for the alert/<locKey>/<key> records.
// Self-imposed daily caps follow the user's Dhaka day, not
// UTC (provider quota ledgers stay UTC — see quotaPeriod).
function dhakaDayKey(nowMs) {
  return new Date((nowMs || Date.now()) + 6 * 3600000)
    .toISOString().slice(0, 10);
}
function dedupeWindowSec(key) {
  return (key === "rain_start" || key === "temp_swing") ? 6 * 3600
    : key === "lightning" ? 20 * 60 : 2 * 3600;
}
function bundleWindowSec(keys) {
  return Math.max(...keys.map(dedupeWindowSec), 2 * 3600);
}
function cleanKeys(raw) {
  const arr = Array.isArray(raw) ? raw
    : typeof raw === "string" ? raw.split(",") : [];
  const out = [];
  for (const k of arr) {
    const key = String(k || "").trim().toLowerCase()
      .replace(/[^a-z0-9_]/g, "").slice(0, 40);
    if (key && !out.includes(key)) out.push(key);
    if (out.length >= 12) break;
  }
  return out;
}
function locKeyOf(lat, lon) {
  return Number(lat).toFixed(3) + "," + Number(lon).toFixed(3);
}
function slugId(s, fallback) {
  const id = String(s || "").trim().toLowerCase()
    .replace(/[^a-z0-9_-]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 40);
  return id || fallback || "";
}
// Deterministic eventId for one bundle at one place. The episode
// bucket is the bundle dedupe window, so the same event re-derived
// inside the window is the same id; a later episode, a different
// place, different keys or a severity escalation is a new id.
function makeEventId(scope, keys, sev, now) {
  const sorted = [...keys].sort();
  const windowMs = bundleWindowSec(sorted) * 1000;
  const bucket = Math.floor(now / windowMs);
  return "ev-" + hashStr(scope + "|" + sorted.join(",") + "|" +
    sev + "|" + bucket);
}
// Same identity across a bucket boundary / failed push: while the
// persisted event record lives, reuse its eventId verbatim.
async function resolveEventId(scope, keys, sev, now) {
  const sorted = [...keys].sort();
  const recKey = "event/" + hashStr(scope + "|" + sorted.join(",") +
    "|" + sev);
  const prev = await cacheGet(recKey).catch(() => null);
  if (prev && prev.eventId && prev.until > now) {
    // Reuse ONLY while unacked: the persisted record outlives the
    // pending row (ttl below), so reusing an acked/shown eventId
    // for a genuinely new bundle would make the app dedupe (and
    // silently drop) the new alert. Ack proof: the ack ledger
    // (app ack by eventId) or an acked pending row of that event
    // (handover ack). A failed check keeps the reuse (duplicate
    // suppression is the safer error than a double buzz).
    let acked = false;
    try {
      const led = await cacheGet("ackledger/" + prev.eventId);
      // v4.94: only shown/stopped counts as acked; a mere
      // "received" must not mint a fresh eventId (double buzz)
      // "sound" also acks (pending row is dropped on it):
      // reusing that eventId would make the app dedupe a
      // genuinely new bundle it already heard once.
      acked = !!(led && (led.stage === "shown" ||
        led.stage === "stopped" || led.stage === "sound" ||
        !led.stage));
      if (!acked && await pendingInit().catch(() => false)) {
        bumpSubreq();
        const row = await ENV.DB.prepare(
          "SELECT alertId FROM pending_alerts" +
          " WHERE eventId = ? AND ackedAt IS NOT NULL LIMIT 1")
          .bind(prev.eventId).first();
        acked = !!row;
      }
    } catch { acked = false; }
    if (!acked) return prev.eventId;
    const freshId = "ev-" + hashStr(scope + "|" + sorted.join(",") +
      "|" + sev + "|acked|" + now);
    const ttlSec2 = Math.max(bundleWindowSec(sorted),
      Math.floor(pendingExpiryMs(sev || 1) / 1000));
    await cachePut(recKey,
      { eventId: freshId, at: now, until: now + ttlSec2 * 1000 },
      ttlSec2).catch(() => {});
    return freshId;
  }
  const eventId = makeEventId(scope, sorted, sev, now);
  // Event identity must outlive the pending row it dedupes: a
  // sev3 pending lives 6h but a 2h bundle window would let the
  // same bundle re-derive a NEW eventId at +2h and duplicate.
  const ttlSec = Math.max(bundleWindowSec(sorted),
    Math.floor(pendingExpiryMs(sev || 1) / 1000));
  await cachePut(recKey,
    { eventId, at: now, until: now + ttlSec * 1000 },
    ttlSec).catch(() => {});
  return eventId;
}
// FCM data fields every alert push carries (all values strings).
function eventData(eventId, keys, place, placeId, meta) {
  const ks = cleanKeys(keys);
  return { eventId: eventId || "", key: ks[0] || "",
    keys: ks.join(","), dedupeKeys: ks.join(","),
    place: place || "", placeId: placeId || "",
    ...metaData(meta) };
}
// One synced place {id, name, lat, lon} or null. Name/id are
// display/scope only; coordinates stay server-side in sync state
// and are never returned by /health.
function cleanPlace(p, idx) {
  if (!p || typeof p !== "object") return null;
  const lat = num(p.lat ?? p.latitude), lon = num(p.lon ?? p.longitude);
  if (!validLatLon(lat, lon)) return null;
  const name = String(p.name || p.placeName || p.label ||
    ("Place " + (idx + 1))).slice(0, 80);
  const id = slugId(p.id || p.placeId || name, "place" + (idx + 1));
  return { id, name, lat, lon };
}
function cleanPlaces(raw) {
  if (!Array.isArray(raw)) return null;
  const out = [];
  for (const p of raw) {
    const c = cleanPlace(p, out.length);
    if (!c) continue;
    if (out.some(x => x.id === c.id ||
        locKeyOf(x.lat, x.lon) === locKeyOf(c.lat, c.lon))) continue;
    out.push(c);
    if (out.length >= 2) break; // dual places only
  }
  return out;
}
function parseEpoch(v) {
  const n = typeof v === "string" && /^[0-9]+$/.test(v.trim())
    ? Number(v) : v;
  // App epoch is a small episode counter (+1 per outage). A huge
  // value is corruption/attack: rejecting it stops one bad write
  // poisoning the stored epoch so every real handover looks stale.
  return Number.isSafeInteger(n) && n >= 0 && n <= 10000000 ? n : null;
}
function cleanState(v) {
  const s = String(v || "").trim().toUpperCase();
  return ["NORMAL", "SUSPECT", "BACKUP", "RECOVERING",
    "OUTAGE", "DEGRADED", "HANDOVER"].includes(s)
    ? s : null;
}

let ENV = null;
// Per-invocation subrequest budget (Bug5): Cloudflare free tier caps
// subrequests per invocation (~50; D1 queries count too). Count every
// D1/Cache/fetch op approximately and stop OPTIONAL work (tiered
// source fetches, BMD items, repushes) before the cap, deferring it
// to the next minute via persisted state. The main weather call and
// alert push are never budget-blocked.
// Lowered 38 -> 30: reserve the mandatory tail (dedupe reads,
// pending store, dual-track push, delivery ledger, baseline/
// dedupe writes, lastrun) inside the ~50 subrequest cap.
// optionalBudgetOk(reserve) also charges the caller's own
// expected spend, so parallel/expensive optional work cannot
// all pass the gate at the same count and overshoot together.
const SUBREQ_OPTIONAL_BUDGET = 30;
// Isolate-global race fix: one isolate serves concurrent
// scheduled/fetch/DO invocations interleaved at every await, so
// a shared counter that each invocation RESETS (the old code)
// let a fetch zero the scheduled run's count mid-check (optional
// work then overshot the subrequest cap) and vice versa. The
// counter is now monotonic in the isolate and each run measures
// from its own start mark: alone, the count is exact; under
// concurrency another invocation's ops only INFLATE this run's
// count, so optional work defers early and can never overshoot.
// ENV stays a plain assignment: every invocation of this Worker
// carries the same bindings/secrets, so swapping it is benign.
let subreqUsed = 0;
let scheduledStart = 0;
let scheduledActive = 0;
function bumpSubreq(n) { subreqUsed += (n || 1); }
function subreqUsedInRun() {
  return Math.max(0, subreqUsed - scheduledStart);
}
function optionalBudgetOk(reserve) {
  return subreqUsedInRun() + (reserve || 0) <
    SUBREQ_OPTIONAL_BUDGET;
}
// Route/lightning are safety work, not optional decoration:
// they may spend past the optional line, but must leave room
// for the mandatory tail (dedupe reads, pending store, push,
// baseline/dedupe writes, lastrun) inside the ~50 cap.
const SUBREQ_PRIORITY_BUDGET = 42;
function priorityBudgetOk(reserve) {
  return subreqUsedInRun() + (reserve || 0) <
    SUBREQ_PRIORITY_BUDGET;
}
export default {
  async scheduled(event, env, ctx) {
    ENV = env;
    // Start mark for the subrequest budget (see above). Only the
    // first of overlapping cron runs sets it; a second run while
    // the first is still working shares the window (conservative
    // count, runCheck itself is single-flight via claimRunCheck).
    if (scheduledActive === 0) {
      if (subreqUsed > 1000000) subreqUsed = 0; // isolate-age guard
      scheduledStart = subreqUsed;
    }
    scheduledActive++;
    // Cron every 1 min: heartbeat each minute (watchdog detects a
    // dead chain in ~90s), full weather check every 5 min as before
    // (quota unchanged). Self-heal: if the last weather run is
    // >12 min old (missed cron), run it now regardless of minute.
    ctx.waitUntil((async () => {
      // Heartbeat DO alarm (20s) is the writer; the cron
      // writes directly only when no DO is bound, so the
      // same D1 row is not written twice per minute.
      if (!env.HEARTBEAT)
        await cachePut("heartbeat", { at: Date.now() }, 3600)
          .catch(() => {});
      await ensureHeartbeat(env).catch(() => {}); // DO alarm 20s chain
      // Backup ack-resender (watchdog is primary, every 10s): if a
      // control push got no ack in ~3 min, resend same controlId.
      await maybeResendControl(env).catch(() => {});
      await materializeDelayedPending().catch(() => {}); // v3.58 delayed test
      await materializePushTest(env).catch(() => {}); // v3.89
      // v4.48 calendar backup. A tick failure is persisted (and
      // exposed in authed /health), never silently swallowed.
      await calendarTick(env).catch(async e => {
        await cachePut("calendar-error", { at: Date.now(),
          err: String(e && e.message || e).slice(0, 120) },
          7 * 24 * 3600).catch(() => {});
      });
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
          const dayKey = "riskday/" + dhakaDayKey(Date.now());
          // Atomic claim (casKv): overlapping crons cannot both
          // read n=359 and both run fast past the daily cap.
          const claim = await casKv(dayKey, cur => {
            const n = cur && Number.isFinite(cur.n) ? cur.n : 0;
            return n < 360
              ? { value: { n: n + 1 }, result: true }
              : { abort: true, result: false };
          }, 2 * 24 * 3600).catch(() => null);
          if (claim && claim.result) { due = true; fast = true; }
        }
      }
      if (!due) {
        const last = await cacheGet("lastrun").catch(() => null);
        if (!last || !last.at || Date.now() - Date.parse(last.at) > 12*60*1000) due = true;
      }
      // Phase separation (Bug5): a full weather minute does ONLY
      // weather (+ heartbeat/control above). Pending repush and BMD
      // CAP run on non-weather minutes (their state is persisted, so
      // deferring one minute loses nothing); in fast risk mode they
      // still run after the lighter weather check, capped small, so
      // a long risk episode cannot starve BMD/repush.
      if (due) {
        const lock = await claimRunCheck().catch(() => null);
        if (lock) {
          let ok = false;
          try {
            ok = await withLockRenewal(lock,
              () => runCheck(env, fast)) !== false && !lock.lost;
          }
          catch (e) {
            // Do NOT refresh lastrun on error: a persistently
            // throwing runCheck would mask a dead weather
            // chain from health/watchdog stale detection.
            await cachePut("lastrun-error", { at: Date.now(),
              err: String(e && e.message || e).slice(0, 80) },
              7 * 24 * 3600).catch(() => {});
          } finally { await releaseRunCheck(lock).catch(() => {}); }
          if (ok) await pingHealth(env);
        }
        if (!fast) return;
        if (optionalBudgetOk())
          await maybeRepushPending(env, 1).catch(() => {});
        if (optionalBudgetOk())
          await maybePollBmdCap(env, 1).catch(() => {});
        return;
      }
      await maybeRepushPending(env, 3).catch(() => {});
      await maybePollBmdCap(env, 3).catch(() => {});
    })().catch(() => {})
      .finally(() => { scheduledActive--; }));
  },
  async fetch(req, env) {
    ENV = env;
    // No counter reset here (isolate race, see subreqUsed): fetch
    // ops inflate a concurrent scheduled run's count only in the
    // safe (defer-optional-work) direction. The one fetch caller
    // with its own budget, handover(), measures from a local mark.
    const url = new URL(req.url);
    try {
      if (url.pathname === "/health") {
        if (req.method !== "GET") return json({ ok: false, error: "GET only" }, 405);
        return health(req, env);
      }
      if (url.pathname === "/simulate") {
        if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
        // Fake rain/thunder through the same alert text/title path.
        // No source calls (no quota), no state writes (no dedupe or
        // baseline pollution); type "sim" maps to no local alert key
        // in the app, so real alerts are never suppressed by a test.
        if (!env.TEST_SECRET || !safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET))
          return json({ ok: false, error: "forbidden" }, 403);
        const sync = await cacheGet("sync");
        const token = syncToken(env, sync);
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
        const meta = { hazard: "test", createdAt: now,
          expiresAt: now + 30 * 60 * 1000 };
        const title = "Emergency test";
        const body = bodyWithAction(
          fresh.map(a => a.text).join("\n"),
          { hazard: "thunderstorm_now" }, 3) +
          `\n${place} - now ${temp}°C, ${condition(code)} (Test)`;
        const simId = idem ? "sim-"+idem.slice(0,64) : "sim-" + now.toString(36);
        const r = await sendPush(env, token, {
          title, body, ttlSec: 1800,
          data: { type: "sim", alertId: simId,
            ...eventData(simId, ["sim"], place, "sim", meta),
            sev: "3", title, body, ts: String(now) },
          tag: "sim",
        });
        if (idem && r.ok) await cachePut("simidem/"+idem, { alertId: "sim-"+idem.slice(0,64), at: now }, 3600).catch(()=>{});
        return json({ ...r, simulated: fresh.map(a => a.key) }, r.ok ? 200 : 502);
      }
      if (url.pathname === "/test" || url.pathname === "/wake-test") {
        if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
        if (!env.TEST_SECRET || !safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET))
          return json({ ok: false, error: "forbidden" }, 403);
        const sync = await cacheGet("sync");
        const token = syncToken(env, sync);
        if (!token) return json({ ok: false, error: "no device token" }, 500);
        const r = url.pathname === "/test"
          ? await sendPush(env, token, {
              title: "Instaweather test", body: "Server push is working.",
              ttlSec: 1800,
              data: { type: "test", hazard: "test",
                createdAt: String(Date.now()),
                expiresAt: String(Date.now() + 30 * 60 * 1000),
                alertId: "test-" + Date.now().toString(36) },
            })
          : await sendPush(env, token, { data: { type: "loc", ts: String(Date.now()) } });
        return json(r, r.ok ? 200 : 502);
      }
      if (url.pathname === "/alert-down" || url.pathname === "/alert-ok") {
        if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
        // Watchdog control push (data-only, see alertControl).
        return alertControl(req, env, url.pathname === "/alert-down");
      }
      if (url.pathname === "/ack") return ack(req, env);
      if (url.pathname === "/handover" ||
          url.pathname === "/handover-journal")
        return handover(req, env);
      if (url.pathname === "/pending-alerts") return pendingList(req, env);
      if (url.pathname === "/delivery-stats") return deliveryStats(req, env);
      if (url.pathname === "/pending-test") return pendingTest(req, env);
      if (url.pathname === "/pending-test-delayed") return pendingTestDelayed(req, env);
      if (url.pathname === "/push-test-delayed") return pushTestDelayed(req, env);
      if (url.pathname === "/calendar-sync") return calendarSync(req, env);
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
      bumpSubreq();
      const row = await ENV.DB.prepare("SELECT v, exp FROM kv WHERE k = ?")
        .bind(name).first();
      if (row) return row.exp > Date.now() ? JSON.parse(row.v) : null;
    } catch {}
  }
  try {
    bumpSubreq();
    const r = await caches.default.match(cacheKey(name));
    return r ? await r.json() : null;
  } catch { return null; }
}
async function cacheOnlyGetRO(name) {
  try {
    bumpSubreq();
    const r = await caches.default.match(cacheKey(name));
    return r ? await r.json() : null;
  } catch { return null; }
}
// Batched read-only kv fetch: one D1 SELECT for many keys instead
// of one subrequest per key. Cache fallback per missing key.
async function cacheGetManyRO(names) {
  const out = {};
  if (!names || !names.length) return out;
  if (ENV && ENV.DB) {
    try {
      bumpSubreq();
      const ph = names.map(() => "?").join(",");
      const r = await ENV.DB.prepare(
        "SELECT k, v, exp FROM kv WHERE k IN (" + ph + ")")
        .bind(...names).all();
      for (const row of (r && r.results) || [])
        if (row.exp > Date.now()) { try { out[row.k] = JSON.parse(row.v); } catch {} }
      // v4.95 cacheGetMany fallback: keys D1 did not return
      // (absent / expired / corrupt JSON) fall back to the
      // Cache copy per missing key, as the comment always
      // promised. The old early return skipped it, so a
      // legacy Cache-only record read as missing here
      // while cacheGetRO found it.
      for (const n of names)
        if (!(n in out)) {
          const v = await cacheOnlyGetRO(n);
          if (v != null) out[n] = v;
        }
      return out;
    } catch {}
  }
  for (const n of names) out[n] = await cacheGetRO(n).catch(() => null);
  return out;
}
// Strict kv read: D1/corrupt errors throw instead of
// reading as "absent" (BMD cancel map: absent vs unreadable
// decides whether a cancelled warning stays pending).
async function cacheGetStrict(name) {
  if (ENV && ENV.DB) {
    await dbInit();
    bumpSubreq();
    const row = await ENV.DB.prepare(
      "SELECT v, exp FROM kv WHERE k = ?").bind(name).first();
    if (!row || row.exp <= Date.now()) return null;
    return JSON.parse(row.v);
  }
  return cacheGet(name);
}
async function health(req, env) {
  // Auth first (secret compare, no I/O): the public shape is
  // only ok/down/heartbeatAgeSec/lastRunAgeSec (all the app's
  // ServerWatch reads), so a public probe must not even READ
  // the detail keys. Authed detail keeps one batched D1 read.
  const authed = (env.TEST_SECRET &&
      safeEq(req.headers.get("x-test-secret") || "", env.TEST_SECRET)) ||
    (req.headers.get("x-app-secret") &&
      await deviceAuthed(req, env).catch(() => false));
  const rows = await cacheGetManyRO(authed
    ? ["lastrun", "heartbeat", "bmdcap", "delivery-recent",
       "handover", "sync", "calibration", "calendar-error",
       "lastrun-error"]
    : ["lastrun", "heartbeat"]).catch(() => ({}));
  const last = rows.lastrun || null, hb = rows.heartbeat || null;
  // Age is truthful, never clamped to 0: a future timestamp gives
  // a negative age. Present-but-unparseable, or >60s in the
  // future, is corruption and counts as down (clamping it to 0
  // masked a dead chain until the future time passed). One
  // signal absent while the other is fresh stays not-down,
  // mirroring the app probe (rollout / single proof of life).
  const ageOf = (rec, parse) => {
    if (!rec || rec.at == null) return { age: null, invalid: false };
    const t = parse(rec.at);
    if (!Number.isFinite(t)) return { age: null, invalid: true };
    return { age: Math.round((Date.now() - t) / 1000), invalid: false };
  };
  const runA = ageOf(last, v => Date.parse(v));
  const hbA = ageOf(hb, v => typeof v === "number" ? v : NaN);
  const lastRunAgeSec = runA.age;
  const heartbeatAgeSec = hbA.age;
  const down = runA.invalid || hbA.invalid
    || (heartbeatAgeSec == null && lastRunAgeSec == null)
    || (heartbeatAgeSec != null &&
        (heartbeatAgeSec > 90 || heartbeatAgeSec < -60))
    || (lastRunAgeSec != null &&
        (lastRunAgeSec > 720 || lastRunAgeSec < -60));
  // Public shape is deliberately minimal: ages only (the app's
  // ServerWatch needs them to tell down from unknown). Everything
  // else — sources, BMD, delivery, quota — is detail behind auth.
  if (!authed)
    return json({ ok: !down, down, heartbeatAgeSec, lastRunAgeSec });
  const bmd = rows.bmdcap || null;
  // Auth-only diagnostics (v3.87): state/epoch/last handover and
  // synced place NAMES only — never coordinates or the token.
  const ho = rows.handover || null, sy = rows.sync || null;
  return json({
    ok: !down, down, heartbeatAgeSec, lastRunAgeSec,
    time: new Date().toISOString(),
    state: (ho && ho.state) || "NORMAL",
    epoch: ho && ho.epoch != null ? ho.epoch : null,
    lastHandoverAt: (ho && ho.lastHandoverAt) || null,
    lastHandover: ho ? { epoch: ho.epoch, state: ho.state || "NORMAL",
      at: ho.lastHandoverAt || null,
      outageStartedAt: ho.outageStartedAt || null,
      outageEndedAt: ho.outageEndedAt || null,
      alertCount: (ho.alerts || []).length,
      suppressedCount: ho.suppressedCount || 0,
      quota: ho.quota || null } : null,
    places: sy && Array.isArray(sy.places)
      ? sy.places.map(p => ({ id: p.id, name: p.name })) : [],
    place: (sy && sy.name) || null,
    locationOff: !!(sy && sy.locationOff),
    route: sy && sy.route
      ? { name: sy.route.name, departure: sy.departure || 0 } : null,
    // Ages are signed truth, never clamped.
    syncAgeSec: sy && sy.at
      ? Math.round((Date.now() - sy.at) / 1000) : null,
    sources: (last && last.sources) || null,
    degraded: last && last.sources
      ? Object.entries(last.sources)
          .filter(([, v]) => typeof v === "string" &&
            v.startsWith("degraded:"))
          .map(([k, v]) => k + "=" + v) : [],
    bmdCap: bmd ? { lastPollAgeSec: bmd.lastPollAt
        ? Math.round((Date.now() - bmd.lastPollAt) / 1000) : null,
      fails: bmd.fails || 0, lastAlertAt: bmd.lastAlertAt || null,
      queued: (bmd.queue || []).length,
      seen: (bmd.seen || []).length } : null,
    delivery: deliverySummary(rows["delivery-recent"] || []),
    quota: await quotaReport().catch(() => null),
    calibration: calibrationSummary(rows.calibration || null),
    healthcheckConfigured: !!(env.HEALTHCHECK_URL || env.HEALTHCHECK_PING_URL),
    calendarError: rows["calendar-error"] || null,
    lastRunError: rows["lastrun-error"] || null,
  });
}
const RUNCHECK_LOCK_MS = 240 * 1000;
const locksInFlight = {};
// Single-flight lock in shared D1 (conditional UPDATE on the old
// value; exactly one winner across isolates/colos). Cache-only
// fallback is a per-isolate flag (best-effort).
async function claimLock(name, lockMs) {
  if (!ENV || !ENV.DB) {
    if (locksInFlight[name]) return null;
    const token = crypto.randomUUID();
    locksInFlight[name] = token; return { mem: name, owner: token, lockMs };
  }
  await dbInit();
  const now = Date.now();
  bumpSubreq();
  const row = await ENV.DB.prepare("SELECT v FROM kv WHERE k = ?")
    .bind(name).first();
  if (row) { try { if ((JSON.parse(row.v).until || 0) > now) return null; } catch {} }
  const owner = crypto.randomUUID();
  const v = JSON.stringify({ owner, until: now + lockMs });
  const exp = now + lockMs + 60000;
  bumpSubreq();
  const r = row
    ? await ENV.DB.prepare("UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
        .bind(v, exp, name, row.v).run()
    : await ENV.DB.prepare("INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) ON CONFLICT(k) DO NOTHING")
        .bind(name, v, exp).run();
  return (r && r.meta && r.meta.changes === 1)
    ? { name, v, owner, lockMs } : null;
}
// Renew a held lock before it expires: a runCheck slower than
// RUNCHECK_LOCK_MS used to lose the lock mid-run and a second
// cron could start a concurrent check. Renewal is a conditional
// UPDATE on the exact current value, same owner token, so only
// the holder can renew/release. False = lock already lost.
async function renewLock(lock) {
  if (!lock) return false;
  if (lock.mem) return locksInFlight[lock.mem] === lock.owner;
  const now = Date.now();
  const v = JSON.stringify({ owner: lock.owner,
    until: now + (lock.lockMs || RUNCHECK_LOCK_MS) });
  bumpSubreq();
  const r = await ENV.DB.prepare(
    "UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
    .bind(v, now + (lock.lockMs || RUNCHECK_LOCK_MS) + 60000,
      lock.name, lock.v).run();
  if (r && r.meta && r.meta.changes === 1) { lock.v = v; return true; }
  return false;
}
async function withLockRenewal(lock, fn) {
  if (!lock || lock.mem) return fn();
  const timer = setInterval(() => {
    renewLock(lock).then(ok => { if (!ok) lock.lost = true; })
      .catch(() => { lock.lost = true; });
  }, 60000);
  try { return await fn(); }
  finally { clearInterval(timer); }
}
async function releaseLock(lock) {
  if (!lock) return;
  if (lock.mem) {
    if (locksInFlight[lock.mem] === lock.owner)
      locksInFlight[lock.mem] = false;
    return;
  }
  bumpSubreq();
  await ENV.DB.prepare("UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
    .bind(JSON.stringify({ owner: null, until: 0 }), Date.now() + 60000,
      lock.name, lock.v).run();
}
function claimRunCheck() { return claimLock("runcheck-lock", RUNCHECK_LOCK_MS); }
function releaseRunCheck(lock) { return releaseLock(lock); }

// ---------------- atomic kv read-modify-write ----------------
// casKv(name, mutator, ttlSec): mutator(cur|null) returns
// {value, result} to write, or {abort:true, result} to leave the
// record untouched. With D1 bound the write is a conditional
// UPDATE on the exact old value (INSERT ... DO NOTHING when
// absent), retried on conflict with a fresh read, so concurrent
// invocations/isolates/colos cannot lose each other's update —
// the plain cacheGet+cachePut pair could (quota ledger counts,
// day caps, handover epoch, delivery ledger). mutator must be
// pure: it may run several times, only the winning run's value
// is stored. Cache-only fallback (no D1) has no cross-colo CAS;
// an in-isolate mutex at least serializes same-isolate callers.
// Returns {changed, value, result}; changed=false with
// conflict=true after 12 lost races. D1 errors throw (callers
// decide: quota denies, handover retries, diagnostics drop).
const kvMutexes = new Map();
function withKvMutex(name, fn) {
  const prev = kvMutexes.get(name) || Promise.resolve();
  let release;
  const mine = new Promise(r => { release = r; });
  const tail = prev.then(() => mine);
  kvMutexes.set(name, tail);
  return prev.then(fn).finally(() => {
    release();
    if (kvMutexes.get(name) === tail) kvMutexes.delete(name);
  });
}
async function casKv(name, mutator, ttlSec) {
  return withKvMutex(name, async () => {
    if (ENV && ENV.DB) {
      await dbInit();
      for (let i = 0; i < 12; i++) {
        bumpSubreq();
        const row = await ENV.DB.prepare(
          "SELECT v, exp FROM kv WHERE k = ?").bind(name).first();
        let cur = null;
        if (row && row.exp > Date.now()) {
          try { cur = JSON.parse(row.v); } catch { cur = null; }
        } else if (!row) {
          // No D1 row yet: a legacy Cache-only value (pre-D1 or a
          // past D1-failure fallback write) is the current state,
          // exactly as cacheGet would return it. An EXPIRED D1
          // row is never resurrected from Cache (cacheGet rule).
          try {
            bumpSubreq();
            const r = await caches.default.match(cacheKey(name));
            if (r) cur = await r.json().catch(() => null);
          } catch { cur = null; }
        }
        const decision = mutator(cur == null ? null
          : JSON.parse(JSON.stringify(cur)));
        if (!decision || decision.abort)
          return { changed: false, value: cur,
            result: decision ? decision.result : undefined };
        const exp = Date.now() +
          (decision.ttlSec || ttlSec) * 1000;
        bumpSubreq();
        const r = row
          ? await ENV.DB.prepare(
              "UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
              .bind(JSON.stringify(decision.value), exp, name, row.v)
              .run()
          : await ENV.DB.prepare(
              "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) " +
              "ON CONFLICT(k) DO NOTHING")
              .bind(name, JSON.stringify(decision.value), exp).run();
        if (r && r.meta && r.meta.changes === 1) {
          bumpSubreq(); // Cache delete, as cachePut does
          try { await caches.default.delete(cacheKey(name)); }
          catch {}
          return { changed: true, value: decision.value,
            result: decision.result };
        }
        // Lost the race: re-read, mutator decides again. Small
        // jittered pause so contending isolates stop colliding
        // in lockstep (same-isolate callers are mutex-serialised,
        // so this only ever waits on another isolate/colo).
        if (i < 11)
          await new Promise(r =>
            setTimeout(r, Math.min(50, i * 5) + Math.random() * 10));
      }
      return { changed: false, conflict: true,
        value: await cacheGet(name).catch(() => null),
        result: undefined };
    }
    const cur = await cacheGet(name).catch(() => null);
    const decision = mutator(cur == null ? null
      : JSON.parse(JSON.stringify(cur)));
    if (!decision || decision.abort)
      return { changed: false, value: cur,
        result: decision ? decision.result : undefined };
    await cachePut(name, decision.value,
      decision.ttlSec || ttlSec);
    return { changed: true, value: decision.value,
      result: decision.result };
  });
}

// ---------------- dead FCM token (v4.93) ----------------
// FCM UNREGISTERED (404) means this token will never
// deliver again. SENDER_ID_MISMATCH is NOT dead: the token
// belongs to another sender/project (config error), so
// clearing it would destroy a live token for a fixable
// secret/project mistake. The old code kept it in
// sync and every repush/calendar/control retry re-sent to
// it for hours. Now: parse the dead result, CAS-clear the
// sync token ONLY if it still equals the dead one (a
// rotated token is never cleared), remember its hash so
// neither the DEVICE_TOKEN fallback nor a stale app /sync
// resurrects it, and let callers stop retrying. A different
// token from /sync clears the marker.
function tokenHashPure(token) {
  // Two independent 64-bit FNV-1a hashes (identity compare
  // only, not a security hash): collision is negligible.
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
  if (codes.includes("UNREGISTERED")) return true;
  // INVALID_ARGUMENT is dead only when FCM names the token;
  // a payload bug must never clear a live token.
  const msg = String(err.message || "");
  return codes.includes("INVALID_ARGUMENT") &&
    /registration token/i.test(msg) &&
    /(not a valid|invalid|unregistered)/i.test(msg);
}
// The one token-selection rule everywhere: synced token
// first, DEVICE_TOKEN fallback only when it is not the
// known-dead token.
// v4.95 watchdog marker lat/lon crash: the watchdog's
// dead-token marker record ({token:null, tokenDeadHash,
// tokenDeadOnly, at}) deliberately carries NO lat/lon, so
// it can never override the real place. Every reader must
// therefore treat a sync without valid coordinates as
// "no synced place" and use the env/default place, never
// crash on undefined.toFixed or fetch lat=undefined.
function syncLatLonPure(sync, envLat, envLon) {
  const la = sync ? num(sync.lat) : null;
  const lo = sync ? num(sync.lon) : null;
  if (validLatLon(la, lo)) return { lat: la, lon: lo, synced: true };
  const dLa = num(envLat), dLo = num(envLon);
  return { lat: validLatLon(dLa, dLo) ? dLa : DEFAULT_LAT,
    lon: validLatLon(dLa, dLo) ? dLo : DEFAULT_LON, synced: false };
}
const TOKEN_DEAD_TTL_MS = 7 * 24 * 3600 * 1000;
function tokenDeadActive(sync, nowMs) {
  if (!sync || !sync.tokenDeadHash) return false;
  const at = Number(sync.tokenDeadAt) || 0;
  const now = nowMs || Date.now();
  // Marker expires after 7 days: a config fix / token that
  // FCM wrongly called dead must not park delivery forever.
  // A changed DEVICE_TOKEN (different hash) resumes at once;
  // if the same token is still dead, the next send re-marks.
  // A missing/non-finite/future timestamp is corrupt (legacy
  // marker, clock skew): treat it as expired so one retry
  // happens and re-marks with a sane time, instead of the
  // old "!at" rule parking delivery forever.
  if (!Number.isFinite(at) || at <= 0 || at > now) return false;
  return now - at < TOKEN_DEAD_TTL_MS;
}
// Tokens proven dead in THIS isolate: a snapshot taken
// before the clear must not reuse the dead token later in
// the same run (runCheck/calendar/BMD capture token once).
const deadTokenHashes = new Set();
function syncToken(env, sync) {
  if (sync && sync.token &&
      !deadTokenHashes.has(tokenHashPure(sync.token)))
    return sync.token;
  // Dead this run: fall through — a different live
  // DEVICE_TOKEN fallback may still deliver.
  const fb = env && env.DEVICE_TOKEN;
  if (!fb || deadTokenHashes.has(tokenHashPure(fb)))
    return null;
  if (tokenDeadActive(sync) &&
      tokenHashPure(fb) === sync.tokenDeadHash) return null;
  return fb;
}
async function clearDeadSyncToken(env, deadToken) {
  if (!deadToken) return false;
  deadTokenHashes.add(tokenHashPure(deadToken));
  if (deadTokenHashes.size > 8)
    deadTokenHashes.delete(deadTokenHashes.values().next().value);
  if (env) ENV = env;
  const hash = tokenHashPure(deadToken);
  const now = Date.now();
  try {
    const r = await casKv("sync", cur => {
      if (!cur) {
        // Marker only (same as watchdog): never fabricate a
        // place — a made-up Dhaka/env record would override
        // the real saved place for every reader. Readers
        // treat no-coordinate sync as "no synced place"
        // (syncLatLonPure).
        return { value: { token: null, tokenDeadAt: now,
          tokenDeadHash: hash, tokenDeadOnly: true, at: now },
          result: true };
      }
      // Sync token already null (cleared/tokenless sync) but
      // the dead token came from the DEVICE_TOKEN fallback:
      // still write the hash marker, or syncToken() keeps
      // resurrecting the dead fallback on every send.
      if (!cur.token)
        return { value: { ...cur, token: null,
          tokenDeadAt: now, tokenDeadHash: hash }, result: true };
      if (cur.token !== deadToken)
        return { abort: true, result: false }; // rotated: keep
      return { value: { ...cur, token: null,
        tokenDeadAt: now, tokenDeadHash: hash }, result: true };
    }, 30 * 24 * 3600);
    return !!(r && r.result);
  } catch { return false; }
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
      ? "Weather server check stopped. Backup check started on your phone."
      : "Weather server is working again. Backup check off.",
    ackedAt: null, attempts: 0, failedAttempts: 0,
    nextRetryAt: 0, lastSentAt: null, lastAttemptAt: null,
  };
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
        bumpSubreq();
        row = await ENV.DB.prepare("SELECT v, exp FROM kv WHERE k = ?")
          .bind("control-last").first();
      } catch { return { value: null, changed: false, error: true }; }
      let cur = null;
      if (row && !(row.exp && row.exp <= Date.now())) {
        try { cur = JSON.parse(row.v); } catch { cur = null; }
      }
      const next = mutator(cur ? { ...cur } : null);
      if (!next) return { value: cur, changed: false };
      const exp = Date.now() + 30 * 24 * 3600 * 1000;
      try {
        bumpSubreq();
        const r = row
          ? await ENV.DB.prepare("UPDATE kv SET v = ?, exp = ? WHERE k = ? AND v = ?")
              .bind(JSON.stringify(next), exp, "control-last", row.v).run()
          : await ENV.DB.prepare(
              "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) ON CONFLICT(k) DO NOTHING")
              .bind("control-last", JSON.stringify(next), exp).run();
        if (r && r.meta && r.meta.changes === 1)
          return { value: next, changed: true };
      } catch { return { value: cur, changed: false, error: true }; }
    }
    return { value: await cacheGet("control-last").catch(() => null),
      changed: false, conflict: true };
  }
  const cur = await cacheGet("control-last").catch(() => null);
  const next = mutator(cur ? { ...cur } : null);
  if (!next) return { value: cur, changed: false };
  await cachePut("control-last", next, 30 * 24 * 3600);
  return { value: next, changed: true };
}
// Returns true only when the send was actually persisted;
// callers must not report full success on a lost record (the
// ack-resend cap/throttle reads attempts/lastSentAt).
async function recordControlSent(controlId) {
  const now = Date.now();
  const r = await updateControl(cur =>
    cur && cur.controlId === controlId
      ? { ...cur, attempts: (cur.attempts || 0) + 1,
          failedAttempts: 0, nextRetryAt: 0,
          lastSentAt: now, lastAttemptAt: now }
      : null);
  return !!r.changed;
}
// A failed control send counts toward the failure budget
// and arms the exponential backoff (attempts stays
// FCM-accepted only, as documented).
async function recordControlFailed(controlId) {
  const now = Date.now();
  const r = await updateControl(cur => {
    if (!cur || cur.controlId !== controlId || cur.ackedAt)
      return null;
    const failed = (cur.failedAttempts || 0) + 1;
    return { ...cur, failedAttempts: failed,
      lastAttemptAt: now,
      nextRetryAt: now + controlFailBackoffMs(failed) };
  });
  return !!r.changed;
}
function sendControlPush(env, token, control) {
  const hazard = control.type === "server_down"
    ? "source_problem" : "source_back";
  const expiresAt = control.ts + hazardExpiryMs(hazard, 1);
  return sendPush(env, token, {
    ttlSec: ttlSecUntil(expiresAt, Date.now()),
    data: { type: control.type, controlId: control.controlId,
      alertId: control.controlId, eventId: control.controlId,
      title: control.title, body: control.body,
      hazard, createdAt: String(control.ts),
      expiresAt: String(expiresAt),
      ts: String(control.ts),
      ...(control.epoch != null ? { epoch: String(control.epoch) } : {}) },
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
    if (!body || typeof body !== "object" || Array.isArray(body))
      return json({ ok: false, error: "bad json" }, 400);
  }
  const type = down ? "server_down" : "server_ok";
  if (body.type && body.type !== type)
    return json({ ok: false, error: "type mismatch" }, 400);
  const sync = await cacheGet("sync");
  const token = syncToken(env, sync);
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
  // Stamp the current handover epoch (watchdog may pass its own)
  // so the app can ignore a stale control from an older epoch.
  const hoEpoch = parseEpoch(body.epoch) ??
    parseEpoch(((await cacheGet("handover").catch(() => null)) || {}).epoch);
  let control = null, alreadyAcked = false, alreadySent = false;
  let staleControl = false, cappedControl = false;
  let intendedWrite = false;
  const ctlWrite = await updateControl(cur => {
    alreadyAcked = false; alreadySent = false; staleControl = false;
    cappedControl = false; intendedWrite = false;
    // A delayed older control must not overwrite a newer stored
    // control, whatever its type: same-type stale would also
    // wipe the newer ack/attempts state. Resending the SAME
    // controlId (ack-resend / lost-response retry) is exempt.
    if (givenTs && cur && cur.ts && givenTs < cur.ts
        && !(givenId && cur.controlId === givenId)) {
      staleControl = true; control = cur; return null;
    }
    if (givenId && cur && cur.controlId === givenId && cur.type === type) {
      control = cur;
      if (cur.ackedAt) { alreadyAcked = true; return null; }
      // FCM-accepted <3 min ago (e.g. watchdog retry after a lost
      // response): do not burn a resend; ack-resend path covers it.
      if ((cur.attempts || 0) > 0 &&
          now - (cur.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS) {
        alreadySent = true; return null;
      }
      // Resend cap is a hard cap on every road: initial send +
      // CONTROL_MAX_RESENDS, then no more, whoever asks.
      if ((cur.attempts || 0) > CONTROL_MAX_RESENDS ||
          !controlRetryDue(cur, now)) {
        cappedControl = true; return null;
      }
      control = { ...cur, lastAttemptAt: now };
      intendedWrite = true;
      return control;
    }
    // Creation cap per type/window: a flapping caller must
    // not mint unlimited fresh controls (each overwrites the
    // last, resetting ack/resend state). Same-type unacked
    // control <10 min old: capped (resend path covers it).
    // History rides in the record (creates[]), max 4/type/hour.
    const creates = (cur && Array.isArray(cur.creates)
      ? cur.creates : []).filter(c => c &&
        now - (c.ts || 0) < 3600 * 1000);
    if ((cur && cur.type === type && !cur.ackedAt && cur.ts &&
          now - cur.ts < 10 * 60 * 1000) ||
        creates.filter(c => c.type === type).length >= 4) {
      cappedControl = true; control = cur; return null;
    }
    control = { ...newControl(down, false), lastAttemptAt: now,
      creates: [...creates, { type, ts: now }] };
    if (hoEpoch != null) control.epoch = hoEpoch;
    if (givenId) control.controlId = givenId;
    if (givenTs) control.ts = givenTs;
    if (typeof body.title === "string") control.title = body.title.slice(0, 120);
    if (typeof body.body === "string") control.body = body.body.slice(0, 500);
    intendedWrite = true;
    return control;
  });
  if (staleControl)
    return json({ ok: true, stale: true,
      controlId: control.controlId, type: control.type,
      ts: control.ts });
  if (!control) return json({ ok: false, error: "state unavailable" }, 503);
  if (alreadyAcked)
    return json({ ok: true, acked: true, controlId: control.controlId,
      type, ts: control.ts });
  if (alreadySent)
    return json({ ok: true, alreadySent: true, controlId: control.controlId,
      type, ts: control.ts });
  if (cappedControl)
    return json({ ok: false, capped: true, controlId: control.controlId,
      type, ts: control.ts, error: "control resend cap reached" }, 429);
  // Never send a control whose state was not persisted: its ack
  // could never match and the resend cap would not count it.
  if (intendedWrite && !ctlWrite.changed)
    return json({ ok: false, error: "control state persist failed" }, 503);
  const r = await sendControlPush(env, token, control);
  if (!r.ok) await recordControlFailed(control.controlId)
    .catch(() => {});
  if (r.ok && !(await recordControlSent(control.controlId)))
    return json({ ok: false, sent: true, persistFailed: true,
      controlId: control.controlId, type, ts: control.ts,
      error: "control send not persisted" }, 502);
  return json({ ...r, controlId: control.controlId, type, ts: control.ts },
    r.ok ? 200 : 502);
}

// ---------------- pending alerts (v3.54) ----------------
// Every real alert is stored pending until the app acks it was
// shown. Screen off / app frozen: push may not arrive, pending
// stays. App open: POST /pending flushes pending + new check.
// Expiry sev3 6h, sev2 3h, sev1 1h; expired pruned. Cap is
// severity-aware: soft cap 20 unacked, evicting lowest severity
// (then oldest) first — a sev3 is never evicted to keep a sev1/2,
// and sev3 rows may overflow the soft cap up to a hard cap of 50
// instead of being silently dropped. pendingStore returns false
// only when the new row itself was evicted.

// Step 1 typed hazard identity. Hazard drives title/expiry;
// severity only drives sound/channel/priority.
function hazardForKey(key, sev, text) {
  const k = String(key || "").toLowerCase();
  const t = String(text || "").toLowerCase();
  if (k === "lightning") return "lightning";
  if (k === "thunder" || k === "dual_thunder")
    return sev >= 3 ? "thunderstorm_now" : "thunderstorm_coming";
  if (k === "rain_start" || k === "dual_rain_start") return "rain_coming";
  if (k === "rain_now") return "rain_started";
  if (k === "rain_stop") return "rain_stopped";
  if (k === "heavy_rain" || k === "dual_heavy_rain") return "heavy_rain";
  if (k === "temp_change")
    return /risen|rising/.test(t) ? "temp_rising" : "temp_falling";
  if (k === "temp_swing")
    return /rise|rising/.test(t)
      ? "temp_rising_forecast" : "temp_falling_forecast";
  if (k === "heat") return "extreme_heat";
  if (k === "wind") return "strong_wind";
  if (k === "fog") return "fog_now";
  if (k === "fog_taf") return "fog_forecast";
  if (k === "aqi") return "bad_air";
  if (k === "route_departure" || k === "route_emergency")
    return hazardFromText("", text);
  if (k === "bmd_cap") return "bmd_warning";
  if (k === "source_down") return "source_problem";
  if (k === "source_ok") return "source_back";
  if (k === "calendar_reminder") return "reminder";
  if (k === "calendar_holiday") return "holiday";
  if (k.includes("test") || k === "sim") return "test";
  return "";
}

function hazardFromKeys(keysCsv, sev, text) {
  let best = "", bestUrgency = 99;
  for (const part of String(keysCsv || "").split(/[,+]/)) {
    const hz = hazardForKey(part.trim(), sev, text);
    const urg = hazardUrgency(hz);
    if (hz && urg < bestUrgency) { best = hz; bestUrgency = urg; }
  }
  return best;
}
function hazardFromText(title, body) {
  const t = (String(title || "") + " " + String(body || "")).toLowerCase();
  if (t.includes("new moon")) return "new_moon";
  if (t.includes("full moon")) return "full_moon";
  if (t.includes("lightning")) return "lightning";
  if (t.includes("heavy rain")) return "heavy_rain";
  if (t.includes("rain has stopped") || t.includes("rain stopped"))
    return "rain_stopped";
  if (t.includes("rain has started") || t.includes("rain started"))
    return "rain_started";
  if (t.includes("rain is coming") || t.includes("rain coming") ||
      t.includes("rain is very likely")) return "rain_coming";
  if (t.includes("thunderstorm may") || t.includes("thunderstorm coming"))
    return "thunderstorm_coming";
  if (t.includes("thunderstorm")) return "thunderstorm_now";
  if (t.includes("dense fog is forecast") || t.includes("fog forecast"))
    return "fog_forecast";
  if (t.includes("fog")) return "fog_now";
  if (/air is hazardous|air is very unhealthy|air quality|bad air|poor air/.test(t))
    return "bad_air";
  if (/extreme heat|heat suddenly|heat wave|heatwave/.test(t))
    return "extreme_heat";
  if (/strong wind|stormy wind|\bwinds?\b/.test(t)) return "strong_wind";
  if (t.includes("temperature will suddenly rise"))
    return "temp_rising_forecast";
  if (t.includes("temperature will suddenly drop"))
    return "temp_falling_forecast";
  if (/temperature suddenly risen|temperature rising/.test(t))
    return "temp_rising";
  if (t.includes("temperature") || /\bcold\b/.test(t))
    return "temp_falling";
  if (t.includes("bmd warning")) return "bmd_warning";
  if (/source problem|server problem/.test(t)) return "source_problem";
  if (/source back|server back/.test(t)) return "source_back";
  if (t.includes("holiday")) return "holiday";
  if (t.includes("update available")) return "update";
  if (/reminder|calendar/.test(t)) return "reminder";
  if (/\btests?\b|\btesting\b/.test(t)) return "test";
  if (/\brain(?:fall)?\b/.test(t)) return "rain_coming";
  return "";
}
function hazardExpiryMs(hazard, sev) {
  const m = 60 * 1000, h = 3600 * 1000;
  switch (hazard) {
    case "lightning": return 20 * m;
    case "thunderstorm_now": return 45 * m;
    case "heavy_rain": case "rain_started": return 60 * m;
    case "rain_stopped": case "source_back": case "test": return 30 * m;
    case "thunderstorm_coming": case "rain_coming":
    case "fog_now": case "fog_forecast": return 2 * h;
    case "strong_wind": case "temp_falling": case "temp_rising":
      return 90 * m;
    case "extreme_heat": case "bad_air": case "source_problem":
    case "temp_falling_forecast": case "temp_rising_forecast":
      return 3 * h;
    case "full_moon": case "new_moon": return 6 * h;
    case "update": return 24 * h;
    case "reminder": return 60 * m;
    default: return pendingExpiryMs(sev || 1);
  }
}
function titleForHazard(hazard, fallback) {
  const titles = {
    lightning: "Lightning nearby",
    thunderstorm_now: "Thunderstorm now",
    thunderstorm_coming: "Thunderstorm coming",
    heavy_rain: "Heavy rain", rain_started: "Rain started",
    rain_coming: "Rain coming", rain_stopped: "Rain stopped",
    fog_now: "Dense fog", fog_forecast: "Dense fog",
    strong_wind: "Strong wind", extreme_heat: "Extreme heat",
    bad_air: "Bad air", temp_falling: "Temperature falling",
    temp_falling_forecast: "Temperature falling",
    temp_rising: "Temperature rising",
    temp_rising_forecast: "Temperature rising",
    bmd_warning: "BMD warning",
    source_problem: "Weather source problem",
    source_back: "Weather source back",
    full_moon: "Full Moon tonight", new_moon: "New Moon tonight",
    update: "Instaweather update available",
  };
  return titles[hazard] || fallback || "Instaweather";
}
function hazardUrgency(hazard) {
  const order = ["lightning", "thunderstorm_now", "heavy_rain",
    "strong_wind", "extreme_heat", "bad_air", "fog_now",
    "rain_started", "thunderstorm_coming", "rain_coming",
    "fog_forecast", "temp_falling", "temp_rising",
    "temp_falling_forecast", "temp_rising_forecast", "rain_stopped"];
  const i = order.indexOf(hazard);
  return i < 0 ? 99 : i;
}
function nonNormalKeys(keysCsv) {
  return String(keysCsv || "").toLowerCase().split(/[,+]/)
    .some(part => {
      const k = part.trim().split(":")[0];
      return k === "bmd_cap" || k.startsWith("route_");
    });
}
function bundleMeta(alerts, createdAt) {
  let primary = null, earliest = Infinity, nonNormal = false;
  for (const a of alerts || []) {
    if (nonNormalKeys(a.key)) nonNormal = true;
    const hazard = a.hazard || hazardForKey(a.key, a.sev, a.text);
    const expiresAt = Number.isFinite(a.expiresAt) && a.expiresAt > 0
      ? a.expiresAt : createdAt + hazardExpiryMs(hazard, a.sev);
    earliest = Math.min(earliest, expiresAt);
    const cand = { ...a, hazard, expiresAt };
    if (!primary || cand.sev > primary.sev ||
        (cand.sev === primary.sev &&
         hazardUrgency(cand.hazard) < hazardUrgency(primary.hazard)))
      primary = cand;
  }
  if (!primary) return { hazard: "", createdAt, expiresAt: 0,
    nonNormal, title: "Instaweather" };
  // Route departure+emergency bundle: earliest expiry
  // (departure+30m) killed the still-live emergency
  // tray/episode while route checks run to departure+3h
  // and dedupe blocked re-alert. Keep the later of the
  // two route expiries; sweep cancels when danger ends.
  const routeKeys = (alerts || []).map(a => a.key);
  if (routeKeys.includes("route_departure") &&
      routeKeys.includes("route_emergency") &&
      routeKeys.every(k => k.startsWith("route_")))
    earliest = Math.max(...(alerts || [])
      .filter(a => a.key.startsWith("route_"))
      .map(a => Number.isFinite(a.expiresAt) && a.expiresAt > 0
        ? a.expiresAt
        : createdAt + hazardExpiryMs(
            a.hazard || hazardForKey(a.key, a.sev, a.text),
            a.sev)));
  const placePrefix = primary.titlePlace
    ? primary.titlePlace + ": " : "";
  return { hazard: primary.hazard, createdAt,
    expiresAt: earliest, nonNormal,
    title: placePrefix + titleForHazard(primary.hazard, "Weather") };
}
function stripDuplicateAdvice(body) {
  let b = String(body || "");
  for (const d of [" Take an umbrella.",
      " Roads may flood, move carefully.",
      " Drink water, avoid the sun.", " Be careful on the road.",
      " Stay indoors if you can.", " Wear a mask outside.",
      " A mask is a good idea outside.",
      " Stay indoors, away from open fields, trees and water.",
      " If you are outside, go to a safe place."])
    b = b.split(d).join("");
  return b.trim();
}
function actionLineHazard(hazard, sev, body) {
  let h = hazard || "";
  if (h === "bmd_warning") h = hazardFromText("", body);
  if (h === "lightning")
    return "Stay indoors, away from open fields, trees and water.";
  if (h === "thunderstorm_now" || h === "thunderstorm_coming")
    return "Move indoors and avoid open ground.";
  if (h === "heavy_rain") return "Water may collect. Move carefully.";
  if (h === "rain_stopped") return "Roads may stay wet.";
  if (h === "rain_coming" || h === "rain_started")
    return "Keep an umbrella ready.";
  if (h === "fog_now" || h === "fog_forecast")
    return "Visibility low. Drive slowly.";
  if (h === "strong_wind") return "Secure light objects.";
  if (h === "extreme_heat")
    return "Drink water and avoid direct sun.";
  if (h === "bad_air")
    return sev >= 3 ? "Stay indoors. Wear a mask outdoors."
      : sev >= 2 ? "Wear a mask outdoors." : "";
  if (h === "temp_falling" || h === "temp_falling_forecast")
    return "Wear warm clothing.";
  return "";
}
// Step 3 official/non-weather guard (pure): a BMD warning
// keeps its official text and sound even when the derived
// hazard looks like ordinary weather (fog/rain_stopped).
// Signals: hazard, key/keys, eventId/canonicalId/alertId,
// type/scopeKind/eventKey/controlId, or nonNormal. Calendar,
// control, reminder, holiday, test and route are likewise
// never polished away or quieted. Guard may be a string
// (hazard or id) or an object carrying any of those fields.
function step3Guarded(hazard, keys, guard) {
  const g = guard && typeof guard === "object" ? guard : {};
  if (g.nonNormal === true || g.nonNormal === 1 ||
      g.nonNormal === "1" ||
      (typeof g.nonNormal === "string" &&
       g.nonNormal.trim().toLowerCase() === "true"))
    return true;
  if (g.controlId) return true;
  // Token parity (Android idHasToken/guardKeys): split on
  // every separator, so ev-calendar-1, push:bmd:1, cal:42,
  // reminder_1, a_test_b and a bare string guard
  // ("reminder"/"bmd"/"control") all guard alike.
  const guarded = new Set(["bmd", "calendar", "cal", "calh",
    "control", "holiday", "reminder", "test", "testing",
    "route", "sim", "server_ok", "server_down"]);
  const vals = [hazard, keys,
      typeof guard === "string" ? guard : "",
      g.hazard, g.key, g.keys, g.type, g.scopeKind,
      g.eventId, g.canonicalId, g.alertId, g.eventKey,
      g.controlId]
    .flatMap(v => (Array.isArray(v) ? v : [v]));
  // Android guardTokenPure contains-check: server-ok,
  // server-down, server_ok-1 and foo_server_ok all guard,
  // though no whole token equals server_ok/server_down.
  if (vals.some(v => /server[_-](ok|down)/
      .test(String(v || "").toLowerCase()))) return true;
  const toks = vals
    .flatMap(v => String(v || "").toLowerCase()
      .split(/[,+\s:]+/)).filter(Boolean);
  return toks.some(t => guarded.has(t) ||
    /^server_(ok|down)(_|$)/.test(t) ||
    t.split(/[^a-z0-9]+/).some(part => guarded.has(part)));
}
// Step 3 copy polish (pure, Android parity): drop a body
// lead-in that only repeats the hazard title; detail stays.
// Only the primary line is polished: the primary is chosen
// by severity (meta.hazard), so wherever its line sits in
// the bundle body only that line is cut and every secondary
// line keeps its hazard name and detail unchanged. A
// hazard with no matching lead in a bundle (unknown, e.g.
// lightning, or known but absent) polishes nothing: every
// line stays intact. A single alert line is always the
// primary, so duplicate advice is still stripped even
// when its lead does not match the hazard. With no hazard
// at all the first non-place line is primary (legacy
// callers; place line first is skipped, Android parity).
function polishBody(body, guard) {
  if (step3Guarded("", "", guard))
    return String(body || "").trim();
  const hz = guard && typeof guard === "object"
    ? String(guard.hazard || "")
    : typeof guard === "string" ? guard : "";
  const lead = [
    ["Thunderstorm happening now.", "", ["thunderstorm_now"]],
    ["Thunderstorm may arrive within the next 2 hours.",
     "May arrive within the next 2 hours.",
     ["thunderstorm_coming"]],
    ["Rain is coming suddenly.", "", ["rain_coming"]],
    ["Rain has started.", "", ["rain_started"]],
    ["Rain has stopped.", "", ["rain_stopped"]],
    ["Heavy rain falling.", "", ["heavy_rain"]],
    ["Extreme heat.", "", ["extreme_heat"]],
    ["Heat suddenly increased.", "", ["extreme_heat"]],
    ["Stormy wind coming.", "", ["strong_wind"]],
    ["Strong wind suddenly.", "", ["strong_wind"]],
    ["Dense fog is forecast in the coming hours.",
     "Expected in the coming hours.", ["fog_forecast"]],
    ["Dense fog.", "", ["fog_now"]],
    ["Air is hazardous.", "", ["bad_air"]],
    ["Air is very unhealthy.", "", ["bad_air"]],
    ["Air quality turned unhealthy.", "", ["bad_air"]],
    ["Temperature suddenly risen.", "", ["temp_rising"]],
    ["Temperature suddenly dropped.", "", ["temp_falling"]],
    ["Temperature will suddenly rise in the next 3 hours.",
     "Expected in the next 3 hours.",
     ["temp_rising_forecast"]],
    ["Temperature will suddenly drop in the next 3 hours.",
     "Expected in the next 3 hours.",
     ["temp_falling_forecast"]]];
  // Lead match needs no space after the full stop:
  // "Thunderstorm happening now.Detail" still polishes.
  const hits = (line, e) => line === e[0] ||
    line.startsWith(e[0]);
  const rawLines = String(body || "").split("\n")
    .map(s => s.trim()).filter(Boolean);
  const alertIdx = rawLines.map((s, i) => i)
    .filter(i => !/ - now -?\d+(?:\.\d+)?°C,/
      .test(rawLines[i]));
  const matched = alertIdx.find(i =>
    lead.some(e => e[2].includes(hz) &&
      hits(stripDuplicateAdvice(rawLines[i]), e)));
  const primary = matched !== undefined ? matched
    : alertIdx.length > 1 && hz ? undefined
    : alertIdx[0];
  const out = [];
  rawLines.forEach((line, i) => {
    if (i !== primary) { out.push(line); return; }
    let l = stripDuplicateAdvice(line);
    for (const e of lead) {
      if (!hits(l, e)) continue;
      const rest = l.slice(e[0].length).trim();
      const p = [e[1].trim(), rest].filter(Boolean).join(" ");
      // Whole-line primary in a bundle stays: dropping it
      // would leave only the secondary hazard named.
      l = !p && alertIdx.length > 1 ? l : p;
      break;
    }
    if (l) out.push(l);
  });
  return out.join("\n");
}
// Exact severity parse (pure): only exact 1/2/3 or
// "1"/"2"/"3" count; "1abc", "1.9", missing, null, "",
// false are invalid (NaN), never quiet sev1.
function sevExactPure(v) {
  return v === 1 || v === "1" ? 1
    : v === 2 || v === "2" ? 2
    : v === 3 || v === "3" ? 3 : NaN;
}
// Step 3 silent decision (pure, Android parity): exact
// sev1 info only (invalid sev never quiet); BMD/calendar/
// control/reminder/holiday/test/route/update never quiet,
// identified by hazard, keys or eventId/canonicalId in
// guard (string id or object); unknown payloads sound.
function quietInfoPure(hazard, sev, action, keys, guard) {
  if (sev !== 1) return false;
  if (!["rain_stopped", "temp_falling_forecast",
        "temp_rising_forecast", "source_back", "update",
        "full_moon", "new_moon"].includes(hazard || ""))
    return false;
  const act = String(action || "").trim().toLowerCase();
  if (act.startsWith("update") || act.startsWith("cancel")
      || act.startsWith("all_clear")
      || act.startsWith("all-clear"))
    return false;
  if (step3Guarded(hazard, keys, guard)) return false;
  return true;
}
function bodyWithAction(body, meta, sev) {
  const clean = step3Guarded(meta && meta.hazard,
      meta && (meta.keys || meta.key), meta)
    ? String(body || "").trim() : polishBody(body, meta);
  const act = actionLineHazard(meta && meta.hazard, sev, clean);
  const result = act && !clean.includes(act)
    ? act + (clean ? "\n" + clean : "") : clean;
  if (result) return result;
  // Final fallback (Android finalBodyPure, every hazard):
  // a lead-only/empty body with no action line must not
  // post blank; keep the original text, else the title,
  // else the hazard title.
  return String(body || "").trim() ||
    String((meta && meta.title) || "").trim() ||
    titleForHazard(meta && meta.hazard, "Instaweather");
}
function ttlSecUntil(expiresAt, now) {
  return Math.floor(((expiresAt || 0) - (now || Date.now())) / 1000);
}
function metaData(meta) {
  return meta ? { hazard: meta.hazard || "",
    createdAt: String(meta.createdAt || ""),
    expiresAt: String(meta.expiresAt || ""),
    nonNormal: meta.nonNormal ? "1" : "0" } : {};
}
function pendingExpiryMs(sev) {
  return (sev >= 3 ? 6 : sev === 2 ? 3 : 1) * 3600 * 1000;
}
let pendingReady = false;
let pendingInitPromise = null;
// Split-brain guard: with D1 bound, pending lives ONLY in
// D1. A migration/init failure must fail the store (retry
// next check, dedupe unburned), never fall back to the
// Cache pending-list that D1 readers cannot see. The Cache
// list is only for the no-D1 deployment.
function pendingFallbackAllowed(hasDb) { return !hasDb; }
function pendingDbBound() { return !!(ENV && ENV.DB); }
async function pendingInit() {
  if (!ENV || !ENV.DB) return false;
  if (pendingReady) return true;
  // Single-flight: concurrent callers share one init (the ALTER
  // COLUMN migrations below otherwise race each other; harmless
  // but each spent subrequests and relied on throw-and-ignore).
  if (!pendingInitPromise)
    pendingInitPromise = pendingInitOnce()
      .catch(e => { pendingInitPromise = null; throw e; });
  return pendingInitPromise;
}
async function pendingInitOnce() {
  await dbInit();
  bumpSubreq();
  await ENV.DB.prepare(
    "CREATE TABLE IF NOT EXISTS pending_alerts (" +
    "alertId TEXT PRIMARY KEY, key TEXT, title TEXT, body TEXT," +
    " sev INTEGER, createdAt INTEGER, expiresAt INTEGER, ackedAt INTEGER)"
  ).run();
  // Migration-safe: ADD COLUMN throws if it already exists.
  // v3.87: eventId + ALL bundle keys + place travel with the row,
  // so a pending flush dedupes exactly like the original push.
  for (const col of ["repushCount INTEGER", "lastPushAt INTEGER",
      "eventId TEXT", "keys TEXT", "place TEXT", "placeId TEXT",
      // Calendar backup rows repush as their own type with
      // the eventKey the phone dedupes by (claimShown).
      "type TEXT", "eventKey TEXT", "important INTEGER",
      "hazard TEXT", "action TEXT", "prevAlertId TEXT",
      "scopeKind TEXT"]) {
    try {
      bumpSubreq();
      await ENV.DB.prepare(
        "ALTER TABLE pending_alerts ADD COLUMN " + col).run();
    } catch (e) {
      // Duplicate column is the expected migration path;
      // anything else is logged and decided by the column
      // verification below, never silently swallowed.
      if (!/duplicate column/i.test(String(e && e.message || e)))
        console.error("pending migration failed", col,
          String(e && e.message || e).slice(0, 120));
    }
  }
  // Verify the columns the INSERT names really exist: a
  // failed migration used to set pendingReady anyway and
  // every later store threw against the missing column
  // for the isolate's whole life. Throwing here clears
  // pendingInitPromise, so the next call retries init.
  bumpSubreq();
  const cols = await ENV.DB.prepare(
    "PRAGMA table_info(pending_alerts)").all();
  const have = new Set(((cols && cols.results) || [])
    .map(r => r.name));
  const need = ["alertId", "eventId", "keys", "place",
    "placeId", "type", "eventKey", "important", "hazard",
    "action", "prevAlertId", "scopeKind", "repushCount",
    "lastPushAt"];
  const missing = need.filter(c => !have.has(c));
  if (missing.length) {
    console.error("pending migration missing columns",
      missing.join(","));
    throw new Error("pending migration incomplete");
  }
  // One-time legacy migration: rows an older build wrote
  // to the Cache pending-list (pre-D1, or the old init-
  // failure fallback) move into D1, then the Cache copy
  // is deleted so the two stores cannot diverge again.
  // Strict reads/writes: any failure throws and init
  // retries instead of declaring ready over split state.
  bumpSubreq();
  const legacyRes = await caches.default.match(
    cacheKey("pending-list"));
  if (legacyRes) {
    const legacy = await legacyRes.json();
    if (!Array.isArray(legacy))
      throw new Error("pending legacy list corrupt");
    const now = Date.now();
    const rows = legacy.filter(x => x && x.alertId &&
      !x.ackedAt && x.expiresAt > now);
    if (rows.length) {
      bumpSubreq(rows.length);
      await ENV.DB.batch(rows.map(x => ENV.DB.prepare(
        "INSERT OR IGNORE INTO pending_alerts (alertId,key,title,body,sev,createdAt,expiresAt,ackedAt,repushCount,lastPushAt,eventId,keys,place,placeId,type,eventKey,important,hazard,action,prevAlertId,scopeKind)" +
        " VALUES (?,?,?,?,?,?,?,NULL,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        .bind(x.alertId, x.key || "", x.title || "",
          x.body || "", x.sev || 1, x.createdAt || now,
          x.expiresAt, x.repushCount || 0,
          x.lastPushAt || null, x.eventId || x.alertId,
          Array.isArray(x.keys) ? x.keys.join(",")
            : (x.keys || x.key || ""),
          x.place || "", x.placeId || "",
          x.type || "alert", x.eventKey || "",
          x.important ? 1 : 0, x.hazard || "",
          x.action || "", x.prevAlertId || "",
          x.scopeKind || "")));
    }
    bumpSubreq();
    await caches.default.delete(cacheKey("pending-list"));
  }
  pendingReady = true;
  return true;
}
const PENDING_SOFT_CAP = 20;
const PENDING_HARD_CAP = 50;
// Which rows to evict from an unacked list (any order): lowest
// severity, oldest first; sev3 only evicted past the hard cap.
function pendingEvictIds(rows) {
  const sorted = [...rows].sort((a, b) =>
    (a.sev || 1) - (b.sev || 1) || (a.createdAt || 0) - (b.createdAt || 0));
  const evict = [];
  let count = sorted.length;
  for (const r of sorted) {
    if (count <= PENDING_SOFT_CAP) break;
    // Cancel/update rows are never evicted: replaceEvent
    // already acked the old row in the same batch, so
    // evicting the replacement loses the cancel/update
    // outright (old tray stays to expiry). Exceeding
    // the cap beats losing a targeted row.
    if (r.action === "cancel" || r.action === "update")
      continue;
    if ((r.sev || 1) >= 3 && count <= PENDING_HARD_CAP) break;
    evict.push(r.alertId); count--;
  }
  return evict;
}
// Normalize any pending row (incl. pre-v3.87 rows with no eventId)
// to the full bundle shape the app dedupes on.
function normalizePendingRow(x) {
  const keys = cleanKeys(x.keys || x.key || "");
  return { ...x, key: x.key || keys[0] || "",
    eventId: x.eventId || x.alertId || "",
    keys: keys.join(","), dedupeKeys: keys,
    place: x.place || "", placeId: x.placeId || "",
    type: x.type || "alert", eventKey: x.eventKey || "",
    action: x.action || "",
    prevAlertId: x.prevAlertId || "",
    scopeKind: x.scopeKind || "",
    important: x.important ? 1 : 0,
    hazard: x.hazard || hazardFromKeys(keys.join(","),
      x.sev || 1, x.body || "") ||
      hazardForKey(x.key || keys[0], x.sev || 1, x.body || ""),
    nonNormal: !!(x.nonNormal || nonNormalKeys(keys.join(",")) ||
      plainNotifTitle(x.title) === "BMD warning") };
}
async function pendingStore(a) {
  const now = Date.now();
  const keys = cleanKeys(a.keys || a.key || "");
  const hazard = a.hazard || hazardFromKeys(keys.join(","),
    a.sev || 1, a.body || "") ||
    hazardForKey(a.key || keys[0], a.sev || 1, a.body || "");
  const row = { ...a, hazard,
    nonNormal: !!(a.nonNormal || nonNormalKeys(keys.join(",")) ||
      plainNotifTitle(a.title) === "BMD warning"),
    createdAt: a.createdAt || now,
    // Explicit source expiry wins (BMD CAP, TAF, route,
    // calendar) and is never capped here. FCM TTL is capped
    // separately at send time. Without source expiry, the
    // typed hazard policy sets expiry.
    expiresAt: Number.isFinite(a.expiresAt) && a.expiresAt > 0
      ? a.expiresAt
      : (a.createdAt || now) + hazardExpiryMs(hazard, a.sev || 1),
    repushCount: a.repushCount || 0, lastPushAt: a.lastPushAt || null,
    eventId: a.eventId || a.alertId || "", keys: keys.join(","),
    place: a.place || "", placeId: a.placeId || "",
    type: a.type || "alert", eventKey: a.eventKey || "",
    action: a.action || "",
    prevAlertId: a.prevAlertId || "",
    scopeKind: a.scopeKind || "",
    important: a.important ? 1 : 0 };
  delete row.replaceEvent;
  // A targeted update/cancel always replaces the old row
  // of its event, even if a caller forgot replaceEvent.
  const effectiveReplace = !!(a.replaceEvent ||
    row.action === "cancel" || row.action === "update");
  // Expired new row replaces nothing: return before the
  // replace batch acks the old row (ack-before-store loss
  // when e.g. a BMD Update arrives already expired).
  if (!pendingRowLive(row.expiresAt, now)) return false;
  if (await pendingInit().catch(() => false)) {
    // Atomic dedupe: the old SELECT-then-INSERT let two
    // concurrent stores of the same event (different alertIds)
    // both pass the dup check and both insert. One statement
    // now: insert only when no unacked row of this event exists
    // (INSERT OR IGNORE also covers the alertId primary key).
    // replaceEvent (Step 2 update/cancel): ack the old
    // rows of this event and insert the new row in ONE
    // batch, so a failed store never leaves the old row
    // acked with nothing replacing it (ack-before-store
    // lost the alert; store-before-ack was dedupe-blocked).
    const stmts = [
      ENV.DB.prepare("DELETE FROM pending_alerts WHERE expiresAt <= ?")
        .bind(now)];
    if (effectiveReplace && row.eventId)
      stmts.push(ENV.DB.prepare(
        "UPDATE pending_alerts SET ackedAt = ?" +
        " WHERE eventId = ? AND alertId <> ?" +
        " AND ackedAt IS NULL")
        .bind(now, row.eventId, row.alertId));
    else if (!row.action && row.eventId)
      // Danger returned after an undelivered cancel/update
      // of the same event: the fresh normal row supersedes
      // the targeted row. Keeping it would let a later
      // flush/repush cancel the fresh tray alert, and the
      // event dedupe below would report the cancel row as
      // this alert's pending guarantee.
      stmts.push(ENV.DB.prepare(
        "UPDATE pending_alerts SET ackedAt = ?" +
        " WHERE eventId = ? AND alertId <> ?" +
        " AND ackedAt IS NULL" +
        " AND action IN ('cancel','update')")
        .bind(now, row.eventId, row.alertId));
    stmts.push(ENV.DB.prepare(
        "INSERT OR IGNORE INTO pending_alerts (alertId,key,title,body,sev,createdAt,expiresAt,ackedAt,repushCount,lastPushAt,eventId,keys,place,placeId,type,eventKey,important,hazard,action,prevAlertId,scopeKind)" +
        " SELECT ?,?,?,?,?,?,?,NULL,?,?,?,?,?,?,?,?,?,?,?,?,?" +
        " WHERE NOT EXISTS (SELECT 1 FROM pending_alerts" +
        " WHERE eventId = ? AND ackedAt IS NULL AND expiresAt > ?)")
        .bind(row.alertId, row.key || "", row.title || "", row.body || "",
          row.sev || 1, row.createdAt, row.expiresAt,
          row.repushCount, row.lastPushAt, row.eventId, row.keys,
          row.place, row.placeId, row.type, row.eventKey,
          row.important, row.hazard, row.action,
          row.prevAlertId, row.scopeKind,
          row.eventId, now));
    bumpSubreq(stmts.length);
    await ENV.DB.batch(stmts);
    bumpSubreq();
    const r = await ENV.DB.prepare(
      "SELECT alertId, sev, createdAt, action FROM pending_alerts" +
      " WHERE ackedAt IS NULL").all();
    const evict = pendingEvictIds((r && r.results) || []);
    if (evict.length) {
      const ph = evict.map(() => "?").join(",");
      bumpSubreq();
      await ENV.DB.prepare(
        "DELETE FROM pending_alerts WHERE alertId IN (" + ph + ")")
        .bind(...evict).run();
    }
    if (evict.includes(row.alertId)) return false;
    // Truth check: kept means an unacked row for this event is
    // really stored (ours, or the concurrent winner's). A same-
    // alertId row that was already acked/expired must not read
    // as a successful store.
    bumpSubreq();
    const keptRow = await ENV.DB.prepare(
      "SELECT alertId FROM pending_alerts WHERE ackedAt IS NULL" +
      " AND expiresAt > ? AND (alertId = ?" +
      (effectiveReplace ? "" : " OR eventId = ?") + ") LIMIT 1")
      .bind(...(effectiveReplace
        ? [now, row.alertId] : [now, row.alertId, row.eventId]))
      .first().catch(() => null);
    return !!keptRow;
  }
  // D1 bound but init failed: fail closed (see
  // pendingFallbackAllowed), never split into Cache.
  if (!pendingFallbackAllowed(pendingDbBound())) {
    console.error("pending store blocked: D1 init failed");
    return false;
  }
  // Cache fallback (no D1 only): single kv list, same
  // eviction rule, serialized by the in-isolate mutex so
  // concurrent stores cannot both pass the dedupe check.
  return withKvMutex("pending-list", async () => {
    const list = (await cacheGet("pending-list").catch(() => null)) || [];
    if (!effectiveReplace && row.eventId && list.some(x =>
        x.expiresAt > now
        && x.eventId === row.eventId && !x.ackedAt &&
        x.action !== "cancel" && x.action !== "update"))
      return true;
    const kept = list.filter(x => x.expiresAt > now &&
      x.alertId !== row.alertId &&
      !(row.eventId &&
        (x.eventId || x.alertId) === row.eventId &&
        (effectiveReplace ||
          (!row.action &&
            (x.action === "cancel" ||
              x.action === "update")))));
    kept.push(row);
    const evict = new Set(pendingEvictIds(kept));
    await cachePut("pending-list",
      kept.filter(x => !evict.has(x.alertId)), 365 * 24 * 3600);
    return !evict.has(row.alertId);
  });
}
async function pendingRows() {
  const now = Date.now();
  if (await pendingInit().catch(() => false)) {
    bumpSubreq(2);
    await ENV.DB.prepare("DELETE FROM pending_alerts WHERE expiresAt <= ?")
      .bind(now).run();
    const r = await ENV.DB.prepare(
      "SELECT alertId,key,title,body,sev,createdAt,expiresAt,repushCount,lastPushAt,eventId,keys,place,placeId,type,eventKey,important,hazard,action,prevAlertId,scopeKind" +
      " FROM pending_alerts WHERE ackedAt IS NULL ORDER BY createdAt ASC")
      .all();
    return ((r && r.results) || []).map(normalizePendingRow);
  }
  if (!pendingFallbackAllowed(pendingDbBound()))
    throw new Error("pending D1 init failed");
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  return list.filter(x => x.expiresAt > now)
    .map(x => normalizePendingRow(
      { repushCount: 0, lastPushAt: null, ...x }));
}
async function pendingAck(alertId) {
  if (await pendingInit().catch(() => false)) {
    bumpSubreq();
    const r = await ENV.DB.prepare(
      "UPDATE pending_alerts SET ackedAt = ? WHERE alertId = ? AND ackedAt IS NULL")
      .bind(Date.now(), alertId).run();
    return !!(r && r.meta && r.meta.changes === 1);
  }
  if (!pendingFallbackAllowed(pendingDbBound()))
    throw new Error("pending D1 init failed");
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const kept = list.filter(x => x.alertId !== alertId);
  if (kept.length === list.length) return false;
  await cachePut("pending-list", kept, 365 * 24 * 3600);
  return true;
}
// Ack every unacked pending row of one event (handover journal /
// app ack by eventId). Returns how many rows were acked.
async function pendingAckByEvent(eventId, keepActions) {
  if (!eventId) return 0;
  if (await pendingInit().catch(() => false)) {
    bumpSubreq();
    const r = await ENV.DB.prepare(
      "UPDATE pending_alerts SET ackedAt = ?" +
      " WHERE eventId = ? AND ackedAt IS NULL" +
      // A phone ack of the shown alert must not ack a
      // newer undelivered cancel/update row of the same
      // event (event-wide ack lost the cancel).
      (keepActions
        ? " AND (action IS NULL OR action = '')" : ""))
      .bind(Date.now(), eventId).run();
    return (r && r.meta && r.meta.changes) || 0;
  }
  if (!pendingFallbackAllowed(pendingDbBound()))
    throw new Error("pending D1 init failed");
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const kept = list.filter(x =>
    (x.eventId || x.alertId) !== eventId ||
    (keepActions && (x.action === "cancel" ||
      x.action === "update")));
  if (kept.length !== list.length)
    await cachePut("pending-list", kept, 365 * 24 * 3600);
  return list.length - kept.length;
}

// ---- Step 2: UPDATE / CANCEL / all-clear ----
// Deploy order: app first, server second. An old app does
// not understand action=cancel/update (blank/duplicate).
// Active episodes per scope (primary / dual place /
// route / BMD), several at once: a fresh unrelated bundle
// must never erase an older episode's cancel. eventId is
// the stable identity: an UPDATE
// reuses it (new alertId per send), a CANCEL removes the
// tray alert on the phone and acks every pending row so
// nothing repushes a finished danger. Cancel needs the
// danger absent on 2 consecutive checks (flap guard);
// source failure never cancels (caller only sweeps on a
// successful check).
function step2Decision(activeKeys, activeSev, danger, clearStreak) {
  let any = false, dangerSev = 0, checkable = false;
  for (const k of activeKeys || []) {
    const key = String(k || "").trim();
    if (!key || key.startsWith("temp_") || key === "rain_stop" ||
        key === "route_departure" || key === "bmd_cap")
      continue;
    checkable = true;
    const sev = danger && danger[key];
    if (sev) { any = true; dangerSev = Math.max(dangerSev, sev); }
  }
  if (!checkable) return "";
  if (!any) return clearStreak >= 2 ? "cancel" : "";
  if (dangerSev && dangerSev !== activeSev) return "update";
  return "";
}
// AQI known only from a real value inside its TTL: a
// failed fetch (null, baseline fallback) or stale-served
// value older than one TTL is unknown, never "air clear"
// (bad_air must not cancel on a dead source).
function step2AqiKnown(aqi, status, ageMin, ttlMin) {
  if (aqi == null || !Number.isFinite(aqi) || aqi < 0)
    return false;
  if (ageMin != null && ageMin > ttlMin) return false;
  if (!status || status === "ok") return true;
  return ageMin != null && ageMin <= ttlMin;
}
// Previous AQI for crossing checks: legacy baselines have
// no aqiAt, so their baseline time bounds the value. An
// unknown-AQI rewrite must keep that original time, never
// refresh it (stale value would become immortal).
function step2PrevAqi(prev, now) {
  if (!prev || !Number.isFinite(prev.aqi)) return -1;
  const at = prev.aqiAt || prev.at || 0;
  return at && now - at <= 45 * 60 * 1000 &&
    now - at >= -5 * 60 * 1000 ? prev.aqi : -1;
}
// Lightning clear evidence: a real poll none, a recent
// poll none (throttled), or risk gated to 0 (no thunder /
// rain / gust signal at all; the 2-check flap guard still
// applies). Throttled after a strike, degraded, blocked
// or unconfigured stays unknown until expiry.
function step2LightningKnown(status) {
  return status === "alert" || status === "polled/none" ||
    status === "throttled:none" || status === "gated";
}
// Unknown guard, partial danger: an unknown key in the
// active bundle blocks downgrade/cancel while the known
// danger is below the active severity (lightning source
// dead + thunder sev2 must not downgrade a sev3 episode;
// the unknown key may still be sev3). Escalation above
// the active severity is never blocked.
function step2UnknownBlocks(activeKeys, activeSev, danger,
    unknown) {
  if (!unknown) return false;
  const has = k => unknown.has ? unknown.has(k)
    : unknown.includes(k);
  if (!(activeKeys || []).some(k => has(k))) return false;
  let dangerSev = 0;
  for (const k of activeKeys || [])
    dangerSev = Math.max(dangerSev, (danger && danger[k]) || 0);
  return dangerSev < (activeSev || 1);
}
// Tier-served source known only inside its TTL (rainbow
// rain, fog votes): degraded stale beyond TTL is unknown.
// Age beats status: an "ok" tier whose cache age exceeds
// the CURRENT ttl (ttl shrank when a hint appeared, e.g.
// Rainbow calm 30m -> hint 15m) is a ~40m-old nowcast
// reading as fresh, and must not cancel/downgrade rain.
function step2TierKnown(status, ageMin, ttlMin) {
  if (ageMin != null && ageMin > ttlMin) return false;
  if (!status || status === "ok") return true;
  return ageMin != null && ageMin <= ttlMin;
}
// Fog-clear evidence: a fresh tier alone is not enough if
// the visibility observation inside it is old (BMD SYNOP
// vis can be hours old beside a fresh cloud report).
function step2FogVisKnown(name, visM, visAt, status,
    ageMin, now) {
  if (!(visM >= 0) || status !== "ok") return false;
  const capMin = name === "google" ? 60 : 30;
  if (ageMin != null && ageMin > capMin) return false;
  if (visAt)
    return now - visAt <=
      (name === "bmd" ? 2 * 3600 : 45 * 60) * 1000 &&
      now - visAt >= -5 * 60 * 1000;
  // No observation time: only a just-fetched tier counts.
  return ageMin != null && ageMin <= 15;
}
// TAF clear evidence: the forecast itself must still be
// in its validity window; a stale-served TAF inside the
// tier stale window (30 min) still counts, an expired or
// unparseable one is unknown, never "fog gone".
function step2TafKnown(rawTaf, now, status, ageMin) {
  if (!rawTaf) return false;
  if (!(tafValidToMs(rawTaf, now) > now)) return false;
  if (!status || status === "ok") return true;
  return ageMin != null && ageMin <= 30;
}
// Update alertId carries event+scope: primary/dual/route
// updates with the same keys+sev in the same millisecond
// used to collide on the pending primary key and the
// second row silently never stored.
function step2UpdateAlertId(keys, sev, now, eventId, scopeKind) {
  return (keys || []).join("+") + "-" + sev + "-u" +
    now.toString(36) + "-" + hashStr(
      (scopeKind || "") + "|" + (eventId || ""));
}
function pendingRowLive(expiresAt, now) {
  return Number.isFinite(expiresAt) && expiresAt > now;
}
function activeKey(scope) { return "active/" + hashStr(scope); }
function activeEpisodes(rec) {
  if (!rec || rec.cleared) return [];
  if (Array.isArray(rec.episodes))
    return rec.episodes.filter(e => e && e.eventId);
  return rec.eventId ? [rec] : []; // legacy single record
}
async function activeGet(scope) {
  const eps = await activeList(scope);
  return eps.length ? eps[eps.length - 1] : null;
}
// Strict episode read: a cache/D1 error THROWS instead of
// reading as "no episodes". Mutating paths (put/clear/
// sweep/orphan cleanup) must use this: the lenient read
// turned one failed read into activePut/activeClear
// saving only the new/remaining subset, silently losing
// every other live episode (never cancelled). Lenient
// activeList stays for prevActive lookups, where blocking
// a fresh alert on a read error is the worse failure.
// (Cache-only no-D1 mode cannot distinguish error/absent;
// cacheGetStrict falls back to cacheGet there.)
async function activeListKeyStrict(key) {
  return activeEpisodes(await cacheGetStrict(key));
}
async function activeListStrict(scope) {
  return activeListKeyStrict(activeKey(scope));
}
async function activeList(scope) {
  return activeListStrict(scope).catch(() => []);
}
function activeKeepEpisodes(episodes, now) {
  const live = (episodes || []).filter(e => e && e.eventId &&
    (!e.expiresAt || e.expiresAt > now));
  // Never silently drop a live episode at a small cap:
  // a dropped episode is never cancelled. 32 is far above
  // any real scope (bundles + BMD warnings); log if hit.
  if (live.length > 32)
    console.error("active episodes over cap", live.length);
  return live.slice(-32);
}
async function activeSaveKey(key, episodes) {
  const now = Date.now();
  const kept = activeKeepEpisodes(episodes, now);
  const value = kept.length ? { episodes: kept }
    : { cleared: 1 };
  const ttl = kept.length ? Math.max(3600, Math.ceil(
    (Math.max(...kept.map(e => e.expiresAt || 0)) - now)
      / 1000) + 3600) : 60;
  // Strict + one retry + log + boolean: a swallowed save
  // failure left the old episode list in place, so the
  // next sweep re-sent the cancel/update (or a fresh
  // episode was never remembered and never cancelled).
  for (let i = 0; i < 2; i++) {
    try {
      await cachePut(key, value, ttl, true);
      return true;
    } catch (e) {
      if (i === 1) console.error("activeSave failed",
        String(e && e.message || e).slice(0, 120));
    }
  }
  return false;
}
async function activeSave(scope, episodes) {
  return activeSaveKey(activeKey(scope), episodes);
}
// Read-fail = safe abort (false), existing episodes
// preserved untouched; callers already treat false as
// retry/flag, never as success.
async function activePut(scope, rec) {
  let eps;
  try {
    eps = (await activeListStrict(scope))
      .filter(e => e.eventId !== rec.eventId);
  } catch { return false; }
  eps.push(rec);
  return activeSave(scope, eps);
}
async function activeClear(scope, eventId) {
  if (!eventId) return activeSave(scope, []);
  let eps;
  try { eps = await activeListStrict(scope); }
  catch { return false; }
  return activeSave(scope,
    eps.filter(e => e.eventId !== eventId));
}
// Scope orphan cleanup: when the primary place, route
// destination or a dual place changes/is removed, the old
// scope is never swept again and its tray episode lingered
// to expiry (days for long hazards). A persisted index of
// the current scope KEYS (activeKey hashes only, no
// coordinates) detects a scope that vanished; after a
// 10-min grace (GPS locKey jitter / toggling back revives
// the scope and cancels nothing) its live episodes get a
// targeted cancel. A key still current under ANY role
// (dual place became primary, same scope) is never an
// orphan, so another place's alert is never cancelled.
const ORPHAN_GRACE_MS = 10 * 60 * 1000;
function step2OrphanPlan(prev, cur, now) {
  const curKeys = new Set();
  const add = k => { if (k) curKeys.add(k); };
  add(cur && cur.primary); add(cur && cur.route);
  for (const k of Object.values((cur && cur.dual) || {}))
    add(k);
  const prevCur = (prev && prev.cur) || {};
  const orphans = [];
  const seenK = new Set();
  const keep = (k, kind, since) => {
    if (!k || curKeys.has(k) || seenK.has(k)) return;
    seenK.add(k);
    orphans.push({ k, kind: kind || "",
      since: since || now });
  };
  for (const o of (prev && prev.orphans) || [])
    if (o) keep(o.k, o.kind, o.since);
  keep(prevCur.primary, "primary", now);
  keep(prevCur.route, "route", now);
  for (const k of Object.values(prevCur.dual || {}))
    keep(k, "dual", now);
  const due = orphans.filter(o =>
    now - (o.since || now) >= ORPHAN_GRACE_MS);
  const changed = JSON.stringify(prevCur) !==
      JSON.stringify(cur || {}) ||
    JSON.stringify((prev && prev.orphans) || []) !==
      JSON.stringify(orphans);
  return { orphans, due, changed };
}
async function cleanupOrphanScopes(env, token, cur, now) {
  // Strict index read: an unreadable index must not be
  // overwritten (orphan tracking would be lost); throw
  // to the caller, which logs and continues the check.
  const prev = await cacheGetStrict("active-scope-index");
  const plan = step2OrphanPlan(prev, cur, now);
  let orphans = plan.orphans, acted = "";
  for (const o of plan.due) {
    let eps;
    try { eps = await activeListKeyStrict(o.k); }
    catch { continue; } // retry next check, index kept
    const kept = [];
    for (const ep of eps) {
      if (ep.expiresAt && ep.expiresAt <= now) continue;
      const r = await sendCancelPush(env, token, ep, now,
        ep.scopeKind || o.kind);
      if (r.ok || r.kept) acted = "cancelled";
      else kept.push(ep); // both legs failed: retry later
    }
    if (!await activeSaveKey(o.k, kept)) continue;
    if (!kept.length)
      orphans = orphans.filter(x => x.k !== o.k);
  }
  if (plan.changed || orphans.length !== plan.orphans.length)
    await cachePut("active-scope-index",
      { cur, orphans }, 30 * 24 * 3600, true);
  return acted || (orphans.length ? "pending" : "");
}
// Data-only cancel push + pending ack. The phone cancels
// the tray slot and tombstones the eventId.
async function sendCancelPush(env, token, active, now,
    scopeKind) {
  // Cancel row id is THE alertId everywhere (pending row,
  // push data, phone ack): acking the old alertId left
  // the cancel row unacked and repushing. replaceEvent
  // acks old rows atomically with storing this row.
  const cancelId = "cancel-" + hashStr(
    (scopeKind || active.scopeKind || "") + "|" +
    (active.eventId || "")) + "-" + now.toString(36);
  const kept = await pendingStore({
    alertId: cancelId, replaceEvent: true,
    eventId: active.eventId, key: (active.keys || [])[0] || "",
    keys: active.keys || [], place: active.place || "",
    placeId: active.placeId || "", hazard: active.hazard || "",
    title: "", body: "", sev: active.sev || 1,
    createdAt: now, action: "cancel",
    prevAlertId: active.alertId || "",
    scopeKind: scopeKind || active.scopeKind || "",
    expiresAt: Math.max(active.expiresAt || 0,
      now + 3600 * 1000),
    lastPushAt: token ? now : null }).catch(() => false);
  if (!token) return { ok: false, noToken: true, kept };
  const r = await sendPush(env, token, {
    ttlSec: 6 * 3600, priority: "HIGH",
    collapseKey: "cancel-" + hashStr(
      (scopeKind || active.scopeKind || "") + "|" +
      (active.eventId || "")),
    data: { type: "alert", action: "cancel",
      alertId: cancelId,
      prevAlertId: active.alertId || "",
      eventId: active.eventId || "",
      key: (active.keys || [])[0] || "",
      keys: (active.keys || []).join(","),
      place: active.place || "",
      placeId: active.placeId || "",
      scopeKind: scopeKind || active.scopeKind || "",
      hazard: active.hazard || "",
      sev: String(active.sev || 1),
      title: "", body: "",
      expiresAt: String(active.expiresAt || 0),
      ts: String(now) },
  }).catch(() => ({ ok: false }));
  return { ...r, kept };
}
// UPDATE push: same eventId, new alertId, replaces the
// tray slot in place. Escalation buzzes on the phone,
// de-escalation is silent (phone decides by active sev).
// Pending: old rows acked first so the update row stores.
async function sendUpdatePush(env, token, active, upd, now,
    scopeKind) {
  const alertId = step2UpdateAlertId(upd.keys || active.keys,
    upd.sev, now, active.eventId,
    scopeKind || active.scopeKind || active.placeId || "");
  const meta = { hazard: upd.hazard || active.hazard,
    createdAt: now, expiresAt: upd.expiresAt || active.expiresAt,
    nonNormal: !!active.nonNormal };
  const kept = await pendingStore({ alertId,
    replaceEvent: true,
    eventId: active.eventId, key: (upd.keys || active.keys)[0],
    keys: upd.keys || active.keys, place: active.place,
    placeId: active.placeId, hazard: meta.hazard,
    expiresAt: meta.expiresAt, title: upd.title, body: upd.body,
    sev: upd.sev, createdAt: now, action: "update",
    prevAlertId: active.alertId || "",
    scopeKind: scopeKind || active.scopeKind || "",
    lastPushAt: token ? now : null }).catch(() => false);
  let delivered = false;
  if (token) {
    const r = await sendPush(env, token, {
      title: upd.title, body: upd.body,
      // Always data-only: a notification track would post
      // under the new alertId beside the old slot. The app
      // replaces the recorded slot and buzzes on escalation.
      dataOnly: true,
      ttlSec: ttlSecUntil(meta.expiresAt, now),
      data: { type: "alert", action: "update", alertId,
        prevAlertId: active.alertId || "",
        scopeKind: scopeKind || active.scopeKind || "",
        ...eventData(active.eventId, upd.keys || active.keys,
          active.place, active.placeId, meta),
        sev: String(upd.sev), title: upd.title, body: upd.body,
        ts: String(now) },
      tag: (upd.keys || active.keys)[0],
    }).catch(() => ({ ok: false }));
    delivered = !!r.ok;
  }
  return { alertId, delivered, kept };
}
// Sweep one scope after a successful check. danger maps
// key -> current severity. Returns action taken or "".
async function step2Sweep(env, token, scope, danger, now,
    makeUpdate, opts) {
  const unknown = (opts && opts.unknown) || null;
  const exceptId = (opts && opts.exceptEventId) || null;
  const scopeKind = (opts && opts.scopeKind) || "";
  // Strict: a read failure throws to the caller's catch
  // and saves nothing, instead of sweeping an empty list
  // and (via a later put) losing the real episodes.
  let episodes = await activeListStrict(scope);
  if (!episodes.length) return "";
  let acted = "";
  const kept = [];
  for (const active of episodes) {
    if (active.expiresAt && active.expiresAt <= now) continue;
    if (exceptId && active.eventId === exceptId) {
      kept.push(active); continue;
    }
    const anyDanger = (active.keys || []).some(k =>
      danger && danger[k]);
    // Partial danger too: unknown key + known danger
    // below active sev blocks the downgrade/cancel;
    // clear streak does not advance on unknown data.
    if (step2UnknownBlocks(active.keys, active.sev,
        danger, unknown)) {
      kept.push(anyDanger && active.clear
        ? { ...active, clear: 0, updatedAt: now } : active);
      continue;
    }
    const clear = anyDanger ? 0 : (active.clear || 0) + 1;
    const decision = step2Decision(active.keys, active.sev,
      danger, clear);
    if (decision === "cancel") {
      const r = await sendCancelPush(env, token, active, now,
        scopeKind);
      if (r.ok || r.kept) { acted = "cancel"; continue; }
      // Push and pending both failed: keep the episode so
      // the next sweep retries the cancel.
      kept.push({ ...active, clear, updatedAt: now });
      continue;
    }
    if (decision === "update" && makeUpdate) {
      const upd = makeUpdate(active);
      if (upd) {
        const r = await sendUpdatePush(env, token, active,
          upd, now, scopeKind);
        if (r.delivered || r.kept) {
          kept.push({ ...active, alertId: r.alertId,
            sev: upd.sev, hazard: upd.hazard || active.hazard,
            title: upd.title, body: upd.body,
            expiresAt: upd.expiresAt || active.expiresAt,
            clear: 0, updatedAt: now });
          acted = "update";
        } else {
          // Neither leg landed: keep old sev so the next
          // sweep retries instead of believing it updated.
          kept.push({ ...active, clear: 0, updatedAt: now });
        }
        continue;
      }
    }
    kept.push(clear === (active.clear || 0) ? active
      : { ...active, clear, updatedAt: now });
  }
  const saved = await activeSave(scope, kept);
  return saved ? acted
    : (acted ? acted + ":save-failed" : "save-failed");
}
// Unacked repush (v4.16 early stages): sev3 at +1/+3/+10 min,
// sev2 at +2/+5 min, sev1 never. Claim-before-send (conditional
// UPDATE on the old repushCount) so overlapping crons cannot
// double-send; a failed send rolls the count back but keeps
// lastPushAt, spacing the retry >=90 s. Test pendings are never
// repushed (they exist to prove the no-push app-open flush).
function repushStage(sev, ageMs, action) {
  if (sev >= 3)
    return ageMs >= 10*60*1000 ? 3 : ageMs >= 3*60*1000 ? 2
      : ageMs >= 60*1000 ? 1 : 0;
  // Sev1 normal rows never repush, but a sev1 cancel/
  // update is targeted: without a repush retry a failed
  // first push left the old tray to expiry (app-open
  // flush was the only leg). Same stages as sev2.
  if (sev === 2 || action === "cancel" || action === "update")
    return ageMs >= 5*60*1000 ? 2 : ageMs >= 2*60*1000 ? 1 : 0;
  return 0;
}
async function pendingClaimRepush(alertId, from, to, now) {
  if (await pendingInit().catch(() => false)) {
    bumpSubreq();
    const r = await ENV.DB.prepare(
      "UPDATE pending_alerts SET repushCount = ?, lastPushAt = ?" +
      " WHERE alertId = ? AND ackedAt IS NULL" +
      " AND COALESCE(repushCount, 0) = ?")
      .bind(to, now, alertId, from).run();
    return !!(r && r.meta && r.meta.changes === 1);
  }
  if (!pendingFallbackAllowed(pendingDbBound()))
    throw new Error("pending D1 init failed");
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const x = list.find(v => v.alertId === alertId);
  if (!x || (x.repushCount || 0) !== from) return false;
  x.repushCount = to; x.lastPushAt = now;
  await cachePut("pending-list", list, 365 * 24 * 3600);
  return true;
}
async function pendingUnclaimRepush(alertId, claimed, backTo) {
  if (await pendingInit().catch(() => false)) {
    bumpSubreq();
    await ENV.DB.prepare(
      "UPDATE pending_alerts SET repushCount = ?" +
      " WHERE alertId = ? AND ackedAt IS NULL AND repushCount = ?")
      .bind(backTo, alertId, claimed).run();
    return;
  }
  if (!pendingFallbackAllowed(pendingDbBound()))
    throw new Error("pending D1 init failed");
  const list = (await cacheGet("pending-list").catch(() => null)) || [];
  const x = list.find(v => v.alertId === alertId);
  if (x && x.repushCount === claimed) {
    x.repushCount = backTo;
    await cachePut("pending-list", list, 365 * 24 * 3600);
  }
}
async function maybeRepushPending(env, maxSends) {
  const now = Date.now();
  const rows = await pendingRows().catch(() => []);
  if (!rows.length) return { repushed: 0 };
  const sync = await cacheGet("sync").catch(() => null);
  const token = syncToken(env, sync);
  if (!token) return { repushed: 0 };
  let n = 0;
  const cap = maxSends || 3;
  // Highest severity first, then oldest: if the per-invocation cap
  // or subrequest budget cuts this run short, sev3 went first and
  // the rest simply repush next minute (state is persisted).
  const ordered = [...rows].sort((a, b) =>
    (b.sev || 1) - (a.sev || 1) || (a.createdAt || 0) - (b.createdAt || 0));
  for (const row of ordered) {
    if (n >= cap || !optionalBudgetOk()) break;
    if ((row.sev || 1) < 2 && row.action !== "cancel" &&
        row.action !== "update") continue;
    if (row.key === "pending_test" ||
        row.key === "pending_delayed_test") continue;
    // v4.54: a normal weather row superseded by a newer
    // equal-or-higher-severity normal row is never repushed.
    if (supersededNormal(row, rows)) continue;
    const age = now - row.createdAt;
    // Stage reached by age; a late first check sends once and
    // jumps straight to that stage (no back-to-back duplicates).
    const stage = repushStage(row.sev, age, row.action);
    const done = row.repushCount || 0;
    if (!stage || done >= stage) continue;
    // Failed-repush spacing backs off by stage already done
    // (90s, 180s, 270s): a failing FCM path is not retried
    // at the flat 90s floor for the row's whole life.
    if (row.lastPushAt &&
        now - row.lastPushAt < 90*1000 * (done + 1)) continue;
    if (!(await pendingClaimRepush(row.alertId, done, stage, now)
        .catch(() => false))) continue;
    n++; // attempt counts toward the per-invocation cap
    const isCal = row.type === "calendar_reminder" ||
      row.type === "calendar_holiday";
    const r = await sendPush(env, token, {
      title: row.title, body: row.body,
      dataOnly: row.action === "update" ||
        row.action === "cancel",
      ttlSec: ttlSecUntil(row.expiresAt, now),
      data: isCal
        ? { type: row.type, alertId: row.alertId,
            eventId: row.eventId || row.alertId,
            eventKey: row.eventKey || "",
            sev: String(row.sev),
            important: row.important ? "1" : "0",
            title: row.title, body: row.body,
            hazard: row.hazard || "",
            nonNormal: row.nonNormal ? "1" : "0",
            createdAt: String(row.createdAt),
            expiresAt: String(row.expiresAt),
            ts: String(row.createdAt),
            repush: String(stage) }
        : { type: "alert", alertId: row.alertId,
            ...eventData(row.eventId || row.alertId,
              row.keys || row.key, row.place, row.placeId,
              { hazard: row.hazard, createdAt: row.createdAt,
                expiresAt: row.expiresAt,
                nonNormal: row.nonNormal }),
            sev: String(row.sev), title: row.title,
            body: row.body, ts: String(row.createdAt),
            action: row.action || "",
            prevAlertId: row.prevAlertId || "",
            scopeKind: row.scopeKind || "",
            repush: String(stage) },
      tag: isCal ? row.alertId : (row.key || "instaweather"),
    }).catch(() => ({ ok: false }));
    await recordDelivery(row.alertId, { key: row.key, sev: row.sev,
      createdAt: row.createdAt, sentAt: now, fcmOk: !!r.ok,
      repush: stage }).catch(() => {});
    if (!r.ok) await pendingUnclaimRepush(row.alertId, stage, done)
      .catch(() => {});
    // v4.93 dead token: stop this run at once (token is
    // CAS-cleared; unclaimed rows repush after a new token
    // syncs instead of storming the dead one every minute).
    if (r.deadToken) break;
  }
  return { repushed: n, deferred: ordered.length - n };
}
async function deviceAuthed(req, env) {
  const header = req.headers.get("x-app-secret") || "";
  // v4.14: APP_SECRET only (set by Asif in both workers and in
  // the app Safe field). The device token is never auth.
  return !!(env.APP_SECRET && safeEq(header, env.APP_SECRET));
}
// v4.54 notification rules: ONLY normal weather changes
// collapse to the latest; emergency (sev3 / BMD warning)
// carries a red dot at the very start of the title.
// Calendar/moon/other notifications are untouched.
function plainNotifTitle(t) {
  return String(t || "").replace(/^\u{1F534}\s*/u, "").trim();
}
function isNormalWeatherNotif(title, sev, hazard, key, keys, nonNormal) {
  if ((sev || 1) >= 3 || nonNormal || hazard === "bmd_warning" ||
      plainNotifTitle(title) === "BMD warning" ||
      nonNormalKeys(key) || nonNormalKeys(keys)) return false;
  const normal = ["thunderstorm_coming", "rain_coming",
    "rain_started", "rain_stopped", "fog_now", "fog_forecast",
    "strong_wind", "extreme_heat", "bad_air"];
  if (normal.includes(hazard) ||
      String(hazard || "").startsWith("temp_")) return true;
  if (["rain_start", "rain_now", "rain_stop", "fog", "fog_taf",
      "wind", "heat", "aqi", "temp_change", "temp_swing"]
      .includes(key)) return true;
  return plainNotifTitle(title) === "Weather suddenly changed" ||
    normal.includes(hazardFromText(title, ""));
}
function isEmergencyNotif(title, sev) {
  return (sev || 1) >= 3 || plainNotifTitle(title) === "BMD warning";
}
// A normal weather row is superseded only by a NEWER normal row
// of equal-or-higher severity: a later sev1 must never silently
// drop an undelivered sev2 (lower-severity supersede).
function supersededNormal(row, rows) {
  // Cancel/update rows are targeted at one event: never
  // superseded by a newer normal row (the old tray then
  // stayed to expiry), and never supersede another row.
  if (row.action === "cancel" || row.action === "update")
    return false;
  return isNormalWeatherNotif(row.title, row.sev, row.hazard,
      row.key, row.keys, row.nonNormal) &&
    rows.some(o =>
    o.alertId !== row.alertId &&
    o.action !== "cancel" && o.action !== "update" &&
    isNormalWeatherNotif(o.title, o.sev, o.hazard,
      o.key, o.keys, o.nonNormal) &&
    (o.sev || 1) >= (row.sev || 1) &&
    (o.createdAt || 0) > (row.createdAt || 0));
}
function emergencyDisplayTitle(title, sev) {
  if (!isEmergencyNotif(title, sev)) return title;
  const t = plainNotifTitle(title);
  return "\u{1F534} " + (t || "Emergency");
}
// POST /pending: app-open flush source. Auth = APP_SECRET.
async function pendingList(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  await materializeDelayedPending().catch(() => {});
  const allRows = await pendingRows();
  // v4.54: older normal weather rows are superseded by a newer
  // equal-or-higher-severity normal row — ack and drop them,
  // never deliver the stack, and never let a sev1 drop a sev2.
  const rows = [];
  for (const r of allRows) {
    if (supersededNormal(r, allRows)) {
      await pendingAck(r.alertId).catch(() => {});
      continue;
    }
    rows.push(r);
  }
  return json({ ok: true, pending: rows, count: rows.length });
}
// POST /pending-test: create a pending alert with NO push, so
// only the app-open flush can deliver it (Test page proof).
async function pendingTest(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  const now = Date.now();
  // v4.94 daily cap: authenticated loop must not evict real
  // pending alerts from the store.
  const dayKey = "pending-test-day/" +
    new Date(now + 6 * 3600000).toISOString().slice(0, 10);
  const capRec = await casKv(dayKey, cur => {
    const n = (cur && cur.n) || 0;
    if (n >= 20) return { abort: true, result: false };
    return { value: { n: n + 1 }, result: true };
  }, 2 * 86400).catch(() => null);
  if (!capRec || !capRec.result)
    return json({ ok: false, error: "daily pending-test cap" }, 429);
  const alertId = "pending-test-" + now.toString(36);
  await pendingStore({ alertId, eventId: alertId, key: "pending_test", hazard: "test",
    keys: ["pending_test"], sev: 2,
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
  // v4.94 CAS claim before wake: cron/DO/pending-list racing
  // must materialize+push exactly once.
  const claim = await casKv("pending-delayed", cur =>
    cur && cur.alertId === d.alertId && cur.dueAt === d.dueAt
      ? { value: { alertId: "", dueAt: 0 }, result: true }
      : { abort: true, result: false }, 3600).catch(() => null);
  if (!claim || !claim.result) return false;
  await pendingStore({ alertId: d.alertId, eventId: d.alertId,
    key: "pending_delayed_test", hazard: "test", keys: ["pending_delayed_test"], sev: 2,
    title: "Delayed pending test",
    body: "This pending alert was created on the server while your screen was locked. Screen on/unlock flush works.",
    createdAt: d.dueAt });
  // v3.64 delayed silent wake: data-only push (no notification
  // payload, no sound) so the app prefetches the pending alert
  // into its local queue while locked, sev1/2 held for the
  // screen-on instant. Same as real-alert FCM pre-delivery.
  try {
    const sync = await cacheGet("sync");
    const token = syncToken(ENV, sync);
    if (ENV && token) await sendPush(ENV, token, {
      data: { type: "pending_wake", alertId: d.alertId,
        eventId: d.alertId, ts: String(Date.now()) }, ttlSec: 1800 });
  } catch {}
  return true;
}


// POST /push-test-delayed (v3.89): device-auth, fixed template
// only, delayMin 2|10|30 or {cancel:true}. One active test,
// max 20 schedules/day. DO alarm (20s) + cron materialize:
// companion notification (system shows/sounds) + data copy
// type=push_test (app records delay; never BACKUP/Always-on).
async function pushTestDelayed(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env)))
    return json({ ok: false, error: "forbidden" }, 403);
  let body = {};
  try {
    const text = await req.text();
    if (text.length > 512) return json({ ok: false, error: "too large" }, 413);
    if (text) body = JSON.parse(text);
    if (!body || typeof body !== "object" || Array.isArray(body))
      return json({ ok: false, error: "bad json" }, 400);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  const delays = body.sequence === true ? [2, 10, 30]
    : [body.delayMin];
  if (body.cancel !== true &&
      !delays.every(d => [2, 10, 30].includes(d)))
    return json({ ok: false, error: "delayMin must be 2, 10 or 30" }, 400);
  // Same lock materializePushTest holds while sending: schedule/
  // cancel used to read-modify-write "push-tests" unlocked, so a
  // cancel racing a due-test send could be overwritten by the
  // sender's stale list (cancelled test resurrects) and a new
  // schedule could be lost the same way.
  let lock = null;
  for (let i = 0; i < 8 && !lock; i++) {
    lock = await claimLock("pushtest-lock", 120 * 1000)
      .catch(() => null);
    if (!lock) await new Promise(r => setTimeout(r, 250));
  }
  if (!lock)
    return json({ ok: false, error: "push test busy, retry" }, 409);
  try {
    const now = Date.now();
    let list = (await cacheGet("push-tests").catch(() => null)) || [];
    if (!Array.isArray(list)) list = [];
    list = list.filter(r => r && r.dueAt > now - 86400000);
    if (body.cancel === true) {
      list = list.map(r => r.status === "scheduled"
        ? { ...r, status: "cancelled", cancelledAt: now } : r);
      // Strict: a cancel that only landed in per-colo Cache
      // would resurrect from the D1 list on the next read.
      try { await cachePut("push-tests", list, 86400, true); }
      catch { return json({ ok: false,
        error: "cancel persist failed, retry" }, 503); }
      return json({ ok: true, cancelled: true });
    }
    const active = list.filter(r => r.status === "scheduled" && r.dueAt > now);
    if (active.length + delays.length > 3)
      return json({ ok: false,
        error: "max 3 tests scheduled, cancel first" }, 409);
    const dayKey = "push-test-day/" + dhakaDayKey(now);
    const dayClaim = await casKv(dayKey, cur => {
      const n = cur && Number.isFinite(cur.n) ? cur.n : 0;
      return n + delays.length <= 30
        ? { value: { n: n + delays.length }, result: true }
        : { abort: true, result: false };
    }, 2 * 86400).catch(() => null);
    if (!dayClaim || !dayClaim.result)
      return json({ ok: false, error: "daily test limit 30 reached" }, 429);
    const recs = delays.map(delayMin => ({
      testId: "pushtest-" + crypto.randomUUID(),
      scheduledAt: now, dueAt: now + delayMin * 60000,
      delayMin, status: "scheduled", attempts: 0 }));
    list.push(...recs);
    try { await cachePut("push-tests", list.slice(-10), 86400, true); }
    catch {
      // Refund the daily-cap claim: no test was scheduled, so
      // the schedule must not burn the day budget either.
      await casKv(dayKey, cur => {
        const n = cur && Number.isFinite(cur.n) ? cur.n : 0;
        return { value: { n: Math.max(0, n - delays.length) },
          result: true };
      }, 2 * 86400).catch(() => null);
      return json({ ok: false,
        error: "schedule persist failed, retry" }, 503);
    }
    await ensureHeartbeat(env).catch(() => {});
    return json({ ok: true, tests: recs.map(r => ({
        testId: r.testId, scheduledAt: now, dueAt: r.dueAt,
        delayMin: r.delayMin })),
      testId: recs[0].testId, scheduledAt: now,
      dueAt: recs[0].dueAt, delayMin: recs[0].delayMin });
  } finally { await releaseLock(lock).catch(() => {}); }
}
async function materializePushTest(env) {
  // Cron and the 20s DO alarm both call this: one lock winner
  // only, or the same due test can be sent twice.
  const lock = await claimLock("pushtest-lock", 120 * 1000)
    .catch(() => null);
  if (!lock) return false;
  try {
  return await withLockRenewal(lock, async () => {
  let list = (await cacheGet("push-tests").catch(() => null)) || [];
  if (!Array.isArray(list) || !list.length) return false;
  let changed = false, anyOk = false;
  for (let i = 0; i < list.length; i++) {
    const rec = list[i];
    // Crash after claim leaves "sending": recover after 5 min.
    const staleSending = rec && rec.status === "sending"
      && Date.now() - (rec.claimAt || 0) > 5 * 60 * 1000;
    if (!rec || (rec.status !== "scheduled" && !staleSending)
        || rec.dueAt > Date.now()
        || (rec.nextTryAt && rec.nextTryAt > Date.now()))
      continue;
    const sync0 = await cacheGet("sync").catch(() => null);
    if (!syncToken(env, sync0))
      continue; // no token: do not burn attempts
    const claim = { ...rec, status: "sending",
      attempts: (rec.attempts || 0) + 1, claimAt: Date.now() };
    list[i] = claim; changed = true;
    // Claim STRICTLY before send: a claim lost to per-colo Cache
    // fallback would let the next tick re-send the same test.
    // Persist failure = do not send, report not-ok.
    try { await cachePut("push-tests", list, 86400, true); }
    catch { return false; }
    const sync = await cacheGet("sync").catch(() => null);
    const token = syncToken(env, sync);
    const sentAt = Date.now();
    const title = "Server push test (" + rec.delayMin + " min)";
    const body = "TEST only. Delayed server push arrived. " +
      "Open Instaweather Test page for delay result.";
    const data = { type: "push_test", testId: rec.testId,
      alertId: rec.testId, companion: "1", sev: "1",
      title, body, dueAt: String(rec.dueAt), hazard: "test",
      createdAt: String(sentAt),
      expiresAt: String(sentAt + 30 * 60 * 1000),
      sentAt: String(sentAt), ts: String(sentAt) };
    let notifOk = false, dataOk = false, lastError = null;
    if (env && token) {
      const a = await sendPush(env, token, { title, body,
        data: { ...data, track: "notif" }, tag: rec.testId,
        priority: "HIGH", collapseKey: "push-test-notify-" + rec.delayMin,
        ttlSec: 1800 }).catch(e => ({ ok: false,
          error: String(e && e.message || e) }));
      notifOk = !!a.ok;
      if (!a.ok) lastError = "notif:" +
        (a.error || a.status || "failed");
      const b = await sendPush(env, token, { data,
        priority: "HIGH", collapseKey: "push-test-data-" + rec.delayMin,
        ttlSec: 1800 }).catch(e => ({ ok: false,
          error: String(e && e.message || e) }));
      dataOk = !!b.ok;
      if (!b.ok) lastError = (lastError ? lastError + " " : "") +
        "data:" + (b.error || b.status || "failed");
    }
    const ok = notifOk || dataOk;
    list[i] = { ...claim,
      status: ok ? "sent" : (claim.attempts >= 3 ? "failed" : "scheduled"),
      // Failed sends back off 2 min instead of retrying on
      // every 20s DO alarm / 1-min cron until attempts burn.
      nextTryAt: ok ? 0 : Date.now() + 2 * 60 * 1000,
      sentAt, notifOk, dataOk,
      lastError: ok ? null : String(lastError || "no token").slice(0, 120) };
    // Final status strict too: if it cannot persist, the record
    // stays "sending" and stale-recovery may re-send (same
    // testId, app dedupes) — report not-ok, never fake success.
    try { await cachePut("push-tests", list, 86400, true); }
    catch { return false; }
    anyOk = anyOk || ok;
  }
  return anyOk && !lock.lost;
  });
  } finally { await releaseLock(lock).catch(() => {}); }
}

// POST /ack: app confirms a control push. Auth x-app-secret must
// equal APP_SECRET (same check as /sync). Unknown/simulated/stale controlId is
// ignored with 200 so the app does not retry and real state is
// never faked; duplicate ack keeps the first ackedAt.
async function ack(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env))) // v4.92 auth before body
    return json({ ok: false, error: "forbidden" }, 403);
  let body;
  try {
    const text = await req.text();
    if (text.length > 2048) return json({ ok: false, error: "too large" }, 413);
    body = JSON.parse(text);
    if (!body || typeof body !== "object" || Array.isArray(body))
      return json({ ok: false, error: "bad json" }, 400);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  // Alert ack (v3.54 pending): app showed this alert, drop it
  // from the pending store. Same auth as control ack.
  if (body.type === "alert" &&
      ((typeof body.alertId === "string" && body.alertId.length > 0 &&
        body.alertId.length <= 200) ||
       (typeof body.eventId === "string" && body.eventId.length > 0 &&
        body.eventId.length <= 200))) {
    const stage = ["received","sound","stopped","shown"].includes(body.stage) ? body.stage : "shown";
    const ackId = body.alertId || body.eventId;
    // v4.92 monotonic stage: a late "received" must not erase
    // an earlier "shown".
    // v4.94: write ledger under BOTH alertId and eventId;
    // app acks by alertId, resolveEventId reads by eventId.
    // v4.95 ack error return 503: a persist failure is
    // never reported as acked (the app/sender must retry
    // or keep the pending copy), while a genuinely absent
    // pending row still acks ok below.
    let ackError = false;
    for (const lid of [body.alertId, body.eventId]) {
      if (typeof lid !== "string" || !lid || lid.length > 200)
        continue;
      const lr = await casKv("ackledger/" + lid, cur => {
        const rank = { received: 1, sound: 2, stopped: 3, shown: 4 };
        if (cur && (rank[cur.stage] || 0) >= (rank[stage] || 0))
          return { abort: true, result: cur.stage };
        return { value: { stage, at: Date.now() }, result: stage };
      }, 7 * 24 * 3600).catch(() => null);
      if (!lr || lr.conflict) ackError = true;
    }
    // Delivery ledger under BOTH ids (sender records by
    // alertId, repush/ack may name the eventId): updating
    // only one left the other record looking unacked.
    let dAck = true;
    for (const did of new Set([body.alertId, body.eventId]
        .filter(x => typeof x === "string" && x &&
          x.length <= 200))) {
      const okOne = await deliveryAck(did, stage,
        typeof body.ts === "number" ? body.ts : null)
        .then(() => true).catch(() => false);
      if (!okOne) dAck = false;
    }
    if (!dAck) ackError = true;
    let removed = false;
    if (stage !== "received") {
      if (body.alertId) {
        const r1 = await pendingAck(body.alertId)
          .then(v => ({ v })).catch(() => null);
        if (!r1) ackError = true; else removed = r1.v;
      }
      if (body.eventId) {
        // keepActions: acking the shown alert must not
        // ack a newer cancel/update row of this event.
        const r2 = await pendingAckByEvent(body.eventId, true)
          .then(v => ({ v })).catch(() => null);
        if (!r2) ackError = true;
        else removed = r2.v > 0 || removed;
      }
    }
    if (ackError)
      return json({ ok: false, acked: false,
        error: "ack persist failed, retry" }, 503);
    return json({ ok: true, acked: removed,
      alertId: body.alertId || null, eventId: body.eventId || null,
      stage });
  }
  const controlId = typeof body.controlId === "string" ? body.controlId : "";
  const type = body.type;
  if (!controlId || controlId.length > 128 ||
      (type !== "server_down" && type !== "server_ok"))
    return json({ ok: false, error: "bad control" }, 400);
  let acked = false, ackWriteNeeded = false;
  const { value, changed, error, conflict } =
    await updateControl(cur => {
    acked = false; ackWriteNeeded = false;
    if (!cur || cur.controlId !== controlId || cur.type !== type) return null;
    acked = true;
    if (cur.ackedAt) return null; // idempotent duplicate ack
    ackWriteNeeded = true;
    return { ...cur, ackedAt: Date.now() };
  });
  // v4.95 ack error return 503: a DB read/write error or
  // lost CAS race is NOT an unknown control; reporting
  // ignored/200 lost the ack and burned resends.
  if (error || conflict)
    return json({ ok: false, acked: false,
      error: "ack persist failed, retry" }, 503);
  if (!acked) return json({ ok: true, acked: false, ignored: true });
  if (ackWriteNeeded && !changed)
    return json({ ok: false, acked: false,
      error: "ack persist failed, retry" }, 503);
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
  // v4.93: no live token (dead one CAS-cleared) = no claim
  // burn every minute; check before claiming.
  const syncPre = await cacheGet("sync").catch(() => null);
  if (!syncToken(env, syncPre)) return { resent: false };
  // Atomic claim: only one of main/watchdog resends this control.
  let claimed = null;
  const { changed } = await updateControl(c => {
    claimed = null;
    if (!c || c.controlId !== cur.controlId || c.ackedAt) return null;
    if ((c.attempts || 0) < 1 || (c.attempts || 0) > CONTROL_MAX_RESENDS)
      return null;
    if (!controlRetryDue(c, now)) return null;
    if (now - (c.lastSentAt || 0) < CONTROL_RESEND_AFTER_MS) return null;
    if (now - (c.lastAttemptAt || 0) < 60000) return null;
    claimed = { ...c, lastAttemptAt: now };
    return claimed;
  });
  if (!changed || !claimed) return { resent: false };
  const token = syncToken(env, syncPre);
  if (!token) return { resent: false };
  const r = await sendControlPush(env, token, claimed);
  if (!r.ok) await recordControlFailed(claimed.controlId)
    .catch(() => {});
  const recorded = r.ok
    ? await recordControlSent(claimed.controlId) : false;
  return { resent: !!r.ok && recorded, sent: !!r.ok,
    persistFailed: !!r.ok && !recorded,
    controlId: claimed.controlId };
}

async function sync(req, env) {
  if (!(await deviceAuthed(req, env))) // v4.92 auth before body
    return json({ ok: false, error: "forbidden" }, 403);
  let body;
  try {
    const text = await req.text();
    if (text.length > 8192) return json({ ok: false, error: "too large" }, 413);
    body = JSON.parse(text);
    if (!body || typeof body !== "object" || Array.isArray(body))
      return json({ ok: false, error: "bad json" }, 400);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  const now = Date.now();
  // Token cap + shape: an oversized/whitespace token is rejected,
  // never stored (it would bloat every sync read and can never
  // be a real FCM registration token).
  if (body.token !== undefined &&
      (typeof body.token !== "string" || body.token.length < 20 ||
       body.token.length > 4096 || /\s/.test(body.token)))
    return json({ ok: false, accepted: false, error: "bad token" }, 400);
  // Optional client version guard: a future version would poison
  // the stored record so every real sync looks stale.
  // Only the explicit syncVersion field: an unrelated
  // updatedAt in the body must not become a version guard.
  // v4.92: app sends ts (its send time), not syncVersion; use
  // it as the version so a delayed stale sync cannot overwrite
  // a newer token/place/route.
  const syncVersionRaw = body.syncVersion ??
    (num(body.ts) > 0 ? body.ts : undefined);
  let syncVersion = null;
  if (syncVersionRaw !== undefined) {
    syncVersion = num(syncVersionRaw);
    if (syncVersion == null || syncVersion < 0)
      return json({ ok: false, accepted: false,
        error: "bad sync version" }, 400);
    // Clock skew >5min must not break sync: clamp a future
    // version to server now instead of rejecting the sync.
    syncVersion = Math.min(now, Math.round(syncVersion));
  }
  // Places: present-but-invalid is rejected, not silently
  // dropped (a dropped saved place looks like a successful sync
  // that lost the place). Absent preserves stored places.
  const placesRaw = body.places ?? body.dualPlaces ?? body.savedPlaces;
  let placesGiven = null;
  if (placesRaw !== undefined) {
    if (!Array.isArray(placesRaw) || placesRaw.length > 2 ||
        placesRaw.some(pl => !cleanPlace(pl, 0)))
      return json({ ok: false, accepted: false,
        error: "bad places" }, 400);
    placesGiven = cleanPlaces(placesRaw) || [];
  }
  // Route: absent preserves, explicit null clears, an object /
  // routeLat+routeLon replaces. A present-but-invalid route is
  // REJECTED — it used to silently clear the stored route and
  // still ack ok, so route alerts stopped without any error.
  const routeGiven = body.route !== undefined ||
    body.routeLat !== undefined || body.routeLon !== undefined;
  let routeGivenValue = null;
  if (body.route !== undefined && body.route !== null) {
    const r = body.route;
    if (!r || typeof r !== "object" ||
        !validLatLon(num(r.lat), num(r.lon)))
      return json({ ok: false, accepted: false,
        error: "bad route" }, 400);
    routeGivenValue = { lat: num(r.lat), lon: num(r.lon),
      name: String(r.name || "destination").slice(0, 80) };
  } else if (body.routeLat !== undefined ||
      body.routeLon !== undefined) {
    if (!validLatLon(num(body.routeLat), num(body.routeLon)))
      return json({ ok: false, accepted: false,
        error: "bad route" }, 400);
    routeGivenValue = { lat: num(body.routeLat),
      lon: num(body.routeLon),
      name: String(body.routeName || "destination").slice(0, 80) };
  }
  const rObj = body.route && typeof body.route === "object"
    ? body.route : null;
  const depRaw = body.departure ?? body.departureMs ??
    (rObj ? rObj.departure ?? rObj.departureMs : undefined);
  let departureGiven = null;
  if (depRaw !== undefined && depRaw !== null) {
    departureGiven = typeof depRaw === "number" ? depRaw
      : typeof depRaw === "string" ? Date.parse(depRaw) : NaN;
    if (!Number.isFinite(departureGiven) || departureGiven < 0 ||
        departureGiven > now + 30 * 24 * 3600 * 1000)
      return json({ ok: false, accepted: false,
        error: "bad departure" }, 400);
    departureGiven = Math.round(departureGiven);
  }
  const locOffRaw = body.locationOff ?? body.location_off ?? body.gpsOff;
  if (locOffRaw !== undefined && typeof locOffRaw !== "boolean")
    return json({ ok: false, accepted: false,
      error: "bad locationOff" }, 400);
  let latGiven = num(body.lat), lonGiven = num(body.lon);
  // Atomic read-modify-write (casKv): the record is rebuilt from
  // the CURRENT stored value inside the CAS, so two concurrent
  // syncs cannot merge against a stale snapshot and lose each
  // other's preserved fields (places/route/token).
  let saved;
  try {
    saved = await casKv("sync", cur => {
      const prev = cur || {};
      if (syncVersion != null && prev.syncVersion != null &&
          syncVersion < prev.syncVersion)
        return { abort: true, result: { ok: false, stale: true,
          syncVersion: prev.syncVersion } };
      const places = placesGiven !== null ? placesGiven
        : (Array.isArray(prev.places) ? prev.places : []);
      let lat = latGiven, lon = lonGiven;
      if (!validLatLon(lat, lon) && places.length) {
        lat = places[0].lat; lon = places[0].lon;
      }
      if (!validLatLon(lat, lon))
        return { abort: true, result: { ok: false,
          error: "bad lat/lon" } };
      // Never bake the DEVICE_TOKEN env fallback into the
      // sync record: a later env rotation would lose to the
      // stale baked copy forever. Fallback stays env-only.
      let token = typeof body.token === "string" && body.token
        ? body.token : (prev.token || null);
      // v4.93 stale sync token: the known-dead token is
      // never resurrected by /sync; the response tells the
      // app to re-register. A different token clears this.
      // v4.95 tokenless sync preserve dead marker: a sync
      // with no token (or the dead one) keeps the marker
      // in the rebuilt record. The old code dropped it
      // whenever the resulting token was null, so the
      // DEVICE_TOKEN fallback resurrected the dead token
      // on the very next send.
      const tokenDead = !!(tokenDeadActive(prev, now) &&
        (!token || tokenHashPure(token) === prev.tokenDeadHash));
      if (tokenDead) token = null;
      const route = routeGiven ? routeGivenValue
        : (prev.route || null);
      let departure = departureGiven !== null ? departureGiven
        : routeGiven ? 0 : (prev.departure || 0);
      if (!route) departure = 0;
      const locationOff = locOffRaw === undefined
        ? !!prev.locationOff : locOffRaw === true;
      const name = typeof body.name === "string" && body.name.trim()
        ? body.name.slice(0, 80)
        : (prev.name || (places[0] && places[0].name) || DEFAULT_NAME);
      const routeSame = JSON.stringify(prev.route || null) ===
        JSON.stringify(route) && (prev.departure || 0) === departure;
      const record = { lat, lon, name, token, route, departure,
        places, locationOff,
        ...(tokenDead ? { tokenDeadAt: prev.tokenDeadAt || now,
          tokenDeadHash: prev.tokenDeadHash } : {}),
        routeSetAt: route
          ? (routeSame && prev.routeSetAt ? prev.routeSetAt : now) : 0,
        syncVersion: syncVersion != null ? syncVersion
          : (prev.syncVersion ?? null),
        at: now };
      return { value: record,
        result: { ok: true, record, tokenDead } };
    }, 30 * 24 * 3600);
  } catch {
    return json({ ok: false, accepted: false,
      error: "sync persist failed, retry" }, 503);
  }
  if (saved.conflict)
    return json({ ok: false, accepted: false,
      error: "sync conflict, retry" }, 409);
  if (!saved.result || !saved.result.ok) {
    const stale = !!(saved.result && saved.result.stale);
    return json({ ok: false, accepted: false, stale,
      syncVersion: saved.result ? saved.result.syncVersion ?? null : null,
      error: stale ? "stale sync" :
        (saved.result && saved.result.error) || "bad sync" },
      stale ? 409 : 400);
  }
  const rec = saved.result.record;
  const { places, name, locationOff, route, departure } = rec;

  // Optional epoch/state: only a NEWER epoch moves the stored
  // state; a stale one is ignored but never rejects the sync.
  let ho = await cacheGet("handover").catch(() => null);
  const epoch = parseEpoch(body.epoch ?? body.stateEpoch);
  const state = cleanState(body.state ?? body.mode);
  if (epoch != null && state && (!ho || epoch > (ho.epoch ?? -1))) {
    const r = await casKv("handover", cur =>
      !cur || epoch > (cur.epoch ?? -1)
        ? { value: { ...(cur || {}), epoch, state,
              stateAt: Date.now() }, result: true }
        : { abort: true, result: false },
      30 * 24 * 3600).catch(() => null);
    if (r && r.value) ho = r.value;
  }
  // v3.87 app sends outage journal inside /sync on RECOVERING
  // and waits for journalAckEpoch before NORMAL. The journal is
  // acked ONLY when handover fully accepted it — a partial or
  // stale handover must keep the app in RECOVERING/retry, never
  // ack it into NORMAL with suppression state missing.
  let journalAckEpoch = null, journalError = null;
  if (Array.isArray(body.journal) && body.journal.length) {
    const jEpoch = parseEpoch(body.journalEpoch ?? body.epoch);
    if (jEpoch == null) journalError = "bad journal epoch";
    else {
      try {
        const hr = await handover(new Request(
          "https://instaweather.invalid/handover",
          { method: "POST",
            headers: { "x-app-secret": req.headers.get("x-app-secret") || "" }, // v4.94 was undefined var: journal always failed
            body: JSON.stringify({ ...body, epoch: jEpoch }) }), env);
        const hj = await hr.json().catch(() => null);
        if (hj && hj.ok && hj.accepted === true)
          journalAckEpoch = jEpoch;
        else journalError = (hj && (hj.error ||
          (hj.stale ? "stale journal" : "journal not accepted"))) ||
          "journal not accepted";
      } catch (e) {
        journalError = String(e && e.message || e).slice(0, 80);
      }
    }
  }
  return json({ ok: true, accepted: true,
    tokenDead: !!(saved.result && saved.result.tokenDead),
    syncVersion: rec.syncVersion ?? null,
    journalAckEpoch, journalAck: journalAckEpoch != null,
    journalError,
    places: places.map(pl => ({ id: pl.id, name: pl.name })),
    place: name, locationOff,
    route: route ? { name: route.name, departure } : null,
    state: (ho && ho.state) || "NORMAL",
    epoch: ho && ho.epoch != null ? ho.epoch : null });
}

// ---------------- handover journal (v3.87) ----------------
// POST /handover (alias /handover-journal), device auth. On
// recovery the app sends what it fired locally during the outage
// and WAITS for this ack before returning to NORMAL:
//   {epoch, state?, outageStartedAt?, outageEndedAt?,
//    alerts:[{eventId, alertId?, key, keys, sev, place, placeId,
//             lat?, lon?, firedAt}],
//    quota:{rainbow:{used}, xweather:{used}, ...}}
// Aliases: alerts|firedAlerts|journal|entries, quota|quotaUsed
// (flat rainbowUsed/xweatherUsed also read), firedAt|ts|at.
// Effect: every fired key is written into the server dedupe
// window for its place (remaining window from firedAt), and any
// unacked pending of the same event / same key+place at <= sev is
// acked — the server does not re-fire the same sev3. App quota is
// recorded for diagnostics only, never merged into the server
// ledger (caps are server-share; merging would double-count).
// Epoch: stale (< stored) ignored with a 200 ack-shaped reply so
// the app never hangs; equal = idempotent retry, merged again;
// newer = accepted and stored. Missing/invalid epoch = 400.
function cleanQuota(raw) {
  const out = {};
  if (!raw || typeof raw !== "object") return out;
  for (const [k, v] of Object.entries(raw).slice(0, 12)) {
    const name = slugId(k, "");
    if (!name) continue;
    if (typeof v === "number" && Number.isFinite(v) && v >= 0)
      out[name] = { used: Math.round(v) };
    else if (v && typeof v === "object") {
      const used = num(v.used ?? v.count ?? v.calls);
      if (used != null && used >= 0) {
        out[name] = { used: Math.round(used) };
        const cap = num(v.cap);
        if (cap != null && cap > 0) out[name].cap = Math.round(cap);
      }
    }
  }
  return out;
}
async function handover(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env))) // v4.92 auth before body
    return json({ ok: false, error: "forbidden" }, 403);
  let body;
  try {
    const text = await req.text();
    if (text.length > 32768) return json({ ok: false, error: "too large" }, 413);
    body = JSON.parse(text);
    if (!body || typeof body !== "object" || Array.isArray(body))
      return json({ ok: false, error: "bad json" }, 400);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  const epoch = parseEpoch(body.epoch ?? body.stateEpoch ??
    body.handoverEpoch);
  if (epoch == null) return json({ ok: false, error: "bad epoch" }, 400);
  const now = Date.now();
  // Local subrequest-budget mark (fetch path; the scheduled
  // window in optionalBudgetOk is not this invocation's count).
  const budgetStart = subreqUsed;
  const stored = await cacheGet("handover").catch(() => null);
  if (stored && epoch < (stored.epoch ?? -1)) {
    return json({ ok: true, ack: true, type: "handover_ack",
      accepted: false, stale: true, epoch: stored.epoch,
      state: stored.state || "NORMAL",
      serverState: stored.state || "NORMAL",
      lastHandoverAt: stored.lastHandoverAt || null,
      suppressed: [], suppressedCount: 0, suppressedPending: 0 });
  }
  const sync = await cacheGet("sync").catch(() => null);
  const places = sync && Array.isArray(sync.places) ? sync.places : [];
  const _pll = syncLatLonPure(sync, env.LAT, env.LON);
  const primaryLoc = locKeyOf(_pll.lat, _pll.lon);
  const primaryName = (sync && sync.name) || env.PLACE_NAME || DEFAULT_NAME;
  // v4.92: primary pending rows carry this placeId; journal
  // entries for the primary place must resolve to it or their
  // pending ack never matches and the alert can buzz again.
  const primaryPlace = places.find(pl =>
    locKeyOf(pl.lat, pl.lon) === primaryLoc) || null;
  const primaryPlaceId = primaryPlace ? primaryPlace.id
    : slugId(primaryName, "primary");
  const rawAlerts = body.alerts ?? body.firedAlerts ?? body.journal ??
    body.entries ?? [];
  const alertsIn = Array.isArray(rawAlerts) ? rawAlerts.slice(0, 100) : [];
  const suppressed = [], journal = [];
  // Partial processing (budget exhausted, a dedupe/pending write
  // failed, entries truncated) is reported accepted:false with
  // ack:false so the app retries instead of returning to NORMAL
  // while suppression state is missing. Only keys whose dedupe
  // write actually succeeded (or was already covered) are ever
  // listed in `suppressed`.
  const partialReasons = [];
  if (Array.isArray(rawAlerts) && rawAlerts.length > 100)
    partialReasons.push("truncated");
  if (!Array.isArray(rawAlerts)) partialReasons.push("bad-alerts");
  let suppressedPending = 0, droppedInvalid = 0;
  const ackedIds = new Set(); // one pendingAck per row, however
  // many journal entries match it
  let keyOps = 0; // dedupe-key budget: 100 alerts x 12 keys
  // would blow the per-invocation subrequest cap many times over
  let pending = [];
  try { pending = await pendingRows(); }
  catch { partialReasons.push("pending-read-failed"); }
  for (const a of alertsIn) {
    if (!a || typeof a !== "object") { droppedInvalid++; continue; }
    const keys = cleanKeys(a.keys ?? a.dedupeKeys ?? a.key ?? "");
    if (!keys.length) { droppedInvalid++; continue; }
    const sev = Math.min(3, Math.max(1,
      Math.round(num(a.sev ?? a.severity) ?? 3)));
    const firedAtRaw = num(a.firedAt ?? a.ts ?? a.at);
    const firedAt = firedAtRaw && firedAtRaw > 0 &&
      firedAtRaw <= now + 5 * 60 * 1000 ? Math.round(firedAtRaw) : now;
    const eventId = typeof a.eventId === "string" && a.eventId
      ? a.eventId.slice(0, 200) : null;
    const alertId = typeof a.alertId === "string" && a.alertId
      ? a.alertId.slice(0, 200) : null;
    // Resolve which place's dedupe window this fired at.
    let loc = primaryLoc, placeName = primaryName,
      placeId = primaryPlaceId;
    const aLat = num(a.lat), aLon = num(a.lon);
    const match = places.find(p =>
      (a.placeId && p.id === slugId(a.placeId, "")) ||
      (a.place && (p.name.toLowerCase() ===
          String(a.place).trim().toLowerCase() ||
        String(a.place).trim().toLowerCase()
          .startsWith(p.name.toLowerCase()))) ||
      (a.detail && String(a.detail).trim().toLowerCase()
          .startsWith(p.name.toLowerCase())) ||
      (validLatLon(aLat, aLon)
        && locKeyOf(p.lat, p.lon) === locKeyOf(aLat, aLon)));
    if (match) {
      loc = locKeyOf(match.lat, match.lon);
      placeName = match.name; placeId = match.id;
    } else if (validLatLon(aLat, aLon)) {
      loc = locKeyOf(aLat, aLon);
      placeName = String(a.place || primaryName).slice(0, 80);
      placeId = slugId(a.placeId || "", "");
    } else if (a.place || a.placeId) {
      placeName = String(a.place || primaryName).slice(0, 80);
      placeId = slugId(a.placeId || "", "");
    }
    // Dedupe suppression for the remaining window of each key,
    // written atomically (casKv merge: extend, never shorten,
    // keep the higher severity). A key is claimed suppressed
    // only after its write succeeded or an existing record
    // already covers it.
    for (const key of keys) {
      const remainSec = dedupeWindowSec(key) -
        Math.floor((now - firedAt) / 1000);
      if (remainSec <= 0) continue; // window already over
      if (keyOps >= 24 ||
          subreqUsed - budgetStart >= SUBREQ_OPTIONAL_BUDGET) {
        if (!partialReasons.includes("budget"))
          partialReasons.push("budget");
        break;
      }
      keyOps++;
      const seenKey = "alert/" + loc + "/" + key;
      try {
        const r = await casKv(seenKey, seen => {
          if (seen && (seen.sev || 0) >= sev &&
              (seen.at || 0) >= firedAt)
            return { abort: true, result: "covered" };
          const at = Math.max(firedAt, (seen && seen.at) || 0);
          const ttlSec = dedupeWindowSec(key) -
            Math.floor((now - at) / 1000);
          if (ttlSec <= 0) return { abort: true, result: "expired" };
          return { value: { sev: Math.max(sev, (seen && seen.sev) || 0),
              at, via: "handover", eventId },
            ttlSec, result: "written" };
        }, dedupeWindowSec(key));
        if (r.conflict) throw new Error("dedupe conflict");
        if (r.result === "written" || r.result === "covered")
          suppressed.push(key);
      } catch {
        if (!partialReasons.includes("dedupe-write-failed"))
          partialReasons.push("dedupe-write-failed");
      }
    }
    // Ack matching unacked pending so repush/flush cannot re-fire
    // what the phone already showed (same event, or same
    // key+place at no higher severity).
    for (const row of pending) {
      // Cancel/update rows are targeted: a journal entry
      // for the shown alert must never ack them away.
      if (row.action === "cancel" ||
          row.action === "update") continue;
      const sameEvent = (eventId && row.eventId === eventId) ||
        (alertId && row.alertId === alertId);
      const rowKeys = cleanKeys(row.keys || row.key);
      // Same key+place ack only for a pending created at or
      // before the journal alert fired (+5 min slack): an old
      // journal entry must not cancel a fresh pending.
      // Both placeIds must be present and equal: a missing id on
      // either side used to match ANY place, so one place's
      // journal could ack another place's pending. Same-event
      // matching above is unaffected.
      const sameKeyPlace = (row.sev || 1) <= sev &&
        rowKeys.some(k => keys.includes(k)) &&
        !!row.placeId && !!placeId && row.placeId === placeId &&
        (row.createdAt || 0) <= firedAt + 5 * 60 * 1000;
      if (!sameEvent && !sameKeyPlace) continue;
      if (ackedIds.has(row.alertId)) continue;
      // Only a successful ack counts (and is remembered); a
      // failed ack is partial and a later entry may retry it.
      if (await pendingAck(row.alertId).catch(() => false)) {
        ackedIds.add(row.alertId);
        suppressedPending++;
      } else if (!partialReasons.includes("pending-ack-failed"))
        partialReasons.push("pending-ack-failed");
    }
    journal.push({ eventId, alertId, key: keys[0], keys, sev,
      place: placeName, placeId, firedAt });
  }
  if (droppedInvalid > 0 &&
      !partialReasons.includes("invalid-entries"))
    partialReasons.push("invalid-entries");
  if (partialReasons.length) {
    // Do not advance/store the epoch record on a partial
    // handover: the retry (same epoch) must reprocess fully.
    // Suppression writes above are idempotent on retry.
    return json({ ok: false, ack: false, type: "handover_ack",
      accepted: false, partial: true, partialReasons,
      droppedInvalid, stale: false, epoch,
      state: (stored && stored.state) || "NORMAL",
      serverState: (stored && stored.state) || "NORMAL",
      suppressed: [...new Set(suppressed)],
      suppressedCount: suppressed.length, suppressedPending,
      error: "handover partial: " + partialReasons.join(",") }, 503);
  }
  const quota = cleanQuota(body.quota ?? body.quotaUsed);
  if (num(body.rainbowUsed) != null)
    quota.rainbow = { used: Math.round(num(body.rainbowUsed)) };
  if (num(body.xweatherUsed) != null)
    quota.xweather = { used: Math.round(num(body.xweatherUsed)) };
  const state = cleanState(body.state ?? body.mode) || "NORMAL";
  const record = { epoch, state, lastHandoverAt: now,
    outageStartedAt: num(body.outageStartedAt ?? body.startedAt) || null,
    outageEndedAt: num(body.outageEndedAt ?? body.endedAt) || now,
    alerts: journal.slice(-50), quota,
    suppressedCount: suppressed.length, suppressedPending };
  // Strict + atomic epoch guard: acking an unpersisted handover
  // would let the app return to NORMAL while the server kept no
  // suppression state, and a concurrent newer-epoch handover
  // must not be overwritten by this older one finishing late
  // (its suppression keys above are already written and harmless;
  // the reply then reports stale so the app follows the newer
  // epoch). casKv throws on D1 error, like the old strict put.
  const saved = await casKv("handover", cur =>
    !cur || epoch >= (cur.epoch ?? -1)
      ? { value: record, result: true }
      : { abort: true, result: false },
    30 * 24 * 3600);
  if (saved.conflict) throw new Error("handover state conflict");
  if (!saved.result) {
    const cur = saved.value || {};
    return json({ ok: true, ack: true, type: "handover_ack",
      accepted: false, stale: true, epoch: cur.epoch,
      state: cur.state || "NORMAL",
      serverState: cur.state || "NORMAL",
      lastHandoverAt: cur.lastHandoverAt || null,
      suppressed: [...new Set(suppressed)],
      suppressedCount: suppressed.length, suppressedPending });
  }
  return json({ ok: true, ack: true, type: "handover_ack",
    accepted: true, stale: false, epoch, state,
    serverState: state, lastHandoverAt: now,
    suppressed: [...new Set(suppressed)],
    suppressedCount: suppressed.length, suppressedPending,
    droppedInvalid,
    alertCount: journal.length, quotaRecorded: quota });
}

// ---------------- main check (cron, every 5 min) ----------------

async function runCheck(env, fast) {
  const now = Date.now();
  const sync = await cacheGet("sync");
  const _ll = syncLatLonPure(sync, env.LAT, env.LON);
  const lat = _ll.lat, lon = _ll.lon;
  const place = (sync && sync.name) || env.PLACE_NAME || DEFAULT_NAME;
  const token = syncToken(env, sync);
  const locKey = lat.toFixed(3) + "," + lon.toFixed(3);
  const places = sync && Array.isArray(sync.places) ? sync.places : [];
  const primaryPlace = places.find(p =>
    locKeyOf(p.lat, p.lon) === locKey) || null;
  const placeId = primaryPlace ? primaryPlace.id : slugId(place, "primary");
  const sources = {};
  // Tier status/age maps are isolate globals: clear them so a
  // source not called this run cannot report a previous run's
  // (or another invocation's) stale status/age as current.
  for (const m of [tierErrors, tierStatus, tierAgeMin])
    for (const k of Object.keys(m)) delete m[k];
  if (sync && sync.locationOff) sources.locationOff = true;
  if (places.length) sources.places = places.map(p => p.id).join(",");
  // Orphan scopes (place/route changed or removed since
  // the last check): cancel their episodes after the
  // grace instead of leaving the tray to expiry. Never
  // blocks the weather check itself.
  sources.step2Orphan = await cleanupOrphanScopes(env,
    token, {
      primary: activeKey(placeId + "@" + locKey),
      route: sync && sync.route ? activeKey("route@" +
        locKeyOf(sync.route.lat, sync.route.lon)) : null,
      dual: Object.fromEntries(places.map(p =>
        [p.id, activeKey(p.id + "@" +
          locKeyOf(p.lat, p.lon))])),
    }, now).catch(() => "err");
  if (!sources.step2Orphan) delete sources.step2Orphan;
  // Night tier-down 02:00-04:00 Asia/Dhaka: slow
  // non-urgent quota sources a bit, never stop them completely (they
  // may still be needed); emergency thunder/lightning/
  // rain checks (Open-Meteo main+blend, Xweather, route, TAF fog)
  // keep running every 5 min.
  const dhakaHour = (new Date(now).getUTCHours() + 6) % 24;
  const night = dhakaHour >= 2 && dhakaHour < 4;
  if (night) sources.nightTierDown = true;

  // Hourly silent location wake (data-only, no notification).
  // Skipped when the app reports locationOff: saved dual places
  // are the truth then, a live-fix wake would only be refused.
  const hourKey = new Date(now).toISOString().slice(0, 13);
  if (!(sync && sync.locationOff) &&
      new Date(now).getUTCMinutes() < 10 && token &&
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
  // Ledger unreadable = quota unknown: optional Open-Meteo
  // work (blend/AQI/route/secondary) fails closed/degraded
  // instead of fetching uncounted; the main call still runs
  // (never quota-stopped) but is marked degraded.
  const omUsed = await ledgerUsed("openmeteo")
    .catch(() => null);
  if (omUsed == null) sources.openMeteoQuota =
    "degraded:ledger-unreadable";
  const blendModels = fast || omUsed == null ||
      omUsed >= QUOTA.openmeteo.cap ? null
    : omUsed >= QUOTA.openmeteo.cap * QUOTA_GUARD ||
        !optionalBudgetOk(9)
      ? MODELS.slice(0, 3) : MODELS;
  if (blendModels && blendModels.length < MODELS.length)
    sources.blendLightened = blendModels.length;
  const omCounted = await ledgerCount("openmeteo", 1)
    .then(() => true).catch(() => false);
  if (!omCounted) sources.openMeteoQuota =
    "degraded:ledger-unwritable";
  const [main, aqi] = await Promise.all([
    fetchMain(lat, lon).catch(() => null),
    tiered("aqi", locKey, (night ? 60 : 15) * 60, () => fetchAqi(lat, lon)).catch(() => null),
  ]);
  // v4.18 blend cache: models update ~6h, so blend is tier-cached
  // calm 60 min / risk-hint 30 min (fast mode unchanged: skipped).
  // Quota counted only on a real blend fetch, inside the fetcher.
  let blend = null;
  if (blendModels && main) {
    const blendHint = isThunder(main.code) || isRainCode(main.code)
      || main.precip > 0 || (main.cloudCover ?? 0) >= 50;
    // v4.19: fresh main thunder/rain force-refreshes a blend
    // older than 10 min (like Rainbow forceAgeMs); a 30-60 min
    // cached blend must not suppress/downgrade fresh thunder.
    const blendForce = isThunder(main.code)
      || isRainCode(main.code) || main.precip > 0;
    // Cache key carries the model tier: a lightened
    // 3-model blend must never serve as the full 9-model
    // blend (or vice versa) from the same tier row.
    blend = await tiered("blend",
      locKey + "#m" + blendModels.length,
      (blendHint ? 30 : 60) * 60,
      async () => {
        // Optional source: if the ledger cannot count it, do
        // not fetch uncounted (fail closed, serve stale blend).
        await ledgerCount("openmeteo", blendModels.length);
        const b = await fetchBlend(lat, lon, blendModels);
        if (!b) throw new Error("blend nodata");
        return b;
      }, { forceAgeMs: blendForce ? 10 * 60 * 1000 : 0 })
      .catch(() => null);
    sources.blendAgeMin = tierAgeMin.blend ?? null;
    if (blend) sources.modelAgreement = blend.agreement ?? null;
  }
  sources.openMeteoCallsToday = await ledgerUsed("openmeteo").catch(() => omUsed + 1);
  sources.openMeteo = main ? "ok" : "err";
  sources.aqi = tierSourceStatus("aqi", aqi);
  const aqiTier = { status: tierStatus.aqi,
    age: tierAgeMin.aqi };
  // v4.19 truthful: stale-served blend says degraded:..., not ok.
  sources.blend = fast ? "skipped-fast"
    : !blendModels ? (omUsed == null
        ? "degraded:quota-ledger" : "skipped-quota")
    : !main ? "skipped-no-main"
    : tierSourceStatus("blend", blend);
  // Source-down episode: 2 consecutive main failures -> one sev2
  // alert + healthchecks /fail; first success after -> recovery.
  await noteMainSource(env, !!main, token, place, now).catch(() => {});
  if (!main) {
    // Primary source down: still light-check the other dual
    // place (its own Open-Meteo call may answer) before giving up.
    const secKeys = fast || !optionalBudgetOk(8) ? []
      : await secondaryPlaceChecks(env, sync, token, now, sources,
          locKey).catch(() => []);
    if (!fast && !optionalBudgetOk(8))
      sources.secondary = "skipped-budget";
    await saveLastRun(now, sources, secKeys);
    return false;
  }

  let { temp, feels, code, precip, gust, cloudCover } = main;
  if (blend) {
    // v4.19: stale blend (>10 min, e.g. force-refresh failed
    // and stale was served) never downgrades fresh main
    // thunder: keep the main thunder code, skip the vote and
    // the thunderConfirmed downgrade below.
    const staleBlendThunder = isThunder(main.code)
      && blendStaleForThunder(sources.blendAgeMin);
    if (staleBlendThunder) sources.blendStaleThunderKept = true;
    if (blend.temp != null && Math.abs(blend.temp - temp) <= 3) temp = blend.temp;
    if (blend.codeVote >= 0 && !staleBlendThunder) code = blend.codeVote;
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
    if (!staleBlendThunder && isThunder(code) && !thunderConfirmed(blend.thunderVotes, blend.answered))
      code = (precip >= 0.1 || blend.precip >= 0.1) ? 63 : 3;
  }
// Temperature accuracy gate: canonical temp for display
  // body + notification Now is ONE value. A >=3C median jump
  // is verified same-check (METAR, else strict WeatherAPI)
  // or rejected; baseline does not advance on hold/veto.
  const prevRaw = await cacheGet("baseline/" + locKey);
  let tempGate = { action: "accept", alert: false,
    canonical: temp, reason: "no-baseline", verifiedBy: "" };
  let gateMetar = null, gateWa = null, waHistState = null;
  {
    const acc = prevRaw && Number.isFinite(prevRaw.temp)
      ? prevRaw.temp : NaN;
    const accAt = prevRaw ? (prevRaw.tempAt || prevRaw.at || 0) : 0;
    // Source identity on every path: blend members, or
    // "main" when no blend answered. A source change resets
    // the baseline instead of reading as a temperature jump.
    const members = blend && blend.members ? blend.members : "main";
    const prevMembers = prevRaw ? prevRaw.blendMembers || "" : "";
    const trigger = Number.isFinite(acc) && accAt &&
      now - accAt <= 60 * 60 * 1000 &&
      Math.abs(temp - acc) >= 3.0 && members === prevMembers;
    // WeatherAPI baseline history, refreshed regularly via
    // the tiered quota path (shared cache with the sky vote,
    // ledger-counted; hold cannot re-call every check).
    let waHist = waHistAdd(prevRaw && prevRaw.waHist,
      NaN, 0, now);
    if (!waHist.length && prevRaw &&
        Number.isFinite(prevRaw.waTemp) && prevRaw.waTempAt)
      waHist = waHistAdd(waHist, prevRaw.waTemp,
        prevRaw.waTempAt, now);
    let mFresh = false;
    if (trigger) {
      gateMetar = await fetchMetarTempPair(lat, lon).catch(() => null);
      mFresh = metarGateUsable(gateMetar, prevRaw, now);
    }
    const waDue = !waHist.length ||
      now - waHist[waHist.length - 1].at > 20 * 60 * 1000;
    if (env.WEATHERAPI_KEY && (waDue || (trigger && !mFresh))) {
      const wa = await tiered("weatherapi", locKey,
        (night ? 30 : 10) * 60,
        () => fetchWeatherApi(env, lat, lon),
        { quotaName: "weatherapi", reserve: 8 }).catch(() => null);
      if (wa && wa.tempC != null) {
        const at = wa.obsMs || 0; // no obs time: never confirm
        if (trigger && !mFresh) {
          const pick = waBaselinePick(waHist, now);
          gateWa = { temp: wa.tempC,
            prevTemp: pick ? pick.temp : undefined,
            prevAt: pick ? pick.at : 0, at };
        }
        waHist = waHistAdd(waHist, wa.tempC, at, now);
      }
    }
    waHistState = waHist;
    tempGate = tempGatePure({ candidate: temp, accepted: acc,
      acceptedAt: accAt, now, members, prevMembers,
      metar: gateMetar && gateMetar.tempC != null ? {
        temp: gateMetar.tempC, obsMs: gateMetar.obsMs,
        prevTemp: gateMetar.prevTemp != null
          ? gateMetar.prevTemp : prevRaw.metarTemp,
        prevObsMs: gateMetar.prevObsMs || prevRaw.metarObsMs } : null,
      weatherapi: gateWa });
    if (tempGate.action === "hold")
      sources.tempGate = tempGate.reason;
    temp = tempGate.canonical;
    feels = tempGateHeldFeels(tempGate.action, feels,
      prevRaw ? prevRaw.feels : NaN);
  }
  // Fast mode has no blend vote: main-only thunder needs real
  // rain proof, else it waits for the next full 5-min check.
  if (fast && isThunder(code) && precip < 0.5)
    code = precip >= 0.1 ? 63 : 3;
  if (code <= 3 && cloudCover >= 0) code = cloudCode(code, cloudCover);
  // Danger retention matches the phone (45/48): model fog
  // alone never raises an alert, but rime fog (48) must
  // not read as "fog gone" and cancel a fog episode.
  const fogCode = code === 45 || code === 48;
  if (fogCode) code = 3; // model fog alone is not proof

  // Tier 2 (15 min): measured sky/fog votes. Only matter for sky codes
  // (app does the same), plus TAF dense-fog forecast.
  let fogNow = false, fogTaf = false, fogKnown = fogCode;
  let fogState = 0, fogScore = 0, fogEvaluated = false;
  if (code <= 3) {
    fogEvaluated = true;
    let [metar, extra] = await Promise.all([
      // Night TTL 60 but force a refetch at 30: a cached
      // row's observation ages past fogSkyPure's weight
      // window while the tier still reads fresh (S1).
      tiered("metar", locKey, (night ? 60 : 15) * 60,
        () => fetchMetar(lat, lon),
        { forceAgeMs: night ? 30 * 60 * 1000 : 0 })
        .catch(() => null),
      extraSkyVote(env, lat, lon, locKey, sources, night).catch(() => null),
    ]);
    if (metar && metar.obsMs && now - metar.obsMs > 90 * 60 * 1000) {
      metar = null; sources.metar = "degraded:obs-stale";
    } else sources.metar = tierSourceStatus("metar", metar);
    // Stale-served METAR must not vote either (obs age in
    // fogSkyPure also gates a kept row).
    if (metar && tierStatus.metar !== "ok" &&
        (tierAgeMin.metar == null || tierAgeMin.metar > 30)) {
      metar = null; sources.metar = "degraded:sky-stale";
    }
    // Weighted evidence (fogSkyPure): a far station, stale
    // votes or model fog alone can no longer raise local
    // fog; cloudy pct moves both ways with hysteresis.
    const evidence = [metar,
      ...(extra && extra.evidence ? extra.evidence : [])]
      .filter(Boolean);
    const local = { spread: main.spread, rh: main.rh,
      modelVisM: main.modelVisM, modelCloudPct: cloudCover,
      modelFog: fogCode };
    const prevSkyCode = prevRaw &&
      Number.isInteger(prevRaw.code) &&
      prevRaw.code >= 0 && prevRaw.code <= 3 &&
      prevRaw.at > 0 && now - prevRaw.at <= 6 * 3600 * 1000 &&
      prevRaw.at - now <= 5 * 60 * 1000
      ? prevRaw.code : -1;
    const fogRes = fogSkyPure(evidence, local, now, prevSkyCode);
    fogState = fogRes.state; fogScore = fogRes.score;
    sources.fogState = fogState;
    sources.fogScore = Math.round(fogScore * 100) / 100;
    sources.fogVisM = Math.round(fogRes.visM);
    sources.fogVisSource = fogRes.visSource;
    // Confirmed/likely fog shows code 45; only confirmed
    // (fogNow) alerts. Clear/confirmed/likely are known
    // states; possible/unknown never cancel a fog episode.
    fogKnown = fogState === 3 || fogState === 2 ||
      fogState === -1;
    if (fogState >= 2) { code = 45; fogNow = fogState === 3; }
    else if (fogRes.sky >= 0) code = fogRes.sky;
  }
  const taf = await tiered("taf", "vghs", 15 * 60, () => fetchTaf()).catch(() => null);
  sources.taf = tierSourceStatus("taf", taf);
  const tafTier = { status: tierStatus.taf,
    age: tierAgeMin.taf };
  let fogTafExpiresAt = 0;
  if (taf && tafDenseFogSoon(taf, now, lat, lon)) {
    fogTaf = true;
    fogTafExpiresAt = tafValidToMs(taf, now);
  }

  // Hourly / next-2h aggregates from the main forecast.
  const agg = aggregates(main, now);
  let { rainProbNext, rainProb1h, rainAmtNext, thunderNext, gustNext, tempIn3h,
        minutelyRain, minutelyProbNext } = agg;
  gustNext = Math.max(gustNext, gust);

  // Tier 3 Rainbow: calm dry 20 min, any cloud/rain hint 10 min,
  // emergency hint forces a fetch if cache is >5 min old.
  // Night: calm 30 / hint 15 (quota-safe, never stopped).
  const rbHint = isThunder(code) || isRainCode(code) || precip > 0
    || cloudCover >= 30 || rainProbNext >= 30 || minutelyProbNext >= 30
    || thunderNext;
  const rbEmergency = isThunder(code) || code === 65 || code === 82
    || rainProbNext >= 70 || thunderNext;
  sources.rainbowTierMin = night ? (rbHint ? 15 : 30) : (rbHint ? 10 : 20);
  let rainbowTier = null;
  if (env.RAINBOW_KEY) {
    const rb = await tiered("rainbow", locKey,
      sources.rainbowTierMin * 60,
      () => fetchRainbow(env, lat, lon),
      { quotaName: "rainbow", emergency: rbEmergency,
        forceAgeMs: rbEmergency ? 5 * 60 * 1000 : 0 }).catch(() => null);
    sources.rainbow = tierSourceStatus("rainbow", rb);
    rainbowTier = { status: tierStatus.rainbow,
      age: tierAgeMin.rainbow };
    // Freshness guard: a nowcast older than the current
    // tier ttl (stale-served, or "ok" cache from a longer
    // calm ttl) neither creates rain danger nor erases it
    // (stale dry total zeroing minutelyRain cancelled /
    // downgraded a live rain episode). Unknown guard
    // below also blocks the cancel on such data.
    if (rb && step2TierKnown(rainbowTier.status,
        rainbowTier.age, sources.rainbowTierMin)) {
      const total = rb.reduce((a, b) => a + b, 0);
      if (!(total < 0.05 && minutelyRain >= 1.0)) {
        minutelyRain = total;
        if (minutelyRain >= 0.5) minutelyProbNext = Math.max(minutelyProbNext, 80);
      }
    }
  }

  // Stale (or future-dated) baseline is NO baseline for crossing
  // checks: a days-old prev above a threshold used to suppress
  // today's sev3 heat/wind/aqi crossing forever. prevRaw is kept
  // only for departAlertFor continuity below.
  const recent = !!prevRaw && Number.isFinite(prevRaw.at) &&
    now - prevRaw.at <= 45 * 60 * 1000 &&
    now - prevRaw.at >= -5 * 60 * 1000;
  const prev = recent ? prevRaw : null;
  const hasPrev = !!prev;
  const wasRaining = hasPrev && (isRainCode(prev.code) || prev.precip >= 0.1);
  const nowRaining = isRainCode(code) || precip >= 0.1;
  const alerts = [];

  // Route emergency/departure first (app priority), from /sync route.
  if (sync && sync.route && !routeExpired(sync, now) &&
      (!fast || (sync.departure > now &&
        sync.departure - now <= 3 * 3600 * 1000))) {
    // Priority budget (route = up to 2 points x ledger+fetch):
    // safety work spends past the optional line, reserving
    // only the mandatory alert tail. A skip is degraded and
    // visible in authed /health sources, never silent.
    if (priorityBudgetOk(4)) {
      const ra = await routeAlerts(sync, now, prevRaw)
        .catch(() => null);
      if (ra) {
        alerts.push(...ra.alerts);
        // Both route points failing is degraded, never "ok":
        // no route weather was actually checked.
        sources.route = ra.okPoints === 0
          ? "degraded:route-fetch-failed"
          : ra.okPoints < ra.totalPoints
            ? "degraded:route-partial" : "ok";
      } else sources.route = "degraded:route-error";
    } else sources.route = "degraded:skipped-budget";
  }

  // Real lightning within 15 km (Xweather, risk-gated, capped).
  if (env.XWEATHER_CLIENT_ID && env.XWEATHER_CLIENT_SECRET) {
    const risk = lightningRiskLevel(code, thunderNext, nowRaining,
      rainProbNext, minutelyProbNext, gustNext);
    // Priority budget: lightningAlert spends ~10 ops (status/
    // day/ledger claims + fetch). It is safety work, so it
    // spends past the optional line; only the mandatory tail
    // reserve can defer it, and that skip reads degraded.
    const la = risk > 0 && !priorityBudgetOk(risk >= 2 ? 2 : 6)
      ? null
      : await lightningAlert(env, lat, lon, risk, now)
          .catch(() => ({ alert: null,
            status: "degraded:lightning-error" }));
    // Truthful status: a blocked/capped/failed poll is
    // degraded, never "polled/none" (that means a real poll
    // answered and found no strike).
    sources.xweather = risk > 0
      ? (la && la.alert ? "alert"
        : !priorityBudgetOk(risk >= 2 ? 2 : 6)
          ? "degraded:skipped-budget"
          : (la && la.status) || "degraded:lightning-error")
      : "gated";
    if (la && la.alert) alerts.push(la.alert);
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

  if (tempGate.alert && prev) {
    const dir = temp > prev.temp ? "risen" : "dropped";
    alerts.push({ key: "temp_change", sev: 2,
      text: `Temperature suddenly ${dir}. Now ${Math.round(temp)}°C, was ${Math.round(prev.temp)}°C at ${dhakaClock(prev.tempAt || prev.at)}.` });
  } else if (tempGateSwingOk(tempGate.action) &&
      Math.abs(tempIn3h - temp) >= 6.0) {
    const dir = tempIn3h > temp ? "rise" : "drop";
    alerts.push({ key: "temp_swing", sev: 1,
      text: `Temperature will suddenly ${dir}. Now ${Math.round(temp)}°C, expected ${Math.round(tempIn3h)}°C by ${dhakaClock(now + 3 * 3600 * 1000)}.` });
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

  if (fogAlertDuePure(fogNow, hasPrev,
      prev ? prev.fogState : null, prev ? prev.code : null,
      prevRaw ? prevRaw.fogAlertAt || 0 : 0, now))
    alerts.push({ key: "fog", sev: 2, text: "Dense fog. Be careful on the road." });
  if (fogTaf)
    alerts.push({ key: "fog_taf", sev: 2,
      expiresAt: fogTafExpiresAt > now ? fogTafExpiresAt : 0,
      text: "Dense fog is forecast in the coming hours. Be careful on the road." });

  // AQI unknown (failed / stale beyond TTL) is -1, never
  // the baseline value: the baseline fallback kept
  // danger.aqi alive forever and bad_air never cancelled,
  // and rewriting it with a fresh timestamp below made
  // the stale value immortal.
  const aqiKnown = step2AqiKnown(aqi, aqiTier.status,
    aqiTier.age, night ? 60 : 15);
  const aqiVal = aqiKnown ? aqi : -1;
  const prevAqi = hasPrev ? step2PrevAqi(prev, now) : -1;
  if (aqiVal > 300 && (!hasPrev || prevAqi <= 300))
    alerts.push({ key: "aqi", sev: 3, text: `Air is hazardous. AQI ${aqiVal}. Stay indoors if you can.` });
  else if (aqiVal > 200 && (!hasPrev || prevAqi <= 200))
    alerts.push({ key: "aqi", sev: 2, text: `Air is very unhealthy. AQI ${aqiVal}. Wear a mask outside.` });
  else if (aqiVal > 150 && hasPrev && prevAqi !== -1 && prevAqi <= 150)
    alerts.push({ key: "aqi", sev: 2, text: `Air quality turned unhealthy. AQI ${aqiVal}. A mask is a good idea outside.` });

  // Long gap / first run: only current-danger (sev 3), not "sudden".
  let pool = (!hasPrev || !recent) ? alerts.filter(a => a.sev >= 3) : alerts;

  // Dedupe: same key inside its window unless severity increased.
  // Windows mirror the app; Cache TTL enforces them (2h default).
  // Route alerts dedupe per destination+departure, so a
  // changed route is not suppressed by the old route's window.
  const dedupeKeyOf = a => a.key.startsWith("route_")
      && sync && sync.route
    ? "alert/" + locKeyOf(sync.route.lat, sync.route.lon)
      + "/" + a.key + "/" + (sync.departure || 0)
    : "alert/" + locKey + "/" + a.key;
  const fresh = [];
  for (const a of pool) {
    const seen = await cacheGet(dedupeKeyOf(a));
    if (seen && a.sev <= seen.sev) continue;
    fresh.push(a);
  }

  // Step 2 current danger state (not crossing alerts).
  const danger = {};
  if (isThunder(code)) danger.thunder = 3;
  else if (thunderNext) danger.thunder = 2;
  if (code === 65 || code === 82) danger.heavy_rain = 3;
  if (nowRaining) { danger.rain_now = 2; danger.rain_start = 2; }
  else if (rainProbNext >= 50 || minutelyRain >= 0.5)
    danger.rain_start = (rainProbNext >= 80 ||
      rainAmtNext >= 5) ? 3 : 2;
  if (fogState >= 2) danger.fog = 2; // confirmed or likely
  if (fogTaf) danger.fog_taf = 2;
  if (feels >= 40) danger.heat = 3;
  else if (feels >= 38) danger.heat = 2;
  if (gustNext >= 50) danger.wind = 3;
  else if (gustNext >= 40) danger.wind = 2;
  if (aqiVal > 300) danger.aqi = 3;
  else if (aqiVal > 150) danger.aqi = 2;
  for (const a of alerts) {
    if (a.key === "lightning") danger.lightning = a.sev;
    if (a.key === "route_emergency")
      danger.route_emergency = a.sev;
  }
  const primaryScope = placeId + "@" + locKey;
  const routeScope = sync && sync.route
    ? "route@" + locKeyOf(sync.route.lat, sync.route.lon) : null;

  let delivered = true, keptPending = true;
  let step2Scope = primaryScope, step2EventId = null;
  let step2AlertId = null;
  let step2Title = "", step2Body = "", step2Kind = "primary";
  if (fresh.length) {
    const keys = fresh.map(a => a.key);
    const maxSev = Math.max(...fresh.map(a => a.sev));
    const anyEmerg = maxSev >= 3;
    const meta = bundleMeta(fresh, now);
    const title = meta.title;
    // Route-only bundle is attributed to the route destination
    // (its text already names it); anything else to the primary
    // place. eventId scope follows that attribution.
    const routeOnly = keys.every(k => k.startsWith("route_")) &&
      sync && sync.route;
    const bundlePlace = routeOnly ? sync.route.name : place;
    const bundlePlaceId = routeOnly ? "route" : placeId;
    const scope = bundlePlaceId + "@" + (routeOnly
      ? locKeyOf(sync.route.lat, sync.route.lon) : locKey);
    step2Scope = scope;
    // Step 2: a fresh bundle overlapping the active episode
    // (escalation / route emergency change) is an UPDATE of
    // that episode: same eventId, tray slot replaced.
    const prevActive = (await activeList(scope)).find(e =>
      e.expiresAt > now &&
      (e.keys || []).some(k => keys.includes(k))) || null;
    const isUpdate = !!prevActive;
    const eventId = isUpdate ? prevActive.eventId
      : await resolveEventId(scope, keys, maxSev, now)
        .catch(() => makeEventId(scope, keys, maxSev, now));
    step2EventId = eventId;
    step2Title = title; step2Kind = routeOnly ? "route"
      : "primary";
    const body = bodyWithAction(
      fresh.map(a => a.text).join("\n"),
      { ...meta, keys, eventId }, maxSev) +
      `\n${bundlePlace} - now ${Math.round(temp)}°C, ${condition(code)}`;
    step2Body = body;
    // alertId stays the per-send row id (ack/repush ledger);
    // eventId is the deterministic bundle identity for dedupe.
    const alertId = keys.join("+") + "-" + maxSev + "-" +
      now.toString(36) + "-" + hashStr(
        step2Kind + "|" + eventId);
    step2AlertId = alertId;
    // Pending first: even if this push never arrives (screen
    // off / frozen), app open flushes it until expiry/ack.
    keptPending = await pendingStore({ alertId, eventId,
      replaceEvent: isUpdate,
      key: keys[0], keys, place: bundlePlace, placeId: bundlePlaceId,
      hazard: meta.hazard, expiresAt: meta.expiresAt,
      title, body, sev: maxSev, createdAt: now,
      action: isUpdate ? "update" : "",
      prevAlertId: isUpdate ? (prevActive.alertId || "") : "",
      scopeKind: step2Kind,
      lastPushAt: token ? now : null }).catch(() => false);
    if (!keptPending) sources.pendingEvicted = true;
    if (token) {
      const r = await sendPush(env, token, {
        title, body, ttlSec: ttlSecUntil(meta.expiresAt, now),
        dataOnly: isUpdate,
        data: { type: "alert", alertId,
          action: isUpdate ? "update" : "",
          prevAlertId: isUpdate ? (prevActive.alertId || "") : "",
          scopeKind: step2Kind,
          ...eventData(eventId, keys, bundlePlace, bundlePlaceId, meta),
          sev: String(maxSev), title, body, ts: String(now) },
        tag: keys[0],
      }).catch(e => ({ ok: false, error: String(e) }));
      delivered = !!r.ok;
      sources.push = delivered ? "sent" : "failed";
      await recordDelivery(alertId, { eventId, keys, place: bundlePlace,
        placeId: bundlePlaceId, key: keys[0], sev: maxSev,
        createdAt: now, sentAt: Date.now(), fcmOk: delivered })
        .catch(() => {});
    } else {
      // No token yet: still pending, app open after sync flushes.
      // delivered stays false: burn below needs both legs.
      delivered = false;
      sources.push = "pending-no-token";
      await recordDelivery(alertId, { eventId, keys, place: bundlePlace,
        placeId: bundlePlaceId, key: keys[0], sev: maxSev,
        createdAt: now, sentAt: null, fcmOk: false, noToken: true })
        .catch(() => {});
    }
  }

  // Step 2: remember the active episode; when nothing
  // fresh fired, sweep for de-escalation UPDATE / all-clear
  // CANCEL (2 clear checks). Route scope sweeps only when
  // the route was actually checked this run.
  const makeUpd = active => {
    const sev = Math.max(...(active.keys || [])
      .map(k => danger[k] || 0));
    if (!sev) return null;
    const hazard = hazardFromKeys(
      (active.keys || []).join(","), sev, active.body || "");
    const title = titleForHazard(hazard, active.title);
    return { sev, hazard, title,
      keys: active.keys,
      expiresAt: now + hazardExpiryMs(hazard, sev),
      body: bodyWithAction(
        `${title} update. ${active.place || place} - now ` +
        `${Math.round(temp)}°C, ${condition(code)}`,
        { hazard, keys: active.keys,
          nonNormal: active.nonNormal,
          eventId: active.eventId,
          scopeKind: active.scopeKind }, sev) };
  };
  // Unknown != gone: gated/degraded lightning, failed TAF,
  // unchecked route never count as danger absent.
  const unknown = new Set();
  // Lightning clear: real/recent poll none, or risk
  // gated to 0 (step2LightningKnown). Degraded/blocked/
  // unconfigured is unknown, never "danger gone".
  // AQI clear needs a real value inside its TTL
  // (step2AqiKnown); a dead AQI source never cancels.
  if (!step2LightningKnown(sources.xweather))
    unknown.add("lightning");
  if (!aqiKnown) unknown.add("aqi");
  if (!step2TafKnown(taf, now, tafTier.status, tafTier.age))
    unknown.add("fog_taf");
  if (!fogKnown) unknown.add("fog");
  // Rainbow degraded beyond its tier TTL: rain_start
  // absence is unknown, not "rain gone". Unconfigured
  // Rainbow stays main-model-only by design.
  if (rainbowTier && !step2TierKnown(rainbowTier.status,
      rainbowTier.age, sources.rainbowTierMin))
    unknown.add("rain_start");
  if (sync && sync.route && routeExpired(sync, now))
    sources.route = "expired";
  if (sources.route !== "ok" &&
      sources.route !== "expired")
    unknown.add("route_emergency");
  if (fresh.length && delivered && keptPending) {
    const keys = fresh.map(a => a.key);
    const maxSev = Math.max(...fresh.map(a => a.sev));
    const meta2 = bundleMeta(fresh, now);
    if (!await activePut(step2Scope, { eventId: step2EventId,
      alertId: step2AlertId,
      keys, sev: maxSev, hazard: meta2.hazard,
      title: step2Title || meta2.title, body: step2Body,
      scopeKind: step2Kind,
      place: step2Scope === routeScope &&
        sync && sync.route ? sync.route.name : place,
      placeId: step2Scope === routeScope ? "route" : placeId,
      nonNormal: meta2.nonNormal, expiresAt: meta2.expiresAt,
      clear: 0, updatedAt: now }))
      sources.activeSaveFailed = true;
  }
  // Sweep every check, both scopes: a fresh bundle that
  // failed delivery used to block cancel/update of every
  // older episode (and retry-fresh blocked it again next
  // check), and a fresh route bundle blocked the older
  // route episodes. exceptEventId protects the fresh
  // episode itself in whichever scope it landed.
  sources.step2 = await step2Sweep(env, token, primaryScope,
    danger, now, makeUpd,
    { unknown, exceptEventId: step2EventId,
      scopeKind: "primary" })
    .catch(() => "err");
  if (routeScope)
    sources.step2Route = await step2Sweep(env, token,
      routeScope, danger, now, makeUpd,
      { unknown, exceptEventId: step2EventId,
        scopeKind: "route" })
      .catch(() => "err");

  // Baseline + dedupe written only after delivery (app rule), so a
  // failed push does not burn the alert. Batched with the riskmode
  // write into one D1 batch (Bug5).
  const endWrites = [];
  // Burn baseline/dedupe only when BOTH guarantees hold:
  // FCM accepted AND the pending row is kept (app-open flush
  // + repush). Burning on either alone lost the alert when
  // the other leg had failed (push accepted but pending
  // evicted + phone frozen; pending kept but push failed and
  // repush capped). Not burned = retry next check; pending
  // eventId dedupe prevents a duplicate row.
  if (delivered && keptPending) {
    endWrites.push(["baseline/" + locKey, {
      temp, feels, code, precip, gustNext, at: now,
      // Fog episode state/alert time (fogBaselinePure):
      // fogAlertAt burns only when the fog alert was in
      // the delivered fresh bundle; rain checks keep the
      // episode (app parity), never reset it.
      ...fogBaselinePure({ fogEvaluated, fogState,
        prevFogState: prevRaw ? prevRaw.fogState : null,
        prevCode: prevRaw ? prevRaw.code : null,
        prevFogAlertAt: prevRaw ? prevRaw.fogAlertAt || 0 : 0,
        prevBaselineAt: prevRaw
          ? prevRaw.fogBaselineAt || prevRaw.at || 0 : 0,
        prevFogBaselineAt: prevRaw
          ? prevRaw.fogBaselineAt || 0 : 0,
        fogDelivered: fresh.some(a => a.key === "fog"),
        now }),
      tempAt: tempGate.action === "hold" && prevRaw
        ? (prevRaw.tempAt || prevRaw.at || now) : now,
      blendMembers: blend && blend.members ? blend.members
        : "main",
      metarTemp: gateMetar && gateMetar.tempC != null
        ? gateMetar.tempC
        : (prevRaw ? prevRaw.metarTemp : undefined),
      metarObsMs: gateMetar && gateMetar.tempC != null
        ? gateMetar.obsMs
        : (prevRaw ? prevRaw.metarObsMs : undefined),
      waHist: waHistState || undefined,
      waTemp: waHistState && waHistState.length
        ? waHistState[waHistState.length - 1].temp : undefined,
      waTempAt: waHistState && waHistState.length
        ? waHistState[waHistState.length - 1].at : undefined,
      // Unknown AQI keeps the OLD value+timestamp (never
      // refreshed): prevAqi above ages it out in 45 min.
      aqi: aqiKnown ? aqiVal
        : (prevRaw && Number.isFinite(prevRaw.aqi)
            ? prevRaw.aqi : -1),
      aqiAt: aqiKnown
        ? now - (aqiTier.age || 0) * 60000
        : (prevRaw && (prevRaw.aqiAt || prevRaw.at)) || 0,
      departAlertFor: fresh.some(a => a.key === "route_departure")
        ? (sync ? sync.departure || 0 : 0)
        : (prevRaw ? prevRaw.departAlertFor || 0 : 0),
    }, 7 * 24 * 3600]);
    for (const a of fresh)
      endWrites.push([dedupeKeyOf(a),
        { sev: a.sev, at: now }, dedupeWindowSec(a.key)]);
  }
  // Arm/clear 1-min risk mode for the next cron minutes.
  const routeWindow = !!(sync && sync.route && sync.departure > now &&
    sync.departure - now <= 3 * 3600 * 1000);
  const riskNow = isThunder(code) || thunderNext || nowRaining ||
    rainProbNext >= 50 || minutelyProbNext >= 50 || gustNext >= 40 ||
    routeWindow;
  if (riskNow) {
    endWrites.push(["riskmode", { until: now + 15 * 60 * 1000,
      why: isThunder(code) ? "thunder" : thunderNext ? "thunder-next"
        : nowRaining ? "raining" : routeWindow ? "route" : "rain-risk" },
      3600]);
    sources.riskMode = true;
  } else {
    endWrites.push(["riskmode", { until: 0 }, 60]);
  }
  // v4.19: baseline/dedupe/riskmode persistence FIRST. Shadow
  // and calibration are logging-only and must never delay or
  // starve the writes that stop duplicate alerts. STRICT: a
  // failed dedupe/baseline write is reported in sources and
  // makes the run not-ok (no healthcheck ping), never hidden.
  let persistFailed = false;
  try { await cachePutMany(endWrites, true); }
  catch { persistFailed = true; sources.dedupePersistFailed = true; }
  // Dual places: light-check every synced place that is not the
  // primary, on this same 5-min NORMAL cadence only (never in
  // 1-min fast risk mode, so primary cadence/quota is unchanged).
  // Tier maps are keyed by source name only, so the secondary
  // place's AQI tier would overwrite the primary AQI age/status
  // reported below; snapshot and restore the primary entry.
  const primaryAqiTier = { age: tierAgeMin.aqi,
    status: tierStatus.aqi, error: tierErrors.aqi };
  const secKeys = fast || !optionalBudgetOk(8) ? []
    : await secondaryPlaceChecks(env, sync, token, now, sources,
        locKey).catch(() => []);
  if (!fast && !optionalBudgetOk(8))
    sources.secondary = "skipped-budget";
  if (!fast) {
    if (primaryAqiTier.age === undefined) delete tierAgeMin.aqi;
    else tierAgeMin.aqi = primaryAqiTier.age;
    if (primaryAqiTier.status === undefined) delete tierStatus.aqi;
    else tierStatus.aqi = primaryAqiTier.status;
    if (primaryAqiTier.error === undefined) delete tierErrors.aqi;
    else tierErrors.aqi = primaryAqiTier.error;
    // Logging-only tail (shadow + calibration): budget-gated
    // so it can never compete with lastrun/next-minute work.
    if (optionalBudgetOk(4)) {
      const wn = await weatherNextShadow(lat, lon, locKey, sources)
        .catch(() => null);
      await calibrationLog(now, { temp, code, precip, rainProbNext,
        rainProb1h, tempIn3h, fogNow, fogTaf, blend, wn,
        freshKeys: fresh.map(a => a.key),
        sources }).catch(() => {});
    } else sources.calibration = "skipped-budget";
    sources.sourceAgesMin = { ...tierAgeMin };
  }
  sources.subreqUsed = subreqUsedInRun();
  await saveLastRun(now, sources,
    [...fresh.map(a => a.key), ...secKeys],
    { code, temp: Math.round(temp) });
  return !persistFailed;
}

// Dual-place light check (v3.87): every synced place that is not
// the primary gets Open-Meteo main + tiered AQI only, on the
// primary 5-min NORMAL cadence. Deliberately NO blend, Rainbow,
// Xweather, WeatherAPI, OpenWeather or Google here: those server
// quota caps (Rainbow 5000, Xweather 900, ...) are sized for one
// place and must not be starved by the second place. Open-Meteo
// calls are counted in the same ledger as the primary. Thunder
// needs real rain proof (same rule as fast mode, no blend vote),
// model fog alone is not proof, lightning stays primary-only.
// Baseline/dedupe are per-place (baseline/<locKey>,
// alert/<locKey>/<key>), alert body + data name the place, and
// the bundle carries the same eventId/keys shape as primary.
// Returns the fresh alert keys (for lastrun diagnostics).
async function secondaryPlaceChecks(env, sync, token, now, sources,
    primaryLocKey) {
  const places = sync && Array.isArray(sync.places) ? sync.places : [];
  const out = [];
  for (const p of places) {
    const loc = locKeyOf(p.lat, p.lon);
    if (loc === primaryLocKey) continue;
    // Live GPS primary near a saved place is the same area:
    // checking both duplicates alerts under two dedupe scopes.
    if (sync && typeof sync.lat === "number"
        && typeof sync.lon === "number") {
      const dKm = Math.hypot((p.lat - sync.lat) * 111,
        (p.lon - sync.lon) * 102);
      if (dKm < 3) continue;
    }
    try {
      const keys = await lightPlaceCheck(env, p, token, now, sources);
      out.push(...keys.map(k => p.id + ":" + k));
    } catch { sources["place_" + p.id] = "err"; }
  }
  return out;
}
async function lightPlaceCheck(env, p, token, now, sources) {
  const loc = locKeyOf(p.lat, p.lon);
  const night = ((new Date(now).getUTCHours() + 6) % 24) >= 2 &&
    ((new Date(now).getUTCHours() + 6) % 24) < 4;
  const counted = await ledgerCount("openmeteo", 1)
    .then(() => true).catch(() => false);
  if (!counted) {
    sources["place_" + p.id] = "degraded:quota-ledger";
    return [];
  }
  const [main, aqi] = await Promise.all([
    fetchMain(p.lat, p.lon).catch(() => null),
    tiered("aqi", loc, (night ? 60 : 15) * 60,
      () => fetchAqi(p.lat, p.lon)).catch(() => null),
  ]);
  sources["place_" + p.id] = main ? "ok" : "err";
  const aqiTier = { status: tierStatus.aqi,
    age: tierAgeMin.aqi };
  if (!main) return [];
  let { temp, feels, code, precip } = main;
  if (isThunder(code) && precip < 0.5) code = precip >= 0.1 ? 63 : 3;
  if (code === 45 || code === 48) code = 3;
  if (code <= 3 && main.cloudCover >= 0)
    code = cloudCode(code, main.cloudCover);
  const agg = aggregates(main, now);
  const gustNext = Math.max(agg.gustNext, main.gust);
  const prevRaw = await cacheGet("baseline/" + loc).catch(() => null);
  const recent = !!prevRaw && Number.isFinite(prevRaw.at) &&
    now - prevRaw.at <= 45 * 60 * 1000 &&
    now - prevRaw.at >= -5 * 60 * 1000;
  const prev = recent ? prevRaw : null; // stale = absent, as primary
  const hasPrev = !!prev;
  // Temperature accuracy gate (as primary; no WeatherAPI
  // here by quota design, METAR pair only on trigger).
  let tempGate = { action: "accept", alert: false,
    canonical: temp, reason: "no-baseline", verifiedBy: "" };
  {
    const acc = prevRaw && Number.isFinite(prevRaw.temp)
      ? prevRaw.temp : NaN;
    const accAt = prevRaw ? (prevRaw.tempAt || prevRaw.at || 0) : 0;
    // Source identity (as primary): this check is main-only,
    // so a blend baseline must reset, never gate/alert
    // against a main candidate. Without members/prevMembers
    // tempGatePure cannot see the source change.
    const prevMembers = prevRaw ? prevRaw.blendMembers || "" : "";
    let gm = null;
    if (Number.isFinite(acc) && accAt &&
        now - accAt <= 60 * 60 * 1000 &&
        Math.abs(temp - acc) >= 3.0 && prevMembers === "main")
      gm = await fetchMetarTempPair(p.lat, p.lon).catch(() => null);
    tempGate = tempGatePure({ candidate: temp, accepted: acc,
      acceptedAt: accAt, now, members: "main", prevMembers,
      metar: gm && gm.tempC != null ? { temp: gm.tempC,
        obsMs: gm.obsMs, prevTemp: gm.prevTemp,
        prevObsMs: gm.prevObsMs } : null,
      weatherapi: null });
    temp = tempGate.canonical;
    feels = tempGateHeldFeels(tempGate.action, feels,
      prevRaw ? prevRaw.feels : NaN);
  }
  const wasRaining = hasPrev &&
    (isRainCode(prev.code) || prev.precip >= 0.1);
  const nowRaining = isRainCode(code) || precip >= 0.1;
  const alerts = [];
  if (isThunder(code))
    alerts.push({ key: "thunder", sev: 3, text: "Thunderstorm happening now. If you are outside, go to a safe place." });
  else if (agg.thunderNext)
    alerts.push({ key: "thunder", sev: 2, text: "Thunderstorm may arrive within the next 2 hours." });
  if (!nowRaining && (agg.rainProbNext >= 70 ||
      (agg.minutelyRain >= 0.5 && agg.minutelyProbNext >= 50) ||
      (agg.rainAmtNext >= 1.0 && agg.rainProbNext >= 50))) {
    const sev = (agg.rainProbNext >= 80 || agg.rainAmtNext >= 5) ? 3 : 2;
    alerts.push({ key: "rain_start", sev,
      text: `Rain is coming suddenly. Chance of rain in the next 2 hours: ${agg.rainProbNext}%. Take an umbrella.` });
  }
  if (nowRaining && !wasRaining && recent)
    alerts.push({ key: "rain_now", sev: 2, text: `Rain has started. Now: ${condition(code)}.` });
  if (wasRaining && !nowRaining && agg.rainProbNext < 30 && recent)
    alerts.push({ key: "rain_stop", sev: 1, text: `Rain has stopped. Sky now: ${condition(code)}.` });
  if (code === 65 || code === 82)
    alerts.push({ key: "heavy_rain", sev: 3, text: "Heavy rain falling. Roads may flood, move carefully." });
  if (tempGate.alert && prev) {
    const dir = temp > prev.temp ? "risen" : "dropped";
    alerts.push({ key: "temp_change", sev: 2,
      text: `Temperature suddenly ${dir}. Now ${Math.round(temp)}°C, was ${Math.round(prev.temp)}°C at ${dhakaClock(prev.tempAt || prev.at)}.` });
  } else if (tempGateSwingOk(tempGate.action) &&
      Math.abs(agg.tempIn3h - temp) >= 6.0) {
    const dir = agg.tempIn3h > temp ? "rise" : "drop";
    alerts.push({ key: "temp_swing", sev: 1,
      text: `Temperature will suddenly ${dir}. Now ${Math.round(temp)}°C, expected ${Math.round(agg.tempIn3h)}°C by ${dhakaClock(now + 3 * 3600 * 1000)}.` });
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
  // AQI unknown (failed / stale beyond TTL) is -1, never
  // the baseline value: the baseline fallback kept
  // danger.aqi alive forever and bad_air never cancelled,
  // and rewriting it with a fresh timestamp below made
  // the stale value immortal.
  const aqiKnown = step2AqiKnown(aqi, aqiTier.status,
    aqiTier.age, night ? 60 : 15);
  const aqiVal = aqiKnown ? aqi : -1;
  const prevAqi = hasPrev ? step2PrevAqi(prev, now) : -1;
  if (aqiVal > 300 && (!hasPrev || prevAqi <= 300))
    alerts.push({ key: "aqi", sev: 3, text: `Air is hazardous. AQI ${aqiVal}. Stay indoors if you can.` });
  else if (aqiVal > 200 && (!hasPrev || prevAqi <= 200))
    alerts.push({ key: "aqi", sev: 2, text: `Air is very unhealthy. AQI ${aqiVal}. Wear a mask outside.` });
  else if (aqiVal > 150 && hasPrev && prevAqi !== -1 && prevAqi <= 150)
    alerts.push({ key: "aqi", sev: 2, text: `Air quality turned unhealthy. AQI ${aqiVal}. A mask is a good idea outside.` });

  const pool = (!hasPrev || !recent)
    ? alerts.filter(a => a.sev >= 3) : alerts;
  const fresh = [];
  for (const a of pool) {
    const seen = await cacheGet("alert/" + loc + "/" + a.key)
      .catch(() => null);
    if (seen && a.sev <= seen.sev) continue;
    fresh.push(a);
  }
  // Step 2 danger state for this place.
  const danger = {};
  if (isThunder(code)) danger.thunder = 3;
  else if (agg.thunderNext) danger.thunder = 2;
  if (code === 65 || code === 82) danger.heavy_rain = 3;
  if (nowRaining) { danger.rain_now = 2; danger.rain_start = 2; }
  else if (agg.rainProbNext >= 50 || agg.minutelyRain >= 0.5)
    danger.rain_start = (agg.rainProbNext >= 80 ||
      agg.rainAmtNext >= 5) ? 3 : 2;
  if (feels >= 40) danger.heat = 3;
  else if (feels >= 38) danger.heat = 2;
  if (gustNext >= 50) danger.wind = 3;
  else if (gustNext >= 40) danger.wind = 2;
  if (aqiVal > 300) danger.aqi = 3;
  else if (aqiVal > 150) danger.aqi = 2;
  const scope = p.id + "@" + loc;
  let delivered = true, keptPending = true;
  let step2EventId = null, step2AlertId = null;
  let step2Title = "", step2Body = "";
  if (fresh.length) {
    const keys = fresh.map(a => a.key);
    const maxSev = Math.max(...fresh.map(a => a.sev));
    const meta = bundleMeta(fresh.map(a =>
      ({ ...a, titlePlace: p.name })), now);
    const title = meta.title;
    const prevActive = (await activeList(scope)).find(e =>
      e.expiresAt > now &&
      (e.keys || []).some(k => keys.includes(k))) || null;
    const isUpdate = !!prevActive;
    const eventId = isUpdate ? prevActive.eventId
      : await resolveEventId(scope, keys, maxSev, now)
        .catch(() => makeEventId(scope, keys, maxSev, now));
    const body = bodyWithAction(
      fresh.map(a => a.text).join("\n"),
      { ...meta, keys, eventId }, maxSev) +
      `\n${p.name} - now ${Math.round(temp)}°C, ${condition(code)}`;
    step2EventId = eventId;
    step2Title = title; step2Body = body;
    const alertId = p.id + "-" + keys.join("+") + "-" + maxSev +
      "-" + now.toString(36) + "-" + hashStr("dual|" + eventId);
    step2AlertId = alertId;
    keptPending = await pendingStore({ alertId, eventId,
      replaceEvent: isUpdate,
      key: keys[0], keys, place: p.name, placeId: p.id, title,
      hazard: meta.hazard, expiresAt: meta.expiresAt,
      body, sev: maxSev, createdAt: now,
      action: isUpdate ? "update" : "",
      prevAlertId: isUpdate ? (prevActive.alertId || "") : "",
      scopeKind: "dual",
      lastPushAt: token ? now : null }).catch(() => false);
    if (token) {
      const r = await sendPush(env, token, {
        title, body, ttlSec: ttlSecUntil(meta.expiresAt, now),
        dataOnly: isUpdate,
        data: { type: "alert", alertId,
          action: isUpdate ? "update" : "",
          prevAlertId: isUpdate ? (prevActive.alertId || "") : "",
          scopeKind: "dual",
          ...eventData(eventId, keys, p.name, p.id, meta),
          sev: String(maxSev), title, body, ts: String(now) },
        tag: keys[0],
      }).catch(() => ({ ok: false }));
      delivered = !!r.ok;
      await recordDelivery(alertId, { eventId, keys, place: p.name,
        placeId: p.id, key: keys[0], sev: maxSev, createdAt: now,
        sentAt: Date.now(), fcmOk: delivered }).catch(() => {});
    } else {
      delivered = false; // burn needs both legs (as primary)
      await recordDelivery(alertId, { eventId, keys, place: p.name,
        placeId: p.id, key: keys[0], sev: maxSev, createdAt: now,
        sentAt: null, fcmOk: false, noToken: true }).catch(() => {});
    }
  }
  if (fresh.length && delivered && keptPending) {
    const keys = fresh.map(a => a.key);
    const maxSev = Math.max(...fresh.map(a => a.sev));
    const meta2 = bundleMeta(fresh, now);
    if (!await activePut(scope, { eventId: step2EventId,
      alertId: step2AlertId, keys, sev: maxSev,
      hazard: meta2.hazard,
      title: step2Title || meta2.title, body: step2Body,
      scopeKind: "dual",
      place: p.name, placeId: p.id,
      nonNormal: meta2.nonNormal, expiresAt: meta2.expiresAt,
      clear: 0, updatedAt: now }))
      sources["place_" + p.id + "_activeSaveFailed"] = true;
  }
  { // sweep even when fresh delivery failed (exceptEventId
    // protects the fresh episode); failed fresh used to
    // block older episodes' cancel/update indefinitely.
    await step2Sweep(env, token, scope, danger, now, active => {
      const sev = Math.max(...(active.keys || [])
        .map(k => danger[k] || 0));
      if (!sev) return null;
      const hazard = hazardFromKeys(
        (active.keys || []).join(","), sev, active.body || "");
      const title = p.name + ": " +
        titleForHazard(hazard, String(active.title || "")
          .replace(p.name + ": ", ""));
      return { sev, hazard, title, keys: active.keys,
        expiresAt: now + hazardExpiryMs(hazard, sev),
        body: bodyWithAction(
          `${title} update. ${p.name} - now ` +
          `${Math.round(temp)}°C, ${condition(code)}`,
          { hazard, keys: active.keys,
            nonNormal: active.nonNormal,
            eventId: active.eventId,
            scopeKind: active.scopeKind }, sev) };
    }, { exceptEventId: step2EventId, scopeKind: "dual",
      // Primary-only hazards are never evaluated here
      // (no fog evidence/TAF/lightning/route check), so
      // their absence is unknown, never "gone": a place
      // moving primary -> secondary must not false
      // all-clear a live fog (or lightning/route) episode
      // in 2 checks. It expires or primary re-checks it.
      unknown: new Set(["fog", "fog_taf", "lightning",
        "route_emergency", ...(aqiKnown ? [] : ["aqi"])]) })
      .catch(() => "");
  }
  if (delivered && keptPending) {
    const writes = [["baseline/" + loc, {
      temp, feels, code, precip, gustNext, at: now,
      tempAt: tempGate.action === "hold" && prevRaw
        ? (prevRaw.tempAt || prevRaw.at || now) : now,
      ...secondaryBaselineKeep(prevRaw, tempGate.action),
      aqi: aqiKnown ? aqiVal
        : (prevRaw && Number.isFinite(prevRaw.aqi)
            ? prevRaw.aqi : -1),
      aqiAt: aqiKnown
        ? now - (aqiTier.age || 0) * 60000
        : (prevRaw && (prevRaw.aqiAt || prevRaw.at)) || 0,
      departAlertFor: prevRaw ? prevRaw.departAlertFor || 0 : 0,
    }, 7 * 24 * 3600]];
    for (const a of fresh)
      writes.push(["alert/" + loc + "/" + a.key,
        { sev: a.sev, at: now }, dedupeWindowSec(a.key)]);
    try { await cachePutMany(writes, true); }
    catch { sources["place_" + p.id + "_persistFailed"] = true; }
  }
  return fresh.map(a => a.key);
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
  // CAS claim on the episode record: the old plain
  // read-modify-write let overlapping runs both count the
  // same failure / both alert the same episode, and a
  // swallowed state write re-alerted next check. Only the
  // CAS winner alerts; a lost/failed claim retries next
  // check instead of duplicating.
  if (ok) {
    let claim = null;
    const r = await casKv("source-down", cur0 => {
      claim = null;
      const cur = cur0 || { fails: 0 };
      if (cur.alertedAt && (!cur.recoveryClaimAt ||
          now - cur.recoveryClaimAt > 10 * 60000)) {
        claim = { alertId: cur.alertId };
        return { value: { ...cur, fails: 0, at: now,
          recoveryClaimAt: now }, result: "recover" };
      }
      if (cur.fails || cur.alertedAt)
        return { value: { fails: 0, at: now },
          result: "clear" };
      return { abort: true, result: "none" };
    }, 7 * 24 * 3600).catch(() => null);
    if (!r || r.result !== "recover" || !claim) return;
    const alertId = "source-ok-" + now.toString(36);
    const title = "Weather source back";
    const body = "Open-Meteo is answering again. " +
      `Server weather checks are normal.\n${place}`;
    const eventId = makeEventId("source@" + slugId(place, "primary"),
      ["source_ok"], 1, now);
    const meta = { hazard: "source_back", createdAt: now,
      expiresAt: now + hazardExpiryMs("source_back", 1) };
    const storedOk = await pendingStore({ alertId, eventId,
      key: "source_ok", keys: ["source_ok"], place,
      hazard: meta.hazard, expiresAt: meta.expiresAt,
      placeId: slugId(place, "primary"),
      title, body, sev: 1, createdAt: now, lastPushAt: now })
      .catch(() => false);
    if (!storedOk) {
      // Release the claim so the next ok check retries the
      // recovery notice instead of losing it.
      await casKv("source-down", cur =>
        cur && cur.recoveryClaimAt === now
          ? { value: { ...cur, recoveryClaimAt: 0 },
              result: true }
          : { abort: true, result: false },
        7 * 24 * 3600).catch(() => null);
      return;
    }
    if (claim.alertId)
      await pendingAck(claim.alertId).catch(() => {});
    await casKv("source-down", cur =>
      cur && cur.recoveryClaimAt === now
        ? { value: { fails: 0, at: now }, result: true }
        : { abort: true, result: false },
      7 * 24 * 3600).catch(() => null);
    if (token) await sendPush(env, token, {
      title, body, ttlSec: ttlSecUntil(meta.expiresAt, now),
      data: { type: "alert", alertId,
        ...eventData(eventId, ["source_ok"], place,
          slugId(place, "primary"), meta),
        sev: "1", title, body, ts: String(now) },
      tag: "source_ok",
    }).then(r2 => recordDelivery(alertId,
      { key: "source_ok", sev: 1, createdAt: now,
        sentAt: Date.now(), fcmOk: !!(r2 && r2.ok) }))
      .catch(() => {});
    return;
  }
  let claim = null;
  const r = await casKv("source-down", cur0 => {
    claim = null;
    const cur = cur0 || { fails: 0 };
    const fails = (cur.fails || 0) + 1;
    if (fails >= 2 && !cur.alertedAt) {
      const alertId = "source-down-" + now.toString(36);
      claim = { alertId, fails };
      return { value: { ...cur, fails, at: now,
        alertedAt: now, alertId }, result: "alert" };
    }
    return { value: { ...cur, fails, at: now },
      result: "count" };
  }, 7 * 24 * 3600).catch(() => null);
  if (!r || r.result !== "alert" || !claim) return;
  const { alertId, fails } = claim;
  const title = "Weather source problem";
  const body = `Main weather source (Open-Meteo) failed ${fails} ` +
    "checks in a row. Server alerts may be delayed until it " +
    `recovers.\n${place}`;
  const eventId = makeEventId("source@" + slugId(place, "primary"),
    ["source_down"], 2, now);
  const meta = { hazard: "source_problem", createdAt: now,
    expiresAt: now + hazardExpiryMs("source_problem", 2) };
  const storedDown = await pendingStore({ alertId, eventId,
    key: "source_down", keys: ["source_down"], place,
    hazard: meta.hazard, expiresAt: meta.expiresAt,
    placeId: slugId(place, "primary"),
    title, body, sev: 2, createdAt: now, lastPushAt: now })
    .catch(() => false);
  if (!storedDown) {
    // Release alertedAt (keep the fail count) so the next
    // failed check retries instead of silencing the episode.
    await casKv("source-down", cur =>
      cur && cur.alertId === alertId
        ? { value: { fails: cur.fails || fails, at: now },
            result: true }
        : { abort: true, result: false },
      7 * 24 * 3600).catch(() => null);
    return;
  }
  if (token) await sendPush(env, token, {
    title, body, ttlSec: ttlSecUntil(meta.expiresAt, now),
    data: { type: "alert", alertId,
      ...eventData(eventId, ["source_down"], place,
        slugId(place, "primary"), meta),
      sev: "2", title, body, ts: String(now) },
    tag: "source_down",
  }).then(r2 => recordDelivery(alertId,
    { key: "source_down", sev: 2, createdAt: now,
      sentAt: Date.now(), fcmOk: !!(r2 && r2.ok) }))
    .catch(() => {});
  await pingHealthFail(env).catch(() => {});
}

async function saveLastRun(now, sources, alertKeys, extra) {
  // Strict: a swallowed lastrun write read as a healthy
  // run (healthcheck pinged) while health/watchdog saw a
  // stale run and declared the server down. Throwing
  // records lastrun-error and skips the ping instead.
  await cachePut("lastrun", { at: new Date(now).toISOString(),
    sources, alerts: alertKeys, ...(extra || {}) },
    7 * 24 * 3600, true);
}

function routeExpired(sync, now) {
  if (sync.departure > 0) return now > sync.departure + 3 * 3600 * 1000;
  return sync.routeSetAt > 0 && now > sync.routeSetAt + 24 * 3600 * 1000;
}

async function routeAlerts(sync, now, prev) {
  const out = [];
  const rLat = sync.route.lat, rLon = sync.route.lon, rName = sync.route.name;
  const _hll = syncLatLonPure(sync, null, null);
  const homeLat = _hll.lat, homeLon = _hll.lon;
  const pts = [[rLat, rLon]];
  if (distKm(homeLat, homeLon, rLat, rLon) > 15)
    pts.push([(homeLat + rLat) / 2, (homeLon + rLon) / 2]);
  const departAt = sync.departure || 0;
  const departWindow = departAt > now && departAt - now <= 3 * 3600 * 1000;
  let emerg = null, emergSev = 0, departWhy = null, departSev = 0;
  let okPoints = 0;
  for (const [pLat, pLon] of pts) {
    const u = "https://api.open-meteo.com/v1/forecast?latitude=" + pLat +
      "&longitude=" + pLon +
      "&current=temperature_2m,weather_code,precipitation,wind_gusts_10m" +
      "&hourly=weather_code,precipitation_probability,precipitation,wind_gusts_10m" +
      "&timezone=Asia%2FDhaka&forecast_days=2";
    const counted = await ledgerCount("openmeteo", 1)
      .then(() => true).catch(() => false);
    if (!counted) break; // optional: fail closed, degraded
    const root = await fetchJson(u).catch(() => null);
    if (!root || !root.current) continue;
    okPoints++;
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
  // Internal ds/wsev: 4 thunder, 3 heavy rain, 2 wind, 1 rain
  // likely. Map to real severity (thunder/heavy = 3, wind = 2,
  // rain likely = 1) instead of every route alert being sev3
  // Emergency with dual-track + 6h pending.
  if (departWhy && (!prev || prev.departAlertFor !== departAt))
    out.push({ key: "route_departure",
      hazard: hazardFromText("", departWhy) ===
          "thunderstorm_now" ? "thunderstorm_coming"
          : hazardFromText("", departWhy),
      expiresAt: departAt > 0 ? departAt + 30 * 60 * 1000 : 0,
      sev: Math.min(3, Math.max(1, departSev)), text: departWhy });
  if (emerg) {
    const eSev = Math.min(3, Math.max(1, emergSev));
    const eHazard = hazardFromText("", emerg);
    out.push({ key: "route_emergency", hazard: eHazard,
      // Current danger expires on its own hazard clock,
      // not departure+30m: route checks run to
      // departure+3h, and a departure-tied expiry (days
      // away, or already past) lost/over-kept it.
      expiresAt: now + hazardExpiryMs(eHazard, eSev),
      sev: eSev, text: emerg });
  }
  // okPoints/totalPoints let the caller report degraded
  // when some/all route fetches failed (empty alerts alone
  // used to read as a healthy "ok" check).
  return { alerts: out, okPoints, totalPoints: pts.length };
}

// ---------------- sources ----------------

async function fetchMain(lat, lon) {
  const u = "https://api.open-meteo.com/v1/forecast?latitude=" + lat +
    "&longitude=" + lon +
    "&current=temperature_2m,apparent_temperature,precipitation,weather_code,cloud_cover,wind_gusts_10m,relative_humidity_2m,dew_point_2m" +
    "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,wind_gusts_10m,visibility,dew_point_2m,relative_humidity_2m" +
    "&minutely_15=precipitation,precipitation_probability,weather_code" +
    "&timezone=Asia%2FDhaka&forecast_days=2";
  const root = await fetchJson(u);
  const cur = root.current;
  if (!cur || cur.temperature_2m == null || cur.weather_code == null ||
      cur.precipitation == null || cur.wind_gusts_10m == null || !cur.time)
    throw new Error("main nodata");
  const curMs = parseDhakaIso(cur.time);
  if (!curMs || curMs - Date.now() > 30 * 60 * 1000
      || Date.now() - curMs > 3 * 3600 * 1000)
    throw new Error("main stale");
  // Local fog-saturation inputs: current RH/dew (hourly
  // bucket fallback), model visibility from the current
  // hourly bucket. Unknown stays NaN/-1, never a fake 0.
  const hourly = root.hourly || {};
  const hIdx = (hourly.time || []).findIndex(x =>
    x.startsWith(cur.time.slice(0, 13)));
  const hVal = name => hIdx >= 0 && hourly[name] &&
    hourly[name][hIdx] != null ? hourly[name][hIdx] : null;
  const rh = cur.relative_humidity_2m ?? hVal("relative_humidity_2m");
  const dew = cur.dew_point_2m ?? hVal("dew_point_2m");
  const modelVisM = hVal("visibility");
  return {
    temp: cur.temperature_2m,
    feels: cur.apparent_temperature ?? cur.temperature_2m,
    code: cur.weather_code, precip: cur.precipitation,
    gust: cur.wind_gusts_10m, cloudCover: cur.cloud_cover ?? -1,
    rh: rh ?? NaN, dew: dew ?? NaN,
    spread: dew != null ? cur.temperature_2m - dew : NaN,
    modelVisM: modelVisM != null ? modelVisM : -1,
    curTime: cur.time, hourly, minutely: root.minutely_15 || {},
  };
}

function aggregates(main, now) {
  const h = main.hourly;
  const ht = h.time || [], hTemp = h.temperature_2m || [],
    hProb = h.precipitation_probability || [], hPrec = h.precipitation || [],
    hCode = h.weather_code || [], hGust = h.wind_gusts_10m || [];
  const idx = ht.findIndex(x => x.startsWith(main.curTime.slice(0, 13)));
  let rainProbNext = 0, rainAmtNext = 0, thunderNext = false, gustNext = main.gust;
  let rainProb1h = 0; // v4.19 calibration horizon: next hourly bucket
  let tempIn3h = main.temp;
  if (idx >= 0) {
    for (let i = idx; i < Math.min(idx + 2, ht.length); i++) {
      rainProbNext = Math.max(rainProbNext, hProb[i] || 0);
      rainAmtNext += hPrec[i] || 0;
      if (isThunder(hCode[i])) thunderNext = true;
      gustNext = Math.max(gustNext, hGust[i] || 0);
    }
    rainProb1h = hProb[idx + 1] || 0;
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
  return { rainProbNext, rainProb1h, rainAmtNext, thunderNext, gustNext, tempIn3h,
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
      return { model: m, temp: cur.temperature_2m, code: cur.weather_code ?? -1,
        precip: cur.precipitation || 0, gust: cur.wind_gusts_10m || 0,
        cloud: cur.cloud_cover ?? -1 };
    } catch { return null; }
  }));
  const okAll = results.filter(Boolean);
  if (okAll.length < 2) return null;
  // Outlier rejection: a model >4C from the median never
  // moves the canonical temperature.
  const allT = okAll.map(x => x.temp).sort((a, b) => a - b);
  const med0 = allT[Math.floor(allT.length / 2)];
  const ok = okAll.filter(x => Math.abs(x.temp - med0) <= 4);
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
  const clearVotes = ok.length - thunderVotes - rainVotes - cloudyVotes;
  const agreement = Math.round(100 * Math.max(thunderVotes, rainVotes,
    cloudyVotes, clearVotes) / ok.length);
  return { temp: medT, codeVote, precip: precs[Math.floor(precs.length / 2)],
    gust: gusts[Math.floor(gusts.length / 2)], answered: ok.length,
    members: ok.map(x => x.model).sort().join(","),
    cloudMean, cloudyVotes, thunderVotes, rainVotes, agreement };
}

async function fetchAqi(lat, lon) {
  await ledgerCount("openmeteo", 1); // optional: fail closed
  const u = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" +
    lat + "&longitude=" + lon + "&current=pm2_5,us_aqi&timezone=Asia%2FDhaka";
  const cur = (await fetchJson(u)).current;
  if (!cur || cur.us_aqi == null) throw new Error("aqi nodata");
  return cur.us_aqi;
}

// Exact METAR present-weather token -> phenom: 2 exact FG,
// 1 partial/patchy/vicinity FG, -1 haze/smoke, 0 none.
// Intensity +/- stripped; substrings never match (BR, FZRA
// etc. stay 0), so a far station cannot invent fog.
function metarPhenom(tokens) {
  let phenom = 0;
  for (const raw of tokens || []) {
    const t = String(raw).toUpperCase().replace(/^[+-]+/, "");
    if (t === "FG" || t === "FZFG") phenom = Math.max(phenom, 2);
    else if (["MIFG", "BCFG", "PRFG", "VCFG"].includes(t))
      phenom = Math.max(phenom, 1);
    else if ((t === "HZ" || t === "FU") && phenom === 0)
      phenom = -1;
  }
  return phenom;
}
// METAR visibility (statute miles) -> metres, mirroring
// Java metarVisibM: number, "10+", fraction "1/2",
// mixed "1 1/2". parseFloat alone read "1/2" as 1 mile
// (clear) instead of 805 m (fog).
function metarVisibM(v) {
  let miles = -1;
  if (typeof v === "number") miles = v;
  else if (typeof v === "string") {
    const t = v.trim();
    // Strict shapes only, Java mirror identical:
    // integer/decimal, integer+ ("10+"), one proper
    // fraction ("1/2"), one mixed number ("1 1/2").
    // "1 1 1/2" / "1/2 1/2" / "1 3/2" / "3/2" /
    // "1.5/2" / "1/2+" are malformed -1, never summed.
    if (/^[0-9]+\+$/.test(t)) miles = Number(t.slice(0, -1));
    else if (/^[0-9]+(\.[0-9]+)?$/.test(t)) miles = Number(t);
    else if (/^[0-9]+\/[0-9]+$/.test(t)) {
      const [num, den] = t.split("/").map(Number);
      if (!den || num > den) return -1;
      miles = num / den;
    } else if (/^[0-9]+ [0-9]+\/[0-9]+$/.test(t)) {
      const [whole, frac] = t.split(" ");
      const [num, den] = frac.split("/").map(Number);
      if (!den || num >= den) return -1;
      miles = Number(whole) + num / den;
    } else return -1;
  }
  if (!Number.isFinite(miles) || miles < 0) return -1;
  return miles * 1609.34;
}
function metarCloudPct(cover) {
  switch (String(cover || "").toUpperCase()) {
    case "CLR": case "SKC": case "NSC": case "CAVOK": return 0;
    case "FEW": return 25;
    case "SCT": return 50;
    case "BKN": return 75;
    case "OVC": case "VV": return 100;
    default: return -1;
  }
}

// METAR duplicate merge (pure, mirrors the app): same
// station, same obsTime duplicates merge deterministically
// (JSON order must not decide): lowest present visibility,
// highest phenom, highest present cloud, farthest distance
// (never inflate weight); conflicting temperatures become
// null (no verifier may pick a side). A newer obs wins
// outright. Mirrors WeatherEngine metarSky merge.
function metarMergePure(a, b) {
  if (!a) return b;
  if (!b) return a;
  if (a.obsMs !== b.obsMs) return a.obsMs > b.obsMs ? a : b;
  const vis = a.visM >= 0 && b.visM >= 0
    ? Math.min(a.visM, b.visM)
    : Math.max(a.visM != null ? a.visM : -1,
        b.visM != null ? b.visM : -1);
  const cloud = Math.max(
    a.cloudPct != null ? a.cloudPct : -1,
    b.cloudPct != null ? b.cloudPct : -1);
  const ta = Number.isFinite(a.tempC) ? a.tempC : null;
  const tb = Number.isFinite(b.tempC) ? b.tempC : null;
  // Conflict is a sentinel, not missing: a third
  // duplicate must not resurrect one side.
  const tempConflict = !!(a.tempConflict || b.tempConflict ||
    (ta != null && tb != null && ta !== tb));
  const tempC = tempConflict ? null
    : (ta != null ? ta : tb);
  const id = String(a.id || "") <= String(b.id || "")
    ? a.id : b.id;
  return { ...a, id,
    distKm: Math.max(a.distKm, b.distKm),
    visM: vis, cloudPct: cloud,
    phenom: Math.max(a.phenom || 0, b.phenom || 0),
    tempC, tempConflict,
    o: tempConflict ? { ...(a.o || b.o || {}),
        temp: undefined }
      : ta != null ? a.o : b.o };
}
// Deterministic station tie-breaks (array/Map order must
// not decide an equal tier+distance pick, app parity):
// phenom/fogDesc desc, vis asc (missing last), cloud
// desc, newest obs/rep, then station id.
function metarPickBetterPure(a, b) {
  if (!b) return true;
  if (a.phenom !== b.phenom) return a.phenom > b.phenom;
  const av = a.visM >= 0 ? a.visM : Infinity;
  const bv = b.visM >= 0 ? b.visM : Infinity;
  if (av !== bv) return av < bv;
  const ac = a.cloudPct != null ? a.cloudPct : -1;
  const bc = b.cloudPct != null ? b.cloudPct : -1;
  if (ac !== bc) return ac > bc;
  if (a.obsMs !== b.obsMs) return a.obsMs > b.obsMs;
  return String(a.id || "") < String(b.id || "");
}
function bmdPickBetterPure(a, b) {
  if (!b) return true;
  const af = a.fogDesc || 0, bf = b.fogDesc || 0;
  if (af !== bf) return af > bf;
  const av = a.visM >= 0 ? a.visM : Infinity;
  const bv = b.visM >= 0 ? b.visM : Infinity;
  if (av !== bv) return av < bv;
  const ac = a.cloud != null ? a.cloud : -1;
  const bc = b.cloud != null ? b.cloud : -1;
  if (ac !== bc) return ac > bc;
  const ar = Math.max(a.visRep || 0, a.pwRep || 0,
    a.cloudRep || 0);
  const br = Math.max(b.visRep || 0, b.pwRep || 0,
    b.cloudRep || 0);
  if (ar !== br) return ar > br;
  return String(a.id || "") < String(b.id || "");
}
// METAR station pick (pure, mirrors the app): evidence
// tier before distance, exactly as WeatherEngine
// metarSky. Tier 1 = fresh (<=75 min, not >5 min
// future-dated) visibility or exact FG; tier 2 = fresh
// cloud only; a fresh obs with no usable field is a
// zero-vote row and is skipped, so a cloud-only or
// empty nearest station never shadows a farther real
// fog/visibility station. Within a tier nearest wins,
// equal distance by metarPickBetterPure.
function metarPickPure(stations, now) {
  let best = null, bestTier = 3, cloudCand = null;
  for (const st of stations || []) {
    if (!st || !(st.distKm >= 0) || st.distKm > 90) continue;
    if (!(st.obsMs > 0) || now - st.obsMs > 75 * 60 * 1000 ||
        st.obsMs > now + 5 * 60 * 1000) continue;
    let tier = (st.visM >= 0 || st.phenom === 2) ? 1
      : st.cloudPct >= 0 ? 2 : 3;
    if (tier >= 3) continue;
    if (tier === 1 && st.distKm > 45) tier = 2;
    if (st.cloudPct >= 0 && st.distKm <= 45 &&
        (!cloudCand || st.distKm < cloudCand.distKm ||
          (st.distKm === cloudCand.distKm &&
            metarPickBetterPure(st, cloudCand))))
      cloudCand = st;
    if (!best || tier < bestTier ||
        (tier === bestTier &&
          (st.distKm < best.distKm ||
            (st.distKm === best.distKm &&
              metarPickBetterPure(st, best))))) {
      best = st; bestTier = tier;
    }
  }
  if (best && !(best.cloudPct >= 0) && cloudCand)
    // Borrowed cloud keeps its OWN obs time and
    // distance: fogSkyPure must not age/weight it as
    // the pick's (app metarSky cols 8-9 parity).
    return { ...best, cloudPct: cloudCand.cloudPct,
      cloudObsMs: cloudCand.obsMs,
      cloudDistKm: cloudCand.distKm };
  return best;
}
// BMD station pick (pure, mirrors the app): evidence
// tier before distance, exactly as WeatherEngine
// extraSkyVote. Tier 1 = fresh (<=180 min, not
// future-dated) visibility or fresh FOG present-weather
// (a fog-description-only station still counts);
// tier 2 = fresh cloud only. A fresh NON-fog
// present-weather alone is a zero-vote row and must not
// shadow a farther real-fog station. Within a tier
// nearest wins, equal distance by bmdPickBetterPure.
function bmdPickPure(stations, now) {
  let best = null, bestTier = 3, cloudCand = null;
  for (const st of stations || []) {
    if (!st || !(st.d >= 0) || st.d > 60) continue;
    const fresh = rep => rep > 0 &&
      now - rep <= 180 * 60 * 1000 &&
      rep <= now + 5 * 60 * 1000;
    // Exact fog desc (phenom 2) alone is tier 1; a
    // partial desc (1) votes only beside fresh vis.
    let tier = ((st.visM >= 0 && fresh(st.visRep)) ||
        (st.fogDesc === 2 && fresh(st.pwRep))) ? 1
      : (st.cloud >= 0 && fresh(st.cloudRep)) ? 2 : 3;
    if (tier >= 3) continue;
    if (tier === 1 && st.d > 45) tier = 2;
    if (st.cloud >= 0 && fresh(st.cloudRep) && st.d <= 45 &&
        (!cloudCand || st.d < cloudCand.d ||
          (st.d === cloudCand.d &&
            bmdPickBetterPure(st, cloudCand))))
      cloudCand = st;
    if (!best || tier < bestTier ||
        (tier === bestTier &&
          (st.d < best.d ||
            (st.d === best.d &&
              bmdPickBetterPure(st, best))))) {
      best = st; bestTier = tier;
    }
  }
  if (best && cloudCand && cloudCand !== best &&
      !(best.cloud >= 0 &&
        now - best.cloudRep <= 180 * 60 * 1000 &&
        best.cloudRep <= now + 5 * 60 * 1000))
    return { ...best, cloud: cloudCand.cloud,
      cloudRep: cloudCand.cloudRep,
      cloudDistKm: cloudCand.d };
  return best;
}
// Google condition type -> phenom: exact FOG only is
// partial fog evidence (1); LIGHT_FOG/HAZE/etc. never
// invent a fog vote.
function googlePhenomPure(type) {
  return String(type || "").toUpperCase() === "FOG" ? 1 : 0;
}
// Google visibility distance -> metres, explicit unit
// only (mirrors app googleVisMetersPure): KILOMETERS
// x1000, MILES x1609.34, METERS as-is; anything else
// (missing/lowercase/unknown) is -1 unknown, never
// guessed km (metres read as km would fake clear on
// the primary alert path).
function googleVisMetersPure(d, unit) {
  if (!Number.isFinite(d) || d < 0) return -1;
  if (unit === "KILOMETERS") return d * 1000;
  if (unit === "MILES") return d * 1609.34;
  if (unit === "METERS") return d;
  return -1;
}
// BMD present-weather description -> phenom (mirrors
// app bmdFogPhenomPure). BMD WIS2 labels are WMO BUFR
// 0-20-003 text (verified live 2027-01-02):
// "FOG OR ICE FOG, SKY VISIBLE/INVISIBLE" is fog at
// the station now = exact (2); "...AT A DISTANCE..."
// (ww40, VCFG analogue) and "...IN PATCHES" (ww41,
// BCFG analogue) are partial (1), voting only beside
// measured visibility under 1 km; plain exact
// "FOG OR ICE FOG" is ww28, fog in the PRECEDING
// hour, not now = 0 (checked first: it prefixes
// every other fog label); shallow-fog labels
// "PATCHES"/"MORE OR LESS CONTINUOUS" (ww11/12, no
// FOG substring) are partial (1); MIST/HAZE = 0.
// The old includes("FOG") scored distance, patches
// and ceased fog all exact, and missed shallow fog.
function bmdFogPhenomPure(description) {
  const d = String(description || "").trim().toUpperCase();
  if (d === "FOG OR ICE FOG") return 0;
  if (d === "PATCHES" ||
      d === "MORE OR LESS CONTINUOUS" ||
      d.includes("SHALLOW")) return 1;
  if (!d.includes("FOG")) return 0;
  if (d.includes("AT A DISTANCE") ||
      d.includes("IN PATCHES") ||
      d.includes("PATCHES OF") ||
      d.includes("PATCHY") ||
      d.includes("VICINITY") ||
      d.includes("PARTIAL") ||
      d.includes("NEARBY")) return 1;
  return 2;
}

// NOAA raw METAR: only the current observation group.
// TEMPO/BECMG forecast groups and RMK remarks must never
// leak FG/visibility/cloud into the current reading.
function noaaMetarTokensPure(tokens) {
  const out = [];
  for (const t of tokens || []) {
    if (t === "TEMPO" || t === "BECMG" || t === "RMK") break;
    out.push(t);
  }
  return out;
}
// Fog episode baseline (pure, mirrors the app): rain /
// thunder checks (fog not evaluated) keep the episode;
// fogAlertAt is set to now only when the fog alert was
// actually in the delivered fresh bundle, so a dropped
// or deduped first confirmation does not burn the guard
// and a later re-alert refreshes the 6 h window. An
// undelivered confirmation with no recent alert stores
// likely (2) so the next check can still alert once.
function fogBaselinePure(o) {
  const prevState = o.prevFogState != null ? o.prevFogState
    : (o.prevCode === 45 || o.prevCode === 48) ? 3 : 0;
  // Legacy baseline (code 45, no fogAlertAt): seed the
  // guard from the baseline write time. Without it the
  // first confirmed check stored likely (2) guard-free
  // and the next check re-alerted the same episode once
  // dedupe expired (S4).
  const prevAt = o.prevFogAlertAt ||
    (o.prevFogState == null && (o.prevCode === 45 || o.prevCode === 48)
      ? o.prevBaselineAt || 0 : 0);
  const fogBaselineAt = o.fogEvaluated ? o.now
    : (o.prevFogBaselineAt || o.prevBaselineAt || undefined);
  if (!o.fogEvaluated)
    return { fogState: prevState,
      fogAlertAt: prevAt || undefined, fogBaselineAt };
  if (o.fogState === 3) {
    if (o.fogDelivered)
      return { fogState: 3, fogAlertAt: o.now,
        fogBaselineAt };
    const recent = prevAt > 0 &&
      o.now - prevAt < 6 * 3600 * 1000 &&
      o.now - prevAt >= -5 * 60 * 1000;
    const baselineRecent = o.prevBaselineAt > 0 &&
      o.now - o.prevBaselineAt <= 45 * 60 * 1000 &&
      o.now - o.prevBaselineAt >= -5 * 60 * 1000;
    // Continuous confirmed episode (prevState 3) with a
    // RECENT baseline: keep state 3 however old the
    // alert is, else the next check re-alerts the same
    // episode (app parity). After a long gap (>45 min)
    // the sev2 fog alert was pool-dropped as not-sudden;
    // storing 3 there lost it forever (next check due
    // read prev=3). Long gap + no recent alert stores
    // likely (2) so the next recent check alerts once,
    // exactly like the app. An undelivered first
    // confirmation also stores 2.
    return { fogState:
        recent || (prevState === 3 && baselineRecent) ? 3 : 2,
      fogAlertAt: prevAt || undefined, fogBaselineAt };
  }
  if (o.fogState === 2)
    return { fogState: 2, fogAlertAt: prevAt || undefined,
      fogBaselineAt };
  return { fogState: o.fogState,
    fogAlertAt: o.fogState < 0 ? undefined : prevAt || undefined,
    fogBaselineAt };
}

async function fetchMetar(lat, lon) {
  try {
    const bbox = [lat - 0.9, lon - 0.9, lat + 0.9, lon + 0.9]
      .map(x => x.toFixed(2)).join(",");
    const arr = await fetchJson(
      "https://aviationweather.gov/api/data/metar?bbox=" + bbox + "&format=json");
    // Latest observation per station first, then nearest
    // among FRESH (<=75 min, not future-dated) stations,
    // mirroring the app: a dead nearest station must not
    // shadow a live farther one.
    const byStation = new Map();
    for (const o of Array.isArray(arr) ? arr : []) {
      if (!validLatLon(o.lat, o.lon)) continue;
      const obs = (o.obsTime || 0) * 1000;
      if (!obs || obs > Date.now() + 5 * 60 * 1000) continue;
      const id = o.icaoId || o.stationId || o.name ||
        (Math.round(o.lat * 1000) + "," + Math.round(o.lon * 1000));
      const cur = byStation.get(id);
      if (!cur || obs >= cur.obsMs) {
        // Evidence fields up front: metarPickPure tiers
        // on them (app parity), fetch uses the winner's.
        const covers0 = [o.cover,
          ...(Array.isArray(o.clouds) ? o.clouds : [])
            .map(c => c && c.cover)];
        let cloudPct0 = Math.max(-1,
          ...covers0.map(metarCloudPct));
        let visM0 = metarVisibM(o.visib);
        if (String(o.cover || "").toUpperCase() === "CAVOK" ||
            (o.wxString || "").toUpperCase().split(/\s+/)
              .includes("CAVOK")) {
          if (visM0 < 0) visM0 = 10000;
          if (cloudPct0 < 0) cloudPct0 = 0;
        }
        const rec = { o, id, obsMs: obs,
          distKm: distKm(lat, lon, o.lat, o.lon),
          visM: visM0, cloudPct: cloudPct0,
          tempC: Number.isFinite(o.temp) ? o.temp : null,
          phenom: metarPhenom((o.wxString || "").split(/\s+/)) };
        // Equal-obsTime duplicates merge deterministically
        // (JSON order must not decide), app parity.
        byStation.set(id, cur && obs === cur.obsMs
          ? metarMergePure(cur, rec) : rec);
      }
    }
    const best = metarPickPure([...byStation.values()],
      Date.now());
    if (!best) throw new Error("metar nodata");
    const bestO = best.o;
    const cloudPct = best.cloudPct;
    const visM = best.visM;
    return { kind: 0, distKm: best.distKm, obsMs: best.obsMs,
      visM,
      phenom: best.phenom,
      cloudPct,
      cloudObsMs: best.cloudObsMs != null
        ? best.cloudObsMs : best.obsMs,
      cloudDistKm: best.cloudDistKm != null
        ? best.cloudDistKm : best.distKm,
      sky: cloudPct >= 0 ? cloudCode(0, cloudPct) : -1,
      fog: 0,
      // No raw-object fallback: a merged temp conflict
      // stays null, JSON order picks no side.
      tempC: best.tempC != null ? best.tempC : null };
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
    if (Date.now() - obsMs > 75 * 60 * 1000 ||
        obsMs > Date.now() + 5 * 60 * 1000)
      throw new Error("metar stale");
    let cloudPct = -1, visM = -1, tempC = null;
    const obsTok = noaaMetarTokensPure(tok.slice(ti + 1));
    for (const t of obsTok) {
      const cm = /^(CLR|SKC|NSC|FEW|SCT|BKN|OVC|VV)([0-9]{3}|\/\/\/)?(CB|TCU)?$/.exec(t);
      if (cm) cloudPct = Math.max(cloudPct, metarCloudPct(cm[1]));
      else if (t === "CAVOK") { visM = 10000; cloudPct = Math.max(cloudPct, 0); }
      else if (/^[0-9]{4}$/.test(t)) visM = parseInt(t, 10);
      else if (/^(M?[0-9]{2})\/(M?[0-9]{2})$/.test(t) && tempC == null)
        tempC = (t.startsWith("M") ? -1 : 1) *
          parseInt(t.replace("M", "").split("/")[0], 10);
    }
    const vghsDistKm = distKm(lat, lon, VGHS_LAT, VGHS_LON);
    return { kind: 0, distKm: vghsDistKm,
      obsMs, visM, phenom: metarPhenom(obsTok),
      cloudPct, cloudObsMs: obsMs,
      cloudDistKm: vghsDistKm,
      sky: cloudPct >= 0 ? cloudCode(0, cloudPct) : -1,
      fog: 0, tempC, via: "noaa" };
  }
}

// METAR temp pair for the accuracy gate: latest observation
// plus the previous one 15-105 min earlier, same station,
// observation timestamps (never fetch time). Trigger-only.
async function fetchMetarTempPair(lat, lon) {
  const bbox = [lat - 0.9, lon - 0.9, lat + 0.9, lon + 0.9]
    .map(x => x.toFixed(2)).join(",");
  const arr = await fetchJson(
    "https://aviationweather.gov/api/data/metar?bbox=" + bbox +
    "&format=json&hours=3");
  return metarPairPick(arr, lat, lon);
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

// BMD WIS2 SYNOP + WeatherAPI + OpenWeather + Google
// evidence rows for fogSkyPure (15 min tier; Google hourly).
// A row whose tier is not ok, or older than its cap, is
// dropped entirely (evidence absent, never a stale vote);
// observation age inside fogSkyPure gates kept rows again.
async function extraSkyVote(env, lat, lon, locKey, sources, night) {
  const rows = [];
  const jobs = [];
  // Parallel-slot reserve: all jobs pass tiered()'s budget
  // gate at nearly the same count, so each charges the
  // other jobs' expected spend (reserve) at its gate.
  // Fresh-cache hits return before the gate, unaffected.
  const skyReserve = 8;
  // forceAgeMs = evidence cap below: night TTLs (BMD 60,
  // Google 120) and the quota burn-slow TTL doubling
  // outlive the cap, so a still-"fresh" cached row was
  // dropped as evidence with no refetch and confirmed
  // fog vanished into unknown/likely (S1). Refetch at
  // the cap instead; ledger/budget/backoff still gate
  // it, and a failed refetch serves degraded, which the
  // filter drops as unknown (never a false clear).
  // Quota: Google night 120 -> effective 60 adds at
  // most 1 fetch in 02:00-04:00 (~25/day vs 45 cap).
  jobs.push(tiered("bmd", locKey, (night ? 60 : 15) * 60, () => fetchBmd(lat, lon),
      { reserve: skyReserve, forceAgeMs: 30 * 60 * 1000 })
    .then(r => { if (r && r.row) rows.push({ name: "bmd", row: r.row });
      sources.bmd = tierSourceStatus("bmd", r); }).catch(() => { sources.bmd = tierSourceStatus("bmd", null); }));
  if (env.WEATHERAPI_KEY) jobs.push(
    tiered("weatherapi", locKey, (night ? 30 : 10) * 60, () => fetchWeatherApi(env, lat, lon), { quotaName: "weatherapi", reserve: skyReserve, forceAgeMs: 30 * 60 * 1000 })
      .then(r => { if (r) rows.push({ name: "weatherapi", row: r }); sources.weatherapi = tierSourceStatus("weatherapi", r); })
      .catch(() => { sources.weatherapi = tierSourceStatus("weatherapi", null); }));
  if (env.OPENWEATHER_KEY) jobs.push(
    tiered("openweather", locKey, (night ? 30 : 10) * 60, () => fetchOpenWeather(env, lat, lon), { quotaName: "openweather", reserve: skyReserve, forceAgeMs: 30 * 60 * 1000 })
      .then(r => { if (r) rows.push({ name: "openweather", row: r }); sources.openweather = tierSourceStatus("openweather", r); })
      .catch(() => { sources.openweather = tierSourceStatus("openweather", null); }));
  if (env.GOOGLE_WEATHER_KEY) jobs.push(
    tiered("google", locKey, (night ? 120 : 60) * 60, () => fetchGoogle(env, lat, lon), { quotaName: "google", reserve: skyReserve, forceAgeMs: 60 * 60 * 1000 })
      .then(r => { if (r) rows.push({ name: "google", row: r }); sources.google = tierSourceStatus("google", r); })
      .catch(() => { sources.google = tierSourceStatus("google", null); }));
  await Promise.all(jobs);

  const tierCapMin = { bmd: 30, weatherapi: 30,
    openweather: 30, google: 60 };
  // Kind-less rows are absent evidence, never guessed
  // votes (tier key bump in tiered() refetches pre-v5.31
  // cached shapes at once; this stays as a guard).
  const evidence = rows
    .filter(({ name, row }) => row && row.kind != null &&
      tierStatus[name] === "ok" &&
      !(tierAgeMin[name] != null &&
        tierAgeMin[name] > tierCapMin[name]))
    .map(({ row }) => row)
    .sort((a, b) => a.kind - b.kind);
  return { evidence, sky: -1, fog: 0, fogKnown: false };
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
    if (!rep || Date.now() - rep > 4 * 3600 * 1000 ||
        rep > Date.now() + 5 * 60 * 1000) continue;
    const d = distKm(lat, lon, sla, slo);
    if (d > 60) continue;
    const id = p.wigos_station_identifier || ("geo:" + Math.round(sla*1000) + "," + Math.round(slo*1000));
    let st = stations.get(id);
    if (!st) { st = { id, d, rep: 0, visM: -1, visRep: 0, cloud: -1, cloudRep: 0, fogDesc: 0, fogRep: 0, pwRep: 0 }; stations.set(id, st); }
    else if (d > st.d) st.d = d; // duplicate coords: farthest, never inflate
    const numVal = Number.isFinite(p.value) ? p.value
      : (typeof p.value === "string" &&
          p.value.trim() !== "" &&
          Number.isFinite(Number(p.value))
          ? Number(p.value) : NaN);
    // Same station+field+reportTime duplicates merge
    // deterministically (JSON order must not decide):
    // lowest visibility, highest cloud, highest fog
    // phenom wins the tie. Mirrors the app.
    if (p.name === "horizontal_visibility" &&
        Number.isFinite(numVal) && rep >= st.visRep) {
      st.visM = rep === st.visRep
        ? (st.visM >= 0 && numVal >= 0
            ? Math.min(st.visM, numVal)
            : st.visM >= 0 ? st.visM
            : numVal >= 0 ? numVal
            : Math.min(st.visM, numVal))
        : numVal;
      st.visRep = rep; st.rep = Math.max(st.rep, rep);
    } else if (p.name === "cloud_cover_total" &&
        Number.isFinite(numVal) && rep >= st.cloudRep) {
      st.cloud = rep === st.cloudRep && st.cloud >= 0
        ? Math.max(st.cloud, numVal) : numVal;
      st.cloudRep = rep; st.rep = Math.max(st.rep, rep);
    } else if (p.name === "present_weather" && rep >= st.pwRep) {
      // Latest present-weather only, with its own timestamp: an
      // old FOG description must not outlive a newer clear one,
      // nor vote fog hours later beside a fresh visibility.
      const ph = bmdFogPhenomPure(p.description);
      st.fogDesc = rep === st.pwRep
        ? Math.max(st.fogDesc, ph) : ph;
      st.pwRep = rep; st.rep = Math.max(st.rep, rep);
      st.fogRep = st.fogDesc ? rep : 0;
    }
  }
  // Nearest USEFUL station (mirrors the app): a dead
  // nearest station must not shadow a live farther one,
  // and a fog-description-only station still counts.
  const best = bmdPickPure([...stations.values()], Date.now());
  if (!best) throw new Error("bmd nodata");
  const nowMs = Date.now();
  // fogDesc already tombstones on the newest present
  // weather; a newer clear visibility (>=1500 m reported
  // after the fog description) also turns it off, so a
  // sticky FOG description cannot outlive measured clear.
  const fogPhenom = best.fogDesc &&
    !(best.visM >= 1500 && best.visRep > best.fogRep)
    ? best.fogDesc : 0;
  const fogDesc = fogPhenom > 0;
  const visFog = best.visM >= 0 && best.visM < 1000 &&
    nowMs - best.visRep <= 2 * 3600 * 1000;
  const descFog = fogPhenom === 2 &&
    nowMs - best.fogRep <= 2 * 3600 * 1000;
  // Per-field report times: fogSkyPure ages visibility,
  // fog description and cloud by their OWN timestamps,
  // so an old fog description never borrows a fresh
  // visibility's age (and fresh fog is never cancelled
  // by an old clear visibility). obsMs stays the newest
  // field time for tier/cache bookkeeping only.
  return {
    row: { kind: 1, distKm: best.d,
      obsMs: Math.max(best.visRep || 0, best.pwRep || 0,
        best.cloudRep || 0),
      visObsMs: best.visRep || 0,
      phenomObsMs: fogDesc ? best.fogRep || 0
        : best.pwRep || 0,
      cloudObsMs: best.cloudRep || 0,
      cloudDistKm: best.cloudDistKm != null
        ? best.cloudDistKm : best.d,
      visM: best.visM, phenom: fogPhenom,
      cloudPct: best.cloud,
      sky: best.cloud >= 0 &&
        nowMs - best.cloudRep <= 2 * 3600 * 1000
        ? cloudCode(0, best.cloud) : -1,
      visAt: best.visRep || 0,
      fog: visFog || descFog ? 1 : 0,
      fogAt: visFog ? best.visRep : descFog ? best.fogRep : 0 },
    freshNear: best.d <= 40 && nowMs - best.rep <= 2 * 3600 * 1000,
    rep: best.rep, distKm: best.d,
  };
}

async function fetchWeatherApi(env, lat, lon) {
  const u = "https://api.weatherapi.com/v1/current.json?key=" +
    encodeURIComponent(env.WEATHERAPI_KEY) + "&q=" + lat + "," + lon + "&aqi=no";
  const cur = (await fetchJson(u)).current;
  if (!cur) throw new Error("weatherapi nodata");
  const visM = cur.vis_km != null ? cur.vis_km * 1000 : -1;
  const condCode = cur.condition ? cur.condition.code : null;
  return { kind: 2, distKm: -1,
    tempC: Number.isFinite(cur.temp_c) ? cur.temp_c : null,
    phenom: condCode === 1135 || condCode === 1147 ? 2 : 0,
    cloudPct: cur.cloud != null ? cur.cloud : -1,
    sky: cur.cloud != null ? cloudCode(0, cur.cloud) : -1, visM,
    fog: visM >= 0 && visM < 1000 ? 1 : 0,
    obsMs: cur.last_updated_epoch ? cur.last_updated_epoch * 1000 : 0 };
}

async function fetchOpenWeather(env, lat, lon) {
  // Classic free Current Weather only, never One Call.
  const u = "https://api.openweathermap.org/data/2.5/weather?lat=" + lat +
    "&lon=" + lon + "&appid=" + encodeURIComponent(env.OPENWEATHER_KEY) +
    "&units=metric";
  const root = await fetchJson(u);
  const visM = root.visibility != null ? root.visibility : -1;
  const cloudPct = root.clouds && root.clouds.all != null
    ? root.clouds.all : -1;
  return { kind: 3, distKm: -1,
    phenom: (Array.isArray(root.weather) ? root.weather : [])
      .some(w => w && Number(w.id) === 741) ? 2 : 0,
    cloudPct,
    sky: cloudPct >= 0 ? cloudCode(0, cloudPct) : -1,
    visM, fog: visM >= 0 && visM < 1000 ? 1 : 0,
    obsMs: root.dt ? root.dt * 1000 : 0 };
}

async function fetchGoogle(env, lat, lon) {
  const u = "https://weather.googleapis.com/v1/currentConditions:lookup?key=" +
    encodeURIComponent(env.GOOGLE_WEATHER_KEY) +
    "&location.latitude=" + lat + "&location.longitude=" + lon +
    "&unitsSystem=METRIC";
  const root = await fetchJson(u);
  let visM = -1;
  if (root.visibility && root.visibility.distance != null) {
    visM = googleVisMetersPure(root.visibility.distance,
      root.visibility.unit);
  }
  const type = root.weatherCondition ? root.weatherCondition.type || "" : "";
  const fog = visM >= 0 ? visM < 1000
    : googlePhenomPure(type) === 1;
  return { kind: 4, distKm: -1,
    phenom: googlePhenomPure(type),
    cloudPct: root.cloudCover != null ? root.cloudCover : -1,
    sky: root.cloudCover != null ? cloudCode(0, root.cloudCover) : -1,
    visM, fog: fog ? 1 : 0,
    obsMs: root.currentTime ? Date.parse(root.currentTime) || 0 : 0 };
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

// Xweather lightning: risk-gated (3 min thunder risk / 5 min rain
// risk), daily cap 30 (emergency 60 only if monthly pace <70%),
// monthly ledger cap 900, 401/429 stops polling for the month.
function lightningRiskLevel(code, thunderNext, nowRaining, rainProbNext, minutelyProb, gustNext) {
  if (isThunder(code) || thunderNext) return 2;
  if (nowRaining || rainProbNext >= 70 || minutelyProb >= 70 ||
      (rainProbNext >= 50 && gustNext >= 40)) return 1;
  return 0;
}

// Returns {alert, status}: status is truthful for /health
// sources — "polled/none" only when a real poll answered
// with no strike; blocked/capped/failed polls are degraded.
async function lightningAlert(env, lat, lon, risk, now) {
  const none = status => ({ alert: null, status });
  if (risk <= 0) return none("gated");
  const month = new Date(now).toISOString().slice(0, 7);
  const status = await cacheGet("xwstatus/" + month);
  // 401/429 blocks for the whole ledger month (the key is
  // month-scoped), not 24h: retrying daily burned polls
  // against a dead key / exhausted monthly quota.
  if (status && (status.kind === "401" || status.kind === "429"))
    return none("degraded:blocked-" + status.kind);
  const last = await cacheGet("xwlast");
  const interval = risk >= 2 ? 3 * 60 * 1000 : 5 * 60 * 1000;
  if (last && now - last.at < interval)
    return none(last.hit === false
      ? "throttled:none" : "throttled:recent-poll");
  // Daily cap: 30/day; emergency (risk 2) may use 60/day only
  // while monthly use is below 70% of the 900 cap.
  const dayKey = "xwday/" + dhakaDayKey(now);
  const dayRec = await cacheGet(dayKey);
  const dayUsed = dayRec ? dayRec.n || 0 : 0;
  // Ledger unreadable: assume the reserve is gone (30/day cap),
  // never grant the 60/day emergency allowance on unknown use.
  const monthUsed = await ledgerUsed("xweather")
    .catch(() => QUOTA.xweather.cap);
  const dayCap = (risk >= 2 && monthUsed < QUOTA.xweather.cap * 0.7) ? 60 : 30;
  if (dayUsed >= dayCap) return none("degraded:daily-cap");
  // Ledger first: a failed poll still costs accesses.
  if (!(await ledgerAllow("xweather", risk >= 2)))
    return none("degraded:quota-cap");
  // Atomic daily-cap claim: a concurrent run that filled the
  // cap after our read above stops this poll (the one ledger
  // count already spent is the conservative cost of the race).
  const dayClaim = await casKv(dayKey, cur => {
    const n = cur && Number.isFinite(cur.n) ? cur.n : 0;
    return n < dayCap
      ? { value: { n: n + 1 }, result: true }
      : { abort: true, result: false };
  }, 3 * 24 * 3600).catch(() => null);
  if (!dayClaim || !dayClaim.result)
    return none("degraded:daily-cap");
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
    return none(m.includes("401") || m.includes("403")
      ? "degraded:blocked-401"
      : m.includes("429") ? "degraded:blocked-429"
      : "degraded:fetch-failed");
  }
  const kind = lightningErrorKind(body);
  if (kind === "401" || kind === "429") {
    await cachePut("xwstatus/" + month, { kind, at: now }, 40 * 24 * 3600);
    return none("degraded:blocked-" + kind);
  }
  if (kind !== "ok") return none("degraded:fetch-failed");
  const hit = parseLightning(body, now);
  await cachePut("xwlast", { at: now, hit: !!hit }, 3600)
    .catch(() => {});
  if (!hit) return none("polled/none");
  return { alert: { key: "lightning", sev: 3,
    text: lightningText(hit) }, status: "alert" };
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
  if (!root || typeof root !== "object"
      || !root.success || !Array.isArray(root.response)) return null;
  let best = null, count = 0;
  for (const o of root.response) {
    if (!o || typeof o !== "object") continue;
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


// ---- v4.18 WeatherNext 3 shadow + calibration logging ----
// Shadow vote only: logged, never used for alert/display.
// Ensemble Mean endpoint verified live for Bangladesh point;
// model initializes every 6h, so tier TTL is 6h. Counted as
// 4 Open-Meteo calls (ensemble equivalent) in the ledger.
async function weatherNextShadow(lat, lon, locKey, sources) {
  // v4.19: shadow is optional logging; gate it by the
  // Open-Meteo ledger guard (>=90% of daily cap) so it can
  // never compete with main/blend alert calls.
  const omUsed = await ledgerUsed("openmeteo").catch(() => null);
  if (omUsed == null || omUsed >= QUOTA.openmeteo.cap * QUOTA_GUARD) {
    sources.weathernext = "skipped-quota";
    sources.weathernextShadow = "skipped-quota";
    return null;
  }
  const wn = await tiered("weathernext", locKey, 6 * 3600, async () => {
    await ledgerCount("openmeteo", 4); // shadow: fail closed
    const u = "https://ensemble-api.open-meteo.com/v1/ensemble?latitude=" +
      lat + "&longitude=" + lon +
      "&hourly=temperature_2m,precipitation" +
      "&models=google_weathernext3_ensemble_mean" +
      "&forecast_days=2&timezone=Asia%2FDhaka";
    const root = await fetchJson(u);
    const h = root.hourly || {};
    const times = h.time || [], temps = h.temperature_2m || [],
      precs = h.precipitation || [];
    const nowMs = Date.now();
    let idx = times.findIndex(t => parseDhakaIso(t) >= nowMs - 3600e3);
    if (idx < 0) idx = 0;
    if (temps[idx] == null) throw new Error("weathernext nodata");
    let rain3h = 0;
    for (let i = idx; i < Math.min(idx + 3, precs.length); i++)
      rain3h += precs[i] || 0;
    return { temp: temps[idx], rain3h: Math.round(rain3h * 100) / 100,
      at: times[idx] };
  }).catch(() => null);
  // v4.19 truthful degraded status, same shape as other sources.
  sources.weathernext = tierSourceStatus("weathernext", wn);
  sources.weathernextShadow = wn
    ? ("temp" + Math.round(wn.temp) + " rain3h" + wn.rain3h + "mm")
    : sources.weathernext;
  return wn;
}

// Logging only (alert thresholds unchanged): hourly sample of
// forecast vs later observation, rain/fog hit-miss, temp error,
// model agreement, source ages, alert counts. Stored in one
// state row, capped; summary exposed in authed /health.
async function calibrationLog(now, d) {
  const rec = await cacheGet("calibration").catch(() => null);
  const st = rec && rec.v === 1 ? rec : { v: 1, samples: [],
    score: { rainHit: 0, rainMiss: 0, rainFalse: 0, rainDry: 0,
      fogHit: 0, fogMiss: 0, fogFalse: 0, fogDry: 0,
      tempErrSum: 0, tempN: 0, alerts: {} } };
  for (const k of d.freshKeys)
    st.score.alerts[k] = (st.score.alerts[k] || 0) + 1;
  const last = st.samples[st.samples.length - 1];
  const dueSample = !last || now - last.at >= 55 * 60 * 1000;
  // v4.19: write only when something changed (hourly sample due
  // or alert counts moved); a 5-min run with neither must not
  // rewrite the calibration row every time.
  const changed = dueSample || d.freshKeys.length > 0 || !rec;
  if (dueSample) {
    const raining = isRainCode(d.code) || d.precip >= 0.1;
    const foggy = d.code === 45 || d.fogNow;
    // Evaluate the previous sample's +1h forecast against now,
    // only inside the 50-90 min window; older is expired and
    // never scored against stale truth.
    if (last && !last.evaluated
        && !calibrationAgeOk(now - last.at)) {
      if (now - last.at > 90 * 60 * 1000) {
        last.evaluated = true;
        last.expired = true;
      }
    } else if (last && !last.evaluated) {
      last.evaluated = true;
      // Rain horizon: score the +1h probability, not the
      // next-2h maximum (legacy samples fall back to 2h).
      const fcRain = (last.rainProb1h != null
        ? last.rainProb1h : last.rainProbNext) >= 50;
      if (fcRain && raining) st.score.rainHit++;
      else if (!fcRain && raining) st.score.rainMiss++;
      else if (fcRain && !raining) st.score.rainFalse++;
      else st.score.rainDry++;
      const fcFog = !!last.fogFc;
      if (fcFog && foggy) st.score.fogHit++;
      else if (!fcFog && foggy) st.score.fogMiss++;
      else if (fcFog && !foggy) st.score.fogFalse++;
      else st.score.fogDry++;
      if (last.tempFc1h != null) {
        st.score.tempErrSum += Math.abs(last.tempFc1h - d.temp);
        st.score.tempN++;
      }
    }
    st.samples.push({ at: now, temp: Math.round(d.temp * 10) / 10,
      code: d.code, precip: d.precip, rainProbNext: d.rainProbNext,
      rainProb1h: d.rainProb1h != null ? d.rainProb1h : null,
      tempFc1h: d.tempIn3h != null
        ? Math.round((d.temp + (d.tempIn3h - d.temp) / 3) * 10) / 10 : null,
      // Fog forecast = TAF dense-fog-soon, not current fog;
      // current fog is recorded separately as fogNow.
      fogFc: d.fogTaf ? 1 : 0,
      fogNow: d.fogNow || d.code === 45 ? 1 : 0,
      agreement: d.blend ? d.blend.agreement ?? null : null,
      blendAgeMin: tierAgeMin.blend ?? null,
      wnTemp: d.wn ? Math.round(d.wn.temp * 10) / 10 : null,
      wnRain3h: d.wn ? d.wn.rain3h : null,
      ages: { ...tierAgeMin } });
    if (st.samples.length > 720) st.samples = st.samples.slice(-720);
  }
  if (changed) {
    st.updatedAt = now;
    await cachePut("calibration", st, 90 * 24 * 3600);
  }
  return st;
}
function calibrationSummary(rec) {
  if (!rec || rec.v !== 1) return null;
  const sc = rec.score || {};
  return { samples: (rec.samples || []).length,
    updatedAt: rec.updatedAt || null,
    rain: { hit: sc.rainHit || 0, miss: sc.rainMiss || 0,
      falseAlarm: sc.rainFalse || 0, correctDry: sc.rainDry || 0 },
    fog: { hit: sc.fogHit || 0, miss: sc.fogMiss || 0,
      falseAlarm: sc.fogFalse || 0, correctDry: sc.fogDry || 0 },
    tempMae: sc.tempN ? Math.round(sc.tempErrSum / sc.tempN * 100) / 100 : null,
    tempN: sc.tempN || 0, alerts: sc.alerts || {} };
}

// ---------------- tiered cache + quota ledger ----------------

// Serve from cache while fresh; otherwise fetch (counting against
// the source quota ledger when quotaName is given) and cache.
// Record shape {v:2, at, data, retryAt, fails}: `at` is the last
// SUCCESSFUL fetch time and is NEVER advanced on failure (Bug3 —
// the old code rewrote `at` on every failure, so the 2xTTL stale
// guard could never trip and days-old values alerted as fresh).
// Backoff lives in retryAt only. Stale data may serve, marked
// degraded in tierStatus, only while age < 2xTTL; beyond that it
// returns null so no alert is built from it. Legacy records (no
// v:2) have an untrustworthy `at` (possibly failure-advanced), so
// they are never served: refetch now, or null/degraded on failure.
const tierErrors = {};
const tierStatus = {};
const tierAgeMin = {};
// In-isolate tier memory: if the D1/Cache write after a
// quota-counted fetch fails, the fresh data (and failure
// backoff) still serves from memory for its TTL instead
// of re-burning quota on the very next run.
const tierMemCache = new Map();
function tierSourceStatus(name, data) {
  if (data != null) return tierStatus[name] || "ok";
  return tierStatus[name] || ("err:" + (tierErrors[name] || "?"));
}
async function tiered(name, locKey, ttlSec, fetcher, quotaOpts) {
  const quotaName = typeof quotaOpts === "string" ? quotaOpts
    : quotaOpts && quotaOpts.quotaName;
  const emergency = !!(quotaOpts && quotaOpts.emergency);
  const forceAgeMs = (quotaOpts && quotaOpts.forceAgeMs) || 0;
  // Fog-evidence tiers changed row shape in v5.31
  // (kind/phenom/cloudPct/distKm) and again in v5.35
  // (borrowed-cloud cloudObsMs/cloudDistKm, BMD phenom
  // semantics): bump their key
  // so a pre-upgrade cached row (no kind, dropped by
  // the evidence filter while reading "ok"/fresh)
  // refetches on the first post-deploy check instead
  // of absenting station evidence for its whole TTL
  // (S3). One extra fetch per source, ledger-gated;
  // old keys simply expire. Other tiers keep their key.
  const key = "src/" +
    (["metar", "bmd", "weatherapi", "openweather",
      "google"].includes(name) ? "v3/" : "") +
    name + "/" + locKey;
  const now = Date.now();
  let hit = await cacheGet(key);
  const mem = tierMemCache.get(key);
  if (mem && (!hit || hit.v !== 2 ||
      (mem.at || 0) > (hit.at || 0) ||
      (mem.retryAt || 0) > (hit.retryAt || 0)))
    hit = mem;
  const legacy = !!(hit && hit.v !== 2);
  const baseTtlSec = ttlSec;
  // A future fetchedAt is corruption: it would read as fresh
  // until that future time. Treat it as no usable cache.
  const fetchedAt = hit && !legacy && hit.at &&
    hit.at <= now + 5 * 60 * 1000 ? hit.at : null;
  const ageMs = fetchedAt ? now - fetchedAt : Infinity;
  tierAgeMin[name] = fetchedAt ? Math.round(ageMs / 60000) : null;
  // Burn-rate slow: non-essential quota source at >=70% serves
  // cache for 2x TTL before fetching again. Ledger unreadable
  // slows too (fail closed for optional sources).
  if (quotaName && QUOTA[quotaName] && !QUOTA[quotaName].essential
      && !emergency) {
    const used = await ledgerUsed(quotaName)
      .catch(() => QUOTA[quotaName].cap);
    if (used >= QUOTA[quotaName].cap * QUOTA_SLOW) ttlSec *= 2;
  }
  const serveStale = (why) => {
    // Stale window is capped at 2x the BASE ttl: the burn-rate
    // slow doubling must not also double how old served data
    // may be (that was 4x TTL, e.g. 4h-old Google fog votes).
    if (hit && !legacy && fetchedAt && hit.data != null &&
        ageMs < baseTtlSec * 2000) {
      tierStatus[name] = "degraded:" + why + ":stale" +
        Math.round(ageMs / 60000) + "m";
      return hit.data;
    }
    tierStatus[name] = "degraded:" + why + ":no-data";
    return null;
  };
  if (!legacy && hit && ageMs < ttlSec * 1000
      && !(forceAgeMs && ageMs >= forceAgeMs)) {
    tierStatus[name] = "ok";
    return hit.data;
  }
  // Failure backoff window: do not hammer, serve stale-or-null.
  if (!legacy && hit && hit.retryAt && now < hit.retryAt)
    return serveStale("backoff");
  if (!optionalBudgetOk((quotaOpts && quotaOpts.reserve) || 0))
    return serveStale("budget");
  if (quotaName && !(await ledgerAllow(quotaName, emergency)))
    return serveStale("quota");
  try {
    const data = await fetcher();
    // A cache-write failure must not discard fresh data or be
    // misreported as a fetch failure (backoff + stale serve):
    // the data is in hand, use it; next run simply refetches.
    const rec = { v: 2, at: Date.now(), data,
      retryAt: 0, fails: 0 };
    tierMemCache.set(key, rec);
    if (tierMemCache.size > 64)
      tierMemCache.delete(tierMemCache.keys().next().value);
    await cachePut(key, rec, ttlSec + 2 * 24 * 3600)
      .catch(() => cachePut(key, rec,
        ttlSec + 2 * 24 * 3600).catch(() => {}));
    tierStatus[name] = "ok";
    tierAgeMin[name] = 0;
    delete tierErrors[name];
    return data;
  } catch (e) {
    tierErrors[name] = String(e && e.message || e);
    const fails = (hit && !legacy ? hit.fails || 0 : 0) + 1;
    // Quota sources back off longer so a dead source cannot burn
    // the monthly cap; both grow with consecutive failures.
    const baseMs = quotaName ? Math.max(15 * 60 * 1000, ttlSec * 500)
                             : 5 * 60 * 1000;
    const retryMs = Math.min(60 * 60 * 1000,
      baseMs * Math.pow(2, Math.min(fails - 1, 3)));
    const failRec = { v: 2, at: fetchedAt || 0,
      data: hit && !legacy ? hit.data : null,
      retryAt: now + retryMs, fails };
    tierMemCache.set(key, failRec);
    await cachePut(key, failRec, ttlSec + 2 * 24 * 3600)
      .catch(() => {});
    return serveStale("fetch-failed");
  }
}

// Count one attempt against the server-share cap; false = do not
// call. Hard stop at cap; at >=90% non-essential sources pause
// (stale cache is served by tiered()) so the last 10% is reserved
// for essential rain/lightning calls until the period resets.
function periodElapsedFrac(kind, nowMs) {
  const d = new Date(nowMs || Date.now());
  if (kind === "day")
    return (d.getUTCHours() * 3600 + d.getUTCMinutes() * 60) / 86400;
  const dim = new Date(Date.UTC(d.getUTCFullYear(),
    d.getUTCMonth() + 1, 0)).getUTCDate();
  return (d.getUTCDate() - 1 + d.getUTCHours() / 24) / dim;
}
async function ledgerAllow(name, emergency) {
  const q = QUOTA[name];
  if (!q) return true;
  const period = quotaPeriod(q.period);
  const key = "ledger/" + name + "/" + period;
  // Atomic check-and-increment (casKv): the old cacheGet+cachePut
  // pair let two concurrent invocations both read n, both pass
  // the cap/guard checks and both write n+1 — one call went
  // uncounted and the cap could be overshot at the boundary.
  // The decision is re-evaluated on the fresh value after any
  // lost race. A state error/conflict DENIES the optional quota
  // call (serve stale) rather than letting it run uncounted.
  const frac = periodElapsedFrac(q.period);
  try {
    const r = await casKv(key, cur => {
      const n = cur && Number.isFinite(cur.n) && cur.n > 0
        ? Math.floor(cur.n) : 0;
      if (n >= q.cap) return { abort: true, result: false };
      const pct = n / q.cap;
      // >=90%: essential only. Last 20% (>=80%): essential
      // emergency only, so a long risk month cannot burn the
      // emergency reserve.
      if (!q.essential && pct >= QUOTA_GUARD)
        return { abort: true, result: false };
      if (q.essential && pct >= QUOTA_RESERVE && !emergency)
        return { abort: true, result: false };
      // Pace-aware reserve gate: non-emergency calls pause
      // only when genuinely ahead of pace (>=70% spent and
      // pace >120% of period pace), so routine essential
      // calls are not starved mid-period while the emergency
      // reserve still survives to late period.
      if (!emergency && pct >= 0.7 && frac > 0.1
          && pct / frac > 1.2) return { abort: true, result: false };
      // v4.19: emergency beyond the reserve is pace-capped so
      // Rainbow/Xweather emergency fetching cannot exhaust the
      // period early. Hard cap above still applies; sev3 within
      // pace still allowed.
      if (emergency && !emergencyPaceOk(n, q.cap, frac))
        return { abort: true, result: false };
      return { value: { n: n + 1,
          since: (cur && cur.since) || Date.now() },
        result: true };
    }, 40 * 24 * 3600);
    return r.result === true;
  } catch { return false; }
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
  return cur && Number.isFinite(cur.n) && cur.n > 0 ? cur.n : 0;
}
async function ledgerCount(name, n) {
  const q = QUOTA[name];
  if (!q || !n) return 0;
  const key = "ledger/" + name + "/" + quotaPeriod(q.period);
  // Atomic increment (casKv): parallel fetchers (AQI inside
  // Promise.all, route points, dual place, blend) and concurrent
  // invocations no longer lose each other's counts. Throws on
  // state error/conflict; every caller already .catch()es it and
  // the weather call itself is never blocked by counting.
  const r = await casKv(key, cur => {
    const used = cur && Number.isFinite(cur.n) && cur.n > 0
      ? Math.floor(cur.n) : 0;
    const total = used + n;
    return { value: { n: total,
        since: (cur && cur.since) || Date.now() },
      result: total };
  }, 40 * 24 * 3600);
  if (r.conflict) throw new Error("ledger conflict");
  return r.result;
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
  const ledgerRows = await cacheGetManyRO(Object.entries(QUOTA).map(
    ([name, q]) => "ledger/" + name + "/" + quotaPeriod(q.period, now)))
    .catch(() => ({}));
  for (const [name, q] of Object.entries(QUOTA)) {
    const cur = ledgerRows["ledger/" + name + "/" +
      quotaPeriod(q.period, now)] || null;
    const used = cur && Number.isFinite(cur.n) && cur.n > 0 ? cur.n : 0;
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
      periodTimezone: "UTC", // provider ledger boundary
      elapsedDays: Math.round(elapsedDays * 10) / 10,
      status: used >= q.cap ? "exhausted"
        : pct >= 90 ? "guard90-essential-only"
        : pct >= 80 ? "reserve80-emergency-only"
        : pct >= 70 ? "slow70"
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
    bumpSubreq();
    await fetch(hc, { method: "GET", signal: AbortSignal.timeout(5000) });
  } catch {} // dead-man ping only; no state is read back
}
// healthchecks.io fail signal for a source-down episode: GET
// <ping-url>/fail (URL itself is never logged or returned).
async function pingHealthFail(env) {
  const hc = env.HEALTHCHECK_URL || env.HEALTHCHECK_PING_URL;
  if (!hc) return;
  const base = hc.replace(/\/+$/, "");
  const failUrl = base.endsWith("/fail") ? base : base + "/fail";
  try {
    bumpSubreq();
    await fetch(failUrl,
      { method: "GET", signal: AbortSignal.timeout(5000) });
  } catch {}
}
let dbReady = false;
let dbInitPromise = null;
async function dbInit() {
  if (dbReady || !ENV || !ENV.DB) return;
  // Single-flight: concurrent invocations share one CREATE
  // instead of each spending a subrequest on it.
  if (!dbInitPromise) {
    const db = ENV.DB;
    dbInitPromise = (async () => {
      bumpSubreq();
      await db.prepare(
        "CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT, exp INTEGER)"
      ).run();
      dbReady = true;
    })().catch(e => { dbInitPromise = null; throw e; });
  }
  return dbInitPromise;
}
function cacheKey(name) {
  return new Request("https://instaweather-push.internal/" + name);
}
async function cacheGet(name) {
  bumpSubreq();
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
    if (ENV && ENV.DB) bumpSubreq(); // D1 miss/error + Cache match
    const r = await caches.default.match(cacheKey(name));
    return r ? await r.json() : null;
  } catch { return null; }
}
// strict=true (sync / handover / BMD state): a D1 failure must
// THROW instead of silently falling back to per-colo Cache,
// where cacheGet would keep returning the old D1 row and the
// caller would ack state that was never persisted. Default
// stays best-effort so existing fire-and-forget callers and
// the no-D1 Cache-only mode are unchanged.
async function cachePut(name, value, ttlSec, strict) {
  bumpSubreq();
  if (ENV && ENV.DB) {
    try {
      await dbInit();
      await ENV.DB.prepare(
        "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) " +
        "ON CONFLICT(k) DO UPDATE SET v = excluded.v, exp = excluded.exp"
      ).bind(name, JSON.stringify(value), Date.now() + ttlSec * 1000).run();
      bumpSubreq(); // Cache delete is a second op
      try { await caches.default.delete(cacheKey(name)); } catch {}
      return;
    } catch (e) { if (strict) throw e; /* fall through to Cache */ }
  }
  await caches.default.put(cacheKey(name), new Response(JSON.stringify(value), {
    headers: { "content-type": "application/json",
      "cache-control": "max-age=" + ttlSec },
  }));
}

// Batched kv writes: one D1 batch instead of one subrequest per
// key (Bug5). entries = [[name, value, ttlSec], ...]. Cache
// fallback writes sequentially (best-effort, no D1 bound).
async function cachePutMany(entries, strict) {
  if (!entries.length) return;
  if (ENV && ENV.DB) {
    try {
      await dbInit();
      // Conservative: count each batched statement plus each
      // Cache delete below, not one op for the whole batch.
      bumpSubreq(entries.length * 2);
      await ENV.DB.batch(entries.map(([name, value, ttlSec]) =>
        ENV.DB.prepare(
          "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) " +
          "ON CONFLICT(k) DO UPDATE SET v = excluded.v, exp = excluded.exp")
          .bind(name, JSON.stringify(value), Date.now() + ttlSec * 1000)));
      for (const [name] of entries)
        try { await caches.default.delete(cacheKey(name)); } catch {}
      return;
    } catch (e) {
      // Strict (baseline/dedupe): a D1 batch failure must THROW.
      // Falling back to per-colo Cache writes that cacheGet will
      // never read back (the old D1 row wins) silently lost the
      // dedupe/baseline and re-fired alerts as if persisted.
      if (strict) throw e;
      /* fall through to sequential */
    }
  }
  for (const [name, value, ttlSec] of entries)
    await cachePut(name, value, ttlSec, strict);
}

// ---------------- FCM ----------------


// ---------------- BMD CAP + FCM delivery ledger ----------------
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
function pointInCircle(lat, lon, circle) {
  const m = String(circle || "").trim()
    .match(/^(-?[0-9.]+),(-?[0-9.]+)\s+([0-9.]+)$/);
  if (!m) return false;
  return distKm(lat, lon, Number(m[1]), Number(m[2])) <= Number(m[3]);
}
// CAP <references>: space-separated sender,identifier,sent
// triples naming the earlier alert(s) this message replaces
// or cancels.
function bmdReferences(xml) {
  return xmlTag(xml, "references").split(/\s+/).filter(Boolean)
    .map(t => t.split(",")[1] || "").filter(Boolean).slice(0, 20);
}
function validateBmdCap(xml, lat, lon, now, extraLat, extraLon, places) {
  try {
    const sender = xmlTag(xml, "sender").toLowerCase();
    // SenderName alone is spoofable text; the sender identifier
    // itself must be BMD's domain.
    if (!sender.endsWith("@bmd.gov.bd"))
      return { ok: false, why: "sender" };
    if (xmlTag(xml, "status") !== "Actual") return { ok: false, why: "status" };
    const scope = xmlTag(xml, "scope");
    if (scope && scope !== "Public") return { ok: false, why: "scope" };
    const msgType = xmlTag(xml, "msgType");
    const identifier = xmlTag(xml, "identifier");
    const references = bmdReferences(xml);
    if (msgType === "Cancel") {
      // A cancel has no info/expiry of its own; relevance is
      // inherent — it can only ack a pending row we previously
      // alerted for a referenced identifier.
      if (!references.length) return { ok: false, why: "references" };
      return { ok: true, cancel: true, identifier, references };
    }
    if (msgType !== "Alert" && msgType !== "Update")
      return { ok: false, why: "msgType" };
    // v4.13 multi-info: a CAP alert may carry several <info>
    // blocks (languages/areas/severities). Reading only the
    // first expires/headline/severity could reject a valid
    // alert or understate severity. Evaluate each info block:
    // relevant + unexpired + headline, highest severity wins,
    // English preferred on a tie.
    const infos = xmlTags(xml, "info");
    const blocks = infos.length ? infos : [xml];
    let best = null;
    for (const info of blocks) {
      const expires = Date.parse(xmlTag(info, "expires"));
      if (!Number.isFinite(expires) || expires <= now) continue;
      const areas = xmlTags(info, "areaDesc");
      const polys = xmlTags(info, "polygon");
      const circles = xmlTags(info, "circle");
      const inGeom = (la, lo) =>
        polys.some(p => pointInPolygon(la, lo, p)) ||
        circles.some(c => pointInCircle(la, lo, c));
      const primaryIn = inGeom(lat, lon);
      const matched = primaryIn ? null
        : (places || []).find(pl =>
            inGeom(pl.lat, pl.lon)) || null;
      // Relevance: when the CAP carries geometry, geometry
      // decides — an areaDesc mentioning Dhaka must not make a
      // warning whose polygon excludes the user relevant. The
      // description is only the fallback for geometry-less
      // areas (Dhaka / Munshiganj by name).
      const relevant = primaryIn || !!matched ||
        (extraLat != null && extraLon != null &&
          inGeom(extraLat, extraLon)) ||
        (!polys.length && !circles.length &&
          areas.some(a => /\b(dhaka|munshiganj)\b/i.test(a)));
      if (!relevant) continue;
      const headline = xmlTag(info, "headline");
      if (!headline) continue;
      const sev = bmdSev(xmlTag(info, "severity"));
      const lang = xmlTag(info, "language").toLowerCase();
      const cand = { ok: true, sev, identifier, references,
        msgType,
        event: xmlTag(info, "event"), headline,
        description: xmlTag(info, "description"),
        instruction: xmlTag(info, "instruction"),
        expires, areas,
        place: matched ? matched.name : "",
        placeId: matched ? matched.id : "",
        primary: primaryIn ? 1 : 0,
        english: lang.startsWith("en") ? 1 : 0 };
      if (!best || cand.sev > best.sev ||
          (cand.sev === best.sev &&
            (cand.primary > best.primary ||
              (cand.primary === best.primary &&
                cand.english > best.english))))
        best = cand;
    }
    if (!best) {
      // Preserve the old terminal-reject reasons where clear.
      // msgType/references ride along (sender/status/scope
      // already verified above): an Update whose area
      // moved away or whose expiry passed supersedes the
      // referenced warning, so the caller cancels it
      // instead of leaving the old tray to its expiry.
      const expires = Date.parse(xmlTag(xml, "expires"));
      const why = (!Number.isFinite(expires) || expires <= now)
        ? "expired"
        : !xmlTag(xml, "headline") ? "headline" : "area";
      return { ok: false, why, msgType, identifier,
        references };
    }
    delete best.english; delete best.primary;
    return best;
  } catch { return { ok: false, why: "parse" }; }
}
const BMD_QUEUE_CAP = 200;
const BMD_SEEN_CAP = 2000;
const BMD_MAX_ATTEMPTS = 20;
// Chronological BMD queue order (Blocker 3): oldest pubDate
// first. Newest-first let a Cancel/Update overtake the Alert
// it references in the same poll: the cancel acked nothing,
// then the withdrawn warning rose; an Update was followed by
// the stale Alert as a duplicate. Stable sort: equal pubDates
// keep their existing (queue/feed) order.
function bmdQueueOrder(list) {
  return (list || []).slice().sort((a, b) =>
    ((a && a.pub) || 0) - ((b && b.pub) || 0));
}
// A CAP document that is gone (404/410) will not come
// back: terminal-drop it at once instead of retrying
// 20 attempts over ~4.1h while head-of-line ordering
// blocks every newer Alert/Cancel behind it. Transient
// failures (network, 5xx, empty body) keep the existing
// backoff + ordering lock.
function bmdCapDeadStatus(status) {
  return status === 404 || status === 410;
}
// BMD CAP poll (Bug4): a GUID is marked seen ONLY after its CAP
// document validated AND the alert was enqueued in pending (or on
// a terminal reject: too old, bad link, wrong sender/status/
// msgType, expired, irrelevant area, no headline). Fetch/parse/
// enqueue failures keep the item in a persisted queue with backoff
// and retry next minutes — never lost. At most maxItems CAP
// documents are processed per invocation; the rest stay queued.
// Single-flight D1 lock: overlapping crons cannot double-push.
async function maybePollBmdCap(env, maxItems) {
  const lock = await claimLock("bmdcap-lock", 180 * 1000).catch(() => null);
  if (!lock) return { skipped: "locked" };
  try {
    return await withLockRenewal(lock,
      () => pollBmdCapLocked(env, maxItems || 3));
  } finally { await releaseLock(lock).catch(() => {}); }
}
async function pollBmdCapLocked(env, maxItems) {
  const now = Date.now();
  const st = (await cacheGet("bmdcap").catch(() => null)) ||
    { seen: [], queue: [], fails: 0, nextPollAt: 0 };
  st.seen = st.seen || [];
  st.queue = st.queue || [];
  { // Drop duplicate GUIDs already persisted by the old merge.
    const qSeen = new Set();
    st.queue = st.queue.filter(q => q && q.guid &&
      !qSeen.has(q.guid) && qSeen.add(q.guid));
  }
  st.queue = bmdQueueOrder(st.queue);
  const seen = new Set(st.seen);
  const pollDue = !st.nextPollAt || now >= st.nextPollAt;
  if (!pollDue && !st.queue.length) return { skipped: true };
  const sync = await cacheGet("sync").catch(() => null);
  const _bll = syncLatLonPure(sync, env.LAT, env.LON);
  const lat = _bll.lat, lon = _bll.lon;
  const token = syncToken(env, sync);
  const save = () => cachePut("bmdcap",
    { ...st, seen: [...seen].slice(-BMD_SEEN_CAP),
      queue: st.queue.slice(0, BMD_QUEUE_CAP) }, 30 * 24 * 3600, true);
  let rssError = null, overflow = false;
  if (pollDue && optionalBudgetOk()) {
    try {
      const headers = { "User-Agent": "Instaweather (personal weather app)" };
      if (st.etag) headers["If-None-Match"] = st.etag;
      if (st.lastModified) headers["If-Modified-Since"] = st.lastModified;
      bumpSubreq();
      const res = await fetch(BMD_RSS,
        { headers, signal: AbortSignal.timeout(10000) });
      if (res.status === 304) {
        st.fails = 0; st.lastPollAt = now;
        st.nextPollAt = now + BMD_POLL_MS;
      } else {
        if (!res.ok) throw new Error("HTTP " + res.status);
        const rss = await res.text();
        if (rss.length > 512 * 1024) throw new Error("rss too large");
        const queued = new Set(st.queue.map(q => q.guid));
        const items = [];
        for (const chunk of rss.split(/<item>/).slice(1)) {
          const guid = xmlTag(chunk, "guid"), link = xmlTag(chunk, "link");
          const pub = Date.parse(xmlTag(chunk, "pubDate"));
          if (guid && link && !seen.has(guid) && !queued.has(guid)) {
            queued.add(guid); // same GUID twice in one RSS feed
            // must queue once, not once per <item>
            // Missing pubDate is not a terminal reject:
            // queue time stands in and CAP expiry decides.
            items.push({ guid, link, pub: pub || now,
              attempts: 0, nextTryAt: 0 });
          }
        }
        for (const it of bmdQueueOrder(items)) {
          if (st.queue.length >= BMD_QUEUE_CAP) { overflow = true; break; }
          st.queue.push(it);
        }
        st.queue = bmdQueueOrder(st.queue);
        st.fails = 0; st.lastPollAt = now;
        // ETag advances only when every fresh GUID is safely
        // queued/seen; on overflow re-read the feed soon instead
        // of losing the items that did not fit.
        if (!overflow) {
          st.etag = res.headers.get("etag") || st.etag || null;
          st.lastModified = res.headers.get("last-modified") ||
            st.lastModified || null;
          st.nextPollAt = now + BMD_POLL_MS;
        } else st.nextPollAt = now + 2 * 60 * 1000;
      }
    } catch (e) { rssError = e; }
    // State-save failure is NOT an RSS failure: it propagates
    // (queued GUIDs/etag were not persisted, so the next poll
    // must re-read the feed instead of backing off as if the
    // feed itself failed).
    if (!rssError) await save();
  }
  // Process queued items strictly oldest-first (Blocker 3).
  let alerted = 0, processed = 0, cancelled = 0;
  const extraLat = num(env.BMD_EXTRA_LAT), extraLon = num(env.BMD_EXTRA_LON);
  for (const item of bmdQueueOrder(st.queue)) {
    if (processed >= maxItems || !optionalBudgetOk()) break;
    // Head-of-line: a newer Cancel/Update must not overtake
    // an older Alert still in retry backoff.
    if (item.nextTryAt && now < item.nextTryAt) break;
    processed++;
    // Save errors PROPAGATE: swallowing them reported the item
    // dropped/retried while the persisted queue still held it
    // unchanged (or vice versa). The item stays queued in D1
    // and is reprocessed next poll; pending dedupe by eventId
    // prevents a duplicate alert row.
    const dropTerminal = async () => {
      seen.add(item.guid);
      st.queue = st.queue.filter(q => q.guid !== item.guid);
      await save();
    };
    const retryLater = async () => {
      item.attempts = (item.attempts || 0) + 1;
      if (item.attempts >= BMD_MAX_ATTEMPTS) {
        await dropTerminal(); return true;
      }
      const waitMin = [1, 2, 5, 15][Math.min(item.attempts - 1, 3)];
      item.nextTryAt = now + waitMin * 60 * 1000;
      await save();
      return false;
    };
    // No pubDate age reject: a long-duration warning
    // published >48h ago is still valid until its CAP
    // <expires>; validateBmdCap enforces that. Only a
    // future-dated item beyond skew is terminal.
    if (item.pub && item.pub > now + 24 * 3600 * 1000) {
      await dropTerminal(); continue;
    }
    let u; try { u = new URL(item.link); } catch { await dropTerminal(); continue; }
    if (u.protocol !== "https:" || u.hostname !== "cap.bmd.gov.bd" ||
        !u.pathname.startsWith("/api/cap/")) { await dropTerminal(); continue; }
    bumpSubreq();
    const capRes = await fetch(u.toString(), {
      headers: { "User-Agent": "Instaweather (personal weather app)" },
      signal: AbortSignal.timeout(10000) }).catch(() => null);
    if (capRes && bmdCapDeadStatus(capRes.status)) {
      await dropTerminal(); continue;
    }
    if (!capRes || !capRes.ok) { if (!await retryLater()) break; continue; }
    const xml = await capRes.text().catch(() => "");
    if (!xml || xml.length > 512 * 1024) { if (!await retryLater()) break; continue; }
    const v = validateBmdCap(xml, lat, lon, now, extraLat, extraLon,
      sync && Array.isArray(sync.places) ? sync.places : []);
    // Cancel every referenced warning (CAP Cancel, or an
    // Update that no longer applies: area moved / expiry
    // passed / headline gone). Returns true on failure
    // so the item retries instead of dropping terminal.
    const cancelBmdRefs = async refs => {
      let ackFailed = false;
      for (const ref of refs) {
        try {
          const map = await cacheGetStrict("bmd-id/" + hashStr(ref));
          // Strict: an unreadable episode list retries
          // the cancel instead of cancelling a guessed
          // fallback eventId and clearing nothing.
          const act = (await activeListStrict("bmd")).find(e =>
            (map && e.eventId === map.eventId) ||
            e.identifier === ref) || null;
          const evId = (map && map.eventId) ||
            (act && act.eventId) ||
            "ev-bmd-" + hashStr(ref);
          const cr = await sendCancelPush(env, token, {
            eventId: evId,
            alertId: (map && map.alertId) ||
              (act && act.alertId) ||
              "bmd-" + hashStr(ref),
            keys: ["bmd_cap"], hazard: "bmd_warning",
            sev: (act && act.sev) || 3,
            place: (act && act.place) || "",
            placeId: (act && act.placeId) || "",
            expiresAt: Math.max(
              (act && act.expiresAt) || 0,
              now + 6 * 3600 * 1000),
          }, now, "bmd");
          if (!cr.ok && !cr.kept) ackFailed = true;
          else if (!await activeClear("bmd", evId))
            ackFailed = true; // retry: episode still active
        } catch { ackFailed = true; }
      }
      return ackFailed;
    };
    if (!v.ok) {
      if (v.msgType === "Update" &&
          (v.references || []).length &&
          ["area", "expired", "headline"].includes(v.why)) {
        if (await cancelBmdRefs(v.references)) {
          if (!await retryLater()) break; continue;
        }
        cancelled++;
      }
      await dropTerminal(); continue;
    } // terminal reject
    if (v.cancel) {
      // Ack the cancelled warning's pending row so it is never
      // repushed/flushed after BMD withdrew it. Mapping was
      // stored at alert time (CAP identifier -> alertId/eventId);
      // the GUID-derived ids are tried too.
      // Ack FAILURE (throw) is not "no row matched" (false/0):
      // dropping terminal here left the cancelled warning
      // pending for repush/flush. Retry the cancel instead.
      if (await cancelBmdRefs(v.references)) {
        if (!await retryLater()) break; continue;
      }
      cancelled++;
      await dropTerminal();
      continue;
    }
    // Hash the whole GUID: slice(0,64) collided for GUIDs sharing
    // a long common prefix (URL-style GUIDs), merging two
    // different warnings into one pending/ack row.
    const alertId = "bmd-" + hashStr(item.guid);
    // Deterministic from the CAP GUID: same warning, same event.
    // Step 2: a CAP Update keeps the referenced warning's
    // eventId so the phone replaces the tray slot in place.
    let eventId = "ev-bmd-" + hashStr(item.guid);
    let bmdIsUpdate = false, bmdPrevAlertId = "";
    // Multi-reference Update: EVERY referenced warning is
    // superseded, not only the first. The first known
    // event keeps its tray slot (update in place); the
    // other referenced events are cancelled below after
    // the new row is enqueued. A lookup failure retries
    // the whole item before anything is enqueued, instead
    // of treating an unreadable reference as unknown and
    // leaving its tray/episode orphaned.
    const bmdRefEvents = [];
    if (v.msgType === "Update") {
      let lookupFailed = false;
      for (const ref of v.references || []) {
        try {
          const map = await cacheGetStrict(
            "bmd-id/" + hashStr(ref));
          const act = (await activeListStrict("bmd")).find(e =>
            (map && e.eventId === map.eventId) ||
            e.identifier === ref) || null;
          const refEvent = (map && map.eventId) ||
            (act && act.eventId) || "";
          if (refEvent &&
              !bmdRefEvents.some(x => x.eventId === refEvent))
            bmdRefEvents.push({ ref, eventId: refEvent,
              alertId: (map && map.alertId) ||
                (act && act.alertId) || "",
              act });
        } catch { lookupFailed = true; }
      }
      if (lookupFailed) {
        if (!await retryLater()) break; continue;
      }
      if (bmdRefEvents.length) {
        eventId = bmdRefEvents[0].eventId;
        bmdPrevAlertId = bmdRefEvents[0].alertId;
        bmdIsUpdate = true;
      }
    }
    const bmdHazard = hazardFromText(v.event || "", v.headline || "") ||
      "bmd_warning";
    const meta = { hazard: bmdHazard, createdAt: now,
      expiresAt: v.expires, nonNormal: true };
    const title = "BMD warning";
    // Byte cap, not chars: 900 Bangla chars is ~2700
    // bytes and title+body travel twice (data+notif),
    // crossing FCM's 4KB limit. 1200 body bytes keeps
    // the whole payload safely under it.
    const body = truncateUtf8(v.headline +
      (v.instruction ? "\n" + v.instruction : "") +
      (v.place ? "\n" + v.place : "") +
      "\nSource: Bangladesh Meteorological Department (BMD)",
      1200);
    // Enqueue first; only a successful enqueue earns seen+push.
    const enqueued = await pendingStore({ alertId, eventId,
      replaceEvent: bmdIsUpdate,
      key: "bmd_cap", keys: ["bmd_cap"], place: v.place || "",
      placeId: v.placeId || "",
      title, body, sev: v.sev, createdAt: now, lastPushAt: now,
      hazard: meta.hazard,
      action: bmdIsUpdate ? "update" : "",
      prevAlertId: bmdPrevAlertId || "",
      scopeKind: "bmd",
      expiresAt: v.expires }) // never outlive the CAP warning
      .catch(() => false);
    if (!enqueued) { if (!await retryLater()) break; continue; }
    // Identifier mapping for a future Cancel/Update, strict:
    // without it a later cancel could not ack this pending row.
    if (v.identifier) {
      try {
        await cachePut("bmd-id/" + hashStr(v.identifier),
          { alertId, eventId, guid: item.guid, at: now },
          30 * 24 * 3600, true);
      } catch { if (!await retryLater()) break; continue; }
    }
    // An Update supersedes EVERY referenced earlier
    // warning: ack each stale pending row so it is not
    // repushed/flushed beside the new one, and for every
    // referenced event other than the one updated in
    // place, cancel its tray slot + clear its episode
    // (acking pending alone left the old tray to expiry
    // and the episode active forever). Runs after the
    // new row is enqueued, so the tray is never empty
    // in between; a failure retries the item (enqueue
    // and cancel are both idempotent on reprocess).
    let updateAckFailed = false;
    for (const re of bmdRefEvents) {
      try {
        if (re.alertId && re.alertId !== alertId)
          await pendingAck(re.alertId);
        if (re.eventId !== eventId) {
          // keepActions: an undelivered cancel of the old
          // event must still cancel its tray slot; the
          // fresh cancel below replaces it either way.
          await pendingAckByEvent(re.eventId, true);
          const cr = await sendCancelPush(env, token, {
            eventId: re.eventId,
            alertId: re.alertId ||
              "bmd-" + hashStr(re.ref),
            keys: ["bmd_cap"], hazard: "bmd_warning",
            sev: (re.act && re.act.sev) || v.sev || 3,
            place: (re.act && re.act.place) || "",
            placeId: (re.act && re.act.placeId) || "",
            expiresAt: Math.max(
              (re.act && re.act.expiresAt) || 0,
              now + 6 * 3600 * 1000),
          }, now, "bmd");
          if (!cr.ok && !cr.kept) updateAckFailed = true;
          else if (!await activeClear("bmd", re.eventId))
            updateAckFailed = true;
        }
      } catch { updateAckFailed = true; }
    }
    // Same rule as Cancel: an ack throw retries the update
    // (pending event dedupe makes reprocessing safe) instead
    // of marking seen with the stale warning still pending.
    if (updateAckFailed) { if (!await retryLater()) break; continue; }
    seen.add(item.guid);
    st.queue = st.queue.filter(q => q.guid !== item.guid);
    st.lastAlertAt = now;
    // Persist seen BEFORE push: a crash after this point cannot
    // re-push; pending + repush cover a push that never lands.
    // A save failure propagates (item stays queued in D1 and
    // retries; pending event dedupe prevents a duplicate row).
    await save();
    let fcmOk = false;
    if (token) {
      const r = await sendPush(env, token, {
        title, body, dataOnly: bmdIsUpdate,
        ttlSec: ttlSecUntil(v.expires, now),
        data: { type: "alert", alertId,
          action: bmdIsUpdate ? "update" : "",
          prevAlertId: bmdPrevAlertId, scopeKind: "bmd",
          ...eventData(eventId, ["bmd_cap"], v.place, v.placeId, meta),
          sev: String(v.sev), title, body, ts: String(now) },
        tag: "bmd_cap",
      }).catch(() => ({ ok: false }));
      fcmOk = !!r.ok;
    }
    await recordDelivery(alertId, { eventId, keys: ["bmd_cap"],
      place: v.place, placeId: v.placeId, key: "bmd_cap", sev: v.sev,
      createdAt: now, sentAt: token ? Date.now() : null,
      fcmOk, noToken: !token }).catch(() => {});
    await activePut("bmd", { eventId, alertId,
      identifier: v.identifier || "",
      keys: ["bmd_cap"], sev: v.sev, hazard: meta.hazard,
      title, body, place: v.place || "",
      placeId: v.placeId || "", scopeKind: "bmd",
      nonNormal: true,
      expiresAt: v.expires, clear: 0, updatedAt: now });
    alerted++;
  }
  if (rssError) {
    // Backoff 15/30/60/120 min for the RSS fetch; queued items
    // above were still processed. Silent fallback, no alert.
    const fails = (st.fails || 0) + 1;
    const wait = Math.min(120, 15 * Math.pow(2, Math.min(fails - 1, 3))) * 60 * 1000;
    st.fails = fails; st.lastPollAt = now;
    st.nextPollAt = now + wait;
    st.lastError = String(rssError && rssError.message || rssError).slice(0, 80);
    await save();
    return { error: true, fails, alerted, cancelled,
      queued: st.queue.length };
  }
  await save();
  return { alerted, cancelled, processed,
    queued: st.queue.length, overflow };
}
// Delivery ledger: one kv record per alert + recent index (50).
// Delivery ledger writes are atomic merges (casKv): an app ack
// landing while the sender records the push (or two repush
// records at once) must not overwrite shown/received times or
// attempt counts with a stale read-modify-write snapshot.
async function updateDeliveryRecent(rec) {
  await casKv("delivery-recent", cur => {
    const list = Array.isArray(cur) ? cur : [];
    const existing = list.find(x => x && x.alertId === rec.alertId);
    const kept = list.filter(x => x && x.alertId !== rec.alertId);
    // An ack stub must not erase the fuller recent entry.
    const merged = { ...(existing || {}), ...rec };
    if (merged.createdAt == null && existing && existing.createdAt)
      merged.createdAt = existing.createdAt;
    kept.push(merged);
    return { value: kept.slice(-50), result: true };
  }, 14 * 24 * 3600);
}
async function recordDelivery(alertId, patch) {
  if (!alertId) return;
  const now = Date.now();
  const r = await casKv("delivery/" + alertId, cur0 => {
    const cur = cur0 || {};
    const next = { ...cur, alertId,
      eventId: patch.eventId || cur.eventId || alertId,
      keys: patch.keys ? cleanKeys(patch.keys).join(",")
        : (cur.keys || patch.key || cur.key || ""),
      place: patch.place || cur.place || "",
      placeId: patch.placeId || cur.placeId || "",
      key: patch.key || cur.key || "", sev: patch.sev || cur.sev || 1,
      createdAt: cur.createdAt || patch.createdAt || now,
      sentAt: patch.sentAt !== undefined ? patch.sentAt : (cur.sentAt || null),
      fcmOk: patch.fcmOk !== undefined ? patch.fcmOk : (cur.fcmOk || false),
      noToken: patch.noToken || cur.noToken || false,
      attempts: (cur.attempts || 0) + (patch.sentAt ? 1 : 0),
      repushes: (cur.repushes || 0) + (patch.repush ? 1 : 0),
      receivedAt: cur.receivedAt || null, shownAt: cur.shownAt || null,
      soundAt: cur.soundAt || null, stoppedAt: cur.stoppedAt || null };
    return { value: next, result: next };
  }, 14 * 24 * 3600);
  if (r.result) await updateDeliveryRecent(r.result);
}
async function deliveryAck(alertId, stage, deviceTs) {
  const now = Date.now();
  const field = stage === "received" ? "receivedAt"
    : stage === "sound" ? "soundAt"
    : stage === "stopped" ? "stoppedAt" : "shownAt";
  const r = await casKv("delivery/" + alertId, cur0 => {
    const cur = cur0 || { alertId, createdAt: null, attempts: 0 };
    if (!cur[field]) cur[field] = now; // first ack wins
    if (deviceTs) cur.deviceTs = deviceTs;
    return { value: cur, result: cur };
  }, 14 * 24 * 3600);
  if (r.result) await updateDeliveryRecent(r.result);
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
// ---------------- Bangladesh calendar v4.48 ----------------
// Phone reminder is primary (exact alarm). Server is backup:
// /calendar-sync merges the event set per-event with
// deletion tombstones (v4.92; legacy whole-set fallback) and calendarTick, on the existing 1-min cron,
// sends an FCM copy only when a reminder is due or at 08:00
// Dhaka for today's / tomorrow's govt holiday. No external API,
// no extra cron: one D1 read a minute, writes/pushes only when
// something is actually due (quota-safe). Same dual-track sev2
// push + sound/popup path as weather alerts; the app dedupes
// phone-vs-server by eventKey so one sound only.
const CAL_HOLIDAYS = {"2026-02-04": "Shab-e-Barat *", "2026-02-21": "Shaheed Day & Mother Language Day", "2026-03-17": "Shab-e-Qadr *", "2026-03-19": "Eid-ul-Fitr holiday *", "2026-03-20": "Jumatul Bida *", "2026-03-21": "Eid-ul-Fitr *", "2026-03-22": "Eid-ul-Fitr holiday *", "2026-03-23": "Eid-ul-Fitr holiday *", "2026-03-26": "Independence & National Day", "2026-04-14": "Pahela Boishakh (Bangla New Year)", "2026-05-01": "May Day & Buddha Purnima", "2026-05-26": "Eid-ul-Azha holiday *", "2026-05-27": "Eid-ul-Azha holiday *", "2026-05-28": "Eid-ul-Azha *", "2026-05-29": "Eid-ul-Azha holiday *", "2026-05-30": "Eid-ul-Azha holiday *", "2026-05-31": "Eid-ul-Azha holiday *", "2026-06-26": "Ashura *", "2026-08-05": "July Mass Uprising Day", "2026-08-26": "Eid-e-Miladunnabi *", "2026-09-04": "Janmashtami", "2026-10-20": "Durga Puja (Mahanabami)", "2026-10-21": "Durga Puja (Bijoya Dashami)", "2026-11-07": "National Revolution & Solidarity Day", "2026-12-16": "Victory Day", "2026-12-25": "Christmas Day", "2027-01-24": "Shab-e-Barat *", "2027-02-21": "Shaheed Day & Mother Language Day", "2027-03-05": "Jumatul Bida *", "2027-03-07": "Shab-e-Qadr *", "2027-03-08": "Eid-ul-Fitr holiday *", "2027-03-09": "Eid-ul-Fitr holiday *", "2027-03-10": "Eid-ul-Fitr *", "2027-03-11": "Eid-ul-Fitr holiday *", "2027-03-12": "Eid-ul-Fitr holiday *", "2027-03-26": "Independence & National Day", "2027-04-13": "Chaitra Sankranti (hill districts)", "2027-04-14": "Pahela Boishakh (Bangla New Year)", "2027-05-01": "May Day", "2027-05-15": "Eid-ul-Azha holiday *", "2027-05-16": "Eid-ul-Azha holiday *", "2027-05-17": "Eid-ul-Azha *", "2027-05-18": "Eid-ul-Azha holiday *", "2027-05-19": "Eid-ul-Azha holiday *", "2027-05-20": "Eid-ul-Azha holiday & Buddha Purnima *", "2027-06-16": "Ashura *", "2027-08-05": "July Mass Uprising Day", "2027-08-15": "Eid-e-Miladunnabi *", "2027-08-25": "Janmashtami", "2027-10-09": "Durga Puja (Mahanabami)", "2027-10-10": "Durga Puja (Bijoya Dashami)", "2027-11-07": "National Revolution & Solidarity Day", "2027-12-16": "Victory Day", "2027-12-25": "Christmas Day"};
let calNextCheckAt = 0; // isolate-memory skip hint only
// v4.97 holiday deletion protocol: in calendar-holidays-extra,
// a null / "" / "__deleted__" value is a tombstone that REMOVES
// the built-in holiday for that date (moon-shift: Eid moves,
// the old date must disappear). Any other string adds/overrides
// as before. Clients receive the merged list plus the explicit
// holidayDeleted tombstones so their built-in floor is removed
// too, and the 08:00 tick never announces a deleted date.
function mergedHolidays(extra) {
  const holidays = { ...CAL_HOLIDAYS };
  const deleted = [];
  if (extra && typeof extra === "object" && !Array.isArray(extra)) {
    for (const [k, v] of Object.entries(extra)) {
      if (!validDateKey(k)) continue;
      if (v === null || v === "" || v === "__deleted__") {
        delete holidays[k];
        deleted.push(k);
      } else if (typeof v === "string" && v.trim() &&
          v.trim().length <= 200) {
        holidays[k] = v.trim();
      }
    }
  }
  deleted.sort();
  return { holidays, deleted };
}
// v4.92 calendar merge: full event fields preserved (the old
// whitelist stripped endMin/allDay/important/location/
// birthYear, so a server copy applied to a fresh phone lost
// them), per-event modifiedAt, and deletion tombstones so a
// stale copy can never resurrect a deleted event. An event
// edited/restored after its tombstone wins and clears it.
// v4.97 timezone storage: an event day is a civil dateKey
// (yyyy-MM-dd) plus its creation tz (IANA). Legacy events have
// only `date` = Asia/Dhaka local-midnight millis (this is a
// Bangladesh calendar), so migration reads it in Dhaka and the
// civil day then survives any phone timezone move. `date` is
// normalised to midnight in the event tz for older builds.
function validDateKey(k) {
  if (typeof k !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(k))
    return false;
  const [y, m, d] = k.split("-").map(Number);
  if (y < 1970 || y > 2100 || m < 1 || m > 12 || d < 1) return false;
  const t = new Date(Date.UTC(y, m - 1, d));
  return t.getUTCFullYear() === y && t.getUTCMonth() === m - 1 &&
    t.getUTCDate() === d;
}
function validTz(tz) {
  if (typeof tz !== "string" || !tz || tz.length > 64) return false;
  try {
    return new Intl.DateTimeFormat("en-US", { timeZone: tz })
      .resolvedOptions().timeZone === tz;
  } catch { return false; }
}
function tzOffsetMs(tz, utcMs) {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: tz, hourCycle: "h23", year: "numeric",
    month: "2-digit", day: "2-digit", hour: "2-digit",
    minute: "2-digit", second: "2-digit" })
    .formatToParts(new Date(utcMs));
  const v = {};
  for (const x of parts) v[x.type] = Number(x.value);
  return Date.UTC(v.year, v.month - 1, v.day, v.hour % 24,
    v.minute, v.second) - Math.floor(utcMs / 1000) * 1000;
}
// Epoch millis of a civil date + wall minutes in tz (DST-safe).
function zonedToUtc(dateKey, mins, tz) {
  const [y, m, d] = dateKey.split("-").map(Number);
  const guess = Date.UTC(y, m - 1, d) + mins * 60000;
  let t = guess - tzOffsetMs(tz, guess);
  t = guess - tzOffsetMs(tz, t); // offset at the real instant
  return t;
}
function dateKeyInTz(ms, tz) {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: tz, year: "numeric", month: "2-digit",
    day: "2-digit" }).formatToParts(new Date(ms));
  const v = {};
  for (const x of parts) v[x.type] = x.value;
  return v.year + "-" + v.month + "-" + v.day;
}
function addDaysKey(dateKey, days) {
  const [y, m, d] = dateKey.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d + days))
    .toISOString().slice(0, 10);
}
// Phone/server caps are ONE contract (phone syncEventCountOk
// = 5000, title 300, location/note 2000): a smaller server
// cap made every sync 413 forever once the phone passed it.
const CAL_MAX_EVENTS = 5000;
// Stored tombstones may exceed the phone's 5000 download
// cap (response returns the newest 5000); trimming the
// stored set at 5000 resurrected older deletions.
const CAL_MAX_TOMBSTONES = 20000;
const CAL_MAX_BODY = 2 * 1024 * 1024;
// Canonical event for merge compare: volatile/derived fields
// (createdAt, modifiedAt, alarmCode, derived date) excluded,
// so a server-added createdAt or a re-derived date can never
// look like a user edit and sync always converges.
function canonicalCalendarEvent(e) {
  const c = { ...e };
  delete c.createdAt; delete c.modifiedAt;
  delete c.alarmCode; delete c.date;
  return JSON.stringify(c, Object.keys(c).sort());
}
function calTextLen(e) {
  return String(e.title || "").length +
    String(e.location || "").length +
    String(e.note || "").length;
}
// Tie-break at equal modifiedAt: the fuller text wins first
// (a truncated copy must never beat the full one), then the
// canonical string for determinism.
function calEventBeats(a, b) {
  if (calTextLen(a) !== calTextLen(b))
    return calTextLen(a) > calTextLen(b);
  return canonicalCalendarEvent(a) > canonicalCalendarEvent(b);
}
function cleanCalendarEvents(raw) {
  if (!Array.isArray(raw)) return null;
  const nowMs = Date.now();
  const out = [], seenIds = new Map();
  for (const e of raw.slice(0, CAL_MAX_EVENTS)) {
    if (!e || typeof e !== "object") continue;
    const id = Math.round(num(e.id) || 0);
    const date = Math.round(num(e.date) || 0);
    // v4.97 a valid civil dateKey stands alone; the legacy
    // millis are only required when there is no dateKey.
    if (!id || (!validDateKey(e.dateKey) && (!date ||
        date < Date.UTC(2020, 0, 1) || date > Date.UTC(2100, 0, 1))))
      continue;
    const allDay = !!e.allDay || !!e.importantDay;
    const startMin = allDay ? 540 :
      Math.min(1439, Math.max(0, Math.round(num(e.startMin) ?? 540)));
    let endMin = allDay ? 600 :
      Math.min(1440, Math.max(0, Math.round(num(e.endMin) ?? (startMin + 60))));
    if (endMin <= startMin) endMin = Math.min(1440, startMin + 60);
    const tz = validTz(e.tz) ? e.tz : "Asia/Dhaka";
    const dateKey = validDateKey(e.dateKey) ? e.dateKey
      : dateKeyInTz(date, "Asia/Dhaka");
    const cleaned = { id, date: zonedToUtc(dateKey, 0, tz),
      dateKey, tz,
      title: String(e.title || "Event").slice(0, 300),
      startMin, endMin, allDay,
      important: !!e.important || !!e.importantDay,
      importantDay: !!e.importantDay,
      location: String(e.location || "").slice(0, 2000),
      birthYear: Math.min(2100, Math.max(0, Math.round(num(e.birthYear) || 0))),
      // v4.92 clamp future modifiedAt: an unclamped future
      // value would win every merge forever (undeletable).
      modifiedAt: Math.min(Date.now(),
        Math.max(0, Math.round(num(e.modifiedAt) || 0))),
      reminderMin: Math.min(10080, Math.max(-1, Math.round(num(e.reminderMin) ?? -1))),
      repeat: Math.min(4, Math.max(0, Math.round(num(e.repeat) || 0))),
      note: String(e.note || "").slice(0, 2000),
      // createdAt preserved (reminder must not fire for a
      // time before the event existed; a restore keeps its
      // old createdAt so nothing bursts). Future clamps to
      // now (clock skew), missing falls back to modifiedAt.
      createdAt: Math.min(nowMs, Math.max(0,
        Math.round(num(e.createdAt) || 0))) ||
        Math.min(nowMs, Math.max(0,
          Math.round(num(e.modifiedAt) || 0))) };
    const prev = seenIds.get(id);
    if (!prev || cleaned.modifiedAt > prev.modifiedAt ||
        (cleaned.modifiedAt === prev.modifiedAt &&
          calEventBeats(cleaned, prev)))
      seenIds.set(id, cleaned); // duplicate id: newest/fullest wins
    else if (prev && cleaned.createdAt &&
        (!prev.createdAt || cleaned.createdAt < prev.createdAt))
      prev.createdAt = cleaned.createdAt; // earliest creation kept
  }
  return [...seenIds.values()];
}
function cleanTombstones(raw) {
  if (raw == null) return null; // legacy client: no tombstone field
  if (!Array.isArray(raw)) return null;
  const now = Date.now(), byId = new Map();
  for (const t of raw.slice(0, CAL_MAX_TOMBSTONES * 2)) {
    if (!t || typeof t !== "object") continue;
    const id = Math.round(num(t.id) || 0);
    let at = Math.round(num(t.deletedAt) || 0);
    if (!id || !at) continue;
    if (at > now) at = now; // future clock skew clamps
    // 5-year retention: a 365-day tombstone expiry let a
    // stale copy resurrect a long-deleted event.
    if (at < now - 1825 * 86400000) continue;
    if (!byId.has(id) || at > byId.get(id)) byId.set(id, at);
  }
  return [...byId.entries()]
    .sort((a, b) => b[1] - a[1] || a[0] - b[0])
    .slice(0, CAL_MAX_TOMBSTONES)
    .map(([id, deletedAt]) => ({ id, deletedAt }))
    .sort((a, b) => a.id - b.id);
}
function mergeCalendarSets(aEv, aTomb, aAt, bEv, bTomb, bAt) {
  const tombs = new Map();
  for (const t of [...(aTomb || []), ...(bTomb || [])]) {
    if (!tombs.has(t.id) || t.deletedAt > tombs.get(t.id))
      tombs.set(t.id, t.deletedAt);
  }
  const byId = new Map(), ver = new Map();
  const sets = [[aEv, aAt], [bEv, bAt]];
  for (const [set, at] of sets) {
    for (const e of set || []) {
      const v = e.modifiedAt > 0 ? e.modifiedAt : (at || 0);
      const curEv = byId.get(e.id);
      if (!curEv || v > ver.get(e.id) ||
          (v === ver.get(e.id) && calEventBeats(e, curEv))) {
        const keepCreated = curEv && curEv.createdAt &&
          (!e.createdAt || curEv.createdAt < e.createdAt)
          ? curEv.createdAt : e.createdAt;
        byId.set(e.id, keepCreated && keepCreated !== e.createdAt
          ? { ...e, createdAt: keepCreated } : e);
        ver.set(e.id, v);
      } else if (curEv && e.createdAt &&
          (!curEv.createdAt || e.createdAt < curEv.createdAt)) {
        byId.set(e.id, { ...curEv, createdAt: e.createdAt });
      }
    }
  }
  const events = [];
  for (const id of [...byId.keys()].sort((x, y) => x - y)) {
    const e = byId.get(id), del = tombs.get(id);
    if (del && del >= (e.modifiedAt || 0)) continue; // tombstone wins
    if (del) tombs.delete(id); // edited/restored after delete
    events.push(e);
  }
  // Merged set over cap: trim deterministically (newest
  // modifiedAt, then id) instead of 413-deadlocking every
  // future sync. Same rule both sides, so it converges.
  let keptEvents = events;
  if (events.length > CAL_MAX_EVENTS) {
    keptEvents = [...events]
      .sort((x, y) => (y.modifiedAt || 0) - (x.modifiedAt || 0) ||
        x.id - y.id)
      .slice(0, CAL_MAX_EVENTS)
      .sort((x, y) => x.id - y.id);
  }
  const tombstones = [...tombs.entries()]
    .map(([id, deletedAt]) => ({ id, deletedAt }))
    .sort((a, b) => b.deletedAt - a.deletedAt || a.id - b.id)
    .slice(0, CAL_MAX_TOMBSTONES)
    .sort((a, b) => a.id - b.id);
  return { events: keptEvents, tombstones,
    updatedAt: Math.max(aAt || 0, bAt || 0) };
}
// Chunked download page (pure): events are id-sorted by
// mergeCalendarSets, so the cursor is the last id returned.
// A page is bounded by count AND approximate JSON bytes, so
// 5000 max-size events (~22MB merged) download in ~1.2MB
// pages under the phone's 10MB read cap instead of failing
// every sync. nextAfterId is null on the last page.
const CAL_DOWNLOAD_MAX_BYTES = 1200000;
function calendarEventsVersion(events, tombstones) {
  // Content version over the FULL canonical event (the old
  // id+modifiedAt+text-length hash missed same-length
  // edits, so paging could mix two snapshots) plus
  // tombstones. Phone restarts paging on any change.
  let h = 2166136261;
  const fold = str => {
    for (let i = 0; i < str.length; i++) {
      h ^= str.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
  };
  for (const e of events || []) {
    fold(e.id + ":" + (e.modifiedAt || 0) + ":" +
      (e.createdAt || 0) + ":");
    fold(canonicalCalendarEvent(e));
    fold(";");
  }
  for (const t of tombstones || [])
    fold("t" + t.id + ":" + t.deletedAt + ";");
  return (h >>> 0).toString(16) + "-" +
    (events || []).length + "-" +
    (tombstones || []).length;
}
function calendarDownloadPage(events, afterId, limit,
    tombstones, versionOverride) {
  const all = Array.isArray(events) ? events : [];
  const lim = Math.min(1000, Math.max(1,
    Math.round(num(limit) || 500)));
  // afterId null/absent = first page (negative ids are
  // downloadable too; clamping the cursor to 0 skipped
  // every negative-id event forever).
  const after = afterId == null ? null
    : Math.round(num(afterId) || 0);
  const page = [];
  let bytes = 2, nextAfterId = null;
  for (const e of all) {
    if (after != null && !(e.id > after)) continue;
    const len = JSON.stringify(e).length + 1;
    if (page.length && (page.length >= lim ||
        bytes + len > CAL_DOWNLOAD_MAX_BYTES)) {
      nextAfterId = page[page.length - 1].id;
      break;
    }
    page.push(e); bytes += len;
  }
  return { events: page, nextAfterId, total: all.length,
    version: versionOverride ||
      calendarEventsVersion(all, tombstones) };
}
// UTF-8 byte-safe truncation with ellipsis (pure): never
// splits a code point, result is <= maxBytes bytes.
function truncateUtf8(s, maxBytes) {
  const str = String(s || "");
  const enc = new TextEncoder();
  if (enc.encode(str).length <= maxBytes) return str;
  const ell = "…", ellBytes = enc.encode(ell).length;
  let out = "", used = 0;
  for (const ch of str) {
    const n = enc.encode(ch).length;
    if (used + n + ellBytes > maxBytes) break;
    out += ch; used += n;
  }
  return out + ell;
}
// Calendar FCM text (pure): title+body travel TWICE (data +
// notification, dual-track), so title(300) + location(2000)
// + note(2000) blew past FCM's 4KB limit and the server
// reminder failed/retry-looped. Keep the title whole first,
// then when+location, note last (ellipsis). Total payload
// stays <3500 bytes; the phone local alarm has full text.
function calendarFcmText(title, when, location, note) {
  const enc = new TextEncoder();
  const bytes = s => enc.encode(String(s || "")).length;
  const fullBody = when +
    (location ? "  ·  " + location : "") +
    (note ? "  ·  " + note : "");
  // 2*(title+body) + data/notification overhead < 3500.
  const budget = 1500;
  if (bytes(title) + bytes(fullBody) <= budget)
    return { title: String(title || ""), body: fullBody };
  const t = truncateUtf8(title, 900);
  let room = Math.max(0, budget - bytes(t));
  let body = truncateUtf8(when, room);
  room -= bytes(body);
  if (location && room > 8) {
    // Location gets at most half the remaining room so a
    // long note still shows its start, and vice versa.
    const locRoom = note ? Math.ceil(room / 2) : room;
    const loc = "  ·  " + truncateUtf8(location,
      Math.max(0, locRoom - 6));
    body += loc; room -= bytes(loc);
  }
  if (note && room > 8)
    body += "  ·  " + truncateUtf8(note, Math.max(0, room - 6));
  return { title: t, body };
}
// Next calendar check instant (pure): never park past the
// next known due reminder/holiday, and cap the isolate
// skip hint at 2 min so a sync landing in another isolate
// (which cannot clear this hint) is seen within ~2 min,
// inside the catch-up window.
function calParkAt(now, desired, nextDue, nextHolidayAt) {
  let t = desired;
  if (Number.isFinite(nextDue)) t = Math.min(t, nextDue - 30000);
  if (Number.isFinite(nextHolidayAt))
    t = Math.min(t, nextHolidayAt - 30000);
  return Math.max(now + 30000, t);
}
// ---- chunked calendar storage ----
// The whole calendar in one kv row hit D1's ~2MB row
// limit at 5000 large events: every sync then 503'd
// permanently. Storage is now a small manifest row
// ("calendar": {chunked:2, chunks:[keys], updatedAt,
// sentKeys, holidaySentDay, counts, version}) plus
// content-addressed chunk rows ("calendar/chunk/<hash>",
// each <~900KB JSON) holding events+tombstones slices.
// Identical chunks dedupe across syncs; orphan chunks
// expire with their kv TTL. Legacy single-row records
// load as before and migrate on the next sync; the
// client protocol/response is unchanged.
const CAL_CHUNK_MAX_BYTES = 900000;
function calendarChunks(events, tombstones) {
  const chunks = [];
  let cur = { events: [], tombstones: [] }, bytes = 32;
  const push = () => {
    if (cur.events.length || cur.tombstones.length)
      chunks.push(cur);
    cur = { events: [], tombstones: [] }; bytes = 32;
  };
  for (const e of events || []) {
    const len = JSON.stringify(e).length + 1;
    if ((cur.events.length || cur.tombstones.length) &&
        bytes + len > CAL_CHUNK_MAX_BYTES) push();
    cur.events.push(e); bytes += len;
  }
  for (const t of tombstones || []) {
    const len = JSON.stringify(t).length + 1;
    if ((cur.events.length || cur.tombstones.length) &&
        bytes + len > CAL_CHUNK_MAX_BYTES) push();
    cur.tombstones.push(t); bytes += len;
  }
  push();
  if (!chunks.length) chunks.push({ events: [], tombstones: [] });
  return chunks;
}
function calendarChunkKey(chunk) {
  const json = JSON.stringify(chunk);
  return "calendar/chunk/" + hashStr(json) + "-" + json.length;
}
// Prune sentKeys (pure): drop keys whose moment is long
// past, cap the rest keeping upcoming reminders first.
// Returns {sent, removed:[keys]} so the tick can persist
// deletions (the old merge-only persist resurrected them
// and rewrote D1 every tick).
function pruneSentKeys(sentIn, now) {
  const sent = { ...(sentIn || {}) };
  const removed = [];
  for (const k of Object.keys(sent)) {
    const at = Number(sent[k]) || 0;
    let moment = NaN;
    if (k.startsWith("holiday:")) {
      const d = k.split(":")[1];
      moment = validDateKey(d)
        ? Date.parse(d + "T00:00:00+06:00") : NaN;
    } else moment = Number(k.split(":")[1]);
    const past = Number.isFinite(moment)
      ? moment < now - 86400000
      : at < now - 14 * 86400000;
    if (past && now - at > 14 * 86400000) {
      delete sent[k]; removed.push(k);
    }
  }
  const keys = Object.keys(sent);
  if (keys.length > 2000) {
    const upcoming = k => {
      const m = Number(k.split(":")[1]);
      return Number.isFinite(m) && m > now ? 1 : 0;
    };
    keys.sort((a, b) => upcoming(b) - upcoming(a) ||
      (sent[b] || 0) - (sent[a] || 0));
    for (const k of keys.slice(2000)) {
      delete sent[k]; removed.push(k);
    }
  }
  return { sent, removed };
}
async function loadCalendarRecord() {
  const rec = await cacheGet("calendar").catch(() => null);
  if (!rec) return null;
  if (rec.chunked !== 2 || !Array.isArray(rec.chunks)) {
    // Legacy single-row record.
    return { ...rec, events: rec.events || [],
      tombstones: rec.tombstones || [],
      _snap: "legacy:" + (rec.updatedAt || 0) + ":" +
        calendarEventsVersion(rec.events || [],
          rec.tombstones || []) };
  }
  const rows = await cacheGetManyRO(rec.chunks);
  const events = [], tombstones = [];
  for (const key of rec.chunks) {
    const chunk = rows[key];
    if (!chunk || !Array.isArray(chunk.events) ||
        !Array.isArray(chunk.tombstones))
      throw new Error("calendar chunk missing: " + key);
    events.push(...chunk.events);
    tombstones.push(...chunk.tombstones);
  }
  if (rec.eventCount != null && events.length !== rec.eventCount)
    throw new Error("calendar chunk count mismatch");
  return { ...rec, events, tombstones,
    _snap: "chunked:" + rec.chunks.join(",") + ":" +
      (rec.updatedAt || 0) };
}
async function calendarSync(req, env) {
  if (req.method !== "POST") return json({ ok: false, error: "POST only" }, 405);
  if (!(await deviceAuthed(req, env))) // v4.92 auth before body
    return json({ ok: false, error: "forbidden" }, 403);
  let body;
  try {
    const text = await req.text();
    if (text.length > CAL_MAX_BODY) return json({ ok: false, error: "too large" }, 413);
    body = JSON.parse(text);
    if (!body || typeof body !== "object" || Array.isArray(body))
      return json({ ok: false, error: "bad json" }, 400);
  } catch { return json({ ok: false, error: "bad json" }, 400); }
  if (Array.isArray(body.events) &&
      body.events.length > CAL_MAX_EVENTS)
    return json({ ok: false, accepted: false,
      error: "too many events (max 5000)" }, 413);
  const events = cleanCalendarEvents(body.events);
  if (!events)
    return json({ ok: false, accepted: false,
      error: "bad events" }, 400);
  const clientTombstones = cleanTombstones(body.tombstones);
  if (body.tombstones != null && !clientTombstones)
    return json({ ok: false, accepted: false,
      error: "bad tombstones" }, 400);
  const clientUpdatedAt = Math.min(Date.now(),
    Math.max(0, Math.round(num(body.updatedAt) || 0)));
  let stored;
  try { stored = await loadCalendarRecord(); }
  catch {
    return json({ ok: false, accepted: false,
      error: "calendar storage unreadable, retry" }, 503);
  }
  const storedRec = stored || {};
  const storedEvents = cleanCalendarEvents(storedRec.events || []) || [];
  const storedTomb = cleanTombstones(storedRec.tombstones || []) || [];
  let merged, accepted = true, stale = false, conflict = false;
  if (clientTombstones) {
    merged = mergeCalendarSets(storedEvents, storedTomb,
      storedRec.updatedAt || 0, events, clientTombstones,
      clientUpdatedAt);
  } else if (!events.length && storedEvents.length) {
    // Legacy empty pull must never wipe the stored set
    // (delete-all needs tombstones): return stored as-is.
    accepted = false; stale = true;
    merged = { events: storedEvents, tombstones: storedTomb,
      updatedAt: storedRec.updatedAt || 0 };
  } else {
    if (clientUpdatedAt < (storedRec.updatedAt || 0)) {
      accepted = false; stale = true;
      merged = { events: storedEvents, tombstones: storedTomb,
        updatedAt: storedRec.updatedAt || 0 };
    } else if (clientUpdatedAt === (storedRec.updatedAt || 0) &&
        storedRec.events &&
        storedEvents.map(canonicalCalendarEvent).join("|") !==
          events.map(canonicalCalendarEvent).join("|")) {
      accepted = false; stale = true; conflict = true;
      merged = { events: storedEvents, tombstones: storedTomb,
        updatedAt: storedRec.updatedAt || 0 };
    } else {
      const legacyTombs = [...storedTomb];
      const legacyIds = new Set(events.map(e => e.id));
      for (const e of storedEvents)
        if (!legacyIds.has(e.id))
          legacyTombs.push({ id: e.id,
            deletedAt: clientUpdatedAt || Date.now() });
      merged = mergeCalendarSets(events, legacyTombs,
        clientUpdatedAt, [], [], 0);
      merged.updatedAt = clientUpdatedAt;
    }
  }
  let rec = { events: merged.events,
    tombstones: merged.tombstones,
    updatedAt: merged.updatedAt,
    sentKeys: storedRec.sentKeys || {},
    holidaySentDay: storedRec.holidaySentDay || "" };
  const unchanged = stored &&
    merged.updatedAt === (storedRec.updatedAt || 0) &&
    calendarEventsVersion(merged.events, merged.tombstones) ===
      calendarEventsVersion(storedEvents, storedTomb);
  if (accepted && !unchanged) {
    // Write chunks first (strict), then CAS the manifest:
    // a concurrent sync/tick changing the snapshot aborts
    // this commit (409, client retries) instead of the
    // older merge overwriting the newer one. sentKeys /
    // holiday state carry over from the CURRENT manifest
    // inside the CAS (tick may have updated them).
    const chunks = calendarChunks(merged.events,
      merged.tombstones);
    const chunkKeys = chunks.map(calendarChunkKey);
    try {
      await cachePutMany(chunks.map((c, i) =>
        [chunkKeys[i], c, 365 * 24 * 3600]), true);
    } catch {
      return json({ ok: false, accepted: false,
        error: "calendar persist failed, retry" }, 503);
    }
    const snap = stored ? stored._snap : "none";
    let saved;
    try {
      saved = await casKv("calendar", cur => {
        const curSnap = !cur ? "none"
          : cur.chunked === 2 && Array.isArray(cur.chunks)
            ? "chunked:" + cur.chunks.join(",") + ":" +
              (cur.updatedAt || 0)
            : "legacy:" + (cur.updatedAt || 0) + ":" +
              calendarEventsVersion(
                cleanCalendarEvents(cur.events || []) || [],
                cleanTombstones(cur.tombstones || []) || []);
        if (curSnap !== snap)
          return { abort: true, result: { conflict: true } };
        const pruned = pruneSentKeys(
          (cur && cur.sentKeys) || {}, Date.now());
        return { value: { chunked: 2, chunks: chunkKeys,
            eventCount: merged.events.length,
            tombstoneCount: merged.tombstones.length,
            version: hashStr(chunkKeys.join(",")) + "-" +
              merged.events.length + "-" +
              merged.tombstones.length,
            updatedAt: merged.updatedAt,
            sentKeys: pruned.sent,
            holidaySentDay:
              (cur && cur.holidaySentDay) || "" },
          result: { conflict: false,
            sentKeys: pruned.sent,
            holidaySentDay:
              (cur && cur.holidaySentDay) || "" } };
      }, 365 * 24 * 3600);
    } catch {
      return json({ ok: false, accepted: false,
        error: "calendar persist failed, retry" }, 503);
    }
    if (!saved || saved.conflict ||
        (saved.result && saved.result.conflict))
      return json({ ok: false, accepted: false,
        error: "calendar conflict, retry" }, 409);
    rec._version = hashStr(chunkKeys.join(",")) + "-" +
      merged.events.length + "-" +
      merged.tombstones.length;
    rec.sentKeys = saved.result.sentKeys;
    rec.holidaySentDay = saved.result.holidaySentDay;
    calNextCheckAt = 0;
  }
  const extra = (await cacheGet("calendar-holidays-extra")
    .catch(() => null)) || {};
  const hol = mergedHolidays(extra);
  // Response tombstones capped at the phone's 5000
  // (newest first); the stored set keeps more.
  const respTomb = [...(rec.tombstones || [])]
    .sort((a, b) => b.deletedAt - a.deletedAt || a.id - b.id)
    .slice(0, CAL_MAX_EVENTS)
    .sort((a, b) => a.id - b.id);
  if (body.downloadLimit != null) {
    // 0 is never a real cursor (id 0 is invalid), so it
    // also means first page for older clients.
    const afterId = !body.downloadAfterId ? null
      : Math.round(num(body.downloadAfterId) || 0);
    const page = calendarDownloadPage(rec.events || [],
      afterId, body.downloadLimit, rec.tombstones || [],
      rec._version || storedRec.version || null);
    const first = afterId == null;
    return json({ ok: true, accepted, stale: !!stale,
      conflict: !!conflict,
      events: page.events,
      eventsNextAfterId: page.nextAfterId,
      eventsTotal: page.total,
      eventsVersion: page.version,
      tombstones: first ? respTomb : [],
      updatedAt: rec.updatedAt || 0,
      holidays: first ? hol.holidays : {},
      holidayDeleted: first ? hol.deleted : [] });
  }
  return json({ ok: true, accepted, stale: !!stale,
    conflict: !!conflict,
    events: rec.events || [], tombstones: respTomb,
    updatedAt: rec.updatedAt || 0,
    holidays: hol.holidays, holidayDeleted: hol.deleted });
}
function calOccurrence(e, fromMs) {
  // v4.97 civil + event-tz occurrence, identical instant to
  // the phone's nextStart (same dedupe key) in any phone zone.
  // Repeat steps are civil, so DST moves the instant, never
  // the wall time. Legacy rows are migrated by
  // cleanCalendarEvents before they reach here.
  const tz = validTz(e.tz) ? e.tz : "Asia/Dhaka";
  const key = validDateKey(e.dateKey) ? e.dateKey
    : dateKeyInTz(e.date, "Asia/Dhaka");
  const base = zonedToUtc(key, e.startMin, tz);
  if (e.repeat === 0) return base >= fromMs ? base : 0;
  if (e.repeat === 1 || e.repeat === 2) {
    const step = e.repeat === 1 ? 1 : 7;
    const fromKey = dateKeyInTz(fromMs, tz);
    const diffDays = Math.round((Date.parse(fromKey + "T00:00:00Z") -
      Date.parse(key + "T00:00:00Z")) / 86400000);
    let k = Math.max(0, Math.floor(diffDays / step) - 1);
    for (let i = 0; i < 4; i++, k++) {
      const t = zonedToUtc(addDaysKey(key, k * step), e.startMin, tz);
      if (t >= fromMs) return t;
    }
    return 0;
  }
  if (e.repeat === 3 || e.repeat === 4) {
    // Monthly/yearly day CLAMPING from the original civil
    // date: Jan 31 -> Feb 28 -> Mar 31; Feb 29 yearly ->
    // Feb 28 in common years, back to Feb 29 in leap years.
    const [y0, m0, day0] = key.split("-").map(Number);
    const fromKey = dateKeyInTz(fromMs, tz);
    const [fy, fm] = fromKey.split("-").map(Number);
    let k = e.repeat === 3
      ? (fy - y0) * 12 + (fm - m0) - 1 : fy - y0 - 1;
    // k=0 is the FIRST occurrence: clamping to 1 skipped it
    // entirely (a new monthly/yearly event's first server
    // reminder never fired). The -1 above already steps one
    // period back for day-clamping, so k<0 only means
    // fromMs is before the first occurrence.
    if (k < 0) k = 0;
    for (let i = 0; i < 600; i++, k++) {
      const months = e.repeat === 3 ? k : k * 12;
      const total = y0 * 12 + (m0 - 1) + months;
      const y = Math.floor(total / 12), m = total % 12 + 1;
      const lastDay = new Date(Date.UTC(y, m, 0)).getUTCDate();
      const occKey = y + "-" + String(m).padStart(2, "0") + "-" +
        String(Math.min(day0, lastDay)).padStart(2, "0");
      const t = zonedToUtc(occKey, e.startMin, tz);
      if (t >= fromMs) return t;
    }
  }
  return 0;
}
function calDhakaDate(ms) {
  return new Date(ms + 6 * 3600000).toISOString().slice(0, 10);
}
async function calendarTick(env) {
  const now = Date.now();
  if (now < calNextCheckAt) return;
  // v4.94: cross-isolate tick lock; overlapping crons read the
  // same sentKeys snapshot and double-sent reminders/holidays.
  const lock = await claimLock("calendar-tick-lock", 120 * 1000)
    .catch(() => null);
  if (!lock) { calNextCheckAt = now + 60000; return; }
  try {
    return await calendarTickInner(env, now);
  } catch (e) {
    // Retry soon and let the cron persist the error; a failed
    // tick must not park the skip hint an hour ahead.
    calNextCheckAt = Date.now() + 60000;
    throw e;
  } finally { await releaseLock(lock).catch(() => {}); }
}
// v4.92 tick persist merges ONLY sentKeys/holidaySentDay into
// the CURRENT record via CAS: a sync landing during the tick
// (new event/tombstone) is never overwritten by the tick's
// stale snapshot (that resurrected deleted events).
async function calendarPersistSent(sent, holidaySentDay,
    removedKeys) {
  const r = await casKv("calendar", cur => {
    if (!cur || !(Array.isArray(cur.events) ||
        (cur.chunked === 2 && Array.isArray(cur.chunks))))
      return { abort: true, result: false };
    const mergedSent = { ...(cur.sentKeys || {}) };
    for (const k of Object.keys(sent))
      mergedSent[k] = Math.max(mergedSent[k] || 0, sent[k]);
    // Persist pruned deletions too (only when the stored
    // value is not newer than the tick's snapshot, so a
    // concurrent resend is never deleted).
    for (const k of removedKeys || [])
      if ((mergedSent[k] || 0) <= (sent[k] || 0) ||
          !(k in sent)) delete mergedSent[k];
    const pruned = pruneSentKeys(mergedSent, Date.now());
    return { value: { ...cur, sentKeys: pruned.sent,
      holidaySentDay: holidaySentDay &&
        holidaySentDay > (cur.holidaySentDay || "")
        ? holidaySentDay : (cur.holidaySentDay || "") },
      result: true };
  }, 365 * 24 * 3600);
  // A lost CAS race means sentKeys were NOT persisted:
  // throw so the cron records calendar-error and retries
  // soon, instead of reading as a successful tick.
  if (r && r.conflict)
    throw new Error("calendar sentKeys persist conflict");
}
async function calendarTickInner(env, now) {
  const rec = await loadCalendarRecord();
  if (!rec || !Array.isArray(rec.events)) {
    // Short skip only: a sync landing in another isolate does
    // not clear this isolate's hint, so a long park could
    // skip a reminder (and the 08:00 holiday) entirely.
    calNextCheckAt = now + 60000;
    return { skipped: "no-calendar" };
  }
  const pruned0 = pruneSentKeys(rec.sentKeys || {}, now);
  const sent = pruned0.sent;
  const removedKeys = pruned0.removed;
  let dirty = removedKeys.length > 0,
    nextDue = Infinity, retrySoon = false;
  const due = [];
  // Stored events are untrusted shape (corrupt/legacy rows):
  // clean before use so one bad row cannot crash every tick.
  const tickEvents = cleanCalendarEvents(rec.events) || [];
  for (const e of tickEvents) {
    if (e.reminderMin == null || e.reminderMin < 0) continue;
    // Reminder catch-up until the event STARTS: if the cron /
    // server was down past the reminder time, the reminder is
    // still sent while the event is upcoming (the old fixed
    // 10-min window silently dropped it). 60s grace past start
    // for a tick landing exactly on the start minute.
    // v4.94: choose occurrence by REMINDER time. Daily event
    // + 1-day reminder: at today's start the due reminder is
    // for TOMORROW's occurrence; checking only the next start
    // missed it until event start. Walk occurrences while
    // their reminder time is already due (cap 40).
    let occ = calOccurrence(e, now - 10 * 60000); // v4.92 grace
    for (let iter = 0; occ && iter < 40; iter++) {
      const at = occ - e.reminderMin * 60000;
      const key = e.id + ":" + occ;
      if (at > now) {
        // Never send early (the old +30s window buzzed
        // before the reminder time); park until due.
        nextDue = Math.min(nextDue, at);
        break;
      }
      // createdAt guard: never fire a reminder whose time
      // is before the event existed (new/restored event with
      // a long reminder must not buzz instantly). Catch-up
      // window is start+10min, same as the phone.
      const created = e.createdAt || e.modifiedAt || 0;
      if (occ >= now - 10 * 60000 && !sent[key] &&
          (!created || at >= created))
        due.push({ e, start: occ, key });
      occ = calOccurrence(e, occ + 1);
    }
  }
  due.sort((a, b) => a.start - b.start);
  const dhaka = new Date(now + 6 * 3600000);
  const todayKey = calDhakaDate(now);
  // Holiday notice: due at 08:00 Dhaka. Tomorrow's notice
  // catches up until 20:00; TODAY's notice catches up
  // until midnight (a holiday added after 20:00 was never
  // announced at all under the old window). Sent keys
  // carry the name hash, so a renamed holiday re-announces.
  let holidayDue = [];
  const dhakaHour = dhaka.getUTCHours();
  if (dhakaHour >= 8) {
    const extra = (await cacheGet("calendar-holidays-extra")
      .catch(() => null)) || {};
    const all = mergedHolidays(extra).holidays;
    const tomorrowKey = calDhakaDate(now + 86400000);
    const candidates = [];
    // Extra-holiday values come from kv: coerce to String so
    // a non-string name cannot crash name.replace below.
    if (all[todayKey]) candidates.push({ date: todayKey,
      name: String(all[todayKey]), when: "Today" });
    if (dhakaHour < 20 && all[tomorrowKey])
      candidates.push({ date: tomorrowKey,
        name: String(all[tomorrowKey]), when: "Tomorrow" });
    for (const h of candidates)
      h.sentKey = "holiday:" + h.date + ":" + h.when + ":" +
        hashStr(h.name);
    holidayDue = candidates.filter(h => !sent[h.sentKey]);
    if (!holidayDue.length &&
        rec.holidaySentDay !== todayKey) {
      rec.holidaySentDay = todayKey; dirty = true;
    }
  }
  // Next 08:00 Dhaka is always a wake point for the skip hint,
  // so the hint can never park past the holiday notice.
  const dhakaMidnight = Date.UTC(dhaka.getUTCFullYear(),
    dhaka.getUTCMonth(), dhaka.getUTCDate()) - 6 * 3600000;
  let nextHolidayAt = dhakaMidnight + 8 * 3600000;
  if (nextHolidayAt <= now) nextHolidayAt += 86400000;
  const armNext = () => {
    // 2-min skip-hint cap (was 10): a sync in another
    // isolate cannot clear this hint, so a long park could
    // miss a late-added holiday/reminder's due time.
    calNextCheckAt = calParkAt(now,
      now + (retrySoon ? 60000 : 2 * 60000),
      nextDue, nextHolidayAt);
  };
  if (!due.length && !holidayDue.length) {
    if (dirty) await calendarPersistSent(sent, rec.holidaySentDay,
      removedKeys);
    armNext();
    return { due: 0, holidayDue: 0 };
  }
  const sync = await cacheGet("sync").catch(() => null);
  const token = syncToken(env, sync);
  if (!token) {
    // v4.93: park 5 min instead of retrying every minute
    // (dead token cleared / no token yet); phone alarm is
    // primary and catch-up still covers the backup copy.
    retrySoon = false; armNext();
    // Park retries, but never past the next due check.
    calNextCheckAt = Math.max(calNextCheckAt,
      calParkAt(now, now + 5 * 60000, nextDue, nextHolidayAt));
    return { due: due.length, holidayDue: holidayDue.length,
      error: "no device token" };
  }
  // v4.93 per-invocation cap + subrequest gate: the old
  // slice(0,20) dual-track sends were 40 FCM subrequests
  // ungated, before the weather check in the same cron.
  // Max 4 sends (8 FCM) and only while this run is under
  // the reserve line; the rest defer to the next minute
  // (catch-up window covers it, sorted by start).
  let tickSends = 0, tickDead = false;
  // v4.94: reserve 1 of 4 slots for holiday notice so a due
  // reminder backlog cannot starve it past 20:00.
  const dueCap = holidayDue.length ? 3 : 4;
  const tickAllowed = () => tickSends < 4 &&
    subreqUsedInRun() < 24;
  const dueAllowed = () => tickSends < dueCap &&
    subreqUsedInRun() < 24;
  let sentCount = 0;
  for (const d of due) {
    if (!dueAllowed()) { retrySoon = true; break; }
    const when = dateKeyInTz(d.start, d.e.tz || "Asia/Dhaka") +
      " " + String(Math.floor(d.e.startMin / 60)).padStart(2, "0") +
      ":" + String(d.e.startMin % 60).padStart(2, "0");
    const alertId = "cal-" + d.key.replace(":", "-");
    // Byte-capped for FCM 4KB (title+body duplicated in
    // data+notification); phone local alarm has full text.
    const { title, body } = calendarFcmText(d.e.title, when,
      d.e.location, d.e.note);
    tickSends++;
    // Pending first (like weather alerts): offline past
    // the FCM TTL no longer loses the backup — repush
    // stages + app-open flush deliver it, phone dedupes
    // by eventKey. Expiry = event start + 1h.
    const kept = await pendingStore({ alertId,
      eventId: alertId, key: "calendar_reminder",
      keys: ["calendar_reminder"], type: "calendar_reminder",
      eventKey: d.key, important: d.e.important ? 1 : 0,
      title, body, sev: 2, createdAt: now, hazard: "reminder",
      lastPushAt: now, allowLongExpiry: true,
      expiresAt: d.start + 3600000 }).catch(() => false);
    const r = await sendPush(env, token, { title, body,
      ttlSec: ttlSecUntil(d.start + 3600000, now),
      data: { type: "calendar_reminder", alertId,
        eventId: alertId, eventKey: d.key, hazard: "reminder",
        createdAt: String(now),
        expiresAt: String(d.start + 3600000),
        sev: "2", important: d.e.important ? "1" : "0",
        title, body, ts: String(now) }, tag: alertId })
      .catch(() => ({ ok: false }));
    if (r && r.ok && kept) {
      sent[d.key] = now; dirty = true; sentCount++;
    } else if (r && r.ok && !kept) retrySoon = true;
    else if (r && r.deadToken) { tickDead = true; break; }
    else retrySoon = true;
  }
  if (!tickDead && due.length > sentCount &&
      due.some(d => !sent[d.key])) retrySoon = true;
  let holidaySent = 0;
  for (const hday of holidayDue) {
    if (tickDead) break;
    if (!tickAllowed()) { retrySoon = true; break; }
    const alertId = "calh-" + hday.date + "-" +
      hday.when.toLowerCase() + "-" + hashStr(hday.name);
    const title = "Govt holiday " + hday.when.toLowerCase();
    const body = hday.name.replace(/ \*$/, "") + " · " + hday.date;
    // eventKey = sentKey, name hash included: the phone
    // canonicalises holiday:date:when:hash keeping the
    // hash, so a renamed holiday re-announces once and
    // the same name dedupes (one sound) on both sides.
    const eventKey = hday.sentKey;
    tickSends++;
    const holExpiry = Date.parse(hday.date +
      "T23:59:59.999+06:00");
    const kept = await pendingStore({ alertId,
      eventId: alertId, key: "calendar_holiday",
      keys: ["calendar_holiday"], type: "calendar_holiday",
      eventKey, title, body, sev: 2, createdAt: now,
      hazard: "holiday",
      lastPushAt: now, allowLongExpiry: true,
      expiresAt: holExpiry }).catch(() => false);
    const r = await sendPush(env, token, { title, body,
      ttlSec: ttlSecUntil(holExpiry, now),
      data: { type: "calendar_holiday", alertId,
        eventId: alertId, eventKey, hazard: "holiday",
        createdAt: String(now), expiresAt: String(holExpiry),
        sev: "2", title, body, ts: String(now) }, tag: alertId })
      .catch(() => ({ ok: false }));
    if (r && r.ok && kept) {
      sent[hday.sentKey] = now;
      dirty = true; holidaySent++;
    } else if (r && r.deadToken) { tickDead = true; break; }
    else retrySoon = true;
  }
  if (holidayDue.length && holidaySent === holidayDue.length) {
    rec.holidaySentDay = todayKey; dirty = true;
  }
  // Strict persist: a lost sentKeys write re-sends on the next
  // tick (app dedupes by eventKey) and the error is recorded
  // by the cron instead of reading as success.
  if (dirty) await calendarPersistSent(sent, rec.holidaySentDay,
      removedKeys);
  if (tickDead) retrySoon = false;
  armNext();
  if (tickDead)
    calNextCheckAt = Math.max(calNextCheckAt,
      calParkAt(now, now + 5 * 60000, nextDue, nextHolidayAt));
  return { due: due.length, sent: sentCount,
    holidayDue: holidayDue.length, holidaySent, retrySoon,
    deadToken: tickDead, tickSends };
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
  const earlyData = msg.data || {};
  let earlyTtlSec = msg.ttlSec == null ? 3600 : Math.floor(msg.ttlSec);
  const earlyExpiresAt = Number(earlyData.expiresAt || 0);
  if (earlyExpiresAt > 0)
    earlyTtlSec = Math.min(earlyTtlSec,
      ttlSecUntil(earlyExpiresAt, Date.now()));
  if (!Number.isFinite(earlyTtlSec) || earlyTtlSec <= 0)
    return { ok: false, status: 0, expired: true,
      error: "expired before FCM send" };
  if (!env.FCM_PROJECT_ID || !env.FCM_CLIENT_EMAIL || !env.FCM_PRIVATE_KEY)
    return { ok: false, error: "FCM secrets not set" };
  if (token && deadTokenHashes.has(tokenHashPure(token)))
    return { ok: false, status: 404, deadToken: true,
      error: "token dead (this run)" };
  let access;
  try { access = await getAccessToken(env); }
  catch { return { ok: false, status: 0, error: "oauth failed" }; }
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
  // v4.54: normal weather only — one collapse key, so FCM
  // keeps only the latest while the phone is offline.
  const normalWeather = data.type === "alert" &&
    isNormalWeatherNotif(msg.title || data.title, sev,
      data.hazard, data.key, data.keys,
      data.nonNormal === "1");
  const collapseKey = msg.collapseKey ||
    (data.type === "loc" ? "loc"
      : (data.type === "server_down" || data.type === "server_ok")
        ? "control" : normalWeather ? "weather-normal" : null);
  // Sev1 normal weather is single-track: give it the
  // SAME notify collapse key the sev2 dual-track uses,
  // so sev1/sev2 normal alerts replace each other in
  // FCM's offline queue instead of stacking.
  const singleCollapseKey = normalWeather && sev < 2
    ? "weather-normal-notify" : collapseKey;
  const displayTitle = data.type === "alert"
    ? emergencyDisplayTitle(msg.title, sev) : msg.title;
  const ttlSec = Math.min(earlyTtlSec, 28 * 24 * 3600);
  const message = { token, data,
    android: { priority: high ? "HIGH" : "NORMAL",
      ttl: ttlSec + "s",
      ...(singleCollapseKey
        ? { collapse_key: singleCollapseKey } : {}) } };
  if (msg.title && !msg.dataOnly) {
    message.notification = { title: displayTitle, body: msg.body };
    // Step 3: sev1 info tray copy is quiet too (no sound),
    // else the FCM tray track would buzz what the app
    // deliberately posts silent. Calendar sev2 unaffected.
    const quietTray = quietInfoPure(data.hazard,
      sevExactPure(data.sev),
      data.action, data.keys || data.key,
      { eventId: data.eventId, canonicalId: data.canonicalId,
        alertId: data.alertId, eventKey: data.eventKey,
        controlId: data.controlId, type: data.type,
        scopeKind: data.scopeKind, key: data.key,
        nonNormal: data.nonNormal });
    message.android.notification = quietTray
      ? { channel_id: "weather_info_quiet_v1",
          tag: msg.tag || "instaweather" }
      : { channel_id: "alerts", sound: "default",
          tag: msg.tag || "instaweather" };
  }
  const sendOne = async (m, retried) => {
    bumpSubreq();
    const res = await fetch(
      `https://fcm.googleapis.com/v1/projects/${env.FCM_PROJECT_ID}/messages:send`,
      { method: "POST",
        headers: { Authorization: `Bearer ${access}`, "content-type": "application/json" },
        body: JSON.stringify({ message: m }), signal: AbortSignal.timeout(10000) });
    const text = await res.text();
    // Cached OAuth token revoked/rotated: clear, refetch, retry
    // once instead of failing every push until cache expiry.
    if (res.status === 401 && !retried) {
      // Clear only if the cache still holds the token that just
      // failed: a concurrent dual-track send may already have
      // minted a fresh one, which must not be thrown away.
      if (cachedToken === access) {
        cachedToken = null; cachedExp = 0; cachedTokenFor = null;
      }
      access = await getAccessToken(env).catch(() => access);
      return sendOne(m, true);
    }
    return { ok: res.ok, status: res.status,
      deadToken: !res.ok &&
        fcmDeadTokenPure(res.status, text),
      body: text.slice(0, 300) };
  };
  // v3.83 dual-track sev3, v4.16 dual-track sev2 too:
  // notification track (system tray even if guest frozen) +
  // data track (app wakes, sound loop). Notification tag =
  // alertId; app dedupe by alertId/eventId/tray record
  // prevents double buzz whichever track lands first.
  if (sev >= 2 && msg.title && data.alertId && !msg.dataOnly) {
    // Separate collapse keys per track: sharing one key (the
    // normal-weather "weather-normal") let FCM's offline queue
    // collapse the notification and data tracks into ONE,
    // defeating dual-track exactly when the phone was offline.
    // Newer normal alerts still replace older ones per track.
    const dataMsg = { token,
      data: { ...data, track: "data",
        ...(displayTitle ? { title: displayTitle } : {}) },
      android: { priority: "HIGH", ttl: message.android.ttl,
        ...(collapseKey
          ? { collapse_key: collapseKey + "-data" } : {}) } };
    const notifMsg = { ...message,
      data: { ...data, track: "notif",
        ...(displayTitle ? { title: displayTitle } : {}) },
      android: { ...message.android,
        ...(collapseKey
          ? { collapse_key: collapseKey + "-notify" } : {}),
        notification: { ...message.android.notification,
          tag: data.alertId } } };
    // allSettled: one track throwing (network/timeout) must not
    // discard the other track's success or throw to the caller.
    const settled = await Promise.allSettled(
      [sendOne(notifMsg), sendOne(dataMsg)]);
    const pick = r => r.status === "fulfilled" ? r.value
      : { ok: false, status: 0, body: "" };
    const a = pick(settled[0]), b = pick(settled[1]);
    const dead = !(a.ok || b.ok) && (a.deadToken || b.deadToken);
    if (dead) await clearDeadSyncToken(env, token);
    return { ok: a.ok || b.ok, status: a.status, dual: true,
      deadToken: dead,
      notifOk: a.ok, dataOk: b.ok, body: (a.body||"").slice(0,150) };
  }
  const single = await sendOne(message).catch(() =>
    ({ ok: false, status: 0, error: "fcm fetch failed" }));
  if (single.deadToken) await clearDeadSyncToken(env, token);
  return single;
}

// Cached FCM OAuth token (isolate global, shared on purpose).
// Single-flight mint: concurrent pushes (dual-track, repush +
// alert) share one token request instead of each minting its
// own. Keyed by client email so a rotated secret in a long-lived
// isolate never reuses the previous account's token.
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
  bumpSubreq();
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
    body: `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${jwt}`,
    signal: AbortSignal.timeout(10000),
  });
  const d = await res.json();
  if (!d.access_token) throw new Error("oauth failed");
  cachedToken = d.access_token;
  cachedTokenFor = env.FCM_CLIENT_EMAIL;
  cachedExp = Date.now() +
    (Number.isFinite(d.expires_in) ? d.expires_in : 3600) * 1000;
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
// Answered<4 (lightened/partial blend) must NOT confirm
// thunder by itself: 0 thunder votes out of 3 used to
// confirm main-model thunder into a false emergency.
const thunderConfirmed = (votes, answered) =>
  thunderVote(votes, answered);

// Weighted fog/sky evidence (mirrors the app spec).
// evidence rows {kind, distKm, obsMs, visM, phenom,
// cloudPct}: kind 0 METAR, 1 BMD (stations), 2 WeatherAPI,
// 3 OpenWeather, 4 Google (APIs); phenom 2 exact FG,
// 1 partial, 0 none, -1 HZ/FU. Station weight falls with
// distance, every row decays with observation age, and the
// API family fog/clear sums are capped so three APIs cannot
// outvote a near station. Local saturation only supports
// existing fog evidence, never creates it. Cloudy pct is
// weight-averaged with hysteresis both ways (the old sky
// vote could only raise cloudiness, never lower it).
// Returns {state, score, sky, visM, visSource}: state
// 3 confirmed, 2 likely, 1 possible, 0 unknown, -1 clear;
// sky 0..3 or -1 no evidence; visSource 2 station, 1 API,
// 0 model, -1 none.
function fogSkyPure(evidence, local, now, prevSkyCode) {
  const loc = local || {};
  const rows = (Array.isArray(evidence) ? evidence : [])
    .filter(r => r && Number.isFinite(r.kind) &&
      r.kind >= 0 && r.kind <= 4);
  // Per-field age: vis/phenom/cloud each age by their own
  // report time (visObsMs/phenomObsMs/cloudObsMs, default
  // obsMs). An old BMD fog description beside a fresh
  // visibility must not vote fresh, and a fresh fog
  // description must not be cancelled by an old clear
  // visibility (or the reverse).
  const ageFactor = (kind, obsMs) => {
    if (!(obsMs > 0) || !Number.isFinite(obsMs)) return 0;
    const ageMin = (now - obsMs) / 60000;
    if (ageMin < -5) return 0; // future-dated: not evidence
    if (kind === 1)
      return ageMin <= 90 ? 1 : ageMin <= 180 ? 0.5 : 0;
    return ageMin <= 45 ? 1 : ageMin <= 75 ? 0.5 : 0;
  };
  const stationBase = d => !(d >= 0) || !Number.isFinite(d) ? 0
    : d <= 10 ? 4 : d <= 25 ? 2.5 : d <= 45 ? 1.2 : 0;
  let stationFog = 0, stationClear = 0, apiFog = 0, apiClear = 0;
  let cloudSum = 0, cloudWeight = 0;
  let nearStationFog = false;
  // Canonical visibility candidates: freshest first
  // (age factor), then nearest station / newest API row.
  let bestStation = null, bestApi = null;
  for (const r of rows) {
    const station = r.kind <= 1;
    const baseW = station ? stationBase(r.distKm) : 1.5;
    const visObs = r.visObsMs != null ? r.visObsMs : r.obsMs;
    const phenomObs = r.phenomObsMs != null
      ? r.phenomObsMs : r.obsMs;
    const visAge = ageFactor(r.kind, visObs);
    const phenomAge = ageFactor(r.kind, phenomObs);
    const cloudAge = ageFactor(r.kind,
      r.cloudObsMs != null ? r.cloudObsMs : r.obsMs);
    // NaN visibility is a broken reading, not "missing"
    // (-1): it earns neither fog credit nor clear credit
    // and never becomes the canonical visibility.
    const visNaN = typeof r.visM === "number" &&
      Number.isNaN(r.visM);
    const vis = Number.isFinite(r.visM) ? r.visM : -1;
    const phenom = Number.isFinite(r.phenom) ? r.phenom : 0;
    let fogDelta = 0, clearDelta = 0;
    if (!visNaN && baseW > 0) {
      if (phenom === 2) {
        // Description alone 0.7, measured <1000 m full;
        // a dead visibility field cannot kill a fresh
        // description, a fresh >=1000 m measurement
        // overrides it (handled by clearDelta below).
        fogDelta = baseW * Math.max(0.7 * phenomAge,
          vis >= 0 && vis < 1000
            ? Math.min(phenomAge, visAge) : 0);
        // Contradiction (fog desc vs >=1000 m vis): the
        // fresher field wins by RAW report time, not
        // bucketed age factor (BMD bucket is 90 min
        // wide: an 80-min clear vis and a 5-min fog
        // desc share factor 1.0, and the old clear
        // must not kill the new fog). Equal times:
        // measured vis wins. A dead/future vis field
        // (visAge 0) never kills. Mirrors Java.
        if (vis >= 1000 && visAge > 0 &&
            visObs >= phenomObs) fogDelta = 0;
      } else if (phenom === 1 && vis >= 0 && vis < 1000)
        fogDelta = 0.35 * baseW * Math.min(phenomAge, visAge);
      else if (phenom === 0 && station && vis >= 0 && vis < 1000)
        fogDelta = 0.5 * baseW * visAge;
      if (vis >= 1500) clearDelta = -baseW * visAge;
      else if (vis >= 1000) clearDelta = -0.3 * baseW * visAge;
      if (phenom === 2 && vis >= 1000 && phenomAge > 0 &&
          phenomObs > visObs)
        clearDelta = 0;
      else if (phenom === -1 && vis >= 0 && vis < 1000)
        clearDelta = -0.5 * baseW * Math.min(phenomAge, visAge);
    }
    // A clear visibility superseded by a newer exact-fog
    // description on the same row is not current truth:
    // never canonical ("5.0 km / Dense fog"). Another
    // row / API / model may supply the display value.
    const visSuperseded = phenom === 2 && vis >= 1000 &&
      phenomAge > 0 && phenomObs > visObs;
    if (station) {
      stationFog += fogDelta; stationClear += clearDelta;
      if (r.distKm >= 0 && r.distKm <= 25 &&
          phenom === 2 && fogDelta > 0) nearStationFog = true;
      if (!visSuperseded && !visNaN && vis >= 0 && visAge > 0 &&
          Number.isFinite(r.distKm) &&
          r.distKm >= 0 && r.distKm <= 45) {
        const cand = { vis, age: visAge, dist: r.distKm,
          kind: r.kind,
          obs: r.visObsMs != null ? r.visObsMs : r.obsMs };
        // Deterministic tie-break: freshest, nearest,
        // newest, lowest vis, lowest kind (order-free).
        if (!bestStation || cand.age > bestStation.age ||
            (cand.age === bestStation.age &&
              (cand.dist < bestStation.dist ||
                (cand.dist === bestStation.dist &&
                  (cand.obs > bestStation.obs ||
                    (cand.obs === bestStation.obs &&
                      (cand.vis < bestStation.vis ||
                        (cand.vis === bestStation.vis &&
                          cand.kind < bestStation.kind))))))))
          bestStation = cand;
      }
    } else {
      if (fogDelta > 0) apiFog += fogDelta;
      apiClear += clearDelta;
      if (!visSuperseded && !visNaN && vis >= 0 && visAge > 0) {
        const cand = { vis, age: visAge, kind: r.kind,
          obs: r.visObsMs != null ? r.visObsMs : r.obsMs };
        if (!bestApi || cand.age > bestApi.age ||
            (cand.age === bestApi.age &&
              (cand.obs > bestApi.obs ||
                (cand.obs === bestApi.obs &&
                  (cand.vis < bestApi.vis ||
                    (cand.vis === bestApi.vis &&
                      cand.kind < bestApi.kind))))))
          bestApi = cand;
      }
    }
    // Borrowed cloud carries its own station distance
    // (cloudDistKm): weight by that, never the pick's,
    // exactly as cloudObsMs ages it by its own report
    // time. A far pick (baseW 0) must not kill a near
    // borrowed cloud, nor a near pick inflate a far one.
    const cloudBaseW = station
      ? stationBase(r.cloudDistKm != null
          ? r.cloudDistKm : r.distKm)
      : baseW;
    if (Number.isFinite(r.cloudPct) && r.cloudPct >= 0 &&
        cloudBaseW > 0 && cloudAge > 0) {
      const w = cloudBaseW * cloudAge;
      cloudSum += Math.min(100, r.cloudPct) * w;
      cloudWeight += w;
    }
  }
  const fogEvidence = stationFog + Math.min(apiFog, 1.5);
  // API contradiction never erases station fog: API clear
  // votes only count when no station fog evidence exists.
  let score = fogEvidence + stationClear +
    (stationFog > 0 ? 0 : Math.max(apiClear, -1.5));
  if (fogEvidence > 0) {
    let localScore = 0;
    if (Number.isFinite(loc.spread))
      localScore += loc.spread <= 1 ? 2.5
        : loc.spread <= 2 ? 1.5 : loc.spread <= 3 ? 0.5 : 0;
    if (loc.modelVisM >= 0)
      localScore += loc.modelVisM < 1000 ? 1
        : loc.modelVisM < 2000 ? 0.5 : 0;
    if (loc.modelFog) localScore += 0.5;
    score += Math.min(localScore, 2.5);
  }
  // Soft veto: dry, unsaturated local air with good model
  // visibility and no near-station exact fog caps the score
  // at possible, however far stations/APIs vote.
  if (Number.isFinite(loc.spread) && loc.spread > 4 &&
      Number.isFinite(loc.rh) && loc.rh >= 0 && loc.rh < 80 &&
      loc.modelVisM > 5000 && !nearStationFog)
    score = Math.min(score, 1.4);
  let state = score >= 4 ? 3 : score >= 2.5 ? 2
    : score >= 1 ? 1 : score <= -2 ? -1 : 0;
  // API-only fog is at most LIKELY (2), never CONFIRMED:
  // only a station can confirm fog (and raise the alert).
  if (stationFog <= 0 && state > 2) state = 2;
  if (Number.isFinite(loc.modelCloudPct) &&
      loc.modelCloudPct >= 0) {
    cloudSum += Math.min(100, loc.modelCloudPct) * 3;
    cloudWeight += 3;
  }
  let sky = -1;
  if (cloudWeight > 0) {
    const pct = cloudSum / cloudWeight;
    const up = [15, 40, 75], down = [10, 32, 65];
    if (Number.isFinite(prevSkyCode) &&
        prevSkyCode >= 0 && prevSkyCode <= 3) {
      sky = prevSkyCode;
      while (sky < 3 && pct >= up[sky]) sky++;
      while (sky > 0 && pct < down[sky - 1]) sky--;
    } else sky = pct < 15 ? 0 : pct < 40 ? 1
      : pct < 75 ? 2 : 3;
  }
  let visM = -1, visSource = -1;
  if (bestStation) { visM = bestStation.vis; visSource = 2; }
  else if (bestApi) { visM = bestApi.vis; visSource = 1; }
  else if (Number.isFinite(loc.modelVisM) &&
      loc.modelVisM >= 0) {
    visM = loc.modelVisM; visSource = 0;
  }
  return { state, score, sky, visM, visSource };
}

// Fog alert re-trigger guard (pure): confirmed fog alerts
// once per episode. A dip to likely/possible/unknown
// (2/1/0) inside the same episode (alert already fired
// within 6 h) must not alert again; only a clear (-1,
// which also erases fogAlertAt), an alert older than
// 6 h, or a first confirmation alerts.
function fogAlertDuePure(fogNow, hasPrev, prevFogState,
    prevCode, fogAlertAt, now) {
  if (!fogNow) return false;
  if (!hasPrev) return true;
  const prevState = prevFogState != null ? prevFogState
    : (prevCode === 45 || prevCode === 48) ? 3 : 0;
  if (prevState === 3) return false;
  if (prevState >= 0 && fogAlertAt > 0 &&
      now - fogAlertAt < 6 * 3600 * 1000 &&
      now - fogAlertAt >= -5 * 60 * 1000) return false;
  return true;
}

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
function tafValidToMs(rawTaf, nowMs) {
  try {
    const tok = String(rawTaf || "").trim().split(/\s+/);
    for (const t of tok) {
      if (/^[0-9]{4}\/[0-9]{4}$/.test(t)) {
        let from = tafDayHourMs(+t.slice(0, 2), +t.slice(2, 4), nowMs);
        let to = tafDayHourMs(+t.slice(5, 7), +t.slice(7, 9), nowMs);
        if (to <= from) to += 24 * 3600 * 1000;
        return to;
      }
    }
  } catch {}
  return 0;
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
    const groupStart = (a, b) => {
      const head = tok[a];
      if (/^FM[0-9]{6}$/.test(head)) {
        let t = tafDayHourMs(+head.slice(2, 4),
          +head.slice(4, 6), nowMs) +
          (+head.slice(6, 8)) * 60000;
        // Anchor FM inside the validity window (month
        // boundary: nearest-month guess can land a month
        // off, making a stale FM group look current).
        while (t < validFrom - 6 * 3600000) t += 86400000;
        while (t > validTo + 6 * 3600000) t -= 86400000;
        return t;
      }
      const p = periodOf(a, b);
      return p ? p[0] : null;
    };
    for (let g = 0; g < groups.length; g++) {
      const [a, b] = groups[g];
      let gFrom = validFrom, gTo = validTo;
      if (g > 0) {
        const head = tok[a];
        if (/^FM[0-9]{6}$/.test(head)) {
          gFrom = groupStart(a, b);
        } else {
          const p = periodOf(a, b);
          if (p) [gFrom, gTo] = p;
        }
      }
      // Every group ends where the next group starts:
      // an FM fog group superseded by a later FM clear
      // group must not keep voting fog until validTo.
      if (g + 1 < groups.length) {
        const ns = groupStart(groups[g + 1][0],
          groups[g + 1][1]);
        if (ns != null && ns > gFrom && ns < gTo) gTo = ns;
      }
      if (gTo <= nowMs || gFrom > horizon) continue;
      if (tafGroupDenseFog(tok, a, b)) return true;
    }
    return false;
  } catch { return false; }
}

// ---------------- small helpers ----------------

async function fetchJson(u, headers) {
  bumpSubreq();
  const res = await fetch(u, {
    headers: { "User-Agent": "Instaweather (personal weather app)", ...(headers || {}) },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.json();
}
async function fetchText(u) {
  bumpSubreq();
  const res = await fetch(u, {
    headers: { "User-Agent": "Instaweather (personal weather app)" },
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
    // Re-arm FIRST: a slow materialize (FCM timeouts) must not
    // delay the next heartbeat past the watchdog's 90s limit.
    // Overlapping alarms are safe: heartbeat write is idempotent,
    // push-test materialize is lock-guarded, and the busy flag
    // keeps the delayed-pending wake single-flight in this DO.
    try { await this.state.storage.setAlarm(Date.now() + 20000); }
    catch {} // cron (1 min) re-arms if this ever fails
    try { await cachePut("heartbeat", { at: Date.now() }, 3600); } catch {}
    if (this.busy) return;
    this.busy = true;
    try {
      try { await materializeDelayedPending(); } catch {} // v3.58
      try { await materializePushTest(this.env); } catch {} // v3.89
    } finally { this.busy = false; }
  }
}
async function ensureHeartbeat(env) {
  if (!env.HEARTBEAT) return;
  const stub = env.HEARTBEAT.get(env.HEARTBEAT.idFromName("main"));
  bumpSubreq();
  await stub.fetch("https://heartbeat/start");
}

// Pure helpers exported for node regression checks (no effect
// on the Worker runtime).
export { emergencyPaceOk, blendStaleForThunder, calibrationAgeOk,
  parseLightning, calOccurrence, validateBmdCap,
  fcmDeadTokenPure, tokenHashPure, syncToken, syncLatLonPure,
  mergedHolidays, cleanCalendarEvents, zonedToUtc, validDateKey,
  mergeCalendarSets, canonicalCalendarEvent, tokenDeadActive,
  priorityBudgetOk, calendarDownloadPage, calendarEventsVersion,
  calendarFcmText, truncateUtf8, calParkAt, thunderConfirmed,
  thunderVote, tafDenseFogSoon, tafValidToMs, hazardForKey,
  hazardFromText, hazardExpiryMs, bundleMeta, ttlSecUntil,
  stripDuplicateAdvice, polishBody, quietInfoPure, sevExactPure,
  actionLineHazard, bodyWithAction,
  nonNormalKeys, isNormalWeatherNotif, calendarChunks,
  calendarChunkKey, pruneSentKeys, controlRetryDue,
  controlFailBackoffMs, dhakaDayKey, cleanTombstones,
  step2Decision, step2AqiKnown, step2LightningKnown,
  pendingRowLive, supersededNormal, pendingEvictIds,
  waHistAdd, waBaselinePick, metarPairPick,
  step2UnknownBlocks, step2TierKnown, step2UpdateAlertId,
  step2PrevAqi, step2FogVisKnown, step2TafKnown,
  activeKeepEpisodes, bmdQueueOrder, repushStage,
  step2OrphanPlan, bmdCapDeadStatus, tempGatePure, dhakaClock,
  tempGateHeldFeels, tempGateSwingOk, secondaryBaselineKeep,
  metarGateUsable, fogSkyPure, fogAlertDuePure,
  metarPickPure, bmdPickPure, metarMergePure,
  metarPhenom, metarCloudPct,
  metarVisibM, noaaMetarTokensPure, fogBaselinePure,
  googlePhenomPure, googleVisMetersPure, bmdFogPhenomPure };
