package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

// App-side server watch (v3.39): on app open, check /health.
// Background local watchdog: AlarmReceiver's existing 3-min
// chain also runs backgroundHealthCheck() throttled to ~12 min,
// so a dead server is detected with the app closed too (no
// weather quota spent: /health only). No validated internet =
// no health decision at all (offline must never look like a
// server outage / false Always-on).
// Down = unreachable, heartbeat older than 90s, or weather check
// older than 12 min -> start Always-on. Healthy while Always-on
// runs -> stop it. This covers the whole-Cloudflare outage case
// once the app is opened (no push can arrive then), and false
// alarms turn Always-on back off by themselves.
// Limit: app removed from recents may not run this until opened;
// the watchdog push is the primary path.
public class ServerWatch {
    static final String HEALTH_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/health";
    // Health fetch spends no weather quota; 60s throttle keeps
    // app-open detection fast without hammering Cloudflare.
    static final long THROTTLE_MS = 60 * 1000L;
    static final long BG_THROTTLE_MS = 12 * 60 * 1000L;
    private static final java.util.concurrent.atomic.AtomicBoolean CHECKING =
        new java.util.concurrent.atomic.AtomicBoolean(false);

    // Pure decision (unit-tested): ages in seconds, -1 = unknown.
    static boolean isDown(boolean reachable, long heartbeatAgeSec,
            long lastRunAgeSec) {
        if (!reachable) return true;
        if (heartbeatAgeSec < 0 && lastRunAgeSec < 0) return true;
        if (heartbeatAgeSec > 90) return true;
        if (heartbeatAgeSec < 0 && lastRunAgeSec > 720) return true;
        if (lastRunAgeSec > 720) return true;
        return false;
    }

    static long jsonLong(String s, String key) {
        if (s == null) return -1;
        int i = s.indexOf("\"" + key + "\"");
        if (i < 0) return -1;
        int c = s.indexOf(':', i);
        if (c < 0) return -1;
        int j = c + 1;
        while (j < s.length() && s.charAt(j) == ' ') j++;
        int k = j;
        if (k < s.length() && s.charAt(k) == '-') k++;
        while (k < s.length() && Character.isDigit(s.charAt(k))) k++;
        if (k == j) return -1; // null or non-number
        try { return Long.parseLong(s.substring(j, k)); }
        catch (Exception e) { return -1; }
    }

    // Blocking health fetch; call off the UI thread.
    static boolean serverHealthy(Context ctx) {
        try {
            HttpURLConnection con = (HttpURLConnection)
                new URL(HEALTH_URL).openConnection();
            try {
                con.setConnectTimeout(6000);
                con.setReadTimeout(8000);
                if (con.getResponseCode() != 200) return false;
                BufferedReader r = new BufferedReader(
                    new InputStreamReader(con.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null && sb.length() < 20000)
                    sb.append(line);
                r.close();
                String s = sb.toString();
                boolean down = isDown(true,
                    jsonLong(s, "heartbeatAgeSec"),
                    jsonLong(s, "lastRunAgeSec"));
                SharedPreferences pr = ctx.getSharedPreferences(
                    WeatherEngine.PREFS, Context.MODE_PRIVATE);
                pr.edit().putLong("serverCheckAt", System.currentTimeMillis())
                    .putBoolean("serverDown", down).apply();
                return !down;
            } finally { con.disconnect(); }
        } catch (Exception e) {
            try {
                ctx.getSharedPreferences(WeatherEngine.PREFS,
                    Context.MODE_PRIVATE).edit()
                    .putLong("serverCheckAt", System.currentTimeMillis())
                    .apply();
            } catch (Exception ignored) {}
            return false;
        }
    }

    // Pure throttle decision for the background watchdog.
    static boolean bgHealthDue(long nowMs, long lastBgMs) {
        return lastBgMs <= 0 || nowMs - lastBgMs >= BG_THROTTLE_MS;
    }

    // Background health detect, called from AlarmReceiver's
    // thread (already wakelocked, weather check deduped there).
    // Down confirmed twice -> Always-on on. Healthy twice ->
    // Always-on off, unless an emergency window is running.
    // Skips entirely without validated internet and does not
    // stamp the throttle then, so net returning is checked at
    // the next alarm instead of 12 min later.
    public static void backgroundHealthCheck(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = app.getSharedPreferences(
            WeatherEngine.PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!bgHealthDue(now, pr.getLong("bgServerHealthAt", 0)))
            return;
        if (!NetJobService.hasValidatedInternet(app)) return;
        if (!CHECKING.compareAndSet(false, true)) return;
        try {
            pr.edit().putLong("bgServerHealthAt", now).apply();
            boolean healthy = serverHealthy(app);
            if (!healthy) {
                // Confirm once: one blip must not start Always-on.
                try { Thread.sleep(5000); } catch (Exception ignored) {}
                if (!NetJobService.hasValidatedInternet(app)) return;
                if (!serverHealthy(app)) {
                    // Confirmed down with real internet: record
                    // it (serverHealthy only records down on a
                    // 200 with stale ages) so revival/Safe agree.
                    pr.edit().putBoolean("serverDown", true)
                        .putLong("serverDownAt",
                            System.currentTimeMillis()).apply();
                    AlwaysOnService.start(app);
                }
            } else if (pr.getBoolean("alwaysOn", false)
                    || pr.getBoolean("serverDown", false)) {
                // Healthy: stop only after a second healthy
                // check and only with no emergency window.
                try { Thread.sleep(5000); } catch (Exception ignored) {}
                if (serverHealthy(app)
                        && System.currentTimeMillis() >= pr.getLong(
                            "alwaysOnEmergencyUntil", 0))
                    AlwaysOnService.stop(app);
            }
        } finally { CHECKING.set(false); }
    }

    // App-open check, throttled to 5 min (Always-on running or a
    // recent down state bypasses the throttle so recovery is fast).
    public static void checkAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = app.getSharedPreferences(
            WeatherEngine.PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        boolean alwaysOn = pr.getBoolean("alwaysOn", false);
        boolean downKnown = pr.getBoolean("serverDown", false);
        if (!alwaysOn && !downKnown
                && now - pr.getLong("serverCheckAt", 0) < THROTTLE_MS)
            return;
        if (!CHECKING.compareAndSet(false, true)) return;
        new Thread(new Runnable() { public void run() {
          try {
            boolean healthy = serverHealthy(app);
            SharedPreferences p = app.getSharedPreferences(
                WeatherEngine.PREFS, Context.MODE_PRIVATE);
            if (!healthy) {
                // Confirm once before starting Always-on on a mere
                // network blip (false alarm would self-off anyway).
                try { Thread.sleep(5000); } catch (Exception ignored) {}
                if (!serverHealthy(app)) {
                    // v3.56 flag fix: unreachable server never set
                    // serverDown, so remove-kill revival never
                    // fired. Confirmed down twice = record it.
                    p.edit().putBoolean("serverDown", true)
                        .putLong("serverDownAt",
                            System.currentTimeMillis()).apply();
                    AlwaysOnService.start(app);
                }
            } else if (p.getBoolean("alwaysOn", false)
                    && System.currentTimeMillis()
                        >= p.getLong("alwaysOnEmergencyUntil", 0)) {
                // Two consecutive healthy checks before stopping.
                try { Thread.sleep(5000); } catch (Exception ignored) {}
                if (serverHealthy(app)
                        && System.currentTimeMillis()
                            >= p.getLong("alwaysOnEmergencyUntil", 0))
                    AlwaysOnService.stop(app);
            }
          } finally { CHECKING.set(false); }
        }}).start();
    }
}
