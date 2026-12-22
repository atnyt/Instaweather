# Instaweather

Asif's personal weather-alert app for Huawei Mate 60 Pro Plus, HarmonyOS 7, Bangladesh.
Current version: 3.85 (see `version.json` for the live published version)

## What it does

- One main location. Turn location on once, the place is saved; after that updates come from the internet for the saved place even with location off.
- If location is on in a new place (moved more than 2 km), the app switches to that place automatically.
- Notification only on sudden change: rain starting/stopping, thunderstorm, heavy rain, temperature change 3C or more, extreme heat, strong gusts, dense fog, unhealthy air (AQI crossing 150/200), route and departure-route emergency. Always sound + popup, never silent, no routine summary.
- Samsung pure black-white premium UI, pure AMOLED black. Graph: 60 ticks = next 60 minutes rain, "Rain" inside the NOW tick, water-drop marker, emergency ticks premium red.
- Search/Route page (Apple glassy), Salat panel (Aladhan, Karachi/Hanafi, start + safe end), Settings with Self-test, Safe (Rainbow key), Update.

## Data and accuracy

- 9-model Open-Meteo blend: ECMWF IFS, ECMWF AIFS, GFS, ICON, JMA, UKMO, MeteoFrance, GEM, CMA GRAPES. Median temperature, trimmed-mean cloud cover.
- Rainbow nowcast (1 km, 1-minute rain, key entered in-app only, never in this repo) with Open-Meteo fallback. Quota is partitioned and enforced in-app before fetching: Rainbow app share 4,500/month (server 5,000, total under the 10,000 free limit); WeatherAPI/OpenWeather/Google/Xweather/Open-Meteo calls are counted per call (each of the 9 blend models separately) against monthly caps, with cached/other-source fallback when a cap is reached.
- RainViewer radar freshness check lowers the rain-alert threshold when radar is fresh.
- Nearest METAR station observation helps sky status. Fog only when visibility is under 1 km (FG); BR is mist, not fog. Fog/Cloudy status holds 30 minutes so it does not flip back and forth; big changes (rain/storm) apply at once.
- Server push is the instant alert path; local checks are the backup. Alarm chain + listener off-screen check adapt to risk and battery: thunderstorm risk 90 seconds, rain risk 3 minutes, calm 5 minutes, low battery longer (calm 10 minutes); an open emergency window keeps 3 minutes. Exact alarm + backup watchdog, restarts after reboot.
- Net returns: auto refresh with retry after 5/15/30 seconds. Location turned on: place updates automatically. Stale data refreshes on open. Pull refresh shows saved-place weather first, location updates behind.

## Versions

### android/ — APK version (main, in use)
Runs on HarmonyOS 7 through the Android container. Install `instaweather.apk`; same package updates in place. Auto-update from this repo's `version.json` + `releases/instaweather.apk.b64`.

### harmonyos/ — Native ArkTS version (early)
Basic weather screen, location, manual refresh, test notification, ~2-hour WorkScheduler. Not signed/installable without Huawei developer signing (AppGallery Connect debug certificate/profile + registered device). Native background checks are system-limited to about every 2 hours; instant alerts would need Push Kit server push.

## Huawei setup (once)

1. Allow notifications, Gentle notifications off.
2. Settings > Battery > App launch > Instaweather: manual, Auto-launch + Secondary launch + Run in background on.
3. Battery unrestricted, exact alarm allowed.
4. Do not swipe the app away from recents.

## Honest limits

- No free local minute-by-minute rain radar for Bangladesh; exact rain-start minute cannot be promised 100%.
- Cloud/fog is model + nearest-station estimate and can differ from the sky you see.
- Background running in the Android container cannot be guaranteed over long periods; Huawei may kill it.
- Debug-signed for personal use, not Play Store.

## Build

`android/build.sh` (JDK 17, Android SDK build-tools 34). The build fails immediately if `android/debug.keystore` is missing; it never generates a new one (see below).

## Signing key backup (important)

The APK is signed with `android/debug.keystore`. That file is gitignored and is **never** in this repo. If it is lost, no new version can install over the app on the phone (different signer = update refused; the app would have to be uninstalled and all Safe keys re-entered). A backup copy is kept outside the repo at `~/workspace/Instaweather-keystore-backup/debug.keystore` in the Muse workspace. Keep that copy safe and private; do not share it or commit it. On a fresh clone, restore it to `android/debug.keystore` before building: `build.sh` refuses to build without it and will not auto-create a replacement, because a new keystore would sign with a different signer and could not update the installed app.
