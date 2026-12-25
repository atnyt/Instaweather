package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

// App-side server watch, v3.87: probes feed the Outage
// 4-state machine (NORMAL/SUSPECT/BACKUP/RECOVERING). The old
// UNKNOWN gap is fixed: an unreachable server is no longer
// "decides nothing" - with internet proven through a
// non-Cloudflare endpoint, 3 spaced failures confirm BACKUP
// (Cloudflare/worker down while the phone net is fine). A
// stale-health answer proves internet by itself. No validated
// internet at all proves nothing and changes no streak.
// The 20-minute serverDown expiry is gone: BACKUP ends only
// on proven recovery + journal ack (see Outage), never on a
// timer. Diagnostics stay recorded for screenshots.
public class ServerWatch {
    static final String HEALTH_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/health";
    // Non-Cloudflare internet proof: Google's tiny 204 endpoint.
    // Only fetched when the server probe just failed.
    static final String INTERNET_PROOF_URL =
        "https://connectivitycheck.gstatic.com/generate_204";
    static final long THROTTLE_MS = 60 * 1000L;
    static final long BG_THROTTLE_MS = 12 * 60 * 1000L;
    static final long SERVER_DOWN_TTL_MS = 20 * 60 * 1000L;
    static final long CONFIRM_GAP_MS = 45 * 1000L;
    static final int HEALTHY = 0;
    static final int DOWN = 1;
    static final int UNKNOWN = 2;
    // Probe results for Outage.onProbe.
    static final int PROBE_HEALTHY = 0;
    static final int PROBE_STALE = 1;
    static final int PROBE_UNREACHABLE = 2;
    static final int PROBE_NO_NET = 3;
    static final int PROBE_UNKNOWN_BODY = 4;
    private static final java.util.concurrent.atomic.AtomicBoolean CHECKING =
        new java.util.concurrent.atomic.AtomicBoolean(false);

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(
            WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    // Pure tri-state decision (unit-tested, legacy mapping).
    static int healthStatePure(boolean reachable, int httpCode,
            long heartbeatAgeSec, long lastRunAgeSec) {
        if (!reachable || httpCode != 200) return UNKNOWN;
        // Missing heartbeat = stale, never healthy on lastRun alone.
        if (heartbeatAgeSec < 0) return DOWN;
        if (heartbeatAgeSec > 90) return DOWN;
        if (lastRunAgeSec > 720) return DOWN;
        return HEALTHY;
    }

    // Pure probe decision: stale ages = server up but its cron
    // is dead (a failure); unreachable/non-200/no ages = failure
    // of unknown side until internet is proven separately.
    static int probeStatePure(boolean reachable, int httpCode,
            long heartbeatAgeSec, long lastRunAgeSec) {
        if (!reachable || httpCode != 200) return PROBE_UNREACHABLE;
        if (heartbeatAgeSec < 0 && lastRunAgeSec < 0)
            return PROBE_UNKNOWN_BODY;
        // Missing heartbeat alone is stale (cron dead / old
        // worker), even when lastRun still looks fresh.
        if (heartbeatAgeSec < 0 || heartbeatAgeSec > 90
                || lastRunAgeSec > 720)
            return PROBE_STALE;
        return PROBE_HEALTHY;
    }

    // Legacy pure decision kept for old self-checks.
    static boolean isDown(boolean reachable, long heartbeatAgeSec,
            long lastRunAgeSec) {
        if (!reachable) return true;
        if (heartbeatAgeSec < 0) return true; // missing = stale
        if (heartbeatAgeSec > 90) return true;
        if (lastRunAgeSec > 720) return true;
        return false;
    }

    // Legacy pure TTL decision kept for old self-checks. The
    // live flag no longer expires (v3.87): isServerDown below
    // reads the Outage state, not this TTL.
    static boolean serverDownFreshPure(boolean flag, long at, long now) {
        return flag && at > 0 && now >= at
            && now - at <= SERVER_DOWN_TTL_MS;
    }

    // Server-down truth = BACKUP or RECOVERING, no expiry.
    // Migration: a pre-v3.87 fresh serverDown flag with no
    // outage state yet becomes BACKUP once, so an upgrade
    // mid-outage never drops to NORMAL by itself.
    static boolean isServerDown(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (!pr.contains("outageState")
                && pr.getBoolean("serverDown", false)
                && serverDownFreshPure(true,
                    pr.getLong("serverDownAt", 0),
                    System.currentTimeMillis())) {
            Outage.onWatchdogDown(ctx, "upgrade-migration");
        }
        return Outage.isBackup(ctx);
    }

    static void clearServerDown(Context ctx) {
        // Recovery now goes through RECOVERING + journal ack;
        // this only clears the legacy flag mirror.
        prefs(ctx).edit().putBoolean("serverDown", false)
            .putLong("alwaysOnServerUntil", 0).apply();
    }

    // Confirmed down (watchdog push / migration): straight to
    // BACKUP. No panel Always-on auto-launch, as before.
    static void confirmServerDown(Context ctx, String source) {
        Outage.onWatchdogDown(ctx, source);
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
            int probe, int http, String error, long hb, long run) {
        try {
            prefs(ctx).edit()
                .putLong("serverCheckAt", System.currentTimeMillis())
                .putLong("serverHealthAt", System.currentTimeMillis())
                .putString("serverHealthResult",
                    probe == PROBE_HEALTHY ? "healthy"
                        : probe == PROBE_STALE ? "down"
                        : probe == PROBE_NO_NET ? "no-net"
                        : "unreachable")
                .putInt("serverHealthHttp", http)
                .putString("serverHealthError", error == null ? "" : error)
                .putLong("serverHealthHeartbeatAge", hb)
                .putLong("serverHealthLastRunAge", run)
                .putString("serverHealthSource", source)
                .apply();
        } catch (Exception ignored) {}
    }

    // Blocking probe; call off the UI thread. Does NOT move the
    // state machine by itself: evaluate()/maybeProbe() feed the
    // result to Outage.onProbe. Legacy healthState() wraps it.
    static int probe(Context ctx, String source) {
        if (!NetJobService.hasValidatedInternet(ctx)) {
            recordDiag(ctx, source, PROBE_NO_NET, 0,
                "no validated internet", -1, -1);
            return PROBE_NO_NET;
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
                    recordDiag(ctx, source, PROBE_UNREACHABLE, http,
                        "http " + http, -1, -1);
                    return PROBE_UNREACHABLE;
                }
                BufferedReader r = new BufferedReader(
                    new InputStreamReader(con.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int n;
                long deadline = System.currentTimeMillis() + 15000;
                while ((n = r.read(buf)) > 0 && sb.length() < 20000) {
                    sb.append(buf, 0, Math.min(n, 20000 - sb.length()));
                    if (System.currentTimeMillis() > deadline) break;
                }
                r.close();
                String s = sb.toString();
                long hb = jsonLong(s, "heartbeatAgeSec");
                long run = jsonLong(s, "lastRunAgeSec");
                int state = probeStatePure(true, http, hb, run);
                recordDiag(ctx, source, state, http, "", hb, run);
                return state;
            } finally { con.disconnect(); }
        } catch (Exception e) {
            recordDiag(ctx, source, PROBE_UNREACHABLE, http,
                e.getClass().getSimpleName(), -1, -1);
            return PROBE_UNREACHABLE;
        }
    }

    // Internet proof through a non-Cloudflare endpoint, cached
    // 60 s. True only on a real 204/200 answer.
    // Cache age clamped: a future timestamp (clock moved
    // back) is stale, never fresh forever.
    static boolean freshWithin(long at, long now, long windowMs) {
        return at > 0 && now >= at && now - at < windowMs;
    }
    static boolean internetProof(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long now = System.currentTimeMillis();
        if (freshWithin(pr.getLong("internetProofAt", 0), now,
                60 * 1000L))
            return pr.getBoolean("internetProofOk", false);
        boolean ok = false;
        try {
            HttpURLConnection con = (HttpURLConnection)
                new URL(INTERNET_PROOF_URL).openConnection();
            try {
                con.setConnectTimeout(4000);
                con.setReadTimeout(5000);
                int rc = con.getResponseCode();
                ok = rc == 204 || rc == 200;
            } finally { con.disconnect(); }
        } catch (Exception ignored) {}
        pr.edit().putLong("internetProofAt", now)
            .putBoolean("internetProofOk", ok).apply();
        return ok;
    }

    // Legacy tri-state wrapper for Always-on loop / server_ok
    // verification. Healthy here no longer clears BACKUP by
    // itself: recovery is Outage's job (dwell + journal ack).
    static int healthState(Context ctx, String source) {
        int p = probe(ctx, source);
        return p == PROBE_HEALTHY ? HEALTHY
            : p == PROBE_STALE ? DOWN : UNKNOWN;
    }

    static boolean serverHealthy(Context ctx) {
        return probe(ctx, "verify") == PROBE_HEALTHY;
    }

    // Probe cadence by state: NORMAL 5 min (detection), SUSPECT
    // 40 s (3 fails inside ~90-120 s), BACKUP/RECOVERING 60 s
    // (recovery). Pure.
    static long probeIntervalMsPure(int state) {
        if (state == Outage.SUSPECT) return 45 * 1000L;
        if (state == Outage.BACKUP || state == Outage.RECOVERING)
            return 60 * 1000L;
        return 5 * 60 * 1000L;
    }

    // One probe fed into the state machine. Internet proof is
    // fetched only after a failure that does not prove it
    // itself (stale/unknown-body answers already prove the
    // phone can reach the internet).
    static int evaluateOnce(Context ctx, String source) {
        int p = probe(ctx, source);
        boolean internetOk = p == PROBE_STALE
            || p == PROBE_UNKNOWN_BODY
            || (p == PROBE_UNREACHABLE && internetProof(ctx));
        int after = Outage.onProbe(ctx, p, internetOk, source);
        prefs(ctx).edit()
            .putLong("outageLastProbeAt", System.currentTimeMillis())
            .apply();
        return after;
    }

    // Full evaluation for alarm/app-open wakes: in SUSPECT it
    // keeps probing spaced 45 s inside this wake, so BACKUP
    // confirmation does not depend on the listener surviving.
    // Bounded: at most 3 probes. Healthy in BACKUP only counts
    // toward recovery; the service stop stays with the
    // emergency/manual windows as before.
    private static void evaluate(Context ctx, String source) {
        int after = evaluateOnce(ctx, source);
        int tries = 1;
        while (tries < 3 && (after == Outage.SUSPECT
                || (after == Outage.BACKUP
                    && prefs(ctx).getInt("outageHealthyStreak", 0)
                        == 1))) {
            try { Thread.sleep(CONFIRM_GAP_MS); }
            catch (InterruptedException e) { return; }
            after = evaluateOnce(ctx, source);
            tries++;
        }
        if (after == Outage.NORMAL) {
            SharedPreferences pr = prefs(ctx);
            if (pr.getBoolean("alwaysOn", false)
                    && System.currentTimeMillis() >= pr.getLong(
                        "alwaysOnEmergencyUntil", 0)
                    && !AlwaysOnService.shouldBeOn(ctx))
                AlwaysOnService.stop(ctx);
        }
    }

    static boolean bgHealthDue(long nowMs, long lastBgMs) {
        return lastBgMs <= 0 || nowMs - lastBgMs >= BG_THROTTLE_MS;
    }

    // Background probe (alarm chain): cadence follows the
    // state, not the old flat 12 min, so a Cloudflare outage
    // is detected within ~5 min + confirm time even with the
    // app closed and the listener dead.
    public static void backgroundHealthCheck(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        long now = System.currentTimeMillis();
        isServerDown(app); // upgrade migration, if any
        long interval = probeIntervalMsPure(Outage.state(app));
        if (freshWithin(pr.getLong("bgServerHealthAt", 0), now,
                interval))
            return;
        if (!CHECKING.compareAndSet(false, true)) return;
        try {
            pr.edit().putLong("bgServerHealthAt", now).apply();
            evaluate(app, "background");
        } finally { CHECKING.set(false); }
    }

    // Listener-tick probe: single probe, no sleeping; the
    // streak lives in prefs so ticks 40-60 s apart confirm.
    public static void maybeProbe(Context ctx, String source) {
        maybeProbe(ctx, source, false);
    }

    public static void maybeProbe(Context ctx, String source,
            boolean force) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        long now = System.currentTimeMillis();
        if (!force && freshWithin(
                pr.getLong("outageLastProbeAt", 0), now,
                probeIntervalMsPure(Outage.state(app))))
            return;
        if (!CHECKING.compareAndSet(false, true)) return;
        try { evaluateOnce(app, source); }
        finally { CHECKING.set(false); }
    }

    public static void maybeProbeAsync(final Context ctx,
            final String source, final boolean force) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            try { maybeProbe(app, source, force); }
            catch (Throwable ignored) {}
        }}).start();
    }

    public static void checkAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        long now = System.currentTimeMillis();
        // App open: probe unless one just ran; in any non-NORMAL
        // state always probe (recovery/confirm must not wait).
        if (Outage.state(app) == Outage.NORMAL
                && freshWithin(pr.getLong("serverCheckAt", 0),
                    now, THROTTLE_MS))
            return;
        if (!CHECKING.compareAndSet(false, true)) return;
        try {
            new Thread(new Runnable() { public void run() {
              try { evaluate(app, "app-open"); }
              finally { CHECKING.set(false); }
            }}).start();
        } catch (Throwable t) { CHECKING.set(false); }
    }
}
