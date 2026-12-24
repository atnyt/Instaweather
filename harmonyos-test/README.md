# Instaweather Native Test (small, not the full app)

Bundle: `com.asif.abohawa.test` — separate from the Android app
`com.asif.abohawa`, so both can live on the phone together.

Purpose: measure, on Asif's Mate 60 Pro Plus (HarmonyOS 7), whether a
native app can wake and alert after remove + screen lock, after the
Android container test failed (v3.53, heartbeat 526s old, scheduled
alert and expedited job never fired).

## What it tests

1. Home-screen widget (`EntryFormAbility`): `setFormNextRefreshTime`
   5-minute chain. Official limits: minimum 5 minutes, maximum 50
   periodic updates per widget per day, widget process cleared after
   10 seconds of inactivity. Each wake logs time/gap/battery, does a
   quick Open-Meteo fetch (Munshiganj 23.5596, 90.5268, 4s timeouts),
   tries a notification with sound, updates the card, re-arms.
   Whether notification publish is allowed from the widget callback
   is unproven until the phone test; the log records ok/FAILED.
2. Reminder Agent scheduled alert (+3 min from Start test): system
   shows preset content even if the app process is gone. Limit: max
   30 valid reminders for a regular app; app-category control may
   apply. It cannot fetch weather at fire time.
3. Continuous task: NOT requested. No honest type exists for weather
   polling — dataTransfer needs real transfer with progress updates,
   location needs real fixes, taskKeeping needs ACL permission
   `ohos.permission.KEEP_BACKGROUND_RUNNING_SYSTEM` on phones.
   Declaring a mismatched type can get the app suspended.

## Signing / install (blocked here, needs Asif + a computer)

This environment has no DevEco Studio, hvigor, ohpm, or HarmonyOS SDK,
so no HAP could be built or signed here. Only signed HAP files install
on a real device.

Route, in order:

1. Do NOT give any Huawei ID/password/OTP in chat. Do not change the
   phone's Huawei ID region and do not create a fake Chinese-region
   ID. If signing is needed, use the Huawei ID already logged in on
   the phone; developer registration, if required, goes through the
   global/overseas AppGallery Connect portal for Bangladesh.
2. On a computer: install DevEco Studio, open this
   `harmonyos-test` folder, connect the phone by USB.
3. File > Project Structure > Project > Signing Configs >
   Automatically generate signature, sign in with that same Huawei ID
   in DevEco Studio itself. Connected-device info is written into
   the debug certificate/profile automatically. (Newer DevEco:
   automatic signing for an app associated with a registered app is
   available in all countries/regions; ACL permissions remain
   mainland-only, and this test needs no ACL permission.)
4. Run/install the debug HAP on the phone from DevEco Studio.
   Manual alternative: generate .p12 keystore + .csr, request debug
   .cer and debug .p7b profile in AppGallery Connect after
   registering the device UDID, then configure signing manually.
   Never share the keystore password or private key.

## Phone test steps (after install)

1. Open Instaweather Test, tap Start test, allow notifications.
2. Add the Instaweather Test widget to the home screen.
3. Remove the app from recents, lock the screen, do not touch.
4. At +3 min: did the reminder alert sound come while locked?
5. At +5 min and later: did widget wake notifications come?
6. After 15-30 min, open the app, tap Refresh log, screenshot it.
   Pass needs: wake gaps near 5 min, weather ok, notification ok,
   sound heard while locked. Anything FAILED in the log is the truth.

## Limits

- Widget: 5-min floor, 50 wakes/day (about 4 hours at 5-min pace),
  10-second process life, widget must stay on home screen.
- Reminder: preset content only, category control possible.
- No guarantee of all-night survival; this measures one bounded run.
- Debug-signed HAP installs only on registered device(s); public
  release would need release signing + AppGallery review.
