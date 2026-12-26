package com.asif.abohawa;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.service.notification.NotificationListenerService;

// v3.72 Emergency listener stack: sev3 emergency ekhon
// listener-er upore, Always-on panel display automatic bad.
// Ekta central window sob pothe (push / local check /
// pending-prefetch / offline queue) WeatherEngine.notifyAlertSev
// diye khole. Sound loop sorbochcho 60 second (DirectSound
// wake lock), monitoring window 60 minute nije auto-off.
// Duplicate alert window notun kore baray na. Stop/tap-e
// sound thame, monitoring chole. Panel note kokhonoi ashe na
// automatic pothe; manual/test Always-on dormant rollback.
public class EmergencyCoordinator {
    static final long SOUND_MS = 60 * 1000L;
    static final long WINDOW_MS = 60 * 60 * 1000L;
    static final String ACTION_STOP =
        "com.asif.abohawa.EMERGENCY_STOP";

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }

    // Pure: duplicate (same alertId, window open) renew kore
    // na; notun alert ba window sesh hole renew.
    static boolean shouldRenew(String existingId, String newId,
            long windowUntil, long now) {
        if (windowUntil <= now) return true;
        if (newId == null || newId.length() == 0) return false;
        return !newId.equals(existingId);
    }
    static boolean windowOpenPure(long windowUntil, long now) {
        return windowUntil > now;
    }
    // Pure: emergency minimum volume target. Enabled thakle
    // alarm volume kompokkhe 40% max; beshi thakle bodlay na.
    static int minVolumeTarget(int vol, int max, boolean enabled) {
        if (!enabled || max <= 0) return vol;
        int floor = (int) Math.ceil(max * 0.4);
        return Math.max(vol, floor);
    }
    static boolean heartbeatStalePure(long heartbeatAt, long now) {
        return heartbeatAt <= 0 || now - heartbeatAt > 90 * 1000L;
    }
    // Pure: the sound deadline may stop only the loop owned
    // by the current emergency. A manual/test sev3 loop (or
    // a newer alert's loop) is never cut by a stale deadline.
    static boolean deadlineAppliesPure(String playingOwner,
            String emergId) {
        return emergId != null && emergId.length() > 0
            && emergId.equals(playingOwner);
    }

    public static synchronized void onSev3(Context ctx,
            String alertId, String source) {
        try {
            Context app = ctx.getApplicationContext();
            SharedPreferences pr = prefs(app);
            long now = System.currentTimeMillis();
            // Empty id gets a unique synthetic id: an empty
            // stored id broke ack matching and the sound
            // deadline (deadlineAppliesPure needs a real id).
            String existing = pr.getString("emergAlertId", "");
            long until = pr.getLong("emergWindowUntil", 0);
            if (alertId == null || alertId.length() == 0) {
                // Empty id: reuse the open window's id instead
                // of minting a fresh synthetic id every time,
                // which renewed the 60-min window forever.
                alertId = until > now && existing.length() > 0
                    ? existing : "sev3-" + now;
            }
            if (!shouldRenew(existing, alertId, until, now)) {
                // Monitoring window is NOT renewed, but the
                // sound deadline follows the DirectSound
                // takeover re-arm, or the heartbeat deadline
                // check would cut the restarted loop early.
                pr.edit().putString("emergLastSource", source)
                    .putLong("emergSoundUntil",
                        Math.min(now + SOUND_MS, until))
                    .apply();
                return;
            }
            pr.edit()
                .putString("emergAlertId",
                    alertId == null ? "" : alertId)
                .putString("emergSource", source)
                .putString("emergLastSource", source)
                .putLong("emergStartedAt", now)
                .putLong("emergSoundUntil", now + SOUND_MS)
                .putLong("emergWindowUntil", now + WINDOW_MS)
                .putBoolean("emergAcked", false)
                .putLong("emergGeneration",
                    pr.getLong("emergGeneration", 0) + 1)
                .apply();
        } catch (Exception ignored) {}
    }

    public static boolean isWindowOpen(Context ctx) {
        try {
            return windowOpenPure(
                prefs(ctx).getLong("emergWindowUntil", 0),
                System.currentTimeMillis());
        } catch (Exception e) { return false; }
    }
    static long windowUntil(Context ctx) {
        return prefs(ctx).getLong("emergWindowUntil", 0);
    }
    static long soundUntil(Context ctx) {
        return prefs(ctx).getLong("emergSoundUntil", 0);
    }
    // Dismiss display only: red ring/sound off, monitoring window stays.
    public static synchronized void dismissCurrent(Context ctx) {
        try {
            SharedPreferences pr = prefs(ctx);
            String id = pr.getString("emergAlertId", "");
            long until = pr.getLong("emergWindowUntil", 0);
            long now = System.currentTimeMillis();
            long expiry = Math.min(until, now + 2 * 60 * 60 * 1000L);
            if (id.length() > 0 && expiry > now)
                pr.edit().putLong("emergDismissed_" + id + "_3", expiry).apply();
            ack(ctx, "dismiss");
        } catch (Exception ignored) {}
    }
    public static boolean isDismissed(Context ctx) {
        try {
            SharedPreferences pr = prefs(ctx);
            String id = pr.getString("emergAlertId", "");
            long expiry = pr.getLong("emergDismissed_" + id + "_3", 0);
            long now = System.currentTimeMillis();
            if (expiry <= now || expiry - now > 2 * 60 * 60 * 1000L) {
                if (expiry != 0) pr.edit().remove("emergDismissed_" + id + "_3").apply();
                return false;
            }
            return true;
        } catch (Exception e) { return false; }
    }
    public static String currentSource(Context ctx) {
        return prefs(ctx).getString("emergSource", "emergency");
    }

    // Stop action / tap: sound thame, ack hoy, kintu 60 minute
    // monitoring window chole.
    public static void ack(Context ctx, String how) {
        ack(ctx,how,null);
    }
    // Synchronized with onSev3: ack must not read the old
    // alert id, lose a race with a new sev3 renewing the
    // window, then mark the NEW emergency acked.
    public static synchronized boolean ack(Context ctx,String how,String owner){
        // Emergency Stop ALWAYS stops the sev3 loop and acks,
        // even on owner mismatch: a stale/mismatched Stop id
        // must never leave an emergency loop sounding with no
        // way to silence it. stopSev3Loop also cancels every
        // deferred sev1/2, so nothing buzzes after Stop.
        // v5.01-A: record the Stop instant FIRST (committed)
        // so pending-queue / listener flushes suppress every
        // sev1/2 queued before it, while genuinely new
        // alerts after it still buzz.
        final Context app=ctx.getApplicationContext();
        final long stopAt=System.currentTimeMillis();
        boolean commitOk=false;
        try {
            commitOk=prefs(app).edit()
                .putLong("emergStopAt", stopAt)
                .putBoolean("emergAcked", true)
                .putLong("emergAckedAt", stopAt)
                .putString("emergAckHow", how)
                .putLong("emergSoundUntil", 0).commit();
        } catch (Exception ignored) {}
        boolean stopped=false;
        try { stopped=DirectSound.stopSev3Loop(); }
        catch (Exception ignored) {}
        try { DirectSound.restoreRaisedIfIdle(ctx); }
        catch (Exception ignored) {}
        // Purge pre-Stop pending entries + settle calendar
        // claims off the caller's thread; flushLocal also
        // purges by emergStopAt, so a racing flush is safe.
        Thread t=new Thread(new Runnable(){public void run(){
            try { PendingAlerts.purgePreStop(app,stopAt); }
            catch (Exception ignored) {}
            try { CalendarReminderReceiver
                .onEmergencyStop(app,stopAt); }
            catch (Exception ignored) {}
        }});
        t.setDaemon(true);
        try { t.start(); } catch (Throwable ignored) {}
        // Real result, never unconditional true: committed
        // AND no sev3 loop still sounding afterwards.
        boolean stillPlaying=false;
        try { stillPlaying=DirectSound.playerState()
            .startsWith("playing sev3"); }
        catch (Exception ignored) {}
        return commitOk&&!stillPlaying;
    }
    static long stopAt(Context ctx){
        try { return prefs(ctx).getLong("emergStopAt",0); }
        catch (Exception e) { return 0; }
    }

    // Listener heartbeat watchdog: sound deadline par hole
    // purono generation-er loop songe songe bondho (process
    // freeze hoye pore jagleo).
    public static synchronized void checkSoundDeadline(Context ctx) { // v4.94 phase4 lock
        try {
            long until = soundUntil(ctx);
            // No acked gate: if the loop is still sounding
            // past its deadline (ack raced/mismatched), the
            // deadline still stops it and restores volume.
            if (until > 0 && System.currentTimeMillis() > until
                    && DirectSound.playerState()
                        .startsWith("playing sev3")
                    && deadlineAppliesPure(
                        DirectSound.currentOwner(),
                        prefs(ctx).getString("emergAlertId", ""))) {
                DirectSound.stopIfOwner(
                    prefs(ctx).getString("emergAlertId", ""));
                DirectSound.restoreRaisedIfIdle(ctx);
                prefs(ctx).edit()
                    .putBoolean("emergAcked", true)
                    .putLong("emergSoundUntil", 0)
                    .putString("emergAckHow", "deadline").apply();
            }
        } catch (Exception ignored) {}
    }

    // Listener death detection: grant ache kintu heartbeat
    // stale / disconnected hole rebind chao (backoff listener
    // nijeo kore onListenerDisconnected-e).
    public static void maybeRebind(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            if (!ListenerProbeService.isGranted(app)) return;
            SharedPreferences pr = prefs(app);
            long hb = pr.getLong("listenerHeartbeatAt", 0);
            boolean connected =
                pr.getBoolean("listenerConnected", false);
            long now = System.currentTimeMillis();
            if (connected && !heartbeatStalePure(hb, now)) return;
            long lastTry = pr.getLong("listenerRebindAt", 0);
            if (now - lastTry < 60 * 1000L) return;
            pr.edit().putLong("listenerRebindAt", now)
                .putLong("listenerRebindCount",
                    pr.getLong("listenerRebindCount", 0) + 1)
                .apply();
            if (Build.VERSION.SDK_INT >= 24)
                NotificationListenerService.requestRebind(
                    new ComponentName(app,
                        ListenerProbeService.class));
        } catch (Exception ignored) {}
    }

    // v3.77 Emergency test OFF: window clear shudhu test ID
    // mille, asol emergency window chhowa hobe na.
    public static synchronized void clearIfTest(Context ctx, String testId) {
        try {
            SharedPreferences pr = prefs(ctx);
            // Always stop the test's own loop + restore any
            // raised volume, even if a real emergency has
            // since taken over the window id (the test loop
            // may still be the one sounding). Only the
            // test's owner is stopped, never a real loop.
            if (testId != null && testId.length() > 0) {
                try { DirectSound.stopIfOwner(testId); }
                catch (Exception ignored) {}
                try { DirectSound.restoreRaisedIfIdle(ctx); }
                catch (Exception ignored) {}
                // Test OFF also cancels the tagged test
                // notification itself, not only its sound.
                try {
                    NotificationManager nm=(NotificationManager)
                        ctx.getSystemService(
                            Context.NOTIFICATION_SERVICE);
                    if (nm!=null
                            &&Build.VERSION.SDK_INT>=23) {
                        for (android.service.notification
                                .StatusBarNotification sbn
                                : nm.getActiveNotifications())
                            if (sbn!=null&&testId.equals(
                                    sbn.getTag()))
                                nm.cancel(sbn.getTag(),
                                    sbn.getId());
                    }
                } catch (Exception ignored) {}
            }
            if (testId != null && testId.length() > 0
                    && testId.equals(pr.getString("emergAlertId",""))) {
                pr.edit().putLong("emergWindowUntil", 0)
                    .putLong("emergSoundUntil", 0)
                    .putBoolean("emergAcked", true)
                    .putString("emergAckHow", "test-off").apply();
            }
        } catch (Exception ignored) {}
    }

    static boolean minVolumeEnabled(Context ctx) {
        return prefs(ctx).getBoolean("emergMinVolume", false);
    }

    // DND sotti status: policy access grant, channel bypass,
    // alarm volume, min-volume setting. Screenshot-e proman.
    public static String dndStatusLine(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean policy = nm != null && Build.VERSION.SDK_INT >= 23
                && nm.isNotificationPolicyAccessGranted();
            boolean bypass = false;
            if (nm != null && Build.VERSION.SDK_INT >= 26) {
                WeatherEngine.ensureDirectChannels(app);
                NotificationChannel ch = nm.getNotificationChannel(
                    WeatherEngine.EMERGENCY_DIRECT_CHANNEL);
                if (ch != null) bypass = ch.canBypassDnd();
            }
            int filter = nm != null && Build.VERSION.SDK_INT >= 23
                ? nm.getCurrentInterruptionFilter() : 1;
            AudioManager am = (AudioManager) app.getSystemService(
                Context.AUDIO_SERVICE);
            int vol = am != null ? am.getStreamVolume(
                AudioManager.STREAM_ALARM) : -1;
            int max = am != null ? am.getStreamMaxVolume(
                AudioManager.STREAM_ALARM) : -1;
            String fname = filter==1?"off":filter==2?"priority-only":filter==3?"total-silence":filter==4?"alarms-only":"unknown";
            String verdict;
            if (filter == 3)
                verdict = "sev3 sound may be blocked (total silence)";
            else if (vol == 0 && !minVolumeEnabled(app))
                verdict = "sev3 silent (alarm volume 0, min volume OFF - your choice)";
            else if (filter == 2 && !bypass)
                verdict = "priority-only without channel bypass: "
                    + "notification may stay silent/hidden; direct "
                    + "sev3 sound uses alarm volume, grant DND "
                    + "policy access + bypass for full popup";
            else if (filter == 2 || filter == 4)
                verdict = "sev3 sound will play at your alarm volume"
                    + (bypass ? " (channel bypasses DND)" : " (alarms allowed)");
            else if (filter == 1)
                verdict = "sev3 sound will play at your alarm volume";
            else
                verdict = "unknown filter - sev3 sound not guaranteed";
            return "DND: " + fname + " - " + verdict + "\nDND detail: "
                + "policy access " + (policy ? "GRANTED" : "not granted")
                + ", emergency channel bypass "
                + (bypass ? "yes" : "no")
                + "\nAlarm volume: " + vol + "/" + max
                + ", emergency min volume "
                + (minVolumeEnabled(app) ? "ON (40% floor)" : "OFF");
        } catch (Exception e) { return "DND: unknown"; }
    }

    public static String statusLine(Context ctx) {
        try {
            SharedPreferences pr = prefs(ctx);
            long now = System.currentTimeMillis();
            long until = pr.getLong("emergWindowUntil", 0);
            java.text.SimpleDateFormat tf =
                new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.US);
            StringBuilder sb = new StringBuilder();
            if (until > now) {
                sb.append("Emergency window: ON (listener, no panel)"
                    + ", auto-off ")
                  .append(tf.format(new java.util.Date(until)))
                  .append(", source ")
                  .append(pr.getString("emergSource", "-"))
                  .append(pr.getBoolean("emergAcked", false)
                      ? ", sound stopped (" 
                        + pr.getString("emergAckHow", "") + ")"
                      : ", sound until " + tf.format(
                          new java.util.Date(
                              pr.getLong("emergSoundUntil", 0))));
            } else {
                sb.append("Emergency window: off (normal)");
            }
            long hb = pr.getLong("listenerHeartbeatAt", 0);
            if (hb <= 0)
                sb.append("\nWARNING: listener heartbeat none"
                    + " yet (never beaten) - listener grant check koro");
            else if (heartbeatStalePure(hb, now))
                sb.append("\nWARNING: listener heartbeat stale ")
                  .append((now - hb) / 1000)
                  .append("s - listener grant check koro");
            sb.append("\n").append(dndStatusLine(ctx));
            return sb.toString();
        } catch (Exception e) { return "Emergency: unknown"; }
    }
}
