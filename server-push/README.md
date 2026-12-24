# Instaweather server-push

Cloudflare Workers (free tier) that check the weather server-side and
push alerts to the Instaweather app via FCM, so alerts arrive even
when the phone app is frozen/removed from recents. The app also does
its own local checks; the server is the always-awake road, not the
only one. No Telegram/ntfy extra apps.

## Pieces
- `worker/src/index.js` — main worker. Cron `*/1 * * * *`:
  heartbeat + control resend every minute, full weather check every
  5 minutes (1-minute fast risk mode when thunder/rain/route risk),
  pending-alert repush and BMD CAP polling on non-weather minutes
  (phase separation keeps each invocation inside the free-tier
  subrequest budget; optional work defers via persisted state).
  Heartbeat Durable Object alarm every 20 s.
- `watchdog/src/index.js` — independent watchdog, DO alarm every
  10 s + 1-min cron re-arm. Reads heartbeat/last-run from shared D1;
  down = heartbeat >90 s or weather check >12 min. Direct FCM
  control push (data-only, `collapse_key: "control"`, HIGH for
  server_down / NORMAL for server_ok), main-worker fallback with the
  same controlId. Ack-resend: same controlId after ~3 min, max 3.
- State in D1 (`kv` table + `pending_alerts`), Cache API fallback.
- `app-scaffolding/PushService.java` — early scaffolding, kept for
  reference; the live receiver is in the app source tree.

## Weather check
Mirrors the app alert rules/text: thunder, rain_start/now/stop,
heavy_rain, temp_change/swing, heat, wind, fog, fog_taf, aqi,
lightning (Xweather, risk-gated), route_emergency/departure.
Dedupe windows mirror the app; severity increase re-alerts. Every
real alert is stored pending until the app acks it shown
(sev3 6 h / sev2 3 h / sev1 1 h expiry, severity-aware cap:
soft 20 unacked, sev3 overflow to hard 50, lowest severity evicted
first). Unacked repush: sev3 at +1/+3/+10 min stages, sev2 at
+2/+5 min, capped per invocation, highest severity first.
Sev2/sev3 pushes are dual-track (notification + data, tag =
alertId); app dedupe prevents double buzz.

Sources, tiered with a quota ledger (server share of each free
limit, so app + server stay inside it):
- Open-Meteo main every 5 min; 9-model blend tier-cached calm
  60 min / risk-hint 30 min (counted only on real fetch,
  10,000/day; blend lightens at >=90%, skips at >=100%, main never
  stopped), AQI 15 min. WeatherNext 3 ensemble-mean shadow vote
  6-hour tier, logged only, never alerts.
- METAR/TAF (VGHS) + BMD WIS2 SYNOP 15 min; WeatherAPI/OpenWeather
  10 min day / 30 min night if keys set; Rainbow nowcast calm-dry
  20 min, cloud/rain hint 10 min, emergency force-fetch if cache
  >5 min (night 30/15; server cap 5,000/mo + app cap 4,500/mo =
  9,500 < 10,000 free); Xweather lightning 3 min thunder risk /
  5 min rain risk, daily cap 30 (emergency 60 only if monthly
  use <70%), server cap 900 polls/mo; Google Weather hourly if
  key set (server 45/day + app guard 45/day).
- Quota burn-rate guard: >=70% non-essential tiers slow x2 and
  pace-over-cap pauses non-emergency calls; >=90% essential only;
  last 20% (>=80%) essential emergency only. Ledger check-and-
  increment is atomic (D1 conditional update + retry, in-isolate
  mutex), so concurrent invocations cannot lose counts or
  overshoot a cap; the same CAS guards the risk/xweather/push-
  test day caps, handover epoch and delivery ledger.
- Calibration logging (hourly sample, thresholds unchanged):
  source ages, model agreement, forecast-vs-observation rain/fog
  hit-miss and temp error, alert counts; summary in authed
  /health `calibration`, ages/agreement/shadow in lastrun sources.
- Tier cache: last-success timestamp never advances on failure;
  stale data serves only within 2xTTL and is reported `degraded:*`
  in source status; beyond the guard it is not used for alerts.
- Night 02:00-04:00 Asia/Dhaka: non-urgent sources slow down
  (15->60 min, WeatherAPI/OpenWeather 10->30, Rainbow 20/10->30/15,
  Google 60->120), never stop.
- BMD CAP official warnings: RSS polled 15 min (ETag, backoff),
  persisted GUID queue — a warning is marked seen only after it
  validates and is enqueued; fetch failures retry with backoff,
  max 3 CAP documents per invocation, single-flight lock.

## Endpoints
Main worker:
- `GET /health` — public: `{ok, down, heartbeatAgeSec,
  lastRunAgeSec}` only. With `x-test-secret` or `x-app-secret`
  (device token): sources, BMD state, delivery summary, quota
  report, healthcheck configured flag.
- `POST /test`, `/wake-test`, `/simulate` — `x-test-secret` header.
- `POST /alert-down`, `/alert-ok` — watchdog control push
  (`x-test-secret`, data-only).
- `POST /ack` — app ack, `x-app-secret` = device token.
- `POST /pending-alerts`, `/pending-test`, `/pending-test-delayed`,
  `/delivery-stats` — device-token auth.
- `POST /sync` — app sends `{lat, lon, name, token, route,
  departure}`; header `x-app-secret` = current device token (on
  rotation: OLD token in header, NEW in body). No app secret in APK.

Watchdog:
- `GET /status` — public `{ok, down}`; detail behind
  `x-test-secret` or device token.
- `POST /ack`, `POST /simulate-down` (`x-test-secret`).

## Configuration (env/secrets only — nothing personal in repo)
Main worker secrets: `FCM_PROJECT_ID`, `FCM_CLIENT_EMAIL`,
`FCM_PRIVATE_KEY`, `DEVICE_TOKEN`, `TEST_SECRET`. Optional source
keys: `WEATHERAPI_KEY`, `OPENWEATHER_KEY`, `RAINBOW_KEY`,
`XWEATHER_CLIENT_ID`, `XWEATHER_CLIENT_SECRET`,
`GOOGLE_WEATHER_KEY`, `HEALTHCHECK_URL`. Optional vars: `LAT`,
`LON`, `PLACE_NAME` (fallback place until app /sync; code default
is generic Dhaka centre), `BMD_EXTRA_LAT`, `BMD_EXTRA_LON` (second
BMD relevance point).
Watchdog: same FCM secrets + `TEST_SECRET`, var `MAIN_URL`
(main worker URL). `wrangler.toml` files carry a
`REPLACE_WITH_D1_DATABASE_ID` placeholder — fill in locally before
deploy, do not commit the real id or account subdomain.

## Honest limits
- Force-stop / DND / offline phone blocks push on every road;
  pending store + repush + app-open flush are the safety net.
- Whole-Cloudflare outage: app detects it itself (server
  unreachable + non-Cloudflare internet proof) and takes BACKUP
  full control; Google Apps Script watchdog
  (`apps-script-watchdog/`, user-authorised in his Google
  account) sends server_down FCM + email; healthchecks email is
  the last layer (see `EMAIL-ALARM-SETUP.md`).
- FCM delivery on HarmonyOS/microG-style setups is best-effort;
  delivery ledger (`/delivery-stats`) shows what actually landed.
