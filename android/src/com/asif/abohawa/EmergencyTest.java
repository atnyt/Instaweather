package com.asif.abohawa;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// v3.77 Emergency test: ON hole asol sev3 poth (notification,
// loop sound, vibration, Stop, monitoring, graph red), OFF
// hole sound bondho, graph sabhabik, status clear. Delayed
// test exact alarm-clock diye 2 minute pore eki poth chalay,
// remove+lock proof. Canonical test ID: duplicate alarm
// window renew kore na. Volume tar-i, app baray na.
public class EmergencyTest {
    static final String ACTION_FIRE =
        "com.asif.abohawa.EMERGENCY_TEST_FIRE";
    static final long DELAY_MS = 2 * 60 * 1000L;
    static final int NOTIF_ID = 1098;
    static final int REQ = 2098;

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }
    static boolean isOn(Context ctx) {
        return prefs(ctx).getBoolean("emergTestOn", false);
    }
    static boolean isScheduled(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        return pr.getLong("emergTestDueAt", 0)
            > System.currentTimeMillis()
            && "scheduled".equals(pr.getString("emergTestStatus",""));
    }
    // Graph emergency dekhabe test ON thakle ba asol emergency
    // window khola thakle.
    static boolean graphEmergency(Context ctx) {
        return isOn(ctx) || EmergencyCoordinator.isWindowOpen(ctx);
    }
    static String newId(long now) { return "emerg-test-" + now; }

    public static boolean startNow(Context ctx) {
        Context app = ctx.getApplicationContext();
        long now = System.currentTimeMillis();
        cancelAlarm(app);
        String id = newId(now);
        prefs(app).edit()
            .putBoolean("emergTestOn", true)
            .putString("emergTestId", id)
            .putString("emergTestStatus", "running")
            .putLong("emergTestStartedAt", now)
            .putLong("emergTestDueAt", 0)
            .putLong("emergTestFiredAt", now)
            .putString("emergTestFiredSource", "manual")
            .commit();
        return fire(app, id);
    }

    // Delayed: tap, remove+lock, 2 minute pore exact alarm.
    // Returns due time or -1.
    public static long scheduleDelayed(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (isOn(app)) stop(app); // running test age bondho, overlap na
        long now = System.currentTimeMillis();
        long due = now + DELAY_MS;
        String id = newId(now);
        prefs(app).edit()
            .putBoolean("emergTestOn", false)
            .putString("emergTestId", id)
            .putString("emergTestStatus", "scheduled")
            .putLong("emergTestDueAt", due)
            .commit();
        // v3.78 listener tick primary, staggered exact alarm
        // backup due/+15s/+45s same canonical ID.
        armAlarm(app, id, due, REQ);
        armAlarm(app, id, due + 15000L, REQ + 2);
        armAlarm(app, id, due + 45000L, REQ + 3);
        return due;
    }

    static boolean armAlarm(Context app, String id, long due, int req) {
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(
                Context.ALARM_SERVICE);
            if (am == null) return false;
            Intent i = new Intent(app, AlarmReceiver.class);
            i.setAction(ACTION_FIRE);
            i.putExtra("emerg_test_id", id);
            PendingIntent pi = PendingIntent.getBroadcast(app, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                | PendingIntent.FLAG_IMMUTABLE);
            try {
                Intent show = new Intent(app, MainActivity.class);
                PendingIntent showPi = PendingIntent.getActivity(
                    app, req + 10, show,
                    PendingIntent.FLAG_UPDATE_CURRENT
                    | PendingIntent.FLAG_IMMUTABLE);
                am.setAlarmClock(
                    new AlarmManager.AlarmClockInfo(due, showPi), pi);
                return true;
            } catch (Exception e) {
                if (Build.VERSION.SDK_INT >= 31
                        && am.canScheduleExactAlarms())
                    am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, due, pi);
                else if (Build.VERSION.SDK_INT >= 23)
                    am.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, due, pi);
                else am.set(AlarmManager.RTC_WAKEUP, due, pi);
                return true;
            }
        } catch (Exception e) { return false; }
    }

    static void cancelAlarm(Context app) {
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(
                Context.ALARM_SERVICE);
            for (int req : new int[]{REQ, REQ + 2, REQ + 3}) {
                Intent i = new Intent(app, AlarmReceiver.class);
                i.setAction(ACTION_FIRE);
                PendingIntent pi = PendingIntent.getBroadcast(app, req, i,
                    PendingIntent.FLAG_UPDATE_CURRENT
                    | PendingIntent.FLAG_IMMUTABLE);
                if (am != null) am.cancel(pi);
            }
        } catch (Exception ignored) {}
    }

    // Alarm fire: purono/stale ID hole kichu na (OFF kore dile
    // scheduled alarm batil). Same ID duplicate hole coordinator
    // renew kore na.
    public static void onAlarm(Context ctx, String id) {
        fireDue(ctx, id, "alarm");
    }
    // v3.78 listener heartbeat tick due fire: host alarm
    // registry nirbhor na, listener beche thaklei fire.
    public static void listenerTick(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (!"scheduled".equals(pr.getString("emergTestStatus","")))
            return;
        long due = pr.getLong("emergTestDueAt", 0);
        if (due > 0 && System.currentTimeMillis() >= due)
            fireDue(ctx, pr.getString("emergTestId",""), "listener");
    }
    static synchronized void fireDue(Context ctx, String id,
            String source) {
        Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        if (id == null || !id.equals(pr.getString("emergTestId","")))
            return;
        if (!"scheduled".equals(pr.getString("emergTestStatus","")))
            return;
        long now = System.currentTimeMillis();
        pr.edit().putBoolean("emergTestOn", true)
            .putString("emergTestStatus", "running")
            .putLong("emergTestStartedAt", now)
            .putLong("emergTestFiredAt", now)
            .putString("emergTestFiredSource", source)
            .putLong("emergTestDueAt", 0).commit();
        cancelAlarm(app);
        fire(app, id);
    }

    static boolean fire(Context app, String id) {
        return WeatherEngine.notifyAlertSev(app,
            "Emergency test",
            "Test emergency alert. Loop sound cholbe, Stop dile "
            + "thambe. Volume tomar set kora-tai bajbe.",
            NOTIF_ID, 3, id);
    }

    // OFF: sound bondho, notification sorano, scheduled alarm
    // batil, test window clear (asol emergency window thakle
    // seta chhowa hobe na), graph sabhabik.
    public static void stop(Context ctx) {
        Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        String id = pr.getString("emergTestId", "");
        cancelAlarm(app);
        pr.edit().putBoolean("emergTestOn", false)
            .putString("emergTestStatus", "stopped")
            .putLong("emergTestDueAt", 0)
            .putLong("emergTestStoppedAt",
                System.currentTimeMillis()).commit();
        try { DirectSound.stopAndReset(app); }
        catch (Exception ignored) {}
        try {
            NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Exception ignored) {}
        EmergencyCoordinator.clearIfTest(app, id);
    }

    public static String statusLine(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        String st = pr.getString("emergTestStatus", "");
        SimpleDateFormat tf = new SimpleDateFormat("HH:mm:ss",
            Locale.US);
        if (isOn(ctx) && "running".equals(st))
            return "Emergency test: RUNNING since " + tf.format(
                new Date(pr.getLong("emergTestStartedAt", 0)))
                + " fired via " + pr.getString(
                    "emergTestFiredSource", "manual")
                + " - OFF korlei sabhabik";
        if (isScheduled(ctx))
            return "Emergency test: scheduled " + tf.format(
                new Date(pr.getLong("emergTestDueAt", 0)))
                + " - remove + lock koro";
        if ("stopped".equals(st))
            return "Emergency test: stopped - sabhabik";
        if ("failed".equals(st))
            return "Emergency test: failed - exact alarm allow koro";
        return "Emergency test: off - sabhabik";
    }
}
