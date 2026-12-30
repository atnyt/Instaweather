package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// v3.87 outage state machine (app side). Four states:
//   NORMAL     server primary; app background full check is a
//              slow shadow (calm 15 min) to save quota/battery.
//   SUSPECT    first server failure seen; app checks at full
//              speed (overlap is safe, a gap is dangerous).
//   BACKUP     server confirmed down (3 spaced failures with
//              internet proven via a non-Cloudflare endpoint,
//              stale-health answers, or a watchdog push): app
//              is primary, full speed, BMD CAP poll runs here
//              only. No 20-minute expiry any more: BACKUP ends
//              only on proven recovery, never on a timer.
//   RECOVERING server healthy again; outage journal is sent
//              via /sync and NORMAL resumes only after the
//              server acks that journal epoch (empty journal +
//              ok sync is the one shortcut: nothing to lose).
// Epoch identifies one outage episode (incremented when an
// episode starts, kept through BACKUP/RECOVERING flaps) so the
// server can dedupe journal resends by epoch + entry id.
// Min dwell 5 min in BACKUP + flap lock: re-entering BACKUP
// soon after leaving it extends the dwell, so a flapping
// server cannot bounce the app between primary/backup.
// Simulate hooks (Test page) move the state machine only:
// no fake emergency, no notification, no sound. While a
// simulation is active real probe results are ignored (the
// real server is up, so they would end the test at once);
// it expires by itself after 30 min.
public class Outage {
    static final int NORMAL = 0;
    static final int SUSPECT = 1;
    static final int BACKUP = 2;
    static final int RECOVERING = 3;

    static final long MIN_DWELL_MS = 5 * 60 * 1000L;
    static final long FLAP_WINDOW_MS = 15 * 60 * 1000L;
    static final long FAIL_MIN_GAP_MS = 25 * 1000L;
    static final long FAIL_SPAN_MS = 85 * 1000L;
    static final int FAILS_TO_BACKUP = 3;
    static final int HEALTHY_TO_LEAVE = 2;
    static final long SIM_MAX_MS = 30 * 60 * 1000L;
    static final long BMD_POLL_MS = 15 * 60 * 1000L;
    static final int JOURNAL_CAP = 100;
    private static final Object LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicBoolean
        BMD_RUNNING = new java.util.concurrent.atomic.AtomicBoolean(false);

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(
            WeatherEngine.PREFS, Context.MODE_PRIVATE);
    }

    static String stateName(int s) {
        return s == SUSPECT ? "SUSPECT" : s == BACKUP ? "BACKUP"
            : s == RECOVERING ? "RECOVERING" : "NORMAL";
    }

    static int state(Context ctx) {
        int s = prefs(ctx).getInt("outageState", NORMAL);
        return s < NORMAL || s > RECOVERING ? NORMAL : s;
    }

    static long epoch(Context ctx) {
        return prefs(ctx).getLong("outageEpoch", 0);
    }

    // Legacy serverDown meaning, no TTL: BACKUP or RECOVERING
    // (app still primary until the journal is acked).
    static boolean isBackup(Context ctx) {
        int s = state(ctx);
        return s == BACKUP || s == RECOVERING;
    }

    static boolean fullSpeed(Context ctx) {
        return state(ctx) != NORMAL;
    }

    static boolean simulated(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        return pr.getBoolean("outageSimulated", false)
            && System.currentTimeMillis()
                - pr.getLong("outageSimAt", 0) < SIM_MAX_MS;
    }

    // ---- Pure decisions (unit-testable) ----

    // NORMAL shadow cadence: calm 15 min, risk1 5 min,
    // risk2 3 min. Low battery stretches risk steps only;
    // calm stays 15 (a longer calm gap is the dangerous side).
    static long shadowIntervalMs(int risk, boolean lowBattery) {
        if (risk >= 2) return lowBattery ? 5 * 60 * 1000L : 3 * 60 * 1000L;
        if (risk == 1) return lowBattery ? 10 * 60 * 1000L : 5 * 60 * 1000L;
        return 15 * 60 * 1000L;
    }

    // Full background check allowed? Foreground, emergency and
    // every non-NORMAL state are never gated. In NORMAL the
    // server is primary (dual/route included via /sync); only
    // when that sync is stale AND dual/route is active does the
    // app still check them locally at full speed.
    static boolean bgCheckAllowedPure(int state, boolean background,
            boolean emergencyOpen, int risk, boolean lowBattery,
            long lastCheck, long now, boolean syncStale,
            boolean dualOrRouteActive) {
        if (!background || emergencyOpen || state != NORMAL)
            return true;
        if (syncStale && dualOrRouteActive) return true;
        if (lastCheck <= 0) return true;
        return now - lastCheck >= shadowIntervalMs(risk, lowBattery);
    }

    // BACKUP confirmation: enough spaced failures, spanning
    // long enough, with internet proven (a stale-health answer
    // itself proves internet; unreachable needs the separate
    // non-Cloudflare proof).
    static boolean backupConfirmedPure(int failStreak,
            long firstFailAt, long now, boolean internetOk) {
        return internetOk && failStreak >= FAILS_TO_BACKUP
            && firstFailAt > 0 && now - firstFailAt >= FAIL_SPAN_MS;
    }

    // Dwell before BACKUP may leave: 5 min, +5 per recent flap,
    // capped at 20 min.
    static long dwellMsPure(int flapCount) {
        long d = MIN_DWELL_MS + Math.max(0, flapCount) * MIN_DWELL_MS;
        return Math.min(d, 20 * 60 * 1000L);
    }

    static boolean dwellOkPure(long backupSince, long now,
            int flapCount) {
        return backupSince > 0
            && now - backupSince >= dwellMsPure(flapCount);
    }

    // ---- Journal ----

    static JSONArray journal(Context ctx) {
        try {
            return new JSONArray(
                prefs(ctx).getString("outageJournal", "[]"));
        } catch (Exception e) { return new JSONArray(); }
    }

    static int journalCount(Context ctx) {
        return journal(ctx).length();
    }

    // Entries the server must ack before NORMAL: real outage
    // content. State/simulate-only journals (a Test simulate
    // with no alerts) may close on an ok sync alone.
    static boolean journalNeedsAck(Context ctx) {
        JSONArray arr = journal(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String k = o.optString("kind", "");
            if (k.equals("alert") || k.equals("bmd")
                    || k.equals("quota") || k.equals("place")
                    || k.equals("route"))
                return true;
        }
        return false;
    }

    // Record one journal entry. Only during an episode
    // (state != NORMAL); ids are epoch-seq so a resend after a
    // lost ack dedupes on the server. Never throws, never
    // stores secrets (keys/sev/place names only, no token).
    static void journalAdd(Context ctx, String kind, String key,
            int sev, String eventId, String detail) {
        synchronized (LOCK) {
            try {
                if (state(ctx) == NORMAL) return;
                SharedPreferences pr = prefs(ctx);
                long ep = pr.getLong("outageEpoch", 0);
                long seq = pr.getLong("outageJournalSeq", 0) + 1;
                JSONArray arr = journal(ctx);
                JSONObject o = new JSONObject();
                o.put("id", ep + "-" + seq);
                o.put("epoch", ep);
                o.put("ts", System.currentTimeMillis());
                o.put("kind", kind == null ? "" : kind);
                if (key != null && key.length() > 0) o.put("key", key);
                if (sev > 0) o.put("sev", sev);
                if (eventId != null && eventId.length() > 0)
                    o.put("eventId", eventId);
                if (detail != null && detail.length() > 0)
                    o.put("detail", detail.length() > 300
                        ? detail.substring(0, 300) : detail);
                arr.put(o);
                // Cap drops oldest NON-ack-needed entries
                // (state/simulate) first. Ack-needed entries
                // (alert/bmd/quota/place/route) are never
                // dropped for the cap; the journal may exceed
                // it until the server acks them.
                while (arr.length() > JOURNAL_CAP) {
                    int drop = -1;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject x = arr.optJSONObject(i);
                        String k = x == null ? ""
                            : x.optString("kind", "");
                        if (!k.equals("alert") && !k.equals("bmd")
                                && !k.equals("quota")
                                && !k.equals("place")
                                && !k.equals("route")) {
                            drop = i; break;
                        }
                    }
                    if (drop < 0) break; // all ack-needed: keep
                    arr.remove(drop);
                }
                pr.edit().putString("outageJournal", arr.toString())
                    .putLong("outageJournalSeq", seq).commit();
            } catch (Exception ignored) {}
        }
    }

    static void journalQuotaSnapshot(Context ctx, String when) {
        try {
            StringBuilder sb = new StringBuilder(when);
            String[] names = {"openmeteo", "rainbow", "weatherapi",
                "openweather", "google", "xweather", "rainviewer"};
            for (String n : names)
                sb.append(' ').append(n).append('=')
                    .append(WeatherEngine.ledgerUsed(ctx, n));
            journalAdd(ctx, "quota", "", 0, "", sb.toString());
        } catch (Exception ignored) {}
    }

    private static void journalClear(Context ctx) {
        prefs(ctx).edit().putString("outageJournal", "[]").commit();
    }

    // Delete only the entries included in the last sync
    // snapshot (ids recorded by syncBodyFull). Entries added
    // while that POST was in flight, or retained because the
    // body was full, survive for the next sync. Caller holds
    // LOCK. Returns true if ack-needed entries remain.
    private static boolean journalAckSentLocked(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        String sent = pr.getString("journalSentIds", "");
        long sentAt = pr.getLong("journalSentAt", 0);
        java.util.Set<String> ids =
            new java.util.HashSet<>(java.util.Arrays.asList(
                sent.split(",")));
        JSONArray arr = journal(ctx);
        JSONArray keep = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "");
            boolean wasSent = id.length() > 0
                ? ids.contains(id)
                : sentAt > 0 && o.optLong("ts", 0) <= sentAt;
            if (!wasSent) keep.put(o);
        }
        pr.edit().putString("outageJournal", keep.toString())
            .remove("journalSentIds").remove("journalSentAt")
            .commit();
        return journalNeedsAck(ctx);
    }

    // ---- Transitions ----

    // Caller holds LOCK. Records state/epoch/reason + legacy
    // serverDown flag so older readers stay truthful.
    private static void transitionLocked(Context ctx, int to,
            String reason, long now) {
        SharedPreferences pr = prefs(ctx);
        int from = state(ctx);
        if (from == to) {
            pr.edit().putString("outageLastReason", reason).apply();
            return;
        }
        SharedPreferences.Editor ed = pr.edit();
        ed.putInt("outageState", to)
            .putLong("outageStateSince", now)
            .putLong("outageLastTransitionAt", now)
            .putString("outageLastReason", reason)
            .putLong("outageTransitionSeq",
                pr.getLong("outageTransitionSeq", 0) + 1);
        if (to == BACKUP) {
            ed.putLong("outageBackupSince", now)
                .putBoolean("serverDown", true)
                .putLong("serverDownAt", now)
                .putString("serverDownSource", reason)
                .putLong("bmdAppPollAt", 0); // BMD due at once
            long leftBackup = pr.getLong("outageLeftBackupAt", 0);
            if (leftBackup > 0 && now - leftBackup < FLAP_WINDOW_MS)
                ed.putInt("outageFlapCount",
                    pr.getInt("outageFlapCount", 0) + 1);
            else ed.putInt("outageFlapCount", 0);
        }
        if (from == BACKUP && to != BACKUP)
            ed.putLong("outageLeftBackupAt", now);
        if (to == NORMAL || to == SUSPECT) {
            ed.putBoolean("serverDown", false)
                .putLong("alwaysOnServerUntil", 0);
        }
        ed.apply();
        // Journal after the state write so the entry is kept
        // (journalAdd drops entries in NORMAL: the closing
        // transition is acked/discarded with the journal).
        journalAdd(ctx, "state", stateName(from) + "->"
            + stateName(to), 0, "", reason);
    }

    private static void startEpisodeLocked(Context ctx, long now) {
        SharedPreferences pr = prefs(ctx);
        pr.edit().putLong("outageEpoch",
                pr.getLong("outageEpoch", 0) + 1)
            .putInt("outageFlapCount", 0)
            .putLong("outageLeftBackupAt", 0).apply();
    }

    // One probe result from ServerWatch. result: PROBE_* code;
    // internetOk: proven via non-Cloudflare endpoint (or the
    // stale answer itself). Returns the state after.
    static int onProbe(Context ctx, int result, boolean internetOk,
            String source) {
        boolean wantSync = false;
        boolean wantBmd = false;
        int after;
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            SharedPreferences pr = prefs(ctx);
            if (simulated(ctx)) return state(ctx);
            if (pr.getBoolean("outageSimulated", false))
                pr.edit().putBoolean("outageSimulated", false).apply();
            int st = state(ctx);
            if (result == ServerWatch.PROBE_NO_NET) {
                // Phone has no validated internet: proves
                // nothing about the server. No streak change,
                // no recovery, no new episode.
                pr.edit().putString("outageLastReason",
                    "no validated internet (" + source + ")").apply();
                return st;
            }
            if (result == ServerWatch.PROBE_HEALTHY) {
                long lastCounted = pr.getLong("outageHealthyAt", 0);
                int streak = pr.getInt("outageHealthyStreak", 0);
                if (streak == 0 || now - lastCounted >= FAIL_MIN_GAP_MS) {
                    streak++;
                    pr.edit().putInt("outageHealthyStreak", streak)
                        .putLong("outageHealthyAt", now)
                        .putInt("outageFailStreak", 0)
                        .putLong("outageFirstFailAt", 0).apply();
                }
                if (st == SUSPECT && streak >= HEALTHY_TO_LEAVE) {
                    transitionLocked(ctx, NORMAL,
                        "healthy x" + streak + " (" + source + ")", now);
                    journalClear(ctx); // false alarm, no episode
                } else if (st == BACKUP
                        && streak >= HEALTHY_TO_LEAVE
                        && dwellOkPure(pr.getLong("outageBackupSince", 0),
                            now, pr.getInt("outageFlapCount", 0))) {
                    transitionLocked(ctx, RECOVERING,
                        "healthy x" + streak + " (" + source + ")", now);
                    journalQuotaSnapshot(ctx, "recovering");
                    wantSync = true;
                } else if (st == RECOVERING) {
                    wantSync = true; // journal ack retry
                }
            } else { // STALE / UNREACHABLE / UNKNOWN_BODY = failure
                long lastCounted = pr.getLong("outageFailAt", 0);
                int streak = pr.getInt("outageFailStreak", 0);
                long first = pr.getLong("outageFirstFailAt", 0);
                // Only proven-internet failures count toward
                // the streak (and reset the healthy streak):
                // unproven failures prove nothing about the
                // server, and counting them let one later
                // proven failure confirm BACKUP instantly on
                // a streak built while the phone was offline.
                if (internetOk && (streak == 0
                        || now - lastCounted >= FAIL_MIN_GAP_MS)) {
                    if (streak == 0) first = now;
                    streak++;
                    pr.edit().putInt("outageFailStreak", streak)
                        .putLong("outageFailAt", now)
                        .putLong("outageFirstFailAt", first)
                        .putInt("outageHealthyStreak", 0).apply();
                }
                String why = (result == ServerWatch.PROBE_STALE
                        ? "server stale" : "server unreachable")
                    + " fail " + streak + " (" + source + ")"
                    + (internetOk ? ", internet ok"
                        : ", internet unproven");
                if (st == NORMAL) {
                    startEpisodeLocked(ctx, now);
                    transitionLocked(ctx, SUSPECT, why, now);
                } else if (st == SUSPECT) {
                    if (backupConfirmedPure(streak, first, now,
                            internetOk)) {
                        transitionLocked(ctx, BACKUP, why, now);
                        journalQuotaSnapshot(ctx, "backup-start");
                        wantBmd = true;
                    } else {
                        pr.edit().putString("outageLastReason", why)
                            .apply();
                    }
                } else if (st == RECOVERING) {
                    // One transient/unknown probe must not flap
                    // recovery back to BACKUP: require the same
                    // spaced-failure confirmation as SUSPECT.
                    if (backupConfirmedPure(streak, first, now,
                            internetOk)) {
                        transitionLocked(ctx, BACKUP,
                            "recovery failed: " + why, now);
                        wantBmd = true;
                    } else {
                        pr.edit().putString("outageLastReason",
                            "recovering, probe fail " + streak
                            + " (" + source + ")").apply();
                    }
                } else {
                    pr.edit().putString("outageLastReason", why).apply();
                }
            }
            after = state(ctx);
        }
        if (wantSync) maybeRecoverSync(ctx);
        if (wantBmd) maybeBmdPoll(ctx);
        return after;
    }

    // Watchdog push says the server is down: trusted, straight
    // to BACKUP (same epoch if an episode is already running).
    static void onWatchdogDown(Context ctx, String source) {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            // A real watchdog push during a simulation makes
            // this a REAL episode: end the simulation so real
            // probes count again and simulate-up cannot close
            // it. State/journal/epoch carry over unchanged.
            if (prefs(ctx).getBoolean("outageSimulated", false))
                prefs(ctx).edit()
                    .putBoolean("outageSimulated", false).apply();
            int st = state(ctx);
            if (st == NORMAL) startEpisodeLocked(ctx, now);
            if (st != BACKUP)
                transitionLocked(ctx, BACKUP,
                    "watchdog push (" + source + ")", now);
            else prefs(ctx).edit()
                .putString("outageLastReason",
                    "watchdog push (" + source + ")").apply();
        }
        maybeBmdPoll(ctx);
    }

    // Journal ack from a /sync response. NORMAL only after the
    // server acked this epoch's journal; empty journal + ok
    // sync also closes (nothing was recorded to lose).
    static void onSyncResult(Context ctx, boolean syncOk,
            long ackEpoch) {
        boolean resync = false;
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            int st = state(ctx);
            if (!syncOk) return;
            if (st == RECOVERING
                    && (ackEpoch == epoch(ctx)
                        || !journalNeedsAck(ctx))) {
                // Ack covers only the sent snapshot. If newer
                // or retained entries still need ack, stay in
                // RECOVERING and sync again instead of losing
                // them to a whole-journal clear.
                boolean remain = ackEpoch == epoch(ctx)
                    && journalAckSentLocked(ctx);
                if (remain) {
                    prefs(ctx).edit().putString("outageLastReason",
                        "journal partly acked, resyncing").apply();
                    resync = true;
                } else {
                    transitionLocked(ctx, NORMAL,
                        ackEpoch == epoch(ctx)
                            ? "journal acked epoch " + ackEpoch
                            : "recovered, no journal ack needed",
                        now);
                    journalClear(ctx);
                    prefs(ctx).edit()
                        .putInt("outageFailStreak", 0)
                        .putInt("outageHealthyStreak", 0)
                        .putBoolean("outageSimulated", false)
                        .apply();
                }
            } else if ((st == NORMAL || st == SUSPECT)
                    && ackEpoch == epoch(ctx) && ackEpoch > 0) {
                journalAckSentLocked(ctx); // late ack
            }
        }
        if (resync) {
            prefs(ctx).edit().putLong("outageRecoverSyncAt", 0)
                .apply();
            maybeRecoverSync(ctx);
        }
    }

    // RECOVERING sync retry, throttled so probe ticks cannot
    // spam /sync; syncAsync coalesces on top of this.
    static void maybeRecoverSync(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long now = System.currentTimeMillis();
        if (state(ctx) != RECOVERING) return;
        if (now - pr.getLong("outageRecoverSyncAt", 0) < 45 * 1000L)
            return;
        pr.edit().putLong("outageRecoverSyncAt", now).apply();
        PushReceiver.syncAsync(ctx, true, false);
    }

    // ---- Simulate hooks (Test page, state only) ----
    // A simulation must never touch a REAL episode: starting
    // one during SUSPECT/BACKUP/RECOVERING would ignore real
    // probes for 30 min and simulate-up would then waive the
    // dwell and close the real journal early. Likewise
    // simulate-up with no live simulation must not force a
    // real BACKUP into RECOVERING. Both refuse instead.
    static boolean simulateDownAllowedPure(int state,
            boolean simulated) {
        return state == NORMAL && !simulated;
    }
    static boolean simulateUpAllowedPure(int state,
            boolean simulated) {
        return simulated && (state == BACKUP || state == SUSPECT);
    }

    static String simulateDown(Context ctx) {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (!simulateDownAllowedPure(state(ctx),
                    simulated(ctx))) {
                prefs(ctx).edit().putString("outageLastReason",
                    "simulate down refused: real episode "
                    + stateName(state(ctx)) + " active").apply();
                return statusLine(ctx);
            }
            startEpisodeLocked(ctx, now);
            prefs(ctx).edit().putBoolean("outageSimulated", true)
                .putLong("outageSimAt", now).apply();
            transitionLocked(ctx, BACKUP, "simulated down (test)", now);
            journalAdd(ctx, "simulate", "down", 0, "",
                "Test page simulate, no fake emergency sent");
        }
        // Simulate is state-only: NO BMD poll, NO real alert.
        return statusLine(ctx);
    }

    static String simulateUp(Context ctx) {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (!simulateUpAllowedPure(state(ctx),
                    simulated(ctx))) {
                // No live simulation (never started, or the
                // 30-min window expired and real probes own
                // the state again): probe only, never force
                // a real episode toward recovery.
                prefs(ctx).edit().putString("outageLastReason",
                    "simulate up refused: no live simulation, "
                    + stateName(state(ctx)) + " unchanged").apply();
            } else {
                prefs(ctx).edit()
                    .putBoolean("outageSimulated", false)
                    .putLong("outageRecoverSyncAt", 0).apply();
                // Simulated recovery still walks the real path:
                // RECOVERING -> journal sync -> ack -> NORMAL.
                // Dwell is waived only for the simulation exit.
                transitionLocked(ctx, RECOVERING,
                    "simulated up (test)", now);
                journalAdd(ctx, "simulate", "up", 0, "",
                    "Test page simulate up");
            }
        }
        maybeRecoverSync(ctx);
        ServerWatch.maybeProbeAsync(ctx, "simulate-up", true);
        return statusLine(ctx);
    }

    // ---- Diagnostics ----

    static String statusLine(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        long since = pr.getLong("outageStateSince", 0);
        java.text.SimpleDateFormat tf = new java.text.SimpleDateFormat(
            "HH:mm:ss", Locale.US);
        StringBuilder sb = new StringBuilder();
        sb.append("Outage state: ").append(stateName(state(ctx)))
            .append(" epoch ").append(epoch(ctx));
        if (since > 0) sb.append(" since ")
            .append(tf.format(new java.util.Date(since)));
        sb.append(", reason: ")
            .append(pr.getString("outageLastReason", "-"));
        sb.append("\nJournal: ").append(journalCount(ctx))
            .append(" entries, fails ")
            .append(pr.getInt("outageFailStreak", 0))
            .append(", healthy ")
            .append(pr.getInt("outageHealthyStreak", 0))
            .append(", flaps ").append(pr.getInt("outageFlapCount", 0))
            .append(simulated(ctx) ? ", SIMULATED" : "");
        long bmdAt = pr.getLong("bmdAppPollAt", 0);
        sb.append("\nBMD CAP (app, BACKUP only): ")
            .append(pr.getString("bmdAppStatus", "not polled"));
        if (bmdAt > 0) sb.append(" at ")
            .append(tf.format(new java.util.Date(bmdAt)));
        return sb.toString();
    }

    // ---- BMD CAP poll, BACKUP only ----

    static void maybeBmdPoll(final Context ctx) {
        if (state(ctx) != BACKUP) return;
        if (simulated(ctx)) return; // test simulate: no BMD poll/alert
        SharedPreferences pr = prefs(ctx);
        long now = System.currentTimeMillis();
        if (now - pr.getLong("bmdAppPollAt", 0) < BMD_POLL_MS) return;
        if (!BMD_RUNNING.compareAndSet(false, true)) return;
        final Context app = ctx.getApplicationContext();
        pr.edit().putLong("bmdAppPollAt", now).apply();
        new Thread(new Runnable() { public void run() {
            try { pollBmdCap(app); }
            catch (Throwable ignored) {}
            finally { BMD_RUNNING.set(false); }
        }}).start();
    }

    private static String httpGet(String url, int maxBytes)
            throws Exception {
        HttpURLConnection con = (HttpURLConnection)
            new URL(url).openConnection();
        try {
            con.setConnectTimeout(6000);
            con.setReadTimeout(10000);
            con.setRequestProperty("User-Agent",
                "Instaweather (personal weather app)");
            if (con.getResponseCode() != 200)
                throw new Exception("http " + con.getResponseCode());
            BufferedReader r = new BufferedReader(
                new InputStreamReader(con.getInputStream(), "UTF-8"));
            try {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int n;
                long deadline = System.currentTimeMillis() + 20000;
                while ((n = r.read(buf)) > 0) {
                    sb.append(buf, 0, n);
                    if (sb.length() > maxBytes)
                        throw new Exception("too large");
                    if (System.currentTimeMillis() > deadline)
                        throw new Exception("timed out");
                }
                return sb.toString();
            } finally { try { r.close(); } catch (Exception ignored) {} }
        } finally { con.disconnect(); }
    }

    static String xmlTag(String xml, String tag) {
        Matcher m = Pattern.compile("<(?:cap:)?" + tag
            + "(?:\\s[^>]*)?>([\\s\\S]*?)</(?:cap:)?" + tag + ">")
            .matcher(xml);
        return m.find() ? xmlUnescape(m.group(1).trim()) : "";
    }

    static java.util.List<String> xmlTags(String xml, String tag) {
        java.util.List<String> out = new java.util.ArrayList<>();
        Matcher m = Pattern.compile("<(?:cap:)?" + tag
            + "(?:\\s[^>]*)?>([\\s\\S]*?)</(?:cap:)?" + tag + ">")
            .matcher(xml);
        while (m.find()) out.add(xmlUnescape(m.group(1).trim()));
        return out;
    }

    static String xmlUnescape(String t) {
        return t.replaceAll("<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>", "$1")
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&amp;", "&");
    }

    static int bmdSev(String severity) {
        String v = severity == null ? ""
            : severity.toLowerCase(Locale.US);
        if (v.equals("extreme") || v.equals("severe")) return 3;
        if (v.equals("moderate")) return 2;
        return 1;
    }

    static boolean pointInPolygon(double lat, double lon,
            String poly) {
        if (poly == null) return false;
        String[] parts = poly.trim().split("\\s+");
        java.util.List<double[]> pts = new java.util.ArrayList<>();
        for (String p : parts) {
            String[] ll = p.split(",");
            if (ll.length != 2) continue;
            try {
                pts.add(new double[]{Double.parseDouble(ll[0]),
                    Double.parseDouble(ll[1])});
            } catch (Exception ignored) {}
        }
        if (pts.size() < 3) return false;
        boolean inside = false;
        for (int i = 0, j = pts.size() - 1; i < pts.size(); j = i++) {
            double yi = pts.get(i)[0], xi = pts.get(i)[1];
            double yj = pts.get(j)[0], xj = pts.get(j)[1];
            if ((yi > lat) != (yj > lat)
                    && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi)
                inside = !inside;
        }
        return inside;
    }

    static long parseCapTime(String s) {
        if (s == null || s.length() == 0) return 0;
        String[] fmts = {"yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "EEE, dd MMM yyyy HH:mm:ss Z"};
        for (String f : fmts) {
            try {
                java.text.SimpleDateFormat df =
                    new java.text.SimpleDateFormat(f, Locale.US);
                return df.parse(s.trim()).getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    static String[] validateBmdCapPure(String xml, double[][] points,
            long now) {
        return validateBmdCapPure(xml, points, null, now);
    }
    // Pure validator mirroring the server rules. points: saved
    // place + dual + route {lat,lon} rows (may be empty);
    // placeNames: the same places' names for areaDesc matching
    // (no hardcoded district: relevance follows the saved
    // place). Returns {ok, sev, headline, instruction},
    // {future, onsetMs} for a not-yet-started warning, or {why}.
    static String[] validateBmdCapPure(String xml, double[][] points,
            String[] placeNames, long now) {
        String sender = xmlTag(xml, "sender").toLowerCase(Locale.US);
        String senderName = xmlTag(xml, "senderName");
        if (!sender.endsWith("@bmd.gov.bd")
                && !senderName.toLowerCase(Locale.US).contains(
                    "bangladesh meteorological department"))
            return new String[]{"sender"};
        if (!"Actual".equals(xmlTag(xml, "status")))
            return new String[]{"status"};
        String msgType = xmlTag(xml, "msgType");
        if (!"Alert".equals(msgType) && !"Update".equals(msgType))
            return new String[]{"msgType"};
        // v4.13 multi-info mirror of the server: evaluate each
        // <info> block, highest severity wins, English on tie.
        java.util.List<String> infos = xmlTags(xml, "info");
        if (infos.isEmpty()) infos.add(xml);
        String[] best = null;
        int bestSev = -1, bestEn = -1;
        long earliestFutureOnset = 0;
        for (String info : infos) {
            long onset = parseCapTime(xmlTag(info, "onset"));
            long expires = parseCapTime(xmlTag(info, "expires"));
            // Expiry: a missing expires is not "already
            // expired"; bound it by onset age instead.
            if (expires > 0 && expires <= now) continue;
            if (expires <= 0 && onset > 0
                    && now - onset > 48 * 3600 * 1000L) continue;
            boolean relevant = false;
            for (String a : xmlTags(info, "areaDesc")) {
                String area = a.toLowerCase(Locale.US);
                if (placeNames != null)
                    for (String pn : placeNames) {
                        if (pn == null) continue;
                        String tok = pn.split(",")[0].trim()
                            .toLowerCase(Locale.US);
                        if (tok.length() >= 3 && area.contains(tok))
                            relevant = true;
                    }
            }
            if (!relevant && points != null)
                for (String poly : xmlTags(info, "polygon"))
                    for (double[] pt : points)
                        if (pt != null
                                && pointInPolygon(pt[0], pt[1], poly))
                            relevant = true;
            if (!relevant) continue;
            // Onset in the future: not alertable yet, and NOT
            // terminal — caller must keep the GUID unseen and
            // retry at onset, or the warning is lost.
            if (onset > now + 5 * 60 * 1000L) {
                if (earliestFutureOnset == 0
                        || onset < earliestFutureOnset)
                    earliestFutureOnset = onset;
                continue;
            }
            String headline = xmlTag(info, "headline");
            if (headline.length() == 0) continue;
            int sev = bmdSev(xmlTag(info, "severity"));
            int en = xmlTag(info, "language")
                .toLowerCase(Locale.US).startsWith("en") ? 1 : 0;
            if (sev > bestSev || (sev == bestSev && en > bestEn)) {
                bestSev = sev; bestEn = en;
                best = new String[]{"ok", String.valueOf(sev),
                    headline, xmlTag(info, "instruction"),
                    String.valueOf(expires), xmlTag(info,"event")};
            }
        }
        if (best != null) return best;
        if (earliestFutureOnset > 0)
            return new String[]{"future",
                String.valueOf(earliestFutureOnset)};
        long expires = parseCapTime(xmlTag(xml, "expires"));
        if (expires > 0 && expires <= now)
            return new String[]{"expired"};
        if (xmlTag(xml, "headline").length() == 0)
            return new String[]{"headline"};
        return new String[]{"area"};
    }

    private static boolean bmdSeen(Context ctx, String guid) {
        String all = prefs(ctx).getString("bmdAppSeen", "");
        String enc = PushReceiver.encId(guid);
        for (String e : all.split(";")) if (e.equals(enc)) return true;
        return false;
    }

    private static void bmdMarkSeen(Context ctx, String guid) {
        String all = prefs(ctx).getString("bmdAppSeen", "");
        StringBuilder sb = new StringBuilder(PushReceiver.encId(guid));
        int kept = 1;
        for (String e : all.split(";")) {
            if (e.length() == 0 || kept >= 100) continue;
            sb.append(';').append(e); kept++;
        }
        prefs(ctx).edit().putString("bmdAppSeen", sb.toString()).apply();
    }

    // One poll. Any failure = no alert, status recorded; a GUID
    // is marked seen only after validate+enqueue or a terminal
    // reject, so a fetch failure retries next poll.
    static void pollBmdCap(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        if (state(ctx) != BACKUP) return;
        if (simulated(ctx)) return; // test simulate: no BMD alert
        long now = System.currentTimeMillis();
        try {
            String rss = httpGet(
                "https://cap.bmd.gov.bd/api/cap/rss.xml", 512 * 1024);
            String[] chunks = rss.split("<item>");
            int processed = 0, alerted = 0;
            boolean anyFail = false;
            // Earliest retry wins: several items may each ask
            // for a sooner poll (fetch fail / future onset /
            // queue full); a later item must not push the
            // retry out past an earlier item's retry time.
            long earliestRetryPollAt = Long.MAX_VALUE;
            double[][] points = WeatherEngine.relevancePoints(ctx);
            String[] placeNames = WeatherEngine.relevancePlaceNames(ctx);
            for (int i = 1; i < chunks.length && processed < 10; i++) {
                String guid = xmlTag(chunks[i], "guid");
                String link = xmlTag(chunks[i], "link");
                long pub = parseCapTime(xmlTag(chunks[i], "pubDate"));
                if (guid.length() == 0 || link.length() == 0
                        || bmdSeen(ctx, guid)) continue;
                processed++;
                if (pub <= 0 || now - pub > 48 * 3600 * 1000L) {
                    bmdMarkSeen(ctx, guid); continue;
                }
                URL u;
                try { u = new URL(link); }
                catch (Exception e) { bmdMarkSeen(ctx, guid); continue; }
                if (!"https".equals(u.getProtocol())
                        || !"cap.bmd.gov.bd".equals(u.getHost())
                        || !u.getPath().startsWith("/api/cap/")) {
                    bmdMarkSeen(ctx, guid); continue;
                }
                String xml;
                try { xml = httpGet(link, 512 * 1024); }
                catch (Exception e) {
                    anyFail = true;
                    // Retry sooner than the 15-min cadence.
                    earliestRetryPollAt = Math.min(
                        earliestRetryPollAt,
                        now - BMD_POLL_MS + 5 * 60 * 1000L);
                    pr.edit().putLong("bmdAppPollAt",
                            earliestRetryPollAt)
                        .putString("bmdAppStatus",
                            "cap fetch failed, retry in 5 min")
                        .apply();
                    continue;
                }
                String[] v = validateBmdCapPure(xml, points,
                    placeNames, now);
                if ("future".equals(v[0])) {
                    // Onset ahead: GUID stays unseen, poll
                    // again at onset (never mark seen/lose it).
                    long onset = 0;
                    try { onset = Long.parseLong(v[1]); }
                    catch (Exception ignored) {}
                    long retryAt = onset > now
                        ? onset - BMD_POLL_MS
                        : now - BMD_POLL_MS + 5 * 60 * 1000L;
                    earliestRetryPollAt = Math.min(
                        earliestRetryPollAt, retryAt);
                    pr.edit().putLong("bmdAppPollAt",
                            earliestRetryPollAt)
                        .putString("bmdAppStatus",
                            "BMD warning starts later, retry at onset")
                        .apply();
                    anyFail = true;
                    // A future item is not terminal work: it
                    // must not consume the per-poll cap and
                    // starve a current warning behind it.
                    processed--;
                    continue;
                }
                if (!"ok".equals(v[0])) {
                    bmdMarkSeen(ctx, guid); continue;
                }
                int sev = Integer.parseInt(v[1]);
                String alertId = "bmd-" + (guid.length() > 64
                    ? guid.substring(0, 64) : guid);
                String body = v[2]
                    + (v[3].length() > 0 ? "\n" + v[3] : "")
                    + "\nSource: Bangladesh Meteorological "
                    + "Department (BMD)";
                if (body.length() > 900)
                    body = body.substring(0, 900);
                boolean alreadyShown = PushReceiver.recentAlertSeen(
                        pr, alertId, now)
                    || PushReceiver.eventSeen(pr, "serverEventIds",
                        "bmd:" + guid, now);
                long bmdExpires=0;
                try{if(v.length>4)bmdExpires=Long.parseLong(v[4]);}
                catch(Exception ignored){}
                String bmdHazard=WeatherEngine.hazardFromText(
                    v.length>5?v[5]:"",body);
                if(bmdHazard.length()==0)bmdHazard="bmd_warning";
                boolean queued = PendingAlerts.enqueueServerResultMeta(ctx,
                    alertId, "bmd_cap", "bmd_cap", "bmd:" + guid,
                    "BMD warning", body, sev, now, false,
                    new WeatherEngine.AlertMeta(bmdHazard,now,bmdExpires,true))
                    ==PendingAlerts.EnqueueResult.QUEUED;
                // Seen only after enqueue, or when already shown
                // (duplicate is terminal). Queue-full keeps the
                // GUID unseen so the next poll retries it.
                if (queued || alreadyShown) bmdMarkSeen(ctx, guid);
                else {
                    anyFail = true;
                    earliestRetryPollAt = Math.min(
                        earliestRetryPollAt,
                        now - BMD_POLL_MS + 5 * 60 * 1000L);
                    pr.edit().putLong("bmdAppPollAt",
                            earliestRetryPollAt)
                        .putString("bmdAppStatus",
                            "queue full, retry in 5 min").apply();
                    continue;
                }
                if (queued) {
                    alerted++;
                    journalAdd(ctx, "bmd", "bmd_cap", sev,
                        "bmd:" + guid, v[2]);
                    PendingAlerts.flushLocal(ctx, now,
                        PendingAlerts.interactive(ctx));
                }
            }
            if (!anyFail)
                pr.edit().putString("bmdAppStatus",
                    "ok, " + processed + " checked, " + alerted
                    + " alerted").apply();
        } catch (Exception e) {
            pr.edit().putString("bmdAppStatus",
                "feed failed (" + e.getClass().getSimpleName()
                + "), no alert").apply();
        }
    }
}
