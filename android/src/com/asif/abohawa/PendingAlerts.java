package com.asif.abohawa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

// Pending alerts + screen-on catch-up (v3.54, Asif's plan):
// screen off thakle notification na ashle seta pending thakbe,
// app open holei pending + new check ekshathe asbe.
// Server keeps every alert in a pending store until the app
// acks it was shown. On app open (and on screen-on/unlock when
// the process is alive) the app fetches unacked alerts, shows
// them with sound, acks each, then the normal new check runs.
// Dedupe by alertId: a push already shown never repeats.
// Expiry: sev3 6h, sev2 3h, sev1 1h - stale pending never buzzes.
public class PendingAlerts {
    public static final String PENDING_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/pending-alerts";
    public static final String PENDING_TEST_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/pending-test";
    public static final String PENDING_DELAYED_URL =
        "https://instaweather-push.pallobhasan62.workers.dev/pending-test-delayed";
    static final long STALE_MS = 60 * 1000L;
    static final long DEBOUNCE_MS = 20 * 1000L;
    // v3.63 tatkhonik instant: alert agei phone-er local
    // queue-te joma thakbe (FCM pre-delivery + listener
    // prefetch), screen khullei local theke 0-100ms-e bajbe,
    // server fetch-er opekkha nai. Sev3 songe songe, baki
    // held entry screen-on-e; tobe 15 minute-er beshi atke
    // thakbe na (smooth quality: phone na khulleo buzz hobe).
    static final long MAX_HOLD_MS = 15 * 60 * 1000L;
    static final Object SHOW_LOCK = new Object();
    static boolean holdEligible(int sev, boolean hold,
            boolean screenOn, long queuedAt, long now) {
        if (!hold || screenOn || sev >= 3) return true;
        return queuedAt > 0 && now - queuedAt >= MAX_HOLD_MS;
    }
    // v3.71 Screen-off sound toggle (default ON): ON thakle
    // prefetch hold nai, screen off-ei songe songe sound.
    // OFF thakle ager hold achoron (screen khulle / 15min).
    static boolean prefetchHold(boolean screenOffSoundOn) {
        return !screenOffSoundOn;
    }
    static boolean holdEligible(int sev, boolean hold,
            boolean screenOn, long queuedAt, long now,
            boolean screenOffSoundOn) {
        if (screenOffSoundOn || sev >= 3 || screenOn) return true;
        return false; // v3.82 OFF absolute: sev1/2 screen-on porjonto
    }
    static boolean interactive(Context ctx){
        try{android.os.PowerManager pm=(android.os.PowerManager)
            ctx.getSystemService(Context.POWER_SERVICE);
            return pm!=null&&pm.isInteractive();
        }catch(Exception e){return false;}
    }
    static boolean screenOffSoundOn(Context ctx) {
        return prefs(ctx).getBoolean("sysScreenOffSound", true);
    }
    // Toggle ON korlei age theke hold hoye thaka queued
    // alert chhere debe, atke thakbe na.
    public static void releaseHeldAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            try {
                int shown = flushLocal(app,
                    System.currentTimeMillis(), false);
                recordFlush(app, "screen-off sound ON release: "
                    + shown + " shown");
            } catch (Throwable ignored) {}
        }}).start();
    }

    // ---- Pure helpers (unit-tested in tests/SelfCheck.java) ----
    static long expiryMs(int sev) {
        if (sev >= 3) return 6 * 3600 * 1000L;
        if (sev == 2) return 3 * 3600 * 1000L;
        return 3600 * 1000L;
    }
    static boolean pendingExpired(long createdAt, int sev, long now) {
        return createdAt <= 0 || now - createdAt > expiryMs(sev);
    }
    static String chooseKeys(String keys,String key,
            String localKeys){
        if(keys!=null&&keys.trim().length()>0) return keys;
        if(key!=null&&key.trim().length()>0) return key;
        return localKeys==null?"":localKeys;
    }
    static String entryKeys(JSONObject a){
        return a==null?"":chooseKeys(a.optString("keys",""),
            a.optString("key",""),a.optString("localKeys",""));
    }
    // Step 3 fail-safe sev for flush/meta callers:
    // missing/garbage sev buzzes at sev2; only an exact
    // stored sev1 can ever go quiet.
    static int flushSevPure(int rawSev){
        return PushReceiver.clampSev(rawSev);
    }
    // Exact sev parse (pure, server sevExactPure parity):
    // only exact 1/2/3 (number or "1"/"2"/"3") count.
    // 1.9 / "1.9" / "1abc" / missing / boolean are
    // invalid (0), never truncated into quiet sev1 by
    // optInt. Fetch/flush pass a.opt("sev"), not optInt.
    static int sevExactPure(Object v){
        if(v instanceof Number){
            double d=((Number)v).doubleValue();
            if(d==1.0) return 1;
            if(d==2.0) return 2;
            if(d==3.0) return 3;
            return 0;
        }
        if(v instanceof String){
            String t=((String)v).trim();
            if(t.equals("1")) return 1;
            if(t.equals("2")) return 2;
            if(t.equals("3")) return 3;
        }
        return 0;
    }
    static int flushSevPure(Object rawSev){
        return PushReceiver.clampSev(sevExactPure(rawSev));
    }
    // Guard union of one entry: keys+key+localKeys+type
    // +scopeKind (+ stored guardCsv from a merge).
    static String entryGuardCsv(JSONObject a){
        if(a==null) return "";
        return WeatherEngine.guardUnionPure(
            WeatherEngine.guardUnionPure(
                a.optString("keys",""),a.optString("key",""),
                a.optString("localKeys",""),
                a.optString("type",""),
                a.optString("scopeKind","")),
            a.optString("guardCsv",""),"","","");
    }
    static boolean pendingExpiredEntry(JSONObject a,long now){
        if(a==null) return true;
        long exp=a.optLong("expiresAt",0);
        if(exp>0) return exp<=now;
        String hz=a.optString("hazard","");
        if(hz.length()==0)
            hz=WeatherEngine.hazardFromKeys(entryKeys(a),
                a.optInt("sev",1),a.optString("body",""));
        if(hz.length()==0)
            hz=WeatherEngine.hazardFromText(
                a.optString("title",""),a.optString("body",""));
        long created=a.optLong("createdAt",0);
        if(hz.length()>0&&created>0)
            return created+WeatherEngine.hazardExpiryMs(hz,
                a.optInt("sev",1))<=now;
        return pendingExpired(created,a.optInt("sev",1),now);
    }
    static WeatherEngine.AlertMeta mergeMetaValues(
            String oldHazard,long oldExpiresAt,boolean oldNonNormal,
            String explicitHazard,long explicitExpiresAt,
            WeatherEngine.AlertMeta incoming){
        String hazard=explicitHazard!=null
                &&explicitHazard.trim().length()>0
            ?explicitHazard.trim()
            :(oldHazard!=null&&oldHazard.length()>0
                ?oldHazard:(incoming==null?"":incoming.hazard));
        long expiresAt=explicitExpiresAt>0?explicitExpiresAt
            :(oldExpiresAt>0?oldExpiresAt
                :(incoming==null?0:incoming.expiresAt));
        boolean nonNormal=oldNonNormal
            ||(incoming!=null&&incoming.nonNormal);
        return new WeatherEngine.AlertMeta(hazard,
            incoming==null?0:incoming.createdAt,expiresAt,nonNormal);
    }
    // UPDATE rows are episode replacements, never normal
    // collapse fodder: a newer normal must not ack/drop a
    // queued sev2 update and leave the tray stale.
    static boolean isNormalEntryPure(String action,
            boolean nonNormal,String title,int sev,
            String hazard,String keys){
        if(nonNormal) return false;
        if(action!=null&&action.startsWith("update"))
            return false;
        if(WeatherEngine.isCancelActionPure(action))
            return false;
        return WeatherEngine.isNormalWeather(
            title,sev,hazard,keys);
    }
    static boolean isNormalEntry(JSONObject a){
        if(a==null) return false;
        return isNormalEntryPure(a.optString("action",""),
            a.optBoolean("nonNormal",false),
            a.optString("title",""),a.optInt("sev",1),
            a.optString("hazard",""),entryKeys(a));
    }
    // Merge never narrows keys: union, order-stable.
    static String unionKeysCsv(String oldCsv,
            String newCsv){
        java.util.LinkedHashSet<String> out=
            new java.util.LinkedHashSet<String>();
        for(String csv:new String[]{oldCsv,newCsv})
            if(csv!=null) for(String k:csv.split("[,+]")){
                String key=k.trim();
                if(key.length()>0) out.add(key);
            }
        StringBuilder sb=new StringBuilder();
        for(String k:out){
            if(sb.length()>0) sb.append(",");
            sb.append(k);
        }
        return sb.toString();
    }
    // localKeys "key:sev,..." union, max sev per key.
    static String unionLocalKeys(String oldCsv,
            String newCsv){
        java.util.LinkedHashMap<String,Integer> out=
            new java.util.LinkedHashMap<String,Integer>();
        for(String csv:new String[]{oldCsv,newCsv})
            if(csv!=null) for(String part:csv.split(",")){
                int c=part.lastIndexOf(':');
                if(c<=0) continue;
                String key=part.substring(0,c).trim();
                int ks=1;
                try{ ks=Integer.parseInt(
                    part.substring(c+1).trim()); }
                catch(Exception ignored){}
                Integer cur=out.get(key);
                if(cur==null||ks>cur.intValue())
                    out.put(key,Integer.valueOf(ks));
            }
        StringBuilder sb=new StringBuilder();
        for(java.util.Map.Entry<String,Integer> e
                :out.entrySet()){
            if(sb.length()>0) sb.append(",");
            sb.append(e.getKey()).append(":")
              .append(e.getValue().intValue());
        }
        return sb.toString();
    }
    // Held local entry superseded by an UPDATE only when
    // it covers every bundle key at >= sev AND carries no
    // key outside the bundle (dropping it loses nothing).
    static boolean heldLocalSupersedePure(
            String entryLocalKeys,String[] bundleKeys,
            int sev){
        if(entryLocalKeys==null
                ||entryLocalKeys.length()==0
                ||bundleKeys==null||bundleKeys.length==0)
            return false;
        java.util.Set<String> bundle=
            new java.util.HashSet<String>();
        for(String k:bundleKeys) bundle.add(k);
        java.util.Set<String> covered=
            new java.util.HashSet<String>();
        for(String part:entryLocalKeys.split(",")){
            int c=part.lastIndexOf(':');
            if(c<=0) return false;
            String key=part.substring(0,c).trim();
            if(!bundle.contains(key)) return false;
            int ks=1;
            try{ ks=Integer.parseInt(
                part.substring(c+1).trim()); }
            catch(Exception ignored){}
            if(ks>=sev) covered.add(key);
        }
        return covered.containsAll(bundle);
    }
    // UPDATE delivery supersedes a queued copy only when
    // it is not a higher-severity escalation, not already
    // in flight/deferred, and not newer than the update:
    // dropping+acking those loses a sev3 never heard.
    static boolean supersedeDropPure(int entrySev,
            int deliveredSev,boolean inFlight,
            boolean deferred,long entryCreated,
            long deliveredCreated){
        if(entrySev>deliveredSev) return false;
        if(inFlight||deferred) return false;
        if(entryCreated>0&&deliveredCreated>0
                &&entryCreated>deliveredCreated)
            return false;
        return true;
    }
    // Cancel/overlap drop guard: a queued copy above the
    // covering sev (escalation), in-flight in a flush, or
    // with a deferred unheard sound is NEVER ack-dropped:
    // acking it loses an alert nobody heard (sev3 first).
    // Kept copies settle via flush (tombstone recheck /
    // delivery), never by silent ack here.
    static boolean cancelDropPure(int entrySev,int sevCap,
            boolean inFlight,boolean deferred){
        if(entrySev>sevCap) return false;
        if(inFlight||deferred) return false;
        return true;
    }
    // Entry instant for tombstone/time gates: the
    // LATER of created/queued. A merge upgrade can
    // carry an old createdAt with a new queuedAt past
    // a cancel; either stamp alone misjudges it.
    static long entryTimePure(long createdAt,long queuedAt){
        return Math.max(createdAt,queuedAt);
    }
    static long entryTime(JSONObject a){
        if(a==null) return 0;
        return entryTimePure(a.optLong("createdAt",0),
            a.optLong("queuedAt",0));
    }
    static WeatherEngine.AlertMeta metaFromEntry(JSONObject a){
        String hz=a.optString("hazard","");
        String keys=entryKeys(a);
        int sev=flushSevPure(a.opt("sev"));
        if(hz.length()==0)
            hz=WeatherEngine.hazardFromKeys(keys,
                sev,a.optString("body",""));
        boolean nn=a.optBoolean("nonNormal",false)
            ||WeatherEngine.nonNormalKeys(keys)
            ||"BMD warning".equals(WeatherEngine.plainTitle(a.optString("title","")));
        return WeatherEngine.resolveMeta(
            new WeatherEngine.AlertMeta(hz,
                entryTime(a),
                a.optLong("expiresAt",0),nn)
                .explicit(a.optString("hazard",""),
                    a.optLong("expiresAt",0))
                .event(a.optString("eventId",""),
                    a.optString("action",""),
                    keys)
                .place(a.optString("placeId",""))
                .prev(a.optString("prevAlertId",""))
                .scope(a.optString("scopeKind",""))
                .guard(entryGuardCsv(a)),
            a.optString("title",""),a.optString("body",""),
            sev,entryTime(a),
            a.optString("alertId",""));
    }
    // Screen-on catch-up only when data is stale and the last
    // catch-up was not just now (SCREEN_ON + USER_PRESENT pair
    // must count once).
    static boolean shouldCatchUp(long lastCheck, long lastCatchUpAt, long now) {
        if (now - lastCatchUpAt < DEBOUNCE_MS) return false;
        return lastCheck <= 0 || now - lastCheck > STALE_MS;
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }

    // v5.01-A Emergency Stop suppression: a sev1/2 entry
    // created/queued at or before the Stop instant must
    // never buzz after it (pending queue / listener
    // flush included). Entries created after Stop are
    // genuinely new and untouched. Pure for self-check.
    static boolean preStopEntryPure(int sev,long createdAt,
            long queuedAt,long stopAt){
        if(stopAt<=0) return false;
        // Queued-at/before-Stop only (legacy entries with
        // no queuedAt fall back to createdAt). Created
        // before Stop but first queued after it = first
        // arrival, must still buzz. Sev3 included: a sev3
        // queued before Stop must not start after it.
        long q=queuedAt>0?queuedAt:createdAt;
        return q>0&&q<=stopAt;
    }
    static void purgePreStop(Context app,long stopAt){
        if(stopAt<=0) return;
        synchronized(SHOW_LOCK){
            try{
                SharedPreferences pr=prefs(app);
                JSONArray arr=new JSONArray(
                    pr.getString("localPending","[]"));
                JSONArray keep=new JSONArray();
                for(int i=0;i<arr.length();i++){
                    JSONObject a=arr.optJSONObject(i);
                    if(a==null) continue;
                    if(preStopEntryPure(a.optInt("sev",1),
                            a.optLong("createdAt",0),
                            a.optLong("queuedAt",0),stopAt)){
                        String id=a.optString("alertId","");
                        if(id.length()>0) ackAlertAsync(app,id);
                        continue;
                    }
                    keep.put(a);
                }
                pr.edit().putString("localPending",
                    keep.toString()).commit();
            }catch(Exception ignored){}
        }
    }

    // ---- Screen-on / unlock receiver (runtime only) ----
    // ACTION_SCREEN_ON / USER_PRESENT cannot be manifest-declared
    // on modern Android; registration lives as long as the
    // process. Every entry point re-arms it whenever the process
    // wakes for any reason. Idle cost zero, no wake lock held.
    private static BroadcastReceiver screenReceiver;
    private static SharedPreferences
        .OnSharedPreferenceChangeListener prefListener;
    public static synchronized void ensureRegistered(Context ctx) {
        // Prefetch toggle: cancel/arm the pending-poll alarm
        // at toggle time, so turning OFF never leaves an
        // armed alarm to wake the phone once more.
        if (prefListener == null) {
            try {
                final Context app0 = ctx.getApplicationContext();
                prefListener = new SharedPreferences
                    .OnSharedPreferenceChangeListener() {
                    public void onSharedPreferenceChanged(
                            SharedPreferences sp, String key) {
                        if ("sysPrefetch".equals(key))
                            try { Scheduler
                                .schedulePendingPoll(app0); }
                            catch (Exception ignored) {}
                    }};
                prefs(app0).registerOnSharedPreferenceChangeListener(
                    prefListener);
            } catch (Exception ignored) { prefListener = null; }
        }
        if (screenReceiver != null) return;
        try {
            final Context app = ctx.getApplicationContext();
            screenReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    String a = i.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(a)
                            || Intent.ACTION_USER_PRESENT.equals(a))
                        onScreenOn(app, a);
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_USER_PRESENT);
            app.registerReceiver(screenReceiver, f);
        } catch (Exception e) { screenReceiver = null; }
    }

    // v3.56: pending flush on screen-on has NO stale gate.
    // Asif's plan: screen on korlei pending notification asbe,
    // data fresh thakleo. Only a short pair-debounce stops the
    // SCREEN_ON + USER_PRESENT double fetch; the weather check
    // keeps its stale gate (quota). Flush and check run in
    // parallel under a short wake lock so neither waits.
    static boolean shouldScreenFlush(long lastScreenFlushAt, long now) {
        return now - lastScreenFlushAt >= 3 * 1000L;
    }
    // v4.16 last-alert delivery diagnostic: server sent time
    // (createdAt), phone received time (push arrival / pending
    // fetch queue time) and shown time, so a delay shows
    // exactly which leg stalled. Pure formatter, unit-tested.
    static String alertDiagText(long sentAt, long receivedAt,
            long shownAt) {
        java.text.SimpleDateFormat tf =
            new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US);
        return "sent " + (sentAt > 0
                ? tf.format(new java.util.Date(sentAt)) : "-")
            + ", received " + (receivedAt > 0
                ? tf.format(new java.util.Date(receivedAt)) : "-")
            + ", shown " + (shownAt > 0
                ? tf.format(new java.util.Date(shownAt)) : "-");
    }
    static String lastAlertDiagText(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long shown = pr.getLong("lastAlertShownAt", 0);
        if (shown <= 0) return "";
        return alertDiagText(pr.getLong("lastAlertSentAt", 0),
            pr.getLong("lastAlertReceivedAt", 0), shown);
    }
    static void recordAlertShown(Context app, String body,
            long sentAt, long receivedAt, long shownAt) {
        try {
            prefs(app).edit()
                .putLong("lastAlertAt", shownAt)
                .putString("lastAlertText",
                    body == null ? "" : body)
                .putLong("lastAlertSentAt", sentAt)
                .putLong("lastAlertReceivedAt", receivedAt)
                .putLong("lastAlertShownAt", shownAt)
                .commit(); // v4.94 dedupe survives process death
        } catch (Exception ignored) {}
    }
    static void onScreenOn(final Context app, String action) {
        // v3.79 screen-on due check: delayed emergency due par
        // hole songe songe fire, toggle OFF thakleo.
        try { EmergencyTest.ensureDelayWindow(app); } catch (Exception ignored) {}
        try { EmergencyCoordinator.maybeRebind(app); } catch (Exception ignored) {}
        try { prefs(app).edit().putLong("listenerScreenOnAt", System.currentTimeMillis()).apply(); } catch (Exception ignored) {}
        try { Reconcile.wake(app, "screen-on"); } catch (Exception ignored) {}
        // v3.69 toggle OFF: hudai run waste na.
        if (!prefs(app).getBoolean("sysScreenOn", true)) return;
        // v3.59 local instant: screen khullei alert, server
        // dependency chara. FIRST spawn the instant thread:
        // local pending flush (no network) + local weather
        // check in parallel. Server pending fetch runs after,
        // single short attempt, never blocking the local path.
        // No poll, no websocket: battery near zero.
        final long t0 = System.currentTimeMillis();
        SharedPreferences pr = prefs(app);
        pr.edit().putLong("screenOnAt", t0)
            .putString("screenOnAction", action).apply();
        final boolean doFlush =
            shouldScreenFlush(pr.getLong("screenFlushAt", 0), t0);
        if (doFlush) pr.edit().putLong("screenFlushAt", t0).apply();
        final boolean doCheck = shouldCatchUp(
            pr.getLong("lastCheck", 0), pr.getLong("catchUpAt", 0), t0);
        if (doCheck) pr.edit().putLong("catchUpAt", t0).apply();
        if (doFlush || doCheck) {
            new Thread(new Runnable() { public void run() {
                android.os.PowerManager.WakeLock wl = null;
                try {
                    android.os.PowerManager pm = (android.os.PowerManager)
                        app.getSystemService(Context.POWER_SERVICE);
                    if (pm != null) {
                        wl = pm.newWakeLock(
                            android.os.PowerManager.PARTIAL_WAKE_LOCK,
                            "abohawa:screenon");
                        wl.setReferenceCounted(false);
                        wl.acquire(30000);
                    }
                } catch (Exception ignored) { wl = null; }
                try {
                    // Local first, instant: no network wait.
                    if (doFlush) {
                        int localShown = flushLocal(app,
                            System.currentTimeMillis(), true);
                        long delay = System.currentTimeMillis() - t0;
                        prefs(app).edit()
                            .putLong("screenInstantDelayMs", delay)
                            .putInt("screenInstantLocalShown", localShown)
                            .apply();
                        recordFlush(app, "screen-on instant: local "
                            + localShown + " shown in " + delay + "ms");
                    }
                    // v3.60: weather check, location refresh and
                    // server pending fetch all parallel; none waits
                    // for another (10-12s delay fix without
                    // Always-on). Location refresh first inside
                    // the check thread, then the check itself.
                    Thread checkThread = null;
                    if (doCheck) {
                        checkThread = new Thread(new Runnable() {
                            public void run() {
                                try { WeatherEngine
                                    .maybeAutoUpdateLocation(app); }
                                catch (Throwable ignored) {}
                                try { WeatherEngine.check(app, true); }
                                catch (Throwable ignored) {}
                                prefs(app).edit().putLong("catchUpDoneAt",
                                    System.currentTimeMillis()).apply();
                            }});
                        checkThread.start();
                    }
                    Thread serverThread = null;
                    if (doFlush) {
                        serverThread = new Thread(new Runnable() {
                            public void run() {
                                // Reconciliation only: one
                                // attempt, no retry, never
                                // blocks the local instant.
                                flushServer(app, "screen-on", false);
                            }});
                        serverThread.start();
                    }
                    if (checkThread != null) {
                        try { checkThread.join(30000); }
                        catch (Exception ignored) {}
                    }
                    if (serverThread != null) {
                        try { serverThread.join(15000); }
                        catch (Exception ignored) {}
                    }
                } finally {
                    try { if (wl != null && wl.isHeld()) wl.release(); }
                    catch (Exception ignored) {}
                }
            }}).start();
        }
        // Bookkeeping after instant path is already running.
        try { Scheduler.schedule(app); } catch (Exception ignored) {}
        try {
            if (AlwaysOnService.shouldBeOn(app)
                    && !BgTest.survivalPhase(app))
                AlwaysOnService.revive(app);
        } catch (Exception ignored) {}
    }

    // ---- HTTP helpers (auth: x-app-secret = device token) ----
    static String postJson(Context ctx, String url, String body) {
        return postJson(ctx, url, body, 5000, 8000); // v3.69 container cold DNS/TLS: short timeouts caused recurring unreachable
    }
    static String postJson(Context ctx, String url, String body,
            int connectMs, int readMs) {
        String token = prefs(ctx).getString("fcmToken", "");
        String auth = PushReceiver.authHeader(ctx, token);
        if (auth.length() == 0) return null;
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(connectMs);
            con.setReadTimeout(readMs);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("x-app-secret", auth);
            con.setRequestProperty("User-Agent", "Instaweather/3.69");
            con.setRequestProperty("Accept", "application/json");
            byte[] bytes = body.getBytes("UTF-8");
            con.setFixedLengthStreamingMode(bytes.length);
            OutputStream out = con.getOutputStream();
            out.write(bytes); out.close();
            int rc = con.getResponseCode();
            InputStream in = rc >= 400 ? con.getErrorStream()
                : con.getInputStream();
            if (in == null) return null;
            BufferedReader br = new BufferedReader(
                new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            long deadline = System.currentTimeMillis() + 20000;
            while ((n = br.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() > 512 * 1024
                        || System.currentTimeMillis() > deadline) {
                    br.close();
                    return null; // oversized/slow: keep pending
                }
            }
            br.close();
            return rc >= 200 && rc < 300 ? sb.toString() : null;
        } catch (Exception e) {
            try { prefs(ctx).edit().putString("lastFetchError",
                e.getClass().getSimpleName() + ": " +
                String.valueOf(e.getMessage())).apply(); }
            catch (Exception ignored) {}
            if (con != null) con.disconnect();
            return null;
        }
    }

    // Ack one alert shown on this phone (push path + flush path).
    public static void ackAlertAsync(final Context ctx,
            final String alertId) {
        if (alertId == null || alertId.length() == 0) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            String body = "{\"alertId\":\""
                + PushReceiver.jsonEsc(alertId)
                + "\",\"type\":\"alert\",\"stage\":\"shown\""
                + ",\"ts\":" + System.currentTimeMillis() + "}";
            postJson(app, PushReceiver.ACK_URL, body);
        }}).start();
    }

    // v3.83 ack ledger stage (received/sound/stopped), no pending drop.
    public static void ackStageAsync(final Context ctx,
            final String alertId, final String stage) {
        if (alertId == null || alertId.length() == 0) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            String body = "{\"alertId\":\""
                + PushReceiver.jsonEsc(alertId)
                + "\",\"type\":\"alert\",\"stage\":\""
                + PushReceiver.jsonEsc(stage) + "\""
                + ",\"ts\":" + System.currentTimeMillis() + "}";
            postJson(app, PushReceiver.ACK_URL, body);
        }}).start();
    }
    // Confirmed async delivery (main-thread notify path):
    // drop the local copy if it was requeued meanwhile, record
    // delivered, and ack the server. Runs under SHOW_LOCK so
    // it serialises with flushLocal's claim/requeue: an alert
    // is acked/removed only after confirmed notify success.
    static void onAsyncDelivered(Context app, String alertId) {
        if (alertId == null || alertId.length() == 0) return;
        synchronized (SHOW_LOCK) {
            try {
                SharedPreferences pr = prefs(app);
                JSONArray arr;
                try { arr = new JSONArray(
                    pr.getString("localPending", "[]")); }
                catch (Exception e) { arr = new JSONArray(); }
                JSONArray keep = new JSONArray();
                JSONObject deliveredEntry = null;
                String key = "alert";
                String keys = "", eventId = "";
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.optJSONObject(i);
                    if (a == null) continue;
                    if (alertId.equals(a.optString("alertId", ""))) {
                        deliveredEntry = a;
                        key = a.optString("key", "alert");
                        keys = entryKeys(a);
                        eventId = a.optString("eventId", "");
                        continue; // delivered: drop local copy
                    }
                    keep.put(a);
                }
                // Latest normal confirmed (incl. deferred
                // sound finally played): collapsed older
                // normals may now be dropped+acked, never
                // before this confirmation.
                if (deliveredEntry!=null
                        && isNormalEntry(deliveredEntry)) {
                    JSONArray keep2=new JSONArray();
                    for (int i=0;i<keep.length();i++) {
                        JSONObject x=keep.optJSONObject(i);
                        if (x!=null&&isNormalEntry(x)
                                && x.optLong("createdAt",0)
                                    <= deliveredEntry
                                        .optLong("createdAt",0)) {
                            String oldId=x.optString(
                                "alertId","");
                            if (oldId.length()>0)
                                ackAlertAsync(app,oldId);
                            continue;
                        }
                        if (x!=null) keep2.put(x);
                    }
                    keep=keep2;
                }
                pr.edit().putString("localPending", keep.toString())
                    .putLong("diagNotifyAt",
                        System.currentTimeMillis()).commit();
                // H6: async-confirmed local held delivery burns
                // its dedupe only now.
                if (deliveredEntry != null)
                    burnLocalDedupe(app, deliveredEntry,
                        System.currentTimeMillis());
                if (deliveredEntry != null)
                    recordAlertShown(app,
                        deliveredEntry.optString("body", ""),
                        deliveredEntry.optLong("createdAt", 0),
                        deliveredEntry.optLong("queuedAt", 0),
                        System.currentTimeMillis());
                PushReceiver.recordServerAlert(app, alertId, key,
                    keys, eventId, System.currentTimeMillis(), true);
            } catch (Exception ignored) {}
        }
        ackAlertAsync(app, alertId);
    }

    // Severity-aware pending cap (20): never silently drop a
    // sev3 to keep sev1/2. Eviction picks the lowest severity,
    // oldest first; an incoming alert lower than everything
    // queued is itself dropped instead of evicting higher.
    // Evicted server alerts are NOT acked (server copy stays
    // and can be re-fetched); evictions are counted in prefs
    // so they are never silent. NOTE server pending store
    // needs the same severity-aware cap server-side.
    static final int PENDING_CAP = 20;
    // Pure: index to evict, or -1 when incoming must be dropped.
    static int evictIndex(int[] sevs, long[] times, int incomingSev) {
        if (sevs == null || sevs.length == 0) return -1;
        int best = -1;
        for (int i = 0; i < sevs.length; i++) {
            if (best < 0 || sevs[i] < sevs[best]
                    || (sevs[i] == sevs[best]
                        && times[i] < times[best])) best = i;
        }
        if (incomingSev < sevs[best]) return -1;
        return best;
    }
    // Trim arr to cap-1 room for one incoming of incomingSev.
    // Returns false when the incoming itself must be dropped.
    static boolean makeRoom(Context app, JSONArray arr,
            int incomingSev) {
        while (arr.length() >= PENDING_CAP) {
            int[] sevs = new int[arr.length()];
            long[] times = new long[arr.length()];
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.optJSONObject(i);
                sevs[i] = a == null ? 1 : a.optInt("sev", 1);
                times[i] = a == null ? 0 : a.optLong("queuedAt",
                    a.optLong("createdAt", 0));
            }
            int idx = evictIndex(sevs, times, incomingSev);
            // v4.94 phase4: prefer evicting a server-origin
            // entry (refetchable) over a local-only held entry
            // (no server copy; eviction loses it for good).
            if (idx >= 0) {
                JSONObject cand = arr.optJSONObject(idx);
                boolean candLocal = cand == null
                    || cand.optString("alertId", "").length() == 0;
                if (candLocal) {
                    // Prefer a refetchable server entry ONLY
                    // at the same lowest severity: never evict
                    // a sev3 to keep a sev1 (victim severity
                    // must be <= incoming and minimal).
                    int bestServer = -1;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject x = arr.optJSONObject(i);
                        if (x != null
                                && x.optString("alertId", "").length() > 0
                                && sevs[i] == sevs[idx]
                                && sevs[i] <= incomingSev
                                && (bestServer < 0
                                    || times[i] < times[bestServer]))
                            bestServer = i;
                    }
                    if (bestServer >= 0) idx = bestServer;
                }
            }
            if (idx < 0) return false;
            JSONObject evicted = arr.optJSONObject(idx);
            arr.remove(idx);
            try {
                SharedPreferences pr = prefs(app);
                int esev = evicted == null ? 1
                    : evicted.optInt("sev", 1);
                pr.edit()
                    .putInt("pendingEvictedCount",
                        pr.getInt("pendingEvictedCount", 0) + 1)
                    .putInt("pendingEvictedSev", esev)
                    .putLong("pendingEvictedAt",
                        System.currentTimeMillis()).apply();
            } catch (Exception ignored) {}
        }
        return true;
    }

    // ---- Flush: pending (server + local) -> show -> ack ----
    private static boolean flushing = false;
    private static boolean flushAgain = false;
    private static String flushAgainWhy = null;
    // Pure: a flush request during a running flush is queued
    // for exactly one more pass, never dropped (the running
    // pass may already be past its fetch when a new alert
    // lands, so dropping it strands that alert until the
    // next unrelated trigger).
    static boolean flushQueueAgainPure(boolean isFlushing) {
        return isFlushing;
    }
    // Within one flush, only the same canonical alertId
    // or the same eventId is a duplicate. Exact-text
    // matching was over-broad: distinct calendar/moon/
    // repeat alerts with identical text must all buzz.
    // deliveredKeys holds "id:<alertId>#sev" and
    // "event:<eventId>#sev" entries from this flush only.
    static boolean flushDuplicatePure(
            java.util.List<String> deliveredKeys,
            String hash, String alertId, int sev) {
        return flushDuplicatePure(deliveredKeys, hash,
            alertId, null, sev);
    }
    static boolean flushDuplicatePure(
            java.util.List<String> deliveredKeys,
            String hash, String alertId, String eventId,
            int sev) {
        for (String e : deliveredKeys) {
            int m = e.lastIndexOf('#');
            if (m <= 0) continue;
            int seenSev;
            try { seenSev = Integer.parseInt(e.substring(m + 1)); }
            catch (Exception ex) { continue; }
            if (seenSev < sev) continue;
            String k = e.substring(0, m);
            if (alertId != null && alertId.length() > 0
                    && k.equals("id:" + alertId)) return true;
            if (eventId != null && eventId.length() > 0
                    && k.equals("event:" + eventId)) return true;
        }
        return false;
    }
    public static void flushAsync(final Context ctx, final String why) {
        final Context app = ctx.getApplicationContext();
        synchronized (PendingAlerts.class) {
            if (flushQueueAgainPure(flushing)) {
                flushAgain = true;
                flushAgainWhy = why;
                return;
            }
            flushing = true;
        }
        Thread t = new Thread(new Runnable() { public void run() {
            String w = why;
            while (true) {
                try { flush(app, w); }
                catch (Throwable ignored) {}
                synchronized (PendingAlerts.class) {
                    if (!flushAgain) {
                        flushing = false;
                        return;
                    }
                    flushAgain = false;
                    w = flushAgainWhy;
                    flushAgainWhy = null;
                }
            }
        }});
        try { t.start(); }
        catch (Throwable th) {
            synchronized (PendingAlerts.class) {
                flushing = false; flushAgain = false;
                flushAgainWhy = null;
            }
        }
    }

    // Returns number of pending alerts shown. Never throws.
    static int flush(Context app, String why) {
        int shown = 0;
        long now = System.currentTimeMillis();
        // v5.01-A durable companion fallback recheck on
        // every flush (app open / alarm / push wake).
        try { PushReceiver.checkPendingCompanionsAsync(app); }
        catch (Exception ignored) {}
        try {
            android.os.PowerManager pm=(android.os.PowerManager)app.getSystemService(Context.POWER_SERVICE);
            shown += flushLocal(app, now, pm!=null&&pm.isInteractive());
            return shown + flushServer(app, why, true);
        } catch (Exception e) { return shown; }
    }

    // Server pending fetch -> local queue -> show eligible.
    // Prefetch (listener, screen off) holds sev1/2 for the
    // screen-on instant; sev3 buzzes at once. No ack on
    // enqueue: ack only after shown, so a dead phone never
    // loses the server copy. retry=false = one attempt.
    static int flushServer(Context app, String why, boolean retry) {
        if(!interactive(app)
                &&!prefs(app).getBoolean("sysPrefetch",true)
                &&why!=null&&(why.startsWith("prefetch")
                    ||why.equals("alarm wake")||why.equals("push wake")))
            return flushLocal(app,System.currentTimeMillis(),
                interactive(app));
        return flushServerHold(app, why, retry,
            why != null && why.startsWith("prefetch")
                && prefetchHold(screenOffSoundOn(app)));
    }
    static boolean lastFetchOk = false;
    // v3.64 staggered screen-on fetch: prothom fetch-er 500ms
    // pore dwitiyo fetch parallel, jeta age jobab debe setai.
    // v3.69 timeout connect 3s / read 5s (container cold
    // network), deadline 9s. Pure helper:
    // dwitiyo fetch tokhoni dorkar jokhon prothomta 500ms-e
    // sesh hoyni.
    static boolean shouldStagger(long fetchStart, long now,
            boolean firstDone) {
        return !firstDone && now - fetchStart >= 500L;
    }
    static String fetchPendingStaggered(final Context app) {
        final String[] result = new String[1];
        final boolean[] done = new boolean[1];
        final int[] finished = new int[1];
        final Object lock = new Object();
        Thread a = new Thread(new Runnable() { public void run() {
            String r = postJson(app, PENDING_URL, "{}", 3000, 5000);
            synchronized (lock) {
                if (r != null && result[0] == null) result[0] = r;
                if (r != null) done[0] = true;
                // Both attempts finished (even both failed):
                // wake at once instead of waiting the full 9s.
                if (++finished[0] >= 2) done[0] = true;
                lock.notifyAll();
            }
        }});
        a.start();
        Thread b = new Thread(new Runnable() { public void run() {
            try { Thread.sleep(500); } catch (Exception ignored) {}
            synchronized (lock) {
                if (done[0]) { finished[0]++; lock.notifyAll(); return; }
            }
            String r = postJson(app, PENDING_URL, "{}", 3000, 5000);
            synchronized (lock) {
                if (r != null && result[0] == null) result[0] = r;
                if (r != null) done[0] = true;
                if (++finished[0] >= 2) done[0] = true;
                lock.notifyAll();
            }
        }});
        b.start();
        synchronized (lock) {
            long deadline = System.currentTimeMillis() + 9000L; // v3.69 >= attempt finish 8.5s
            while (!done[0]
                    && System.currentTimeMillis() < deadline) {
                try { lock.wait(250); } catch (Exception ignored) {}
            }
            return result[0];
        }
    }
    static final Object FETCH_LOCK = new Object();
    static int flushServerHold(Context app, String why,
            boolean retry, boolean hold) {
        return flushServerHoldOk(app, why, retry, hold, null);
    }
    // v3.69 single-flight: concurrent prefetch/screen-on/
    // app-open fetches serialise, no lastFetchOk race, no
    // duplicate requests or diagnostics overwrite.
    static int flushServerHoldOk(Context app, String why,
            boolean retry, boolean hold, boolean[] okOut) {
        synchronized (FETCH_LOCK) {
            int shown = flushServerHoldLocked(app, why, retry, hold);
            if (okOut != null && okOut.length > 0)
                okOut[0] = lastFetchOk;
            return shown;
        }
    }
    static int flushServerHoldLocked(Context app, String why,
            boolean retry, boolean hold) {
        int shown = 0;
        long now = System.currentTimeMillis();
        // v5.01-A listener/alarm double-fetch: both paths
        // passed their gate before either stamped
        // prefetchAt, then serialised on FETCH_LOCK and
        // fetched twice. Inside the lock, a poll/prefetch
        // whose last fetch finished <45s ago (every poll
        // interval is >=60s) skips the network entirely.
        if (why != null && (why.startsWith("prefetch")
                || why.equals("pending-poll"))) {
            long lastFetch = prefs(app).getLong("prefetchAt", 0);
            if (lastFetch > 0 && now - lastFetch < 45 * 1000L) {
                lastFetchOk = true;
                return flushLocal(app, now, interactive(app));
            }
        }
        lastFetchOk = false;
        try {
            // Shared gate stamps prefetchAt AFTER the fetch
            // (below): stamping at claim time meant process
            // death mid-fetch delayed the next poll a whole
            // interval. FETCH_LOCK + the listener claim keep
            // concurrent paths from double-fetching.
            prefs(app).edit().putLong("diagFetchStartAt", now)
                .putString("diagFetchWhy", why).apply();
            String resp;
            if ("screen-on".equals(why)) {
                resp = fetchPendingStaggered(app);
            } else {
                resp = postJson(app, PENDING_URL, "{}", 5000, 8000);
                if (resp == null && retry) {
                    try { Thread.sleep(1000); } catch (Exception ignored) {}
                    resp = postJson(app, PENDING_URL, "{}", 5000, 8000);
                }
            }
            prefs(app).edit().putLong("diagFetchEndAt",
                    System.currentTimeMillis())
                .putLong("prefetchAt", System.currentTimeMillis())
                .apply();
            if (resp == null) {
                prefs(app).edit().putLong("pendingFlushAt", now)
                    .putString("pendingFlushResult",
                        why + ": server unreachable, pending kept")
                    .apply();
                recordFlush(app, why + ": unreachable");
                // v4.19: fetch failure must not strand held
                // local alerts; release them if screen is on.
                return flushLocal(app, System.currentTimeMillis(),
                    interactive(app));
            }
            JSONObject root = new JSONObject(resp);
            JSONArray arr = root.optJSONArray("pending");
            // Only a valid parse counts as fetch-ok: an
            // unparseable 200 body must keep prefetch backoff.
            lastFetchOk = true;
            int total = arr == null ? 0 : arr.length();
            SharedPreferences pr = prefs(app);
            int queued = 0;
            for (int i = 0; i < total; i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a == null) continue;
                String alertId = a.optString("alertId", "");
                if (alertId.length() == 0) continue;
                int sev = flushSevPure(a.opt("sev"));
                long createdAt = a.has("createdAt")?PushReceiver.normalizeTsMs(a.optLong("createdAt",0),now):0;
                String rawFetchHazard=a.optString("hazard","");
                String fetchHazard=rawFetchHazard;
                if(fetchHazard.length()==0)
                    fetchHazard=WeatherEngine.hazardFromKeys(
                        entryKeys(a),sev,a.optString("body",""));
                boolean fetchNonNormal=a.optBoolean(
                        "nonNormal",false)
                    ||WeatherEngine.nonNormalKeys(entryKeys(a))
                    ||"BMD warning".equals(WeatherEngine.plainTitle(a.optString("title","")));
                String fetchAction=a.optString("action","");
                if (WeatherEngine.isCancelActionPure(fetchAction)) {
                    WeatherEngine.cancelEventTray(app,
                        a.optString("eventId",""),
                        a.optString("prevAlertId",""),
                        a.optLong("expiresAt",0),
                        entryKeys(a),
                        a.optString("placeId",""),
                        a.optString("scopeKind",""));
                    removePendingByEvent(app,
                        a.optString("eventId",""));
                    ackAlertAsync(app, alertId);
                    continue;
                }
                WeatherEngine.AlertMeta meta=new WeatherEngine.AlertMeta(
                    fetchHazard,createdAt,
                    a.optLong("expiresAt",0),fetchNonNormal)
                    .explicit(rawFetchHazard,
                        a.optLong("expiresAt",0))
                    .event(a.optString("eventId",""),
                        fetchAction, entryKeys(a));
                meta.place(a.optString("placeId",""))
                    .prev(a.optString("prevAlertId",""))
                    .scope(a.optString("scopeKind",""))
                    .guard(entryGuardCsv(a));
                meta=WeatherEngine.resolveMeta(meta,
                    a.optString("title",""),a.optString("body",""),
                    sev,createdAt,alertId);
                if (WeatherEngine.eventCancelledForEntry(app,
                        a.optString("eventId",""),createdAt)) {
                    ackAlertAsync(app, alertId);
                    continue;
                }
                if (meta.expiresAt<=now) {
                    ackAlertAsync(app, alertId); // drop stale
                    continue;
                }
                if (PushReceiver.recentAlertSeen(pr, alertId, now)) {
                    ackAlertAsync(app, alertId); // already shown
                    continue;
                }
                if (sev >= 2
                        && !WeatherEngine.isUpdateActionPure(fetchAction)
                        && PushReceiver.trayAlertSeen(pr,
                            alertId, now)) {
                    // Tray track already buzzed: ack, no repeat.
                    // Record the tray-first slot for UPDATE /
                    // CANCEL, drop local duplicate tray.
                    WeatherEngine.adoptTraySlot(app,
                        a.optString("eventId",""),alertId,sev,
                        fetchHazard,entryKeys(a),
                        a.optLong("expiresAt",0),
                        a.optString("placeId",""),
                        a.optString("scopeKind",""));
                    PushReceiver.recordServerAlert(app, alertId,
                        a.optString("key", "alert"),
                        entryKeys(a),
                        a.optString("eventId", ""), now, true);
                    ackAlertAsync(app, alertId);
                    continue;
                }
                EnqueueResult er = enqueueServerResultMeta(app,
                        alertId, a.optString("key", "alert"),
                        entryKeys(a),
                        a.optString("eventId", ""),
                        a.optString("title", "Instaweather"),
                        a.optString("body", ""), sev, createdAt,
                        hold,meta);
                if (er == EnqueueResult.QUEUED) queued++;
                else if (er == EnqueueResult.TERMINAL_RECORD_ACK) {
                    // Terminal dedupe (event/local/tray already
                    // buzzed): record this id + ack, stamped
                    // with the ORIGINAL buzz time so the ack
                    // does not renew suppression windows.
                    long stamp = PushReceiver.localBuzzAt(pr,
                        PushReceiver.bundleLocalKeys(
                            entryKeys(a),
                            a.optString("key", "alert")),
                        a.optString("eventId", ""), now);
                    if (stamp <= 0) stamp = PushReceiver.idSetAt(
                        pr.getString("trayAlertIds", ""), alertId);
                    PushReceiver.recordServerAlert(app, alertId,
                        a.optString("key", "alert"),
                        entryKeys(a),
                        a.optString("eventId", ""), now, true,
                        stamp > 0 ? stamp : now);
                    ackAlertAsync(app, alertId);
                } else if (er == EnqueueResult.TERMINAL_ACK_ONLY) {
                    // Expired, or id already recorded as shown:
                    // ack only. Recording again would refresh
                    // the 2h local-suppression window for an
                    // alert that did not just buzz.
                    ackAlertAsync(app, alertId);
                }
                // RETRY (already queued / cap / failure): no
                // ack, the server copy stays for a later fetch.
            }
            shown = flushLocal(app, now, interactive(app));
            prefs(app).edit().putLong("pendingFlushAt", now)
                .putInt("pendingLastCount", total)
                .putInt("pendingLastShown", shown)
                .putString("pendingFlushResult", why + ": "
                    + total + " pending, " + queued + " queued, "
                    + shown + " shown")
                .apply();
            recordFlush(app, why + ": " + total + " pending, "
                + shown + " shown");
        } catch (Exception e) {
            try {
                prefs(app).edit().putLong("pendingFlushAt", now)
                    .putString("pendingFlushResult",
                        why + ": " + e.getClass().getSimpleName())
                    .apply();
            } catch (Exception ignored) {}
            try {
                shown += flushLocal(app,
                    System.currentTimeMillis(), interactive(app));
            } catch (Exception ignored) {}
        }
        return shown;
    }

    // Listener prefetch backup: fetch pending into the local
    // queue while screen off, hold sev1/2 for screen-on.
    // Returns true when the server answered (backoff reset).
    static boolean prefetch(Context app) {
        if (!prefs(app).getBoolean("sysPrefetch", true)) return true;
        boolean[] ok = new boolean[1];
        flushServerHoldOk(app, "prefetch", true,
            prefetchHold(screenOffSoundOn(app)), ok);
        return ok[0];
    }
    // v3.64 delayed silent wake: server data-only push diye
    // jagay, pending hold kore queue-te ane (sev3 songe songe,
    // sev1/2 screen khullei tatkhonik). Asol alert-er FCM
    // pre-delivery-r motoi, test ekhon asol obosthar soman.
    public static void prefetchAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            try { prefetch(app); } catch (Throwable ignored) {}
        }}).start();
    }

    // FCM pre-delivery + prefetch enqueue. Dedupe by alertId
    // under SHOW_LOCK; expired entries pruned; cap 20.
    static boolean enqueueServer(Context app, String alertId,
            String key, String title, String body, int sev,
            long createdAt, boolean hold) {
        return enqueueServer(app, alertId, key, null, null,
            title, body, sev, createdAt, hold);
    }

    // Why an enqueue did not queue matters to the caller:
    // terminal dedupe must be recorded+acked so the server
    // stops resending it, while already-queued / cap-drop /
    // failure must stay unacked so the server copy survives.
    enum EnqueueResult { QUEUED, TERMINAL_RECORD_ACK,
        TERMINAL_ACK_ONLY, RETRY }

    // v3.87: keys = whole bundle, eventId = event identity;
    // both ride the local queue so delivery records every key.
    static boolean enqueueServer(Context app, String alertId,
            String key, String keys, String eventId,
            String title, String body, int sev,
            long createdAt, boolean hold) {
        return enqueueServerResult(app, alertId, key, keys,
            eventId, title, body, sev, createdAt, hold)
            == EnqueueResult.QUEUED;
    }
    static EnqueueResult enqueueServerResult(Context app,
            String alertId, String key, String keys,
            String eventId, String title, String body, int sev,
            long createdAt, boolean hold) {
        return enqueueServerResultMeta(app,alertId,key,keys,eventId,
            title,body,sev,createdAt,hold,null);
    }
    static EnqueueResult enqueueServerResultMeta(Context app,
            String alertId, String key, String keys,
            String eventId, String title, String body, int sev,
            long createdAt, boolean hold,
            WeatherEngine.AlertMeta meta0) {
        synchronized (SHOW_LOCK) {
            try {
                long now = System.currentTimeMillis();
                sev=PushReceiver.clampSev(sev);
                createdAt=PushReceiver.normalizeTsMs(createdAt,now);
                if(title!=null&&title.length()>120)title=title.substring(0,120);
                if(body!=null&&body.length()>1000)body=body.substring(0,1000);
                String explicitHazard=meta0!=null
                    ?meta0.explicitHazard:"";
                long explicitExpiresAt=meta0!=null
                    ?meta0.explicitExpiresAt:0;
                boolean enqueueNonNormal=(meta0!=null
                        &&meta0.nonNormal)
                    ||WeatherEngine.nonNormalKeys(keys)
                    ||WeatherEngine.nonNormalKeys(key)
                    ||"BMD warning".equals(WeatherEngine.plainTitle(title));
                WeatherEngine.AlertMeta meta=
                    WeatherEngine.resolveMeta(meta0!=null?meta0
                        :new WeatherEngine.AlertMeta(
                            WeatherEngine.hazardForKey(key,sev,body),
                            createdAt,0,enqueueNonNormal)
                            .explicit("",0),
                        title,body,sev,createdAt,alertId);
                meta.nonNormal=meta.nonNormal||enqueueNonNormal;
                if (meta.expiresAt<=now)
                    return EnqueueResult.TERMINAL_ACK_ONLY;
                SharedPreferences pr = prefs(app);
                boolean step2Update = meta0 != null
                    && meta0.action != null
                    && meta0.action.startsWith("update");
                // A queued CANCEL must survive dedupe:
                // already-buzzed/tray-seen guards below
                // terminal-acked it and the tray episode
                // was never cancelled.
                boolean step2Cancel = WeatherEngine
                    .isCancelActionPure(meta.action);
                if (!step2Cancel && alertId != null
                        && alertId.length() > 0
                        && PushReceiver.recentAlertSeen(pr, alertId, now))
                    return EnqueueResult.TERMINAL_ACK_ONLY;
                if (WeatherEngine.eventCancelledForEntry(
                        app, eventId, createdAt))
                    return EnqueueResult.TERMINAL_ACK_ONLY;
                if (!step2Update && !step2Cancel
                        && PushReceiver.eventSeen(pr,
                        "serverEventIds", eventId, now))
                    return EnqueueResult.TERMINAL_RECORD_ACK;
                // Held local claim rechecked under SHOW_LOCK.
                // Actually buzzed -> terminal. Held only ->
                // RETRY with no ack: the server copy is the
                // backup if the held copy expires/dies, and
                // terminal-acking it now would burn that
                // backup before any buzz.
                int buzzState = PushReceiver.localBuzzState(pr,
                    PushReceiver.bundleLocalKeys(keys, key),
                    eventId, sev, now);
                if (!step2Update && !step2Cancel
                        && buzzState == 2)
                    return EnqueueResult.TERMINAL_RECORD_ACK;
                if (!step2Update && !step2Cancel
                        && buzzState == 1)
                    return EnqueueResult.RETRY;
                if (!step2Update && !step2Cancel
                        && sev >= 2 && alertId != null
                        && PushReceiver.trayAlertSeen(pr,
                            alertId, now))
                    return EnqueueResult.TERMINAL_RECORD_ACK;
                JSONArray arr;
                try { arr = new JSONArray(
                    pr.getString("localPending", "[]")); }
                catch (Exception e) { arr = new JSONArray(); }
                if (step2Update) {
                    // UPDATE supersedes the queued original
                    // of this episode and a held local copy
                    // it fully covers: one buzz, latest
                    // content, hold policy inherited.
                    JSONArray alive = new JSONArray();
                    String[] bundleKeys = PushReceiver
                        .bundleLocalKeys(keys, key);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject q = arr.optJSONObject(i);
                        if (q == null) continue;
                        String qId = q.optString(
                            "alertId", "");
                        boolean sameEvent = eventId != null
                            && eventId.length() > 0
                            && eventId.equals(q.optString(
                                "eventId", ""))
                            && !qId.equals(alertId == null
                                ? "" : alertId)
                            && !q.optString("action", "")
                                .startsWith("update")
                            && !WeatherEngine
                                .isCancelActionPure(
                                    q.optString("action",""))
                            && q.optInt("sev", 1) <= sev
                            && !IN_FLIGHT.contains(
                                entryKey(q))
                            && !entryDeferred(q);
                        boolean heldLocal = buzzState == 1
                            && qId.length() == 0
                            && !WeatherEngine
                                .isCancelActionPure(
                                    q.optString("action",""))
                            && !IN_FLIGHT.contains(
                                entryKey(q))
                            && !entryDeferred(q)
                            && heldLocalSupersedePure(
                                q.optString("localKeys", ""),
                                bundleKeys, sev);
                        if (sameEvent || heldLocal) {
                            if (qId.length() > 0)
                                ackAlertAsync(app, qId);
                            if (heldLocal && sev < 3)
                                hold = true;
                            continue;
                        }
                        alive.put(q);
                    }
                    arr = alive;
                }
                JSONArray keep = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.optJSONObject(i);
                    if (a == null) continue;
                    if (pendingExpiredEntry(a,now)) continue;
                    if (alertId != null && alertId.length() > 0
                            && alertId.equals(
                                a.optString("alertId", ""))) {
                        // v4.94 phase4: duplicate arrival
                        // upgrades sev/keys/event/body (a sev3
                        // re-send must not deliver as held sev1)
                        // and releases hold on non-hold arrival.
                        // Writes keep (expired pruned), not arr.
                        int oldSevA = a.optInt("sev", 1);
                        if (sev > oldSevA) {
                            a.put("sev", sev); a.put("hold", false);
                            // Expiry runs from the upgrade, not
                            // the original queue time.
                            a.put("createdAt", Math.max(now,
                                createdAt));
                            a.put("queuedAt", now);
                        }
                        if (!hold) a.put("hold", false);
                        else if (step2Update && sev < 3)
                            a.put("hold", true);
                        // Union: a narrower re-send never
                        // drops keys the episode covers.
                        a.put("keys", unionKeysCsv(
                            unionKeysCsv(entryKeys(a), keys),
                            key));
                        a.put("guardCsv",
                            WeatherEngine.guardUnionPure(
                                entryGuardCsv(a),keys,key,
                                meta.guardCsv,meta.scopeKind));
                        if (eventId != null && eventId.length() > 0)
                            a.put("eventId", eventId);
                        // Merge action: equal-sev incoming
                        // update-silent never overwrites a
                        // queued buzzing update; cancel
                        // wins; sev upgrade un-silences.
                        a.put("action", WeatherEngine
                            .mergeActionPure(
                                a.optString("action",""),
                                meta.action,oldSevA,sev));
                        if (meta.placeId != null
                                && meta.placeId.length() > 0)
                            a.put("placeId", meta.placeId);
                        if (meta.prevAlertId != null
                                && meta.prevAlertId.length() > 0)
                            a.put("prevAlertId",
                                meta.prevAlertId);
                        if (meta.scopeKind != null
                                && meta.scopeKind.length() > 0)
                            a.put("scopeKind", meta.scopeKind);
                        if (title != null && title.length() > 0)
                            a.put("title", title);
                        if (body != null && body.length() > 0)
                            a.put("body", body);
                        WeatherEngine.AlertMeta merged=
                            mergeMetaValues(
                                a.optString("hazard",""),
                                a.optLong("expiresAt",0),
                                a.optBoolean("nonNormal",false),
                                explicitHazard,explicitExpiresAt,
                                meta);
                        a.put("hazard",merged.hazard);
                        a.put("expiresAt",merged.expiresAt);
                        a.put("nonNormal",merged.nonNormal);
                        keep.put(a);
                        // keep remaining non-expired entries
                        for (int j = i + 1; j < arr.length(); j++) {
                            JSONObject x = arr.optJSONObject(j);
                            if (x != null && !pendingExpiredEntry(x,now))
                                keep.put(x);
                        }
                        pr.edit().putString("localPending",
                            keep.toString()).commit();
                        return EnqueueResult.RETRY;
                    }
                    keep.put(a);
                }
                JSONObject a = new JSONObject();
                a.put("alertId", alertId == null ? "" : alertId);
                a.put("key", key == null ? "alert" : key);
                a.put("keys", keys == null ? "" : keys);
                a.put("eventId", eventId == null ? "" : eventId);
                a.put("title", title); a.put("body", body);
                a.put("sev", sev);
                a.put("nid", 200000 + (alertId != null
                    && alertId.length() > 0
                    ? (alertId.hashCode() & Integer.MAX_VALUE) % 90000
                    : 1098));
                a.put("createdAt", createdAt);
                a.put("hazard",meta.hazard);
                a.put("expiresAt",meta.expiresAt);
                a.put("nonNormal",meta.nonNormal);
                a.put("action", meta.action == null
                    ? "" : meta.action);
                a.put("placeId", meta.placeId == null
                    ? "" : meta.placeId);
                a.put("prevAlertId", meta.prevAlertId == null
                    ? "" : meta.prevAlertId);
                a.put("scopeKind", meta.scopeKind == null
                    ? "" : meta.scopeKind);
                a.put("guardCsv",
                    WeatherEngine.guardUnionPure(
                        keys,key,"",meta.guardCsv,
                        meta.scopeKind));
                a.put("queuedAt", now);
                a.put("hold", hold && sev < 3);
                // Severity-aware cap: sev3 evicts sev1/2, never
                // the reverse; full of higher sev drops incoming.
                if (!makeRoom(app, keep, sev))
                    return EnqueueResult.RETRY;
                keep.put(a);
                pr.edit().putString("localPending",
                    keep.toString()).commit();
                return EnqueueResult.QUEUED;
            } catch (Exception e) { return EnqueueResult.RETRY; }
        }
    }


    // Step 2: drop every queued copy of one episode (cancel
    // arrived / update superseded the queued original).
    static void removePendingByEvent(Context app, String eventId) {
        // Time-gated at the cancel instant: an escalation
        // queued after the cancel is a newer copy, never
        // ack-dropped by this cancel.
        removePendingByEventBefore(app,eventId,
            System.currentTimeMillis(),99);
    }
    // Local ids are reused next episode: a cancel must only
    // drop copies queued at/before the cancel instant, and
    // (overlap supersede) only at/below the covering sev.
    static void removePendingByEventBefore(Context app,
            String eventId,long beforeMs,int sevCap) {
        if (eventId == null || eventId.length() == 0) return;
        synchronized (SHOW_LOCK) {
            try {
                SharedPreferences pr = prefs(app);
                JSONArray arr;
                try { arr = new JSONArray(
                    pr.getString("localPending", "[]")); }
                catch (Exception e) { arr = new JSONArray(); }
                JSONArray keep = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.optJSONObject(i);
                    if (a == null) continue;
                    if (eventId.equals(
                            a.optString("eventId", ""))
                            && !WeatherEngine
                                .isCancelActionPure(
                                    a.optString("action",""))
                            && cancelDropPure(
                                a.optInt("sev",1),sevCap,
                                IN_FLIGHT.contains(
                                    entryKey(a)),
                                entryDeferred(a))
                            && (beforeMs<=0
                                || entryTime(a)<=beforeMs)) {
                        String oldId=a.optString(
                            "alertId","");
                        if (oldId.length()>0)
                            ackAlertAsync(app,oldId);
                        continue;
                    }
                    keep.put(a);
                }
                pr.edit().putString("localPending",
                    keep.toString()).commit();
            } catch (Exception ignored) {}
        }
    }
    // True when a queued copy of this episode sits above
    // the covering sev (kept escalation): callers must
    // not tombstone the episode or flush drops it.
    static boolean hasQueuedHigherSev(Context app,
            String eventId,int coveringSev){
        if(eventId==null||eventId.length()==0) return false;
        synchronized(SHOW_LOCK){
            try{
                JSONArray arr=new JSONArray(prefs(app)
                    .getString("localPending","[]"));
                for(int i=0;i<arr.length();i++){
                    JSONObject a=arr.optJSONObject(i);
                    if(a!=null&&eventId.equals(
                            a.optString("eventId",""))
                            &&a.optInt("sev",1)>coveringSev)
                        return true;
                }
            }catch(Exception ignored){}
        }
        return false;
    }
    // Owners of queued copies of one episode (legacy active
    // records carry no sound owner; the queue entry does).
    // Sev-capped: a queued escalation above sevCap keeps
    // its deferred sound under a covering copy.
    static java.util.List<String> queuedOwnersForEvent(
            Context app,String eventId){
        return queuedOwnersForEventCapped(app,eventId,99);
    }
    static java.util.List<String> queuedOwnersForEventCapped(
            Context app,String eventId,int sevCap){
        java.util.List<String> out=
            new java.util.ArrayList<String>();
        if(eventId==null||eventId.length()==0) return out;
        synchronized(SHOW_LOCK){
            try{
                JSONArray arr=new JSONArray(prefs(app)
                    .getString("localPending","[]"));
                for(int i=0;i<arr.length();i++){
                    JSONObject a=arr.optJSONObject(i);
                    if(a!=null&&eventId.equals(
                            a.optString("eventId",""))
                            &&a.optInt("sev",1)<=sevCap){
                        for(String o:entryOwners(a))
                            if(o.length()>0&&!out.contains(o))
                                out.add(o);
                    }
                }
            }catch(Exception ignored){}
        }
        return out;
    }
    // Queued LOCAL copies (no alertId) overlapping
    // keysCsv at/below coveringSev, scope-isolated.
    // drop=true removes them (never a queued cancel,
    // never in-flight, never queued after beforeMs);
    // drop=false only collects owners. Returns every
    // sound owner of the matched entries.
    static java.util.List<String> queuedLocalOverlapOwners(
            Context app,String keysCsv,String placeId,
            String scopeKind,int coveringSev,boolean drop,
            long beforeMs){
        java.util.List<String> out=
            new java.util.ArrayList<String>();
        if(keysCsv==null||keysCsv.length()==0) return out;
        synchronized(SHOW_LOCK){
            try{
                java.util.Set<String> want=
                    new java.util.HashSet<String>();
                for(String k:keysCsv.split("[,+]"))
                    if(k.trim().length()>0)
                        want.add(k.trim());
                SharedPreferences pr=prefs(app);
                JSONArray arr;
                try{ arr=new JSONArray(pr.getString(
                    "localPending","[]")); }
                catch(Exception e){ arr=new JSONArray(); }
                JSONArray keep=new JSONArray();
                boolean changed=false;
                for(int i=0;i<arr.length();i++){
                    JSONObject a=arr.optJSONObject(i);
                    if(a==null) continue;
                    boolean match=false;
                    if(a.optString("alertId","").length()==0
                            &&a.optInt("sev",1)<=coveringSev
                            &&!WeatherEngine
                                .isCancelActionPure(
                                    a.optString("action",""))
                            &&(beforeMs<=0
                                ||entryTime(a)<=beforeMs)){
                        StringBuilder overlap=
                            new StringBuilder();
                        String entryKeysCsv=unionKeysCsv(
                            entryKeys(a),
                            a.optString("localKeys","")
                                .replaceAll(":[0-9]+",""));
                        for(String k:entryKeysCsv
                                .split("[,+]"))
                            if(want.contains(k.trim())){
                                if(overlap.length()>0)
                                    overlap.append(",");
                                overlap.append(k.trim());
                            }
                        match=overlap.length()>0
                            &&WeatherEngine
                                .step2CancelLocalAllowed(
                                    placeId,scopeKind,
                                    a.optString("placeId",""),
                                    overlap.toString());
                    }
                    if(match&&(!drop
                            ||!IN_FLIGHT.contains(
                                entryKey(a)))){
                        for(String o:entryOwners(a))
                            if(o.length()>0&&!out.contains(o))
                                out.add(o);
                        if(drop){ changed=true; continue; }
                    }
                    keep.put(a);
                }
                if(changed)
                    pr.edit().putString("localPending",
                        keep.toString()).commit();
            }catch(Exception ignored){}
        }
        return out;
    }
    // Superseded queued copy by alertId (older normal whose
    // tray was cancelled): drop + ack, never re-buzz stale.
    static void removePendingByAlertId(Context app,
            String alertId){
        if(alertId==null||alertId.length()==0) return;
        synchronized(SHOW_LOCK){
            try{
                SharedPreferences pr=prefs(app);
                JSONArray arr;
                try{ arr=new JSONArray(pr.getString(
                    "localPending","[]")); }
                catch(Exception e){ arr=new JSONArray(); }
                JSONArray keep=new JSONArray();
                boolean dropped=false;
                for(int i=0;i<arr.length();i++){
                    JSONObject a=arr.optJSONObject(i);
                    if(a==null) continue;
                    if(alertId.equals(
                            a.optString("alertId",""))
                            && !WeatherEngine
                                .isCancelActionPure(
                                    a.optString("action",""))
                            && !IN_FLIGHT.contains(
                                entryKey(a))
                            && !entryDeferred(a)){
                        dropped=true; continue;
                    }
                    keep.put(a);
                }
                if(dropped){
                    pr.edit().putString("localPending",
                        keep.toString()).commit();
                    ackAlertAsync(app,alertId);
                }
            }catch(Exception ignored){}
        }
    }

    // UPDATE delivered: queued originals of the episode
    // are superseded, ack + drop (no stale buzz later).
    // A queued escalation (higher sev), an in-flight or
    // deferred copy, or a newer copy is NEVER dropped:
    // acking it would lose an alert nobody heard.
    static void removePendingByEventExcept(Context app,
            String eventId, String keepAlertId,
            int deliveredSev,long deliveredCreated) {
        if (eventId == null || eventId.length() == 0) return;
        synchronized (SHOW_LOCK) {
            try {
                SharedPreferences pr = prefs(app);
                JSONArray arr;
                try { arr = new JSONArray(
                    pr.getString("localPending", "[]")); }
                catch (Exception e) { arr = new JSONArray(); }
                JSONArray keep = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.optJSONObject(i);
                    if (a == null) continue;
                    if (eventId.equals(
                            a.optString("eventId", ""))
                            && !WeatherEngine
                                .isCancelActionPure(
                                    a.optString("action",""))
                            && !a.optString("alertId", "")
                                .equals(keepAlertId == null
                                    ? "" : keepAlertId)
                            && supersedeDropPure(
                                a.optInt("sev",1),
                                deliveredSev,
                                IN_FLIGHT.contains(
                                    entryKey(a)),
                                entryDeferred(a),
                                a.optLong("createdAt",0),
                                deliveredCreated)) {
                        String oldId = a.optString(
                            "alertId", "");
                        if (oldId.length() > 0)
                            ackAlertAsync(app, oldId);
                        continue;
                    }
                    keep.put(a);
                }
                pr.edit().putString("localPending",
                    keep.toString()).commit();
            } catch (Exception ignored) {}
        }
    }

    // v4.94 phase4: cheap gate so heartbeat does not spawn
    // a held-flush thread when the local queue is empty.
    static boolean queueNonEmpty(Context app) {
        try {
            String raw = prefs(app).getString("localPending", "[]");
            return raw != null && raw.length() > 2;
        } catch (Exception e) { return false; }
    }
    static boolean queueContains(Context app, String alertId) {
        try {
            JSONArray arr = new JSONArray(
                prefs(app).getString("localPending", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a != null && alertId != null
                        && alertId.equals(a.optString("alertId", "")))
                    return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    // Flush history: last 5 lines, never silently overwritten
    // (v3.54 test could not tell which flush a status was).
    static void recordFlush(Context app, String line) {
        try {
            SharedPreferences pr = prefs(app);
            String stamp = new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date());
            String old = pr.getString("pendingFlushHistory", "");
            String[] lines = (stamp + " " + line +
                (old.length() > 0 ? "\n" + old : "")).split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(5, lines.length); i++) {
                if (i > 0) sb.append("\n");
                sb.append(lines[i]);
            }
            pr.edit().putString("pendingFlushHistory",
                sb.toString()).apply();
        } catch (Exception ignored) {}
    }

    // Local queue show. SHOW_LOCK serialises parallel paths
    // (push/prefetch/screen-on) so the same alertId never
    // buzzes twice in-process. Entries STAY in prefs until
    // delivery is confirmed, then are removed one by one:
    // removing the whole claim before showing lost every
    // not-yet-shown alert on process death / exception.
    // Ack only after delivered; undelivered entries stay
    // queued (hold released), server copy stays unacked.
    // Held sev1/2 entries wait
    // for screen-on (or MAX_HOLD) unless screenOn is true.
    // No 2-arg flushLocal: screenOn must always be explicit,
    // or screen-off sound OFF could be bypassed by a default.
    // v4.13 H6: held local alert dedupe is burned only on
    // confirmed delivery, never at queue time. localKeys is
    // "key:sev,key:sev" carried inside the queue entry.
    // Burn identity resolution (pure): explicit
    // "key:sev" tokens always win over a bare "key"
    // token, wherever each sits in the union. A bare
    // token (old/merged payload guardCsv) used to be
    // processed last and overwrote alertsev_<key> with
    // the whole bundle's sev (fog:2 beside wind sev3
    // stored alertsev_fog=3, suppressing a later fog
    // escalation). Bare keys burn at bundle sev only
    // when no explicit token names them; several
    // explicit tokens for one key keep the highest.
    // Returns deduped "key:sev" csv, "" when no valid
    // key (the old length check could never fire: a
    // hardcoded "," was joined into the string).
    static String burnKeysPure(String localKeys,
            String guardCsv, int bundleSev) {
        java.util.LinkedHashMap<String,Integer> explicit =
            new java.util.LinkedHashMap<String,Integer>();
        java.util.LinkedHashSet<String> bare =
            new java.util.LinkedHashSet<String>();
        for (String part : ((localKeys == null ? "" : localKeys)
                + "," + (guardCsv == null ? "" : guardCsv))
                .split("[,+\\s]+")) {
            String tok = part.trim().toLowerCase(
                java.util.Locale.ENGLISH);
            if (tok.length() == 0) continue;
            int c = tok.lastIndexOf(':');
            String key = c > 0 ? tok.substring(0, c) : tok;
            if (key.equals("fog_now")) key = "fog";
            if (!key.matches("[a-z0-9_]+")) continue;
            int sev = -1; boolean sevParsed = false;
            if (c > 0) try {
                sev = Integer.parseInt(tok.substring(c + 1));
                sevParsed = true;
            } catch (Exception ignored) {}
            // Clamp to the real sev range: a corrupt
            // token (fog:99, fog:-1) must not burn
            // alertsev 99 or fall back to bundle sev
            // and suppress every later escalation.
            if (sevParsed) {
                sev = Math.max(1, Math.min(3, sev));
                Integer prev = explicit.get(key);
                if (prev == null || sev > prev)
                    explicit.put(key, sev);
            } else bare.add(key);
        }
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String,Integer> e
                : explicit.entrySet()) {
            if (sb.length() > 0) sb.append(",");
            sb.append(e.getKey()).append(":")
              .append(e.getValue());
        }
        // Bare keys burn at bundle sev, clamped like
        // explicit tokens: a corrupt queue entry
        // (sev 99) must not burn alertsev 99 either.
        int bareSev = Math.max(1, Math.min(3, bundleSev));
        for (String key : bare) {
            if (explicit.containsKey(key)) continue;
            if (sb.length() > 0) sb.append(",");
            sb.append(key).append(":").append(bareSev);
        }
        return sb.toString();
    }
    static void burnLocalDedupe(Context app, JSONObject a, long now) {
        try {
            // Burn the full identity union: a partial
            // localKeys missing fog beside a guardCsv
            // carrying it left the guard unburned.
            String lk = burnKeysPure(
                a.optString("localKeys", ""),
                entryGuardCsv(a), a.optInt("sev", 1));
            if (lk.length() == 0) return;
            SharedPreferences pr = prefs(app);
            SharedPreferences.Editor ed = pr.edit();
            String localEvents = pr.getString("localEventIds", "");
            // lk is already sanitized "key:sev" csv from
            // burnKeysPure (trim/lowercase/fog_now/regex/
            // clamp done there); just split and burn.
            for (String part : lk.split(",")) {
                int c = part.lastIndexOf(':');
                if (c <= 0) continue;
                String key = part.substring(0, c);
                int ksev;
                try {
                    ksev = Integer.parseInt(
                        part.substring(c + 1));
                } catch (Exception e) { continue; }
                ed.putLong("alert_" + key, now)
                  .putInt("alertsev_" + key, ksev);
                if ("rain_start".equals(key))
                    ed.putLong("proofPendingRainAt", now);
                if ("thunder".equals(key))
                    ed.putLong("proofPendingThunderAt", now);
                String ev = PushReceiver.eventIdFor(key, now);
                localEvents = PushReceiver.eventSetAdd(
                    localEvents, ev, now, 64);
                Outage.journalAdd(app, "alert", key, ksev, ev,
                    a.optString("body", ""));
            }
            ed.putString("localEventIds", localEvents)
              .putLong("lastAlertAt", now)
              .putString("lastAlertText", a.optString("body", ""))
              .putLong("lastAlertSentAt",
                  a.optLong("createdAt", now))
              .putLong("lastAlertReceivedAt",
                  a.optLong("queuedAt", now))
              .putLong("lastAlertShownAt", now)
              .commit(); // v4.94 dedupe survives process death
        } catch (Exception ignored) {}
    }
    static boolean samePendingEntry(JSONObject x, JSONObject a) {
        if (x == null || a == null) return false;
        String xid = x.optString("alertId", "");
        String aid = a.optString("alertId", "");
        if (xid.length() > 0 || aid.length() > 0)
            return xid.equals(aid);
        return x.optLong("createdAt", 0) == a.optLong("createdAt", 0)
            && x.optString("title", "").equals(a.optString("title", ""))
            && x.optString("body", "").equals(a.optString("body", ""));
    }
    // Caller holds SHOW_LOCK.
    static void removePendingEntry(Context app, JSONObject a) {
        try {
            SharedPreferences pr = prefs(app);
            JSONArray arr = new JSONArray(
                pr.getString("localPending", "[]"));
            JSONArray keep = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                if (!removed && samePendingEntry(x, a)) {
                    removed = true; continue;
                }
                keep.put(x);
            }
            pr.edit().putString("localPending", keep.toString())
                .commit();
        } catch (Exception ignored) {}
    }
    // In-flight claim keys: flushLocal claims under
    // SHOW_LOCK, then notifies OUTSIDE it (sound prepare
    // must never hold SHOW_LOCK: push-receiver main thread
    // blocked on enqueue behind a prepare = ANR risk).
    // A concurrent flush skips in-flight entries instead
    // of double-claiming them.
    private static final java.util.Set<String> IN_FLIGHT=
        new java.util.HashSet<String>();
    static String entryKey(JSONObject a){
        String id=a.optString("alertId","");
        if(id.length()>0) return "id:"+id;
        return "local:"+WeatherEngine.alertHash(
            a.optString("title",""),a.optString("body",""))
            +"@"+a.optLong("createdAt",0);
    }
    static String entryOwner(JSONObject a){
        String id=a.optString("alertId","");
        return id.length()>0?id:WeatherEngine.alertHash(
            a.optString("title",""),a.optString("body",""));
    }
    // Every owner this entry's deferred sound may sit
    // under (alertId, or title/body hash variants --
    // notify hashes hazard-title + stripped body).
    static java.util.List<String> entryOwners(JSONObject a){
        java.util.List<String> out=
            new java.util.ArrayList<String>();
        String id=a.optString("alertId","");
        if(id.length()>0){ out.add(id); return out; }
        String hz=a.optString("hazard","");
        if(hz.length()==0)
            hz=WeatherEngine.hazardFromKeys(entryKeys(a),
                a.optInt("sev",1),a.optString("body",""));
        return WeatherEngine.deferredOwnerVariants(
            a.optString("title",""),a.optString("body",""),
            hz);
    }
    static boolean entryDeferred(JSONObject a){
        for(String ow:entryOwners(a))
            if(DirectSound.isDeferred(ow)) return true;
        return false;
    }
    // Blocked/undelivered retry backoff (pure): 1,2,4,8,15
    // min cap. Heartbeat flushes must not re-prepare sound
    // every 20-60s for a notification that cannot post.
    static long retryBackoffMs(int attempts){
        long ms=60*1000L<<Math.min(4,Math.max(0,attempts));
        return Math.min(15*60*1000L,ms);
    }
    static int flushLocal(final Context app, long now,
            boolean screenOn) {
        if (android.os.Looper.myLooper()
                == android.os.Looper.getMainLooper()) {
            final boolean fScreenOn = screenOn;
            new Thread(new Runnable() { public void run() {
                try { flushLocal(app,
                    System.currentTimeMillis(), fScreenOn); }
                catch (Throwable ignored) {}
            }}).start();
            return 0;
        }
        java.util.List<JSONObject> claim=
            new java.util.ArrayList<>();
        JSONObject latestNormal=null;
        boolean latestNormalClaimed=false;
        synchronized (SHOW_LOCK) {
            now = System.currentTimeMillis();
            try {
                SharedPreferences pr = prefs(app);
                String raw = pr.getString("localPending", "");
                if (raw == null || raw.length() == 0) return 0;
                JSONArray arr = new JSONArray(raw);
                JSONArray keep = new JSONArray();
                long newestExpiredNormal = 0;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.optJSONObject(i);
                    if (a == null) continue;
                    int sev = flushSevPure(a.opt("sev"));
                    long createdAt = a.optLong("createdAt", 0);
                    long queuedAt = a.optLong("queuedAt",
                        createdAt);
                    if (pendingExpiredEntry(a,now)) {
                        String id = a.optString("alertId", "");
                        if (id.length() > 0) ackAlertAsync(app, id);
                        if (isNormalEntry(a))
                            newestExpiredNormal = Math.max(
                                newestExpiredNormal, createdAt);
                        continue;
                    }
                    // Deferred sound not yet heard: keep the
                    // entry queued and UNACKED. A heartbeat
                    // re-flush must never remove/ack it as a
                    // duplicate before it plays; the deferred
                    // callback settles it, expiry re-flushes.
                    boolean qCancel = WeatherEngine
                        .isCancelActionPure(
                            a.optString("action",""));
                    // A queued cancel claims at once even
                    // while the original sound is deferred:
                    // executing it stops that sound.
                    if (!qCancel && entryDeferred(a)) {
                        keep.put(a); continue;
                    }
                    if (IN_FLIGHT.contains(entryKey(a))) {
                        keep.put(a); continue;
                    }
                    String qAlertId = a.optString("alertId", "");
                    if (WeatherEngine.eventCancelledForEntry(
                            app,a.optString("eventId", ""),
                            entryTime(a))) {
                        if (qAlertId.length() > 0)
                            ackAlertAsync(app, qAlertId);
                        continue;
                    }
                    boolean qUpdate = a.optString("action", "")
                        .startsWith("update");
                    if (!qCancel && qAlertId.length() > 0
                            && (PushReceiver.recentAlertSeen(
                                    pr, qAlertId, now)
                                || (!qUpdate && sev >= 2
                                    && PushReceiver.trayAlertSeen(
                                        pr, qAlertId, now)))) {
                        PushReceiver.recordServerAlert(app,
                            qAlertId, a.optString("key", "alert"),
                            entryKeys(a),
                            a.optString("eventId", ""), now, true,
                            PushReceiver.originalBuzzStamp(pr,
                                qAlertId,
                                PushReceiver.bundleLocalKeys(
                                    entryKeys(a),
                                    a.optString("key", "alert")),
                                a.optString("eventId", ""), now));
                        ackAlertAsync(app, qAlertId);
                        continue;
                    }
                    // Pre-Stop = QUEUED at/before Stop. An
                    // alert created before Stop but first
                    // arriving/queued after it still buzzes.
                    if (!qCancel && preStopEntryPure(sev,
                            createdAt,queuedAt,
                            EmergencyCoordinator.stopAt(app))) {
                        String pid = a.optString("alertId", "");
                        if (pid.length() > 0)
                            ackAlertAsync(app, pid);
                        continue;
                    }
                    // Blocked retry backoff (screen-on
                    // bypasses: user is looking at the phone).
                    if (!qCancel && !screenOn
                            && a.optLong("nextRetryAt",0)>now) {
                        keep.put(a); continue;
                    }
                    if (qCancel || holdEligible(sev,
                            a.optBoolean("hold", false),
                            screenOn, queuedAt, now,
                            screenOffSoundOn(app))) claim.add(a);
                    else keep.put(a);
                }
                // v4.54 collapse: latest normal only, but
                // older normals are acked/removed ONLY after
                // the latest is confirmed shown/heard. If
                // the latest fails, an older normal is tried
                // in this same flush; if it defers, older
                // normals stay queued unacked.
                java.util.List<JSONObject> allNormals=
                    new java.util.ArrayList<>();
                for (JSONObject a : claim)
                    if (isNormalEntry(a)) allNormals.add(a);
                for (int i=0;i<keep.length();i++) {
                    JSONObject a=keep.optJSONObject(i);
                    if (a!=null&&isNormalEntry(a)) allNormals.add(a);
                }
                for (JSONObject a : allNormals) {
                    if (latestNormal==null
                        || a.optLong("createdAt",0)
                            > latestNormal.optLong("createdAt",0)
                        || (a.optLong("createdAt",0)
                            == latestNormal.optLong("createdAt",0)
                            && a.optLong("queuedAt",0)
                            >= latestNormal.optLong("queuedAt",0)))
                        latestNormal=a;
                }
                if (latestNormal!=null
                        && newestExpiredNormal
                            > latestNormal.optLong("createdAt",0)) {
                    // Latest normal already expired: older
                    // normals are stale too, drop+ack them.
                    for (JSONObject a : allNormals) {
                        claim.remove(a);
                        String oldId=a.optString("alertId","");
                        if (oldId.length()>0)
                            ackAlertAsync(app,oldId);
                    }
                    JSONArray keep2=new JSONArray();
                    for (int i=0;i<keep.length();i++) {
                        JSONObject a=keep.optJSONObject(i);
                        if (a!=null&&!allNormals.contains(a))
                            keep2.put(a);
                    }
                    keep=keep2;
                    latestNormal=null;
                } else if (latestNormal!=null
                        && !claim.contains(latestNormal)) {
                    // Latest normal is held/deferred/backoff:
                    // older claimed normals wait with it,
                    // unacked, instead of buzzing stale.
                    java.util.List<JSONObject> wait=
                        new java.util.ArrayList<>();
                    for (JSONObject a : claim)
                        if (a!=latestNormal
                                && isNormalEntry(a))
                            wait.add(a);
                    claim.removeAll(wait);
                    for (JSONObject a : wait) keep.put(a);
                }
                latestNormalClaimed=latestNormal!=null
                    && claim.contains(latestNormal);
                if (claim.isEmpty()) {
                    pr.edit().putString("localPending",
                        keep.toString()).apply();
                    return 0;
                }
                // Sev3 first; normals newest-first (latest
                // tried before its collapsed elders); other
                // alerts oldest-first.
                java.util.Collections.sort(claim,
                    new java.util.Comparator<JSONObject>() {
                    public int compare(JSONObject x, JSONObject y) {
                        int d=y.optInt("sev",1)-x.optInt("sev",1);
                        if (d!=0) return d;
                        boolean xn=isNormalEntry(x);
                        boolean yn=isNormalEntry(y);
                        if (xn&&yn) {
                            long t=y.optLong("createdAt",0)
                                -x.optLong("createdAt",0);
                            return t<0?-1:(t>0?1:0);
                        }
                        if (xn!=yn) return xn?-1:1;
                        long t=x.optLong("createdAt",0)
                            -y.optLong("createdAt",0);
                        return t<0?-1:(t>0?1:0);
                    }});
                for (JSONObject a : claim)
                    IN_FLIGHT.add(entryKey(a));
                JSONArray stillQueued=new JSONArray();
                for (int i=0;i<keep.length();i++)
                    stillQueued.put(keep.optJSONObject(i));
                for (JSONObject a : claim) stillQueued.put(a);
                pr.edit().putString("localPending",
                    stillQueued.toString()).commit();
            } catch (Exception ignored) {
                for (JSONObject a : claim)
                    IN_FLIGHT.remove(entryKey(a));
                return 0;
            }
        }
        // ---- Notify OUTSIDE SHOW_LOCK ----
        int shown=0;
        boolean normalDelivered=false;
        boolean normalDeferred=false;
        java.util.List<String> deliveredKeys=
            new java.util.ArrayList<>();
        for (JSONObject a : claim) {
            boolean supersededRetry=false;
            try {
                int sev=flushSevPure(a.opt("sev"));
                String alertId=a.optString("alertId","");
                boolean normal=isNormalEntry(a);
                if (normal&&normalDelivered) {
                    // Latest confirmed: collapsed elder may
                    // now be removed+acked.
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                    }
                    if (alertId.length()>0)
                        ackAlertAsync(app,alertId);
                    continue;
                }
                if (normal&&normalDeferred) {
                    // Latest deferred, not yet heard: elder
                    // stays queued unacked (see header).
                    continue;
                }
                // Queued CANCEL executes, never buzzes:
                // tray + deferred sound leave, queued
                // copies of the episode drop, then ack.
                if (WeatherEngine.isCancelActionPure(
                        a.optString("action",""))) {
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                    }
                    WeatherEngine.cancelEventTray(app,
                        a.optString("eventId",""),
                        a.optString("prevAlertId",""),
                        a.optLong("expiresAt",0),
                        entryKeys(a),
                        a.optString("placeId",""),
                        a.optString("scopeKind",""));
                    removePendingByEvent(app,
                        a.optString("eventId",""));
                    if (alertId.length()>0)
                        ackAlertAsync(app,alertId);
                    continue;
                }
                String textHash=WeatherEngine.alertHash(
                    a.optString("title",""),
                    a.optString("body",""));
                if (!a.optString("action","").startsWith("update")
                        && flushDuplicatePure(deliveredKeys,textHash,
                        alertId,a.optString("eventId",""),sev)) {
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                    }
                    if (normal) normalDelivered=true;
                    if (alertId.length()>0) {
                        PushReceiver.recordServerAlert(app,
                            alertId,a.optString("key","alert"),
                            entryKeys(a),
                            a.optString("eventId",""),
                            System.currentTimeMillis(),true);
                        ackAlertAsync(app,alertId);
                    }
                    continue;
                }
                // Recheck dedupe right before notify: a copy
                // may have buzzed while this flush queued.
                if (alertId.length()>0
                        && !a.optString("action","")
                            .startsWith("update")
                        && !DirectSound.isDeferred(alertId)
                        && (PushReceiver.recentAlertSeen(
                                prefs(app),alertId,
                                System.currentTimeMillis())
                            || (sev>=2&&PushReceiver
                                .trayAlertSeen(prefs(app),
                                    alertId,
                                    System.currentTimeMillis()))
                            || PushReceiver.eventSeen(prefs(app),
                                "serverEventIds",
                                a.optString("eventId",""),
                                System.currentTimeMillis()))) {
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                    }
                    long rNow=System.currentTimeMillis();
                    PushReceiver.recordServerAlert(app,alertId,
                        a.optString("key","alert"),
                        entryKeys(a),
                        a.optString("eventId",""),rNow,true,
                        PushReceiver.originalBuzzStamp(
                            prefs(app),alertId,
                            PushReceiver.bundleLocalKeys(
                                entryKeys(a),
                                a.optString("key","alert")),
                            a.optString("eventId",""),rNow));
                    if (normal) normalDelivered=true;
                    ackAlertAsync(app,alertId);
                    continue;
                }
                if (WeatherEngine.eventCancelledForEntry(
                        app,a.optString("eventId", ""),
                        entryTime(a))) {
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                    }
                    if (alertId.length()>0)
                        ackAlertAsync(app,alertId);
                    continue;
                }
                boolean delivered=false;
                boolean updEscalation=false;
                String deferredStopTag=null;
                long deferredStopToken=0;
                try {
                    // Sev3 keeps createdAt (old-emergency
                    // sort); sev1/2 use queuedAt so a
                    // first-arrival after Stop still buzzes
                    // and a pre-Stop queued entry does not.
                    // Entry instant = max(created,queued):
                    // merge upgrade old createdAt + new
                    // queuedAt must pass the tombstone.
                    long eventTs=entryTime(a);
                    // Step 2 UPDATE replaces the original
                    // tray slot (same tag/nid), never stacks.
                    String postTag = alertId;
                    int postNid = a.optInt("nid",1098);
                    WeatherEngine.AlertMeta entryMeta =
                        metaFromEntry(a);
                    if (entryMeta.action != null
                            && entryMeta.action
                                .startsWith("update")) {
                        org.json.JSONObject active =
                            WeatherEngine.activeEvent(app,
                                entryMeta.eventId);
                        if (active != null) {
                            String at = active
                                .optString("tag","");
                            int an = active.optInt("nid",0);
                            if (at.length() > 0) {
                                postTag = at;
                                if (an != 0) postNid = an;
                            }
                            updEscalation = sev
                                > active.optInt("sev",0);
                            entryMeta.action = WeatherEngine
                                .step2UpdateAction(true,
                                    active.optInt("sev",0), sev);
                        } else {
                            // No slot: first alert missed,
                            // buzz by severity -- unless this
                            // danger already buzzed locally /
                            // in the tray (never twice).
                            long fNow =
                                System.currentTimeMillis();
                            // prevAlertId = original tray
                            // slot even with no record.
                            if (entryMeta.prevAlertId != null
                                    && entryMeta.prevAlertId
                                        .length() > 0)
                                postTag = entryMeta
                                    .prevAlertId;
                            boolean alreadyBuzzed = sev >= 2
                                && (PushReceiver.trayAlertSeen(
                                        prefs(app), alertId,
                                        fNow)
                                    || (entryMeta.prevAlertId
                                            .length() > 0
                                        && PushReceiver
                                            .trayAlertSeen(
                                                prefs(app),
                                                entryMeta
                                                    .prevAlertId,
                                                fNow))
                                    // Held local claim counts:
                                    // it buzzes at screen-on,
                                    // update stays silent.
                                    || PushReceiver
                                        .localBuzzState(
                                            prefs(app),
                                            PushReceiver
                                                .bundleLocalKeys(
                                                    a.optString(
                                                        "keys", ""),
                                                    a.optString(
                                                        "key",
                                                        "alert")),
                                            entryMeta.eventId,
                                            sev, fNow) >= 1);
                            entryMeta.action = WeatherEngine
                                .step2UpdateAction(false, 0,
                                    sev, alreadyBuzzed);
                        }
                    }
                    // Escalation replaces a deferred
                    // original sound -- but stop it only
                    // AFTER the escalation notify succeeds
                    // (below). Stopping first lost both
                    // buzzes when the notify then failed.
                    if (updEscalation && postTag != null
                            && postTag.length() > 0
                            && DirectSound.isDeferred(postTag)){
                        deferredStopTag=postTag;
                        deferredStopToken=DirectSound
                            .deferredTokenFor(postTag);
                    }
                    delivered=WeatherEngine.notifyAlertSevMeta(
                        app,a.optString("title","Instaweather"),
                        a.optString("body",""),
                        postNid,sev,postTag,null,
                        null,eventTs,entryMeta);
                } catch (Exception ignored) {
                    delivered=false;
                }
                String outcome=DirectSound.lastPlayOutcome();
                boolean deferredSound=
                    WeatherEngine.wasLastNotifyDeferred()
                    &&("deferred".equals(outcome)
                        ||"deferred-dropped".equals(outcome)
                        ||"duplicate".equals(outcome));
                boolean stopped=
                    WeatherEngine.wasLastNotifyDeferred()
                    &&"stopped".equals(outcome);
                boolean superseded=
                    WeatherEngine.wasLastNotifyDeferred()
                    &&"superseded".equals(outcome);
                boolean hashConfirmed=!delivered
                    &&!deferredSound&&!superseded&&!stopped
                    &&WeatherEngine.notifyHashSeen(prefs(app),
                        WeatherEngine.alertHashFor(
                            a.optString("title",""),
                            a.optString("body",""),alertId),
                        System.currentTimeMillis(),sev,
                        alertId.length()>0?alertId:null);
                // Notify confirmed (played/deferred/hash):
                // now silence the replaced deferred
                // original, token-guarded so a NEW
                // deferral under the same owner (the
                // escalation itself) is never stopped.
                if ((delivered||deferredSound
                        ||hashConfirmed)
                        && deferredStopTag!=null
                        && deferredStopToken>0
                        && DirectSound.deferredTokenFor(
                            deferredStopTag)
                            ==deferredStopToken)
                    DirectSound.stopIfOwner(deferredStopTag);
                if (stopped) {
                    // Terminal pre-Stop suppression.
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                    }
                    if (alertId.length()>0)
                        ackAlertAsync(app,alertId);
                    continue;
                }
                if (deferredSound) {
                    // Posted, sound deferred/unheard: keep
                    // queued+unacked, dedupe unburned. The
                    // deferred callback settles on play;
                    // expiry re-flushes for a retry.
                    if (normal) normalDeferred=true;
                    synchronized (SHOW_LOCK) {
                        updatePendingEntry(app,a,false,0,-1);
                    }
                    continue;
                }
                if (delivered||hashConfirmed) {
                    long dNow=System.currentTimeMillis();
                    if (alertId.length()>0)
                        deliveredKeys.add("id:"+alertId+"#"+sev);
                    String evId=a.optString("eventId","");
                    if (evId.length()>0)
                        deliveredKeys.add("event:"+evId+"#"+sev);
                    synchronized (SHOW_LOCK) {
                        removePendingEntry(app,a);
                        burnLocalDedupe(app,a,dNow);
                    }
                    if (a.optString("action","")
                            .startsWith("update"))
                        removePendingByEventExcept(app,
                            a.optString("eventId",""),
                            alertId,sev,
                            a.optLong("createdAt",0));
                    shown++;
                    if (normal) normalDelivered=true;
                    recordAlertShown(app,a.optString("body",""),
                        a.optLong("createdAt",0),
                        a.optLong("queuedAt",0),dNow);
                    prefs(app).edit().putLong("diagNotifyAt",
                        dNow).apply();
                    if (alertId.length()>0) {
                        PushReceiver.recordServerAlert(app,
                            alertId,a.optString("key","alert"),
                            entryKeys(a),
                            a.optString("eventId",""),dNow,true);
                        ackAlertAsync(app,alertId);
                    }
                } else {
                    // Undelivered: stays queued. Blocked
                    // retries back off; superseded retries
                    // promptly (another sound owned playback).
                    synchronized (SHOW_LOCK) {
                        if (superseded)
                            updatePendingEntry(app,a,false,0,-1);
                        else {
                            int attempts=a.optInt(
                                "retryAttempts",0);
                            updatePendingEntry(app,a,false,
                                System.currentTimeMillis()
                                    +retryBackoffMs(attempts),
                                attempts+1);
                        }
                    }
                    if (superseded) supersededRetry=true;
                }
            } catch (Throwable ignored) {
            } finally {
                synchronized (SHOW_LOCK) {
                    IN_FLIGHT.remove(entryKey(a));
                }
                if (supersededRetry)
                    flushAsync(app,"superseded-retry");
            }
        }
        return shown;
    }
    // Caller holds SHOW_LOCK. hold=false always (a claimed
    // entry that did not deliver must not re-hold);
    // nextRetryAt/attempts only when attempts>=0.
    static void updatePendingEntry(Context app,JSONObject a,
            boolean hold,long nextRetryAt,int attempts){
        try {
            SharedPreferences pr=prefs(app);
            JSONArray cur=new JSONArray(
                pr.getString("localPending","[]"));
            for (int i=0;i<cur.length();i++) {
                JSONObject x=cur.optJSONObject(i);
                if (samePendingEntry(x,a)) {
                    x.put("hold",hold);
                    if (attempts<0) x.put("nextRetryAt",0);
                    if (attempts>=0) {
                        x.put("nextRetryAt",nextRetryAt);
                        x.put("retryAttempts",attempts);
                    }
                }
            }
            pr.edit().putString("localPending",
                cur.toString()).commit();
        } catch (Exception ignored) {}
    }

    static boolean storeLocal(Context ctx, String title, String body,
            int sev, int nid) {
        return storeLocal(ctx,title,body,sev,nid,false,"");
    }
    static boolean storeLocal(Context ctx, String title, String body,
            int sev, int nid, boolean hold) {
        return storeLocal(ctx,title,body,sev,nid,hold,"");
    }
    // localKeys "key:sev,..." for held dedupe-on-delivery (H6).
    // Returns true only when the entry is queued (or an identical
    // queued copy was upgraded); false on cap-drop/failure so the
    // caller must not burn dedupe for a lost alert.
    static boolean storeLocal(Context ctx, String title, String body,
            int sev, int nid, boolean hold, String localKeys) {
        return storeLocalMeta(ctx,title,body,sev,nid,hold,localKeys,null);
    }
    static boolean storeLocalMeta(Context ctx, String title, String body,
            int sev, int nid, boolean hold, String localKeys,
            WeatherEngine.AlertMeta meta0) {
        synchronized (SHOW_LOCK) {
            try {
                SharedPreferences pr = prefs(ctx);
                JSONArray arr;
                try { arr = new JSONArray(
                    pr.getString("localPending", "[]")); }
                catch (Exception e) { arr = new JSONArray(); }
                // v4.94: prune expired first (full of dead
                // sev3 must not cap-drop a live sev1)
                {
                    JSONArray alive=new JSONArray();
                    long now0=System.currentTimeMillis();
                    for(int i=0;i<arr.length();i++){
                        JSONObject q=arr.optJSONObject(i);
                        if(q!=null&&!pendingExpiredEntry(q,now0))
                            alive.put(q);
                    }
                    arr=alive;
                }
                String hash=WeatherEngine.alertHash(title,body);
                for(int i=0;i<arr.length();i++){
                    JSONObject q=arr.optJSONObject(i);
                    if(q!=null&&hash.equals(WeatherEngine.alertHash(
                        q.optString("title",""),q.optString("body","")))){
                        // Tombstone reuse: this held copy
                        // predates a cancel, but the fresh
                        // check started after it -- a new
                        // episode (e.g. fog again). Refresh
                        // past the tombstone or flush drops
                        // it and the buzz is lost.
                        String mergeEventId=meta0!=null
                                &&meta0.eventId!=null
                                &&meta0.eventId.length()>0
                            ?meta0.eventId
                            :q.optString("eventId","");
                        long cancelledAt=WeatherEngine
                            .cancelledAtOf(ctx,mergeEventId);
                        long incomingCreated=meta0!=null
                                &&meta0.createdAt>0
                            ?meta0.createdAt
                            :System.currentTimeMillis();
                        boolean reuseRefresh=WeatherEngine
                            .tombstoneReuseRefreshPure(
                                entryTime(q),cancelledAt,
                                incomingCreated);
                        // Same alert at higher severity: upgrade
                        // the queued copy instead of dropping it.
                        int oldSevQ=q.optInt("sev",1);
                        if(sev>oldSevQ){
                            q.put("sev",sev);
                            q.put("hold",false);
                            // Expiry from the upgrade time.
                            long upNow=System.currentTimeMillis();
                            q.put("createdAt",upNow);
                            q.put("queuedAt",upNow);
                        }
                        // A non-hold (or sev3) arrival of the
                        // same alert releases a held copy: it
                        // must not stay held for screen-on when
                        // this arrival was allowed to buzz now.
                        if(!hold||sev>=3) q.put("hold",false);
                        if(reuseRefresh){
                            long freshAt=Math.max(
                                System.currentTimeMillis(),
                                Math.max(cancelledAt+1,
                                    incomingCreated));
                            q.put("createdAt",freshAt);
                            q.put("queuedAt",freshAt);
                            q.put("hold",hold&&sev<3);
                            q.put("nextRetryAt",0);
                            q.put("retryAttempts",0);
                        }
                        q.put("localKeys",unionLocalKeys(
                            q.optString("localKeys",""),
                            localKeys));
                        q.put("guardCsv",
                            WeatherEngine.guardUnionPure(
                                entryGuardCsv(q),localKeys,
                                meta0==null?"":meta0.keysCsv,
                                meta0==null?"":meta0.guardCsv,
                                meta0==null?""
                                    :meta0.scopeKind));
                        if(meta0!=null){
                            WeatherEngine.AlertMeta merged=
                                mergeMetaValues(
                                    q.optString("hazard",""),
                                    q.optLong("expiresAt",0),
                                    q.optBoolean("nonNormal",false),
                                    meta0.explicitHazard,
                                    meta0.explicitExpiresAt,meta0);
                            q.put("hazard",merged.hazard);
                            q.put("expiresAt",merged.expiresAt);
                            q.put("nonNormal",merged.nonNormal);
                            // Conditional: empty incoming
                            // never blanks stored identity.
                            if(meta0.eventId!=null
                                    &&meta0.eventId.length()>0)
                                q.put("eventId",meta0.eventId);
                            q.put("keys",unionKeysCsv(
                                entryKeys(q),
                                meta0.keysCsv));
                            q.put("action",WeatherEngine
                                .mergeActionPure(
                                    q.optString("action",""),
                                    meta0.action,oldSevQ,sev));
                            if(reuseRefresh
                                    &&q.optLong("expiresAt",0)
                                        <=System
                                            .currentTimeMillis())
                                q.put("expiresAt",
                                    meta0.expiresAt>System
                                            .currentTimeMillis()
                                        ?meta0.expiresAt
                                        :System.currentTimeMillis()
                                            +WeatherEngine
                                                .hazardExpiryMs(
                                                    q.optString(
                                                        "hazard",""),
                                                    sev));
                            if(meta0.placeId!=null
                                    &&meta0.placeId.length()>0)
                                q.put("placeId",meta0.placeId);
                            if(meta0.prevAlertId!=null
                                    &&meta0.prevAlertId.length()>0)
                                q.put("prevAlertId",
                                    meta0.prevAlertId);
                            if(meta0.scopeKind!=null
                                    &&meta0.scopeKind.length()>0)
                                q.put("scopeKind",
                                    meta0.scopeKind);
                        }
                        pr.edit().putString("localPending",
                            arr.toString()).commit();
                        return true;
                    }
                }
                JSONObject a = new JSONObject();
                a.put("title", title); a.put("body", body);
                a.put("sev", sev); a.put("nid", nid);
                long now = System.currentTimeMillis();
                WeatherEngine.AlertMeta meta=
                    WeatherEngine.resolveMeta(meta0,title,body,sev,
                        meta0!=null&&meta0.createdAt>0
                            ?meta0.createdAt:now,null);
                if(meta.expiresAt<=now) return false;
                a.put("createdAt", meta.createdAt);
                a.put("hazard",meta.hazard);
                a.put("expiresAt",meta.expiresAt);
                a.put("nonNormal",meta.nonNormal);
                a.put("queuedAt", now);
                a.put("eventId",meta.eventId);
                a.put("keys",meta.keysCsv);
                a.put("action",meta.action);
                a.put("placeId",meta.placeId);
                a.put("prevAlertId",meta.prevAlertId);
                a.put("scopeKind",meta.scopeKind);
                a.put("guardCsv",
                    WeatherEngine.guardUnionPure(
                        meta.keysCsv,"",localKeys,
                        meta.guardCsv,meta.scopeKind));
                a.put("hold", hold&&sev<3);
                if(localKeys!=null&&localKeys.length()>0)
                    a.put("localKeys",localKeys);
                if(!makeRoom(ctx,arr,sev)) return false;
                arr.put(a);
                pr.edit().putString("localPending",
                    arr.toString()).commit();
                return true;
            } catch (Exception ignored) { return false; }
        }
    }

    // Test page: ask server to create a pending alert with NO
    // push, so only the app-open flush can deliver it.
    public static void createTestPendingAsync(final Context ctx,
            final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        // Confirmation gate: status must show Creating/wait
        // BEFORE any remove+lock, then Created time+id. The
        // v3.54 race was removing before the POST finished.
        prefs(app).edit()
            .putString("pendingTestResult", "Creating... wait")
            .apply();
        new Thread(new Runnable() { public void run() {
            String resp = postJson(app, PENDING_TEST_URL, "{}");
            String result = "failed: server unreachable or APP_SECRET not set (Safe > Server)";
            long at = System.currentTimeMillis();
            if (resp != null) {
                try {
                    JSONObject o = new JSONObject(resp);
                    at = o.optLong("createdAt", at);
                    String id = o.optString("alertId", "");
                    result = "Created " + new java.text.SimpleDateFormat(
                        "HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date(at))
                        + (id.length() > 0 ? " id " + id : "")
                        + " - now remove + lock";
                } catch (Exception e) {
                    result = "created on server, no push sent";
                }
            }
            prefs(app).edit()
                .putLong("pendingTestAt", at)
                .putString("pendingTestResult", result)
                .apply();
            if (onDone != null) {
                try { onDone.run(); } catch (Exception ignored) {}
            }
        }}).start();
    }

    // Delayed pending test (v3.58): server creates the pending
    // alert 2 minutes after tap, NO push. Remove+lock first,
    // pending is created while locked, unlock = proof.
    public static void createDelayedTestPendingAsync(final Context ctx,
            final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        prefs(app).edit()
            .putString("pendingDelayedResult", "Scheduling... wait")
            .apply();
        new Thread(new Runnable() { public void run() {
            String resp = postJson(app, PENDING_DELAYED_URL, "{}");
            String result = "failed: server unreachable or APP_SECRET not set (Safe > Server)";
            long at = 0;
            if (resp != null) {
                try {
                    JSONObject o = new JSONObject(resp);
                    at = o.optLong("scheduledAt", 0);
                    String id = o.optString("alertId", "");
                    result = "Scheduled "
                        + new java.text.SimpleDateFormat("HH:mm:ss",
                            java.util.Locale.US).format(new java.util.Date(at))
                        + (id.length() > 0 ? " id " + id : "")
                        + " - now remove + lock, unlock after that time";
                } catch (Exception e) {
                    result = "scheduled on server, no push sent";
                }
            }
            prefs(app).edit()
                .putLong("pendingDelayedAt", at)
                .putString("pendingDelayedResult", result)
                .apply();
            if (onDone != null) {
                try { onDone.run(); } catch (Exception ignored) {}
            }
        }}).start();
    }

    static String statusText(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("Pending flush: ")
          .append(pr.getString("pendingFlushResult", "not yet"));
        long at = pr.getLong("pendingFlushAt", 0);
        if (at > 0) sb.append(" (")
            .append(new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date(at)))
            .append(")");
        sb.append("\nScreen-on catch-up: ");
        long so = pr.getLong("screenOnAt", 0);
        long cu = pr.getLong("catchUpDoneAt", 0);
        if (so == 0) sb.append("no screen-on seen yet");
        else sb.append("screen on ")
            .append(new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date(so)))
            .append(cu >= so ? ", catch-up check done"
                             : ", pending flushed, check fresh/debounced");
        long sd = pr.getLong("screenInstantDelayMs", -1);
        if (sd >= 0) sb.append("\nScreen-on instant: local ")
          .append(pr.getInt("screenInstantLocalShown", 0))
          .append(" shown in ").append(sd).append("ms");
        // v3.85 FCM delivery mapa: last push latency on phone.
        long fcmLat = pr.getLong("fcmLastLatencyMs", -1);
        if (fcmLat >= 0) sb.append("\nFCM delivery: last alert arrived in ")
          .append(fcmLat < 1000 ? fcmLat + "ms"
              : (fcmLat / 1000) + "s")
          .append(" (").append(pr.getString("fcmLastAlertKey", "alert"))
          .append(")");
        try {
            JSONArray q = new JSONArray(
                pr.getString("localPending", "[]"));
            sb.append("\nLocal queue: ").append(q.length())
              .append(" waiting (screen-on instant)");
        } catch (Exception ignored) {}
        long pf = pr.getLong("prefetchAt", 0);
        if (pf > 0) sb.append("\nPrefetch: ")
            .append(pr.getString("prefetchResult", ""))
            .append(" (").append(new java.text.SimpleDateFormat(
                "HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date(pf))).append(")");
        long dfs = pr.getLong("diagFetchStartAt", 0);
        long dfe = pr.getLong("diagFetchEndAt", 0);
        long dn = pr.getLong("diagNotifyAt", 0);
        long own = pr.getLong("listenerOwnNotifAt", 0);
        java.text.SimpleDateFormat tf =
            new java.text.SimpleDateFormat("HH:mm:ss",
                java.util.Locale.US);
        sb.append("\nDiagnostics: screenOn ")
          .append(so > 0 ? tf.format(new java.util.Date(so)) : "-")
          .append(", fetch ")
          .append(dfs > 0 ? tf.format(new java.util.Date(dfs)) : "-")
          .append("->")
          .append(dfe > 0 ? tf.format(new java.util.Date(dfe)) : "-")
          .append(", notify ")
          .append(dn > 0 ? tf.format(new java.util.Date(dn)) : "-")
          .append(", listenerOwn ")
          .append(own > 0 ? tf.format(new java.util.Date(own)) : "-");
        sb.append("\nScreen-off sound: ")
          .append(screenOffSoundOn(ctx) ? "ON" : "OFF");
        sb.append("\n").append(DirectSound.statusLine(ctx));
        sb.append("\nLast fetch error: ").append(pr.getString("lastFetchError","none"));
        sb.append("\nTest pending: ")
          .append(pr.getString("pendingTestResult", "not created"));
        sb.append("\nDelayed pending: ")
          .append(pr.getString("pendingDelayedResult", "not scheduled"));
        String hist = pr.getString("pendingFlushHistory", "");
        if (hist.length() > 0)
            sb.append("\nFlush history:\n").append(hist);
        return sb.toString();
    }
}
