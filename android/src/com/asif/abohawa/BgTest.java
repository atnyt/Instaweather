package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;

// Background test v3.46: one click runs the REAL Always-on
// emergency path (same AlwaysOnService, same hidden silent
// notification, same 3-minute local check loop) with only the
// trigger artificial: a persisted 3-minute test-emergency
// window. No server push is used, so a PASS proves the app
// itself survived / revived after recents-remove + screen off,
// which is exactly what server-down emergency needs.
// Proof is a heartbeat log written every 10 seconds by the
// service (time, pid, screen on/off), committed to disk so a
// process kill cannot erase it. Revival alarms are
// PRE-scheduled at click time (60/90/120/150s watchdogs that
// revive only if the heartbeat is stale, final alarm at 180s),
// never armed inside onTaskRemoved, so they exist even if the
// container kills the process before any callback runs. The
// first 60s have no rescue alarm: pure survival evidence.
// The verdict is computed from the log BEFORE the result
// notification is posted, because the final alarm itself can
// wake a dead app; notification arrival alone is never PASS.
// Limits: HarmonyOS container host kill / force-stop can still
// block every alarm; then no result notification arrives and
// that absence is the honest result. 3-minute PASS does not
// prove overnight survival.
public class BgTest {
    static final long DURATION_MS = 3 * 60 * 1000L;
    static final long BEAT_MS = 10 * 1000L;
    static final long GAP_OK_MS = 25 * 1000L;
    // v3.49: remove and screen-off are SEPARATE tests, so one
    // variable is measured at a time (combined remove+lock
    // masked which one killed the service). Alarm test stays
    // the combined decisive test.
    static final String MODE_REMOVE = "remove";
    static final String MODE_SCREEN = "screen";
    private static final Object LOCK = new Object();

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }
    static boolean active(Context ctx) {
        long end = prefs(ctx).getLong("bgTestEndAt", 0);
        return end > 0 && System.currentTimeMillis() < end;
    }
    static boolean activeOrJustEnded(Context ctx) {
        long end = prefs(ctx).getLong("bgTestEndAt", 0);
        return end > 0 && System.currentTimeMillis() < end + 30000;
    }

    // Start from the click, while the app is foreground (Android
    // 12+ restricts background FGS starts). State is committed,
    // alarms pre-scheduled, then the real service is launched.
    // Returns the result time (end), or -1 on failure.
    static long start(Context ctx) { return start(ctx, MODE_REMOVE); }
    // Returns end, -1 failure, -2 another test running (Alarm
    // test purity: a live service would mask its result, and
    // vice versa).
    static long start(Context ctx, String mode) {
        if (AlarmTest.active(ctx) || active(ctx)) return -2;
        long now = System.currentTimeMillis();
        long end = now + DURATION_MS;
        SharedPreferences pr = prefs(ctx);
        long prevEmergency = pr.getLong("alwaysOnEmergencyUntil", 0);
        boolean committed = pr.edit()
            .putLong("bgTestSession", now)
            .putLong("bgTestStartAt", now)
            .putLong("bgTestEndAt", end)
            .putLong("bgTestAt", end)
            .putInt("bgTestPid", android.os.Process.myPid())
            .putBoolean("bgTestDestroyed", false)
            .putLong("bgTestScreenOffAt", 0)
            .putLong("bgTestTaskRemovedAt", 0)
            .putLong("bgTestLoopAt", 0)
            .putLong("bgTestCheckAt", 0)
            .putLong("bgTestPrevEmergencyUntil", prevEmergency)
            .putString("bgTestLog", "")
            .putString("bgTestMode", mode)
            .remove("bgTestScreen").remove("bgTestRemoved")
            .remove("bgTestVerdict").remove("bgTestDetail")
            .commit();
        if (!committed) return -1;
        if (!Scheduler.scheduleBackgroundTestAlarms(ctx, now, end)) {
            pr.edit().remove("bgTestEndAt").remove("bgTestAt").commit();
            return -1;
        }
        // Artificial emergency window = the real emergency path:
        // shouldBeOn(), the loop's healthy-server break, and the
        // ServerWatch/PushReceiver stop guards all key off this.
        AlwaysOnService.startTest(ctx, end);
        return end;
    }

    // First 60s: no rescue revival (pure survival evidence),
    // unless a real server-down state needs production revival.
    static boolean survivalPhase(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long start = pr.getLong("bgTestStartAt", 0);
        return active(ctx) && start > 0
            && System.currentTimeMillis() - start < 60000
            && !pr.getBoolean("serverDown", false);
    }

    static void beat(Context ctx) {
        synchronized (LOCK) {
            try {
                SharedPreferences pr = prefs(ctx);
                if (!activeOrJustEnded(ctx)) return;
                PowerManager pm = (PowerManager) ctx.getSystemService(
                    Context.POWER_SERVICE);
                int screen = (pm != null && pm.isInteractive()) ? 1 : 0;
                long now = System.currentTimeMillis();
                String log = pr.getString("bgTestLog", "");
                if (log.length() > 6000) return;
                String entry = now + "," + android.os.Process.myPid()
                    + "," + screen + ";";
                pr.edit().putString("bgTestLog", log + entry)
                    .putLong("bgTestLastBeatAt", now).commit();
                if (screen == 0
                        && pr.getLong("bgTestScreenOffAt", 0) == 0)
                    pr.edit().putLong("bgTestScreenOffAt", now).commit();
            } catch (Exception ignored) {}
        }
    }

    static void recordScreenOff(Context ctx) {
        try {
            if (!activeOrJustEnded(ctx)) return;
            SharedPreferences pr = prefs(ctx);
            if (pr.getLong("bgTestScreenOffAt", 0) == 0)
                pr.edit().putLong("bgTestScreenOffAt",
                    System.currentTimeMillis()).commit();
        } catch (Exception ignored) {}
    }
    static void recordTaskRemoved(Context ctx) {
        try {
            if (!activeOrJustEnded(ctx)) return;
            prefs(ctx).edit().putLong("bgTestTaskRemovedAt",
                System.currentTimeMillis()).commit();
        } catch (Exception ignored) {}
    }
    static void recordDestroyed(Context ctx) {
        try {
            if (!activeOrJustEnded(ctx)) return;
            prefs(ctx).edit().putBoolean("bgTestDestroyed", true).commit();
        } catch (Exception ignored) {}
    }
    static void recordLoop(Context ctx, boolean checked) {
        try {
            if (!activeOrJustEnded(ctx)) return;
            SharedPreferences.Editor e = prefs(ctx).edit()
                .putLong("bgTestLoopAt", System.currentTimeMillis());
            if (checked)
                e.putLong("bgTestCheckAt", System.currentTimeMillis());
            e.commit();
        } catch (Exception ignored) {}
    }

    // Pre-scheduled watchdog: revive only on a stale heartbeat,
    // so a continuously-alive service is never rescued/masked.
    static void watchdog(Context ctx, long session) {
        try {
            SharedPreferences pr = prefs(ctx);
            if (pr.getLong("bgTestSession", 0) != session) return;
            long now = System.currentTimeMillis();
            long end = pr.getLong("bgTestEndAt", 0);
            if (end <= 0 || now >= end - 10000) return;
            long last = pr.getLong("bgTestLastBeatAt", 0);
            if (last == 0 || now - last > GAP_OK_MS) {
                // Screen-off CPU sleep also makes the heartbeat
                // stale while the service is alive. This alarm
                // woke the CPU; give the beat thread 12s to beat
                // again before calling it death and reviving.
                try { Thread.sleep(12000); } catch (Exception e) {}
                long last2 = prefs(ctx).getLong("bgTestLastBeatAt", 0);
                if (last2 > last) return; // alive, was only asleep
                pr.edit().putLong("bgTestWatchdogReviveAt",
                    System.currentTimeMillis()).commit();
                AlwaysOnService.revive(ctx);
            }
        } catch (Exception ignored) {}
    }

    // Pure verdict from the heartbeat log (unit-tested).
    // Returns {verdict, screenLine, removeLine, detail}.
    static String[] evaluate(String log, long start, long end,
            long screenOffAt, boolean removedFlag) {
        return evaluate(log, start, end, screenOffAt, removedFlag,
            "combined");
    }
    static String[] evaluate(String log, long start, long end,
            long screenOffAt, boolean removedFlag, String mode) {
        ArrayList<Long> times = new ArrayList<>();
        HashSet<Integer> pids = new HashSet<>();
        int screenOffBeats = 0;
        if (log != null) {
            for (String e : log.split(";")) {
                if (e.length() == 0) continue;
                String[] f = e.split(",");
                if (f.length < 3) continue;
                try {
                    long t = Long.parseLong(f[0]);
                    if (t < start - 5000 || t > end + 30000) continue;
                    times.add(t);
                    pids.add(Integer.parseInt(f[1]));
                    if ("0".equals(f[2])) screenOffBeats++;
                } catch (Exception ignored) {}
            }
        }
        long maxGap = 0;
        for (int i = 1; i < times.size(); i++)
            maxGap = Math.max(maxGap, times.get(i) - times.get(i - 1));
        long lastBeat = times.isEmpty() ? 0 : times.get(times.size() - 1);
        boolean recovered = lastBeat >= end - GAP_OK_MS;
        boolean pidChanged = pids.size() > 1;
        boolean removed = removedFlag || pidChanged;
        // Screen-off proof: beats while off, or off long
        // enough with at least one off beat (CPU sleep makes
        // beats sparse; sparse is not death).
        boolean screenPass = screenOffBeats >= 2
            || (screenOffAt > 0 && end - screenOffAt >= 60000
                && screenOffBeats >= 1);
        String screenLine = screenPass ? "Screen off: PASS"
            : (screenOffAt > 0 || screenOffBeats > 0)
                ? "Screen off: INCONCLUSIVE (off too briefly)"
                : "Screen off: FAIL (screen was on)";
        String removeLine;
        if (!removed)
            removeLine = "App removed: INCONCLUSIVE (remove not proven)";
        else if (recovered && pidChanged)
            removeLine = "App removed: PASS (revived, longest gap "
                + Math.round(maxGap / 1000.0) + "s)";
        else
            removeLine = "App removed: PASS";
        String verdict;
        // Death first: heartbeat missing at the end is FAIL
        // even if remove/screen-off proof never got recorded
        // (host kill records nothing). INCONCLUSIVE is only
        // for a live service where the user action is unproven.
        boolean died = !recovered || times.size() < 5;
        boolean needScreen = !"remove".equals(mode);
        boolean needRemove = !"screen".equals(mode);
        if (died) verdict = "FAIL";
        else if ((needScreen && !screenPass)
                || (needRemove && !removed)) verdict = "INCONCLUSIVE";
        else if (pidChanged) verdict = "PASS-revived";
        // Same pid with a long gap = CPU sleep/freeze, not
        // death and not revival: the process survived.
        else verdict = "PASS-continuous";
        String detail = "Heartbeat " + times.size() + " beats, longest gap "
            + Math.round(maxGap / 1000.0) + "s, "
            + (pidChanged ? "process restarted" : "same process")
            + ", screen-off beats " + screenOffBeats + ".";
        return new String[]{verdict, screenLine, removeLine, detail};
    }

    static boolean recoverIfExpired(Context ctx){
        SharedPreferences pr=prefs(ctx); long end=pr.getLong("bgTestEndAt",0);
        if(end<=0||System.currentTimeMillis()<end) return false;
        finish(ctx,pr.getLong("bgTestSession",0)); return true;
    }
    // Final alarm: judge from the log first, persist, notify,
    // then end the artificial emergency (restoring any real
    // emergency window / server-down state untouched).
    static void finish(Context ctx, long session) {
        SharedPreferences pr = prefs(ctx);
        if (session != 0 && pr.getLong("bgTestSession", 0) != session)
            return;
        long start = pr.getLong("bgTestStartAt", 0);
        long end = pr.getLong("bgTestEndAt", 0);
        if (end <= 0) return;
        boolean removedFlag = pr.getBoolean("bgTestDestroyed", false)
            || pr.getLong("bgTestTaskRemovedAt", 0) > 0;
        String mode = pr.getString("bgTestMode", "combined");
        String[] r = evaluate(pr.getString("bgTestLog", ""), start, end,
            pr.getLong("bgTestScreenOffAt", 0), removedFlag, mode);
        String time = new SimpleDateFormat("hh:mm a", Locale.ENGLISH)
            .format(new Date());
        pr.edit()
            .putString("bgTestVerdict", r[0])
            .putString("bgTestScreen", r[1])
            .putString("bgTestRemoved", r[2])
            .putString("bgTestDetail", r[3])
            .putLong("bgTestFiredAt", System.currentTimeMillis())
            .remove("bgTestAt").remove("bgTestEndAt")
            .commit();
        String label = "screen".equals(mode)
            ? "Screen off test" : "Background test";
        boolean sent = WeatherEngine.notifyAlert(ctx, label,
            label + ": " + r[0] + "\n" + r[1] + "\n" + r[2]
                + "\n" + r[3] + "\n" + label + " - " + time + ".", 9002);
        if (!sent)
            pr.edit().putLong("bgTestFailedAt",
                System.currentTimeMillis()).commit();
        long prev = pr.getLong("bgTestPrevEmergencyUntil", 0);
        long now = System.currentTimeMillis();
        pr.edit().putLong("alwaysOnEmergencyUntil",
            prev > now ? prev : 0).commit();
        if (!pr.getBoolean("serverDown", false) && prev <= now)
            AlwaysOnService.stop(ctx);
    }
}
