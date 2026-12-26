package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// Decisive alarm test v3.48: ONE exact alarm-clock alarm, armed
// while the app is foreground, and nothing else. No Always-on
// service is started, no watchdog/revival alarm is armed for
// this test, and no server push is used. The user then removes
// the app from recents and locks the screen. If the alarm
// fires on time, the container's alarm registry survived
// remove + screen off, so a periodic revival chain is worth
// building. If it does not fire, the verdict is written as
// FAIL when the app is next opened (recovery), because a dead
// alarm cannot report its own death. Notification arrival
// alone is never the verdict: fired time, pid change /
// activity-destroyed (remove proof) and screen state at fire
// time are recorded first, then judged.
// Limits: one 2-minute PASS does not prove overnight or
// 60-minute emergency survival; host kill / force-stop can
// still block the alarm, and that absence is the honest FAIL.
// The regular 3-minute check chain stays armed as in normal
// use; if a chain alarm fires inside the window that is
// recorded too, since it is the same alarm registry.
public class AlarmTest {
    static final long DELAY_MS = 2 * 60 * 1000L;
    static final long LATE_OK_MS = 60 * 1000L;
    static final long RECOVER_GRACE_MS = 90 * 1000L;
    static final long BLOCK_GRACE_MS = 5 * 60 * 1000L;

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }
    static boolean active(Context ctx) {
        long due = prefs(ctx).getLong("alarmTestDueAt", 0);
        return due > 0 && prefs(ctx).getString("alarmTestVerdict", "")
            .length() == 0;
    }
    // Blocking check for BgTest only: a killed process never
    // writes a verdict, so blocking must expire or BgTest is
    // locked out forever. active() stays expiry-free so late
    // fire / recoverIfExpired still record the honest FAIL.
    static boolean blocking(long due, boolean verdictEmpty, long now) {
        return due > 0 && verdictEmpty && now < due + BLOCK_GRACE_MS;
    }
    static boolean activeBlocking(Context ctx) {
        long due = prefs(ctx).getLong("alarmTestDueAt", 0);
        boolean empty = prefs(ctx).getString("alarmTestVerdict", "")
            .length() == 0;
        return blocking(due, empty, System.currentTimeMillis());
    }

    // Returns due time, -1 on failure, -2 if Always-on / the
    // Background test is running (test would not be pure: a
    // live service could keep the process alive and mask it).
    static long start(Context ctx) {
        if (AlwaysOnService.shouldBeOn(ctx)
                || AlwaysOnService.isReallyOn(ctx)
                || BgTest.active(ctx))
            return -2;
        long now = System.currentTimeMillis();
        long due = now + DELAY_MS;
        boolean committed = prefs(ctx).edit()
            .putLong("alarmTestSession", now)
            .putLong("alarmTestStartAt", now)
            .putLong("alarmTestDueAt", due)
            .putInt("alarmTestPid", android.os.Process.myPid())
            .putBoolean("alarmTestDestroyed", false)
            .putLong("alarmTestFiredAt", 0)
            .putLong("alarmTestChainAt", 0)
            .remove("alarmTestVerdict").remove("alarmTestDetail")
            .remove("alarmTestScreen").remove("alarmTestRemoved")
            .commit();
        if (!committed) return -1;
        if (!Scheduler.scheduleAlarmTest(ctx, now, due)) {
            prefs(ctx).edit().remove("alarmTestDueAt").commit();
            return -1;
        }
        return due;
    }

    static void recordDestroyed(Context ctx) {
        try {
            if (active(ctx))
                prefs(ctx).edit()
                    .putBoolean("alarmTestDestroyed", true).commit();
        } catch (Exception ignored) {}
    }
    // A regular check-chain alarm firing inside the window is
    // the same registry surviving; record it, never hide it.
    static void recordChainAlarm(Context ctx) {
        try {
            SharedPreferences pr = prefs(ctx);
            if (active(ctx)
                    && System.currentTimeMillis()
                        < pr.getLong("alarmTestDueAt", 0)
                    && pr.getLong("alarmTestChainAt", 0) == 0)
                pr.edit().putLong("alarmTestChainAt",
                    System.currentTimeMillis()).commit();
        } catch (Exception ignored) {}
    }

    // Pure verdict (unit-tested). Returns
    // {verdict, screenLine, removeLine, detail}.
    static String[] evaluate(long due, long firedAt,
            boolean removedFlag, boolean pidChanged,
            boolean screenOffAtFire, boolean chainFired) {
        boolean removed = removedFlag || pidChanged;
        String screenLine = firedAt > 0 && screenOffAtFire
            ? "Screen off: PASS"
            : "Screen off: FAIL (screen was on at fire time)";
        String removeLine = removed
            ? "App removed: PASS"
            : "App removed: INCONCLUSIVE (remove not proven)";
        String verdict;
        if (firedAt <= 0) {
            verdict = "FAIL";
            screenLine = "Screen off: INCONCLUSIVE (alarm never fired)";
        } else if (!removed || !screenOffAtFire) {
            verdict = "INCONCLUSIVE";
        } else if (firedAt <= due + LATE_OK_MS) {
            verdict = "PASS";
        } else {
            verdict = "PASS-late";
        }
        long delaySec = firedAt > 0
            ? Math.round((firedAt - due) / 1000.0) : 0;
        String detail = firedAt > 0
            ? "Alarm fired " + delaySec + "s after due time, "
                + (pidChanged ? "process restarted" : "same process")
                + (chainFired
                    ? ", regular check alarm also fired in window."
                    : ".")
            : "Alarm did not fire before the app was opened again"
                + (chainFired
                    ? ", but a regular check alarm fired in window."
                    : ".");
        return new String[]{verdict, screenLine, removeLine, detail};
    }

    private static void writeVerdict(Context ctx, long firedAt,
            boolean screenOffAtFire) {
        SharedPreferences pr = prefs(ctx);
        long due = pr.getLong("alarmTestDueAt", 0);
        boolean pidChanged = pr.getInt("alarmTestPid", 0) != 0
            && pr.getInt("alarmTestPid", 0)
                != android.os.Process.myPid();
        String[] r = evaluate(due, firedAt,
            pr.getBoolean("alarmTestDestroyed", false), pidChanged,
            screenOffAtFire, pr.getLong("alarmTestChainAt", 0) > 0);
        String time = new SimpleDateFormat("hh:mm a", Locale.ENGLISH)
            .format(new Date());
        pr.edit()
            .putString("alarmTestVerdict", r[0])
            .putString("alarmTestScreen", r[1])
            .putString("alarmTestRemoved", r[2])
            .putString("alarmTestDetail", r[3])
            .putLong("alarmTestFiredAt", firedAt)
            .putLong("alarmTestVerdictAt", System.currentTimeMillis())
            .commit();
        WeatherEngine.notifyAlert(ctx, "Alarm test",
            "Alarm test: " + r[0] + "\n" + r[1] + "\n" + r[2]
                + "\n" + r[3] + "\nAlarm test - " + time + ".", 9003);
    }

    // Called synchronously from AlarmReceiver before anything
    // else runs, so no weather check / revival can mask it.
    static void fired(Context ctx, long session) {
        try {
            SharedPreferences pr = prefs(ctx);
            if (session != 0
                    && pr.getLong("alarmTestSession", 0) != session)
                return;
            if (!active(ctx)) return;
            PowerManager pm = (PowerManager) ctx.getSystemService(
                Context.POWER_SERVICE);
            boolean screenOff = pm == null || !pm.isInteractive();
            writeVerdict(ctx, System.currentTimeMillis(), screenOff);
        } catch (Exception ignored) {}
    }

    // No fire by due + grace and the app is alive again (user
    // opened it, or a chain alarm woke it): honest FAIL.
    static boolean recoverIfExpired(Context ctx) {
        try {
            SharedPreferences pr = prefs(ctx);
            long due = pr.getLong("alarmTestDueAt", 0);
            if (due <= 0 || !active(ctx)) return false;
            if (System.currentTimeMillis() < due + RECOVER_GRACE_MS)
                return false;
            writeVerdict(ctx, 0, false);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
