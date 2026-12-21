# Instaweather server-push test — v3.34 published 21 Dec 2026

Decision (21 Dec 2026): server focus first, push direct to Instaweather app.
No Telegram/ntfy extra apps. Firebase project instaweather-62a8a created; v3.34 app update published with direct FCM registration (no extra library/app, no API key in source).

## What is ready
- `worker/src/index.js` — Cloudflare Worker: cron every 5 min, Open-Meteo check
  (Muktarpur/Munshiganj saved place), rain/thunder alert, FCM HTTP v1 send,
  `/test` endpoint (header `x-test-secret`), `/health`. Secrets only via env.
- `worker/wrangler.toml` — cron trigger, optional KV dedupe binding.
- `android/src/com/asif/abohawa/PushReceiver.java` — direct FCM registration
  via Google services on the phone (legacy C2DM intents, microG-compatible),
  high-importance `alerts` channel, token in private prefs, Safe copy row.

## Asif steps (accounts, free, no card — stop if card asked)
1. Firebase: console.firebase.google.com -> Create project "Instaweather"
   -> Add Android app, package `com.asif.abohawa` -> download `google-services.json`
   (this file is config, not secret; send file to Muse).
2. Firebase -> Project settings -> Service accounts -> Generate new private key.
   DO NOT send this file in chat. Values go into Cloudflare secrets by Asif himself:
   `FCM_PROJECT_ID`, `FCM_CLIENT_EMAIL`, `FCM_PRIVATE_KEY`.
3. Cloudflare: dash.cloudflare.com -> sign up (email only) -> Workers -> create
   Worker, paste `worker/src/index.js`, add cron trigger `*/5 * * * *`,
   set secrets above + `TEST_SECRET` (any long random text Asif invents).
4. Muse then builds test app update with FCM receiver + Safe row showing device
   token; Asif copies token into Cloudflare secret `DEVICE_TOKEN` himself.

## Test that decides
- POST `/test` with secret header: push arrives with sound while app open.
- Swipe-remove app, screen lock 30-60 min, `/test` again: must arrive with sound.
- Reboot, do not open app, `/test`: must arrive.
- Pass -> server becomes primary alert road; phone polling can slow down
  (battery saving), Always-on decision after.
- Fail -> server road dead on this phone; fall back to in-app Always-on hidden.

## App build notes (raw javac build, no Gradle)
- Need firebase-messaging + firebase-common + play-services-tasks AARs and
  androidx core; build.sh must extract classes.jar from AARs into d8 input.
- google-services.json values -> res/values/google_services.xml
  (google_app_id, google_api_key, project_id, gcm_defaultSenderId).
- Manifest: service `.PushService` exported=false, intent-filter
  `com.google.firebase.MESSAGING_EVENT`; meta-data default channel `alerts`.
- Keep package + signing key identical so update installs over v3.33.

## Honest limits
- microG/container delivery on HarmonyOS 7 is unproven for sideload apps;
  test above is the proof. Force-stop blocks push on every road.
- Server location fixed to saved place until app->server location sync exists.
- Lightning stays phone-side risk-gated for now (Xweather quota); server
  lightning only with cap + phone polling off, later decision.
