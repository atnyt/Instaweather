#!/bin/bash
# Automated self-check: run before every Instaweather publish.
# 1) version consistency  2) no hardcoded keys  3) pure-logic tests
set -e
cd "$(dirname "$0")/.."
export JAVA_HOME="$HOME/workspace/tools/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
AJAR="$HOME/workspace/tools/android-sdk/platforms/android-34/android.jar"

VC=$(grep -o 'versionCode": *[0-9]*' version.json | grep -o '[0-9]*')
VN=$(grep -o 'versionName": *"[^"]*"' version.json | cut -d'"' -f3)
grep -q "android:versionCode=\"$VC\" android:versionName=\"$VN\"" android/AndroidManifest.xml \
  || { echo "FAIL manifest version != version.json ($VC/$VN)"; exit 1; }
grep -q -- "--version-code $VC --version-name $VN" android/build.sh \
  || { echo "FAIL build.sh version != version.json"; exit 1; }
grep -q "SELF_CODE=$VC" android/src/com/asif/abohawa/UpdateManager.java \
  || { echo "FAIL SELF_CODE != version.json"; exit 1; }
grep -q "SELF_NAME=\"$VN\"" android/src/com/asif/abohawa/UpdateManager.java \
  || { echo "FAIL SELF_NAME != version.json"; exit 1; }
echo "PASS version consistent $VN code $VC"

# No hardcoded API keys: long hex/base64 literals assigned to key vars,
# or key= with a literal value in source.
if grep -rEn '(api_key=|key=)[A-Za-z0-9_-]{16,}' android/src/ ; then
  echo "FAIL possible hardcoded key in URL"; exit 1;
fi
if grep -rEn '"[0-9a-f]{32}"' android/src/ ; then
  echo "FAIL possible hardcoded hex key"; exit 1;
fi
echo "PASS no hardcoded keys"

grep -q 'NetJobService' android/AndroidManifest.xml \
  || { echo "FAIL NetJobService not in manifest"; exit 1; }
echo "PASS NetJobService declared"

# Radar v3.27 wiring: zoom pills, animation stop paths, tile cache TTLs.
for pat in 'radarZoom=7' 'stopRadarAnim();' 'TILE_TTL_OSM' 'TILE_TTL_RADAR' \
           'nearestRain' 'Math.min(13,past.length())'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL radar wiring missing: $pat"; exit 1; }
done
echo "PASS radar wiring present"

# Moon v3.28 wiring: compact view in Salat line, breathing start/stop
# paths, background full/new check, no blur/shadow-layer glow.
for pat in 'MoonView' 'moonView.startBreathing()' 'moonView.stopBreathing()' \
           'setAutoSizeTextTypeUniformWithConfiguration' 'dp(44),dp(44)'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL moon wiring missing in MainActivity: $pat"; exit 1; }
done
for pat in 'class MoonView' 'RadialGradient' 'MARIA' 'moonSunX' \
           'stopBreathing' 'onDetachedFromWindow'; do
  grep -q "$pat" android/src/com/asif/abohawa/PremiumViews.java \
    || { echo "FAIL moon wiring missing in PremiumViews: $pat"; exit 1; }
done
if grep -q 'new BlurMaskFilter\|\.setShadowLayer(' android/src/com/asif/abohawa/PremiumViews.java; then
  echo "FAIL moon glow must not use BlurMaskFilter/shadow layer"; exit 1;
fi
for pat in 'moonEventCheck' 'moonNotifyKind' 'moonFullKey' 'moonNewKey' \
           'moonIllumFraction' 'if(background) moonEventCheck'; do
  grep -q "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL moon wiring missing in WeatherEngine: $pat"; exit 1; }
done
echo "PASS moon wiring present"

# Xweather v3.29 wiring: Safe ID/secret rows + status check.
for pat in 'Xweather Client ID' 'Xweather Client Secret' \
           'xweatherClientId' 'xweatherClientSecret' 'xweatherStatus' \
           'data.api.xweather.com/lightning/closest' 'warn_no_data' \
           'xweatherStatusText()' 'showXweatherDialog'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL xweather wiring missing: $pat"; exit 1; }
done
echo "PASS xweather Safe wiring present"


# Lightning v3.30 wiring: risk-gated poll, cap, 15 km alert, dedupe.
for pat in 'lightningRiskLevel' 'lightningPollDue' 'LIGHTNING_MONTH_CAP=450' \
           'parseLightningClosest' 'lightningAlertText' 'radius=15km' \
           'new Alert("lightning",3' 'lightningLastPollAt' \
           '20\*60\*1000L'; do
  grep -q "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL lightning wiring missing: $pat"; exit 1; }
done
# The lightning poll must never retry (each poll costs 10 accesses).
if grep -A2 'radius=15km' android/src/com/asif/abohawa/WeatherEngine.java \
     | grep -q 'httpGetRetry'; then
  echo "FAIL lightning poll must not retry"; exit 1
fi
grep -q 'lightning by server' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL lightning cap status missing in Safe"; exit 1; }
echo "PASS lightning wiring present"


# Refresh speed v3.31 wiring: parallel side fetches joined to a
# deadline, foreground single attempt, in-flight dedupe, stale label.
for pat in 'blendThread.start()' 'rainbowThread.start()' 'tafThread.start()' \
           'routeThread.start()' 'metarThread.start()' 'extraThread.start()' \
           'joinUntil(blendThread,deadline)' 'joinUntil(rainbowThread,deadline)' \
           'httpGetRetryCounted(ctx,url,background?3:1,background?45000:15000,"openmeteo")' 'CHECK_LOCK' 'checkRunning' \
           'staleAgeLabel' 'FG_DEADLINE_MS=9000' 'BG_DEADLINE_MS=30000'; do
  grep -q "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL refresh wiring missing: $pat"; exit 1; }
done
# Sequential side fetches must not come back in checkInner.
if grep -q 'double\[\] blend=modelBlend(lat,lon);' android/src/com/asif/abohawa/WeatherEngine.java; then
  echo "FAIL sequential modelBlend back in checkInner"; exit 1
fi
for pat in 'NET_CAPABILITY_VALIDATED' 'hasValidatedInternet' \
           'setBackoffCriteria(30' 'setRequiredNetwork(req)'; do
  grep -q "$pat" android/src/com/asif/abohawa/NetJobService.java \
    || { echo "FAIL netjob wiring missing: $pat"; exit 1; }
done
for pat in 'NetJobService.schedule(this)' 'autoRefreshIfStale()' 'registerDefaultNetworkCallback'; do # v4.77 caption gone, auto-refresh kept
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL stale/arm wiring missing in MainActivity: $pat"; exit 1; }
done
grep -q 'NetJobService.schedule(app)' android/src/com/asif/abohawa/BootReceiver.java \
  || { echo "FAIL netjob arm missing in BootReceiver"; exit 1; }
echo "PASS refresh/netjob/stale wiring present"

# Google Demo Key v3.32 wiring: Safe row, Weather vote, Places
# autocomplete + details, daily guard, fallback order.
for pat in 'Google Demo Key' 'googleDemoKey' 'googleStatusText()' \
           'showGoogleKeyDialog' 'places.googleapis.com/v1/places:autocomplete' \
           'googleFetch' 'googleSelect' 'googlePlacesCalls'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL google wiring missing in MainActivity: $pat"; exit 1; }
done
for pat in 'GOOGLE_DAY_CAP=45' 'googleCallAllowed' 'googleSkyFetch' \
           'weather.googleapis.com/v1/currentConditions:lookup' \
           'googleWeatherCalls' 'httpGooglePlaces' 'googleAgreedSky' \
           'googlePhenomPure' 'googleRetryBlockedPure'; do
  grep -q "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL google wiring missing in WeatherEngine: $pat"; exit 1; }
done
echo "PASS google demo key wiring present"

# Audit fixes v3.33 wiring: channel/DND self-test + settings
# buttons, background test row, net-job always armed, TAF time/
# place, thunder proof, Safe pull bug, moon slight brightness.
for pat in 'channelProblem' 'channelState' 'getCurrentInterruptionFilter' \
           'ch.getSound()==null' 'tafDenseFogSoon' 'extractRawTaf' \
           'thunderVote' 'thunderConfirmed' 'distKm(lat,lon,VGHS_LAT,VGHS_LON)>60'; do
  grep -q "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL audit wiring missing in WeatherEngine: $pat"; exit 1; }
done
for pat in 'Background test' 'scheduleBackgroundTest' \
           'Notification settings' 'ACTION_APP_NOTIFICATION_SETTINGS' \
           'Exact alarm settings' 'ACTION_REQUEST_SCHEDULE_EXACT_ALARM' \
           'Battery settings' 'ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS' \
           'Do Not Disturb is on' 'Alert sound + popup on' \
           'boolean panelOpen=visiblePanel()!=null;' ; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL audit wiring missing in MainActivity: $pat"; exit 1; }
done
# Safe must be in the pull-refresh panelOpen guard (the bug was
# pull on Safe refreshing the main page behind it).
grep -q 'boolean panelOpen=visiblePanel()!=null;' android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL Safe missing from pull panelOpen guard"; exit 1; }
for pat in 'netJobLatencyMs' 'NetJobService.schedule(app)'; do
  grep -q "$pat" android/src/com/asif/abohawa/NetJobService.java \
    || { echo "FAIL netjob audit wiring missing: $pat"; exit 1; }
done
if grep -q 'hasValidatedInternet(ctx)) return' android/src/com/asif/abohawa/NetJobService.java; then
  echo "FAIL net job no-op while online is back"; exit 1
fi
grep -q '0.63+0.34' android/src/com/asif/abohawa/PremiumViews.java \
  || { echo "FAIL moon slight brightness missing"; exit 1; }
echo "PASS audit fixes v3.33 wiring present"


# Server push v3.34 wiring: direct FCM registration, Safe token
# copy, receiver + channel, no API key in source.
for pat in 'Server push token' 'pushStatusText()' 'showPushDialog' \
           'fcmToken' 'PushReceiver.register' 'Copy token'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL push wiring missing in MainActivity: $pat"; exit 1; }
done
for pat in 'com.google.android.c2dm.intent.REGISTER' \
           'com.google.android.c2dm.intent.REGISTRATION' \
           'com.google.android.c2dm.intent.RECEIVE' \
           'registration_id' 'fcmLastPushAt' 'SENDER_ID' '"scope", "GCM"' 'X-subscription' 'X-subtype' 'fcmTries'; do
  grep -q "$pat" android/src/com/asif/abohawa/PushReceiver.java \
    || { echo "FAIL push wiring missing in PushReceiver: $pat"; exit 1; }
done
for pat in 'PushReceiver' 'c2dm.permission.RECEIVE' 'c2dm.permission.SEND' \
           'default_notification_channel_id'; do
  grep -q "$pat" android/AndroidManifest.xml \
    || { echo "FAIL push wiring missing in manifest: $pat"; exit 1; }
done
if grep -rEn 'AIza[0-9A-Za-z_-]{20,}' android/src/ server-push/ ; then
  echo "FAIL Google API key in source"; exit 1
fi
echo "PASS server push wiring present"

# Server sync + dedupe v3.36 wiring: silent loc push, /sync on
# open/place/token, alertId dedupe, lightning off, google 45.
for pat in 'instaweather-push.pallobhasan62.workers.dev/sync' \
           'x-app-secret' 'syncAsync' 'serverAlertId' \
           'serverSuppresses' 'fcmLastLocAt' '"loc"' \
           'recordServerAlert' 'syncBody' 'liveLastKnown'; do
  grep -q "$pat" android/src/com/asif/abohawa/PushReceiver.java \
    || { echo "FAIL sync wiring missing in PushReceiver: $pat"; exit 1; }
done
for pat in 'PushReceiver.syncAsync(ctx,true,false)' \
           'serverAlert_' 'LIGHTNING_POLLING=true' \
           'if(!LIGHTNING_POLLING) return null' 'GOOGLE_DAY_CAP=45'; do
  grep -q "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL sync wiring missing in WeatherEngine: $pat"; exit 1; }
done
# Lightning poll call must stay behind the OFF flag.
grep -B2 'Alert lightning=lightningAlert' \
  android/src/com/asif/abohawa/WeatherEngine.java \
  | grep -q 'if(LIGHTNING_POLLING)' \
  || { echo "FAIL lightning poll not gated by LIGHTNING_POLLING"; exit 1; }
grep -q 'PushReceiver.syncAsync(this,false,false)' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL app-open sync missing in MainActivity"; exit 1; }
echo "PASS server sync/dedupe v3.36 wiring present"

# Safe Copy button v3.38 wiring: every key dialog copyable.
for pat in 'keyDialogView' 'setText("COPY")' 'newPlainText(label,saved)' \
           'keyDialogView(input,pref,label' \
           'keyDialogView(input,"googleDemoKey"' \
           'keyDialogView(input,"barikoiKey"' \
           'keyDialogView(input,"rainbowKey"'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL copy wiring missing: $pat"; exit 1; }
done
echo "PASS safe copy wiring present"

# Always-on v3.39 wiring: service, server watch, push start/stop.
for pat in 'AlwaysOnService' 'FOREGROUND_SERVICE' 'foregroundServiceType="specialUse"'; do
  grep -q "$pat" android/AndroidManifest.xml \
    || { echo "FAIL always-on wiring missing in manifest: $pat"; exit 1; }
done
for pat in 'server_down' 'server_ok' 'ServerWatch.confirmServerDown(ctx' 'ServerWatch.maybeProbe(app' 'staleControl' 'serverControlAt'; do
  grep -q "$pat" android/src/com/asif/abohawa/PushReceiver.java \
    || { echo "FAIL always-on wiring missing in PushReceiver: $pat"; exit 1; }
done
grep -q 'ServerWatch.checkAsync(this)' android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL app-open server check missing"; exit 1; }
for pat in 'heartbeat' 'alert-ok' 'healthcheckConfigured'; do
  grep -q "$pat" server-push/worker/src/index.js \
    || { echo "FAIL heartbeat wiring missing in worker: $pat"; exit 1; }
done
grep -q 'HB_STALE_MS = 90' server-push/watchdog/src/index.js \
  || { echo "FAIL watchdog 90s heartbeat missing"; exit 1; }
for pat in 'alwayson_panel' 'IMPORTANCE_LOW' 'VISIBILITY_PUBLIC' 'setOngoing(true)' 'FOREGROUND_SERVICE_IMMEDIATE' 'deleteNotificationChannel("alwayson")'; do
  grep -q "$pat" android/src/com/asif/abohawa/AlwaysOnService.java \
    || { echo "FAIL always-on panel wiring missing: $pat"; exit 1; }
done
grep -q 'Always-on: ON' android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL always-on in-app status missing"; exit 1; }
echo "PASS always-on/heartbeat v3.39 wiring present"

# v3.40 emergency auto-on + DO heartbeat 20s/watchdog 10s/90s.
grep -q "canonicalId" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL emergency listener auto-on missing v3.72"; exit 1; }
grep -q 'alwaysOnEmergencyUntil' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL emergency window missing"; exit 1; }
grep -q 'loopMs' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL low-battery loop missing"; exit 1; }
grep -q 'Date.now() + 20000' server-push/worker/src/index.js || { echo "FAIL heartbeat 20s missing"; exit 1; }
grep -q 'Date.now() + 10000' server-push/watchdog/src/index.js || { echo "FAIL watchdog 10s missing"; exit 1; }
echo "PASS v3.40 emergency/DO heartbeat wiring present"
# v3.42 Settings layout: outside only Self-test/Safe/Update;
# Self-test opens its own separate page like Safe (never inline),
# all tests + phone-setting routes inside that page.
for pat in 'testScroll' 'buildTestPage()' 'openTest()' 'showPanel(testScroll)' \
           'selfTestScroll' 'buildSelfTestPage()' 'openSelfTest()' \
           'showPanel(selfTestScroll)' 'cardBox.addView(menuRow("Test"' \
           'testsBox.addView(menuRow("Self-test"' \
           'testsBox.addView(menuRow("Background test (remove)"' \
           'phoneBox.addView(menuRow("Notification settings"' \
           'phoneBox.addView(menuRow("Exact alarm settings"' \
           'phoneBox.addView(menuRow("Battery settings"'; do
  grep -q "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL settings layout missing: $pat"; exit 1; }
done
if grep -q 'selfTestBox\|selfTestOpen' android/src/com/asif/abohawa/MainActivity.java; then
  echo "FAIL inline Self-test expansion is back"; exit 1
fi
if grep -q 'cardBox.addView(menuRow("Background test (remove)"\|cardBox.addView(menuRow("Notification settings"\|cardBox.addView(menuRow("Exact alarm settings"\|cardBox.addView(menuRow("Battery settings"' android/src/com/asif/abohawa/MainActivity.java; then
  echo "FAIL test rows back outside Self-test"; exit 1
fi
grep -q 'boolean panelOpen=visiblePanel()!=null;' android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL Self-test missing from pull panelOpen guard"; exit 1; }
# v3.41 audit fixes wiring.
grep -q 'HEALTHCHECK_PING_URL' server-push/worker/src/index.js || { echo "FAIL healthcheck alias missing"; exit 1; }
grep -q 'pendingDown' server-push/watchdog/src/index.js || { echo "FAIL watchdog retry missing"; exit 1; }
grep -q 'simulated: true' server-push/watchdog/src/index.js || { echo "FAIL watchdog simulate isolation missing"; exit 1; }
grep -q 'alert/" + locKey' server-push/worker/src/index.js || { echo "FAIL dedupe per-place missing"; exit 1; }
# v3.41 server-off Always-on total: revival + no zombie + no 48h
# stop while down + false-alarm fast off + stale control guard.
grep -q 'Revival: if Always-on' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL alarm revival missing"; exit 1; }
grep -q 'Always-on revival point' android/src/com/asif/abohawa/NetJobService.java || { echo "FAIL netjob revival missing"; exit 1; }
grep -q 'thread.isAlive()' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL zombie restart missing"; exit 1; }
grep -q 'catch (Throwable ignored)' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL throwable loop missing"; exit 1; }
grep -q 'ts: String(control.ts)' server-push/worker/src/index.js || { echo "FAIL control ts missing"; exit 1; }
grep -q 'controlId' server-push/watchdog/src/index.js || { echo "FAIL watchdog ts missing"; exit 1; }
grep -q 'setAlarmClock' android/src/com/asif/abohawa/Scheduler.java || { echo "FAIL background test alarm-clock missing"; exit 1; }
echo "PASS v3.43 test-page + background-test alarm-clock wiring present"
# v3.44 Always-on no-panel strength wiring.
for pat in 'FOREGROUND_SERVICE_SPECIAL_USE' 'stopWithTask="false"' 'PROPERTY_SPECIAL_USE_FGS_SUBTYPE'; do
  grep -q "$pat" android/AndroidManifest.xml || { echo "FAIL v3.44 manifest missing: $pat"; exit 1; }
done
for pat in 'onTaskRemoved' 'alwaysOnHeartbeatAt' 'scheduleRevival' 'FOREGROUND_SERVICE_TYPE_SPECIAL_USE'; do
  grep -rq "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.44 app missing: $pat"; exit 1; }
done
for pat in 'controlId' '/ack' 'x-app-secret'; do
  grep -q "$pat" android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.44 ack missing: $pat"; exit 1; }
  grep -q "$pat" server-push/worker/src/index.js || { echo "FAIL v3.44 worker missing: $pat"; exit 1; }
  grep -q "$pat" server-push/watchdog/src/index.js || { echo "FAIL v3.44 watchdog missing: $pat"; exit 1; }
done
echo "PASS v3.44 always-on no-panel wiring present"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/gen/com/asif/abohawa"
cat > "$TMP/gen/com/asif/abohawa/R.java" <<'JAVA'
package com.asif.abohawa;
public final class R{ public static final class drawable{ public static final int ic_launcher=1; public static final int calendar_base=3; public static final int ic_notif_emerg_thunder=10; public static final int ic_notif_lightning=11; public static final int ic_notif_thunderstorm=12; public static final int ic_notif_heavy_rain=13; public static final int ic_notif_dense_fog=14; public static final int ic_notif_strong_wind=15; public static final int ic_notif_extreme_heat=16; public static final int ic_notif_bad_air=17; public static final int ic_notif_rain_stopped=18; public static final int ic_notif_rain_coming=19; public static final int ic_notif_temp_falling=20; public static final int ic_notif_full_moon=21; public static final int ic_notif_reminder=22; public static final int ic_notif_update=23; public static final int ic_notif_new_moon=24; } public static final class raw{ public static final int alert_tone=2; } }
JAVA
find android/src -name '*.java' > "$TMP/sources.txt"
echo "$TMP/gen/com/asif/abohawa/R.java" >> "$TMP/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$AJAR" \
  -d "$TMP/classes" @"$TMP/sources.txt"
javac -encoding UTF-8 -cp "$AJAR:$TMP/classes" -d "$TMP/classes" tests/SelfCheck.java
java -cp "$AJAR:$TMP/classes" SelfCheck

# Background test v3.46 wiring: real Always-on emergency path,
# heartbeat log, pre-scheduled revival, verdict from log.
for pat in 'DURATION_MS = 3 * 60 * 1000L' 'bgTestLog' 'PASS-continuous' \
           'PASS-revived' 'INCONCLUSIVE' 'survivalPhase' \
           'scheduleBackgroundTestAlarms' 'AlwaysOnService.startTest'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ \
    || { echo "FAIL bg test v3.46 wiring missing: $pat"; exit 1; }
done
for pat in 'bgtest_watchdog' 'bgtest_final' 'BgTest.watchdog' 'BgTest.finish'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlarmReceiver.java \
    || { echo "FAIL bg test v3.46 wiring missing in AlarmReceiver: $pat"; exit 1; }
done
for pat in 'startBgTestObservers' 'ACTION_SCREEN_OFF' 'BgTest.beat' \
           'BgTest.recordTaskRemoved' 'startTest'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlwaysOnService.java \
    || { echo "FAIL bg test v3.46 wiring missing in AlwaysOnService: $pat"; exit 1; }
done
for pat in 'Background test started. Remove the app from recents, keep the screen on' \
           'bgTestVerdict' 'BgTest.recordDestroyed'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL bg test v3.46 wiring missing in MainActivity: $pat"; exit 1; }
done
for pat in recoverIfExpired 'Host background settings'; do grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.47 wiring missing: $pat"; exit 1; }; done
echo "PASS background test v3.47 recovery/host wiring present"
# v3.48 decisive alarm test + host page overlap fix wiring.
for pat in 'DELAY_MS = 2 * 60 * 1000L' 'alarmTestVerdict' 'PASS-late' \
           'recordChainAlarm' 'recoverIfExpired' 'Alarm test: '; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlarmTest.java \
    || { echo "FAIL alarm test wiring missing: $pat"; exit 1; }
done
grep -qF 'scheduleAlarmTest' android/src/com/asif/abohawa/Scheduler.java \
  || { echo "FAIL scheduleAlarmTest missing"; exit 1; }
grep -qF 'AlarmTest.fired(app,alarmSession)' android/src/com/asif/abohawa/AlarmReceiver.java \
  || { echo "FAIL alarm test receiver wiring missing"; exit 1; }
for pat in 'menuRow("Alarm test"' 'AlarmTest.start(MainActivity.this)' \
           'buildHostPage()' 'openHost()' 'showPanel(hostScroll)' \
           'alarmTestResultText'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL alarm/host wiring missing in MainActivity: $pat"; exit 1; }
done
# Overlap bug must not return: host guidance is a page, never
# a long popup; old App launch claim must not return.
if grep -q 'Manage automatically OFF' android/src/com/asif/abohawa/MainActivity.java; then
  echo "FAIL old App launch popup guidance is back"; exit 1
fi
echo "PASS alarm test + host page v3.48 wiring present"
for pat in 'MODE_REMOVE' 'MODE_SCREEN' 'Screen off test' 'Another test is running'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.49 wiring missing: $pat"; exit 1; }
done
echo "PASS separate remove/screen tests v3.49 wiring present"
for pat in 'Panel Always-on test' 'buildChannelPage()' 'openChannelTest()' \
           'ACTION_CHANNEL_NOTIFICATION_SETTINGS' 'EXTRA_CHANNEL_ID' \
           'refreshChannelStatus()' 'Send test alert' \
           'Start Always-on (6 min test)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL v3.50 channel wiring missing: $pat"; exit 1; }
done
echo "PASS channel hide test v3.50 wiring present"

for pat in 'alwayson_panel' 'IMPORTANCE_LOW' 'setOngoing(true)' 'VISIBILITY_PUBLIC' 'FOREGROUND_SERVICE_IMMEDIATE'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL panel always-on wiring missing: $pat"; exit 1; }
done
echo "PASS panel always-on v3.51 wiring present"
for pat in 'HEARTBEAT_MS = 20 * 1000L' 'holdWakeLock' 'releaseWakeLock' 'alwayson-continuous' 'alwaysOnHeartbeatCount' 'startHeartbeatThread'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL wake lock wiring missing: $pat"; exit 1; }
done
for pat in 'Start Always-on (6 min test)' 'Wake lock: ' 'Heartbeats: '; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL 5min test wiring missing: $pat"; exit 1; }
done
echo "PASS wake lock + 20s heartbeat + 5min test v3.52 wiring present"
for pat in 'ALERT_DELAY_MS = 3 * 60 * 1000L' 'setExpedited(true)' 'apiTestMaxGapMs' 'apiTestBatteryStart' 'Scheduled test alert'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ApiTest.java || { echo "FAIL api test wiring missing: $pat"; exit 1; }
done
grep -qF 'ApiJobService' android/AndroidManifest.xml || { echo "FAIL ApiJobService not in manifest"; exit 1; }
grep -qF 'ApiTest.onBeat(ctx)' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL ApiTest.onBeat wiring missing"; exit 1; }
grep -qF 'stale record only - not live proof' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL stale wake lock wording missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS android api-stack test v3.53 wiring present, no WifiLock"
for pat in 'PendingAlerts.ensureRegistered' 'PendingAlerts.flushAsync' 'Pending alert test' 'buildPendingPage()'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.54 wiring missing: $pat"; exit 1; }
done
for pat in 'pending_alerts' '/pending' 'pendingExpiryMs' 'pendingStore'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.54 server wiring missing: $pat"; exit 1; }
done
echo "PASS pending + screen-on v3.54 wiring present"
for pat in 'riskmode' 'fastRisk' 'skipped-fast' 'riskday'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.55 risk wiring missing: $pat"; exit 1; }
done
for pat in 'Creating... wait' 'now remove + lock' 'pendingFlushHistory' 'recordFlush'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.55 pending wiring missing: $pat"; exit 1; }
done
echo "PASS super-fast risk mode + pending confirmation v3.55 wiring present"
for pat in 'shouldScreenFlush' 'abohawa:screenon' 'pending flushed'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.56 screen-on wiring missing: $pat"; exit 1; }
done
grep -qF 'PendingAlerts.flush(fapp,"alarm wake")' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v3.56 alarm wake flush missing"; exit 1; }
grep -qF 'PendingAlerts.flush(app,"boot wake")' android/src/com/asif/abohawa/BootReceiver.java || { echo "FAIL v3.56 boot wake flush missing"; exit 1; }
grep -qF 'PendingAlerts.flush(app,"net wake")' android/src/com/asif/abohawa/NetJobService.java || { echo "FAIL v3.56 net wake flush missing"; exit 1; }
grep -qF 'PendingAlerts.flushAsync(ctx, "push wake")' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.56 push wake flush missing"; exit 1; }
grep -qF 'always-on wake' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL v3.56 always-on wake flush missing"; exit 1; }
grep -qF 'serverDownFreshPure' android/src/com/asif/abohawa/ServerWatch.java || { echo "FAIL v3.56 serverDown flag fix missing"; exit 1; }
grep -qF 'Notifications during sleep ON' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.56 host guidance missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS screen-on pending + every-wake flush + revival v3.56 wiring present, no WifiLock"

# Listener probe v3.57 wiring: privacy-safe listener, grant
# settings, heartbeat, screen-on pending flush.
for pat in 'ListenerProbeService' 'BIND_NOTIFICATION_LISTENER_SERVICE' 'android.service.notification.NotificationListenerService'; do
  grep -qF "$pat" android/AndroidManifest.xml || { echo "FAIL v3.57 manifest missing: $pat"; exit 1; }
done
for pat in 'extends NotificationListenerService' 'listenerHeartbeatAt' 'PendingAlerts.ensureRegistered(app)' 'enabled_notification_listeners' 'getPackageName().equals(sbn.getPackageName())'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.57 listener missing: $pat"; exit 1; }
done
# Privacy: listener must never read ANOTHER app's
# notification content. The one legitimate read is our
# own tray-emergency copy inside repostTrayEmergency,
# behind an own-package gate (caller also gates first).
if awk '/private void repostTrayEmergency/{inrepost=1}
        /static String statusText/{inrepost=0}
        /getNotification\(\)|\.extras|EXTRA_TITLE|EXTRA_TEXT/{if(!inrepost) bad=1}
        END{exit bad?0:1}' android/src/com/asif/abohawa/ListenerProbeService.java; then
  echo "FAIL listener reads notification content outside own repost"; exit 1
fi
grep -qF 'Own package ONLY: this is the single place' android/src/com/asif/abohawa/ListenerProbeService.java \
  || { echo "FAIL listener repost own-package gate missing"; exit 1; }
for pat in 'Listener probe test' 'buildListenerPage()' 'openListenerTest()' 'ACTION_NOTIFICATION_LISTENER_SETTINGS' 'Grant listener access'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.57 page missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS listener probe v3.57 wiring present, privacy-safe, no WifiLock"
# Delayed pending test v3.58 wiring.
for pat in 'pending-test-delayed' 'materializeDelayedPending' 'pending-delayed' 'delaySec: 120'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.58 worker missing: $pat"; exit 1; }
done
for pat in 'PENDING_DELAYED_URL' 'createDelayedTestPendingAsync' 'pendingDelayedResult' 'Scheduled '; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.58 pending missing: $pat"; exit 1; }
done
grep -qF 'Create delayed pending test (2 min)' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.58 button missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS delayed pending test v3.58 wiring present, no WifiLock"
# Local instant screen-on v3.59 wiring.
for pat in 'screen-on instant' 'flushServer(app, "screen-on", false)' 'screenInstantDelayMs' 'STALE_MS = 60'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.59 missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS local instant screen-on v3.59 wiring present, no WifiLock"
# Smooth v3.60 wiring: listener off-screen check, emergency
# channel DND bypass, central duplicate gate, parallel screen-on.
for pat in 'shouldOffscreenCheck' 'OFFSCREEN_CHECK_MS = 3' 'listenerCheckAt' 'abohawa:listenercheck' 'flushLocal(app' 'PendingAlerts.prefetch(app)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.60 listener missing: $pat"; exit 1; }
done
for pat in 'EMERGENCY_CHANNEL="emergency_alerts"' 'setBypassDnd(true)' 'USAGE_ALARM' 'duplicateSuppressed' 'DUPLICATE_WINDOW_MS=30' 'notifyAlertSev' 'lastNotifyHash'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v3.60 engine missing: $pat"; exit 1; }
done
for pat in 'serverThread.start()' 'maybeAutoUpdateLocation(app)' 'flushServer(app, "screen-on", false)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.60 pending missing: $pat"; exit 1; }
done
grep -qF 'PendingAlerts.enqueueServerResultMeta(ctx, alertId, serverType,' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.63 push pre-delivery missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS smooth v3.60 wiring present, no WifiLock"
# Always-on auto-off v3.61 wiring: hard deadline, no revival
# beyond window, heartbeat/loop/onStart gates, truthful status.
for pat in 'alwaysOnUntil' 'windowOpen' 'ensureDeadline' 'WINDOW_MS = 60' 'automatic revival panel na' 'auto-off at deadline even if the loop' 'started past the deadline' 'sleep never crosses the hard'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL v3.61 always-on missing: $pat"; exit 1; }
done
for pat in 'Always-on reason: ' 'auto-off at ' 'window ended - auto-off in progress'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.61 status missing: $pat"; exit 1; }
done
if grep -q 'until > started' android/src/com/asif/abohawa/AlwaysOnService.java; then echo "FAIL old until>started break is back"; exit 1; fi
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS always-on auto-off v3.61 wiring present, no WifiLock"
# ServerDown false fix v3.62 wiring: tri-state, TTL, migration
# cap, separate deadlines, live reason, diagnostics.
for pat in 'healthStatePure' 'SERVER_DOWN_TTL_MS = 20' 'CONFIRM_GAP_MS = 45' 'serverDownFreshPure' 'isServerDown' 'confirmServerDown' 'serverHealthResult' 'no validated internet'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ServerWatch.java || { echo "FAIL v3.62 serverwatch missing: $pat"; exit 1; }
done
for pat in 'alwaysOnServerUntil' 'startServerConfirmed' 'liveReason' 'migrationServerUntilPure' 'syncUntil' 'panel Always-on automatic bad'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL v3.62 always-on missing: $pat"; exit 1; }
done
for pat in 'Server health: ' 'Server down: ' 'liveReason(this)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.62 diagnostics missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS serverDown false fix v3.62 wiring present, no WifiLock"
for pat in 'startManual' 'stopManual' '"manual"'; do
  grep -qF "$pat" android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL manual always-on missing: $pat"; exit 1; }
done
for pat in 'refreshAlwaysOnBtn' 'Always-on: OFF - tap to turn ON (60 min)' 'tap to turn OFF'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL manual button missing: $pat"; exit 1; }
done
echo "PASS manual Always-on button v3.62 wiring present"
# Tatkhonik instant v3.63 wiring: pre-delivery queue, prefetch
# 2min/low-battery 5min/backoff, hold sev1/2 screen-on, sev3
# immediate, commit-before-show lock, ack after show, screen-on
# reconciliation no retry, back one step at a time.
for pat in 'SHOW_LOCK' 'holdEligible' 'MAX_HOLD_MS = 15' 'enqueueServer' 'confirmed delivery' 'ackAlertAsync(app, alertId)' 'flushServer(app, "screen-on", false)' 'static boolean prefetch'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.63 pending missing: $pat"; exit 1; }
done
for pat in 'prefetchIntervalMs' 'shouldPrefetch' 'maybePrefetch' 'prefetchFailStreak' 'lowBattery'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.63 listener missing: $pat"; exit 1; }
done
for pat in 'panelStack' 'backOneStep' 'visiblePanel' 'One step back'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.63 back missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS tatkhonik instant + back one step v3.63 wiring present, no WifiLock"
# 6s delay fix v3.64 wiring: prefetch 60s, staggered screen-on
# fetch, alarm flush first, diagnostics, delayed silent wake,
# off-screen check 3min proof status.
for pat in 'fetchPendingStaggered' 'shouldStagger' 'diagFetchStartAt' 'diagNotifyAt' 'Diagnostics: screenOn' 'prefetchAsync'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.64 pending missing: $pat"; exit 1; }
done
for pat in 'offscreenIntervalMs' 'listenerCheckDurationMs' 'Next off-screen' 'Prefetch/poll (screen-on 60s'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.64 listener missing: $pat"; exit 1; }
done
grep -qF 'alarm flush sobar age' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v3.64 alarm flush first missing"; exit 1; }
grep -qF 'pending_wake' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.64 silent wake app missing"; exit 1; }
grep -qF 'pending_wake' server-push/worker/src/index.js || { echo "FAIL v3.64 silent wake worker missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS 6s delay fix + screen-off proof v3.64 wiring present, no WifiLock"
# v3.65 direct sound wiring: silent HIGH channels, MediaPlayer
# usages, fallback, test buttons, diagnostics, no WifiLock.
for pat in 'weather_alerts_direct_v1' 'emergency_direct_v1' 'ensureDirectChannels' 'DirectSound.play'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v3.65 engine missing: $pat"; exit 1; }
done
for pat in 'USAGE_ALARM' 'USAGE_NOTIFICATION' 'alert_tone' 'shouldInterrupt' 'directPlayAt'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.65 direct missing: $pat"; exit 1; }
done
for pat in 'Sound test' 'btn("Play")' 'btn("Pause")' 'btn("Stop")'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.65 test button missing: $pat"; exit 1; }
done
grep -qF 'DirectSound.statusLine' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.65 diagnostics missing"; exit 1; }
test -f android/res/raw/alert_tone.b64 || { echo "FAIL v3.65 tone missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS direct sound v3.65 wiring present, no WifiLock"
# v3.66 natural Drip tone: new cache name so old abnormal
# cached tone cannot survive update, tone resource present.
grep -qF 'alert_tone_drip_v366.wav' android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.66 drip cache name missing"; exit 1; }
grep -qF 'natural Drip-like tone' android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.66 drip comment missing"; exit 1; }
test -s android/res/raw/alert_tone.b64 || { echo "FAIL v3.66 drip tone missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS natural Drip tone v3.66 wiring present, no WifiLock"
# v3.67 exact system Drip via RingtoneManager + stop/reset button.
for pat in 'systemToneUri' 'RingtoneManager.TYPE_NOTIFICATION' 'getActualDefaultRingtoneUri' 'stopAndReset' 'directSource'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.67 missing: $pat"; exit 1; }
done
grep -qF 'btn("Stop")' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.67 stop button missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS exact system Drip + stop/reset v3.67 wiring present, no WifiLock"
# v3.68 honest Drip exposure + Sound page buttons + picker.
for pat in 'exposureLine' 'NOT exposed' 'chosenSoundUri' 'setChosenUri' 'playerState' 'public static synchronized boolean pause' 'public static synchronized boolean resume' 'system-default'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.68 missing: $pat"; exit 1; }
done
for pat in 'buildSoundPage' 'Choose system sound' 'Choose sound file' 'ACTION_RINGTONE_PICKER' 'ACTION_OPEN_DOCUMENT' 'takePersistableUriPermission' 'onActivityResult'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.68 page missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS honest Drip + Play/Pause/Stop + picker v3.68 wiring present, no WifiLock"
# v3.69 unreachable + sound candidate chain.
for pat in '5000, 8000' '9000L' 'Last fetch error' 'flushServerHoldOk'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.69 pending missing: $pat"; exit 1; }
done
for pat in 'candidate chain' 'directCandidateError' 'openFileDescriptor' 'candNames'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.69 sound missing: $pat"; exit 1; }
done
grep -qF '4 * 60 * 1000L' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.69 backoff cap missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.69 unreachable + sound chain wiring present, no WifiLock"
for pat in 'volumeFraction' 'mp.setVolume(1.0f,1.0f)' 'getStreamMaxVolume' 'directVolumePct'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.69 volume missing: $pat"; exit 1; }
done
echo "PASS v3.69 volume follows system stream"
for pat in 'toggleRow' 'sysScreenOn' 'sysScreenOff' 'sysPrefetch'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.69 toggle missing: $pat"; exit 1; }
done
echo "PASS v3.69 screen system toggles"
for pat in 'playingSource' 'openPfd' 'Re-read system volume' 'Prepared but start failed'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.70 missing: $pat"; exit 1; }
done
echo "PASS v3.70 sound review fixes"
for pat in 'sysScreenOffSound' 'Screen-off sound' 'prefetchHold' 'releaseHeldAsync'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.71 toggle missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.71 screen-off sound toggle, no WifiLock"
for pat in 'EmergencyCoordinator' 'emergWakeLock' 'setWakeMode' 'ACTION_STOP' 'minVolumeTarget' 'dndStatusLine' 'maybeRebind' 'requestRebind' 'manualOrTestOpen' 'maybeEmergencyHealth' 'emergMinVolume' 'heartbeatStalePure'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v3.72 emergency missing: $pat"; exit 1; }
done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.72 emergency listener stack, no WifiLock"
for pat in 'sectionHeader' 'ALERT SYSTEMS' 'EMERGENCY' 'PHONE SETTINGS' 'WEATHER API KEYS' 'PLACE & GOOGLE'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.73 settings serial missing: $pat"; exit 1; }
done
echo "PASS v3.73 premium serial settings groups"
# v3.74: manual Always-on in ALERT SYSTEMS, no BACKGROUND section
if grep -qF 'sectionHeader("BACKGROUND")' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v3.74 BACKGROUND section still present"; exit 1; fi
grep -qF 'manual Always-on system ALERT SYSTEMS' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.74 always-on move missing"; exit 1; }
grep -qF 'manualOrTestOpen' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL v3.74 automatic panel gate missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.74 always-on in ALERT SYSTEMS, no BACKGROUND, no WifiLock"
# v3.75 final
[ "$(grep -c 'menuRow("Sound test"' android/src/com/asif/abohawa/MainActivity.java)" = "1" ] || { echo "FAIL v3.75 duplicate Sound test"; exit 1; }
if grep -qF 'Play (alarm)' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v3.75 play alarm extra"; exit 1; fi
for pat in 'chosen-copy' 'mp.setVolume(1.0f,1.0f)' 'vibrationRepeatIndex'; do grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.75 sound $pat"; exit 1; }; done
grep -qF 'getBoolean("emergMinVolume", false)' android/src/com/asif/abohawa/EmergencyCoordinator.java || { echo "FAIL v3.75 minvol default"; exit 1; }
grep -qF 'canonicalId' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v3.75 canonical"; exit 1; }
for pat in 'collapse_key' 'repushCount' 'source-down'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.75 server $pat"; exit 1; }; done
node --check server-push/worker/src/index.js || { echo "FAIL v3.75 worker syntax"; exit 1; }
echo "PASS v3.75 final sound/volume/canonical/server"
# v3.76 emergency sound + 3D volume bar
for pat in 'VolumeBarView' 'App volume' 'Choose emergency sound file' 'Clear emergency sound' 'Play emergency'; do grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.76 ui $pat"; exit 1; }; done
for pat in 'emergency-copy' 'setEmergencyUri' 'setAppVolumePct' 'appVolumePct'; do grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.76 direct $pat"; exit 1; }; done
grep -qF 'class VolumeBarView' android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v3.76 bar view"; exit 1; }
echo "PASS v3.76 emergency sound + volume bar"
# v3.77 Emergency test ON/OFF + delayed + graph emergency
for pat in 'Emergency test: OFF - tap to turn ON' 'Emergency test delayed (30 sec)' 'refreshEmergTest' 'EmergencyTest.graphEmergency' '"EMERGENCY"'; do grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.77 ui $pat"; exit 1; }; done
for pat in 'ACTION_FIRE' 'setAlarmClock' 'notifyAlertSev' 'emerg-test-' 'statusLine' 'clearIfTest'; do grep -rqF "$pat" android/src/com/asif/abohawa/EmergencyTest.java android/src/com/asif/abohawa/EmergencyCoordinator.java || { echo "FAIL v3.77 test $pat"; exit 1; }; done
grep -qF 'EmergencyTest.ACTION_FIRE' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v3.77 receiver"; exit 1; }
grep -qF 'emergency ring red glow' android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v3.77 glow"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.77 emergency test on-off delayed graph"
# v3.78 listener delayed + label instant
for pat in 'listenerTick' 'fireDue' 'emergTestFiredSource' 'due + 15000L' 'due + 45000L'; do grep -qF "$pat" android/src/com/asif/abohawa/EmergencyTest.java || { echo "FAIL v3.78 delayed $pat"; exit 1; }; done
grep -qF 'EmergencyTest.listenerTick' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.78 listener tick wiring"; exit 1; }
grep -qF 'abohawa:emergtest' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v3.78 receiver wake lock"; exit 1; }
for pat in 'emergPillTv' 'EMERGENCY pill instant update'; do grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.78 label $pat"; exit 1; }; done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.78 listener delayed staggered label instant"
grep -qF 'pendingBusy' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.78 pending busy guard"; exit 1; }
grep -qF 'freeze fix: status compute background' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.78 pending async status"; exit 1; }
echo "PASS v3.78 pending page freeze guard"
# v3.79 wake lock delayed
for pat in 'abohawa:emergdelay' 'nextTickDelayMs' 'wakeHoldMs' 'acquireDelayWakeLock' 'releaseDelayWakeLock' 'startDelayTicker' 'ensureDelayWindow' 'nextHeartbeatDelayMs' 'wake lock held'; do grep -qF "$pat" android/src/com/asif/abohawa/EmergencyTest.java || { echo "FAIL v3.79 delayed $pat"; exit 1; }; done
grep -qF 'EmergencyTest.nextHeartbeatDelayMs' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.79 heartbeat tick"; exit 1; }
grep -qF 'EmergencyTest.ensureDelayWindow' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.79 screen-on due"; exit 1; }
grep -qF 'EmergencyTest.ensureDelayWindow' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.79 reconnect rearm"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.79 wake lock delayed tick exact due"
# v3.80 emergency + sound details status
for pat in 'delaySec' 'emergTestLastDueAt' 'emergTestScheduledAt' 'Listener heartbeat:' 'DirectSound.detailsLine' 'phone default system'; do grep -qF "$pat" android/src/com/asif/abohawa/EmergencyTest.java || { echo "FAIL v3.80 emergency details $pat"; exit 1; }; done
for pat in 'ringerModeName' 'detailsLine' 'directRingerMode' 'Sound last play:' 'Sound source:' 'Sound volume:' 'Phone mode at play:'; do grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.80 sound details $pat"; exit 1; }; done
grep -qF 'details status background' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.80 async details"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.80 emergency sound details status"
# v3.81 delayed emergency 30 second
grep -qF 'static final long DELAY_MS = 30 * 1000L;' android/src/com/asif/abohawa/EmergencyTest.java || { echo "FAIL v3.81 delay 30s"; exit 1; }
for pat in 'Emergency test delayed (30 sec)' '30 second-e asbe'; do grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.81 label $pat"; exit 1; }; done
if grep -qF 'Emergency test delayed (2 min)' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v3.81 old label"; exit 1; fi
for pat in 'acquireDelayWakeLock' 'startDelayTicker' 'wake lock held' 'Listener heartbeat:' 'DirectSound.detailsLine'; do grep -qF "$pat" android/src/com/asif/abohawa/EmergencyTest.java || { echo "FAIL v3.81 status $pat"; exit 1; }; done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.81 delayed emergency 30 second"
# v3.82 audit bug fix wiring
for pat in 'playAsync' 'stopIfOwner' 'pauseIfOwner'; do grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.82 direct $pat"; exit 1; }; done
for pat in 'notifyHashSeen' 'claimNotifyHash' 'emergency_id' 'notifyAlertSevInner'; do grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v3.82 weather $pat"; exit 1; }; done
for pat in 'onNewIntent' 'handleEmergencyTap' 'manual-sound'; do grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.82 main $pat"; exit 1; }; done
grep -qF 'AUTO_OFF_MS' android/src/com/asif/abohawa/EmergencyTest.java || { echo "FAIL v3.82 auto-off"; exit 1; }
for pat in 'clampSev' 'normalizeTsMs' 'encId'; do grep -qF "$pat" android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.82 push $pat"; exit 1; }; done
for pat in 'heartbeatGen' 'stopHeartbeat'; do grep -qF "$pat" android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.82 listener $pat"; exit 1; }; done
for pat in 'claimRunCheck' 'runcheck-lock' 'cacheGetRO' 'GET only'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.82 worker $pat"; exit 1; }; done
if grep -qF 'pendingCount: (await pendingRows()' server-push/worker/src/index.js; then echo "FAIL v3.82 health pendingRows"; exit 1; fi
grep -qF '.test-secret' .gitignore || { echo "FAIL v3.82 gitignore secret"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.82 audit bug fix"
# v3.83 sorboccho develop
for pat in 'dualPlaceAlert' 'dhanmondiScheduleHint' 'staleWeight' 'apiLedgerAllow' 'LIGHTNING_POLLING=true' 'LIGHTNING_MONTH_CAP=450' 'LIGHTNING_DAY_CAP=48'; do grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v3.83 engine $pat"; exit 1; }; done
for pat in 'class Reconcile' 'shouldRun' 'reconcileWhy'; do grep -qF "$pat" android/src/com/asif/abohawa/Reconcile.java || { echo "FAIL v3.83 reconcile $pat"; exit 1; }; done
grep -qF 'offscreenIntervalMs(lowBattery, risk)' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v3.83 adaptive"; exit 1; }
grep -qF 'ackStageAsync' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.83 ack stage"; exit 1; }
for pat in 'dual-track sev3' 'ackledger/' 'simidem/' 'cap: 900' 'tierSourceStatus'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.83 worker $pat"; exit 1; }; done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
grep -qF 'pressureDropHint' android/src/com/asif/abohawa/MotionHint.java || { echo "FAIL v3.83 motion hint"; exit 1; }
grep -qF 'TYPE_SIGNIFICANT_MOTION' android/src/com/asif/abohawa/MotionHint.java || { echo "FAIL v3.83 significant motion"; exit 1; }
echo "PASS v3.83 sorboccho develop"
# v3.84 +8 develop
for pat in 'quotaCapMonthly' 'ledgerAllowAndCount' 'calibratedRainProb' 'rainStartThreshold' 'rainTrend' 'proofOutcomeDue' 'evaluateProofAndCalibration' 'recordProof'; do grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v3.84 engine $pat"; exit 1; }; done
for pat in 'satelliteLayer' 'countRainPx' 'rainTrendLabel'; do grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.84 radar $pat"; exit 1; }; done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.84 +8 develop"
# v3.85 BMD CAP + FCM delivery mapa
for pat in 'cap.bmd.gov.bd/api/cap/rss.xml' 'validateBmdCap' 'maybePollBmdCap' 'recordDelivery' 'deliveryStats' 'deliveryCause' 'bmd_cap'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.85 worker $pat"; exit 1; }; done
grep -qF 'fcmLastLatencyMs' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.85 latency"; exit 1; }
grep -qF 'FCM delivery:' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v3.85 delivery status"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.85 BMD CAP + FCM delivery mapa"
# quota + battery audit: caps enforced before fetch, per-call
# Open-Meteo counting, adaptive alarm/prefetch/heartbeat, and the
# build must never auto-create a signing keystore.
for pat in 'return 4500' 'ledgerAllowAndCount(ctx,"weatherapi")' 'ledgerAllowAndCount(ctx,"openweather")' 'googleAllowAndCount' 'ledgerAllowAndCount(ctx,"xweather")' 'httpGetRetryCounted' 'modelBlend(fCtx,fLat,fLon)'; do grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL quota engine $pat"; exit 1; }; done
grep -qF 'ledgerAllowAndCount(this,"xweather")' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL quota xweather key-check ledger"; exit 1; }
for pat in 'alarmIntervalMs' 'heartbeatDelayMs' 'prefetchIntervalMs(lowBattery(app)'; do grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL battery $pat"; exit 1; }; done
if grep -q 'genkeypair' android/build.sh; then echo "FAIL build.sh auto-creates keystore"; exit 1; fi
grep -qF 'refusing to build' android/build.sh || { echo "FAIL build.sh keystore guard missing"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS quota caps + adaptive battery + keystore guard"
# v3.86 sob audit bug fix
for pat in 'onAsyncDelivered' 'evictIndex' 'rainTrendGuarded'; do grep -rqF "$pat" android/src/ || { echo "FAIL v3.86 app $pat"; exit 1; }; done
grep -qF 'stopSev3Loop' android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v3.86 stopSev3Loop"; exit 1; }
grep -qF 'class SecretStore' android/src/com/asif/abohawa/SecretStore.java || { echo "FAIL v3.86 SecretStore"; exit 1; }
for pat in 'bmdcap-lock' 'subreqUsed' 'collapse_key'; do grep -rqF "$pat" server-push/ || { echo "FAIL v3.86 server $pat"; exit 1; }; done
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.86 sob audit bug fix"
# v3.87 server primary app backup + Apps Script watchdog
for pat in 'class Outage' 'journalAckEpoch' 'maybeBmdPoll' 'bgCheckAllowedPure'; do grep -rqF "$pat" android/src/ || { echo "FAIL v3.87 app $pat"; exit 1; }; done
grep -qF 'Simulate server down' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v3.87 simulate"; exit 1; }
for pat in 'makeEventId' 'journalAckEpoch' 'dualPlaces' 'handover'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.87 worker $pat"; exit 1; }; done
for f in server-push/apps-script-watchdog/Code.gs server-push/apps-script-watchdog/appsscript.json server-push/apps-script-watchdog/README.md; do [ -f "$f" ] || { echo "FAIL v3.87 apps script $f"; exit 1; }; done
grep -qF 'server_down' server-push/apps-script-watchdog/Code.gs || { echo "FAIL v3.87 apps script payload"; exit 1; }
if grep -rq 'createWifiLock\|WIFI_MODE' android/src/; then echo "FAIL WifiLock present (excluded)"; exit 1; fi
echo "PASS v3.87 server primary app backup"
# v3.88 watchdog notification companion (screen-off sound test)
grep -qF 'companion' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v3.88 companion app"; exit 1; }
for pat in 'buildNotificationMessage_' 'channel_id' 'control-notify' 'companion'; do grep -qF "$pat" server-push/apps-script-watchdog/Code.gs || { echo "FAIL v3.88 apps script $pat"; exit 1; }; done
echo "PASS v3.88 watchdog notification companion"
# v3.89 server push delayed test
for pat in 'push-test-delayed' 'materializePushTest' 'push_test'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v3.89 worker $pat"; exit 1; }; done
for pat in 'class PushTest' 'Server push test' 'push_test'; do grep -rqF "$pat" android/src/ || { echo "FAIL v3.89 app $pat"; exit 1; }; done
echo "PASS v3.89 server push delayed test"
# v3.90 Salat moon horse gallop
for pat in 'HorseSprite' 'drawHorse' 'gallop'; do grep -qF "$pat" android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v3.90 $pat"; exit 1; }; done
[ -f android/src/com/asif/abohawa/HorseSprite.java ] || { echo "FAIL v3.90 sprite"; exit 1; }
echo "PASS v3.90 salat moon horse"

# v4.12 audit bug fix regressions
grep -qF 'PendingAlerts.interactive(app)' android/src/com/asif/abohawa/AlwaysOnService.java || { echo "FAIL v4.12 alwayson flush interactive"; exit 1; }
if grep -qF 'static int flushLocal(Context app, long now) {' android/src/com/asif/abohawa/PendingAlerts.java; then echo "FAIL v4.12 2-arg flushLocal back"; exit 1; fi
grep -qF 'journalAckSentLocked' android/src/com/asif/abohawa/Outage.java || { echo "FAIL v4.12 journal ack sent only"; exit 1; }
grep -qF 'journalSentIds' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.12 journal sent ids"; exit 1; }
grep -qF 'armSev3Deadline' android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v4.12 sev3 deadline rearm"; exit 1; }
grep -qF 'sev3-takeover' android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v4.12 sev3 takeover"; exit 1; }
grep -qF 'ledgerAllowAndCount(ctx,"rainviewer")' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.12 rainviewer counted"; exit 1; }
grep -qF 'watchdogArmedAt' android/src/com/asif/abohawa/Scheduler.java || { echo "FAIL v4.12 watchdog rearm guard"; exit 1; }
for pat in 'lastrun-error' 'pushtest-lock' 'staleSending' 'journal partly acked' ; do grep -rqF "$pat" server-push/ android/src/ || { echo "FAIL v4.12 $pat"; exit 1; }; done
grep -qF 'cachedToken = null' server-push/worker/src/index.js || { echo "FAIL v4.12 fcm 401 retry"; exit 1; }
echo "PASS v4.12 audit bug fix"

# v4.13 remaining audit items
for pat in 'burnLocalDedupe' 'localKeys'; do grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v4.13 H6 $pat"; exit 1; }; done
grep -qF 'localAlreadyBuzzed' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.13 H6 held claim"; exit 1; }
grep -qF 'Offline \u00B7 "+place' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.13 M2 offline label"; exit 1; }
grep -qF 'Partial \u00B7 ~ end time approximate' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.13 M2 partial label"; exit 1; }
grep -qF 'placeGen0' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.13 M4 placeGen"; exit 1; }
grep -qF 'flushHeldAsync' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v4.13 M8 async flush"; exit 1; }
grep -qF 'pendingCompanionId' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.13 M9 pending companion"; exit 1; }
grep -qF 'pendingCompanionEntry' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v4.13 M9 seen on display"; exit 1; }
grep -qF 'anim.setDuration(900)' android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.13 M11 locked 900ms"; exit 1; }
grep -qF 'float w=r*2.10f' android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.13 M11 locked horse width"; exit 1; }
grep -qF 'lastAqiAt' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.13 M13 aqi age"; exit 1; }
grep -qF 'statusAge' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.13 M13 status age"; exit 1; }
grep -qF 'tierStatus[name] === "ok"' server-push/worker/src/index.js || { echo "FAIL v4.13 fog fresh only"; exit 1; }
grep -qF 'bumpSubreq(entries.length * 2)' server-push/worker/src/index.js || { echo "FAIL v4.13 subreq batch count"; exit 1; }
grep -qF 'env.APP_SECRET' server-push/worker/src/index.js || { echo "FAIL v4.13 worker app secret"; exit 1; }
grep -qF 'env.APP_SECRET' server-push/watchdog/src/index.js || { echo "FAIL v4.13 watchdog app secret"; exit 1; }
grep -qF 'authHeader' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.13 app auth header"; exit 1; }
grep -qF 'validateBmdCapPure' android/src/com/asif/abohawa/Outage.java || { echo "FAIL v4.13 bmd multi-info app"; exit 1; }
node --check server-push/worker/src/index.js || { echo "FAIL v4.13 worker syntax"; exit 1; }
node --check server-push/watchdog/src/index.js || { echo "FAIL v4.13 watchdog syntax"; exit 1; }
echo "PASS v4.13 remaining audit items"
# v4.14 token-auth removal: APP_SECRET only, token never auth
if grep -rq 'old token auth' android/src/; then echo "FAIL v4.14 old token wording"; exit 1; fi
if grep -qF 'return token == null' android/src/com/asif/abohawa/PushReceiver.java; then echo "FAIL v4.14 token fallback"; exit 1; fi
for f in server-push/worker/src/index.js server-push/watchdog/src/index.js; do
  if grep -qF 'safeEq(header, env.DEVICE_TOKEN)' "$f"; then echo "FAIL v4.14 DEVICE_TOKEN auth $f"; exit 1; fi
  if grep -qF 'safeEq(header, stored.token)' "$f"; then echo "FAIL v4.14 stored token auth $f"; exit 1; fi
  if grep -qF 'safeEq(header, sync.token)' "$f"; then echo "FAIL v4.14 sync token auth $f"; exit 1; fi
  grep -qF 'env.APP_SECRET && safeEq(header, env.APP_SECRET)' "$f" || { echo "FAIL v4.14 APP_SECRET auth $f"; exit 1; }
done
grep -qF 'env.DEVICE_TOKEN' server-push/worker/src/index.js || { echo "FAIL v4.14 DEVICE_TOKEN FCM fallback removed"; exit 1; }
echo "PASS v4.14 token-auth removal"
# v4.16 delivery fix wiring
for pat in 'pendingPollIntervalMs' 'shouldPendingPoll' 'trayAlertSeen' 'recordTrayAlert' 'cancelNotification'; do grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v4.16 $pat"; exit 1; }; done
grep -qF 'schedulePendingPoll' android/src/com/asif/abohawa/Scheduler.java || { echo "FAIL v4.16 poll alarm scheduler"; exit 1; }
grep -qF 'pending_poll' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v4.16 poll alarm receiver"; exit 1; }
grep -qF 'putLong("prefetchAt", System.currentTimeMillis())' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v4.16 shared gate stamp"; exit 1; }
grep -qF 'lastAlertShownAt' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v4.16 diag store"; exit 1; }
grep -qF 'Last alert times' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.16 diag selftest"; exit 1; }
grep -qF 'function repushStage(sev, ageMs, action)' server-push/worker/src/index.js || { echo "FAIL v4.16 repushStage"; exit 1; }
grep -qF 'ageMs >= 60*1000 ? 1' server-push/worker/src/index.js || { echo "FAIL v4.16 sev3 repush +1"; exit 1; }
grep -qF 'ageMs >= 2*60*1000 ? 1' server-push/worker/src/index.js || { echo "FAIL v4.16 sev2 repush +2"; exit 1; }
grep -qF 'dual-track sev2' server-push/worker/src/index.js || { echo "FAIL v4.16 dual sev2"; exit 1; }
grep -qF 'sev >= 2 && msg.title && data.alertId' server-push/worker/src/index.js || { echo "FAIL v4.16 dual gate"; exit 1; }
grep -qF 'tag: data.alertId' server-push/worker/src/index.js || { echo "FAIL v4.16 tray tag alertId"; exit 1; }
node --check server-push/worker/src/index.js || { echo "FAIL v4.16 worker syntax"; exit 1; }
echo "PASS v4.16 delivery fix"
# v4.17 flap fix + true wording
if grep -rq 'Always-on started on your phone' server-push/ android/src/; then echo "FAIL v4.17 stale Always-on wording"; exit 1; fi
grep -qF 'Backup check started on your phone' server-push/watchdog/src/index.js || { echo "FAIL v4.17 backup wording watchdog"; exit 1; }
grep -qF 'DOWN_CONFIRM_MS = 120 * 1000' server-push/watchdog/src/index.js || { echo "FAIL v4.17 confirm window"; exit 1; }
grep -qF 'suspectSince' server-push/watchdog/src/index.js || { echo "FAIL v4.17 suspectSince"; exit 1; }
node --check server-push/watchdog/src/index.js || { echo "FAIL v4.17 watchdog syntax"; exit 1; }
echo "PASS v4.17 flap fix"
# v4.18 quota-safe speed + calibration logging + WeatherNext shadow
grep -qF 'rbHint ? 10 : 20' server-push/worker/src/index.js || { echo "FAIL v4.18 rainbow tier"; exit 1; }
grep -qF '(night ? 30 : 10) * 60, () => fetchWeatherApi' server-push/worker/src/index.js || { echo "FAIL v4.18 weatherapi tier"; exit 1; }
grep -qF '(blendHint ? 30 : 60) * 60' server-push/worker/src/index.js || { echo "FAIL v4.18 blend cache"; exit 1; }
grep -qF 'risk >= 2 ? 3 * 60 * 1000 : 5 * 60 * 1000' server-push/worker/src/index.js || { echo "FAIL v4.18 xweather interval"; exit 1; }
grep -qF 'QUOTA_RESERVE = 0.8' server-push/worker/src/index.js || { echo "FAIL v4.18 reserve"; exit 1; }
grep -qF 'google_weathernext3_ensemble_mean' server-push/worker/src/index.js || { echo "FAIL v4.18 weathernext shadow"; exit 1; }
grep -qF 'calibrationLog' server-push/worker/src/index.js || { echo "FAIL v4.18 calibration"; exit 1; }
node --check server-push/worker/src/index.js || { echo "FAIL v4.18 worker syntax"; exit 1; }
echo "PASS v4.18 quota-safe speed"
# v4.19 bug-fix regressions
grep -qF 'recordOwnNotif(ctx,canonicalId,id)' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.19 own nid record before notify"; exit 1; }
grep -qF 'isOwnNotif(pr, tag, sbn.getId()' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v4.19 listener own check"; exit 1; }
grep -qF 'TRAY_DEDUPE_MS = ALERT_ID_DEDUPE_MS' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.19 tray 6h"; exit 1; }
grep -qF 'putString("serverAlertIds", idSetAdd(' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.19 tray into serverAlertIds"; exit 1; }
grep -qF 'am.cancel(cpi)' android/src/com/asif/abohawa/Scheduler.java || { echo "FAIL v4.19 prefetch off cancels poll alarm"; exit 1; }
grep -qF 'if(ppr0.getBoolean("sysPrefetch",true))' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v4.19 prefetch off no re-arm"; exit 1; }
grep -qF 'PendingAlerts.interactive(app));' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v4.19 held flush interactive"; exit 1; }
[ "$(grep -c 'PendingAlerts.interactive(app));' android/src/com/asif/abohawa/ListenerProbeService.java)" -ge 2 ] || { echo "FAIL v4.19 listener held flush interactive count"; exit 1; }
grep -qF 'APP_SECRET not set (Safe > Server)' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.19 syncOnce auth guard"; exit 1; }
if grep -rq 'server/token unreachable' android/src/; then echo "FAIL v4.19 stale server/token wording"; exit 1; fi
grep -qF 'validateSuspect' server-push/watchdog/src/index.js || { echo "FAIL v4.19 suspect validation"; exit 1; }
grep -qF 'recoveryReady(healthyCount)' server-push/watchdog/src/index.js || { echo "FAIL v4.19 recovery 2 samples"; exit 1; }
grep -qF 'forceAgeMs: blendForce ? 10 * 60 * 1000 : 0' server-push/worker/src/index.js || { echo "FAIL v4.19 blend force refresh"; exit 1; }
grep -qF 'blendStaleForThunder' server-push/worker/src/index.js || { echo "FAIL v4.19 stale blend thunder guard"; exit 1; }
grep -qF 'emergencyPaceOk(n, q.cap, frac)' server-push/worker/src/index.js || { echo "FAIL v4.19 emergency pace"; exit 1; }
grep -qF 'sources.weathernext = "skipped-quota"' server-push/worker/src/index.js || { echo "FAIL v4.19 weathernext quota gate"; exit 1; }
grep -qF 'fogFc: d.fogTaf ? 1 : 0' server-push/worker/src/index.js || { echo "FAIL v4.19 fog forecast field"; exit 1; }
grep -qF 'calibrationAgeOk(now - last.at)' server-push/worker/src/index.js || { echo "FAIL v4.19 calibration age window"; exit 1; }
grep -qF 'if (changed) {' server-push/worker/src/index.js || { echo "FAIL v4.19 calibration write gate"; exit 1; }
# endWrites persistence must precede shadow/calibration in runCheck
python3 - <<'PYEOF'
src=open('server-push/worker/src/index.js').read()
assert src.index('await cachePutMany(endWrites, true)') < src.index('await weatherNextShadow(lat, lon, locKey, sources)'), "shadow before endWrites"
assert src.index('await cachePutMany(endWrites, true)') < src.index('await calibrationLog(now,'), "calibration before endWrites"
# fetch handler resets subreqUsed
fetch=src[src.index('async fetch(req, env)'):]
assert 'subreqUsed = 0;' not in fetch[:300], "fetch must not reset subreqUsed"
print("PASS v4.19 ordering/reset")
PYEOF
grep -qF 'lastReminderAttemptAt = now' server-push/apps-script-watchdog/Code.gs || { echo "FAIL v4.19 reminder attempt record"; exit 1; }
grep -qF 'capRejected: true' server-push/apps-script-watchdog/Code.gs || { echo "FAIL v4.19 email cap not attempt"; exit 1; }
grep -qF 'retryWindowReopen_' server-push/apps-script-watchdog/Code.gs || { echo "FAIL v4.19 attempt reopen"; exit 1; }
if grep -q 'Always-on' server-push/apps-script-watchdog/Code.gs; then echo "FAIL v4.19 stale Always-on in Code.gs"; exit 1; fi
node --input-type=module -e "
import * as wd from './server-push/watchdog/src/index.js';
import * as wk from './server-push/worker/src/index.js';
const now=1000000000000;
console.assert(wd.validateSuspect(now-3600000,now-3600000,now)===now);
console.assert(wd.validateSuspect(now+60000,now-10000,now)===now);
console.assert(wd.validateSuspect(now-10000,now-10000,now)===now-10000);
console.assert(!wd.recoveryReady(1)&&wd.recoveryReady(2));
console.assert(wk.emergencyPaceOk(750,5000,0)===false);
console.assert(wk.emergencyPaceOk(4000,5000,0.8)===true);
console.assert(wk.blendStaleForThunder(11)===true&&wk.blendStaleForThunder(0)===false);
console.assert(wk.calibrationAgeOk(90*60000)&&!wk.calibrationAgeOk(91*60000));
console.assert(wk.parseLightning(null,now)===null);
console.log('PASS v4.19 node behavioral');
" || { echo "FAIL v4.19 node behavioral"; exit 1; }
cp server-push/apps-script-watchdog/Code.gs /tmp/Code-check-419.js && node --check /tmp/Code-check-419.js || { echo "FAIL v4.19 Code.gs syntax"; exit 1; }
node --check server-push/worker/src/index.js || { echo "FAIL v4.19 worker syntax"; exit 1; }
node --check server-push/watchdog/src/index.js || { echo "FAIL v4.19 watchdog syntax"; exit 1; }
echo "PASS v4.19 bug fixes"
# v4.20 radar premium regressions
grep -qF 'rainPrev' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.20 radar crossfade"; exit 1; }
grep -qF 'radarSeek=new SeekBar' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.20 radar timeline"; exit 1; }
grep -qF 'double radarSpeed()' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.20 radar speed"; exit 1; }
grep -qF 'Rain not detected on radar near you' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.20 radar wording"; exit 1; }
grep -qF 'approx. rain ETA' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.20 radar eta"; exit 1; }
if grep -qF '"No rain near"' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.20 stale no-rain wording"; exit 1; fi
echo "PASS v4.20 radar premium"
# v4.21 radar batch 2 regressions
# pinch zoom superseded OFF in v4.22 (checked below)
grep -qF 'onRadarTap' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.21 tap rain state"; exit 1; }
grep -qF 'radarManualZoom' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.21 manual override"; exit 1; }
grep -qF 'Satellite imagery' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.21 satellite toggle"; exit 1; }
grep -qF 'int[] RING_KM={25,50,100}' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.21 rings"; exit 1; }
grep -qF 'radarLegendRow' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.21 legend"; exit 1; }
grep -qF '11*60000L' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.21 auto refresh"; exit 1; }
echo "PASS v4.21 radar batch 2"
# v4.22 radar design regressions
if grep -qF 'ScaleGestureDetector' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.22 pinch zoom still on"; exit 1; fi
grep -qF 'pinch zoom OFF' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.22 pinch off marker"; exit 1; }
grep -qF 'v4.32 spec colours' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.22 basemap (superseded v4.27 premium earth)"; exit 1; }
grep -qF 'BdBorder.PTS' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.22 grid (removed v4.31)"; exit 1; }
grep -qF '"Zoom "+z' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.22 zoom buttons"; exit 1; }
echo "PASS v4.22 radar design"
# v4.23 radar clarity regressions
grep -qF 'crisp border #E6ECF2' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.23 BD boundary (superseded v4.27 no boundary line)"; exit 1; }
grep -qF '"Munshiganj"' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.23 place labels"; exit 1; }
grep -qF 'favour 7' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.23 auto zoom 7"; exit 1; }
grep -qF 'pinch zoom OFF' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.23 pinch off kept"; exit 1; }
echo "PASS v4.23 radar clarity"
# v4.24 radar dark blue redesign regressions
if grep -qF 'deep navy' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.25 navy still present"; exit 1; fi
grep -qF 'Only 9 labels' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.24 label offsets"; exit 1; }
grep -qF 'nearKm>=0&&nearKm<=300' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.24 trend gate"; exit 1; }
grep -qF 'bdLine.setColor(0xFFC9D2DC)' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 faint gold rings missing"; exit 1; }
grep -qF 'pinch zoom OFF' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.24 pinch off kept"; exit 1; }
echo "PASS v4.24 radar fixes kept"
# v4.25 radar theme revert regressions
grep -qF 'v4.32 spec colours' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 theme revert (superseded v4.27 premium earth)"; exit 1; }
grep -qF 'zoomForRings==6?9.5f:11f' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 bold place labels"; exit 1; }
grep -qF 'radarStatusTv=tv("Loading radar...",13,Color.WHITE,3)' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 bold status"; exit 1; }
grep -qF 'Only 9 labels' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 label offsets kept"; exit 1; }
grep -qF 'nearKm>=0&&nearKm<=300' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 trend gate kept"; exit 1; }
grep -qF 'pinch zoom OFF' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.25 pinch off kept"; exit 1; }
echo "PASS v4.25 radar theme revert"
# v4.28 radar dark slate regressions
grep -qF 'v4.32 spec colours' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.28 slate basemap"; exit 1; }
grep -qF -- '0.107f,0.017f,-0.073f,0,25' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.28 slate matrix"; exit 1; }
grep -qF 'bdLine.setStrokeWidth(dpf(1.2f))' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.28 white BD border"; exit 1; }
grep -qF 'bdFill.setColor(Color.argb(84,43,51,64))' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.32 slate fill"; exit 1; }
grep -qF 'lp.setColor(0xFFE6ECF2)' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.28 white labels"; exit 1; }
grep -qF 'Only 9 labels' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.28 label offsets kept"; exit 1; }
grep -qF 'pinch zoom OFF' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.28 pinch off kept"; exit 1; }
echo "PASS v4.28 radar dark slate"
# v4.29 detailed border + Dhaka label regressions
grep -qF 'geoBoundaries ADM0 border path' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.29 border"; exit 1; }
grep -qF 'zero collision' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.29 Dhaka never hidden"; exit 1; }
echo "PASS v4.29 radar border fix"
# v4.30 Gemini-pic match regressions
grep -qF 'zero collision' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.30 centred labels"; exit 1; }
grep -qF 'zoomForRings==6?9.5f:11f' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.30 label size"; exit 1; }
grep -qF 'py0-r*0.71f' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.30 100km clear of border"; exit 1; }
grep -qF '0.107f,0.017f,-0.073f,0,25' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.30 desaturated slate"; exit 1; }
echo "PASS v4.30 radar Gemini-pic match"
# v4.31 radar label/grid regressions
grep -qF 'BdBorder.PTS' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.31 grid removed"; exit 1; }
grep -qF 'Color.argb(64,255,255,255)' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.31 faint rings"; exit 1; }
grep -qF '0xFF181C22' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.31 lighter slate"; exit 1; }
echo "PASS v4.31 radar label fix"
# v4.32 spec radar regressions
for pat in 'BdBorder.PTS' '0xFFE6ECF2' '/512/' '/2/1_0.png' 's2cloudless' 'zoomForRings!=7&&i==1' 'Light' 'geoBoundaries'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.32 radar: $pat"; exit 1; }
done
if grep -qE '"Cumilla"' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.33 Cumilla label"; exit 1; fi
for pat in '"Mymensingh"' '"Barishal"' 'Color.argb(64,0,0,0)' 'recenterPill.setBackground(radarPillBg(false))' 'black vector Play triangle'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.33 radar: $pat"; exit 1; }
done
echo "PASS v4.33 radar 4 fixes"
echo "PASS v4.32 radar spec"
# v4.34 radar 3 small fixes regressions
for pat in 'radarFullPill.setBackground(radarPillBg(false))' '0xFF355C85' 'Padma, Jamuna, Meghna polylines' 'label padding: Khulna/Chattogram' 'brighter slate #2B3340'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.34 radar: $pat"; exit 1; }
done
echo "PASS v4.34 radar 3 fixes"

# Bug-fix batch (post-v4.34 audit): satellite single frame,
# tile dedupe/stale-age, listener companion, staggered fetch,
# pending-poll rearm, radar lifecycle, search races.
for pat in 'radarSatelliteLayer' 'satLayerFinal' \
           'if(count>1&&!satelliteLayer)' 'firstIdx' \
           'tileMemPut(url,b,f.lastModified())' \
           'radarHandler.removeCallbacks(radarRefresh)' \
           'openMeteoSearch(q,partial)' 'googleEmpty' \
           'locFinishHandler=handler'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL bugfix missing in MainActivity: $pat"; exit 1; }
done
if grep -qF 'postInvalidateDelayed(400)' android/src/com/asif/abohawa/MainActivity.java; then
  echo "FAIL radar continuous redraw is back"; exit 1
fi
if grep -qF 'openMeteoPartial' android/src/com/asif/abohawa/MainActivity.java; then
  echo "FAIL openMeteoPartial race is back"; exit 1
fi
grep -qF 'boolean isCompanion' android/src/com/asif/abohawa/ListenerProbeService.java \
  || { echo "FAIL companion capture missing"; exit 1; }
grep -qF 'finished[0] >= 2' android/src/com/asif/abohawa/PendingAlerts.java \
  || { echo "FAIL staggered both-fail wake missing"; exit 1; }
grep -qF 'c < 0x20' android/src/com/asif/abohawa/PushReceiver.java \
  || { echo "FAIL jsonEsc control-char escape missing"; exit 1; }
grep -qF 'trigger=pendingPollTriggerPure(next,now,' android/src/com/asif/abohawa/Scheduler.java \
  || { echo "FAIL pending-poll rearm missing"; exit 1; }
grep -qF 'watchdogArmedAt",0' android/src/com/asif/abohawa/BootReceiver.java \
  || { echo "FAIL watchdog rearm on boot/update missing"; exit 1; }
grep -qF 'ed.remove("localPending")' android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL held-alert place reset missing"; exit 1; }
grep -qF 'forceCheck=fromInstaller' android/src/com/asif/abohawa/UpdateManager.java \
  || { echo "FAIL update resume interval missing"; exit 1; }
echo "PASS post-v4.34 bug-fix batch wiring present"

# Deep-audit batch wiring: DirectSound pending-token lock,
# SecretStore no-plaintext save, simulate isolation, flush
# lost-wakeup, ack/deadline owner, pending-poll cap.
for pat in 'pendingBlocksPure' 'cancelPendingLocked' \
           'COPY_LOCK' 'already-preparing-sev' \
           'currentOwner' 'preparing sev'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java \
    || { echo "FAIL deep-audit DirectSound: $pat"; exit 1; }
done
if grep -qF 'public static synchronized boolean play(' \
    android/src/com/asif/abohawa/DirectSound.java; then
  echo "FAIL DirectSound play holds class lock again"; exit 1
fi
for pat in 'simulateDownAllowedPure' 'simulateUpAllowedPure' \
           'simulate down refused' 'simulate up refused'; do
  grep -qF "$pat" android/src/com/asif/abohawa/Outage.java \
    || { echo "FAIL deep-audit simulate: $pat"; exit 1; }
done
grep -qF 'flushQueueAgainPure' \
  android/src/com/asif/abohawa/PendingAlerts.java \
  || { echo "FAIL deep-audit flush queue"; exit 1; }
grep -qF 'deadlineAppliesPure' \
  android/src/com/asif/abohawa/EmergencyCoordinator.java \
  || { echo "FAIL deep-audit deadline owner"; exit 1; }
grep -qF 'pendingPollTriggerPure' \
  android/src/com/asif/abohawa/Scheduler.java \
  || { echo "FAIL deep-audit poll trigger cap"; exit 1; }
if grep -qF 'putString(name, value)' \
    android/src/com/asif/abohawa/SecretStore.java; then
  echo "FAIL SecretStore plaintext fallback is back"; exit 1
fi
grep -qF 'statusError' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL secret error not shown in Safe"; exit 1; }
grep -qF 'NOT saved - secure storage failed' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL secret save failure popup missing"; exit 1; }
echo "PASS deep-audit batch wiring present"

# Radar false-echo v4.37: cluster-area threshold + tap cluster.
grep -qF 'MIN_RAIN_CLUSTER_KM2=60.0' android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL v4.37 cluster threshold missing"; exit 1; }
grep -qF 'rainPx>=8' android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL v4.37 tap cluster missing"; exit 1; }
echo "PASS v4.37 radar false-echo wiring present"

# Daily detail v4.38: tap day -> full day from hourlyAll.
for pat in 'openDayDetail' 'DayGraphView' 'Tap a day for full-day detail'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL v4.38 daily detail: $pat"; exit 1; }
done
grep -qF 'ui.put("hourlyAll",ua)' android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL v4.38 hourlyAll missing"; exit 1; }
echo "PASS v4.38 daily detail wiring present"

# Daily detail v4.39: 4 rows by time of day.
for pat in '"Night","12 AM' '"Morning","6 AM' '"Afternoon","12 PM' '"Evening","6 PM'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL v4.39 day rows: $pat"; exit 1; }
done
echo "PASS v4.39 daily detail 4 rows present"

# Tomorrow polish v4.40.
for pat in 'daySummaryCode' 'Mostly sunny' 'minuteOfDay' 'cellIsDay==0&&cellCode==3' 'prob>=20?0xFF7FD4FF' '0xFF8A8A8A' '0xFFC8C8C8' 'path.cubicTo'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL v4.40 tomorrow polish: $pat"; exit 1; }
done
echo "PASS v4.40 tomorrow polish present"

# Radar monochrome v4.41.
for pat in 'radarPillBg' '0xFF16191D' '0xFF111315' 'setProgressTintList' 'single small soft-glowing white dot' '0xFFC9D2DC'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL v4.41 radar monochrome: $pat"; exit 1; }
done
echo "PASS v4.41 radar monochrome present"

# Zoom6 Munshiganj label v4.42: below dot, Dhaka above dot.
for pat in 'v4.42: Munshiganj always below' 'i==1&&c[1]<ly+dp(14)' 'i==0&&c[1]>ly-dp(4)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL v4.42 zoom6 label: $pat"; exit 1; }
done
echo "PASS v4.42 zoom6 Munshiganj label present"

# Zoom6 fixed labels v4.43
for pat in 'v4.43 Zoom 6 fixed anchored' 'zoomForRings!=7&&i==1' 'if(zoomForRings!=6) for(int gy'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.43 zoom6: $pat"; exit 1; }
done
echo "PASS v4.43 zoom6 fixed labels present"

# Zoom6 Mymensingh/Sylhet v4.44
for pat in 'v4.45 Rajshahi above dot' 'v4.46 Mymensingh centred above dot' 'v4.44 Sylhet right of dot'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.44 zoom6: $pat"; exit 1; }
done
echo "PASS v4.44 zoom6 Mymensingh Sylhet present"

# Zoom6 smaller font v4.45
for pat in 'v4.45 Zoom 6 smaller readable font' 'v4.45 Rajshahi above dot' 'zoomForRings==6?9.5f'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.45 zoom6: $pat"; exit 1; }
done
echo "PASS v4.45 zoom6 smaller labels present"

# Zoom6 Mymensingh above dot v4.46
for pat in 'v4.46 Mymensingh centred above dot' 'case 4: cand=new float[][]{{lx-tw/2f,ly-dp(7)}}'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.46 zoom6: $pat"; exit 1; }
done
echo "PASS v4.46 zoom6 Mymensingh above dot present"

# Bangladesh calendar v4.47
for pat in 'v4.47 Bangladesh calendar' 'Pahela Boishakh' 'banglaLabel' 'CalendarActivity.class'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v4.47 calendar: $pat"; exit 1; }
done
grep -qF 'CalendarReminderReceiver' android/AndroidManifest.xml || { echo "FAIL v4.47 manifest"; exit 1; }
echo "PASS v4.47 Bangladesh calendar present"

# Calendar server sync v4.48
for pat in 'v4.48' 'calendar-sync' 'calendar_reminder' 'calendar_holiday' 'mergeServerHolidays' 'wasShown'; do
  grep -rqF "$pat" android/src/com/asif/abohawa/ || { echo "FAIL v4.48 calendar sync: $pat"; exit 1; }
done
for pat in 'calendarSync' 'calendarTick' 'CAL_HOLIDAYS' 'calendar-holidays-extra'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.48 server: $pat"; exit 1; }
done
echo "PASS v4.48 calendar server sync present"

# Flagship Calendar v4.50 (supersedes v4.49 design)
for pat in 'v4.53 Calendar holiday colours' 'TODAY_HOL=0xFF3D3D3D' 'squircle outline' 'tv("Next holiday",12,SECOND,1)' 'TopIconView.PLUS' 'TopIconView.DOTS' 'GradientDrawable.OVAL' 'CORAL=0xFFE05B5B' 'WHITE=0xFFEDEDED' 'renderYear' 'agendaCard' 'timelineRow' 'searchSheet' 'overflowSheet' 'Test Important alarm (10 sec)' 'Important day' 'setFontFeatureSettings("tnum")'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.50 calendar: $pat"; exit 1; }
done
for pat in 'CHANNEL_IMPORTANT' 'setAlarmClock' 'testReminder'; do
  grep -qF "$pat" android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.50 alarm: $pat"; exit 1; }
done
# no bloat rows, no blue-tint surfaces in calendar
for pat in 'Quick create' 'Other participants' 'Attachments' 'My calendar' 'Time zone' '0xFF111315' '0xFF16191D' '0xFFC9D2DC'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java && { echo "FAIL v4.50 bloat/tint: $pat"; exit 1; }
done
grep -qF 'tv("No events scheduled"' android/src/com/asif/abohawa/CalendarActivity.java && { echo "FAIL v4.53 no-events line"; exit 1; }
echo "PASS v4.53 calendar holiday colours present"

# Notification rules v4.54: normal weather latest only,
# emergency red dot pinned, old emergency below.
for pat in 'v4.54 notification rules' 'isNormalWeather' 'isEmergencyNotif' 'cancelOlderNormalWeather' 'PRIORITY_MAX' '0-emergency' '2-emergency-old' '1-weather-normal'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.54 notif: $pat"; exit 1; }
done
for pat in 'weather-normal' 'isNormalWeatherNotif' 'emergencyDisplayTitle'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.54 server notif: $pat"; exit 1; }
done
echo "PASS v4.54 notification rules present"
# Step 1 typed hazard presentation: main + sound fallback +
# calendar important/plain share icon/action/timeout helper.
for pat in 'class AlertMeta' 'hazardForKey' 'actionLineHazard' \
           'applyLargeIconHazard' 'setTimeoutAfter(remaining)' \
           'b.setWhen(meta.createdAt)' 'ic_notif_new_moon' \
           'meta.expiresAt<=nowMs'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL step1 typed hazard: $pat"; exit 1; }
done
[ "$(grep -c 'applyAlertPresentation(ctx,b,meta' android/src/com/asif/abohawa/WeatherEngine.java)" -ge 1 ] \
  || { echo "FAIL step1 main presentation"; exit 1; }
[ "$(grep -c 'applyAlertPresentation(ctx,fb,meta' android/src/com/asif/abohawa/WeatherEngine.java)" -ge 1 ] \
  || { echo "FAIL step1 fallback presentation"; exit 1; }
[ "$(grep -c 'applyAlertPresentation(ctx,' android/src/com/asif/abohawa/CalendarReminderReceiver.java)" -ge 2 ] \
  || { echo "FAIL step1 calendar presentation parity"; exit 1; }
[ -f android/res/drawable-nodpi/ic_notif_new_moon.png ] \
  || { echo "FAIL step1 new moon icon missing"; exit 1; }
echo "PASS step1 typed hazard presentation present"
for pat in 'Synthetic fog test' 'Synthetic bad air test' \
           'Synthetic lightning test' \
           'Synthetic temperature rising test' \
           'Synthetic New Moon test' \
           'Synthetic expiry test (1 min)' \
           'Synthetic expired test' \
           'Synthetic BMD warning test' \
           'Be careful on the road.' \
           'control:synthetic-weather:'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL step1 synthetic test: $pat"; exit 1; }
done
echo "PASS step1 synthetic weather tests present"
grep -qF 'Math.min(128.0/w,128.0/hgt)' \
  android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL step1 large icon 128 scale"; exit 1; }
echo "PASS step1 large icon scaled for HarmonyOS limit"
for pat in 'BigPicture fog test' '720011' \
           'showBigPictureWhenCollapsed' \
           'bitmap=null' 'control:synthetic-weather:fog_now:'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL step1 icon display test: $pat"; exit 1; }
done
echo "PASS step1 BigPicture fog test present"
for pat in 'BigPictureStyle' 'SDK_INT>=31' \
           'String displayTitle,String dispBody' \
           'setSummaryText(dispBody)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL step1 BigPicture wiring: $pat"; exit 1; }
done
echo "PASS step1 BigPicture hazard wiring present"
for pat in 'InstaweatherRetention' 'getActiveNotifications' \
           'retentionCheck' 'cb=delivered' 'cb=failed'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL step1 retention probe: $pat"; exit 1; }
done
echo "PASS step1 retention probe present"
for pat in 'startsWith("control:")' 'cancelOlder tag=' \
           'RETENTION_DELETE' 'applySyntheticDeleteProbe'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    android/src/com/asif/abohawa/AlarmReceiver.java \
    || { echo "FAIL step1 retention2: $pat"; exit 1; }
done
echo "PASS step1 retention guard present"
for pat in 'Retention no-sound test' 'Retention ongoing test' \
           'Retention delayed test' 'Retention default channel test'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL step1 retention variant: $pat"; exit 1; }
done
echo "PASS step1 retention variants present"
for pat in 'scheduleRetentionWatchdog' 'invalidateRetentionSlot' \
           'setOnlyAlertOnce(true)' 'reposted.incrementAndGet()'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL step1 retention watchdog: $pat"; exit 1; }
done
echo "PASS step1 retention watchdog present"


# Calendar glass v4.55: pure round glass circle, glass tabs/agenda,
# plus/dot no glass, Next holiday grey govt-only never Fri/Sat.
for pat in 'v4.55 Calendar glass' 'class GlassCircle' 'Math.min(b.width(),b.height())' 'glassBg(28' 'glassBg(24,0xFF0A0A0A' '13,SECOND,2);'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.55 calendar glass: $pat"; exit 1; }
done
echo "PASS v4.55 calendar glass present"

# Calendar pure circle v4.56: exact square from column width,
# glass paint reset every draw (stable, never fades).
for pat in 'v4.56 Calendar pure circle' 'paint.reset(); paint.setAntiAlias(true);' 'int circleDp=Math.max(32,Math.min(50,' 'dp(circleDp),dp(circleDp)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.56 pure circle: $pat"; exit 1; }
done
echo "PASS v4.56 calendar pure circle present"

# Calendar menu glass premium v4.57: small glass menu, glass
# everywhere, premium tick, clear soft-silver toggles.
for pat in 'v4.57 Calendar menu glass premium' 'same size/system as homepage four-dot menu' 'glass everywhere in Calendar' 'class ToggleView' '0xFFF2F2F2' 'Gravity.TOP|Gravity.END'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.57 menu glass: $pat"; exit 1; }
done
echo "PASS v4.57 calendar menu glass premium present"

# Calendar fixes v4.58: compact menu below four-dot, outside
# tap dismiss, no footnote, centred today, Week one line,
# Bangla-script date, normal white tick, tap stops editing.
for pat in 'v4.58 Calendar fixes' 'same size/system as homepage four-dot menu' 'mw.setLayout(dp(140)' 'lp.y=dp(124)' 'setCanceledOnTouchOutside(true)' 'number+Bangla exact centre' 'titleTv.setTextSize(21)' 'banglaLabel(day)' 'stopEditingOutside' 'class FocusDialog'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.58 calendar fixes: $pat"; exit 1; }
done
grep -qF 'banglaLabelBn' android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.58 bangla bn"; exit 1; }
grep -qF 'Moon-sighting dates may change' android/src/com/asif/abohawa/CalendarActivity.java && { echo "FAIL v4.58 footnote still present"; exit 1; }
echo "PASS v4.58 calendar fixes present"

# Calendar 25 centre v4.59: number+Bangla exact centre via
# FrameLayout overlay dots, Bangla date 10sp.
for pat in 'v4.59 Calendar 25 centre' 'FrameLayout inner=new FrameLayout(this)' 'Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL' 'bd[0],10,subColor'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.59 centre: $pat"; exit 1; }
done
echo "PASS v4.59 calendar centre present"

# Calendar today-holiday cell v4.60: today+govt holiday = only
# the number centred at previous size, no Bangla date, red dot
# below slightly bigger; other holidays unchanged.
for pat in 'v4.60 Calendar today-holiday cell' 'boolean todayHol=false;' 'centre.addView(bt);'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.60 today-holiday: $pat"; exit 1; }
done
echo "PASS v4.60 calendar today-holiday present"

# Calendar remove extra oval v4.61: today circle no highlight
# oval, everything else exact; 16 dot below Bangla unchanged.
for pat in 'v4.61 Calendar remove extra oval' 'boolean highlight' 'if(highlight){' 'Math.max(1,dp(1)),false)' 'tv("\u25cf",8.5f,CORAL,1)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.61 extra oval: $pat"; exit 1; }
done
echo "PASS v4.61 calendar remove extra oval present"

# Calendar 16 disappeared fix v4.64: holiday dot is an overlay
# below the Bangla date (measured bottom + exact 4dp gap), centre
# block number+Bangla only so the number can never be squeezed.
for pat in 'v4.64 Calendar 16 disappeared fix' 'boolean holDotFlow=(inMonth||tod)&&hol!=null&&!todayHol;' 'fCentre.getTop()+fBt.getBottom()+dp(4)' 'hd.setLayoutParams(new LinearLayout.LayoutParams(dp(5),dp(5)))' 'Gravity.TOP|Gravity.CENTER_HORIZONTAL'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.64 16 fix: $pat"; exit 1; }
done
if grep -qF 'new LinearLayout.LayoutParams(1,dp(9))' android/src/com/asif/abohawa/CalendarActivity.java; then echo "FAIL v4.64 spacer back"; exit 1; fi
echo "PASS v4.64 calendar 16 disappeared fix present"

# Calendar 16 dot clipped fix v4.65: overlay dot row exact
# height (WRAP_CONTENT was clamped inside the circle, dot
# half-clipped), clipToPadding off on overflow path.
for pat in 'v4.65 Calendar 16 dot clipped fix' 'dp(evn>0?9:5)' 'inner.setClipToPadding(false);' 'cell.setClipToPadding(false);' 'fCentre.getTop()+fBt.getBottom()+dp(4)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.65 dot clipped: $pat"; exit 1; }
done
echo "PASS v4.65 calendar 16 dot clipped fix present"

# Calendar menu/settings/icons v4.66: homepage-size menu,
# Settings page, Settings>Test, bold tick/cross/plus, clearer toggle.
for pat in 'v4.66 Calendar menu/settings/icons' 'mw.setLayout(dp(140)' 'menuRowHome("\u2699  Settings"' 'menuRowHome("\u2315  Search"' 'void settingsSheet()' 'void testSheet()' 'pageSheet("Test",card)' 'settingsRow("Test alarm\nVerify reminder alert sound (10 sec)"' 'class GlyphView' 'circleGlyph(true,"Save")' 'circleGlyph(false,"Close")' 'v4.66 clearer toggle'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.66 menu/settings/icons: $pat"; exit 1; }
done
echo "PASS v4.66 calendar menu settings icons present"

# Calendar normal icons/search/test v4.67: plus/cross normal,
# no blur/circle behind cross/tick, homepage plus/4-dot same,
# test 10 sec, Search animation = homepage plus tap.
for pat in 'v4.67 Calendar normal icons/search/test' 'TopIconView.PLUS,"Add event"' 'TopIconView.DOTS,"Menu"' 'box*(tick?0.17f:0.11f)' 'no back blur/circle' 'Test normal reminder (10 sec)' 'Test Important alarm (10 sec)' 'box.setTranslationY(-dp(10))' 'setDuration(220)' 'DecelerateInterpolator' '},180);'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.67 icons/search/test: $pat"; exit 1; }
done
grep -qF 'System.currentTimeMillis()+10000L,pi,important' android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.67 test 10s"; exit 1; }
if grep -qF 'PLUS_BOLD' android/src/com/asif/abohawa/CalendarActivity.java android/src/com/asif/abohawa/PremiumViews.java; then echo "FAIL v4.67 bold plus back"; exit 1; fi
if grep -qF '(1 min)' android/src/com/asif/abohawa/CalendarActivity.java; then echo "FAIL v4.67 1min test label back"; exit 1; fi
echo "PASS v4.67 calendar normal icons search test present"

# Calendar icon size/search page v4.68: cross/tick glyph box
# exact 18dp visual = plus box; Search separate full page,
# smooth open like homepage plus.
for pat in 'v4.68 Calendar icon size/search page' 'separate full page' 'final Dialog d=sheetDialog(box,true); dlg[0]=d;' 'TextView ht=tv("Search",17,WHITE,3);' 'box.setTranslationY(-dp(10))' 'setDuration(220)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.68 icon/search page: $pat"; exit 1; }
done
if grep -qF 'LinearLayout box=sheetBox("Search")' android/src/com/asif/abohawa/CalendarActivity.java; then echo "FAIL v4.68 search sheet back"; exit 1; fi
if grep -qF 'Math.min(w,h)*0.42f' android/src/com/asif/abohawa/CalendarActivity.java; then echo "FAIL v4.68 old glyph box back"; exit 1; fi
echo "PASS v4.68 calendar icon size search page present"

# Calendar event cross/tick 12% smaller v4.69: glyph box
# exact 15.84dp (18dp - 12%), cross = tick same size.
for pat in 'v4.69 Calendar event cross/tick 12% smaller' 'float box=15.84f*getResources().getDisplayMetrics().density;' 'exact 15.84dp = 18dp -12%'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.69 cross/tick smaller: $pat"; exit 1; }
done
if grep -qF 'float box=dp(18);' android/src/com/asif/abohawa/CalendarActivity.java; then echo "FAIL v4.69 old 18dp glyph box back"; exit 1; fi
echo "PASS v4.69 calendar cross tick smaller present"

# v4.70 cross/tick bold less + main glass: thinner stroke
# same 15.84dp box; main cards light glass, pill glass.
for pat in 'v4.70 Calendar cross/tick bold a bit less' 'box*(tick?0.17f:0.11f)' 'float box=15.84f'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.70 cross/tick: $pat"; exit 1; }
done
for pat in 'v4.74 Home flagship' 'GradientDrawable glassCardBg()' '0xFF0A0A0A' 'v4.74 condition pill' 'pill.setBackground(pillGlassBg(emerg))' 'emergPillTv.setBackground(pillGlassBg(ge))' 'homeDetailCard("AQI"' 'c.setBackground(glassCardBg())'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.70 main glass: $pat"; exit 1; }
done
echo "PASS v4.70 cross tick bold less main glass present"

# v4.71 calendar icon shift: Calendar out of 4-dot menu,
# realistic icon above Tue column, auto date, dots rule.
for pat in 'v4.71 Calendar removed from 4-dot menu' 'class CalendarIconView' 'red dot' 'white dot if event today' 'scheduleMidnight' 'calIcon.setContentDescription("Calendar")'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.71 calendar icon: $pat"; exit 1; }
done
if grep -qF 'menuRow("Calendar"' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.71 Calendar still in menu"; exit 1; fi
echo "PASS v4.71 calendar icon shift present"

# v4.72 real 3D calendar base image + dynamic text only:
# transparent PNG drawable, no flat custom drawing, clean
# right/top margin in Multi-day header.
for pat in 'v4.72 real 3D calendar base image' 'R.drawable.calendar_base' 'ONLY live dynamic month + day' 'dp(60),dp(64)' 'headW-dp(64)' 'clean right/top margin'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.72 calendar base: $pat"; exit 1; }
done
test -f android/res/drawable-nodpi/calendar_base.png || { echo "FAIL v4.72 calendar_base.png missing"; exit 1; }
echo "PASS v4.72 real 3d calendar base present"

# v4.73 calendar icon nudged up 5dp, asset unchanged:
# top margin -3dp, clip off, right/size/text untouched.
for pat in 'v4.73 icon nudged up 5dp' 'head.setClipChildren(false)' 'c.setClipToPadding(false)' 'calLp.setMargins(Math.max(0,headW-dp(64)),-dp(3),0,0)' 'dp(60),dp(64)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.73 icon nudge: $pat"; exit 1; }
done
echo "PASS v4.73 calendar icon nudged up present"

# v4.74 Home flagship polish (locked calendar icon untouched)
for pat in 'HOME_PRI=0xFFEDEDED' 'HOME_SEC=0xFF949494' 'HOME_DIM=0xFF6E6E6E' 'HOME_CORAL=0xFFE05B5B' 'setFontFeatureSettings("tnum")' 'Feels ' 'fadeRight(hs)' 'P. Cloudy' 'setAutoSizeTextTypeUniformWithConfiguration' 'beaufortShort(windKmh)' 'humidityCue' 'visibilityCue' 'dewCue' 'pressureCue(pressure)' 'aqi>=151?HOME_CORAL' 'NEXT SUNRISE' 'dp(32)' 'setHomeNight(true)' 'setHeroNight(true)' 'dp(60),dp(64)' 'calLp.setMargins(Math.max(0,headW-dp(64)),-dp(3),0,0)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.74 home: $pat"; exit 1; }
done
for pat in 'setHeroNight' 'setHomeNight' 'crisp pin dot at exact current hPa'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.74 premium: $pat"; exit 1; }
done
if grep -qF '0xFF212121,0xFF101010' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.74 glossy gradient back"; exit 1; fi
echo "PASS v4.74 home flagship polish present"


# v4.75 Home final micro-polish + freshness ageing
for pat in 'beaufortShort(windKmh)' 'beaufortShort(gustKmh)' 'dd/MM' 'activeBar' 'barCols' 'fadeRight(hs,56)' 'AQI bar +1dp' 'tight %' 'AM/PM at ~60%' 'press ripple' 'dp(60),dp(64)' 'calLp.setMargins(Math.max(0,headW-dp(64)),-dp(3),0,0)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.75 home: $pat"; exit 1; }
done
for pat in 'moonNight3D' 'cloudNight3D' '0xFFDEDEDE,0xFFD2D2D2' '0xFFABABAB' '0xFF808080' '0xFF545454' 'homeNightStyle' 'solid range segment'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.75 premium: $pat"; exit 1; }
done
if grep -qF '+beaufort(windKmh)' android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.75 wind ellipsis back"; exit 1; fi
echo "PASS v4.75 home micro polish present"

# v4.76 hero subtitle fit, night cloud volume, gusts rounded
# delta, lastUpdatedMillis freshness (locked icon untouched)
for pat in 'v4.76 compact H/L' 'detail.setEllipsize(null)' 'gustDiff=Math.round(gustKmh)-Math.round(windKmh)' '"Steady"' 'dp(60),dp(64)' 'calLp.setMargins(Math.max(0,headW-dp(64)),-dp(3),0,0)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.76 home: $pat"; exit 1; }
done
for pat in '0xFFABABAB' '0xFF808080' '0xFF686868' '0xFF545454' '0xFFDEDEDE,0xFFD2D2D2'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.76 premium: $pat"; exit 1; }
done
grep -qF 'lastUpdatedMillis advances only' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.76 weatherengine"; exit 1; }
echo "PASS v4.76 home four fixes present"

# v4.77 freshness caption removed entirely; auto-refresh kept,
# locked 3D calendar icon untouched
for pat in 'Updated just now' 'freshnessText' 'freshCap' 'freshTick' 'Updated '; do
  if grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java; then echo "FAIL v4.77 caption back: $pat"; exit 1; fi
done
for pat in 'autoRefreshIfStale()' 'registerDefaultNetworkCallback' 'v4.77 freshness caption removed' 'dp(60),dp(64)' 'calLp.setMargins(Math.max(0,headW-dp(64)),-dp(3),0,0)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.77 home: $pat"; exit 1; }
done
grep -qF 'lastUpdatedMillis advances only' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.77 lastUpdated internal gone"; exit 1; }
echo "PASS v4.77 freshness caption removed, auto-refresh kept"

# v4.78 Calendar 10/10 pass items 11-19 + squircle/Bangla
for pat in '2026-10-22' 'Hill Districts only' 'Eid-ul-Azha holiday & Buddha Purnima' 'holidayType' 'moonDependent' 'Bangla Academy'; do
  grep -qF "$pat" android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.78 bdcal: $pat"; exit 1; }
done
for pat in 'CORAL=0xFFE05B5B' 'fixed 6 rows' 'mini weekday header' 'type badge' 'muted OFF, coral ON' 'search tap = exact date Day view' 'squircle outline' 'dp(48),dp(48)' 'one consistent English Bangla format'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.78 calendar: $pat"; exit 1; }
done
echo "PASS v4.78 calendar 10/10 pass present"

# v4.79 Calendar remaining fixes
for pat in 'flat #0A0A0A/#222222 timeline' 'autoScrollNow' 'Now line' 'column separator' 'all-day holiday row' 'Dec 2026' '<Today> bar all views' 'consistent squircle' 'Save tick dim/disabled' 'duplicate Day plus removed' 'weekend holiday crisp' 'banglaRange(jan,dec,false)' 'hidden x when empty' 'upcoming-first when empty' 'moon footnote whenever'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.79 calendar: $pat"; exit 1; }
done
echo "PASS v4.79 calendar remaining present"

# v4.80 pinned headers, inner timeline scroll, Week grid
for pat in 'pinned Day header' 'pinned Week strip' 'pinned all-day holiday row' 'pinned holiday banner' 'auto-scroll ONLY inner timeline' 'Week 7-day vertical column separators' 'agendaCard(agendaDay)' 'regional bar softer' 'outer never scrolled by timeline'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.80 calendar: $pat"; exit 1; }
done
echo "PASS v4.80 calendar pinned headers present"

# v4.81 Calendar master pass 1-19
for pat in 'week contains today' 'banglaRange(f,l,false)' 'only today/current week jumps to now' 'right of hour labels' 'subtle today band' 'regional muted' 'leading icon, no chevron' 'flat matte toggle' 'drag handle 36x4' 'selected check' 'contextual title' 'squircle rule' '1-minute precision' 'auto-scroll columns to selected' 'New important day' 'Week: every day in its column' 'Now only current week/day' 'Test alarm' 'for(int h=0;h<24;h++)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.81 calendar: $pat"; exit 1; }
done
if grep -qE 'DatePickerDialog|TimePickerDialog|AlertDialog' android/src/com/asif/abohawa/CalendarActivity.java; then echo "FAIL v4.81 material dialog"; exit 1; fi
echo "PASS v4.81 calendar master pass present"

# v4.83 grey-white legend shades + exact 13sp/6dp subtitle, no Updated label
for pat in 'Pill legend shades = ring tick colours' '"#3A3A3A","#5A5A5A","#828282","#B03A2E"' 'exact 13sp subtitle' 'exact 6dp each side, degree full visible' 'setAutoSizeTextTypeUniformWithConfiguration(10,13,1'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.83 home: $pat"; exit 1; }
done
echo "PASS v4.83 home grey-white legend + 13sp subtitle present"

# v4.84 Calendar finishing tweaks
for pat in 'menu offset +18dp below dots like homepage' 'lp.y=dp(124)' 'Now dot unclipped oval' 'Now dot never clipped' 'holiday full #E05B5B no Fri/Sat dim' 'zero opacity dimming on holidays' 'Regional badge keeps its label; bar coral'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.84 calendar: $pat"; exit 1; }
done
grep -qF 'return "Regional"' android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.84 regional badge"; exit 1; }
echo "PASS v4.84 calendar finishing tweaks present"

# v4.85 Calendar exact 5 bugs
for pat in 'subtle dim only, calendar visible behind' 'lp.dimAmount=0.18f' 'banglaRange(f,l,false)' 'agendaDay' 'banglaRange(ws,we,true)' 'regional clearly muted, not #E05B5B' 'hollow ring, muted' 'Now only current week/day'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.85 calendar: $pat"; exit 1; }
done
grep -qF 'Regional even if server name drops the suffix' android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.85 regional"; exit 1; }
echo "PASS v4.85 calendar exact 5 bugs present"

# v4.86 Calendar menu below dots + 8 AM label unclipped
for pat in 'lp.y=dp(124)' 'menu offset +18dp below dots like homepage' '8 AM label fully visible, not clipped' 'int y=dp(6+Math.max(0,mins-60)*56/60f)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.86 calendar: $pat"; exit 1; }
done
echo "PASS v4.86 calendar menu below dots + 8 AM label present"

# v4.87 Calendar today+holiday titanium ash cell
for pat in 'brushed dark titanium ash gloss' 'layered white paper border (was red)' 'selected/today holiday number normal white, normal 23sp size' 'Bangla small normal white' 'exact middle of the box' '0xFF5C5C5C,0xFF383838,0xFF2B2B2B,0xFF454545'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.87 calendar: $pat"; exit 1; }
done
echo "PASS v4.87 calendar titanium ash today-holiday cell present"

# v4.88 Calendar titanium on ALL selected holiday/off days
for pat in 'ALL selected holiday/off days (click 16, 25,' 'titaniumHolidayBg()' 'titaniumHolidayBg()' 'selected/today holiday titanium' 'selected holiday titanium'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.88 calendar: $pat"; exit 1; }
done
echo "PASS v4.88 calendar titanium all selected holidays present"

# v4.89 Tomorrow scroll/popup, Fog same, graph label, extra texts gone
for pat in 'boolean panelOpen=visiblePanel()!=null;' 'fast fling up in Tomorrow never triggers' 'homepage only' 'daily Fog (45/48) stays Fog' 'label clear above line' 'y-dpf(14)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.89 main: $pat"; exit 1; }
done
if grep -rqF 'Subject to moon sighting' android/src/; then echo "FAIL v4.89 moon text remains"; exit 1; fi
if grep -rqF 'BD Gazette' android/src/; then echo "FAIL v4.89 gazette remains"; exit 1; fi
echo "PASS v4.89 tomorrow scroll popup fog graph extra-texts present"

# v4.90 moon shrink + Test/Safe big texts tap expand default hidden
for pat in 'moon text shrink, never ellipsis' 'moon.setMaxLines(1);' 'moon.setEllipsize(null);' 'fixed height for autosize' 'detailToggle("Emergency details"' 'detailToggle("Server push details"' 'detailToggle("Outage details"' 'detailToggle("Server details"' 'v4.90 default hidden' 'tap expands, tap again collapses'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.90 main: $pat"; exit 1; }
done
echo "PASS v4.90 moon shrink tap-details present"


# v4.92 phase2: Week/Day overlap lanes, tombstone merge sync,
# feasible touch targets, reminder catch-up/occurrence.
for pat in 'v4.92 overlap lanes' 'visualEndMin' 'subLane' 'subCount' 'expandTouch' 'MultiTouchDelegate' 'applyExpandTouch'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.92 calendar: $pat"; exit 1; }
done
for pat in 'tombstoneWins' 'mergeCalendar' 'prepareSave' 'eventTombstones' 'catch-up' '"occurrence"'; do
  grep -qF "$pat" android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.92 bdcal: $pat"; exit 1; }
done
for pat in 'cleanTombstones' 'mergeCalendarSets' 'tombstone wins' 'full event fields preserved' 'calendarPersistSent' 'auth before body' 'primaryPlaceId' 'monotonic stage'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.92 server: $pat"; exit 1; }
done
grep -qF 'expandTouch' android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.92 main touch"; exit 1; }
grep -qF 'untagged keep must not cancel itself' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.92 self-cancel"; exit 1; }
grep -qF 'pendingCompanions' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.92 cal dedupe"; exit 1; }
grep -qF 'full signer SET' android/src/com/asif/abohawa/UpdateManager.java || { echo "FAIL v4.92 signer set"; exit 1; }
grep -qF 'watchdogFirstAt' android/src/com/asif/abohawa/Scheduler.java || { echo "FAIL v4.92 watchdog rearm"; exit 1; }
grep -qF 'occurrence' android/src/com/asif/abohawa/CalendarReminderReceiver.java || { echo "FAIL v4.92 receiver"; exit 1; }
node --check server-push/worker/src/index.js || { echo "FAIL v4.92 worker syntax"; exit 1; }
node tests/calendar-merge-test.js || { echo "FAIL v4.92 calendar merge test"; exit 1; }
echo "PASS v4.92 overlap tombstone touch catch-up present"

# v4.93 phase3: control dedupe set/same-type/refresh,
# calendar cap, dead-token CAS, watchdog OAuth cache,
# DirectSound/PendingAlerts double-buzz fixes.
for pat in 'controlSeenIds' 'controlSuppressPure' 'refreshControlSeen' 'recordControlBuzz' 'tokenDead' 'pendingCompanionType'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.93 push: $pat"; exit 1; }
done
for pat in 'controlSuppress' 'cancelNotification' 'recordControlBuzz'; do
  grep -qF "$pat" android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v4.93 listener: $pat"; exit 1; }
done
for pat in 'sameOwnerDuplicatePure' 'duplicate-owner-suppressed'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v4.93 sound: $pat"; exit 1; }
done
grep -qF 'flushDuplicatePure' android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v4.93 pending"; exit 1; }
for pat in 'fcmDeadTokenPure' 'clearDeadSyncToken' 'syncToken' 'tokenDeadHash'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.93 worker: $pat"; exit 1; }
  grep -qF "$pat" server-push/watchdog/src/index.js || { echo "FAIL v4.93 watchdog: $pat"; exit 1; }
done
for pat in 'tickSends < 4' 'subreqUsedInRun() < 24'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.93 calendar cap: $pat"; exit 1; }
done
for pat in 'cachedToken' 'getAccessToken' 'dead-token'; do
  grep -qF "$pat" server-push/watchdog/src/index.js || { echo "FAIL v4.93 watchdog oauth: $pat"; exit 1; }
done
if grep -qF 'due.slice(0, 20)' server-push/worker/src/index.js; then echo "FAIL v4.93 calendar 20 back"; exit 1; fi
for pat in 'fcmDeadToken_' 'deadTokenParked_' 'deadTokenHash'; do
  grep -qF "$pat" server-push/apps-script-watchdog/Code.gs || { echo "FAIL v4.93 appsscript: $pat"; exit 1; }
done
node --check server-push/worker/src/index.js || { echo "FAIL v4.93 worker syntax"; exit 1; }
node --check server-push/watchdog/src/index.js || { echo "FAIL v4.93 watchdog syntax"; exit 1; }
node tests/phase3-pure-test.mjs || { echo "FAIL v4.93 phase3 pure"; exit 1; }
echo "PASS v4.93 phase3 dedupe calendar dead-token oauth present"

# v4.94 phase4: rotation, PendingAlerts lock/queue, server fixes
for pat in 'nextTriggerPure' 'v4.94 phase4'; do
  grep -qF "$pat" android/src/com/asif/abohawa/Scheduler.java || { echo "FAIL v4.94 scheduler: $pat"; exit 1; }
done
for pat in 'onConfigurationChanged' 'resizeRadar' 'resizePanel' 'stopVolumeSync(); // v4.94'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java || { echo "FAIL v4.94 main rotation: $pat"; exit 1; }
done
for pat in 'onConfigurationChanged' 'suppressAutoScrollOnce' 'onSaveInstanceState' 'landscape: sheet taller'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarActivity.java || { echo "FAIL v4.94 cal rotation: $pat"; exit 1; }
done
for pat in 'flushLocal' 'Sev3 first' 'Recheck dedupe right before notify' 'duplicate arrival' 'prune expired first' 'evict' 'queueNonEmpty'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java || { echo "FAIL v4.94 pending: $pat"; exit 1; }
done
grep -qF 'localEventIds RMW under SHOW_LOCK, cap 64' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.94 localEventIds"; exit 1; }
grep -qF 'queue/dedupe reset under SHOW_LOCK' android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.94 reset lock"; exit 1; }
grep -qF 'excludeKey = occurrence that just fired' android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.94 phone reminder occurrence"; exit 1; }
grep -qF 'synchronized void markShown' android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.94 markShown lock"; exit 1; }
grep -qF 'calendarClaims' android/src/com/asif/abohawa/CalendarReminderReceiver.java || { echo "FAIL v4.94 receiver mark"; exit 1; }
grep -qF 'poison guard' android/src/com/asif/abohawa/UpdateManager.java || { echo "FAIL v4.94 update poison"; exit 1; }
grep -qF 'stopped mid-work' android/src/com/asif/abohawa/NetJobService.java || { echo "FAIL v4.94 netjob gen"; exit 1; }
grep -qF 'SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED' android/AndroidManifest.xml || { echo "FAIL v4.94 manifest exact alarm"; exit 1; }
for pat in 'was undefined var: journal always failed' 'choose occurrence by REMINDER time' 'calendar-tick-lock' 'reserve 1 of 4 slots' 'write ledger under BOTH' 'daily pending-test cap' 'CAS claim before wake' 'Release alertedAt (keep the fail count)'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.94 worker: $pat"; exit 1; }
done
for pat in 'auth before body (match main worker)' 'dead-token marker only'; do
  grep -qF "$pat" server-push/watchdog/src/index.js || { echo "FAIL v4.94 watchdog: $pat"; exit 1; }
done
if grep -qF '"x-app-secret": header' server-push/worker/src/index.js; then echo "FAIL v4.94 header bug back"; exit 1; fi
node --check server-push/worker/src/index.js || { echo "FAIL v4.94 worker syntax"; exit 1; }
node --check server-push/watchdog/src/index.js || { echo "FAIL v4.94 watchdog syntax"; exit 1; }
echo "PASS v4.94 phase4 rotation pending server present"

# v4.95 phase5: legacy delivered, calendar important/rearm,
# canonical ids, screen toggles, DirectSound, BdCalendar,
# WeatherEngine, update mirror, server marker/ack/cache.
grep -qF 'legacy delivered inheritance fix' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.95 legacy delivered"; exit 1; }
grep -qF 'if (delivered) ed.putString("serverAlertId", alertId);' android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.95 legacy slot"; exit 1; }
for pat in 'canonicalControlId' 'canonical dedupe id'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PushReceiver.java || { echo "FAIL v4.95 control canon: $pat"; exit 1; }
done
grep -qF 'canonicalControlId(sbn.getTag())' android/src/com/asif/abohawa/ListenerProbeService.java || { echo "FAIL v4.95 listener canon"; exit 1; }
for pat in 'calendarClaims' 'BdCalendar.rescheduleAll(ctx,eventKey)' 'static boolean notifyImportant'; do
  grep -qF "$pat" android/src/com/asif/abohawa/CalendarReminderReceiver.java || { echo "FAIL v4.95 cal receiver: $pat"; exit 1; }
done
for pat in 'canonicalShownKey' 'quarantine clear on validated save/restore' 'validatedEvents' 'sanitizeServerEvents' 'Capped response read' 'con.disconnect()' 'excludeKey = occurrence that just fired'; do
  grep -qF "$pat" android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.95 bdcal: $pat"; exit 1; }
done
grep -qF 'screenCheckAllowedPure' android/src/com/asif/abohawa/AlarmReceiver.java || { echo "FAIL v4.95 screen toggles"; exit 1; }
for pat in 'wakelock pending sev3' 'releaseWakeIfIdleLocked();' 'tone cache atomic' 'alert_tone_drip_v366.wav.tmp' 'f.length()==wav.length'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java || { echo "FAIL v4.95 directsound: $pat"; exit 1; }
done
for pat in 'place reset notify hash' 'lastNotifyHashes' 'expired route relevance' 'lightning 429 expiry' 'xweather429Expired'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java || { echo "FAIL v4.95 weather: $pat"; exit 1; }
done
for pat in 'invalid mirror fallback' 'mirrorUsablePure' 'SELF_CODE=259'; do
  grep -qF "$pat" android/src/com/asif/abohawa/UpdateManager.java || { echo "FAIL v4.95 update: $pat"; exit 1; }
done
for pat in 'watchdog marker lat/lon crash' 'syncLatLonPure' 'tokenless sync preserve dead marker' 'ack error return 503' 'cacheGetMany fallback' 'cacheOnlyGetRO'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.95 worker: $pat"; exit 1; }
done
grep -qF 'ack error return 503' server-push/watchdog/src/index.js || { echo "FAIL v4.95 watchdog ack"; exit 1; }
node --check server-push/worker/src/index.js || { echo "FAIL v4.95 worker syntax"; exit 1; }
node --check server-push/watchdog/src/index.js || { echo "FAIL v4.95 watchdog syntax"; exit 1; }
node tests/phase5-pure-test.mjs || { echo "FAIL v4.95 phase5 pure"; exit 1; }
echo "PASS v4.95 phase5 fixes present"

# v4.96 phase6 final audit sweep
grep -qF EnqueueResult android/src/com/asif/abohawa/PendingAlerts.java || { echo FAIL-v496-pending; exit 1; }
grep -qF normalizeControlTs android/src/com/asif/abohawa/PushReceiver.java || { echo FAIL-v496-push; exit 1; }
grep -qF sanitizeServerEvents android/src/com/asif/abohawa/BdCalendar.java || { echo FAIL-v496-bdcal; exit 1; }
grep -qF transitionDelivered server-push/watchdog/src/index.js || { echo FAIL-v496-watchdog; exit 1; }
grep -qF USE_FULL_SCREEN_INTENT android/AndroidManifest.xml || { echo FAIL-v496-manifest; exit 1; }
echo PASS-v496-phase6

# v4.97 deferred: calendar tz migration + holiday deletion
for pat in 'migrateEvent' 'eventDateKey' 'zonedMillis' 'allHolidays' 'serverHolidayDeleted' 'applyHolidayDeletions'; do
  grep -qF "$pat" android/src/com/asif/abohawa/BdCalendar.java || { echo "FAIL v4.97 bdcal: $pat"; exit 1; }
done
for pat in 'mergedHolidays' 'holidayDeleted' 'zonedToUtc' 'dateKeyInTz'; do
  grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v4.97 worker: $pat"; exit 1; }
done
node tests/phase7-pure-test.mjs || { echo "FAIL v4.97 phase7 pure"; exit 1; }
echo PASS-v497-deferred

# v4.99 rain ring: whole graph rotates 180s, original alpha 14/26,
# no v4.98 brightening, no ringDeg=0 freeze, angle survives rebuild
for pat in 'setDuration(180000)' 'sheenDeg=(ringDeg*3f)%360f' \
           '-90+ringDeg+i*6.0' 'cv.rotate(ringDeg,mx,my)' \
           'cv.rotate(ringDeg,dx,dy)' 'lastRingDeg' 'rotationWanted'; do
  grep -qF -- "$pat" android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.99 ring: $pat"; exit 1; }
done
grep -qF 'p.setColor(Color.WHITE); p.setAlpha(14);' android/src/com/asif/abohawa/PremiumViews.java || { echo "FAIL v4.99 ring alpha14"; exit 1; }
if grep -qF 'ringDeg=0f; // sheen rotates' android/src/com/asif/abohawa/PremiumViews.java; then echo "FAIL v4.99 ring frozen"; exit 1; fi
echo PASS-v499-ring-rotation

# v5.00 all-39 audit fix regression guards
grep -qF 'mm15>=1.00' android/src/com/asif/abohawa/PremiumViews.java || grep -qF '>=1.0' android/src/com/asif/abohawa/PremiumViews.java || { echo FAIL-v500-redtick; exit 1; }
node tests/audit-server-data-test.mjs || { echo FAIL-v500-serverdata; exit 1; }
node --check server-push/worker/src/index.js || { echo FAIL-v500-worker; exit 1; }
node --check server-push/watchdog/src/index.js || { echo FAIL-v500-watchdog; exit 1; }
echo PASS-v500-all39-audit

# v5.01 all-20 audit fix regression guards
for pat in 'preStopEntryPure' 'emergStopAt'; do grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java android/src/com/asif/abohawa/EmergencyCoordinator.java || { echo "FAIL v501 stop: $pat"; exit 1; }; done
grep -qF 'anyCiphertext(pr)) throw e' android/src/com/asif/abohawa/SecretStore.java || { echo FAIL-v501-secretstore; exit 1; }
grep -qF 'checkPendingCompanions' android/src/com/asif/abohawa/PushReceiver.java || { echo FAIL-v501-companion; exit 1; }
grep -qF 'isThunder(int c){return c>=95;}' android/src/com/asif/abohawa/WeatherEngine.java || { echo FAIL-v501-thunder; exit 1; }
grep -qF 'getWidth()*0.25f' android/src/com/asif/abohawa/MainActivity.java || { echo FAIL-v501-radarpan; exit 1; }
grep -qF 'applyExpandTouch' android/src/com/asif/abohawa/MainActivity.java || { echo FAIL-v501-touch-main; exit 1; }
grep -qF 'applyExpandTouch' android/src/com/asif/abohawa/CalendarActivity.java || { echo FAIL-v501-touch-cal; exit 1; }
grep -qF 'compactRange(s,en)' android/src/com/asif/abohawa/CalendarActivity.java || { echo FAIL-v501-weektime; exit 1; }
for pat in 'degraded:route-fetch-failed' 'calendarDownloadPage' 'eventsNextAfterId' 'calendarFcmText' 'calParkAt' 'if (k < 0) k = 0'; do grep -qF "$pat" server-push/worker/src/index.js || { echo "FAIL v501 worker: $pat"; exit 1; }; done
if grep -qF 'if (k < 1) k = 1' server-push/worker/src/index.js; then echo FAIL-v501-first-occurrence; exit 1; fi
for pat in 'DEAD_TOKEN_TTL_MS' 'deadTokenParkActive_' 'deadTokenAt'; do grep -qF "$pat" server-push/apps-script-watchdog/Code.gs || { echo "FAIL v501 codegs: $pat"; exit 1; }; done
grep -qF 'downloadAfterId' android/src/com/asif/abohawa/BdCalendar.java || { echo FAIL-v501-chunkdl; exit 1; }
node tests/phase3-pure-test.mjs >/dev/null || { echo FAIL-v501-phase3; exit 1; }
echo PASS-v501-all20-audit

# v5.02 glue guards: deferred manual popup, negative
# calendar cursor/id, holiday name-hash dedupe.
grep -qF 'manualPlayWaitingPopup' android/src/com/asif/abohawa/MainActivity.java || { echo FAIL-v502-manual-deferred; exit 1; }
grep -qF 'Waiting - another sound is playing' android/src/com/asif/abohawa/MainActivity.java || { echo FAIL-v502-waiting-text; exit 1; }
grep -qF 'after==0||page.length()==0' android/src/com/asif/abohawa/BdCalendar.java || { echo FAIL-v502-neg-cursor; exit 1; }
if grep -qF 'if(after<=0' android/src/com/asif/abohawa/BdCalendar.java; then echo FAIL-v502-neg-cursor-reject; exit 1; fi
grep -qF 'holidayNameHash(name)' android/src/com/asif/abohawa/BdCalendar.java || { echo FAIL-v502-holiday-hash-phone; exit 1; }
grep -qF 'const eventKey = hday.sentKey;' server-push/worker/src/index.js || { echo FAIL-v502-holiday-hash-server; exit 1; }
echo PASS-v502-glue

# Step 2 UPDATE/CANCEL/all-clear wiring.
for pat in 'step2Decision' 'cancelEventTray' 'activeEvents' \
           'cancelledEvents' 'update-silent' 'step2LocalSweep'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL step2 engine: $pat"; exit 1; }
done
for pat in '"cancel".equals(step2Action)' 'step2Update' \
           'eventCancelled'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PushReceiver.java \
    || { echo "FAIL step2 push: $pat"; exit 1; }
done
for pat in 'removePendingByEvent' 'action' \
           'replaces the original'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java \
    || { echo "FAIL step2 pending: $pat"; exit 1; }
done
for pat in 'step2Decision' 'step2Sweep' 'sendCancelPush' \
           'sendUpdatePush' 'activePut' 'bmdIsUpdate' \
           'action: "update"' 'action: "cancel"' \
           'activeList' 'dataOnly: true' 'dataOnly: isUpdate' \
           'unknown' 'exceptEventId'; do
  grep -qF "$pat" server-push/worker/src/index.js \
    || { echo "FAIL step2 server: $pat"; exit 1; }
done
for pat in 'Synthetic Step 2 alert test' \
           'Synthetic Step 2 update test' \
           'Synthetic Step 2 cancel test'; do
  grep -qF "$pat" android/src/com/asif/abohawa/MainActivity.java \
    || { echo "FAIL step2 synthetic: $pat"; exit 1; }
done
node --check server-push/worker/src/index.js \
  || { echo "FAIL step2 worker syntax"; exit 1; }
echo "PASS step2 update cancel all-clear present"

# Gemini audit fixes wiring.
for pat in 'step2CancelLocalAllowed' 'step2UpdateAction' \
           'tafResponseOk' '.place(meta.placeId)'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL gemini engine: $pat"; exit 1; }
done
for pat in 'prevAlertId TEXT' 'scopeKind TEXT' \
           'replaceEvent' 'alertId: cancelId' \
           'polled/none' 'scopeKind: "dual"' \
           'scopeKind: "primary"' 'fogCode'; do
  grep -qF "$pat" server-push/worker/src/index.js \
    || { echo "FAIL gemini server: $pat"; exit 1; }
done
grep -qF 'isCancelActionPure(fetchAction)' \
  android/src/com/asif/abohawa/PendingAlerts.java \
  || { echo "FAIL gemini fetch all_clear"; exit 1; }
if grep -qF 'alertId: active.alertId || "",' \
    server-push/worker/src/index.js; then
  echo "FAIL gemini cancel alertId old"; exit 1; fi
echo "PASS gemini audit fixes present"

# Audit remainder: AQI/lightning unknown, expired replace,
# no-slot double buzz, server pure tests.
for pat in 'step2AqiKnown' 'step2LightningKnown' \
           'pendingRowLive' 'throttled:none' \
           'unknown.add("aqi")'; do
  grep -qF "$pat" server-push/worker/src/index.js \
    || { echo "FAIL audit2 server: $pat"; exit 1; }
done
for pat in 'step2AqiKnown' 'alreadyBuzzed'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || grep -qF "$pat" android/src/com/asif/abohawa/PushReceiver.java \
    || { echo "FAIL audit2 app: $pat"; exit 1; }
done
node tests/step2-pure-test.mjs \
  || { echo "FAIL audit2 step2 pure"; exit 1; }
echo "PASS audit remainder fixes present"

# Step 3: copy polish + quiet info channel, Calendar
# never quiet, Step 2 update-silent channel untouched.
for pat in 'polishBodyPure' 'quietInfoPure' \
           'weather_info_quiet_v1' 'ensureQuietChannel'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL step3 app: $pat"; exit 1; }
done
for pat in 'polishBody' 'quietInfoPure' \
           'weather_info_quiet_v1'; do
  grep -qF "$pat" server-push/worker/src/index.js \
    || { echo "FAIL step3 server: $pat"; exit 1; }
done
grep -qF 'WeatherEngine.ensureQuietChannel(this)' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL step3 quiet startup"; exit 1; }
grep -qF 'channelForPure(quiet,emerg)' \
  android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL step3 quiet ternary"; exit 1; }
node tests/step3-pure-test.mjs \
  || { echo "FAIL step3 pure"; exit 1; }
echo "PASS step3 copy quiet present"
node tests/audit-server-v501-test.mjs \
  || { echo "FAIL audit v501 server"; exit 1; }
echo "PASS audit v501 server present"


# Step 2 server remainder wiring.
for pat in 'effectiveReplace' 'step2PrevAqi' \
           'step2FogVisKnown' 'step2TafKnown' \
           'activeKeepEpisodes' 'identifier: v.identifier' \
           'cancelBmdRefs(v.references)' \
           'sources.route = "expired"'; do
  grep -qF "$pat" server-push/worker/src/index.js \
    || { echo "FAIL step2 server remainder: $pat"; exit 1; }
done
echo "PASS step2 server remainder present"

# Blocker: AQI crossing needs a known prev (never -1),
# overlap supersede keeps higher-sev local slot/queue.
[ "$(grep -cF 'prevAqi !== -1 && prevAqi <= 150' \
    server-push/worker/src/index.js)" = "2" ] \
  || { echo "FAIL blocker aqi prev guard"; exit 1; }
grep -qF 'step2OverlapDropPure' \
  android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL blocker overlap sev guard"; exit 1; }
grep -qF 'hasQueuedHigherSev' \
  android/src/com/asif/abohawa/PendingAlerts.java \
  || { echo "FAIL blocker queued sev guard"; exit 1; }
echo "PASS blocker aqi/overlap sev guards present"

# Defer batch: deferred sound sev cap, tombstone reuse,
# merge action, adopt sev/tag, hc0 null, prevId length,
# sev1 cancel/update repush, orphan scopes, BMD dead link.
for pat in 'stopIfOwnerCapped' 'cancelDeferredLocked'; do
  grep -qF "$pat" android/src/com/asif/abohawa/DirectSound.java \
    || { echo "FAIL defer sound: $pat"; exit 1; }
done
for pat in 'tombstoneReuseRefreshPure' 'mergeActionPure' \
           'entryDeferred'; do
  grep -qF "$pat" android/src/com/asif/abohawa/PendingAlerts.java \
    || { echo "FAIL defer pending: $pat"; exit 1; }
done
for pat in 'adoptHazardPure' 'hc0!=null'; do
  grep -qF "$pat" android/src/com/asif/abohawa/WeatherEngine.java \
    || { echo "FAIL defer engine: $pat"; exit 1; }
done
grep -qF 'prevId.length()>0' \
  android/src/com/asif/abohawa/PushReceiver.java \
  || { echo "FAIL defer prevId length"; exit 1; }
for pat in 'cleanupOrphanScopes' 'activeListStrict' \
           'bmdRefEvents'; do
  grep -qF "$pat" server-push/worker/src/index.js \
    || { echo "FAIL defer server: $pat"; exit 1; }
done
echo "PASS defer guards present"

# Step 2 synthetic test: each alert press is a new
# episode id (a fixed id is tombstone-blocked for 6h
# after cancel, so the button silently posted nothing).
grep -qF 'step2TestEventId' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL step2 test episode id"; exit 1; }
grep -qF 'step2TestSeq' \
  android/src/com/asif/abohawa/MainActivity.java \
  || { echo "FAIL step2 test unique episode"; exit 1; }
grep -qF 'eventId.startsWith("control:")' \
  android/src/com/asif/abohawa/WeatherEngine.java \
  || { echo "FAIL step2 sweep skips control"; exit 1; }
echo "PASS step2 test episode guards present"

node tests/temp-gate-test.mjs || { echo "FAIL temp gate"; exit 1; }
# Fog/cloudy weighted evidence: JS + Java shared vectors
# (Java driver compiled inside the test).
node tests/fog-sky-test.mjs || { echo "FAIL fog sky"; exit 1; }
echo ALL_SELFCHECKS_OK
