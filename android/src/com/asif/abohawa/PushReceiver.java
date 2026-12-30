package com.asif.abohawa;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Server push (v3.36): direct FCM registration through the Google
// services already on the phone (microG/container), no extra library
// or app, no API key in source. The token lives only in this phone's
// private prefs and is sent only to the user's own push server
// (HTTPS, header x-app-secret + body) so the server knows where to
// alert. Never log it, never send it to chat/GitHub. Sender ID is
// the Firebase project number (config, not a secret).
//
// v3.36 sync + dedupe:
// - Silent data push type=loc: reply with last known location
//   (permission + location on, fresh fix), else the saved place.
//   No notification is shown.
// - POST /sync also on app open, place change and token ready.
// - Server alert push carries alertId + type: stored in prefs, and
//   a local alert of the same type within 2 hours is suppressed
//   (WeatherEngine checks serverAlert_<key>). If the server sends
//   nothing, local alerts still fire: they are the backup.
public class PushReceiver extends BroadcastReceiver {
    public static final String SENDER_ID = "177175403292";
    public static final String CHANNEL = "alerts";
    public static final String SYNC_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/sync";
    // Control-push ack endpoints (both servers): the device
    // confirms receipt of a data-only server_down/server_ok so
    // the sender stops resending. Same auth as /sync:
    // header x-app-secret = fcmToken, JSON {controlId,type,ts}.
    public static final String ACK_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/ack";
    public static final String WATCHDOG_ACK_URL =
        "https://instaweather-watchdog.pallobhasan62.workers.dev/ack";
    static final long SERVER_DEDUPE_MS = 2*3600*1000L;
    // v4.19: exact-alertId dedupe must cover the longest pending
    // life (sev3 6h; sev2 3h), not 30 min / 2h. A phone frozen
    // >30 min after the tray copy buzzed must not buzz the same
    // alertId again from pending/data. Type suppression
    // (serverAlert_<key>) stays 2h via serverSuppresses.
    static final long ALERT_ID_DEDUPE_MS = 6*3600*1000L;
    static final long TRAY_DEDUPE_MS = ALERT_ID_DEDUPE_MS;
    // v4.14: x-app-secret is ONLY Asif's own server secret from
    // Safe > Server (same APP_SECRET in both Cloudflare workers).
    // The FCM token is never auth; it travels only as the delivery
    // address in the /sync body. No secret entered = empty header,
    // server calls fail closed until he pastes it in Safe.
    static String authHeader(Context ctx, String token) {
        try {
            String s = SecretStore.get(prefs(ctx), "appSecret");
            if (s != null && s.length() >= 16) return s;
        } catch (Exception ignored) {}
        return "";
    }
    static final long SYNC_THROTTLE_MS = 10*60*1000L;

    public static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Server alerts", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Sound + popup alerts from the Instaweather server");
                ch.setSound(RingtoneManager.getDefaultUri(
                        RingtoneManager.TYPE_NOTIFICATION),
                    new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0, 250, 120, 250});
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    // Ask Google services on the phone for a push token.
    // Result arrives in onReceive (REGISTRATION).
    public static void register(Context ctx) {
        try {
            ensureChannel(ctx);
            Intent intent = new Intent("com.google.android.c2dm.intent.REGISTER");
            intent.setPackage("com.google.android.gms");
            PendingIntent app = PendingIntent.getBroadcast(ctx, 0,
                new Intent().setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_IMMUTABLE);
            intent.putExtra("app", app);
            // Full legacy registration extras (microG/GMS): v3.34
            // sent only "sender" and got SERVICE_NOT_AVAILABLE.
            // scope/subscription/subtype must all carry the sender
            // ID, exactly as the Firebase/GCM client libraries do.
            intent.putExtra("scope", "GCM");
            intent.putExtra("sender", SENDER_ID);
            intent.putExtra("subscription", SENDER_ID);
            intent.putExtra("subtype", SENDER_ID);
            intent.putExtra("X-subscription", SENDER_ID);
            intent.putExtra("X-subtype", SENDER_ID);
            ctx.startService(intent);
            prefs(ctx).edit().putLong("fcmRegisterAt",
                System.currentTimeMillis()).apply();
        } catch (Exception e) {
            prefs(ctx).edit().putString("fcmError",
                "no Google services: " + e.getClass().getSimpleName()).apply();
        }
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    // ---- Pure helpers (unit-tested in tests/SelfCheck.java) ----

    // A server alert suppresses the same-type local alert for
    // 2 hours after it was received. Small clock skew (server
    // timestamp slightly ahead) still counts as just received.
    static boolean serverSuppresses(long serverAtMs, long nowMs) {
        if (serverAtMs <= 0) return false;
        long age = nowMs - serverAtMs;
        return age >= -5*60*1000L && age < SERVER_DEDUPE_MS;
    }

    // v4.93 control dedupe set + same-type suppression.
    // CF watchdog and Apps Script mint DIFFERENT controlIds
    // for the same episode, and the old single lastControlId
    // slot was overwritten by whichever arrived second, so a
    // resend/reminder of the first buzzed again. Now: a set
    // of seen controlIds (refreshed on every receipt, so the
    // hourly same-id reminder never re-buzzes after 2h), plus
    // same-type suppression (a second server_down from the
    // other watchdog inside 2h of the buzz, refreshed by each
    // suppressed receipt, is silent; the opposite type still
    // buzzes). sim- test controls are exempt from same-type
    // suppression and never overwrite the real buzz state.
    static final long CONTROL_DEDUPE_MS = 7*24*3600*1000L;
    static boolean isSimControl(String controlId) {
        return controlId != null && controlId.startsWith("sim-");
    }
    // v4.95 canonical dedupe id: one spelling everywhere
    // (data copy, tray tag, pending companion, ack), so a
    // whitespace-padded copy cannot buzz/ack as a different
    // control. Prefix case is canonicalised; the UUID body
    // is left exact (case-sensitive ids stay distinct).
    static String canonicalControlId(String controlId) {
        if (controlId == null) return null;
        String c = controlId.trim();
        if (c.length() == 0) return c;
        int dash = c.indexOf('-');
        if (dash > 0) {
            String pre = c.substring(0, dash).toLowerCase(Locale.US);
            if (pre.equals("down") || pre.equals("ok")
                    || pre.equals("sim"))
                return pre + c.substring(dash);
        }
        return c;
    }
    static boolean controlSeenPure(String all, String controlId,
            long now) {
        return idSetSeen(all, controlId, now, CONTROL_DEDUPE_MS);
    }
    static boolean controlSuppressPure(boolean seenId,
            String buzzType, long buzzAt, String type,
            String controlId, long now) {
        // Only the SAME controlId is suppressed. A different
        // watchdog's same-type control is a distinct episode
        // signal and must buzz; sliding same-type suppression
        // silenced it for 2h and each suppressed receipt
        // renewed the window.
        return seenId;
    }
    static boolean controlSeen(SharedPreferences pr,
            String controlId0, long now) {
        String controlId = canonicalControlId(controlId0);
        if (controlSeenPure(pr.getString("controlSeenIds", ""),
                controlId, now)) return true;
        // Legacy single slot from older versions.
        return controlId != null && controlId.length() > 0
            && controlId.equals(canonicalControlId(
                pr.getString("lastControlId", "")))
            && serverSuppresses(pr.getLong("lastControlAt", 0), now);
    }
    static boolean controlSuppress(SharedPreferences pr,
            String type, String controlId0, long now) {
        String controlId = canonicalControlId(controlId0);
        return controlSuppressPure(controlSeen(pr, controlId, now),
            pr.getString("controlBuzzType", ""),
            pr.getLong("controlBuzzAt", 0), type, controlId, now);
    }
    // Stale companion: a delayed down- companion arriving
    // after a newer ok- control (or vice versa) must be
    // dropped, never buzz/recorded as the current state.
    // Server-ts comparison when known; otherwise device
    // order: opposite type buzzed after this companion
    // was first received (entryAt). Sim tests exempt.
    static boolean companionStalePure(String controlId,
            String type,long serverTs,long entryAt,
            long latestControlAt,String buzzType,long buzzAt){
        if(isSimControl(controlId)) return false;
        if(serverTs>0&&latestControlAt>serverTs) return true;
        if(type!=null&&buzzType!=null&&buzzType.length()>0
                &&!type.equals(buzzType)
                &&entryAt>0&&buzzAt>entryAt) return true;
        return false;
    }
    static boolean companionStale(SharedPreferences pr,
            String controlId,String type,String[] entry){
        long serverTs=0,entryAt=0;
        if(entry!=null){
            try{ serverTs=Long.parseLong(entry[1]); }
            catch(Exception ignored){}
            try{ entryAt=Long.parseLong(entry[2]); }
            catch(Exception ignored){}
            if(type==null||type.length()==0) type=entry[0];
        }
        return companionStalePure(controlId,type,serverTs,
            entryAt,pr.getLong("serverControlAt",0),
            pr.getString("controlBuzzType",""),
            pr.getLong("controlBuzzAt",0));
    }
    // Record a confirmed control buzz (rendered by the app or
    // companion display confirmed by the listener).
    static synchronized void recordControlBuzz(Context ctx,
            String controlId0, String type, long now) {
        String controlId = canonicalControlId(controlId0);
        if (controlId == null || controlId.length() == 0) return;
        // v5.01-A stamp with DEVICE confirmation time, not
        // the server ts: an old server ts made idSetAdd
        // prune every newer seen id (age < -5min) and the
        // entry itself could already look expired.
        long stamp = System.currentTimeMillis();
        SharedPreferences pr = prefs(ctx);
        SharedPreferences.Editor ed = pr.edit()
            .putString("controlSeenIds", idSetAdd(
                pr.getString("controlSeenIds", ""), controlId,
                stamp, CONTROL_DEDUPE_MS, 32))
            .putString("lastControlId", controlId)
            .putLong("lastControlAt", stamp);
        // A stale opposite-type record (delayed companion
        // confirmed late) must not overwrite the newer
        // buzz state; the seen-id above still dedupes it.
        String[] pendEntry=pendingCompanionEntry(pr,controlId);
        boolean staleType=companionStale(pr,controlId,type,
            pendEntry);
        if (!isSimControl(controlId) && type != null
                && type.length() > 0 && !staleType)
            ed.putString("controlBuzzType", type)
              .putLong("controlBuzzAt", stamp);
        ed.commit();
    }
    // Silent receipt of an already-buzzed control: the
    // dedupe set entry is kept, but its timestamp (and the
    // buzz window) is NOT renewed -- a suppressed receipt
    // must not extend suppression. First sighting only
    // (companion confirmed before data copy) records it.
    static synchronized void refreshControlSeen(Context ctx,
            String controlId0, String type, long now) {
        String controlId = canonicalControlId(controlId0);
        if (controlId == null || controlId.length() == 0) return;
        SharedPreferences pr = prefs(ctx);
        if (controlSeenPure(pr.getString("controlSeenIds", ""),
                controlId, now)) return; // keep original stamp
        pr.edit().putString("controlSeenIds", idSetAdd(
                pr.getString("controlSeenIds", ""), controlId,
                now, CONTROL_DEDUPE_MS, 32)).commit();
    }

    // Control ts is a SERVER send time: accept seconds or
    // millis, clamp a far-future value to now+5min (clock
    // skew), and keep unknown as 0. Device now is never
    // substituted: mixing it into serverControlAt could mark
    // a genuinely newer server control stale.
    static long normalizeControlTs(long raw, long now) {
        if (raw <= 0) return 0;
        if (raw < 100000000000L) raw *= 1000L;
        return Math.min(raw, now + 5 * 60 * 1000L);
    }
    // Pending companions are a MAP (several controls can be
    // in flight at once; the old single slot lost all but
    // the last). v5.01-A durable entry:
    // encId|type|serverTs|at|encTitle|encBody|attempts
    // (legacy 4-field entries still read). Title/body ride
    // in prefs so the fallback survives process death /
    // container freeze; the deadline is at+15s and is
    // rechecked on listener heartbeat, pending flush,
    // Scheduler.schedule and a dedicated alarm.
    static synchronized void addPendingCompanion(Context ctx,
            String controlId, String type, long serverTs,
            long now) {
        addPendingCompanion(ctx,controlId,type,serverTs,now,
            "","",0);
    }
    static synchronized void addPendingCompanion(Context ctx,
            String controlId, String type, long serverTs,
            long now,String title,String body,int attempts) {
        String id = canonicalControlId(controlId);
        if (id == null || id.length() == 0) return;
        SharedPreferences pr = prefs(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append(encId(id)).append('|')
          .append(type == null ? "" : type).append('|')
          .append(serverTs).append('|').append(now)
          .append('|').append(encId(title==null?"":title))
          .append('|').append(encId(body==null?"":body))
          .append('|').append(attempts);
        int kept = 1;
        for (String e : pr.getString("pendingCompanions", "")
                .split(";")) {
            String[] p = e.split("\\|", -1);
            if (p.length < 4 || kept >= 16) continue;
            if (p[0].equals(encId(id))) continue;
            try {
                long at = Long.parseLong(p[3]);
                // Keep due-but-unprocessed entries up to 6h:
                // pruning at 1h lost the fallback when the
                // process was frozen past the deadline.
                if (now - at < 6 * 3600 * 1000L) {
                    sb.append(';').append(e); kept++;
                }
            } catch (Exception ignored) {}
        }
        pr.edit().putString("pendingCompanions", sb.toString())
            .putString("pendingCompanionId", id)
            .putString("pendingCompanionType",
                type == null ? "" : type)
            .putLong("pendingCompanionTs", serverTs)
            .putLong("pendingCompanionAt", now).commit();
    }
    static String decId(String s){
        try{ return java.net.URLDecoder.decode(s,"UTF-8"); }
        catch(Exception e){ return s; }
    }
    // Returns {type, serverTs, at, title, body, attempts}
    // or null. Caller may hold the class lock.
    static synchronized String[] pendingCompanionEntry(
            SharedPreferences pr, String controlId) {
        String id = canonicalControlId(controlId);
        if (id == null) return null;
        for (String e : pr.getString("pendingCompanions", "")
                .split(";")) {
            String[] p = e.split("\\|", -1);
            if (p.length >= 4 && p[0].equals(encId(id)))
                return new String[]{p[1], p[2], p[3],
                    p.length>4?decId(p[4]):"",
                    p.length>5?decId(p[5]):"",
                    p.length>6?p[6]:"0"};
        }
        if (id.equals(canonicalControlId(
                pr.getString("pendingCompanionId", ""))))
            return new String[]{
                pr.getString("pendingCompanionType", ""),
                String.valueOf(pr.getLong("pendingCompanionTs", 0)),
                String.valueOf(pr.getLong("pendingCompanionAt", 0)),
                "","","0"};
        return null;
    }
    static synchronized boolean removePendingCompanion(
            Context ctx, String controlId) {
        String id = canonicalControlId(controlId);
        if (id == null) return false;
        SharedPreferences pr = prefs(ctx);
        boolean found = pendingCompanionEntry(pr, id) != null;
        StringBuilder sb = new StringBuilder();
        for (String e : pr.getString("pendingCompanions", "")
                .split(";")) {
            String[] p = e.split("\\|", -1);
            if (p.length < 4 || p[0].equals(encId(id))) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(e);
        }
        SharedPreferences.Editor ed = pr.edit()
            .putString("pendingCompanions", sb.toString());
        if (id.equals(canonicalControlId(
                pr.getString("pendingCompanionId", ""))))
            ed.remove("pendingCompanionId")
              .remove("pendingCompanionType")
              .remove("pendingCompanionTs")
              .remove("pendingCompanionAt");
        ed.commit();
        return found;
    }
    // Fallback-rendered marker: a companion posting that
    // arrives after the fallback claimed/rendered is
    // cancelled by the listener, never a double sound.
    static synchronized void markFallbackClaimed(Context ctx,
            String controlId, long now) {
        String id = canonicalControlId(controlId);
        if (id == null || id.length() == 0) return;
        SharedPreferences pr = prefs(ctx);
        pr.edit().putString("fallbackClaimedIds", idSetAdd(
            pr.getString("fallbackClaimedIds", ""), id, now,
            10 * 60 * 1000L, 32)).commit();
    }
    static boolean fallbackClaimed(SharedPreferences pr,
            String controlId, long now) {
        return idSetSeen(pr.getString("fallbackClaimedIds", ""),
            canonicalControlId(controlId), now, 10 * 60 * 1000L);
    }
    static synchronized void clearFallbackClaimed(Context ctx,
            String controlId) {
        String id = canonicalControlId(controlId);
        SharedPreferences pr = prefs(ctx);
        StringBuilder sb = new StringBuilder();
        for (String e : pr.getString("fallbackClaimedIds", "")
                .split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0 || e.substring(0, at).equals(encId(id)))
                continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(e);
        }
        pr.edit().putString("fallbackClaimedIds", sb.toString())
            .commit();
    }

    // Companion fallback: if the listener has not confirmed
    // the system companion posting within the timeout (it
    // was suppressed, or the listener is off/dead), render
    // the control once ourselves. v5.01-A durable: entry
    // persisted with title/body/deadline, a dedicated alarm
    // at the deadline, and rechecks on heartbeat/flush/
    // schedule -- process death no longer loses it while
    // the receipt ack already stopped server resends.
    // The claim is atomic under the class lock, so a
    // confirmed/dismissed companion never double-sounds.
    static final long COMPANION_FALLBACK_MS = 15 * 1000L;
    static void scheduleCompanionFallback(final Context ctx,
            final String controlId, final String type,
            final String title, final String body) {
        final Context app = ctx.getApplicationContext();
        try { Scheduler.scheduleCompanionCheck(app,
            System.currentTimeMillis() + COMPANION_FALLBACK_MS,
            controlId); }
        catch (Exception ignored) {}
        Thread t = new Thread(new Runnable() { public void run() {
            // Early tray confirm at 5s: if the companion is
            // in the tray it already sounded; recording now
            // means a later dismissal cannot make the 15s
            // fallback render a second sound.
            try { Thread.sleep(5000); }
            catch (Exception ignored) {}
            try { confirmCompanionFromTray(app, controlId); }
            catch (Exception ignored) {}
            try { Thread.sleep(COMPANION_FALLBACK_MS - 5000); }
            catch (Exception ignored) {}
            runCompanionFallback(app, controlId);
        }});
        t.setDaemon(true);
        try { t.start(); } catch (Throwable ignored) {}
    }
    // Tray copy present = companion displayed/sounded.
    // Returns true when confirmed (pending removed).
    static boolean confirmCompanionFromTray(Context app,
            String controlId) {
        synchronized (PushReceiver.class) {
            SharedPreferences pr = prefs(app);
            String[] entry = pendingCompanionEntry(pr, controlId);
            if (entry == null) return true; // already settled
            if (companionStale(pr,controlId,entry[0],entry)) {
                removePendingCompanion(app,controlId);
                return true; // stale: drop, never record
            }
            try {
                android.app.NotificationManager nm =
                    (android.app.NotificationManager)
                    app.getSystemService(
                        Context.NOTIFICATION_SERVICE);
                if (nm != null
                        && android.os.Build.VERSION.SDK_INT >= 23) {
                    for (android.service.notification
                            .StatusBarNotification sbn
                            : nm.getActiveNotifications()) {
                        // Tag alone is not proof: our own
                        // alert notification can carry the
                        // same tag. Only a non-own posting
                        // confirms the system companion.
                        if (sbn != null && controlId.equals(
                                canonicalControlId(sbn.getTag()))
                                && !isOwnNotif(pr,sbn.getTag(),
                                    sbn.getId(),
                                    System.currentTimeMillis())) {
                            recordControlBuzz(app, controlId,
                                entry[0],
                                System.currentTimeMillis());
                            removePendingCompanion(app, controlId);
                            return true;
                        }
                    }
                }
            } catch (Exception ignored) {}
            return false;
        }
    }
    static void runCompanionFallback(final Context app,
            final String controlId) {
        String type, title, body;
        long serverTs = 0;
        long claimEntryAt = 0;
        int attempts = 0;
        synchronized (PushReceiver.class) {
            SharedPreferences pr = prefs(app);
            String[] entry = pendingCompanionEntry(pr, controlId);
            if (entry == null) return; // confirmed/claimed
            type = entry[0];
            title = entry[3];
            body = entry[4];
            try { serverTs = Long.parseLong(entry[1]); }
            catch (Exception ignored) {}
            try { attempts = Integer.parseInt(entry[5]); }
            catch (Exception ignored) {}
            try { claimEntryAt = Long.parseLong(entry[2]); }
            catch (Exception ignored) {}
            long now = System.currentTimeMillis();
            // Stale control (a newer opposite control already
            // landed): never buzz the old episode late.
            if (companionStale(pr,controlId,type,entry)
                    || controlSuppress(pr, type, controlId, now)) {
                removePendingCompanion(app, controlId);
                return;
            }
            if (confirmCompanionFromTray(app, controlId)) return;
            // Atomic claim: remove pending + mark fallback
            // before rendering, under the listener's lock.
            removePendingCompanion(app, controlId);
            markFallbackClaimed(app, controlId, now);
        }
        final String fType = type;
        final String fTitle = title;
        final String fBody = body;
        final long fServerTs = serverTs;
        // Receipt time as eventTs: a companion received
        // before an Emergency Stop must not buzz after it.
        final long fEntryAt = claimEntryAt;
        final int fAttempts = attempts;
        int nid = 300000
            + (controlId.hashCode() & Integer.MAX_VALUE) % 90000;
        // v5.01-A canonical control id: distinct watchdogs
        // with identical title/body must not suppress each
        // other through the 30-min text-hash gate; only the
        // same controlId dedupes.
        boolean ok = WeatherEngine.notifyAlertSevMeta(app,
            fTitle == null || fTitle.length() == 0
                ? "Instaweather" : fTitle,
            fBody == null ? "" : fBody, nid, 1,
            "control:" + controlId,
            new Runnable() { public void run() {
                recordControlBuzz(app, controlId, fType,
                    System.currentTimeMillis());
            }},
            new Runnable() { public void run() {
                // Render failed/deferred-dropped: clear the
                // marker and requeue durably (bounded), so
                // a late companion/resend/recheck can buzz.
                clearFallbackClaimed(app, controlId);
                if (fAttempts < 3) {
                    addPendingCompanion(app, controlId, fType,
                        fServerTs, System.currentTimeMillis()
                            - COMPANION_FALLBACK_MS + 60000,
                        fTitle, fBody, fAttempts + 1);
                    try { Scheduler.scheduleCompanionCheck(app,
                        System.currentTimeMillis() + 60000,
                        controlId); }
                    catch (Exception ignored) {}
                }
            }}, fEntryAt>0?fEntryAt
                :System.currentTimeMillis(),
            new WeatherEngine.AlertMeta(
                fType.equals("server_down")
                    ?"source_problem":"source_back",
                fServerTs>0?fServerTs:fEntryAt,0));
        if (!ok && !WeatherEngine.wasLastNotifyDeferred()) {
            // Main-thread async path reports through the
            // callbacks above; off-main failure already ran
            // onFailed. Nothing extra to clear here.
        }
    }
    // Re-arm a per-control fallback alarm for every
    // persisted companion (boot/update/clock change loses
    // alarms; a single shared PendingIntent used to let
    // one control overwrite another's deadline).
    static void rearmCompanionAlarms(Context app){
        try{
            SharedPreferences pr=prefs(app);
            for(String e:pr.getString("pendingCompanions","")
                    .split(";")){
                String[] p=e.split("\\|",-1);
                if(p.length<4) continue;
                try{
                    long at=Long.parseLong(p[3]);
                    Scheduler.scheduleCompanionCheck(app,
                        at+COMPANION_FALLBACK_MS,decId(p[0]));
                }catch(Exception ignored){}
            }
            String legacy=canonicalControlId(
                pr.getString("pendingCompanionId",""));
            if(legacy!=null&&legacy.length()>0
                    &&pendingCompanionEntry(pr,legacy)!=null)
                Scheduler.scheduleCompanionCheck(app,
                    pr.getLong("pendingCompanionAt",0)
                        +COMPANION_FALLBACK_MS,legacy);
        }catch(Exception ignored){}
    }
    // Recheck every persisted companion past its deadline.
    static void checkPendingCompanions(Context app) {
        java.util.List<String> due =
            new java.util.ArrayList<String>();
        long now = System.currentTimeMillis();
        synchronized (PushReceiver.class) {
            SharedPreferences pr = prefs(app);
            for (String e : pr.getString("pendingCompanions", "")
                    .split(";")) {
                String[] p = e.split("\\|", -1);
                if (p.length < 4) continue;
                try {
                    long at = Long.parseLong(p[3]);
                    if (now - at >= COMPANION_FALLBACK_MS)
                        due.add(decId(p[0]));
                } catch (Exception ignored) {}
            }
            // Legacy single slot with no map entry.
            String legacy = canonicalControlId(
                pr.getString("pendingCompanionId", ""));
            if (legacy != null && legacy.length() > 0
                    && pendingCompanionEntry(pr, legacy) != null
                    && !due.contains(legacy)
                    && now - pr.getLong("pendingCompanionAt", 0)
                        >= COMPANION_FALLBACK_MS)
                due.add(legacy);
        }
        for (String id : due) runCompanionFallback(app, id);
    }
    private static volatile long lastCompanionCheckAt = 0;
    static void checkPendingCompanionsAsync(final Context ctx) {
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastCompanionCheckAt < 5000) return;
        lastCompanionCheckAt = nowMs;
        final Context app = ctx.getApplicationContext();
        // Cheap gate: no persisted companion, no thread.
        String raw = prefs(app).getString("pendingCompanions", "");
        String legacy = prefs(app).getString(
            "pendingCompanionId", "");
        if ((raw == null || raw.length() == 0)
                && (legacy == null || legacy.length() == 0))
            return;
        Thread t = new Thread(new Runnable() { public void run() {
            try { checkPendingCompanions(app); }
            catch (Throwable ignored) {}
        }});
        t.setDaemon(true);
        try { t.start(); } catch (Throwable ignored) {}
    }

    static String normalizeServerType(String raw) {
        if (raw == null) return "";
        return raw.trim().toLowerCase(Locale.US)
            .replace('-', '_').replace(' ', '_');
    }

    // Server alert type -> local WeatherEngine alert keys it
    // replaces. Accepts both the local key names and plain names
    // (rain, thunder, fog...). Unknown type -> no local key, so
    // nothing is suppressed by guesswork.
    static String[] serverLocalKeys(String rawType) {
        String t = normalizeServerType(rawType);
        if (t.equals("lightning")) return new String[]{"lightning"};
        if (t.equals("thunder") || t.equals("thunderstorm"))
            return new String[]{"thunder"};
        if (t.equals("rain"))
            return new String[]{"rain_start", "rain_now", "heavy_rain"};
        if (t.equals("rain_soon") || t.equals("rain_start"))
            return new String[]{"rain_start"};
        if (t.equals("rain_now") || t.equals("rain_started"))
            return new String[]{"rain_now"};
        if (t.equals("rain_stop") || t.equals("rain_stopped"))
            return new String[]{"rain_stop"};
        if (t.equals("heavy_rain")) return new String[]{"heavy_rain"};
        if (t.equals("temp") || t.equals("temp_change")
                || t.equals("temperature"))
            return new String[]{"temp_change", "temp_swing"};
        if (t.equals("temp_swing")) return new String[]{"temp_swing"};
        if (t.equals("heat")) return new String[]{"heat"};
        if (t.equals("wind") || t.equals("gust")) return new String[]{"wind"};
        if (t.equals("fog")) return new String[]{"fog", "fog_taf"};
        if (t.equals("fog_taf")) return new String[]{"fog_taf"};
        if (t.equals("aqi") || t.equals("air")) return new String[]{"aqi"};
        if (t.equals("route_emergency"))
            return new String[]{"route_emergency"};
        if (t.equals("route_departure"))
            return new String[]{"route_departure"};
        if (t.equals("dual_thunder"))
            return new String[]{"dual_thunder"};
        if (t.equals("dual_heavy_rain"))
            return new String[]{"dual_heavy_rain"};
        if (t.equals("dual_rain_start"))
            return new String[]{"dual_rain_start"};
        if (t.equals("bmd_cap") || t.equals("bmd"))
            return new String[]{"bmd_cap"};
        return new String[0];
    }

    // alertId like "rain_start:1718..." / "rain-1718" -> type part.
    static String typeFromAlertId(String alertId) {
        if (alertId == null) return "";
        String id = alertId.trim();
        int cut = id.length();
        for (char c : new char[]{':', '-', '|', '/'}) {
            int i = id.indexOf(c);
            if (i > 0 && i < cut) cut = i;
        }
        // "rain_start_1718": trailing _<digits> is not part of type.
        String head = id.substring(0, cut);
        int u = head.lastIndexOf('_');
        if (u > 0 && head.substring(u + 1).matches("[0-9]+"))
            head = head.substring(0, u);
        return normalizeServerType(head);
    }

    // v3.87 bundle: a server alert carries every key it covers
    // (keys="thunder,heavy_rain"), not only the first. Expand
    // each to its local keys; unknown keys suppress nothing.
    static String[] bundleLocalKeys(String keysCsv, String fallbackType) {
        java.util.LinkedHashSet<String> out =
            new java.util.LinkedHashSet<>();
        String csv = keysCsv != null && keysCsv.trim().length() > 0
            ? keysCsv : (fallbackType == null ? "" : fallbackType);
        for (String part : csv.split("[,+]")) {
            String t = normalizeServerType(part);
            if (t.length() == 0) continue;
            for (String k : serverLocalKeys(t)) out.add(k);
            // A raw local key name also records itself, so a
            // future key the map does not know still dedupes
            // against the identical local key.
            if (t.matches("[a-z][a-z0-9_]{2,40}")) out.add(t);
        }
        return out.toArray(new String[0]);
    }

    // Deterministic local event identity: same key inside the
    // same clock hour is the same event. The server is asked
    // to send eventId in this same "<key>:<hourEpoch>" shape;
    // when it sends its own shape, the key-window dedupe below
    // still gives one sound per event.
    static String eventIdFor(String key, long nowMs) {
        return key + ":" + (nowMs / 3600000L);
    }

    static boolean eventSeen(SharedPreferences pr, String pref,
            String eventId, long now) {
        if (eventId == null || eventId.length() == 0) return false;
        for (String e : pr.getString(pref, "").split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0) continue;
            if (e.substring(0, at).equals(encId(eventId))) {
                try {
                    long ts = Long.parseLong(e.substring(at + 1));
                    if (serverSuppresses(ts, now)) return true;
                } catch (Exception ignored) {}
            }
        }
        return false;
    }

    static String eventSetAdd(String all, String eventId, long now,
            int cap) {
        StringBuilder sb = new StringBuilder();
        sb.append(encId(eventId)).append('@').append(now);
        int kept = 1;
        for (String e : all.split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0 || kept >= cap) continue;
            if (e.substring(0, at).equals(encId(eventId))) continue;
            try {
                long ts = Long.parseLong(e.substring(at + 1));
                if (now - ts >= 0 && now - ts < SERVER_DEDUPE_MS) {
                    sb.append(';').append(e); kept++;
                }
            } catch (Exception ignored) {}
        }
        return sb.toString();
    }

    // Local already buzzed this event: every bundle key has a
    // recent local alert at >= this severity, or the exact
    // eventId was fired locally. A severity escalation or a
    // genuinely new key in the bundle still buzzes.
    // 0 = not covered, 1 = held local claim only (queued,
    // not yet buzzed: server backup must NOT be terminal-
    // acked, it is the fallback if the held copy dies),
    // 2 = actually buzzed locally.
    static int localBuzzState(SharedPreferences pr,
            String[] localKeys, String eventId, int sev, long now) {
        if (eventSeen(pr, "localEventIds", eventId, now)) return 2;
        if (localKeys == null || localKeys.length == 0) return 0;
        // v4.13 H6 held claim: a queued held local alert covering
        // every bundle key at >= sev suppresses the server copy
        // while held; expiry/eviction removes the entry and the
        // claim with it, so nothing is burned for a lost alert.
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                pr.getString("localPending", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject q = arr.optJSONObject(i);
                if (q == null) continue;
                String lk = q.optString("localKeys", "");
                if (lk.length() == 0) continue;
                long created = q.optLong("createdAt", 0);
                if (PendingAlerts.pendingExpiredEntry(q,now)) continue;
                boolean covers = true;
                for (String k : localKeys) {
                    boolean found = false;
                    for (String part : lk.split(",")) {
                        int c = part.lastIndexOf(':');
                        if (c > 0 && part.substring(0, c).equals(k)) {
                            int ks = 1;
                            try { ks = Integer.parseInt(
                                part.substring(c + 1)); }
                            catch (Exception ignored) {}
                            if (ks >= sev) found = true;
                        }
                    }
                    if (!found) { covers = false; break; }
                }
                if (covers) {
                    // Held claim only unless every key also
                    // actually buzzed (checked below).
                    boolean allBuzzed = true;
                    for (String k : localKeys) {
                        long at = pr.getLong("alert_" + k, 0);
                        int ls = pr.getInt("alertsev_" + k, 0);
                        if (!serverSuppresses(at, now) || ls < sev)
                            allBuzzed = false;
                    }
                    return allBuzzed ? 2 : 1;
                }
            }
        } catch (Exception ignored) {}
        for (String k : localKeys) {
            long at = pr.getLong("alert_" + k, 0);
            int localSev = pr.getInt("alertsev_" + k, 0);
            if (!serverSuppresses(at, now) || localSev < sev)
                return 0;
        }
        return 2;
    }
    static boolean localAlreadyBuzzed(SharedPreferences pr,
            String[] localKeys, String eventId, int sev, long now) {
        return localBuzzState(pr, localKeys, eventId, sev, now) == 2;
    }
    // Original local buzz stamp (for suppression records:
    // terminal ack must not renew the 2h window from now).
    static long localBuzzAt(SharedPreferences pr,
            String[] localKeys, String eventId, long now) {
        long best = 0;
        if (localKeys != null) for (String k : localKeys) {
            long at = pr.getLong("alert_" + k, 0);
            if (serverSuppresses(at, now)) best = Math.max(best, at);
        }
        if (best == 0 && eventId != null)
            for (String e : pr.getString("localEventIds", "")
                    .split(";")) {
                int at = e.lastIndexOf('@');
                if (at > 0 && e.substring(0, at)
                        .equals(encId(eventId))) {
                    try { best = Long.parseLong(
                        e.substring(at + 1)); }
                    catch (Exception ignored) {}
                }
            }
        return best;
    }
    // Earliest known original buzz stamp for a terminal
    // record (local buzz, tray landing, or prior record).
    static long originalBuzzStamp(SharedPreferences pr,
            String alertId, String[] localKeys, String eventId,
            long now) {
        long stamp = localBuzzAt(pr, localKeys, eventId, now);
        if (stamp <= 0) stamp = idSetAt(
            pr.getString("trayAlertIds", ""), alertId);
        if (stamp <= 0) stamp = idSetAt(
            pr.getString("serverAlertIds", ""), alertId);
        return stamp > 0 && stamp <= now ? stamp : now;
    }
    static long idSetAt(String all, String id) {
        if (id == null) return 0;
        for (String e : (all == null ? "" : all).split(";")) {
            int at = e.lastIndexOf('@');
            if (at > 0 && e.substring(0, at).equals(encId(id))) {
                try { return Long.parseLong(e.substring(at + 1)); }
                catch (Exception ignored) {}
            }
        }
        return 0;
    }

    static String syncBody(double lat, double lon, String token) {
        String t = token == null ? "" : token
            .replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"lat\":" + String.format(Locale.US, "%.6f", lat)
            + ",\"lon\":" + String.format(Locale.US, "%.6f", lon)
            + ",\"token\":\"" + t + "\"}";
    }

    static String jsonEsc(String v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\') sb.append("\\\\");
            else if (c == '"') sb.append("\\\"");
            else if (c < 0x20) sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }

    // v3.87 full /sync payload (backward compatible: old fields
    // lat/lon/token unchanged, everything else is additive).
    // Sends dual place(s), route + departure, place name,
    // locationOff, outage state/epoch and, when present, the
    // outage journal for this epoch. Body stays under the
    // server's 8 KB limit: journal entries are trimmed oldest
    // first and the trim count is reported, never silent.
    static String syncBodyFull(Context ctx, double lat, double lon,
            String token) {
        SharedPreferences pr = prefs(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("{\"lat\":").append(String.format(Locale.US, "%.6f", lat))
            .append(",\"lon\":").append(String.format(Locale.US, "%.6f", lon))
            .append(",\"token\":\"").append(jsonEsc(token)).append("\"");
        String name = pr.getString("place", "");
        sb.append(",\"name\":\"").append(jsonEsc(name)).append("\"")
            .append(",\"placeName\":\"").append(jsonEsc(name)).append("\"")
            .append(",\"locationOff\":")
            .append(WeatherEngine.locationOff(ctx))
            .append(",\"manualPlace\":")
            .append(pr.getBoolean("manualPlace", false))
            .append(",\"syncVer\":2")
            .append(",\"ts\":").append(System.currentTimeMillis())
            .append(",\"state\":\"")
            .append(Outage.stateName(Outage.state(ctx))).append("\"")
            .append(",\"epoch\":").append(Outage.epoch(ctx));
        // Dual place(s): exact saved second place, or the
        // generic other centre the local dual check would use.
        double[] dual = WeatherEngine.dualTarget(ctx, lat, lon);
        if (dual != null) {
            String dualName = WeatherEngine.dualTargetName(ctx, lat, lon);
            String dualJson = "{\"lat\":" + String.format(Locale.US, "%.6f", dual[0])
                + ",\"lon\":" + String.format(Locale.US, "%.6f", dual[1])
                + ",\"name\":\"" + jsonEsc(dualName) + "\"}";
            sb.append(",\"dual\":").append(dualJson)
                .append(",\"dualPlaces\":[").append(dualJson).append("]");
        } else {
            sb.append(",\"dual\":null,\"dualPlaces\":[]");
        }
        if (pr.contains("routeLat") && pr.contains("routeLon")
                && !WeatherEngine.routeExpired(pr,
                    System.currentTimeMillis())) {
            sb.append(",\"route\":{\"lat\":")
                .append(String.format(Locale.US, "%.6f",
                    (double) pr.getFloat("routeLat", 0)))
                .append(",\"lon\":")
                .append(String.format(Locale.US, "%.6f",
                    (double) pr.getFloat("routeLon", 0)))
                .append(",\"name\":\"")
                .append(jsonEsc(pr.getString("routeName",
                    "destination")))
                .append("\"}")
                .append(",\"departure\":")
                .append(pr.getLong("routeDepartAt", 0))
                .append(",\"routeSetAt\":")
                .append(pr.getLong("routeSetAt", 0));
        } else {
            sb.append(",\"route\":null,\"departure\":0");
        }
        org.json.JSONArray journal = Outage.journal(ctx);
        if (journal.length() > 0) {
            // Oldest entries first, as many as fit the 8 KB
            // server limit. Entries that do not fit stay in
            // the journal for the next sync; they are never
            // silently dropped by an ack for this snapshot.
            org.json.JSONArray send = new org.json.JSONArray();
            StringBuilder sentIds = new StringBuilder();
            int sendLen = 2; // "[]"
            for (int i = 0; i < journal.length(); i++) {
                org.json.JSONObject e = journal.optJSONObject(i);
                if (e == null) continue;
                int eLen = e.toString().length() + 1;
                if (send.length() > 0
                        && sb.length() + sendLen + eLen > 7000)
                    break;
                sendLen += eLen;
                send.put(e);
                if (sentIds.length() > 0) sentIds.append(',');
                sentIds.append(e.optString("id", ""));
            }
            pr.edit().putString("journalSentIds", sentIds.toString())
                .putLong("journalSentAt", System.currentTimeMillis())
                .apply();
            sb.append(",\"journalEpoch\":").append(Outage.epoch(ctx))
                .append(",\"journal\":").append(send.toString())
                .append(",\"journalTrimmed\":")
                .append(journal.length() - send.length());
        }
        sb.append("}");
        return sb.toString();
    }

    // Signature of everything dual/route sync must carry; a
    // change forces a sync, and a mismatch means the server
    // copy is stale (app keeps checking dual/route locally).
    static String syncSignature(Context ctx, double lat, double lon) {
        SharedPreferences pr = prefs(ctx);
        double[] dual = WeatherEngine.dualTarget(ctx, lat, lon);
        return (dual == null ? "-"
                : dual[0] + "," + dual[1] + ","
                    + WeatherEngine.dualTargetName(ctx, lat, lon))
            + "|" + (pr.contains("routeLat")
                && !WeatherEngine.routeExpired(pr,
                    System.currentTimeMillis())
                ? pr.getFloat("routeLat", 0) + ","
                    + pr.getFloat("routeLon", 0) + ","
                    + pr.getString("routeName", "") + ","
                    + pr.getLong("routeDepartAt", 0) + ","
                    + pr.getLong("routeSetAt", 0)
                : "-")
            + "|" + pr.getString("place", "")
            + "|" + WeatherEngine.locationOff(ctx);
    }

    static boolean syncStaleForDualRoute(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (pr.getLong("syncLastOkAt", 0) <= 0) return true;
        double[] coords = savedPlace(ctx);
        if (coords == null) return true;
        return !syncSignature(ctx, coords[0], coords[1])
            .equals(pr.getString("syncSig", ""));
    }

    static String ackBody(String controlId, String type, long ts) {
        String c = controlId == null ? "" : controlId
            .replace("\\", "\\\\").replace("\"", "\\\"");
        String t = type == null ? "" : type
            .replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"controlId\":\"" + c + "\",\"type\":\"" + t
            + "\",\"ts\":" + ts + "}";
    }

    // One ack POST. Failures are ignored by design (the sender
    // resends throttled until acked; a resend is deduped here
    // by controlId). Never throws, never logs the token.
    static void ackOnce(Context ctx, String url, String token, String body) {
        try {
            HttpURLConnection con = (HttpURLConnection)
                new URL(url).openConnection();
            try {
                con.setRequestMethod("POST");
                con.setConnectTimeout(4000);
                con.setReadTimeout(5000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("x-app-secret",
                    authHeader(ctx, token));
                byte[] bytes = body.getBytes("UTF-8");
                con.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = con.getOutputStream();
                out.write(bytes);
                out.close();
                int rc = con.getResponseCode();
                try {
                    java.io.InputStream in = rc >= 400
                        ? con.getErrorStream() : con.getInputStream();
                    if (in != null) { byte[] buf = new byte[1024];
                        while (in.read(buf) > 0) {} in.close(); }
                } catch (Exception ignored) {}
            } finally { con.disconnect(); }
        } catch (Exception ignored) {}
    }

    // Ack both servers in parallel under goAsync; finish only
    // when both attempts are done (success or failure).
    static void ackControlAsync(Context ctx, final PendingResult pending,
            String controlId, String type, long ts) {
        final String token = prefs(ctx).getString("fcmToken", "");
        if ((authHeader(ctx, token).length() == 0)
                || controlId == null || controlId.length() == 0) {
            try { pending.finish(); } catch (Exception ignored) {}
            return;
        }
        final String body = ackBody(controlId, type, ts);
        final java.util.concurrent.atomic.AtomicInteger left =
            new java.util.concurrent.atomic.AtomicInteger(2);
        for (final String url : new String[]{ACK_URL, WATCHDOG_ACK_URL}) {
            new Thread(new Runnable() { public void run() {
                try { ackOnce(ctx, url, token, body); }
                finally {
                    if (left.decrementAndGet() == 0) {
                        try { pending.finish(); }
                        catch (Exception ignored) {}
                    }
                }
            }}).start();
        }
    }

    // Non-forced sync (app open) is throttled: same place and a
    // success within 10 minutes needs no new POST. A moved place
    // or a forced sync (place change / token / loc request) goes.
    static boolean syncDue(long nowMs, long lastOkMs, double lat,
            double lon, double lastLat, double lastLon, boolean force) {
        if (force) return true;
        if (lastOkMs <= 0) return true;
        if (Math.abs(lat - lastLat) > 0.001
                || Math.abs(lon - lastLon) > 0.001) return true;
        return nowMs - lastOkMs >= SYNC_THROTTLE_MS;
    }

    // ---- Location + /sync ----

    // Fresh last known location, only with permission and a
    // provider actually on. Stale (>30 min) or very rough
    // (>1 km) fixes are rejected: the saved place is safer.
    static double[] liveLastKnown(Context ctx) {
        try {
            if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) return null;
            LocationManager lm = (LocationManager)
                ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location best = null;
            String[] providers = {LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER};
            for (String prov : providers) {
                try {
                    if (!lm.isProviderEnabled(prov)) continue;
                    Location l = lm.getLastKnownLocation(prov);
                    if (l == null) continue;
                    long age = System.currentTimeMillis() - l.getTime();
                    if (age < 0 || age > 30*60*1000L) continue;
                    if (!l.hasAccuracy() || l.getAccuracy() > 1000) continue;
                    if (!WeatherEngine.validLatLon(
                            l.getLatitude(), l.getLongitude())) continue;
                    if (best == null || l.getTime() > best.getTime()) best = l;
                } catch (Exception e) {}
            }
            if (best == null) return null;
            return new double[]{best.getLatitude(), best.getLongitude()};
        } catch (Exception e) { return null; }
    }

    static double[] savedPlace(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (!pr.contains("lat") || !pr.contains("lon")) return null;
        double lat = pr.getFloat("lat", 0), lon = pr.getFloat("lon", 0);
        return WeatherEngine.validLatLon(lat, lon)
            ? new double[]{lat, lon} : null;
    }

    // One POST /sync. Returns true when the server has the current
    // place+token (including throttled no-op). Never throws, never
    // logs the token; failure is remembered for the next trigger.
    static boolean syncOnce(Context ctx, boolean force, boolean preferLive) {
        try {
            SharedPreferences pr = prefs(ctx);
            String token = pr.getString("fcmToken", "");
            if (token == null || token.length() == 0) {
                pr.edit().putLong("syncLastErrAt",
                        System.currentTimeMillis())
                    .putString("syncLastErr",
                        "push token not ready yet").apply();
                return false;
            }
            // v4.19: no APP_SECRET entered = no sync POST at
            // all (it would only 403), and the diagnostic says
            // the true reason instead of a stale HTTP error.
            String auth = authHeader(ctx, token);
            if (auth.length() == 0) {
                pr.edit().putLong("syncLastErrAt",
                        System.currentTimeMillis())
                    .putString("syncLastErr",
                        "APP_SECRET not set (Safe > Server)")
                    .apply();
                return false;
            }
            double[] coords = preferLive ? liveLastKnown(ctx) : null;
            if (coords == null) coords = savedPlace(ctx);
            if (coords == null) coords = liveLastKnown(ctx);
            if (coords == null) {
                pr.edit().putLong("syncLastErrAt",
                        System.currentTimeMillis())
                    .putString("syncLastErr",
                        "no saved place yet").apply();
                return false;
            }
            // A rotated token must reach the server at once.
            if (pr.getInt("syncTokenHash", 0) != token.hashCode()) force = true;
            // v3.87: journal waiting, RECOVERING, or a changed
            // dual/route/name/locationOff signature always syncs.
            final String sig = syncSignature(ctx, coords[0], coords[1]);
            if (Outage.journalCount(ctx) > 0
                    || Outage.state(ctx) == Outage.RECOVERING
                    || !sig.equals(pr.getString("syncSig", "")))
                force = true;
            if (!syncDue(System.currentTimeMillis(),
                    pr.getLong("syncLastOkAt", 0), coords[0], coords[1],
                    pr.getFloat("syncLat", 0), pr.getFloat("syncLon", 0),
                    force)) return true;
            HttpURLConnection con = (HttpURLConnection)
                new URL(SYNC_URL).openConnection();
            try {
                con.setRequestMethod("POST");
                con.setConnectTimeout(6000);
                con.setReadTimeout(8000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("x-app-secret", auth);
                byte[] body = syncBodyFull(ctx, coords[0], coords[1],
                    token).getBytes("UTF-8");
                con.setFixedLengthStreamingMode(body.length);
                OutputStream out = con.getOutputStream();
                out.write(body);
                out.close();
                int rc = con.getResponseCode();
                String resp = "";
                try {
                    java.io.InputStream in = rc >= 400
                        ? con.getErrorStream() : con.getInputStream();
                    if (in != null) {
                        java.io.BufferedReader br =
                            new java.io.BufferedReader(
                                new java.io.InputStreamReader(in, "UTF-8"));
                        StringBuilder rsb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null
                                && rsb.length() < 4000)
                            rsb.append(line);
                        br.close();
                        resp = rsb.toString();
                    }
                } catch (Exception ignored) {}
                if (rc >= 200 && rc < 300) {
                    pr.edit().putLong("syncLastOkAt",
                            System.currentTimeMillis())
                        .putFloat("syncLat", (float) coords[0])
                        .putFloat("syncLon", (float) coords[1])
                        .putInt("syncTokenHash", token.hashCode())
                        .putString("syncSig", sig)
                        .remove("syncLastErr").apply();
                    // Journal ack: expect
                    // {"ok":true,"journalAckEpoch":<epoch>};
                    // ackEpoch/journalAck:true also accepted.
                    long ackEpoch = ServerWatch.jsonLong(resp,
                        "journalAckEpoch");
                    if (ackEpoch < 0)
                        ackEpoch = ServerWatch.jsonLong(resp, "ackEpoch");
                    if (ackEpoch < 0 && resp.contains(
                            "\"journalAck\":true"))
                        ackEpoch = Outage.epoch(ctx);
                    Outage.onSyncResult(ctx, true, ackEpoch);
                    // v4.93 sync token stale: server says this
                    // token is FCM-dead (UNREGISTERED) and will
                    // not resurrect it. Re-register for a fresh
                    // token, at most once per token per 6h so a
                    // still-dead token cannot loop register/sync.
                    if (resp.contains("\"tokenDead\":true")) {
                        // Churn guard per token hash (a set,
                        // not one slot alternating tokens can
                        // defeat): re-register at most once
                        // per dead token per 6h.
                        long nowMs = System.currentTimeMillis();
                        String deadKey = String.valueOf(
                            token.hashCode());
                        long lastTry = idSetAt(pr.getString(
                            "tokenDeadHashes", ""), deadKey);
                        if (nowMs - lastTry > 6*3600*1000L) {
                            pr.edit()
                                .putString("tokenDeadHashes",
                                    idSetAdd(pr.getString(
                                        "tokenDeadHashes", ""),
                                        deadKey, nowMs,
                                        7*24*3600*1000L, 8))
                                .putInt("tokenDeadForHash",
                                    token.hashCode())
                                .putLong("tokenDeadRegisterAt",
                                    nowMs).apply();
                            register(ctx);
                        }
                    }
                    return true;
                }
                pr.edit().putLong("syncLastErrAt", System.currentTimeMillis())
                    .putString("syncLastErr", "HTTP " + rc).apply();
                return false;
            } finally { con.disconnect(); }
        } catch (Exception e) {
            try {
                prefs(ctx).edit()
                    .putLong("syncLastErrAt", System.currentTimeMillis())
                    .putString("syncLastErr",
                        e.getClass().getSimpleName()).apply();
            } catch (Exception ignored) {}
            return false;
        }
    }

    private static boolean syncRunning = false;
    private static boolean syncPendingForce = false;
    private static boolean syncPendingLive = false;
    private static final List<Runnable> syncDone = new ArrayList<>();

    // Async sync with coalescing: triggers during a running sync
    // set pending flags and run once more after it, so a place
    // change mid-sync is never lost. onDone (may be null) runs on
    // the sync thread after the queue drains.
    public static void syncAsync(final Context ctx, boolean force,
            boolean preferLive, Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        synchronized (PushReceiver.class) {
            if (onDone != null) syncDone.add(onDone);
            if (syncRunning) {
                syncPendingForce |= force;
                syncPendingLive |= preferLive;
                return;
            }
            syncRunning = true;
        }
        final boolean f0 = force, l0 = preferLive;
        Thread syncThread = new Thread(new Runnable() { public void run() {
          try {
            boolean f = f0, l = l0;
            while (true) {
                syncOnce(app, f, l);
                List<Runnable> done;
                synchronized (PushReceiver.class) {
                    if (syncPendingForce || syncPendingLive) {
                        f = syncPendingForce; l = syncPendingLive;
                        syncPendingForce = false; syncPendingLive = false;
                        continue;
                    }
                    syncRunning = false;
                    done = new ArrayList<>(syncDone);
                    syncDone.clear();
                }
                for (Runnable r : done) {
                    try { r.run(); } catch (Exception ignored) {}
                }
                break;
            }
          } catch (Throwable t) {
            // Never wedge single-flight / goAsync callbacks.
            List<Runnable> done;
            synchronized (PushReceiver.class) {
                syncRunning = false; syncPendingForce = false;
                syncPendingLive = false;
                done = new ArrayList<>(syncDone); syncDone.clear();
            }
            for (Runnable r : done) {
                try { r.run(); } catch (Exception ignored) {}
            }
          }
        }});
        try { syncThread.start(); }
        catch (Throwable t) {
            // Thread could not start: never wedge single-flight.
            List<Runnable> done;
            synchronized (PushReceiver.class) {
                syncRunning = false; syncPendingForce = false;
                syncPendingLive = false;
                done = new ArrayList<>(syncDone); syncDone.clear();
            }
            for (Runnable r : done) {
                try { r.run(); } catch (Exception ignored) {}
            }
        }
    }

    public static void syncAsync(Context ctx, boolean force,
            boolean preferLive) {
        syncAsync(ctx, force, preferLive, null);
    }

    @Override public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        PendingAlerts.ensureRegistered(ctx);
            try{ EmergencyCoordinator.maybeRebind(ctx); }catch(Exception e){}
        String action = intent.getAction();
        if ("com.google.android.c2dm.intent.REGISTRATION".equals(action)) {
            String token = intent.getStringExtra("registration_id");
            String error = intent.getStringExtra("error");
            SharedPreferences.Editor ed = prefs(ctx).edit();
            if (token != null && token.length() > 0) {
                ed.putString("fcmToken", token).remove("fcmError")
                  .putLong("fcmTokenAt", System.currentTimeMillis());
            } else {
                ed.putString("fcmError", error != null ? error : "no token");
                int tries = prefs(ctx).getInt("fcmTries", 0) + 1;
                ed.putInt("fcmTries", tries);
                ed.apply();
                if ("SERVICE_NOT_AVAILABLE".equals(error) && tries < 4) {
                    final Context app = ctx.getApplicationContext();
                    final long wait = tries == 1 ? 5000 : tries == 2 ? 15000 : 45000;
                    final PendingResult pending = goAsync();
                    new Thread(new Runnable() { public void run() {
                        try { Thread.sleep(wait); } catch (Exception ignored) {}
                        try { register(app); } finally { pending.finish(); }
                    }}).start();
                }
                return;
            }
            ed.remove("fcmTries");
            ed.apply();
            // Token ready: tell the server place + token at once.
            final PendingResult pending = goAsync();
            syncAsync(ctx, true, false, new Runnable() {
                public void run() { pending.finish(); }
            });
            return;
        }
        if ("com.google.android.c2dm.intent.RECEIVE".equals(action)) {
            String type = firstOf(intent, "type", "alertType",
                "alert_type", "kind");
            String normType = normalizeServerType(type);
            long now = System.currentTimeMillis();
            // Shadow only: lightning timestamp, no behaviour change.
            try{ if("lightning".equals(normType)){
                SharedPreferences sp=prefs(ctx);
                float la=sp.getFloat("lat",0), lo=sp.getFloat("lon",0);
                sp.edit().putLong("shadow_lightning_push_at",now)
                    .putString("shadow_lightning_push_cluster",
                        (la!=0&&lo!=0)?ShadowProof.regionCluster(la,lo):"")
                    .apply();
            }}catch(Throwable ignored){}
            // Silent location request: answer with /sync, show
            // nothing. A fresh fix >2 km away also moves the saved
            // place (manual searched place still sticks).
            if (normType.equals("loc") || normType.equals("location")) {
                prefs(ctx).edit().putLong("fcmLastLocAt", now).apply();
                final Context app = ctx.getApplicationContext();
                final PendingResult pending = goAsync();
                new Thread(new Runnable() { public void run() {
                    try { WeatherEngine.maybeAutoUpdateLocation(app); }
                    catch (Exception ignored) {}
                    syncAsync(app, true, true, new Runnable() {
                        public void run() { pending.finish(); }
                    });
                }}).start();
                return;
            }
            // v3.64 delayed silent wake: data-only push, pending
            // hold kore queue-te ane, screen khullei tatkhonik.
            if (normType.equals("pending_wake")) {
                prefs(ctx).edit().putLong("fcmLastPushAt", now)
                    .apply();
                PendingAlerts.prefetchAsync(ctx);
                return;
            }
            // v3.89 push_test: record delay only. System
            // companion shows/sounds; never BACKUP/Always-on,
            // never weather dedupe, no second app notification.
            if (normType.equals("push_test")) {
                long dueAt = 0, sentAt = 0;
                try { dueAt = Long.parseLong(firstOf(intent, "dueAt")); }
                catch (Exception ignored) {}
                try { sentAt = Long.parseLong(firstOf(intent, "sentAt", "ts")); }
                catch (Exception ignored) {}
                PushTest.recordReceived(ctx,
                    firstOf(intent, "testId", "alertId"),
                    dueAt, sentAt, now);
                prefs(ctx).edit().putLong("fcmLastPushAt", now).apply();
                return;
            }
            // v4.48 calendar reminder/holiday backup push: same
            // sound/popup as weather alerts, deduped by eventKey
            // against the phone alarm so one sound only. Never
            // weather dedupe, never Always-on.
            if (normType.equals("calendar_reminder")
                    || normType.equals("calendar_holiday")) {
                String eventKey = BdCalendar.canonicalShownKey(
                    firstOf(intent, "eventKey"));
                String cTitle = first(intent,
                    "gcm.notification.title", "title");
                String cBody = first(intent,
                    "gcm.notification.body", "body");
                prefs(ctx).edit().putLong("fcmLastPushAt", now).apply();
                // Atomic wasShown claim before buzz (phone
                // alarm vs this backup: exactly one sounds),
                // stable nid from the eventKey, private
                // lock-screen via the calendar: canonical id.
                if (eventKey != null && eventKey.length() > 0
                        && !CalendarReminderReceiver.claimShown(
                            ctx, eventKey))
                    return;
                CalendarReminderReceiver.ensurePrivateChannels(ctx);
                // v5.01-A shown only on confirmed delivery;
                // failure releases the claim so the phone
                // catch-up / a resend can still deliver.
                long cCreated=now,cExpires=0;
                try{cCreated=normalizeTsMs(Long.parseLong(
                    firstOf(intent,"createdAt","ts","sentAt")),now);}
                catch(Exception ignored){}
                try{cExpires=Long.parseLong(
                    firstOf(intent,"expiresAt"));}
                catch(Exception ignored){}
                String cHazard=firstOf(intent,"hazard");
                if(cHazard==null||cHazard.length()==0)
                    cHazard=normType.equals("calendar_holiday")
                        ?"holiday":"reminder";
                WeatherEngine.notifyAlertSevMeta(ctx,
                    cTitle == null || cTitle.length() == 0
                        ? "Calendar" : cTitle,
                    cBody == null ? "" : cBody,
                    CalendarReminderReceiver.stableNid(eventKey), 2,
                    eventKey == null || eventKey.length() == 0
                        ? null : "calendar:" + eventKey,
                    eventKey == null || eventKey.length() == 0
                        ? null : CalendarReminderReceiver
                            .confirmRunnable(ctx, eventKey),
                    eventKey == null || eventKey.length() == 0
                        ? null : CalendarReminderReceiver
                            .releaseRunnable(ctx, eventKey), now,
                    new WeatherEngine.AlertMeta(cHazard,cCreated,cExpires)
                        .identity(normType,"",type));
                return;
            }
            // v3.56 push wake: any push jagale pending flush too
            // (dedupe by alertId, shown alert never repeats).
            PendingAlerts.flushAsync(ctx, "push wake");
            // Watchdog control push: type=server_down/server_ok
            // with ts, controlId, title, body in data. Cloudflare
            // watchdog sends data-only and the app renders it.
            // Apps Script (v3.88) also sends a system-displayed
            // companion notification (screen-off sound test) and
            // marks this data copy companion=1: state machine and
            // ack still run here, but the app must NOT render a
            // second notification for the same controlId.
            // Stale control push (FCM delay/reorder): a server_ok
            // sent before the latest server_down must not stop
            // Always-on, and vice versa. ts = server send time;
            // compare server ts with server ts only (mixing in
            // device now could mark a newer control stale).
            if (normType.equals("server_down")
                    || normType.equals("server_ok")) {
                long pushTs = 0;
                try { pushTs = normalizeControlTs(Long.parseLong(
                    firstOf(intent, "ts", "sentAt")), now); }
                catch (Exception ignored) {}
                String controlId = canonicalControlId(firstOf(intent,
                    "controlId", "control_id"));
                long lastControlAt = prefs(ctx)
                    .getLong("serverControlAt", 0);
                boolean staleControl = pushTs > 0 && lastControlAt > 0
                    && pushTs < lastControlAt;
                // v4.93: resend of a seen controlId, or the
                // other watchdog's different controlId for the
                // same type inside the buzz window: ack again
                // below, refresh the windows, never buzz twice.
                boolean sameControl = controlSuppress(prefs(ctx),
                    normType, controlId, now);
                if (sameControl && !staleControl)
                    refreshControlSeen(ctx, controlId,
                        normType, now);
                if (!staleControl && normType.equals("server_down")) {
                    if (pushTs > 0) prefs(ctx).edit()
                        .putLong("serverControlAt", pushTs).apply();
                    // v3.87: watchdog push = BACKUP at once, no
                    // 20-min expiry; panel Always-on never auto.
                    ServerWatch.confirmServerDown(ctx, "push");
                } else if (!staleControl
                        && normType.equals("server_ok")) {
                    if (pushTs > 0) prefs(ctx).edit()
                        .putLong("serverControlAt", pushTs).apply();
                    // Do not recover on the push alone: probe
                    // health twice through the state machine, so
                    // a false/stale ok cannot end local alerts
                    // while the server is still down. Proven
                    // healthy -> RECOVERING -> journal ack ->
                    // NORMAL (dwell/flap rules in Outage).
                    final Context app = ctx.getApplicationContext();
                    new Thread(new Runnable() { public void run() {
                        ServerWatch.maybeProbe(app, "server-ok-push",
                            true);
                        try { Thread.sleep(30000); }
                        catch (Exception ignored) {}
                        ServerWatch.maybeProbe(app, "server-ok-push",
                            true);
                    }}).start();
                }
                prefs(ctx).edit().putLong("fcmLastPushAt", now).apply();
                boolean companion = "1".equals(
                    firstOf(intent, "companion"));
                if (companion && !sameControl && !staleControl
                        && controlId != null
                        && controlId.length() > 0) {
                    // v4.13 M9: data receipt does NOT prove the
                    // system companion displayed/sounded. Do not
                    // mark seen here (a suppressed companion would
                    // lose the control silently for 2h, and device
                    // now broke the server-ts-only rule). Record
                    // pending; the listener marks seen only when
                    // the own notification (tag=controlId) posts.
                    addPendingCompanion(ctx, controlId,
                        normType, pushTs, now,
                        first(intent,
                            "gcm.notification.title", "title"),
                        first(intent,
                            "gcm.notification.body", "body"), 0);
                    scheduleCompanionFallback(ctx, controlId,
                        normType,
                        first(intent,
                            "gcm.notification.title", "title"),
                        first(intent,
                            "gcm.notification.body", "body"));
                }
                if (!companion && !sameControl && !staleControl) {
                    String title = first(intent,
                        "gcm.notification.title", "title");
                    String body = first(intent,
                        "gcm.notification.body", "body");
                    if (title == null || title.length() == 0)
                        title = "Instaweather";
                    if (body == null) body = "";
                    int nid = 300000 + (controlId != null
                        && controlId.length() > 0
                        ? (controlId.hashCode() & Integer.MAX_VALUE) % 90000
                        : (int) (now % 90000));
                    // Mark control seen ONLY after confirmed
                    // delivery (main-thread notify is async and
                    // returns false until then); a failed notify
                    // leaves it unmarked so a resend can buzz.
                    final Context capp = ctx.getApplicationContext();
                    final String fControlId = controlId;
                    final String fType = normType;
                    final long fNow = pushTs > 0 ? pushTs : now;
                    // v5.01-A canonical control id bypasses
                    // text-hash suppression between distinct
                    // watchdogs; same controlId still dedupes
                    // via controlSuppress above.
                    WeatherEngine.notifyAlertSevMeta(ctx, title, body,
                        nid, 1,
                        fControlId != null
                            && fControlId.length() > 0
                            ? "control:" + fControlId : null,
                        new Runnable() {
                            public void run() {
                                recordControlBuzz(capp,
                                    fControlId, fType, fNow);
                            }},null,fNow,
                        new WeatherEngine.AlertMeta(
                            fType.equals("server_down")
                                ?"source_problem":"source_back",
                            fNow,0)
                            .event(fControlId != null
                                && fControlId.length() > 0
                                ? "control:" + fControlId
                                : "control:" + fType,
                                "", fType).identity(fType,"",type));
                    // Note: control ack below is receipt-only;
                    // shown-state is the control dedupe set.
                }
                // Ack receipt (also for a stale/resent control:
                // receipt is true, and controlId keeps it from
                // cancelling a newer control's resend). Ack
                // failures ignored; goAsync finishes after both.
                final PendingResult pending = goAsync();
                ackControlAsync(ctx, pending, controlId, normType,
                    pushTs);
                return;
            }
            // Emergency (sev 3: thunder/heavy rain/lightning/route):
            // Always-on auto-on for a bounded window, auto-off after.
            String sevS = firstOf(intent, "sev", "severity");
            int sev = parseSevPure(sevS);
            String title = first(intent, "gcm.notification.title", "title");
            String body = first(intent, "gcm.notification.body", "body");
            String alertId = firstOf(intent, "alertId", "alert_id", "id");
            // v3.87 bundle identity: every key covered + eventId.
            String bundleKeys = firstOf(intent, "keys", "alertKeys");
            String eventId = firstOf(intent, "eventId", "event_id");
            // Step 2: UPDATE / CANCEL for a stable eventId.
            String step2Action = firstOf(intent, "action",
                "alertAction");
            if (step2Action == null) step2Action = "";
            step2Action = step2Action.trim()
                .toLowerCase(java.util.Locale.US);
            if ("cancel".equals(step2Action)
                    || "all_clear".equals(step2Action)
                    || "all-clear".equals(step2Action)) {
                long cancelExpires = 0;
                try { cancelExpires = Long.parseLong(
                    firstOf(intent, "expiresAt")); }
                catch (Exception ignored) {}
                String prevTag = firstOf(intent, "prevAlertId");
                WeatherEngine.cancelEventTray(ctx, eventId,
                    prevTag != null ? prevTag : alertId,
                    cancelExpires, bundleKeys,
                    firstOf(intent, "placeId"),
                    firstOf(intent, "scopeKind"));
                PendingAlerts.removePendingByEvent(ctx, eventId);
                prefs(ctx).edit().putLong("fcmLastPushAt", now)
                    .apply();
                try { PendingAlerts.ackStageAsync(ctx, alertId,
                    "shown"); } catch (Exception ignored) {}
                return;
            }
            boolean step2Update = "update".equals(step2Action);
            if (eventId != null
                    && WeatherEngine.eventCancelled(ctx, eventId)) {
                // Late copy of a cancelled episode: never
                // resurrect the tray alert.
                prefs(ctx).edit().putLong("fcmLastPushAt", now)
                    .apply();
                try { PendingAlerts.ackStageAsync(ctx, alertId,
                    "shown"); } catch (Exception ignored) {}
                return;
            }
            // Alert type: explicit type wins; generic type=alert
            // falls back to tag, then to the alertId prefix.
            String serverType = normType;
            if (serverType.length() == 0 || serverType.equals("alert")
                    || serverType.equals("weather")) {
                String tag = normalizeServerType(
                    intent.getStringExtra("tag"));
                serverType = tag.length() > 0 && !tag.equals("alert")
                    ? tag : typeFromAlertId(alertId);
            }
            if ((title == null || title.length() == 0)
                    && (body == null || body.length() == 0)) {
                // Data-only push with nothing to show: record the
                // alert for dedupe, but never post a blank alert.
                // Control pushes (server_down/ok/test/sim) must not
                // evict the weather-alert dedupe slot.
                if (bundleLocalKeys(bundleKeys, serverType).length > 0)
                    recordServerAlert(ctx, alertId, serverType,
                        bundleKeys, eventId, now, false);
                prefs(ctx).edit().putLong("fcmLastPushAt", now).apply();
                return;
            }
            if (title == null || title.length() == 0) title = "Instaweather";
            if (body == null) body = "";
            SharedPreferences pr = prefs(ctx);
            // Same alertId delivered again within the window:
            // already shown once, do not buzz twice. Recent-id set
            // (A-B-A redelivery must not buzz A twice).
            if (alertId != null && alertId.length() > 0
                    && recentAlertSeen(pr, alertId, now)) {
                pr.edit().putLong("fcmLastPushAt", now).apply();
                return;
            }
            // v4.16 tray track already buzzed this alertId:
            // record + ack, never buzz the data copy again.
            if (!step2Update && sev >= 2 && alertId != null
                    && alertId.length() > 0
                    && trayAlertSeen(pr, alertId, now)) {
                // Tray-first slot record: later UPDATE /
                // CANCEL must find this original tray slot.
                {
                    long tExp=0;
                    try{ tExp=Long.parseLong(
                        firstOf(intent,"expiresAt")); }
                    catch(Exception ignored){}
                    String tHz=firstOf(intent,"hazard");
                    if(tHz==null||tHz.length()==0)
                        tHz=WeatherEngine.hazardFromKeys(
                            bundleKeys,sev,body);
                    WeatherEngine.adoptTraySlot(ctx,eventId,
                        alertId,sev,tHz,bundleKeys,tExp,
                        firstOf(intent,"placeId"),
                        firstOf(intent,"scopeKind"));
                }
                recordServerAlert(ctx, alertId, serverType,
                    bundleKeys, eventId, now, true,
                    originalBuzzStamp(pr, alertId,
                        bundleLocalKeys(bundleKeys, serverType),
                        eventId, now));
                pr.edit().putLong("fcmLastPushAt", now).apply();
                try { PendingAlerts.ackStageAsync(ctx, alertId,
                    "shown"); } catch (Exception ignored) {}
                return;
            }
            // v3.87 one sound per event: the local check already
            // buzzed this exact event (same eventId, or every
            // bundle key locally at >= sev within 2 h), so this
            // push copy is recorded + acked, never buzzed again.
            // A severity escalation still buzzes below.
            String[] localKeys = bundleLocalKeys(bundleKeys, serverType);
            if (!step2Update
                    && localAlreadyBuzzed(pr, localKeys, eventId, sev, now)) {
                // Tray copy landed too: it owns the slot,
                // local duplicate tray leaves.
                if(sev>=2&&alertId!=null
                        &&alertId.length()>0
                        &&trayAlertSeen(pr,alertId,now)){
                    long tExp=0;
                    try{ tExp=Long.parseLong(
                        firstOf(intent,"expiresAt")); }
                    catch(Exception ignored){}
                    String tHz=firstOf(intent,"hazard");
                    if(tHz==null||tHz.length()==0)
                        tHz=WeatherEngine.hazardFromKeys(
                            bundleKeys,sev,body);
                    WeatherEngine.adoptTraySlot(ctx,eventId,
                        alertId,sev,tHz,bundleKeys,tExp,
                        firstOf(intent,"placeId"),
                        firstOf(intent,"scopeKind"));
                }
                recordServerAlert(ctx, alertId, serverType,
                    bundleKeys, eventId, now, true,
                    originalBuzzStamp(pr, alertId, localKeys,
                        eventId, now));
                pr.edit().putLong("fcmLastPushAt", now).apply();
                try { PendingAlerts.ackStageAsync(ctx, alertId,
                    "shown"); } catch (Exception ignored) {}
                return;
            }
            pr.edit().putLong("fcmLastPushAt", now).apply();
            // v3.63 FCM pre-delivery: alert agei local queue-te
            // commit, tarpor queue thekei show (commit-before-
            // show, duplicate lock). Delivered hole ack queue
            // path-ei hoy; blocked hole queue-te theke screen
            // khullei tatkhonik bajbe. Same smooth, same
            // quality, one time.
            long pushCreatedAt = now;
            try {
                long ts = Long.parseLong(firstOf(intent, "ts", "sentAt"));
                pushCreatedAt = normalizeTsMs(ts,now);
            } catch (Exception ignored) {}
            // v3.85 delivery mapa: server ts -> phone arrival.
            try { prefs(ctx).edit()
                .putLong("fcmLastLatencyMs",
                    Math.max(0, now - pushCreatedAt))
                .putString("fcmLastAlertKey",
                    serverType == null ? "alert" : serverType)
                .apply(); } catch (Exception ignored) {}
            long pushExpiresAt=0;
            try{pushExpiresAt=Long.parseLong(
                firstOf(intent,"expiresAt"));}
            catch(Exception ignored){}
            String rawPushHazard=firstOf(intent,"hazard");
            String pushHazard=rawPushHazard;
            if(pushHazard==null||pushHazard.length()==0)
                pushHazard=WeatherEngine.hazardFromKeys(
                    bundleKeys,sev,body);
            if(pushHazard==null||pushHazard.length()==0)
                pushHazard=WeatherEngine.hazardForKey(
                    serverType,sev,body);
            boolean pushNonNormal="1".equals(
                    firstOf(intent,"nonNormal"))
                ||WeatherEngine.nonNormalKeys(bundleKeys)
                ||WeatherEngine.nonNormalKeys(serverType)
                ||"BMD warning".equals(WeatherEngine.plainTitle(title));
            String metaAction = "";
            if (step2Update) {
                org.json.JSONObject active =
                    WeatherEngine.activeEvent(ctx, eventId);
                int activeSev = active == null ? 0
                    : active.optInt("sev", 0);
                // No active slot (first alert missed): buzz
                // by severity; known slot de-escalation
                // stays silent.
                String prevId=firstOf(intent,
                    "prevAlertId");
                boolean alreadyBuzzed = active == null
                    && sev >= 2
                    && (trayAlertSeen(pr, alertId, now)
                        || (prevId!=null&&prevId.length()>0
                            && trayAlertSeen(pr, prevId, now))
                        || localBuzzState(pr, localKeys,
                            eventId, sev, now) >= 1);
                metaAction = WeatherEngine.step2UpdateAction(
                    active != null, activeSev, sev,
                    alreadyBuzzed);
            }
            WeatherEngine.AlertMeta pushMeta=
                WeatherEngine.resolveMeta(
                    new WeatherEngine.AlertMeta(pushHazard,
                        pushCreatedAt,pushExpiresAt,pushNonNormal)
                        .explicit(rawPushHazard,pushExpiresAt)
                        .event(eventId, metaAction, bundleKeys)
                        .place(firstOf(intent, "placeId"))
                        .prev(firstOf(intent, "prevAlertId"))
                        .scope(firstOf(intent, "scopeKind"))
                        .identity(serverType,
                            localKeys==null?""
                                :String.join(",",localKeys),
                            type),
                    title,body,sev,pushCreatedAt,alertId);
            try { PendingAlerts.ackStageAsync(ctx, alertId, "received"); } catch (Exception ignored) {}
            PendingAlerts.enqueueServerResultMeta(ctx, alertId, serverType,
                bundleKeys, eventId, title, body, sev,
                pushCreatedAt, false,pushMeta);
            android.os.PowerManager pm=(android.os.PowerManager)ctx.getSystemService(Context.POWER_SERVICE);
            int shownNow = PendingAlerts.flushLocal(ctx, now, PendingAlerts.interactive(ctx));
            boolean delivered = (alertId != null && alertId.length() > 0)
                ? recentAlertSeen(pr, alertId, now)
                : shownNow > 0;
            // Suppression record even when blocked (server did
            // send it); delivered flag truthful.
            if (!delivered)
                recordServerAlert(ctx, alertId, serverType,
                    bundleKeys, eventId, now, false);
            else if (alertId == null || alertId.length() == 0)
                recordServerAlert(ctx, alertId, serverType,
                    bundleKeys, eventId, now, true);
        }
    }

    // Store the server alert so WeatherEngine suppresses the
    // same-type local alert for 2 hours (backup only if the
    // server stays silent). Stored even when the notification
    // could not be shown: the server did send it, and the local
    // path uses the same channel/permission.
    // Step 3 fail-safe: invalid sev (0/-1/missing/garbage)
    // must buzz, never clamp into quiet-eligible sev1.
    // Valid sev1/2/3 unchanged; above 3 clamps to 3.
    static int clampSev(int sev){return sev<1?2:Math.min(sev,3);}
    static int parseSevPure(String sevS){
        if(sevS==null) return 2;
        try{return clampSev(Integer.parseInt(sevS.trim()));}
        catch(Exception e){return 2;}
    }
    static long normalizeTsMs(long ts,long now){
        if(ts<=0) return now;
        if(ts<100000000000L) ts*=1000L;
        return Math.min(ts,now+5*60*1000L);
    }
    static String encId(String id){
        try{return java.net.URLEncoder.encode(id,"UTF-8");}
        catch(Exception e){return id;}
    }
    static boolean screenOffSoundPush(Context ctx){ try{return prefs(ctx).getBoolean("sysScreenOffSound",true);}catch(Exception e){return true;} }
    static boolean recentAlertSeen(SharedPreferences pr, String alertId, long now) {
        String all = pr.getString("serverAlertIds", "");
        for (String e : all.split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0) continue;
            if (e.substring(0, at).equals(encId(alertId))) {
                try {
                    long ts = Long.parseLong(e.substring(at + 1));
                    if (idSeenWithin(ts, now, ALERT_ID_DEDUPE_MS))
                        return true;
                } catch (Exception ignored) {}
            }
        }
        // Legacy single slot from older versions.
        return alertId != null
            && alertId.equals(pr.getString("serverAlertId", ""))
            && pr.getBoolean("serverAlertDelivered", false)
            && serverSuppresses(pr.getLong("serverAlertAt", 0), now);
    }

    // v4.16 dual-track (sev2+sev3) tray dedupe, v4.19 window:
    // the server notification track carries tag=alertId and is
    // shown by the system even when the app process is frozen.
    // The listener records that tray landing here AND in
    // serverAlertIds; a later data track / pending-poll copy of
    // the same alertId is then acked without a second buzz for
    // the whole pending life (sev3 6h), even if the phone was
    // frozen for hours between the tray buzz and the poll.
    static boolean idSeenWithin(long ts, long now, long windowMs) {
        long age = now - ts;
        return ts > 0 && age >= -5*60*1000L && age < windowMs;
    }
    static boolean idSetSeen(String all, String alertId,
            long now, long windowMs) {
        if (alertId == null || alertId.length() == 0) return false;
        for (String e : (all == null ? "" : all).split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0) continue;
            if (e.substring(0, at).equals(encId(alertId))) {
                try {
                    long ts = Long.parseLong(e.substring(at + 1));
                    if (idSeenWithin(ts, now, windowMs)) return true;
                } catch (Exception ignored) {}
            }
        }
        return false;
    }
    static String idSetAdd(String all, String alertId,
            long now, long windowMs, int cap) {
        StringBuilder sb = new StringBuilder();
        sb.append(encId(alertId)).append('@').append(now);
        int kept = 1;
        for (String e : (all == null ? "" : all).split(";")) {
            int at = e.lastIndexOf('@');
            if (at <= 0 || kept >= cap) continue;
            if (e.substring(0, at).equals(encId(alertId))) continue;
            try {
                long ts = Long.parseLong(e.substring(at + 1));
                if (idSeenWithin(ts, now, windowMs)) {
                    sb.append(';').append(e); kept++;
                }
            } catch (Exception ignored) {}
        }
        return sb.toString();
    }
    static boolean trayAlertSeen(SharedPreferences pr,
            String alertId, long now) {
        return idSetSeen(pr.getString("trayAlertIds", ""),
            alertId, now, TRAY_DEDUPE_MS);
    }
    static synchronized void recordTrayAlert(Context ctx, String alertId,
            long now) {
        if (alertId == null || alertId.length() == 0) return;
        SharedPreferences pr = prefs(ctx);
        if (trayAlertSeen(pr, alertId, now)
                && recentAlertSeen(pr, alertId, now)) return;
        // Both sets, one commit: trayAlertIds for the tray
        // checks, serverAlertIds so every exact-id dedupe path
        // (push, pending fetch, enqueue, flush) sees it for 6h.
        pr.edit()
            .putString("trayAlertIds", idSetAdd(
                pr.getString("trayAlertIds", ""), alertId, now,
                TRAY_DEDUPE_MS, 64))
            .putString("serverAlertIds", idSetAdd(
                pr.getString("serverAlertIds", ""), alertId, now,
                ALERT_ID_DEDUPE_MS, 64))
            .commit();
    }

    // v4.19 own-notification registry: the app's own alert
    // notification uses tag=alertId, exactly like the server
    // tray copy, so the listener could not tell them apart and
    // cancelled the app's own just-shown alert when the
    // delivered record landed first. WeatherEngine now records
    // (alertId, nid) here BEFORE notify; the listener treats a
    // posting with that exact nid as own (never cancel, never
    // tray-record) and any other nid with the same tag as the
    // tray copy. Pure string helpers, unit-tested.
    static boolean ownNotifSeen(String all, String tag,
            int nid, long now) {
        if (tag == null || tag.length() == 0) return false;
        for (String e : (all == null ? "" : all).split(";")) {
            String[] f = e.split("@");
            if (f.length != 3) continue;
            if (!f[0].equals(encId(tag))) continue;
            try {
                if (Integer.parseInt(f[1]) == nid
                        && idSeenWithin(Long.parseLong(f[2]),
                            now, ALERT_ID_DEDUPE_MS))
                    return true;
            } catch (Exception ignored) {}
        }
        return false;
    }
    static String ownNotifAdd(String all, String tag,
            int nid, long now) {
        StringBuilder sb = new StringBuilder();
        sb.append(encId(tag)).append('@').append(nid)
          .append('@').append(now);
        int kept = 1;
        for (String e : (all == null ? "" : all).split(";")) {
            String[] f = e.split("@");
            if (f.length != 3 || kept >= 64) continue;
            if (f[0].equals(encId(tag))
                    && f[1].equals(String.valueOf(nid))) continue;
            try {
                if (idSeenWithin(Long.parseLong(f[2]), now,
                        ALERT_ID_DEDUPE_MS)) {
                    sb.append(';').append(e); kept++;
                }
            } catch (Exception ignored) {}
        }
        return sb.toString();
    }
    static synchronized void recordOwnNotif(Context ctx, String tag, int nid) {
        if (tag == null || tag.length() == 0) return;
        try {
            SharedPreferences pr = prefs(ctx);
            pr.edit().putString("ownNotifIds", ownNotifAdd(
                pr.getString("ownNotifIds", ""), tag, nid,
                System.currentTimeMillis())).commit();
        } catch (Exception ignored) {}
    }
    static boolean isOwnNotif(SharedPreferences pr, String tag,
            int nid, long now) {
        return ownNotifSeen(pr.getString("ownNotifIds", ""),
            tag, nid, now);
    }

    static void recordServerAlert(Context ctx, String alertId,
            String serverType, long now, boolean delivered) {
        recordServerAlert(ctx, alertId, serverType, null, null,
            now, delivered);
    }

    // Records EVERY bundle key (not only the first) plus the
    // eventId, so a local check minutes later suppresses each
    // covered key and the same event never sounds twice.
    static synchronized void recordServerAlert(Context ctx, String alertId,
            String serverType, String bundleKeys, String eventId,
            long now, boolean delivered) {
        recordServerAlert(ctx, alertId, serverType, bundleKeys,
            eventId, now, delivered, now);
    }
    // stamp = original buzz time: a terminal ack/record for
    // an alert that buzzed earlier must not renew the
    // suppression/dedupe windows from the ack time.
    static synchronized void recordServerAlert(Context ctx, String alertId,
            String serverType, String bundleKeys, String eventId,
            long now, boolean delivered, long stamp) {
        if (stamp <= 0 || stamp > now) stamp = now;
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (alertId != null && alertId.length() > 0) {
            // v4.95 legacy delivered inheritance fix: the
            // legacy single slot (serverAlertId +
            // serverAlertDelivered + serverAlertAt) is only
            // ever written as a delivered record. Writing a
            // new UNdelivered id into it inherited the
            // previous alert's delivered=true + timestamp,
            // so recentAlertSeen suppressed the new alert
            // as already shown and it could never retry.
            if (delivered) ed.putString("serverAlertId", alertId);
            if (delivered) {
                StringBuilder sb = new StringBuilder();
                sb.append(encId(alertId)).append('@').append(stamp);
                int kept = 1;
                for (String e : prefs(ctx).getString("serverAlertIds", "").split(";")) {
                    int at = e.lastIndexOf('@');
                    if (at <= 0 || kept >= 64) continue;
                    if (e.substring(0, at).equals(encId(alertId))) continue;
                    try {
                        long ts = Long.parseLong(e.substring(at + 1));
                        if (idSeenWithin(ts, now,
                                ALERT_ID_DEDUPE_MS)) {
                            sb.append(';').append(e); kept++;
                        }
                    } catch (Exception ignored) {}
                }
                ed.putString("serverAlertIds", sb.toString());
            }
        }
        // v4.92 generic timestamp = delivered server alert only;
        // blank/undelivered must not suppress offline emergency
        if (delivered)
            ed.putString("serverAlertType", serverType == null ? "" : serverType)
              .putLong("serverAlertAt", stamp)
              .putBoolean("serverAlertDelivered", true);
        // Local-backup suppression only after confirmed
        // delivery: a blank/undelivered push must not silence
        // the local same-key alert for 2 hours.
        if (delivered)
            for (String key : bundleLocalKeys(bundleKeys, serverType))
                ed.putLong("serverAlert_" + key, stamp);
        // Event identity blocks re-queue only once delivered;
        // a blocked first copy must stay retryable via pending.
        if (delivered && eventId != null && eventId.length() > 0) {
            ed.putString("serverEventIds", eventSetAdd(
                prefs(ctx).getString("serverEventIds", ""),
                eventId, stamp, 64));
            ed.putString("serverEventId", eventId);
        }
        ed.commit();
    }

    static String first(Intent intent, String a, String b) {
        String v = intent.getStringExtra(a);
        if (v == null || v.length() == 0) v = intent.getStringExtra(b);
        return v;
    }

    static String firstOf(Intent intent, String... keys) {
        for (String k : keys) {
            String v = intent.getStringExtra(k);
            if (v != null && v.length() > 0) return v;
        }
        return null;
    }
}
