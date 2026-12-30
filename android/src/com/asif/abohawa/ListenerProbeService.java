package com.asif.abohawa;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

// Listener probe test (v3.57, Asif's authorised probe):
// does a NotificationListenerService keep the process alive
// in the HarmonyOS container after remove + lock, so the
// screen-on receiver fires at unlock and pending flushes?
// PRIVACY-SAFE BY DESIGN: other apps' notifications are
// never read, stored or logged. onNotificationPosted only
// checks the package name and returns immediately unless it
// is Instaweather itself; even then only the time is kept,
// never title/body/extras. The listener exists only as a
// process anchor + screen-on ear for the probe.
public class ListenerProbeService extends NotificationListenerService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;
    private volatile boolean beating = false;
    private Runnable heartbeatTask;
    private int heartbeatGen = 0;
    private Runnable rebindTask;
    private volatile boolean offscreenChecking = false;
    // v3.60 listener off-screen check, v3.64 interval 3 min:
    // listener beche thake remove+lock-e, tai Always-on chara
    // screen off-e weather check + alert. 3 min = app alarm
    // chain + Always-on loop interval, server normal 5 min /
    // risk 1 min-er majhe balanced. lastCheck gate thakay
    // alarm chain-er sathe duplicate fetch hoy na; engine
    // cache/quota guard (Rainbow 10 min, Google 30 min/cap)
    // quota bachay. Low battery-te 5 min. Screen on thakle
    // skip (screen-on path instant check kore).
    static final long OFFSCREEN_CHECK_MS = 3 * 60 * 1000L;
    static long offscreenIntervalMs(boolean lowBattery) {
        return offscreenIntervalMs(lowBattery, 0);
    }
    // Adaptive, same numbers as Scheduler.alarmIntervalMs:
    // risk2 90s, risk1 3min, calm 5min; low battery stretches
    // each step (risk2 3min, risk1 5min, calm 10min) instead of
    // the old flat 5min that also slowed real storm risk.
    static long offscreenIntervalMs(boolean lowBattery, int risk) {
        if (risk >= 2) return lowBattery ? OFFSCREEN_CHECK_MS : 90 * 1000L;
        if (risk == 1) return lowBattery ? 5 * 60 * 1000L : OFFSCREEN_CHECK_MS;
        return lowBattery ? 10 * 60 * 1000L : 5 * 60 * 1000L;
    }
    // Heartbeat cadence (pure, unit-tested). 20s forever woke the
    // process 4320x/day just to write prefs and re-check gates.
    // Emergency window / server-down / emergency test / risk2 keep
    // exactly 20s (sev3 behaviour unchanged); risk1 and short
    // screen-off use 30s; calm with the screen off a long time
    // backs off to 60s. Capped at 60s on purpose: the stale-
    // heartbeat warning/rebind threshold is 90s, so a longer calm
    // beat would false-alarm and cause rebind work. 30/60s still
    // land on the prefetch/offscreen gates above.
    static long heartbeatDelayMs(int risk, boolean lowBattery,
            boolean interactive, long screenOffMs, boolean urgent) {
        if (urgent || risk >= 2) return 20 * 1000L;
        if (risk == 1) return lowBattery ? 60 * 1000L : 30 * 1000L;
        if (!interactive && screenOffMs >= 10 * 60 * 1000L)
            return 60 * 1000L;
        return 30 * 1000L;
    }
    static int currentRisk(android.content.SharedPreferences pr) {
        try {
            if (System.currentTimeMillis() > pr.getLong("riskUntil", 0))
                return 0;
            return pr.getInt("riskLevel", 0);
        } catch (Exception e) { return 0; }
    }
    static boolean shouldOffscreenCheck(long lastCheck,
            long lastListenerCheck, long now, boolean interactive) {
        return shouldOffscreenCheck(lastCheck, lastListenerCheck,
            now, interactive, false);
    }
    static boolean shouldOffscreenCheck(long lastCheck,
            long lastListenerCheck, long now, boolean interactive,
            boolean lowBattery) {
        return shouldOffscreenCheck(lastCheck,lastListenerCheck,now,interactive,lowBattery,1);
    }
    static boolean shouldOffscreenCheck(long lastCheck,
            long lastListenerCheck, long now, boolean interactive,
            boolean lowBattery, int risk) {
        if (interactive) return false;
        long last = Math.max(lastCheck, lastListenerCheck);
        return last <= 0
            || now - last >= offscreenIntervalMs(lowBattery, risk);
    }
    // v3.63 listener prefetch, v3.64 interval 60 second:
    // screen off-e 60 second porpor pending local queue-te
    // ene rakha, screen khullei tatkhonik (2 min-e prefetch
    // timing miss-e 6 second delay hoisilo). Low battery-te
    // 5 minute, server unreachable hole backoff (1->2->4,
    // cap 4 minute v3.69), success-e reset. Din-e sorbochcho 1440
    // request, Workers quota-r 1.44%, battery estimate 2-3%.
    static long prefetchIntervalMs(boolean lowBattery,
            int failStreak) {
        return prefetchIntervalMs(lowBattery, failStreak, 0, false);
    }
    // Risk-aware prefetch: the old flat 60s fetched the pending
    // queue 1440x/day even when calm. Danger keeps 60s (emergency
    // window exactly as before, even on low battery); risk1 60s,
    // calm 2min; low battery stretches calm to 5min and risk1 to
    // 3min, risk2 to 2min. Server FCM push stays the instant
    // path; this queue fetch is the screen-on backup. Failure
    // backoff doubles from the base, capped as before.
    static long prefetchIntervalMs(boolean lowBattery,
            int failStreak, int risk, boolean emergencyOpen) {
        long base;
        if (emergencyOpen) base = 60 * 1000L;
        else if (risk >= 2) base = lowBattery ? 2 * 60 * 1000L : 60 * 1000L;
        else if (risk == 1) base = lowBattery ? 3 * 60 * 1000L : 60 * 1000L;
        else base = lowBattery ? 5 * 60 * 1000L : 2 * 60 * 1000L;
        long iv = base;
        long cap = Math.max(base, 4 * 60 * 1000L); // v3.69 faster recovery
        for (int i = 0; i < failStreak && iv < cap; i++) iv *= 2;
        return Math.min(iv, cap);
    }
    static boolean shouldPrefetch(long lastPrefetch, long now,
            long intervalMs, boolean interactive) {
        if (interactive) return false;
        return lastPrefetch <= 0 || now - lastPrefetch >= intervalMs;
    }
    // v4.16 screen-on pending poll: screen on but user in
    // another app had NO pending backup (only FCM), so a
    // stalled push waited for repush. Poll every 60s, 120s
    // on low battery/power saver; failure backoff doubles
    // to the same 4-min cap. Screen-off keeps the existing
    // risk-aware prefetch intervals above.
    static long pendingPollIntervalMs(boolean lowBattery,
            int failStreak) {
        long base = lowBattery ? 2 * 60 * 1000L : 60 * 1000L;
        long iv = base;
        long cap = Math.max(base, 4 * 60 * 1000L);
        for (int i = 0; i < failStreak && iv < cap; i++) iv *= 2;
        return Math.min(iv, cap);
    }
    // Shared gate: listener poll and alarm backup read/write
    // the same prefetchAt last-fetch time, so the two paths
    // never double-fetch inside one interval.
    static boolean shouldPendingPoll(long lastFetch, long now,
            long intervalMs) {
        return lastFetch <= 0 || now - lastFetch >= intervalMs;
    }
    static boolean lowBattery(Context app) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isPowerSaveMode()) return true;
            android.os.BatteryManager bm =
                (android.os.BatteryManager) app.getSystemService(
                    Context.BATTERY_SERVICE);
            if (bm != null) {
                int pct = bm.getIntProperty(
                    android.os.BatteryManager
                        .BATTERY_PROPERTY_CAPACITY);
                if (pct >= 0 && pct <= 20) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }

    // Grant check: is this component in the system's enabled
    // notification listeners list?
    static boolean isGranted(Context ctx) {
        try {
            String flat = Settings.Secure.getString(
                ctx.getContentResolver(),
                "enabled_notification_listeners");
            if (flat == null) return false;
            ComponentName me = new ComponentName(ctx,
                ListenerProbeService.class);
            for (String part : flat.split(":")) {
                ComponentName cn =
                    ComponentName.unflattenFromString(part);
                if (me.equals(cn)) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        rebindAttempts = 0;
        final Context app = getApplicationContext();
        prefs(app).edit()
            .putLong("listenerConnectedAt",
                System.currentTimeMillis())
            .putBoolean("listenerConnected", true).apply();
        // Single screen-on receiver lives in PendingAlerts.
        try { PendingAlerts.ensureRegistered(app); }
        catch (Exception ignored) {}
        try { EmergencyTest.ensureDelayWindow(app); } catch (Exception ignored) {}
        try { MotionHint.arm(app); } catch (Exception ignored) {}
        startHeartbeat(app);
    }

    private int rebindAttempts = 0;
    @Override public void onListenerDisconnected() {
        super.onListenerDisconnected();
        stopHeartbeat();
        // v3.72 death self-heal: backoff diye rebind chao,
        // hut kore bondho thakbe na. Grant na thakle na.
        try {
            final Context app = getApplicationContext();
            if (isGranted(app)) {
                rebindAttempts++;
                long delay = Math.min(5 * 60 * 1000L,
                    5000L << Math.min(6, rebindAttempts - 1));
                prefs(app).edit()
                    .putLong("listenerRebindAt",
                        System.currentTimeMillis())
                    .putLong("listenerRebindCount",
                        prefs(app).getLong(
                            "listenerRebindCount", 0) + 1)
                    .apply();
                if(rebindTask!=null) handler.removeCallbacks(rebindTask);
                rebindTask=new Runnable() {
                    public void run() {
                        try {
                            if (android.os.Build.VERSION.SDK_INT >= 24)
                                requestRebind(new ComponentName(app,
                                    ListenerProbeService.class));
                        } catch (Exception ignored) {}
                    }};
                handler.postDelayed(rebindTask, delay);
            }
        } catch (Exception ignored) {}
        try {
            prefs(getApplicationContext()).edit()
                .putLong("listenerDisconnectedAt",
                    System.currentTimeMillis())
                .putBoolean("listenerConnected", false).apply();
        } catch (Exception ignored) {}
    }

    private volatile long screenOffSinceMs = 0;
    // Heartbeat while connected: proof the listener process stayed
    // alive through remove + lock (gap = death). Cadence adapts
    // (heartbeatDelayMs): 20s in emergency/risk, backing off to
    // 30-60s when calm, so proof costs less battery.
    private synchronized void stopHeartbeat(){
        beating=false; heartbeatGen++;
        if(heartbeatTask!=null) handler.removeCallbacks(heartbeatTask);
        heartbeatTask=null;
    }
    public void onDestroy(){
        stopHeartbeat();
        if(rebindTask!=null) handler.removeCallbacks(rebindTask);
        super.onDestroy();
    }
    private synchronized void startHeartbeat(final Context app) {
        stopHeartbeat();
        beating = true;
        final int gen=++heartbeatGen;
        heartbeatTask=new Runnable() { public void run() {
            if (!beating||gen!=heartbeatGen) return;
            try{
            try {
                SharedPreferences pr = prefs(app);
                long now = System.currentTimeMillis();
                long last = pr.getLong("listenerHeartbeatAt", 0);
                long gap = last > 0 ? now - last : 0;
                long maxGap = pr.getLong("listenerMaxGapMs", 0);
                pr.edit().putLong("listenerHeartbeatAt", now)
                    .putLong("listenerHeartbeatCount",
                        pr.getLong("listenerHeartbeatCount", 0) + 1)
                    .putLong("listenerMaxGapMs",
                        Math.max(maxGap, gap)).apply();
            } catch (Exception ignored) {}
            EmergencyCoordinator.checkSoundDeadline(app);
            // v5.01-A durable companion fallback recheck
            // (heartbeat cadence itself unchanged).
            try { PushReceiver.checkPendingCompanionsAsync(app); }
            catch (Exception ignored) {}
            try { EmergencyTest.listenerTick(app); } catch (Exception ignored) {}
            maybeEmergencyHealth(app);
            maybeOffscreenCheck(app);
            maybePrefetch(app);
            }catch(Throwable ignored){}
            finally{
                if(beating&&gen==heartbeatGen){
                    long delay;
                    try{
                        if(EmergencyTest.isScheduled(app)
                                ||prefs(app).getBoolean(
                                    "emergTestOn",false)){
                            // Delayed/running emergency test keeps
                            // its exact tick, unchanged.
                            delay=EmergencyTest.nextHeartbeatDelayMs(app);
                        }else{
                            android.os.PowerManager pm=
                                (android.os.PowerManager)app
                                .getSystemService(Context.POWER_SERVICE);
                            boolean interactive=pm!=null
                                &&pm.isInteractive();
                            long now2=System.currentTimeMillis();
                            if(interactive) screenOffSinceMs=0;
                            else if(screenOffSinceMs<=0)
                                screenOffSinceMs=now2;
                            boolean urgent=
                                EmergencyCoordinator.isWindowOpen(app)
                                ||Outage.fullSpeed(app);
                            delay=heartbeatDelayMs(
                                currentRisk(prefs(app)),
                                lowBattery(app),interactive,
                                interactive?0:now2-screenOffSinceMs,
                                urgent);
                        }
                    }catch(Exception e){ delay=20*1000L; }
                    handler.postDelayed(this,delay);
                }
            }
        }};
        handler.post(heartbeatTask);
    }

    // v3.72 server down/recovery listener-e: emergency ba
    // confirmed-down obosthay 60s porpor health, timestamp
    // state machine (thread ghum na). Healthy dubar hole
    // prefetch songe songe resume; DOWN dubar spaced hole
    // confirm (panel na). Sobsomoy self-heal.
    private volatile boolean healthChecking = false;
    // v3.87: listener tick drives the outage probe in EVERY
    // state (NORMAL detection 5 min, SUSPECT confirm 40 s,
    // BACKUP/RECOVERING recovery 60 s; cadence inside
    // ServerWatch). Emergency window keeps its 60 s health
    // cadence too. BMD CAP poll tick: BACKUP only, inside
    // Outage. No panel Always-on, no fake emergency.
    private void maybeEmergencyHealth(final Context app) {
        try {
            if (healthChecking) return;
            SharedPreferences pr = prefs(app);
            long now = System.currentTimeMillis();
            boolean emerg = EmergencyCoordinator.isWindowOpen(app);
            long interval = emerg ? 60 * 1000L
                : ServerWatch.probeIntervalMsPure(Outage.state(app));
            if (now - pr.getLong("outageLastProbeAt", 0) < interval)
                return;
            healthChecking = true;
            new Thread(new Runnable() { public void run() {
                try {
                    ServerWatch.maybeProbe(app, "listener", true);
                    Outage.maybeBmdPoll(app);
                    if (Outage.state(app) == Outage.RECOVERING)
                        Outage.maybeRecoverSync(app);
                } catch (Throwable ignored) {
                } finally { healthChecking = false; }
            }}).start();
        } catch (Exception ignored) { healthChecking = false; }
    }

    private void maybeOffscreenCheck(final Context app) {
        try {
            if (!prefs(app).getBoolean("sysScreenOff", true)) return; // OFF absolute
            if (offscreenChecking) return;
            android.os.PowerManager pm = (android.os.PowerManager)
                app.getSystemService(Context.POWER_SERVICE);
            boolean interactive = pm != null && pm.isInteractive();
            SharedPreferences pr = prefs(app);
            long now = System.currentTimeMillis();
            if (!shouldOffscreenCheck(pr.getLong("lastCheck", 0),
                    pr.getLong("listenerCheckAt", 0), now,
                    interactive, lowBattery(app), currentRisk(pr))) return;
            // v3.87 NORMAL shadow: do not even wake a check
            // thread before the shadow cadence (engine gate is
            // the backstop for alarm/screen-on paths).
            if (Outage.state(app) == Outage.NORMAL
                    && !EmergencyCoordinator.isWindowOpen(app)
                    && now - pr.getLong("lastCheck", 0)
                        < Outage.shadowIntervalMs(currentRisk(pr),
                            lowBattery(app))
                    && !PushReceiver.syncStaleForDualRoute(app))
                return;
            offscreenChecking = true;
            pr.edit().putLong("listenerCheckAt", now)
                .putLong("listenerCheckStartAt", now).apply();
            new Thread(new Runnable() { public void run() {
                android.os.PowerManager.WakeLock wl = null;
                try {
                    android.os.PowerManager pm2 =
                        (android.os.PowerManager) app.getSystemService(
                            Context.POWER_SERVICE);
                    if (pm2 != null) {
                        wl = pm2.newWakeLock(
                            android.os.PowerManager.PARTIAL_WAKE_LOCK,
                            "abohawa:listenercheck");
                        wl.setReferenceCounted(false);
                        wl.acquire(90000);
                    }
                } catch (Exception ignored) { wl = null; }
                try {
                    // Local pending first (offline-safe), then
                    // same-rules weather check, then server
                    // pending only if server not known down.
                    PendingAlerts.flushLocal(app,
                        System.currentTimeMillis(), false);
                    String r = WeatherEngine.check(app, true);
                    // v3.69 respect prefetch timing/backoff:
                    // offscreen path must not bypass the cap.
                    if (!ServerWatch.isServerDown(app)) {
                        SharedPreferences pr3 = prefs(app);
                        long iv = prefetchIntervalMs(
                            lowBattery(app),
                            pr3.getInt("prefetchFailStreak", 0),
                            currentRisk(pr3),
                            EmergencyCoordinator.isWindowOpen(app));
                        boolean claimed;
                        synchronized (PREFETCH_CLAIM_LOCK) {
                            // Claim in memory only: stamping
                            // prefetchAt before the fetch meant
                            // process death mid-fetch delayed
                            // the next poll a whole interval.
                            // The stamp lands after the fetch.
                            claimed = shouldPrefetch(
                                    pr3.getLong("prefetchAt", 0),
                                    System.currentTimeMillis(), iv,
                                    false)
                                && PREFETCHING.compareAndSet(
                                    false, true);
                        }
                        if (claimed) {
                            try {
                                boolean ok =
                                    PendingAlerts.prefetch(app);
                                SharedPreferences pr4 = prefs(app);
                                pr4.edit()
                                    .putLong("prefetchAt",
                                        System.currentTimeMillis())
                                    .putInt("prefetchFailStreak",
                                        ok ? 0 : pr4.getInt(
                                            "prefetchFailStreak",
                                            0) + 1)
                                    .putString("prefetchResult", ok
                                        ? "ok, queue ready"
                                        : "unreachable, backoff")
                                    .putLong("prefetchCount",
                                        pr4.getLong(
                                            "prefetchCount", 0) + 1)
                                    .apply();
                            } finally {
                                PREFETCHING.set(false);
                            }
                        }
                    }
                    long doneAt = System.currentTimeMillis();
                    prefs(app).edit()
                        .putLong("listenerCheckDoneAt", doneAt)
                        .putLong("listenerCheckDurationMs",
                            doneAt - prefs(app).getLong(
                                "listenerCheckStartAt", doneAt))
                        .putString("listenerCheckResult", r)
                        .putLong("listenerCheckCount",
                            prefs(app).getLong(
                                "listenerCheckCount", 0) + 1)
                        .apply();
                } catch (Throwable ignored) {
                } finally {
                    offscreenChecking = false;
                    try { if (wl != null && wl.isHeld()) wl.release(); }
                    catch (Exception ignored) {}
                }
            }}).start();
        } catch (Exception ignored) { offscreenChecking = false; }
    }

    // Atomic prefetch claim: heartbeat (main) and the
    // offscreen-check thread both prefetch; a volatile
    // check-then-set let both claim the same interval
    // (double fetch, double fail-streak counting). The
    // claim lock also makes the prefetchAt due-check +
    // stamp atomic across the two paths.
    private static final java.util.concurrent.atomic.AtomicBoolean
        PREFETCHING =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final Object PREFETCH_CLAIM_LOCK = new Object();
    private volatile boolean heldFlushing = false;
    // v4.13 M8: held flush does JSON + synchronous commit under
    // SHOW_LOCK; never on the main (heartbeat) thread.
    private void flushHeldAsync(final Context app) {
        if (heldFlushing) return;
        if (!PendingAlerts.queueNonEmpty(app)) return; // v4.94
        heldFlushing = true;
        new Thread(new Runnable() { public void run() {
            try {
                // v4.19: release held alerts when the screen
                // is actually on; hard-coding false kept sev1/2
                // held forever with screen-off sound OFF.
                PendingAlerts.flushLocal(app,
                    System.currentTimeMillis(),
                    PendingAlerts.interactive(app));
            } catch (Throwable ignored) {
            } finally { heldFlushing = false; }
        }}).start();
    }
    private void maybePrefetch(final Context app) {
        boolean claimedPrefetch = false;
        try {
            if (!prefs(app).getBoolean("sysPrefetch", true)) {
                // Prefetch OFF is absolute for network, but
                // held local alerts still flush (screen-on
                // release and MAX_HOLD expiry alike).
                flushHeldAsync(app);
                return;
            }
            if (PREFETCHING.get()) {
                // A fetch in flight must not gate held flush.
                flushHeldAsync(app);
                return;
            }
            android.os.PowerManager pm = (android.os.PowerManager)
                app.getSystemService(Context.POWER_SERVICE);
            boolean interactive = pm != null && pm.isInteractive();
            SharedPreferences pr = prefs(app);
            long now = System.currentTimeMillis();
            long interval = interactive
                ? pendingPollIntervalMs(lowBattery(app),
                    pr.getInt("prefetchFailStreak", 0))
                : prefetchIntervalMs(lowBattery(app),
                    pr.getInt("prefetchFailStreak", 0),
                    currentRisk(pr),
                    EmergencyCoordinator.isWindowOpen(app));
            boolean claimed;
            synchronized (PREFETCH_CLAIM_LOCK) {
                boolean due = interactive
                    ? shouldPendingPoll(
                        pr.getLong("prefetchAt", 0), now, interval)
                    : shouldPrefetch(
                        pr.getLong("prefetchAt", 0), now,
                        interval, false);
                // In-memory claim only; prefetchAt stamps
                // after the fetch completes (process death
                // mid-fetch must not delay the next poll).
                claimed = due
                    && !ServerWatch.isServerDown(app)
                    && PREFETCHING.compareAndSet(false, true);
            }
            if (!claimed) {
                // Held entries past MAX_HOLD buzz even screen-off
                // (local only, no network), off the main thread.
                flushHeldAsync(app);
                return;
            }
            claimedPrefetch = true;
            new Thread(new Runnable() { public void run() {
                android.os.PowerManager.WakeLock wl = null;
                try {
                    android.os.PowerManager pm2 =
                        (android.os.PowerManager) app.getSystemService(
                            Context.POWER_SERVICE);
                    if (pm2 != null) {
                        wl = pm2.newWakeLock(
                            android.os.PowerManager.PARTIAL_WAKE_LOCK,
                            "abohawa:prefetch");
                        wl.setReferenceCounted(false);
                        wl.acquire(60000);
                    }
                } catch (Exception ignored) { wl = null; }
                try {
                    // Order preserved: held flush before fetch.
                    // v4.19: screen-on poll passes interactive,
                    // so held sev1/2 release instead of waiting
                    // for a screen-on receiver that already ran.
                    PendingAlerts.flushLocal(app,
                        System.currentTimeMillis(),
                        PendingAlerts.interactive(app));
                    boolean ok = PendingAlerts.prefetch(app);
                    SharedPreferences pr2 = prefs(app);
                    pr2.edit()
                        .putLong("prefetchAt",
                            System.currentTimeMillis())
                        .putInt("prefetchFailStreak", ok ? 0
                            : pr2.getInt("prefetchFailStreak", 0) + 1)
                        .putString("prefetchResult", ok
                            ? "ok, queue ready" : "unreachable, backoff")
                        .putLong("prefetchCount",
                            pr2.getLong("prefetchCount", 0) + 1)
                        .apply();
                } catch (Throwable ignored) {
                } finally {
                    PREFETCHING.set(false);
                    try { if (wl != null && wl.isHeld()) wl.release(); }
                    catch (Exception ignored) {}
                }
            }}).start();
        } catch (Exception ignored) {
            // Only our own claim is released here; clearing
            // unconditionally could drop the other path's.
            if (claimedPrefetch) PREFETCHING.set(false);
        }
    }

    @Override public void onNotificationPosted(
            StatusBarNotification sbn) {
        // Privacy: package name only. Other apps: return at
        // once, nothing read, nothing stored. Own app: tag/
        // time, plus (tray-emergency repost only) our own
        // notification title/text -- never another app's.
        try {
            if (sbn == null) return;
            if (!getPackageName().equals(sbn.getPackageName()))
                return;
            SharedPreferences pr = prefs(getApplicationContext());
            // v4.95 canonical dedupe id: tray tag compared
            // in the same spelling as the data copy.
            String tag = PushReceiver.canonicalControlId(sbn.getTag());
            // Companion control (tag=down-/ok-/sim- id) --
            // but ONLY a true control tag: an own alert whose
            // alertId merely starts down-/ok-/sim- is recorded
            // in the own-notification registry before posting
            // and is never treated as a companion.
            boolean ownTagged = tag != null
                && PushReceiver.isOwnNotif(pr, tag, sbn.getId(),
                    System.currentTimeMillis());
            String[] pendingEntry = tag == null ? null
                : PushReceiver.pendingCompanionEntry(pr, tag);
            String controlType = tag == null || ownTagged ? null
                : tag.startsWith("down-") ? "server_down"
                : tag.startsWith("ok-") ? "server_ok"
                : tag.startsWith("sim-")
                    ? (pendingEntry != null
                        ? pendingEntry[0]
                        : pr.getString("pendingCompanionType", ""))
                    : null;
            boolean isCompanion = controlType != null;
            // Serialised with the companion timeout fallback
            // claim in PushReceiver: confirmation (record +
            // pending removal) and the fallback claim cannot
            // interleave into a double render.
            if (isCompanion) synchronized (PushReceiver.class) {
                long cnow = System.currentTimeMillis();
                String[] entry =
                    PushReceiver.pendingCompanionEntry(pr, tag);
                long serverTs = 0;
                if (entry != null) {
                    if (controlType.length() == 0)
                        controlType = entry[0];
                    try { serverTs = Long.parseLong(entry[1]); }
                    catch (Exception ignored) {}
                }
                if (controlType.length() == 0)
                    controlType = "server_down";
                if (PushReceiver.companionStale(pr, tag,
                        controlType, entry)) {
                    // Delayed stale companion (newer opposite
                    // control already landed): cancel it,
                    // never buzz/record the old episode.
                    markOwnCancel(tag,sbn.getId()); try { cancelNotification(sbn.getKey()); }
                    catch (Exception ignored) {}
                } else if (PushReceiver.fallbackClaimed(pr, tag, cnow)) {
                    // Fallback already claimed/rendered this
                    // control: cancel the late companion so
                    // it cannot double-sound.
                    markOwnCancel(tag,sbn.getId()); try { cancelNotification(sbn.getKey()); }
                    catch (Exception ignored) {}
                } else if (PushReceiver.controlSuppress(
                        pr, controlType, tag, cnow)) {
                    PushReceiver.refreshControlSeen(
                        getApplicationContext(), tag,
                        controlType, cnow);
                    markOwnCancel(tag,sbn.getId()); try { cancelNotification(sbn.getKey()); }
                    catch (Exception ignored) {}
                } else {
                    // Buzz stamped with the server ts when
                    // known, not the (possibly much later)
                    // listener confirmation time.
                    PushReceiver.recordControlBuzz(
                        getApplicationContext(), tag,
                        controlType,
                        serverTs > 0 ? serverTs : cnow);
                }
                if (entry != null)
                    PushReceiver.removePendingCompanion(
                        getApplicationContext(), tag);
            }
            if (tag != null && tag.startsWith("pushtest-"))
                PushTest.recordShown(getApplicationContext(), tag,
                    System.currentTimeMillis());
            // v4.16 dual-track tray dedupe: server notification
            // track tag = alertId. If the app already buzzed
            // this alertId, remove the tray duplicate; if the
            // tray copy landed first, record it so the data
            // track / poll copy is acked without a second buzz.
            // v4.19: own just-shown alert (exact nid recorded
            // before notify) is never cancelled and never
            // tray-recorded; only a different nid with the
            // same tag is the server tray copy.
            boolean ownNotif = tag != null
                && PushReceiver.isOwnNotif(pr, tag, sbn.getId(),
                    System.currentTimeMillis());
            // isCompanion captured above: the pending id was
            // just removed, so re-reading the pref here would
            // wrongly run tray dedupe on the control tag.
            if (!ownNotif && tag != null && tag.length() > 0
                    && !isCompanion
                    && !tag.startsWith("pushtest-")) {
                long tnow = System.currentTimeMillis();
                if (PushReceiver.recentAlertSeen(pr, tag, tnow)) {
                    markOwnCancel(tag,sbn.getId()); try { cancelNotification(sbn.getKey()); }
                    catch (Exception ignored) {}
                } else {
                    PushReceiver.recordTrayAlert(
                        getApplicationContext(), tag, tnow);
                    // Tray-track emergency: the system copy
                    // has no app sort key / red dot / Stop,
                    // so ordering was system-dependent.
                    // Best effort: replace it with a silent
                    // own copy (tray already sounded) that
                    // carries v4.54 sort + red dot + Stop.
                    try { repostTrayEmergency(sbn, tag, tnow); }
                    catch (Exception ignored) {}
                }
            }
            pr.edit().putLong("listenerOwnNotifAt",
                    System.currentTimeMillis())
                .putLong("listenerOwnNotifCount",
                    pr.getLong("listenerOwnNotifCount", 0) + 1)
                .apply();
        } catch (Exception ignored) {}
    }


    // Diagnostic only (2026-12-30): marker before own
    // cancelNotification so reason=10 can be attributed.
    private void markOwnCancel(String tag,int id){
        try{
            long now=System.currentTimeMillis();
            prefs(getApplicationContext()).edit()
                .putString("retentionOwnCancel",
                    tag+"|"+id+"|"+now).commit();
            android.util.Log.i("InstaweatherRetention",
                "ownCancel=true tag="+tag+" id="+id);
        }catch(Exception ignored){}
    }
    @Override public void onNotificationRemoved(
            StatusBarNotification sbn,
            RankingMap rankingMap,int reason){
        try{
            if(sbn!=null&&getPackageName()
                    .equals(sbn.getPackageName())){
                String tag=PushReceiver
                    .canonicalControlId(sbn.getTag());
                if(tag!=null&&tag.length()>0){
                    long now=System.currentTimeMillis();
                    String rec=tag+"|"+sbn.getId()+"|"+reason
                        +"|"+(now-sbn.getPostTime())+"|"+now;
                    SharedPreferences pr=prefs(
                        getApplicationContext());
                    String old=pr.getString(
                        "retentionReasons","");
                    String all=old.length()==0?rec
                        :old+";"+rec;
                    String[] parts=all.split(";");
                    if(parts.length>20){
                        StringBuilder sb=new StringBuilder();
                        for(int i=parts.length-20;
                                i<parts.length;i++){
                            if(sb.length()>0)sb.append(";");
                            sb.append(parts[i]);
                        }
                        all=sb.toString();
                    }
                    pr.edit().putString("retentionReasons",all)
                        .commit();
                    android.util.Log.i("InstaweatherRetention",
                        "removed reason="+reason+" tag="+tag
                        +" id="+sbn.getId()+" afterMs="
                        +(now-sbn.getPostTime()));
                }
            }
        }catch(Exception ignored){}
        onNotificationRemoved(sbn);
    }
    @Override public void onNotificationRemoved(
            StatusBarNotification sbn) {
        // Privacy: other apps nothing read/stored. Own app
        // companion tag only (v5.01-A): a companion the
        // user dismissed already displayed/sounded, so
        // confirm it and drop the pending fallback --
        // otherwise the fallback rendered a second sound.
        try {
            if (sbn == null) return;
            if (!getPackageName().equals(sbn.getPackageName()))
                return;
            Context app = getApplicationContext();
            SharedPreferences pr = prefs(app);
            String tag = PushReceiver.canonicalControlId(
                sbn.getTag());
            if (tag == null) return;
            boolean ownTagged = PushReceiver.isOwnNotif(pr, tag,
                sbn.getId(), System.currentTimeMillis());
            if (ownTagged) return;
            String[] entry =
                PushReceiver.pendingCompanionEntry(pr, tag);
            if (entry == null) return;
            synchronized (PushReceiver.class) {
                String[] cur=PushReceiver
                    .pendingCompanionEntry(pr, tag);
                if (cur == null) return;
                long rnow=System.currentTimeMillis();
                // Removal alone is not proof of a buzz to
                // record: a stale companion, one the
                // fallback already claimed/rendered, or an
                // already-suppressed control must not be
                // recorded as a fresh buzz.
                if (!PushReceiver.companionStale(pr,tag,cur[0],cur)
                        && !PushReceiver.fallbackClaimed(
                            pr,tag,rnow)
                        && !PushReceiver.controlSuppress(
                            pr,cur[0],tag,rnow))
                    PushReceiver.recordControlBuzz(app, tag,
                        cur[0], rnow);
                PushReceiver.removePendingCompanion(app, tag);
            }
        } catch (Exception ignored) {}
    }

    // Silent own repost of a tray-track emergency with
    // v4.54 ordering (sort key + red dot + Stop action).
    // The tray copy already sounded; this copy is on the
    // silent direct channel so it never sounds twice.
    private void repostTrayEmergency(
            StatusBarNotification sbn,String tag,long now){
        // Own package ONLY: this is the single place the
        // listener reads notification content, and only
        // our own tray copy (to repost it with v4.54
        // ordering). Any other app returns unread.
        if(sbn==null||!getPackageName().equals(
                sbn.getPackageName())) return;
        android.app.Notification n=sbn.getNotification();
        if(n==null||n.extras==null) return;
        CharSequence t=n.extras.getCharSequence(
            android.app.Notification.EXTRA_TITLE);
        CharSequence b=n.extras.getCharSequence(
            android.app.Notification.EXTRA_TEXT);
        int sev=n.extras.getInt("sev",-1);
        String title=t==null?"":t.toString();
        if(sev<3&&!WeatherEngine.isEmergencyNotif(title,1))
            return;
        Context app=getApplicationContext();
        WeatherEngine.ensureDirectChannels(app);
        boolean old=WeatherEngine.emergencyOld(
            sbn.getPostTime(),now);
        android.content.Intent open=new android.content.Intent(
            app,MainActivity.class);
        open.setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
            |android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            |android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.setData(android.net.Uri.parse("abohawa://alert/"
            +android.net.Uri.encode(tag)));
        open.putExtra("emergency_ack",true);
        open.putExtra("emergency_id",tag);
        android.app.PendingIntent pi=android.app.PendingIntent
            .getActivity(app,sbn.getId(),open,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                |android.app.PendingIntent.FLAG_IMMUTABLE);
        android.content.Intent stopI=new android.content.Intent(
            app,AlarmReceiver.class);
        stopI.setAction(EmergencyCoordinator.ACTION_STOP);
        stopI.setData(android.net.Uri.parse(
            "abohawa://emergency-stop/"
            +android.net.Uri.encode(tag)));
        stopI.putExtra("emergency_id",tag);
        android.app.PendingIntent stopPi=android.app.PendingIntent
            .getBroadcast(app,sbn.getId()+50000,stopI,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                |android.app.PendingIntent.FLAG_IMMUTABLE);
        android.app.Notification.Builder nb=
            android.os.Build.VERSION.SDK_INT>=26
            ?new android.app.Notification.Builder(app,
                WeatherEngine.EMERGENCY_DIRECT_CHANNEL)
            :new android.app.Notification.Builder(app);
        nb.setSmallIcon(R.drawable.ic_launcher)
          .setContentTitle(WeatherEngine.displayTitle(
              title.length()>0?title:"Emergency",3))
          .setContentText(b==null?"":b.toString())
          .setStyle(new android.app.Notification
              .BigTextStyle().bigText(b==null?"":b.toString()))
          .setContentIntent(pi)
          .setAutoCancel(true)
          .setPriority(old
              ?android.app.Notification.PRIORITY_HIGH
              :android.app.Notification.PRIORITY_MAX)
          .setCategory(android.app.Notification.CATEGORY_ALARM)
          .setVisibility(
              android.app.Notification.VISIBILITY_PUBLIC)
          .setWhen(sbn.getPostTime())
          .setShowWhen(true)
          .setSortKey(old?"2-emergency-old":"0-emergency")
          .addAction(android.R.drawable.ic_media_pause,
              "Stop",stopPi);
        nb.getExtras().putInt("sev",3);
        android.app.NotificationManager nm=
            (android.app.NotificationManager)app.getSystemService(
                Context.NOTIFICATION_SERVICE);
        if(nm==null) return;
        // Own registry first so the listener never treats
        // this repost as another tray copy.
        WeatherEngine.applyUniqueGroup(nb,tag+":"+sbn.getId());
        PushReceiver.recordOwnNotif(app,tag,sbn.getId());
        markOwnCancel(tag,sbn.getId()); try{ cancelNotification(sbn.getKey()); }
        catch(Exception ignored){}
        nm.notify(tag,sbn.getId(),nb.build());
    }

    static String statusText(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        java.text.SimpleDateFormat tf =
            new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US);
        StringBuilder sb = new StringBuilder();
        sb.append("Listener access: ")
          .append(isGranted(ctx) ? "GRANTED" : "NOT granted");
        sb.append("\nListener connected: ")
          .append(pr.getBoolean("listenerConnected", false)
              ? "yes" : "no");
        long hb = pr.getLong("listenerHeartbeatAt", 0);
        if (hb > 0) sb.append("\nHeartbeat: ")
            .append((System.currentTimeMillis() - hb) / 1000)
            .append("s ago, count ")
            .append(pr.getLong("listenerHeartbeatCount", 0))
            .append(", max gap ")
            .append(pr.getLong("listenerMaxGapMs", 0) / 1000)
            .append("s");
        else sb.append("\nHeartbeat: none yet");
        long so = pr.getLong("listenerScreenOnAt", 0);
        sb.append("\nLast screen-on heard by listener: ")
          .append(so > 0 ? tf.format(new java.util.Date(so))
                         : "never");
        long own = pr.getLong("listenerOwnNotifAt", 0);
        sb.append("\nOwn notifications seen: ")
          .append(pr.getLong("listenerOwnNotifCount", 0));
        if (own > 0) sb.append(" (last ")
            .append(tf.format(new java.util.Date(own)))
            .append(")");
        long lc = pr.getLong("listenerCheckDoneAt", 0);
        sb.append("\nOff-screen listener checks (risk 90s/3 min, "
            + "calm 5 min, low-battery longer): ")
          .append(pr.getLong("listenerCheckCount", 0));
        if (lc > 0) {
            sb.append(" (last ")
              .append(tf.format(new java.util.Date(lc)))
              .append(", took ")
              .append(pr.getLong("listenerCheckDurationMs", 0)
                  / 1000).append("s, ")
              .append(pr.getString("listenerCheckResult", ""))
              .append(")");
            long lastAny = Math.max(pr.getLong("lastCheck", 0),
                pr.getLong("listenerCheckAt", 0));
            long dueMs = offscreenIntervalMs(lowBattery(ctx),
                currentRisk(pr));
            if (Outage.state(ctx) == Outage.NORMAL
                    && !EmergencyCoordinator.isWindowOpen(ctx))
                dueMs = Math.max(dueMs, Outage.shadowIntervalMs(
                    currentRisk(pr), lowBattery(ctx)));
            if (lastAny > 0) sb.append("\nNext off-screen "
                + "check due: ").append(tf.format(
                    new java.util.Date(lastAny + dueMs)))
              .append(" (screen off thakle)");
        }
        long pf = pr.getLong("prefetchAt", 0);
        sb.append("\nPrefetch/poll (screen-on 60s, low-battery "
            + "2 min; screen-off risk 60s, calm 2 min): ")
          .append(pr.getLong("prefetchCount", 0)).append(" runs");
        if (pf > 0) sb.append(", last ")
            .append(tf.format(new java.util.Date(pf)))
            .append(", ").append(pr.getString("prefetchResult", ""));
        long hbAge = hb > 0
            ? (System.currentTimeMillis() - hb) / 1000 : -1;
        if (hb <= 0)
            sb.append("\nWARNING: listener heartbeat none yet"
                + " (never beaten), self-heal rebind cholche (")
              .append(pr.getLong("listenerRebindCount", 0))
              .append(" tries). Grant ON ache kina dekho.");
        else if (EmergencyCoordinator.heartbeatStalePure(hb,
                System.currentTimeMillis()))
            sb.append("\nWARNING: listener heartbeat stale ")
              .append(hbAge)
              .append("s, self-heal rebind cholche (")
              .append(pr.getLong("listenerRebindCount", 0))
              .append(" tries). Grant ON ache kina dekho.");
        sb.append("\n").append(
            EmergencyCoordinator.statusLine(ctx));
        sb.append("\nPrivacy: other apps' notifications are "
            + "never read or stored. Only Instaweather's own "
            + "notification time is kept.");
        return sb.toString();
    }
}
