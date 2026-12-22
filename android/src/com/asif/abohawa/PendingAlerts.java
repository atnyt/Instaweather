package com.asif.abohawa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

// Pending alerts + screen-on catch-up (v3.54, Asif's plan):
// screen off thakle notification na ashle seta pending thakbe,
// app open holei pending + new check ekshathe asbe.
// Server keeps every alert in a pending store until the app
// acks it was shown. On app open (and on screen-on/unlock when
// the process is alive) the app fetches unacked alerts, shows
// them with sound, acks each, then the normal new check runs.
// Dedupe by alertId: a push already shown never repeats.
// Expiry: sev3 6h, sev2 3h, sev1 1h - stale pending never buzzes.
public class PendingAlerts {
    public static final String PENDING_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/pending-alerts";
    public static final String PENDING_TEST_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/pending-test";
    public static final String PENDING_DELAYED_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/pending-test-delayed";
    static final long STALE_MS = 60 * 1000L;
    static final long DEBOUNCE_MS = 20 * 1000L;

    // ---- Pure helpers (unit-tested in tests/SelfCheck.java) ----
    static long expiryMs(int sev) {
        if (sev >= 3) return 6 * 3600 * 1000L;
        if (sev == 2) return 3 * 3600 * 1000L;
        return 3600 * 1000L;
    }
    static boolean pendingExpired(long createdAt, int sev, long now) {
        return createdAt <= 0 || now - createdAt > expiryMs(sev);
    }
    // Screen-on catch-up only when data is stale and the last
    // catch-up was not just now (SCREEN_ON + USER_PRESENT pair
    // must count once).
    static boolean shouldCatchUp(long lastCheck, long lastCatchUpAt, long now) {
        if (now - lastCatchUpAt < DEBOUNCE_MS) return false;
        return lastCheck <= 0 || now - lastCheck > STALE_MS;
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }

    // ---- Screen-on / unlock receiver (runtime only) ----
    // ACTION_SCREEN_ON / USER_PRESENT cannot be manifest-declared
    // on modern Android; registration lives as long as the
    // process. Every entry point re-arms it whenever the process
    // wakes for any reason. Idle cost zero, no wake lock held.
    private static BroadcastReceiver screenReceiver;
    public static synchronized void ensureRegistered(Context ctx) {
        if (screenReceiver != null) return;
        try {
            final Context app = ctx.getApplicationContext();
            screenReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    String a = i.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(a)
                            || Intent.ACTION_USER_PRESENT.equals(a))
                        onScreenOn(app, a);
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_USER_PRESENT);
            app.registerReceiver(screenReceiver, f);
        } catch (Exception e) { screenReceiver = null; }
    }

    // v3.56: pending flush on screen-on has NO stale gate.
    // Asif's plan: screen on korlei pending notification asbe,
    // data fresh thakleo. Only a short pair-debounce stops the
    // SCREEN_ON + USER_PRESENT double fetch; the weather check
    // keeps its stale gate (quota). Flush and check run in
    // parallel under a short wake lock so neither waits.
    static boolean shouldScreenFlush(long lastScreenFlushAt, long now) {
        return now - lastScreenFlushAt >= 3 * 1000L;
    }
    static void onScreenOn(final Context app, String action) {
        // v3.59 local instant: screen khullei alert, server
        // dependency chara. FIRST spawn the instant thread:
        // local pending flush (no network) + local weather
        // check in parallel. Server pending fetch runs after,
        // single short attempt, never blocking the local path.
        // No poll, no websocket: battery near zero.
        final long t0 = System.currentTimeMillis();
        SharedPreferences pr = prefs(app);
        pr.edit().putLong("screenOnAt", t0)
            .putString("screenOnAction", action).apply();
        final boolean doFlush =
            shouldScreenFlush(pr.getLong("screenFlushAt", 0), t0);
        if (doFlush) pr.edit().putLong("screenFlushAt", t0).apply();
        final boolean doCheck = shouldCatchUp(
            pr.getLong("lastCheck", 0), pr.getLong("catchUpAt", 0), t0);
        if (doCheck) pr.edit().putLong("catchUpAt", t0).apply();
        if (doFlush || doCheck) {
            new Thread(new Runnable() { public void run() {
                android.os.PowerManager.WakeLock wl = null;
                try {
                    android.os.PowerManager pm = (android.os.PowerManager)
                        app.getSystemService(Context.POWER_SERVICE);
                    if (pm != null) {
                        wl = pm.newWakeLock(
                            android.os.PowerManager.PARTIAL_WAKE_LOCK,
                            "abohawa:screenon");
                        wl.setReferenceCounted(false);
                        wl.acquire(30000);
                    }
                } catch (Exception ignored) { wl = null; }
                try {
                    // Local first, instant: no network wait.
                    if (doFlush) {
                        int localShown = flushLocal(app,
                            System.currentTimeMillis());
                        long delay = System.currentTimeMillis() - t0;
                        prefs(app).edit()
                            .putLong("screenInstantDelayMs", delay)
                            .putInt("screenInstantLocalShown", localShown)
                            .apply();
                        recordFlush(app, "screen-on instant: local "
                            + localShown + " shown in " + delay + "ms");
                    }
                    // v3.60: weather check, location refresh and
                    // server pending fetch all parallel; none waits
                    // for another (10-12s delay fix without
                    // Always-on). Location refresh first inside
                    // the check thread, then the check itself.
                    Thread checkThread = null;
                    if (doCheck) {
                        checkThread = new Thread(new Runnable() {
                            public void run() {
                                try { WeatherEngine
                                    .maybeAutoUpdateLocation(app); }
                                catch (Throwable ignored) {}
                                try { WeatherEngine.check(app, true); }
                                catch (Throwable ignored) {}
                                prefs(app).edit().putLong("catchUpDoneAt",
                                    System.currentTimeMillis()).apply();
                            }});
                        checkThread.start();
                    }
                    Thread serverThread = null;
                    if (doFlush) {
                        serverThread = new Thread(new Runnable() {
                            public void run() {
                                flushServer(app, "screen-on", true);
                            }});
                        serverThread.start();
                    }
                    if (checkThread != null) {
                        try { checkThread.join(30000); }
                        catch (Exception ignored) {}
                    }
                    if (serverThread != null) {
                        try { serverThread.join(15000); }
                        catch (Exception ignored) {}
                    }
                } finally {
                    try { if (wl != null && wl.isHeld()) wl.release(); }
                    catch (Exception ignored) {}
                }
            }}).start();
        }
        // Bookkeeping after instant path is already running.
        try { Scheduler.schedule(app); } catch (Exception ignored) {}
        try {
            if (AlwaysOnService.shouldBeOn(app)
                    && !BgTest.survivalPhase(app))
                AlwaysOnService.revive(app);
        } catch (Exception ignored) {}
    }

    // ---- HTTP helpers (auth: x-app-secret = device token) ----
    static String postJson(Context ctx, String url, String body) {
        String token = prefs(ctx).getString("fcmToken", "");
        if (token == null || token.length() == 0) return null;
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(2000);
            con.setReadTimeout(3500);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("x-app-secret", token);
            byte[] bytes = body.getBytes("UTF-8");
            con.setFixedLengthStreamingMode(bytes.length);
            OutputStream out = con.getOutputStream();
            out.write(bytes); out.close();
            int rc = con.getResponseCode();
            InputStream in = rc >= 400 ? con.getErrorStream()
                : con.getInputStream();
            if (in == null) return null;
            BufferedReader br = new BufferedReader(
                new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return rc >= 200 && rc < 300 ? sb.toString() : null;
        } catch (Exception e) { return null; }
        finally { if (con != null) con.disconnect(); }
    }

    // Ack one alert shown on this phone (push path + flush path).
    public static void ackAlertAsync(final Context ctx,
            final String alertId) {
        if (alertId == null || alertId.length() == 0) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            String body = "{\"alertId\":\""
                + alertId.replace("\\", "\\\\").replace("\"", "\\\"")
                + "\",\"type\":\"alert\"}";
            postJson(app, PushReceiver.ACK_URL, body);
        }}).start();
    }

    // ---- Flush: pending (server + local) -> show -> ack ----
    private static boolean flushing = false;
    public static void flushAsync(final Context ctx, final String why) {
        final Context app = ctx.getApplicationContext();
        synchronized (PendingAlerts.class) {
            if (flushing) return;
            flushing = true;
        }
        new Thread(new Runnable() { public void run() {
            try { flush(app, why); }
            finally {
                synchronized (PendingAlerts.class) { flushing = false; }
            }
        }}).start();
    }

    // Returns number of pending alerts shown. Never throws.
    static int flush(Context app, String why) {
        int shown = 0;
        long now = System.currentTimeMillis();
        try {
            shown += flushLocal(app, now);
            return shown + flushServer(app, why, true);
        } catch (Exception e) { return shown; }
    }

    // Server pending fetch+show. retry=false on the screen-on
    // instant path: one short attempt, local already shown.
    static int flushServer(Context app, String why, boolean retry) {
        int shown = 0;
        long now = System.currentTimeMillis();
        try {
            String resp = postJson(app, PENDING_URL, "{}");
            if (resp == null && retry)
                resp = postJson(app, PENDING_URL, "{}");
            if (resp == null) {
                prefs(app).edit().putLong("pendingFlushAt", now)
                    .putString("pendingFlushResult",
                        why + ": server unreachable, pending kept")
                    .apply();
                recordFlush(app, why + ": unreachable");
                return shown;
            }
            JSONObject root = new JSONObject(resp);
            JSONArray arr = root.optJSONArray("pending");
            int total = arr == null ? 0 : arr.length();
            SharedPreferences pr = prefs(app);
            for (int i = 0; i < total; i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a == null) continue;
                String alertId = a.optString("alertId", "");
                String title = a.optString("title", "Instaweather");
                String body = a.optString("body", "");
                String key = a.optString("key", "");
                int sev = a.optInt("sev", 1);
                long createdAt = a.optLong("createdAt", 0);
                if (alertId.length() == 0) continue;
                if (pendingExpired(createdAt, sev, now)) {
                    ackAlertAsync(app, alertId); // drop stale
                    continue;
                }
                if (PushReceiver.recentAlertSeen(pr, alertId, now)) {
                    ackAlertAsync(app, alertId); // already shown
                    continue;
                }
                int nid = 5000 + Math.abs(alertId.hashCode() % 4000);
                boolean delivered =
                    WeatherEngine.notifyAlertSev(app, title, body, nid, sev);
                PushReceiver.recordServerAlert(app, alertId,
                    key.length() > 0 ? key : "alert", now, delivered);
                if (delivered) { shown++; ackAlertAsync(app, alertId); }
                // Undelivered stays pending on the server for the
                // next open; dedupe is not burned.
            }
            prefs(app).edit().putLong("pendingFlushAt", now)
                .putInt("pendingLastCount", total)
                .putInt("pendingLastShown", shown)
                .putString("pendingFlushResult", why + ": "
                    + total + " pending, " + shown + " shown")
                .apply();
            recordFlush(app, why + ": " + total + " pending, "
                + shown + " shown");
        } catch (Exception e) {
            try {
                prefs(app).edit().putLong("pendingFlushAt", now)
                    .putString("pendingFlushResult",
                        why + ": " + e.getClass().getSimpleName())
                    .apply();
            } catch (Exception ignored) {}
        }
        return shown;
    }

    // Flush history: last 5 lines, never silently overwritten
    // (v3.54 test could not tell which flush a status was).
    static void recordFlush(Context app, String line) {
        try {
            SharedPreferences pr = prefs(app);
            String stamp = new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date());
            String old = pr.getString("pendingFlushHistory", "");
            String[] lines = (stamp + " " + line +
                (old.length() > 0 ? "\n" + old : "")).split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(5, lines.length); i++) {
                if (i > 0) sb.append("\n");
                sb.append(lines[i]);
            }
            pr.edit().putString("pendingFlushHistory",
                sb.toString()).apply();
        } catch (Exception ignored) {}
    }

    // Local queue: a local alert whose notification was blocked
    // is stored by WeatherEngine and shown on next open/flush.
    static int flushLocal(Context app, long now) {
        int shown = 0;
        try {
            SharedPreferences pr = prefs(app);
            String raw = pr.getString("localPending", "");
            if (raw == null || raw.length() == 0) return 0;
            JSONArray arr = new JSONArray(raw);
            JSONArray keep = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a == null) continue;
                int sev = a.optInt("sev", 1);
                long createdAt = a.optLong("createdAt", 0);
                if (pendingExpired(createdAt, sev, now)) continue;
                boolean delivered = WeatherEngine.notifyAlertSev(app,
                    a.optString("title", "Instaweather"),
                    a.optString("body", ""), a.optInt("nid", 1098), sev);
                if (delivered) shown++; else keep.put(a);
            }
            pr.edit().putString("localPending", keep.toString()).apply();
        } catch (Exception ignored) {}
        return shown;
    }

    static void storeLocal(Context ctx, String title, String body,
            int sev, int nid) {
        try {
            SharedPreferences pr = prefs(ctx);
            JSONArray arr;
            try { arr = new JSONArray(pr.getString("localPending", "[]")); }
            catch (Exception e) { arr = new JSONArray(); }
            JSONObject a = new JSONObject();
            a.put("title", title); a.put("body", body);
            a.put("sev", sev); a.put("nid", nid);
            a.put("createdAt", System.currentTimeMillis());
            arr.put(a);
            while (arr.length() > 10) arr.remove(0);
            pr.edit().putString("localPending", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    // Test page: ask server to create a pending alert with NO
    // push, so only the app-open flush can deliver it.
    public static void createTestPendingAsync(final Context ctx,
            final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        // Confirmation gate: status must show Creating/wait
        // BEFORE any remove+lock, then Created time+id. The
        // v3.54 race was removing before the POST finished.
        prefs(app).edit()
            .putString("pendingTestResult", "Creating... wait")
            .apply();
        new Thread(new Runnable() { public void run() {
            String resp = postJson(app, PENDING_TEST_URL, "{}");
            String result = "failed: server/token unreachable";
            long at = System.currentTimeMillis();
            if (resp != null) {
                try {
                    JSONObject o = new JSONObject(resp);
                    at = o.optLong("createdAt", at);
                    String id = o.optString("alertId", "");
                    result = "Created " + new java.text.SimpleDateFormat(
                        "HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date(at))
                        + (id.length() > 0 ? " id " + id : "")
                        + " - now remove + lock";
                } catch (Exception e) {
                    result = "created on server, no push sent";
                }
            }
            prefs(app).edit()
                .putLong("pendingTestAt", at)
                .putString("pendingTestResult", result)
                .apply();
            if (onDone != null) {
                try { onDone.run(); } catch (Exception ignored) {}
            }
        }}).start();
    }

    // Delayed pending test (v3.58): server creates the pending
    // alert 2 minutes after tap, NO push. Remove+lock first,
    // pending is created while locked, unlock = proof.
    public static void createDelayedTestPendingAsync(final Context ctx,
            final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        prefs(app).edit()
            .putString("pendingDelayedResult", "Scheduling... wait")
            .apply();
        new Thread(new Runnable() { public void run() {
            String resp = postJson(app, PENDING_DELAYED_URL, "{}");
            String result = "failed: server/token unreachable";
            long at = 0;
            if (resp != null) {
                try {
                    JSONObject o = new JSONObject(resp);
                    at = o.optLong("scheduledAt", 0);
                    String id = o.optString("alertId", "");
                    result = "Scheduled "
                        + new java.text.SimpleDateFormat("HH:mm:ss",
                            java.util.Locale.US).format(new java.util.Date(at))
                        + (id.length() > 0 ? " id " + id : "")
                        + " - now remove + lock, unlock after that time";
                } catch (Exception e) {
                    result = "scheduled on server, no push sent";
                }
            }
            prefs(app).edit()
                .putLong("pendingDelayedAt", at)
                .putString("pendingDelayedResult", result)
                .apply();
            if (onDone != null) {
                try { onDone.run(); } catch (Exception ignored) {}
            }
        }}).start();
    }

    static String statusText(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("Pending flush: ")
          .append(pr.getString("pendingFlushResult", "not yet"));
        long at = pr.getLong("pendingFlushAt", 0);
        if (at > 0) sb.append(" (")
            .append(new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date(at)))
            .append(")");
        sb.append("\nScreen-on catch-up: ");
        long so = pr.getLong("screenOnAt", 0);
        long cu = pr.getLong("catchUpDoneAt", 0);
        if (so == 0) sb.append("no screen-on seen yet");
        else sb.append("screen on ")
            .append(new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date(so)))
            .append(cu >= so ? ", catch-up check done"
                             : ", pending flushed, check fresh/debounced");
        long sd = pr.getLong("screenInstantDelayMs", -1);
        if (sd >= 0) sb.append("\nScreen-on instant: local ")
          .append(pr.getInt("screenInstantLocalShown", 0))
          .append(" shown in ").append(sd).append("ms");
        sb.append("\nTest pending: ")
          .append(pr.getString("pendingTestResult", "not created"));
        sb.append("\nDelayed pending: ")
          .append(pr.getString("pendingDelayedResult", "not scheduled"));
        String hist = pr.getString("pendingFlushHistory", "");
        if (hist.length() > 0)
            sb.append("\nFlush history:\n").append(hist);
        return sb.toString();
    }
}
