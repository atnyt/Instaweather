package com.asif.abohawa;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

// Android API-stack test (v3.53), inside Panel Always-on test.
// Wi-Fi/WifiLock deliberately excluded (Asif removed it).
// At Start: arm a scheduled alert for +3 minutes (created by
// the running Always-on heartbeat path, so it only fires on
// time if the service survived remove+lock; if the host froze
// it, it fires late on thaw and the delay is recorded) and arm
// an expedited JobScheduler job due at +150 seconds as a
// redundant check/revival path (expedited jobs cannot take a
// minimum latency, so the heartbeat arms it when due; if the
// service is dead before then it is never armed and the status
// says so - that itself is evidence). All status values are
// per-test: heartbeat count and max gap reset at Start, and a
// stale wake-lock record is never shown as live proof.
// Full-screen intent is not used: on Android 14+ the
// permission is restricted mainly to calling/alarm apps, and
// it does not keep the service alive anyway.
public class ApiTest {
    static final long ALERT_DELAY_MS = 3 * 60 * 1000L;
    static final long EXPEDITED_DUE_MS = 150 * 1000L;
    static final long WINDOW_MS = 6 * 60 * 1000L;
    static final int JOB_ID = 3002;
    private static final Object LOCK = new Object();

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }
    static int batteryPct(Context ctx) {
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(
                Context.BATTERY_SERVICE);
            if (bm != null) {
                int lvl = bm.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (lvl >= 0 && lvl <= 100) return lvl;
            }
        } catch (Exception ignored) {}
        return -1;
    }
    static boolean screenOff(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(
                Context.POWER_SERVICE);
            return pm != null && !pm.isInteractive();
        } catch (Exception e) { return false; }
    }

    // Arm the test. Caller then starts Always-on for WINDOW_MS.
    static void start(Context ctx) {
        long now = System.currentTimeMillis();
        prefs(ctx).edit()
            .putLong("apiTestStartAt", now)
            .putLong("apiTestAlertAt", now + ALERT_DELAY_MS)
            .putLong("apiTestAlertFiredAt", 0)
            .putBoolean("apiTestAlertScreenOff", false)
            .putString("apiTestAlertState", "armed")
            .putLong("apiTestExpeditedDueAt", now + EXPEDITED_DUE_MS)
            .putLong("apiTestExpeditedScheduledAt", 0)
            .putLong("apiTestExpeditedFiredAt", 0)
            .putString("apiTestExpeditedState", "armed")
            .putLong("apiTestHeartbeatCount", 0)
            .putLong("apiTestMaxGapMs", 0)
            .putLong("apiTestLastBeatAt", 0)
            .putInt("apiTestBatteryStart", batteryPct(ctx))
            .commit();
    }
    static boolean active(Context ctx) {
        long start = prefs(ctx).getLong("apiTestStartAt", 0);
        return start > 0
            && System.currentTimeMillis() < start + WINDOW_MS + 60000L;
    }

    // Called from every Always-on heartbeat. Records per-test
    // count/max gap and fires due test actions exactly once.
    static void onBeat(Context ctx) {
        synchronized (LOCK) {
            try {
                SharedPreferences pr = prefs(ctx);
                long start = pr.getLong("apiTestStartAt", 0);
                if (start <= 0) return;
                long now = System.currentTimeMillis();
                if (now > start + WINDOW_MS + 60000L) return;
                long last = pr.getLong("apiTestLastBeatAt", 0);
                long maxGap = pr.getLong("apiTestMaxGapMs", 0);
                if (last > 0 && now > last)
                    maxGap = Math.max(maxGap, now - last);
                pr.edit()
                    .putLong("apiTestHeartbeatCount",
                        pr.getLong("apiTestHeartbeatCount", 0) + 1)
                    .putLong("apiTestMaxGapMs", maxGap)
                    .putLong("apiTestLastBeatAt", now)
                    .apply();
                maybeFireAlert(ctx, pr, now);
                maybeArmExpedited(ctx, pr, now);
            } catch (Exception ignored) {}
        }
    }

    private static void maybeFireAlert(Context ctx,
            SharedPreferences pr, long now) {
        long at = pr.getLong("apiTestAlertAt", 0);
        if (at <= 0 || now < at) return;
        if (pr.getLong("apiTestAlertFiredAt", 0) > 0) return;
        boolean off = screenOff(ctx);
        // Record first so a freeze during notify cannot refire.
        pr.edit().putLong("apiTestAlertFiredAt", now)
            .putBoolean("apiTestAlertScreenOff", off)
            .putString("apiTestAlertState", "firing").commit();
        boolean sent = WeatherEngine.notifyAlert(ctx,
            "Panel Always-on test",
            "Scheduled test alert. It was created 3 minutes "
                + "after Start, while the app was removed and "
                + "the screen locked.", 779);
        pr.edit().putString("apiTestAlertState",
            sent ? "sent" : "failed: alerts channel/DND/permission")
            .apply();
    }

    private static void maybeArmExpedited(Context ctx,
            SharedPreferences pr, long now) {
        long due = pr.getLong("apiTestExpeditedDueAt", 0);
        if (due <= 0 || now < due) return;
        if (pr.getLong("apiTestExpeditedScheduledAt", 0) > 0) return;
        if (!"armed".equals(pr.getString("apiTestExpeditedState", "")))
            return;
        if (Build.VERSION.SDK_INT < 31) {
            pr.edit().putString("apiTestExpeditedState",
                "unavailable: Android below 12").apply();
            return;
        }
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(
                Context.JOB_SCHEDULER_SERVICE);
            if (js == null) {
                pr.edit().putString("apiTestExpeditedState",
                    "unavailable: no JobScheduler").apply();
                return;
            }
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx, ApiJobService.class))
                .setExpedited(true)
                .build();
            int result = js.schedule(job);
            if (result == JobScheduler.RESULT_SUCCESS) {
                pr.edit()
                    .putLong("apiTestExpeditedScheduledAt", now)
                    .putString("apiTestExpeditedState", "scheduled")
                    .apply();
            } else {
                pr.edit().putString("apiTestExpeditedState",
                    "refused by system (quota or container)")
                    .apply();
            }
        } catch (Exception e) {
            pr.edit().putString("apiTestExpeditedState",
                "failed: " + e.getClass().getSimpleName()).apply();
        }
    }
}
