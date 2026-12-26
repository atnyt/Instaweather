package com.asif.abohawa;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// v3.77 Emergency test: ON hole asol sev3 poth (notification,
// loop sound, vibration, Stop, monitoring, graph red), OFF
// hole sound bondho, graph sabhabik, status clear. Delayed
// test exact alarm-clock diye 30 second pore eki poth chalay,
// remove+lock proof. Canonical test ID: duplicate alarm
// window renew kore na. Volume tar-i, app baray na.
public class EmergencyTest {
    static final String ACTION_FIRE =
        "com.asif.abohawa.EMERGENCY_TEST_FIRE";
    static final long DELAY_MS = 30 * 1000L;
    static final int NOTIF_ID = 1098;
    static final int REQ = 2098;
    // v3.79 wake lock delayed: tap thekei due porjonto partial
    // wake lock, listener tick 5s, sesh tick exact due-te.
    // Panel note na, battery khoroch shudhu 30 second window.
    static final long TICK_MS = 5 * 1000L;
    private static PowerManager.WakeLock delayWakeLock;
    private static Handler delayHandler;
    private static Runnable delayTick;
    static long nextTickDelayMs(long now, long due) {
        if (due <= now) return 0;
        return Math.min(TICK_MS, due - now);
    }
    // Pure v3.80: fired-due delay second-e, round kore.
    static long delaySec(long due, long fired) {
        if (due <= 0 || fired <= 0) return 0;
        return Math.round((fired - due) / 1000.0);
    }
    static long wakeHoldMs(long now, long due) {
        return Math.max(0, due - now) + 75 * 1000L;
    }
    static synchronized void acquireDelayWakeLock(Context app,
            long due) {
        try {
            long now = System.currentTimeMillis();
            if (delayWakeLock != null && delayWakeLock.isHeld()
                    && prefs(app).getLong(
                        "emergTestWakeLockUntil", 0) >= due)
                return;
            releaseDelayWakeLockLocked(app);
            PowerManager pm = (PowerManager) app.getSystemService(
                Context.POWER_SERVICE);
            if (pm == null) return;
            delayWakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "abohawa:emergdelay");
            delayWakeLock.setReferenceCounted(false);
            long hold = wakeHoldMs(now, due);
            delayWakeLock.acquire(hold);
            prefs(app).edit()
                .putBoolean("emergTestWakeLockHeld", true)
                .putLong("emergTestWakeLockAt", now)
                .putLong("emergTestWakeLockUntil", now + hold)
                .apply();
        } catch (Exception ignored) {}
    }
    static synchronized void releaseDelayWakeLock(Context app) {
        releaseDelayWakeLockLocked(app);
    }
    private static void releaseDelayWakeLockLocked(Context app) {
        try {
            if (delayHandler != null && delayTick != null)
                delayHandler.removeCallbacks(delayTick);
        } catch (Exception ignored) {}
        try {
            if (delayWakeLock != null && delayWakeLock.isHeld())
                delayWakeLock.release();
        } catch (Exception ignored) {}
        delayWakeLock = null;
        try {
            prefs(app).edit()
                .putBoolean("emergTestWakeLockHeld", false)
                .putLong("emergTestWakeLockReleasedAt",
                    System.currentTimeMillis()).apply();
        } catch (Exception ignored) {}
    }
    static synchronized void startDelayTicker(final Context app) {
        try {
            if (delayHandler == null)
                delayHandler = new Handler(Looper.getMainLooper());
            if (delayTick != null)
                delayHandler.removeCallbacks(delayTick);
            delayTick = new Runnable() { public void run() {
                listenerTick(app);
                SharedPreferences pr = prefs(app);
                if ("scheduled".equals(
                        pr.getString("emergTestStatus", ""))) {
                    long due = pr.getLong("emergTestDueAt", 0);
                    acquireDelayWakeLock(app, due);
                    delayHandler.postDelayed(this,
                        nextTickDelayMs(
                            System.currentTimeMillis(), due));
                }
            }};
            SharedPreferences pr = prefs(app);
            long due = pr.getLong("emergTestDueAt", 0);
            delayHandler.postDelayed(delayTick,
                nextTickDelayMs(System.currentTimeMillis(), due));
        } catch (Exception ignored) {}
    }
    // Process restart / listener reconnect / screen-on: scheduled
    // thakle wake lock + ticker abar arm, due par hole fire.
    static void ensureDelayWindow(Context ctx) {
        Context app = ctx.getApplicationContext();
        SharedPreferences pr = prefs(app);
        if (!"scheduled".equals(pr.getString("emergTestStatus","")))
            return;
        long due = pr.getLong("emergTestDueAt", 0);
        if (due > 0 && System.currentTimeMillis() >= due) {
            listenerTick(app);
            return;
        }
        acquireDelayWakeLock(app, due);
        startDelayTicker(app);
    }
    static long nextHeartbeatDelayMs(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (!"scheduled".equals(pr.getString("emergTestStatus","")))
            return 20 * 1000L;
        long due = pr.getLong("emergTestDueAt", 0);
        return Math.max(250L,
            nextTickDelayMs(System.currentTimeMillis(), due));
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }
    static final long AUTO_OFF_MS=120*1000L;
    static boolean isOn(Context ctx) {
        SharedPreferences pr=prefs(ctx);
        if(pr.getBoolean("emergTestOn",false)
                &&"running".equals(pr.getString("emergTestStatus",""))){
            long started=pr.getLong("emergTestStartedAt",0);
            long autoOff=pr.getLong("emergTestAutoOffAt",
                started>0?started+AUTO_OFF_MS:0);
            if(autoOff>0&&System.currentTimeMillis()>=autoOff){
                stop(ctx);
                prefs(ctx).edit().putString("emergTestStatus","auto-off").commit();
                return false;
            }
        }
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
        return isOn(ctx) || (EmergencyCoordinator.isWindowOpen(ctx)
            && !EmergencyCoordinator.isDismissed(ctx));
    }
    static String newId(long now) { return "emerg-test-" + now; }

    public static boolean startNow(Context ctx) {
        Context app = ctx.getApplicationContext();
        long now = System.currentTimeMillis();
        cancelAlarm(app);
        releaseDelayWakeLock(app);
        String id = newId(now);
        prefs(app).edit()
            .putBoolean("emergTestOn", true)
            .putString("emergTestId", id)
            .putString("emergTestStatus", "running")
            .putLong("emergTestStartedAt", now)
            .putLong("emergTestDueAt", 0)
            .putLong("emergTestLastDueAt", now)
            .putLong("emergTestScheduledAt", now)
            .putLong("emergTestFiredAt", now)
            .putLong("emergTestAutoOffAt", now+AUTO_OFF_MS)
            .putString("emergTestFiredSource", "manual")
            .commit();
        return fire(app, id);
    }

    // Delayed: tap, remove+lock, 30 second pore exact alarm.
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
            .putLong("emergTestLastDueAt", due)
            .putLong("emergTestScheduledAt", now)
            .putLong("emergTestFiredAt", 0)
            .putString("emergTestFiredSource", "")
            .commit();
        // v3.78 listener tick primary, staggered exact alarm
        // backup due/+15s/+45s same canonical ID.
        armAlarm(app, id, due, REQ);
        armAlarm(app, id, due + 15000L, REQ + 2);
        armAlarm(app, id, due + 45000L, REQ + 3);
        acquireDelayWakeLock(app, due);
        startDelayTicker(app);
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
        else if (due > 0) {
            acquireDelayWakeLock(ctx.getApplicationContext(), due);
        }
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
        long dueAt = pr.getLong("emergTestDueAt", 0);
        pr.edit().putBoolean("emergTestOn", true)
            .putLong("emergTestLastDueAt", dueAt)
            .putString("emergTestStatus", "running")
            .putLong("emergTestStartedAt", now)
            .putLong("emergTestFiredAt", now)
            .putLong("emergTestAutoOffAt", now+AUTO_OFF_MS)
            .putString("emergTestFiredSource", source)
            .putLong("emergTestDueAt", 0).commit();
        cancelAlarm(app);
        releaseDelayWakeLock(app);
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
        releaseDelayWakeLock(app);
        pr.edit().putBoolean("emergTestOn", false)
            .putString("emergTestStatus", "stopped")
            .putLong("emergTestDueAt", 0)
            .putLong("emergTestStoppedAt",
                System.currentTimeMillis()).commit();
        try { DirectSound.stopIfOwner(id); }
        catch (Exception ignored) {}
        try {
            NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Exception ignored) {}
        EmergencyCoordinator.clearIfTest(app, id);
    }

    // v3.80 details status, pending page-er moto: due,
    // fired, delay second, wake lock, listener heartbeat,
    // kon path-e fire, sound source/volume/silent/play time.
    // Sob phone default system, volume app baray na.
    public static String statusLine(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        String st = pr.getString("emergTestStatus", "");
        SimpleDateFormat tf = new SimpleDateFormat("HH:mm:ss",
            Locale.US);
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        if (isOn(ctx) && "running".equals(st))
            sb.append("Emergency test: RUNNING since ")
              .append(tf.format(new Date(
                  pr.getLong("emergTestStartedAt", 0))))
              .append(" - OFF korlei sabhabik");
        else if (isScheduled(ctx))
            sb.append("Emergency test: scheduled, "
                + "remove + lock koro");
        else if ("stopped".equals(st))
            sb.append("Emergency test: stopped - sabhabik");
        else if ("failed".equals(st))
            sb.append("Emergency test: failed - "
                + "exact alarm allow koro");
        else sb.append("Emergency test: off - sabhabik");
        long schedAt = pr.getLong("emergTestScheduledAt", 0);
        long due = pr.getLong("emergTestDueAt", 0);
        if (due <= 0) due = pr.getLong("emergTestLastDueAt", 0);
        sb.append("\nScheduled: ").append(schedAt > 0
            ? tf.format(new Date(schedAt)) : "-");
        sb.append("\nDue: ").append(due > 0
            ? tf.format(new Date(due)) : "-");
        if (isScheduled(ctx))
            sb.append(" (").append(Math.max(0,
                (due - now + 999) / 1000)).append("s baki)");
        long fired = pr.getLong("emergTestFiredAt", 0);
        String src = pr.getString("emergTestFiredSource", "");
        sb.append("\nFired: ").append(fired > 0
            ? tf.format(new Date(fired)) : "not yet");
        if (fired > 0) {
            sb.append(" via ").append(src.length() > 0
                ? src : "?");
            long d = delaySec(due, fired);
            sb.append(", delay ").append(d > 0
                ? "+" + d + "s late"
                : d < 0 ? d + "s early" : "on time");
        }
        boolean wlHeld = pr.getBoolean(
            "emergTestWakeLockHeld", false)
            && pr.getLong("emergTestWakeLockUntil", 0) > now;
        long wlAt = pr.getLong("emergTestWakeLockAt", 0);
        long wlUntil = pr.getLong("emergTestWakeLockUntil", 0);
        long wlRel = pr.getLong(
            "emergTestWakeLockReleasedAt", 0);
        sb.append("\nWake lock: ").append(wlHeld
            ? "wake lock held until "
                + tf.format(new Date(wlUntil))
            : "not held");
        if (wlAt > 0) sb.append(", acquired ")
            .append(tf.format(new Date(wlAt)));
        if (!wlHeld && wlRel > 0) sb.append(", released ")
            .append(tf.format(new Date(wlRel)));
        long hb = pr.getLong("listenerHeartbeatAt", 0);
        sb.append("\nListener heartbeat: ");
        if (hb > 0) sb.append(Math.max(0, (now - hb) / 1000))
            .append("s ago, count ")
            .append(pr.getLong("listenerHeartbeatCount", 0))
            .append(", max gap ")
            .append(pr.getLong("listenerMaxGapMs", 0) / 1000)
            .append("s");
        else sb.append("none yet");
        sb.append("\nEmergency min volume: ")
          .append(pr.getBoolean("emergMinVolume", false)
              ? "ON (tomar choice)" : "OFF")
          .append(", phone default system");
        sb.append("\n").append(DirectSound.detailsLine(ctx));
        return sb.toString();
    }
}
