package com.asif.abohawa;
import android.content.Context;
import android.content.SharedPreferences;
// v3.83 all-wake reconcile: whichever wake fires first (screen-on,
// net-return, boot, push) runs ONE debounced single-flight pass:
// local pending, location, stale check, prefetch. Duplicate wakes
// inside the debounce window join/skip, never double-fetch.
public class Reconcile {
    private static final Object LOCK = new Object();
    private static boolean running = false;
    private static long lastAt = 0;
    static boolean shouldRun(long now, long last, boolean isRunning) {
        return !isRunning && (last <= 0 || now - last >= 30 * 1000L);
    }
    public static void wake(final Context ctx, final String why) {
        final Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (!shouldRun(now, lastAt, running)) return;
            running = true; lastAt = now;
        }
        Thread reconcileThread = new Thread(new Runnable() { public void run() {
            try {
                SharedPreferences pr = WeatherEngine.p(app);
                pr.edit().putLong("reconcileAt", System.currentTimeMillis())
                    .putString("reconcileWhy", why == null ? "" : why).apply();
                boolean interactive = PendingAlerts.interactive(app);
                try { PendingAlerts.flushLocal(app,
                    System.currentTimeMillis(), interactive); } catch (Throwable ignored) {}
                try { ServerWatch.maybeProbeAsync(app,
                    "reconcile-" + why, false); } catch (Throwable ignored) {}
                try { WeatherEngine.maybeAutoUpdateLocation(app); }
                catch (Throwable ignored) {}
                long lastCheck = pr.getLong("lastCheck", 0);
                // Toggle absoluteness: screen-on/off check OFF
                // means reconcile must not run that check either.
                // Server-down BACKUP is the explicit exception:
                // the app is primary then.
                boolean checkAllowed = ServerWatch.isServerDown(app)
                    || pr.getBoolean(interactive
                        ? "sysScreenOn" : "sysScreenOff", true);
                if (checkAllowed
                        && System.currentTimeMillis() - lastCheck > 3 * 60 * 1000L) {
                    try { WeatherEngine.check(app, true); }
                    catch (Throwable ignored) {}
                }
                if (!ServerWatch.isServerDown(app)
                        && pr.getBoolean("sysPrefetch", true)) {
                    try { PendingAlerts.prefetch(app); }
                    catch (Throwable ignored) {}
                }
            } finally {
                synchronized (LOCK) { running = false; }
            }
        }});
        try { reconcileThread.start(); }
        catch (Throwable t) {
            synchronized (LOCK) { running = false; }
        }
    }
}
