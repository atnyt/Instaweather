package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

// App-side server watch. v3.62 tri-state health fix: a fetch
// exception / non-200 / unparseable body / no validated
// internet is UNKNOWN, never "down" - one net blip must not
// start Always-on or keep a stale serverDown flag alive.
// Down is confirmed only by two server-reported stale-health
// answers 45s apart with validated internet (v3.56 flag fix:
// confirmed down records serverDown so revival agrees).
// serverDown has a 20-minute TTL: without a fresh confirmed
// reconfirmation it expires by itself. Healthy clears the
// flag always, even inside an emergency window (the service
// then runs on the emergency deadline alone, reason live).
// Diagnostics (last health time/result/HTTP/error/ages/source)
// are recorded so a screenshot proves what happened.
public class ServerWatch {
    static final String HEALTH_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/health";
    static final long THROTTLE_MS = 60 * 1000L;
    static final long BG_THROTTLE_MS = 12 * 60 * 1000L;
    static final long SERVER_DOWN_TTL_MS = 20 * 60 * 1000L;
    static final long CONFIRM_GAP_MS = 45 * 1000L;
    static final int HEALTHY = 0;
    static final int DOWN = 1;
    static final int UNKNOWN = 2;
    private static final java.util.concurrent.atomic.AtomicBoolean CHECKING =
        new java.util.concurrent.atomic.AtomicBoolean(false);

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(
            WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    // Pure tri-state decision (unit-tested). Only a 200 answer
    // with stale ages is DOWN; unreachable/non-200/no ages is
    // UNKNOWN, never down.
    static int healthStatePure(boolean reachable, int httpCode,
            long heartbeatAgeSec, long lastRunAgeSec) {
        if (!reachable || httpCode != 200) return UNKNOWN;
        if (heartbeatAgeSec < 0 && lastRunAgeSec < 0) return UNKNOWN;
        if (heartbeatAgeSec > 90) return DOWN;
        if (lastRunAgeSec > 720) return DOWN;
        return HEALTHY;
    }

    // Legacy pure decision kept for old self-checks.
    static boolean isDown(boolean reachable, long heartbeatAgeSec,
            long lastRunAgeSec) {
        if (!reachable) return true;
        if (heartbeatAgeSec < 0 && lastRunAgeSec < 0) return true;
        if (heartbeatAgeSec > 90) return true;
        if (heartbeatAgeSec < 0 && lastRunAgeSec > 720) return true;
        if (lastRunAgeSec > 720) return true;
        return false;
    }

    // Pure TTL decision (unit-tested): flag fresh only inside
    // 20 min of its confirmation time.
    static boolean serverDownFreshPure(boolean flag, long at, long now) {
        return flag && at > 0 && now >= at
            && now - at <= SERVER_DOWN_TTL_MS;
    }

    // Fresh server-down truth; a stale flag is cleared here so
    // no reader can keep it alive past the TTL.
    static boolean isServerDown(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        boolean fresh = serverDownFreshPure(
            pr.getBoolean("serverDown", false),
            pr.getLong("serverDownAt", 0), System.currentTimeMillis());
        if (!fresh && pr.getBoolean("serverDown", false))
            pr.edit().putBoolean("serverDown", false)
                .putLong("alwaysOnServerUntil", 0).apply();
        return fresh;
    }

    static void clearServerDown(Context ctx) {
        prefs(ctx).edit().putBoolean("serverDown", false)
            .putLong("alwaysOnServerUntil", 0).apply();
    }

    // The ONLY renewal path: a fresh confirmed-down transition
    // (two spaced DOWN answers, or a watchdog push handled in
    // PushReceiver). Generic AlwaysOnService.start never renews
    // the server deadline from a stale flag.
    static void confirmServerDown(Context ctx, String source) {
        long now = System.currentTimeMillis();
        prefs(ctx).edit().putBoolean("serverDown", true)
            .putLong("serverDownAt", now)
            .putString("serverDownSource", source).apply();
        AlwaysOnService.startServerConfirmed(ctx);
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
        if (k == j) return -1;
        try { return Long.parseLong(s.substring(j, k)); }
        catch (Exception e) { return -1; }
    }

    private static void recordDiag(Context ctx, String source,
            int state, int http, String error, long hb, long run) {
        try {
            prefs(ctx).edit()
                .putLong("serverCheckAt", System.currentTimeMillis())
                .putLong("serverHealthAt", System.currentTimeMillis())
                .putString("serverHealthResult",
                    state == HEALTHY ? "healthy"
                        : state == DOWN ? "down" : "unknown")
                .putInt("serverHealthHttp", http)
                .putString("serverHealthError", error == null ? "" : error)
                .putLong("serverHealthHeartbeatAge", hb)
                .putLong("serverHealthLastRunAge", run)
                .putString("serverHealthSource", source)
                .apply();
        } catch (Exception ignored) {}
    }

    // Blocking tri-state health fetch; call off the UI thread.
    // Healthy clears serverDown always. Down/unknown here never
    // set the flag: confirmation is evaluate()'s job.
    static int healthState(Context ctx, String source) {
        if (!NetJobService.hasValidatedInternet(ctx)) {
            recordDiag(ctx, source, UNKNOWN, 0, "no validated internet",
                -1, -1);
            return UNKNOWN;
        }
        int http = 0;
        try {
            HttpURLConnection con = (HttpURLConnection)
                new URL(HEALTH_URL).openConnection();
            try {
                con.setConnectTimeout(6000);
                con.setReadTimeout(8000);
                http = con.getResponseCode();
                if (http != 200) {
                    recordDiag(ctx, source, UNKNOWN, http,
                        "http " + http, -1, -1);
                    return UNKNOWN;
                }
                BufferedReader r = new BufferedReader(
                    new InputStreamReader(con.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null && sb.length() < 20000)
                    sb.append(line);
                r.close();
                String s = sb.toString();
                long hb = jsonLong(s, "heartbeatAgeSec");
                long run = jsonLong(s, "lastRunAgeSec");
                int state = healthStatePure(true, http, hb, run);
                recordDiag(ctx, source, state, http, "", hb, run);
                if (state == HEALTHY) clearServerDown(ctx);
                return state;
            } finally { con.disconnect(); }
        } catch (Exception e) {
            recordDiag(ctx, source, UNKNOWN, http,
                e.getClass().getSimpleName(), -1, -1);
            return UNKNOWN;
        }
    }

    static boolean serverHealthy(Context ctx) {
        return healthState(ctx, "verify") == HEALTHY;
    }

    // One full evaluation: DOWN needs a second DOWN 45s later
    // (same blip cannot count twice); HEALTHY already cleared
    // the flag, service stops after a second healthy and only
    // with no emergency window; UNKNOWN decides nothing, the
    // TTL expires any stale flag and a server-only Always-on
    // then stops itself via shouldBeOn.
    private static void evaluate(Context ctx, String source) {
        int state = healthState(ctx, source);
        SharedPreferences pr = prefs(ctx);
        if (state == DOWN) {
            try { Thread.sleep(CONFIRM_GAP_MS); }
            catch (InterruptedException e) { return; }
            if (healthState(ctx, source) == DOWN)
                confirmServerDown(ctx, source);
        } else if (state == HEALTHY) {
            if (pr.getBoolean("alwaysOn", false)
                    && System.currentTimeMillis() >= pr.getLong(
                        "alwaysOnEmergencyUntil", 0)) {
                try { Thread.sleep(5000); }
                catch (InterruptedException e) { return; }
                if (healthState(ctx, source) == HEALTHY
                        && System.currentTimeMillis() >= prefs(ctx)
                            .getLong("alwaysOnEmergencyUntil", 0))
                    AlwaysOnService.stop(ctx);
            }
        } else {
            // Unknown: expire stale flag; stop a server-only
            // service whose window is no longer open.
            if (!isServerDown(ctx)
                    && pr.getBoolean("alwaysOn", false)
                    && !AlwaysOnService.shouldBeOn(ctx))
                AlwaysOnService.stop(ctx);
        }
    }

    static boolean bgHealthDue(long nowMs, long lastBgMs) {
        return lastBgMs <= 0 || nowMs - lastBgMs >= BG_THROTTLE_MS;
    }

    public static void backgroundHealthCheck(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        long now = System.currentTimeMillis();
        isServerDown(app); // expire stale flag first
        if (!bgHealthDue(now, pr.getLong("bgServerHealthAt", 0)))
            return;
        if (!NetJobService.hasValidatedInternet(app)) return;
        if (!CHECKING.compareAndSet(false, true)) return;
        try {
            pr.edit().putLong("bgServerHealthAt", now).apply();
            evaluate(app, "background");
        } finally { CHECKING.set(false); }
    }

    public static void checkAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        long now = System.currentTimeMillis();
        boolean alwaysOn = pr.getBoolean("alwaysOn", false);
        boolean downKnown = isServerDown(app);
        if (!alwaysOn && !downKnown
                && now - pr.getLong("serverCheckAt", 0) < THROTTLE_MS)
            return;
        if (!CHECKING.compareAndSet(false, true)) return;
        new Thread(new Runnable() { public void run() {
          try { evaluate(app, "app-open"); }
          finally { CHECKING.set(false); }
        }}).start();
    }
}
