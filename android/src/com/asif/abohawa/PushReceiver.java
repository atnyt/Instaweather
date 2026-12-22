package com.asif.abohawa;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Server push (v3.36): direct FCM registration through the Google
// services already on the phone (microG/container), no extra library
// or app, no API key in source. The token lives only in this phone's
// private prefs and is sent only to the user's own push server
// (HTTPS, header x-app-secret + body) so the server knows where to
// alert. Never log it, never send it to chat/GitHub. Sender ID is
// the Firebase project number (config, not a secret).
//
// v3.36 sync + dedupe:
// - Silent data push type=loc: reply with last known location
//   (permission + location on, fresh fix), else the saved place.
//   No notification is shown.
// - POST /sync also on app open, place change and token ready.
// - Server alert push carries alertId + type: stored in prefs, and
//   a local alert of the same type within 2 hours is suppressed
//   (WeatherEngine checks serverAlert_<key>). If the server sends
//   nothing, local alerts still fire: they are the backup.
public class PushReceiver extends BroadcastReceiver {
    public static final String SENDER_ID = "177175403292";
    public static final String CHANNEL = "alerts";
    public static final String SYNC_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/sync";
    // Control-push ack endpoints (both servers): the device
    // confirms receipt of a data-only server_down/server_ok so
    // the sender stops resending. Same auth as /sync:
    // header x-app-secret = fcmToken, JSON {controlId,type,ts}.
    public static final String ACK_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/ack";
    public static final String WATCHDOG_ACK_URL =
        "https://instaweather-watchdog.pallobhasan62.workers.dev/ack";
    static final long SERVER_DEDUPE_MS = 2*3600*1000L;
    static final long SYNC_THROTTLE_MS = 10*60*1000L;

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Server alerts", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Sound + popup alerts from the Instaweather server");
                ch.setSound(RingtoneManager.getDefaultUri(
                        RingtoneManager.TYPE_NOTIFICATION),
                    new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0, 250, 120, 250});
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    // Ask Google services on the phone for a push token.
    // Result arrives in onReceive (REGISTRATION).
    public static void register(Context ctx) {
        try {
            ensureChannel(ctx);
            Intent intent = new Intent("com.google.android.c2dm.intent.REGISTER");
            intent.setPackage("com.google.android.gms");
            PendingIntent app = PendingIntent.getBroadcast(ctx, 0,
                new Intent().setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_IMMUTABLE);
            intent.putExtra("app", app);
            // Full legacy registration extras (microG/GMS): v3.34
            // sent only "sender" and got SERVICE_NOT_AVAILABLE.
            // scope/subscription/subtype must all carry the sender
            // ID, exactly as the Firebase/GCM client libraries do.
            intent.putExtra("scope", "GCM");
            intent.putExtra("sender", SENDER_ID);
            intent.putExtra("subscription", SENDER_ID);
            intent.putExtra("subtype", SENDER_ID);
            intent.putExtra("X-subscription", SENDER_ID);
            intent.putExtra("X-subtype", SENDER_ID);
            ctx.startService(intent);
            prefs(ctx).edit().putLong("fcmRegisterAt",
                System.currentTimeMillis()).apply();
        } catch (Exception e) {
            prefs(ctx).edit().putString("fcmError",
                "no Google services: " + e.getClass().getSimpleName()).apply();
        }
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    // ---- Pure helpers (unit-tested in tests/SelfCheck.java) ----

    // A server alert suppresses the same-type local alert for
    // 2 hours after it was received. Small clock skew (server
    // timestamp slightly ahead) still counts as just received.
    static boolean serverSuppresses(long serverAtMs, long nowMs) {
        if (serverAtMs <= 0) return false;
        long age = nowMs - serverAtMs;
        return age >= -5*60*1000L && age < SERVER_DEDUPE_MS;
    }

    static String normalizeServerType(String raw) {
        if (raw == null) return "";
        return raw.trim().toLowerCase(Locale.US)
            .replace('-', '_').replace(' ', '_');
    }

    // Server alert type -> local WeatherEngine alert keys it
    // replaces. Accepts both the local key names and plain names
    // (rain, thunder, fog...). Unknown type -> no local key, so
    // nothing is suppressed by guesswork.
    static String[] serverLocalKeys(String rawType) {
        String t = normalizeServerType(rawType);
        if (t.equals("lightning")) return new String[]{"lightning"};
        if (t.equals("thunder") || t.equals("thunderstorm"))
            return new String[]{"thunder"};
        if (t.equals("rain"))
            return new String[]{"rain_start", "rain_now", "heavy_rain"};
        if (t.equals("rain_soon") || t.equals("rain_start"))
            return new String[]{"rain_start"};
        if (t.equals("rain_now") || t.equals("rain_started"))
            return new String[]{"rain_now"};
        if (t.equals("rain_stop") || t.equals("rain_stopped"))
            return new String[]{"rain_stop"};
        if (t.equals("heavy_rain")) return new String[]{"heavy_rain"};
        if (t.equals("temp") || t.equals("temp_change")
                || t.equals("temperature"))
            return new String[]{"temp_change", "temp_swing"};
        if (t.equals("temp_swing")) return new String[]{"temp_swing"};
        if (t.equals("heat")) return new String[]{"heat"};
        if (t.equals("wind") || t.equals("gust")) return new String[]{"wind"};
        if (t.equals("fog")) return new String[]{"fog", "fog_taf"};
        if (t.equals("fog_taf")) return new String[]{"fog_taf"};
        if (t.equals("aqi") || t.equals("air")) return new String[]{"aqi"};
        if (t.equals("route_emergency"))
            return new String[]{"route_emergency"};
        if (t.equals("route_departure"))
            return new String[]{"route_departure"};
        return new String[0];
    }

    // alertId like "rain_start:1718..." / "rain-1718" -> type part.
    static String typeFromAlertId(String alertId) {
        if (alertId == null) return "";
        String id = alertId.trim();
        int cut = id.length();
        for (char c : new char[]{':', '-', '|', '/'}) {
            int i = id.indexOf(c);
            if (i > 0 && i < cut) cut = i;
        }
        // "rain_start_1718": trailing _<digits> is not part of type.
        String head = id.substring(0, cut);
        int u = head.lastIndexOf('_');
        if (u > 0 && head.substring(u + 1).matches("[0-9]+"))
            head = head.substring(0, u);
        return normalizeServerType(head);
    }

    static String syncBody(double lat, double lon, String token) {
        String t = token == null ? "" : token
            .replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"lat\":" + String.format(Locale.US, "%.6f", lat)
            + ",\"lon\":" + String.format(Locale.US, "%.6f", lon)
            + ",\"token\":\"" + t + "\"}";
    }

    static String ackBody(String controlId, String type, long ts) {
        String c = controlId == null ? "" : controlId
            .replace("\\", "\\\\").replace("\"", "\\\"");
        String t = type == null ? "" : type
            .replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"controlId\":\"" + c + "\",\"type\":\"" + t
            + "\",\"ts\":" + ts + "}";
    }

    // One ack POST. Failures are ignored by design (the sender
    // resends throttled until acked; a resend is deduped here
    // by controlId). Never throws, never logs the token.
    static void ackOnce(String url, String token, String body) {
        try {
            HttpURLConnection con = (HttpURLConnection)
                new URL(url).openConnection();
            try {
                con.setRequestMethod("POST");
                con.setConnectTimeout(4000);
                con.setReadTimeout(5000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("x-app-secret", token);
                byte[] bytes = body.getBytes("UTF-8");
                con.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = con.getOutputStream();
                out.write(bytes);
                out.close();
                int rc = con.getResponseCode();
                try {
                    java.io.InputStream in = rc >= 400
                        ? con.getErrorStream() : con.getInputStream();
                    if (in != null) { byte[] buf = new byte[1024];
                        while (in.read(buf) > 0) {} in.close(); }
                } catch (Exception ignored) {}
            } finally { con.disconnect(); }
        } catch (Exception ignored) {}
    }

    // Ack both servers in parallel under goAsync; finish only
    // when both attempts are done (success or failure).
    static void ackControlAsync(Context ctx, final PendingResult pending,
            String controlId, String type, long ts) {
        final String token = prefs(ctx).getString("fcmToken", "");
        if (token == null || token.length() == 0
                || controlId == null || controlId.length() == 0) {
            try { pending.finish(); } catch (Exception ignored) {}
            return;
        }
        final String body = ackBody(controlId, type, ts);
        final java.util.concurrent.atomic.AtomicInteger left =
            new java.util.concurrent.atomic.AtomicInteger(2);
        for (final String url : new String[]{ACK_URL, WATCHDOG_ACK_URL}) {
            new Thread(new Runnable() { public void run() {
                try { ackOnce(url, token, body); }
                finally {
                    if (left.decrementAndGet() == 0) {
                        try { pending.finish(); }
                        catch (Exception ignored) {}
                    }
                }
            }}).start();
        }
    }

    // Non-forced sync (app open) is throttled: same place and a
    // success within 10 minutes needs no new POST. A moved place
    // or a forced sync (place change / token / loc request) goes.
    static boolean syncDue(long nowMs, long lastOkMs, double lat,
            double lon, double lastLat, double lastLon, boolean force) {
        if (force) return true;
        if (lastOkMs <= 0) return true;
        if (Math.abs(lat - lastLat) > 0.001
                || Math.abs(lon - lastLon) > 0.001) return true;
        return nowMs - lastOkMs >= SYNC_THROTTLE_MS;
    }

    // ---- Location + /sync ----

    // Fresh last known location, only with permission and a
    // provider actually on. Stale (>30 min) or very rough
    // (>1 km) fixes are rejected: the saved place is safer.
    static double[] liveLastKnown(Context ctx) {
        try {
            if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) return null;
            LocationManager lm = (LocationManager)
                ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location best = null;
            String[] providers = {LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER};
            for (String prov : providers) {
                try {
                    if (!lm.isProviderEnabled(prov)) continue;
                    Location l = lm.getLastKnownLocation(prov);
                    if (l == null) continue;
                    long age = System.currentTimeMillis() - l.getTime();
                    if (age < 0 || age > 30*60*1000L) continue;
                    if (!l.hasAccuracy() || l.getAccuracy() > 1000) continue;
                    if (!WeatherEngine.validLatLon(
                            l.getLatitude(), l.getLongitude())) continue;
                    if (best == null || l.getTime() > best.getTime()) best = l;
                } catch (Exception e) {}
            }
            if (best == null) return null;
            return new double[]{best.getLatitude(), best.getLongitude()};
        } catch (Exception e) { return null; }
    }

    static double[] savedPlace(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (!pr.contains("lat") || !pr.contains("lon")) return null;
        double lat = pr.getFloat("lat", 0), lon = pr.getFloat("lon", 0);
        return WeatherEngine.validLatLon(lat, lon)
            ? new double[]{lat, lon} : null;
    }

    // One POST /sync. Returns true when the server has the current
    // place+token (including throttled no-op). Never throws, never
    // logs the token; failure is remembered for the next trigger.
    static boolean syncOnce(Context ctx, boolean force, boolean preferLive) {
        try {
            SharedPreferences pr = prefs(ctx);
            String token = pr.getString("fcmToken", "");
            if (token == null || token.length() == 0) return false;
            double[] coords = preferLive ? liveLastKnown(ctx) : null;
            if (coords == null) coords = savedPlace(ctx);
            if (coords == null) coords = liveLastKnown(ctx);
            if (coords == null) return false;
            // A rotated token must reach the server at once.
            if (pr.getInt("syncTokenHash", 0) != token.hashCode()) force = true;
            if (!syncDue(System.currentTimeMillis(),
                    pr.getLong("syncLastOkAt", 0), coords[0], coords[1],
                    pr.getFloat("syncLat", 0), pr.getFloat("syncLon", 0),
                    force)) return true;
            HttpURLConnection con = (HttpURLConnection)
                new URL(SYNC_URL).openConnection();
            try {
                con.setRequestMethod("POST");
                con.setConnectTimeout(6000);
                con.setReadTimeout(8000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("x-app-secret", token);
                byte[] body = syncBody(coords[0], coords[1], token)
                    .getBytes("UTF-8");
                con.setFixedLengthStreamingMode(body.length);
                OutputStream out = con.getOutputStream();
                out.write(body);
                out.close();
                int rc = con.getResponseCode();
                try {
                    java.io.InputStream in = rc >= 400
                        ? con.getErrorStream() : con.getInputStream();
                    if (in != null) { byte[] buf = new byte[1024];
                        while (in.read(buf) > 0) {} in.close(); }
                } catch (Exception ignored) {}
                if (rc >= 200 && rc < 300) {
                    pr.edit().putLong("syncLastOkAt",
                            System.currentTimeMillis())
                        .putFloat("syncLat", (float) coords[0])
                        .putFloat("syncLon", (float) coords[1])
                        .putInt("syncTokenHash", token.hashCode())
                        .remove("syncLastErr").apply();
                    return true;
                }
                pr.edit().putLong("syncLastErrAt", System.currentTimeMillis())
                    .putString("syncLastErr", "HTTP " + rc).apply();
                return false;
            } finally { con.disconnect(); }
        } catch (Exception e) {
            try {
                prefs(ctx).edit()
                    .putLong("syncLastErrAt", System.currentTimeMillis())
                    .putString("syncLastErr",
                        e.getClass().getSimpleName()).apply();
            } catch (Exception ignored) {}
            return false;
        }
    }

    private static boolean syncRunning = false;
    private static boolean syncPendingForce = false;
    private static boolean syncPendingLive = false;
    private static final List<Runnable> syncDone = new ArrayList<>();

    // Async sync with coalescing: triggers during a running sync
    // set pending flags and run once more after it, so a place
    // change mid-sync is never lost. onDone (may be null) runs on
    // the sync thread after the queue drains.
    public static void syncAsync(final Context ctx, boolean force,
            boolean preferLive, Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        synchronized (PushReceiver.class) {
            if (onDone != null) syncDone.add(onDone);
            if (syncRunning) {
                syncPendingForce |= force;
                syncPendingLive |= preferLive;
                return;
            }
            syncRunning = true;
        }
        final boolean f0 = force, l0 = preferLive;
        new Thread(new Runnable() { public void run() {
          try {
            boolean f = f0, l = l0;
            while (true) {
                syncOnce(app, f, l);
                List<Runnable> done;
                synchronized (PushReceiver.class) {
                    if (syncPendingForce || syncPendingLive) {
                        f = syncPendingForce; l = syncPendingLive;
                        syncPendingForce = false; syncPendingLive = false;
                        continue;
                    }
                    syncRunning = false;
                    done = new ArrayList<>(syncDone);
                    syncDone.clear();
                }
                for (Runnable r : done) {
                    try { r.run(); } catch (Exception ignored) {}
                }
                break;
            }
          } catch (Throwable t) {
            // Never wedge single-flight / goAsync callbacks.
            List<Runnable> done;
            synchronized (PushReceiver.class) {
                syncRunning = false; syncPendingForce = false;
                syncPendingLive = false;
                done = new ArrayList<>(syncDone); syncDone.clear();
            }
            for (Runnable r : done) {
                try { r.run(); } catch (Exception ignored) {}
            }
          }
        }}).start();
    }

    public static void syncAsync(Context ctx, boolean force,
            boolean preferLive) {
        syncAsync(ctx, force, preferLive, null);
    }

    @Override public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        PendingAlerts.ensureRegistered(ctx);
            try{ EmergencyCoordinator.maybeRebind(ctx); }catch(Exception e){}
        String action = intent.getAction();
        if ("com.google.android.c2dm.intent.REGISTRATION".equals(action)) {
            String token = intent.getStringExtra("registration_id");
            String error = intent.getStringExtra("error");
            SharedPreferences.Editor ed = prefs(ctx).edit();
            if (token != null && token.length() > 0) {
                ed.putString("fcmToken", token).remove("fcmError")
                  .putLong("fcmTokenAt", System.currentTimeMillis());
            } else {
                ed.putString("fcmError", error != null ? error : "no token");
                int tries = prefs(ctx).getInt("fcmTries", 0) + 1;
                ed.putInt("fcmTries", tries);
                ed.apply();
                if ("SERVICE_NOT_AVAILABLE".equals(error) && tries < 4) {
                    final Context app = ctx.getApplicationContext();
                    final long wait = tries == 1 ? 5000 : tries == 2 ? 15000 : 45000;
                    final PendingResult pending = goAsync();
                    new Thread(new Runnable() { public void run() {
                        try { Thread.sleep(wait); } catch (Exception ignored) {}
                        try { register(app); } finally { pending.finish(); }
                    }}).start();
                }
                return;
            }
            ed.remove("fcmTries");
            ed.apply();
            // Token ready: tell the server place + token at once.
            final PendingResult pending = goAsync();
            syncAsync(ctx, true, false, new Runnable() {
                public void run() { pending.finish(); }
            });
            return;
        }
        if ("com.google.android.c2dm.intent.RECEIVE".equals(action)) {
            String type = firstOf(intent, "type", "alertType",
                "alert_type", "kind");
            String normType = normalizeServerType(type);
            long now = System.currentTimeMillis();
            // Silent location request: answer with /sync, show
            // nothing. A fresh fix >2 km away also moves the saved
            // place (manual searched place still sticks).
            if (normType.equals("loc") || normType.equals("location")) {
                prefs(ctx).edit().putLong("fcmLastLocAt", now).apply();
                final Context app = ctx.getApplicationContext();
                final PendingResult pending = goAsync();
                new Thread(new Runnable() { public void run() {
                    try { WeatherEngine.maybeAutoUpdateLocation(app); }
                    catch (Exception ignored) {}
                    syncAsync(app, true, true, new Runnable() {
                        public void run() { pending.finish(); }
                    });
                }}).start();
                return;
            }
            // v3.64 delayed silent wake: data-only push, pending
            // hold kore queue-te ane, screen khullei tatkhonik.
            if (normType.equals("pending_wake")) {
                prefs(ctx).edit().putLong("fcmLastPushAt", now)
                    .apply();
                PendingAlerts.prefetchAsync(ctx);
                return;
            }
            // v3.56 push wake: any push jagale pending flush too
            // (dedupe by alertId, shown alert never repeats).
            PendingAlerts.flushAsync(ctx, "push wake");
            // Watchdog control push, data-only (no notification
            // payload, so this code always runs even app-closed):
            // type=server_down/server_ok with ts, controlId,
            // title, body in data. The app shows the notification
            // itself via WeatherEngine.notifyAlert, starts/stops
            // Always-on as before, and acks both servers.
            // Stale control push (FCM delay/reorder): a server_ok
            // sent before the latest server_down must not stop
            // Always-on, and vice versa. ts = server send time;
            // compare server ts with server ts only (mixing in
            // device now could mark a newer control stale).
            if (normType.equals("server_down")
                    || normType.equals("server_ok")) {
                long pushTs = 0;
                try { pushTs = Long.parseLong(
                    firstOf(intent, "ts", "sentAt")); }
                catch (Exception ignored) {}
                String controlId = firstOf(intent,
                    "controlId", "control_id");
                long lastControlAt = prefs(ctx)
                    .getLong("serverControlAt", 0);
                boolean staleControl = pushTs > 0 && lastControlAt > 0
                    && pushTs < lastControlAt;
                // Resend of the same control (ack was lost):
                // ack again below, but never buzz twice.
                boolean sameControl = controlId != null
                    && controlId.equals(prefs(ctx)
                        .getString("lastControlId", ""))
                    && serverSuppresses(prefs(ctx)
                        .getLong("lastControlAt", 0), now);
                if (!staleControl && normType.equals("server_down")) {
                    prefs(ctx).edit().putBoolean("serverDown", true)
                        .putLong("serverDownAt", now)
                        .putString("serverDownSource", "push")
                        .putLong("serverControlAt",
                            pushTs > 0 ? pushTs : now).apply();
                    AlwaysOnService.start(ctx);
                } else if (!staleControl
                        && normType.equals("server_ok")) {
                    prefs(ctx).edit()
                        .putLong("serverControlAt",
                            pushTs > 0 ? pushTs : now).apply();
                    // Do not stop on the push alone: verify health
                    // (twice) first, so a false/stale ok cannot end
                    // local alerts while the server is still down.
                    // Emergency window: service loop ends it anyway.
                    final Context app = ctx.getApplicationContext();
                    new Thread(new Runnable() { public void run() {
                        if (ServerWatch.serverHealthy(app)) {
                            try { Thread.sleep(5000); }
                            catch (Exception ignored) {}
                            if (ServerWatch.serverHealthy(app)
                                    && System.currentTimeMillis()
                                        >= prefs(app).getLong(
                                            "alwaysOnEmergencyUntil", 0))
                                AlwaysOnService.stop(app);
                        }
                    }}).start();
                }
                prefs(ctx).edit().putLong("fcmLastPushAt", now).apply();
                if (!sameControl && !staleControl) {
                    String title = first(intent,
                        "gcm.notification.title", "title");
                    String body = first(intent,
                        "gcm.notification.body", "body");
                    if (title == null || title.length() == 0)
                        title = "Instaweather";
                    if (body == null) body = "";
                    int nid = 6000 + (controlId != null
                        && controlId.length() > 0
                        ? Math.abs(controlId.hashCode() % 900)
                        : (int) (now % 900));
                    // Mark control seen ONLY after confirmed
                    // delivery (main-thread notify is async and
                    // returns false until then); a failed notify
                    // leaves it unmarked so a resend can buzz.
                    final Context capp = ctx.getApplicationContext();
                    final String fControlId = controlId;
                    final long fNow = now;
                    WeatherEngine.notifyAlertSev(ctx, title, body,
                        nid, 1, null, new Runnable() {
                            public void run() {
                                if (fControlId != null
                                        && fControlId.length() > 0)
                                    prefs(capp).edit()
                                        .putString("lastControlId",
                                            fControlId)
                                        .putLong("lastControlAt", fNow)
                                        .apply();
                            }});
                    // Note: control ack below is receipt-only;
                    // shown-state is lastControlId above.
                }
                // Ack receipt (also for a stale/resent control:
                // receipt is true, and controlId keeps it from
                // cancelling a newer control's resend). Ack
                // failures ignored; goAsync finishes after both.
                final PendingResult pending = goAsync();
                ackControlAsync(ctx, pending, controlId, normType,
                    pushTs > 0 ? pushTs : now);
                return;
            }
            // Emergency (sev 3: thunder/heavy rain/lightning/route):
            // Always-on auto-on for a bounded window, auto-off after.
            String sevS = firstOf(intent, "sev", "severity");
            int sev = 1;
            try { sev = Integer.parseInt(sevS == null ? "1" : sevS); }
            catch (Exception ignored) {}
            sev=clampSev(sev);
            String title = first(intent, "gcm.notification.title", "title");
            String body = first(intent, "gcm.notification.body", "body");
            String alertId = firstOf(intent, "alertId", "alert_id", "id");
            // Alert type: explicit type wins; generic type=alert
            // falls back to tag, then to the alertId prefix.
            String serverType = normType;
            if (serverType.length() == 0 || serverType.equals("alert")
                    || serverType.equals("weather")) {
                String tag = normalizeServerType(
                    intent.getStringExtra("tag"));
                serverType = tag.length() > 0 && !tag.equals("alert")
                    ? tag : typeFromAlertId(alertId);
            }
            if ((title == null || title.length() == 0)
                    && (body == null || body.length() == 0)) {
                // Data-only push with nothing to show: record the
                // alert for dedupe, but never post a blank alert.
                // Control pushes (server_down/ok/test/sim) must not
                // evict the weather-alert dedupe slot.
                if (serverLocalKeys(serverType).length > 0)
                    recordServerAlert(ctx, alertId, serverType, now, false);
                prefs(ctx).edit().putLong("fcmLastPushAt", now).apply();
                return;
            }
            if (title == null || title.length() == 0) title = "Instaweather";
            if (body == null) body = "";
            SharedPreferences pr = prefs(ctx);
            // Same alertId delivered again within the window:
            // already shown once, do not buzz twice. Recent-id set
            // (A-B-A redelivery must not buzz A twice).
            if (alertId != null && alertId.length() > 0
                    && recentAlertSeen(pr, alertId, now)) {
                pr.edit().putLong("fcmLastPushAt", now).apply();
                return;
            }
            pr.edit().putLong("fcmLastPushAt", now).apply();
            // v3.63 FCM pre-delivery: alert agei local queue-te
            // commit, tarpor queue thekei show (commit-before-
            // show, duplicate lock). Delivered hole ack queue
            // path-ei hoy; blocked hole queue-te theke screen
            // khullei tatkhonik bajbe. Same smooth, same
            // quality, one time.
            long pushCreatedAt = now;
            try {
                long ts = Long.parseLong(firstOf(intent, "ts", "sentAt"));
                pushCreatedAt = normalizeTsMs(ts,now);
            } catch (Exception ignored) {}
            // v3.85 delivery mapa: server ts -> phone arrival.
            try { prefs(ctx).edit()
                .putLong("fcmLastLatencyMs",
                    Math.max(0, now - pushCreatedAt))
                .putString("fcmLastAlertKey",
                    serverType == null ? "alert" : serverType)
                .apply(); } catch (Exception ignored) {}
            try { PendingAlerts.ackStageAsync(ctx, alertId, "received"); } catch (Exception ignored) {}
            PendingAlerts.enqueueServer(ctx, alertId, serverType,
                title, body, sev, pushCreatedAt, false);
            android.os.PowerManager pm=(android.os.PowerManager)ctx.getSystemService(Context.POWER_SERVICE);
            int shownNow = PendingAlerts.flushLocal(ctx, now, PendingAlerts.interactive(ctx));
            boolean delivered = (alertId != null && alertId.length() > 0)
                ? recentAlertSeen(pr, alertId, now)
                : shownNow > 0;
            // Suppression record even when blocked (server did
            // send it); delivered flag truthful.
            if (!delivered)
                recordServerAlert(ctx, alertId, serverType, now, false);
            else if (alertId == null || alertId.length() == 0)
                recordServerAlert(ctx, alertId, serverType, now, true);
        }
    }

    // Store the server alert so WeatherEngine suppresses the
    // same-type local alert for 2 hours (backup only if the
    // server stays silent). Stored even when the notification
    // could not be shown: the server did send it, and the local
    // path uses the same channel/permission.
    static int clampSev(int sev){return sev<1?1:Math.min(sev,3);}
    static long normalizeTsMs(long ts,long now){
        if(ts<=0) return now;
        if(ts<100000000000L) ts*=1000L;
        return Math.min(ts,now+5*60*1000L);
    }
    static String encId(String id){
        try{return java.net.URLEncoder.encode(id,"UTF-8");}
        catch(Exception e){return id;}
    }
    static boolean screenOffSoundPush(Context ctx){ try{return prefs(ctx).getBoolean("sysScreenOffSound",true);}catch(Exception e){return true;} }
    static boolean recentAlertSeen(SharedPreferences pr, String alertId, long now) {
        String all = pr.getString("serverAlertIds", "");
        for (String e : all.split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0) continue;
            if (e.substring(0, at).equals(encId(alertId))) {
                try {
                    long ts = Long.parseLong(e.substring(at + 1));
                    if (serverSuppresses(ts, now)) return true;
                } catch (Exception ignored) {}
            }
        }
        // Legacy single slot from older versions.
        return alertId.equals(pr.getString("serverAlertId", ""))
            && pr.getBoolean("serverAlertDelivered", false)
            && serverSuppresses(pr.getLong("serverAlertAt", 0), now);
    }

    static void recordServerAlert(Context ctx, String alertId,
            String serverType, long now, boolean delivered) {
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (alertId != null && alertId.length() > 0) {
            ed.putString("serverAlertId", alertId);
            if (delivered) {
                StringBuilder sb = new StringBuilder();
                sb.append(encId(alertId)).append('@').append(now);
                int kept = 1;
                for (String e : prefs(ctx).getString("serverAlertIds", "").split(";")) {
                    int at = e.lastIndexOf('@');
                    if (at <= 0 || kept >= 12) continue;
                    if (e.substring(0, at).equals(encId(alertId))) continue;
                    try {
                        long ts = Long.parseLong(e.substring(at + 1));
                        if (now - ts >= 0 && now - ts < SERVER_DEDUPE_MS) {
                            sb.append(';').append(e); kept++;
                        }
                    } catch (Exception ignored) {}
                }
                ed.putString("serverAlertIds", sb.toString());
            }
        }
        ed.putString("serverAlertType", serverType == null ? "" : serverType)
          .putLong("serverAlertAt", now)
          .putBoolean("serverAlertDelivered", delivered);
        for (String key : serverLocalKeys(serverType))
            ed.putLong("serverAlert_" + key, now);
        ed.commit();
    }

    static String first(Intent intent, String a, String b) {
        String v = intent.getStringExtra(a);
        if (v == null || v.length() == 0) v = intent.getStringExtra(b);
        return v;
    }

    static String firstOf(Intent intent, String... keys) {
        for (String k : keys) {
            String v = intent.getStringExtra(k);
            if (v != null && v.length() > 0) return v;
        }
        return null;
    }
}
