package com.asif.abohawa;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// v3.89 Server push delayed test: schedule a fixed-template
// companion notification+data push 2/10/30 min later, screen
// off/remove, measure arrival delay. Distinct type push_test:
// never BACKUP/Always-on, never weather dedupe.
public class PushTest {
    static final String URL =
        "https://instaweather-push.pallobhasan62.workers.dev/push-test-delayed";

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE);
    }
    static String clock(long at) {
        return at <= 0 ? "-" : new SimpleDateFormat("HH:mm:ss",
            Locale.US).format(new Date(at));
    }
    // Pure verdict (SelfCheck): PASS <=60s after due,
    // LATE <=5min, FAIL later / not received 5min past due.
    static String verdict(long dueAt, long receivedAt, long now) {
        if (dueAt <= 0) return "not scheduled";
        if (receivedAt > 0) {
            long d = (receivedAt - dueAt) / 1000;
            if (d <= 60) return "PASS (arrived " + Math.max(0, d)
                + "s after due)";
            if (d <= 300) return "LATE (arrived " + d
                + "s after due)";
            return "FAIL (arrived " + d + "s after due)";
        }
        if (now < dueAt) return "waiting, due " + clock(dueAt)
            + " - screen off / remove now";
        if (now - dueAt <= 300000) return "due passed "
            + ((now - dueAt) / 1000)
            + "s ago, not received yet";
        return "FAIL (not received 5 min after due)";
    }
    static String statusLine(Context ctx) {
        SharedPreferences pr = prefs(ctx);
        String state = pr.getString("pushTestState", "");
        if (state.length() == 0)
            return "Server push test: not scheduled yet.";
        long sched = pr.getLong("pushTestScheduledAt", 0);
        long due = pr.getLong("pushTestDueAt", 0);
        long sent = pr.getLong("pushTestSentAt", 0);
        long recv = pr.getLong("pushTestReceivedAt", 0);
        StringBuilder sb = new StringBuilder("Server push test: ");
        sb.append(state).append("\nScheduled ").append(clock(sched))
          .append("  Due ").append(clock(due));
        if (sent > 0) sb.append("  Sent ").append(clock(sent));
        if (recv > 0) sb.append("  Received ").append(clock(recv))
            .append(" (delay ")
            .append(Math.max(0, (recv - due) / 1000)).append("s)");
        sb.append("\n").append(verdict(due, recv,
            System.currentTimeMillis()));
        String err = pr.getString("pushTestError", "");
        if (err.length() > 0) sb.append("\n").append(err);
        sb.append("\nSound: ").append(soundState(ctx));
        sb.append("\nHistory (last runs):");
        try {
            JSONArray arr = new JSONArray(
                pr.getString("pushTestHistory", "[]"));
            if (arr.length() == 0) sb.append("\n- none yet");
            for (int i = Math.max(0, arr.length() - 5);
                    i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long d = o.optLong("dueAt", 0);
                long r = o.optLong("receivedAt", 0);
                sb.append("\n- due ").append(clock(d))
                  .append(" sent ").append(clock(o.optLong("sentAt", 0)))
                  .append(" received ").append(clock(r))
                  .append(" shown ").append(clock(o.optLong("shownAt", 0)))
                  .append(" ").append(verdict(d, r,
                        System.currentTimeMillis()));
                String det = o.optString("receivedDetail", "");
                if (det.length() > 0) sb.append("\n  ").append(det);
                String sd = o.optString("shownDetail", "");
                if (sd.length() > 0) sb.append("\n  shown: ").append(sd);
            }
        } catch (Exception ignored) {}
        return sb.toString();
    }

    // Persistent journal (last 10 runs) in prefs: survives
    // remove/restart, unattended proof without Asif present.
    static synchronized void journal(Context ctx, String testId,
            String event, long at, String detail) {
        try {
            SharedPreferences pr = prefs(ctx);
            JSONArray arr;
            try { arr = new JSONArray(
                pr.getString("pushTestHistory", "[]")); }
            catch (Exception e) { arr = new JSONArray(); }
            JSONObject o = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x != null && testId != null
                        && testId.equals(x.optString("testId")))
                    o = x;
            }
            if (o == null) {
                o = new JSONObject();
                o.put("testId", testId == null ? "" : testId);
                arr.put(o);
            }
            o.put(event + "At", at);
            if (detail != null && detail.length() > 0)
                o.put(event + "Detail", detail);
            while (arr.length() > 10) arr.remove(0);
            pr.edit().putString("pushTestHistory",
                arr.toString()).apply();
        } catch (Exception ignored) {}
    }
    static String soundState(Context ctx) {
        try {
            android.media.AudioManager am =
                (android.media.AudioManager) ctx.getSystemService(
                    Context.AUDIO_SERVICE);
            android.app.NotificationManager nm =
                (android.app.NotificationManager) ctx.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            int mode = am == null ? -1 : am.getRingerMode();
            int vol = am == null ? -1 : am.getStreamVolume(
                android.media.AudioManager.STREAM_NOTIFICATION);
            int max = am == null ? -1 : am.getStreamMaxVolume(
                android.media.AudioManager.STREAM_NOTIFICATION);
            int dnd = nm == null ? -1
                : nm.getCurrentInterruptionFilter();
            String m = mode == android.media.AudioManager.RINGER_MODE_NORMAL
                ? "normal" : mode == android.media.AudioManager.RINGER_MODE_VIBRATE
                ? "vibrate" : mode == android.media.AudioManager.RINGER_MODE_SILENT
                ? "silent" : "?";
            boolean likely = mode == android.media.AudioManager.RINGER_MODE_NORMAL
                && vol > 0 && dnd == android.app.NotificationManager.INTERRUPTION_FILTER_ALL;
            String chInfo = "channel alerts unknown";
            if (nm != null && android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch =
                    nm.getNotificationChannel("alerts");
                if (ch != null) chInfo = "channel alerts importance "
                    + ch.getImportance() + ", channel sound "
                    + (ch.getSound() == null ? "none"
                        : ch.getSound().toString())
                    + ", vibration " + (ch.shouldVibrate()
                        ? "on" : "off");
            }
            return "ringer " + m + ", notif volume " + vol + "/" + max
                + ", DND filter " + dnd + ", " + chInfo
                + ", system sound attempted by notification, "
                + "player result not observable, sound "
                + (likely ? "inferred likely played, NOT heard-proof"
                          : "inferred likely NOT heard");
        } catch (Exception e) { return "sound state unknown"; }
    }
    static String screenState(Context ctx) {
        try {
            android.os.PowerManager pm =
                (android.os.PowerManager) ctx.getSystemService(
                    Context.POWER_SERVICE);
            android.app.KeyguardManager km =
                (android.app.KeyguardManager) ctx.getSystemService(
                    Context.KEYGUARD_SERVICE);
            boolean on = pm != null && pm.isInteractive();
            boolean locked = km != null && km.isKeyguardLocked();
            return "screen " + (on ? "ON" : "OFF")
                + ", locked " + (locked ? "yes" : "no");
        } catch (Exception e) { return "screen unknown"; }
    }
    static void recordShown(Context ctx, String testId, long now) {
        prefs(ctx).edit().putLong("pushTestShownAt", now).apply();
        journal(ctx, testId, "shown", now,
            screenState(ctx) + "; " + soundState(ctx));
    }
    public static void scheduleAsync(final Context ctx,
            final int delayMin, final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        prefs(app).edit().putString("pushTestState", "scheduling...")
            .remove("pushTestError").apply();
        new Thread(new Runnable() { public void run() {
            String resp = PendingAlerts.postJson(app, URL,
                "{\"delayMin\":" + delayMin + "}");
            applyResp(app, resp, delayMin);
            if (onDone != null) try { onDone.run(); }
                catch (Exception ignored) {}
        }}).start();
    }
    public static void scheduleSequenceAsync(final Context ctx,
            final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        prefs(app).edit().putString("pushTestState",
            "scheduling 2+10+30...").remove("pushTestError").apply();
        new Thread(new Runnable() { public void run() {
            String resp = PendingAlerts.postJson(app, URL,
                "{\"sequence\":true}");
            boolean ok = false, parsed = false;
            if (resp != null) try {
                JSONObject o = new JSONObject(resp);
                parsed = true;
                ok = o.optBoolean("ok", false);
                JSONArray tests = o.optJSONArray("tests");
                if (ok && tests != null && tests.length() > 0) {
                    for (int i = 0; i < tests.length(); i++) {
                        JSONObject t = tests.optJSONObject(i);
                        if (t == null) continue;
                        journal(app, t.optString("testId", ""),
                            "scheduled", t.optLong("scheduledAt", 0),
                            t.optInt("delayMin", 0) + " min sequence");
                        journal(app, t.optString("testId", ""), "due",
                            t.optLong("dueAt", 0), "");
                    }
                    JSONObject last = tests.optJSONObject(
                        tests.length() - 1);
                    prefs(app).edit()
                        .putString("pushTestState",
                            "scheduled 2+10+30 min sequence")
                        .putString("pushTestId",
                            last == null ? "" : last.optString("testId", ""))
                        .putLong("pushTestScheduledAt",
                            o.optLong("scheduledAt", 0))
                        .putLong("pushTestDueAt",
                            last == null ? 0 : last.optLong("dueAt", 0))
                        .putLong("pushTestReceivedAt", 0)
                        .remove("pushTestError").apply();
                } else {
                    prefs(app).edit().putString("pushTestState", "failed")
                        .putString("pushTestError",
                            o.optString("error", "server refused"))
                        .apply();
                }
            } catch (Exception ignored) {}
            if (!ok && !parsed)
                prefs(app).edit().putString("pushTestState", "failed")
                    .putString("pushTestError", resp == null
                        ? "server unreachable or APP_SECRET not set (Safe > Server)"
                        : "bad server response").apply();
            if (onDone != null) try { onDone.run(); }
                catch (Exception ignored) {}
        }}).start();
    }
    public static void cancelAsync(final Context ctx,
            final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            String resp = PendingAlerts.postJson(app, URL,
                "{\"cancel\":true}");
            boolean ok = false;
            if (resp != null) try {
                ok = new JSONObject(resp).optBoolean("ok", false);
            } catch (Exception ignored) {}
            if (ok) journal(app,
                prefs(app).getString("pushTestId", ""),
                "cancelled", System.currentTimeMillis(), "");
            prefs(app).edit()
                .putString("pushTestState",
                    ok ? "cancelled" : "cancel failed")
                .putLong("pushTestDueAt", 0)
                .putLong("pushTestReceivedAt", 0)
                .apply();
            if (onDone != null) try { onDone.run(); }
                catch (Exception ignored) {}
        }}).start();
    }
    static void applyResp(Context app, String resp, int delayMin) {
        SharedPreferences.Editor ed = prefs(app).edit();
        boolean ok = false, parsed = false;
        if (resp != null) try {
            JSONObject o = new JSONObject(resp);
            parsed = true;
            ok = o.optBoolean("ok", false);
            if (ok) {
                journal(app, o.optString("testId", ""), "scheduled",
                    o.optLong("scheduledAt", 0), delayMin + " min");
                journal(app, o.optString("testId", ""), "due",
                    o.optLong("dueAt", 0), "");
                ed.putString("pushTestState",
                        "scheduled " + delayMin + " min")
                  .putString("pushTestId", o.optString("testId", ""))
                  .putLong("pushTestScheduledAt",
                        o.optLong("scheduledAt", 0))
                  .putLong("pushTestDueAt", o.optLong("dueAt", 0))
                  .putLong("pushTestSentAt", 0)
                  .putLong("pushTestReceivedAt", 0)
                  .remove("pushTestError");
            } else {
                ed.putString("pushTestState", "failed")
                  .putString("pushTestError",
                        o.optString("error", "server refused"));
            }
        } catch (Exception ignored) {}
        if (!ok && resp == null)
            ed.putString("pushTestState", "failed")
              .putString("pushTestError",
                    "server unreachable or APP_SECRET not set (Safe > Server)");
        else if (!ok && !parsed)
            ed.putString("pushTestState", "failed")
              .putString("pushTestError", "bad server response");
        ed.apply();
    }
    // Data copy received (system companion shows/sounds).
    static void recordReceived(Context ctx, String testId,
            long dueAt, long sentAt, long now) {
        SharedPreferences pr = prefs(ctx);
        String cur = pr.getString("pushTestId", "");
        // Out-of-order sequence arrivals still journal per
        // testId below; only the single status slot is kept
        // for the current test.
        boolean slotIsCurrent = testId == null
            || testId.length() == 0 || cur.length() == 0
            || cur.equals(testId)
            || pr.getLong("pushTestReceivedAt", 0) == 0;
        long screenOn = Math.max(pr.getLong("screenOnAt", 0),
            pr.getLong("listenerScreenOnAt", 0));
        boolean screenOnNow = screenState(ctx).contains("screen ON");
        String flush;
        if (!screenOnNow)
            flush = "; PROVEN arrived while screen OFF";
        else if (screenOn > 0 && now - screenOn >= 0
                && now - screenOn <= 15000 && dueAt > 0
                && now - dueAt > 60000)
            flush = "; received after wake/unlock (screen-on "
                + clock(screenOn) + ", " + ((now - screenOn) / 1000)
                + "s before receipt) - screen-off arrival NOT proven";
        else if (dueAt > 0 && now - dueAt > 60000)
            flush = "; received screen ON, late - screen-off "
                + "arrival NOT proven (container may have frozen)";
        else
            flush = "; received screen ON (screen-on "
                + clock(screenOn) + ")";
        journal(ctx, testId, "sent", sentAt, "");
        journal(ctx, testId, "due", dueAt, "");
        journal(ctx, testId, "received", now,
            screenState(ctx) + "; " + soundState(ctx) + flush);
        if (slotIsCurrent)
            pr.edit().putString("pushTestState", "received")
                .putString("pushTestId",
                    testId == null ? cur : testId)
                .putLong("pushTestDueAt",
                    dueAt > 0 ? dueAt : pr.getLong("pushTestDueAt", 0))
                .putLong("pushTestSentAt",
                    sentAt > 0 ? sentAt
                        : pr.getLong("pushTestSentAt", 0))
                .putLong("pushTestReceivedAt", now)
                .apply();
    }
}
