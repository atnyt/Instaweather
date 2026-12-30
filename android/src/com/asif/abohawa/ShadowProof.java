package com.asif.abohawa;
import android.content.*;
import java.util.*;

// Shadow measurement only. Never alerts, never changes a
// decision, never fetches. Every entry point is fail-safe.
// Fog forecast source: TAF dense-fog forecast (taf_fog) only;
// no fake forecast is made. Rain pending (9 Open-Meteo models
// + Rainbow) stays UNVERIFIABLE this step: RainViewer target
// echo is not in WeatherEngine, and a distant station must
// never force a FALSE_ALARM. Rainbow has no real probability
// (buckets only) so hasProb=false; no real onset timestamp
// means hasLag=false. WeatherAPI/OpenWeather cloud/visibility
// is never ground truth. PLACEHOLDERS: radar echo truth,
// PushReceiver lightning timestamp.
final class ShadowProof {
    static final int MAX_QUEUE = 140;
    static final long PENDING_TTL_MS = 3L * 3600 * 1000;

    // Sidecar truth snapshots set by WeatherEngine parsers:
    // {distKm, obsMs, visM, fogFlag, snapLat, snapLon, fetchedAt}
    // fogFlag: 1 FG+vis<1km, 0 valid vis>=1km no FG, -1 unknown.
    static volatile double[] metarSnap = null;
    static volatile double[] synopSnap = null;
    static volatile long tafValidFrom = 0, tafValidTo = 0;
    // {obsMs, echoFlag, frameCount, lat, lon, fetchedAt}
    static volatile double[] radarSnap = null;

    static String truthTier(double distKm, long ageMin, boolean synop) {
        if (distKm < 0 || ageMin < 0) return "NONE";
        if (distKm <= 20 && ageMin <= 60) return "HIGH";
        long medAge = synop ? 120 : 90;
        if (distKm <= 40 && ageMin <= medAge) return "MEDIUM";
        return "NONE";
    }

    static String regionCluster(double lat, double lon) {
        if (lat < 22.6) return "coast";
        if (lon > 91.7 && lat < 24.2) return "hill";
        if (lat > 25.4) return "dry-north";
        if (lat > 23.6 && lat < 24.1 && lon > 90.2 && lon < 90.7) return "city";
        return "river";
    }

    static double brier(double prob, int observed) {
        double p = Math.max(0, Math.min(1, prob));
        double d = p - observed;
        return d * d;
    }

    static boolean episodeNew(long lastAt, long now, long gapMs) {
        return lastAt <= 0 || now - lastAt > gapMs;
    }

    // at|expiry|source|cluster|hazard|prob|onsetAt|hasProb
    static String pendingEntry(long at, String source, String cluster,
            String hazard, double prob, long onsetAt, boolean hasProb) {
        // Fog TTL 12h: TAF forecasts hours ahead (until real
        // TAF validTo is parsed); rain stays 3h.
        long ttl = "fog".equals(hazard) ? 12L * 3600 * 1000
            : PENDING_TTL_MS;
        return pendingEntry(at, source, cluster, hazard, prob,
            onsetAt, hasProb, ttl);
    }
    static String pendingEntry(long at, String source, String cluster,
            String hazard, double prob, long onsetAt, boolean hasProb,
            long ttlMs) {
        return at + "|" + (at + ttlMs) + "|" + source + "|"
            + cluster + "|" + hazard + "|" + prob + "|" + onsetAt
            + "|" + (hasProb ? 1 : 0);
    }

    static boolean pendingExpired(String entry, long now) {
        try {
            return now > Long.parseLong(entry.split("\\|")[1]);
        } catch (Exception e) { return true; }
    }

    // Tier is part of the bucket: MEDIUM never mixes into HIGH.
    // NONE never enters POD/FAR/Brier.
    static String counterKey(String source, String cluster,
            String hazard, String tier) {
        return "shadow_c_" + source + "_" + cluster + "_" + hazard
            + "_" + tier;
    }

    static void recordOutcome(SharedPreferences pr, String source,
            String cluster, String hazard, String tier, String outcome,
            long lagMin, boolean hasLag, double prob, int observed,
            boolean hasProb) {
        if ("NONE".equals(tier)
                && !"UNVERIFIABLE".equals(outcome)) return;
        String key = counterKey(source, cluster, hazard, tier);
        long[] c = new long[6];
        double brierSum = 0;
        long brierN = 0;
        try {
            String[] p = pr.getString(key, "").split(",");
            for (int i = 0; i < Math.min(6, p.length); i++)
                c[i] = Long.parseLong(p[i]);
            if (p.length > 6) brierSum = Double.parseDouble(p[6]);
            if (p.length > 7) brierN = Long.parseLong(p[7]);
        } catch (Exception e) { }
        if ("CORRECT_NEG".equals(outcome)) { /* Brier only */ }
        else if ("HIT".equals(outcome)) c[0]++;
        else if ("FALSE_ALARM".equals(outcome)) c[1]++;
        else if ("MISS".equals(outcome)) c[2]++;
        else if (!"CORRECT_NEG".equals(outcome)) c[3]++;
        if (hasLag) { c[4] += lagMin; c[5]++; }
        if (hasProb && !"UNVERIFIABLE".equals(outcome)
                && !"NONE".equals(outcome) && !"NONE".equals(tier)) {
            brierSum += brier(prob, observed);
            brierN++;
        }
        pr.edit().putString(key, c[0] + "," + c[1] + "," + c[2] + ","
            + c[3] + "," + c[4] + "," + c[5] + "," + brierSum + ","
            + brierN).apply();
    }

    static double safeProb(String[] f) {
        try { return f.length > 5 ? Double.parseDouble(f[5]) : 0; }
        catch (Exception e) { return 0; }
    }
    static double pod(long hit, long miss) {
        return hit + miss == 0 ? -1 : hit / (double) (hit + miss);
    }
    static double far(long hit, long falseAlarm) {
        return hit + falseAlarm == 0 ? -1
            : falseAlarm / (double) (hit + falseAlarm);
    }

    // Add one pending forecast, deduped per source+cluster+hazard.
    static void pending(Context ctx, double lat, double lon,
            String source, String hazard, double prob, boolean hasProb) {
        pending(ctx, lat, lon, source, hazard, prob, hasProb, 0, 0);
    }
    static void pending(Context ctx, double lat, double lon,
            String source, String hazard, double prob, boolean hasProb,
            long onsetAt, long ttlMs) {
        try {
            SharedPreferences pr = WeatherEngine.p(ctx);
            long now = System.currentTimeMillis();
            String cluster = regionCluster(lat, lon);
            String dedup = "shadow_pend_" + source + "_" + cluster
                + "_" + hazard;
            if (!episodeNew(pr.getLong(dedup, 0), now, 90L * 60 * 1000))
                return;
            // No new fog pending during a recent fog episode:
            // prevents MISS then HIT double-count on active fog.
            if ("fog".equals(hazard) && !episodeNew(
                    pr.getLong("shadow_fog_episode_at_" + cluster, 0),
                    now, 3L * 3600 * 1000)) return;
            String queue = pr.getString("shadow_pending", "");
            List<String> keep = new ArrayList<>();
            if (queue.length() > 0)
                for (String e : queue.split(";"))
                    if (e.length() > 0 && !pendingExpired(e, now))
                        keep.add(e);
            if (keep.size() >= MAX_QUEUE) return;
            // One unexpired entry per source+cluster+hazard for
            // every hazard: no double HIT/MISS from TTL overlap.
            {
                for (String e : keep) {
                    String[] f = e.split("\\|");
                    if (f.length >= 5 && source.equals(f[2])
                            && cluster.equals(f[3])
                            && hazard.equals(f[4])) return;
                }
            }
            keep.add(ttlMs > 0
                ? pendingEntry(now, source, cluster, hazard, prob,
                    onsetAt, hasProb, ttlMs)
                : pendingEntry(now, source, cluster, hazard, prob,
                    onsetAt, hasProb));
            StringBuilder sb = new StringBuilder();
            for (String e : keep) {
                if (sb.length() > 0) sb.append(";");
                sb.append(e);
            }
            pr.edit().putString("shadow_pending", sb.toString())
                .putLong(dedup, now)
                .putLong("shadow_last_at", now).apply();
        } catch (Throwable ignored) { }
    }

    static void observe(Context ctx, double lat, double lon,
            boolean nowRaining, boolean thunderNow, int fogObserved,
            int rainProbNext) {
        try {
            SharedPreferences pr = WeatherEngine.p(ctx);
            long now = System.currentTimeMillis();
            String cluster = regionCluster(lat, lon);

            // Fog truth from sidecar snapshots only.
            String fogTier = "NONE";
            int fogTruth = -1;
            long fogObsMs = 0;
            double[][] snaps = {metarSnap, synopSnap};
            boolean[] isSynop = {false, true};
            for (int i = 0; i < 2; i++) {
                double[] s = snaps[i];
                if (s == null || s.length < 7) continue;
                // Stale snapshot guard: old fetch or far from the
                // current place means NONE, never stale HIGH.
                if (now - (long) s[6] > 30L * 60 * 1000) continue;
                if (WeatherEngine.distKm(lat, lon, s[4], s[5]) > 5)
                    continue;
                long ageMin = s[1] > 0 ? (now - (long) s[1]) / 60000 : -1;
                String tier = truthTier(s[0], ageMin, isSynop[i]);
                if ("NONE".equals(tier)) continue;
                if (s[3] == 1 && (fogTruth != 1
                        || ("MEDIUM".equals(fogTier)
                            && "HIGH".equals(tier)))) {
                    fogTruth = 1; fogTier = tier; fogObsMs = (long) s[1];
                }
                if (s[3] == 0 && (fogTruth < 0
                        || ("MEDIUM".equals(fogTier)
                            && "HIGH".equals(tier)))) {
                    fogTruth = 0; fogTier = tier;
                }
            }

            // Open-app radar truth, separate HIGH_OA bucket.
            int radarEcho = -1; long radarObsMs = 0;
            double[] rs = radarSnap;
            if (rs != null && rs.length >= 6
                    && now - (long) rs[0] >= 0
                    && now - (long) rs[0] <= 15L * 60 * 1000
                    && now - (long) rs[5] <= 15L * 60 * 1000
                    && rs[2] >= 2
                    && WeatherEngine.distKm(lat, lon, rs[3], rs[4]) <= 5) {
                radarEcho = (int) rs[1]; radarObsMs = (long) rs[0];
            }
            long lightningAt = pr.getLong("shadow_lightning_push_at", 0);
            boolean thunderTruth = lightningAt > 0
                && now - lightningAt < 30L * 60 * 1000
                && cluster.equals(pr.getString(
                    "shadow_lightning_push_cluster", ""));
            String queue = pr.getString("shadow_pending", "");
            List<String> keep = new ArrayList<>();
            boolean fogMatched = false;
            boolean rainMatched = false, thunderMatched = false;
            if (queue.length() > 0) {
                for (String e : queue.split(";")) {
                    if (e.length() == 0) continue;
                    String[] f = e.split("\\|");
                    if (f.length < 5) continue;
                    boolean expired = pendingExpired(e, now);
                    // Fog matching against station truth.
                    if ("fog".equals(f[4]) && cluster.equals(f[3])
                            && fogTruth == 1 && !"NONE".equals(fogTier)
                            && !fogMatched) {
                        double prob = 0; long onset = 0;
                        try { if (f.length > 5)
                            prob = Double.parseDouble(f[5]);
                        } catch (Exception e1) { }
                        try { if (f.length > 6)
                            onset = Long.parseLong(f[6]);
                        } catch (Exception e2) { }
                        boolean hasProb = f.length > 7
                            && "1".equals(f[7]);
                        boolean hasLag = onset > 0 && fogObsMs > 0;
                        long lag = hasLag ? Math.max(-180, Math.min(180,
                            (fogObsMs - onset) / 60000)) : 0;
                        recordOutcome(pr, f[2], f[3], "fog", fogTier,
                            "HIT", lag, hasLag, prob, 1, hasProb);
                        fogMatched = true;
                        // Mark episode so next poll is not a MISS.
                        pr.edit().putLong(
                            "shadow_fog_episode_at_" + cluster, now).apply();
                        continue;
                    }
                    // Rain matching, open-app radar truth HIGH_OA.
                    // prob>=0.50 YES, <0.50 NO. om_*/rainbow have
                    // no YES/NO flag: UNVERIFIABLE at expiry only.
                    if ("rain".equals(f[4]) && cluster.equals(f[3])
                            && "openmeteo_main".equals(f[2])
                            && radarEcho >= 0 && !rainMatched) {
                        double prob = safeProb(f);
                        boolean hasProb = f.length > 7
                            && "1".equals(f[7]);
                        if (hasProb && radarEcho == 1) {
                            long onset = 0;
                            try { onset = Long.parseLong(f[6]); }
                            catch (Exception e3) { }
                            boolean hasLag = prob >= 0.50 && onset > 0
                                && radarObsMs > 0;
                            long lag = hasLag ? Math.max(-180,
                                Math.min(180,
                                (radarObsMs - onset) / 60000)) : 0;
                            recordOutcome(pr, f[2], f[3], "rain",
                                "HIGH_OA", prob >= 0.50 ? "HIT" : "MISS",
                                lag, hasLag, prob, 1, true);
                            rainMatched = true;
                            pr.edit().putLong(
                                "shadow_rain_episode_at_" + cluster,
                                now).apply();
                            continue;
                        }
                    }
                    // Thunder: positive truth only, never FALSE_ALARM.
                    if ("thunder".equals(f[4]) && cluster.equals(f[3])
                            && thunderTruth && !thunderMatched) {
                        long onset = 0;
                        try { onset = Long.parseLong(f[6]); }
                        catch (Exception e4) { }
                        boolean hasLag = onset > 0;
                        long lag = hasLag ? Math.max(-180, Math.min(180,
                            (lightningAt - onset) / 60000)) : 0;
                        recordOutcome(pr, f[2], f[3], "thunder", "HIGH",
                            "HIT", lag, hasLag, 0, 1, false);
                        thunderMatched = true;
                        pr.edit().putLong(
                            "shadow_thunder_episode_at_" + cluster,
                            now).apply();
                        continue;
                    }
                    if (expired) {
                        if ("fog".equals(f[4]) && cluster.equals(f[3])
                                && fogTruth == 0
                                && !"NONE".equals(fogTier))
                            recordOutcome(pr, f[2], f[3], "fog", fogTier,
                                "FALSE_ALARM", 0, false,
                                safeProb(f), 0,
                                f.length > 7 && "1".equals(f[7]));
                        else if ("rain".equals(f[4])
                                && cluster.equals(f[3])
                                && "openmeteo_main".equals(f[2])
                                && radarEcho == 0
                                && f.length > 7 && "1".equals(f[7])) {
                            double prob = safeProb(f);
                            recordOutcome(pr, f[2], f[3], "rain",
                                "HIGH_OA",
                                prob >= 0.50 ? "FALSE_ALARM"
                                    : "CORRECT_NEG",
                                0, false, prob, 0, true);
                        } else
                            // Thunder expiry: always UNVERIFIABLE,
                            // never FALSE_ALARM (FAR undefined).
                            recordOutcome(pr, f[2], f[3], f[4], "NONE",
                                "UNVERIFIABLE", 0, false, 0, 0, false);
                    } else keep.add(e);
                }
            }
            while (keep.size() > MAX_QUEUE) keep.remove(0);
            StringBuilder sb = new StringBuilder();
            for (String e : keep) {
                if (sb.length() > 0) sb.append(";");
                sb.append(e);
            }
            String out = sb.toString();
            if (!out.equals(queue))
                pr.edit().putString("shadow_pending", out)
                    .putLong("shadow_last_at", now).apply();

            // Fog truth with no pending forecast = MISS (taf_fog).
            if (fogTruth == 1 && !fogMatched) {
                String key = "shadow_fog_episode_at_" + cluster;
                if (episodeNew(pr.getLong(key, 0), now, 3L * 3600 * 1000)) {
                    pr.edit().putLong(key, now).apply();
                    recordOutcome(pr, "taf_fog", cluster, "fog", fogTier,
                        "MISS", 0, false, 0, 1, false);
                }
            }
            if (radarEcho == 1 && !rainMatched) {
                String key = "shadow_rain_episode_at_" + cluster;
                if (episodeNew(pr.getLong(key, 0), now, 3L * 3600 * 1000)) {
                    pr.edit().putLong(key, now).apply();
                    recordOutcome(pr, "openmeteo_main", cluster, "rain",
                        "HIGH_OA", "MISS", 0, false, 0, 1, false);
                }
            }
            if (thunderTruth && !thunderMatched) {
                String key = "shadow_thunder_episode_at_" + cluster;
                if (episodeNew(pr.getLong(key, 0), now, 60L * 60 * 1000)) {
                    pr.edit().putLong(key, now).apply();
                    recordOutcome(pr, "openmeteo_thunder", cluster,
                        "thunder", "HIGH", "MISS", 0, false, 0, 1, false);
                }
            }
        } catch (Throwable ignored) { }
    }

    // Read-only diagnostics summary. Never writes, never fetches.
    static String summary(Context ctx) {
        try {
            SharedPreferences pr = WeatherEngine.p(ctx);
            StringBuilder sb = new StringBuilder();
            String queue = pr.getString("shadow_pending", "");
            int pending = 0;
            if (queue.length() > 0)
                for (String e : queue.split(";"))
                    if (e.length() > 0) pending++;
            long lastAt = pr.getLong("shadow_last_at", 0);
            long lightningAt = pr.getLong("shadow_lightning_push_at", 0);
            java.text.SimpleDateFormat tf = new java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm", Locale.US);
            sb.append("\nShadow pending: ").append(pending)
              .append(", last: ").append(lastAt > 0
                  ? tf.format(new java.util.Date(lastAt)) : "never")
              .append(", lightning: ").append(lightningAt > 0
                  ? ((System.currentTimeMillis() - lightningAt) / 60000)
                      + "m ago" : "never");
            sb.append("\nShadow snaps: metar=")
              .append(metarSnap != null ? "present" : "null")
              .append(" synop=").append(synopSnap != null ? "present" : "null")
              .append(" radar=").append(radarSnap != null ? "present" : "null");
            int waqiN = pr.getInt("waqiShadowN", 0);
            sb.append("\nWAQI shadow: n=").append(waqiN)
              .append(" station=").append(pr.getString("waqiShadowStation", "none"))
              .append(" aqi=").append(pr.getInt("waqiShadowAqi", -1))
              .append(" distKm=").append(String.format(Locale.US, "%.1f",
                  pr.getFloat("waqiShadowDistKm", -1)))
              .append(" meanAbsDiff=").append(waqiN == 0 ? "N/A"
                  : String.format(Locale.US, "%.1f",
                      pr.getFloat("waqiShadowAbsDiff", 0) / waqiN));
            List<String> keys = new ArrayList<>();
            for (String k : pr.getAll().keySet())
                if (k.startsWith("shadow_c_")) keys.add(k);
            Collections.sort(keys);
            if (keys.isEmpty()) {
                sb.append("\nno shadow buckets yet");
                return sb.toString();
            }
            int shown = 0;
            for (String k : keys) {
                if (shown++ >= 40) break;
                long[] c = new long[6];
                double brierSum = 0; long brierN = 0;
                try {
                    String[] parts = String.valueOf(
                        pr.getAll().get(k)).split(",");
                    for (int i = 0; i < Math.min(6, parts.length); i++) {
                        try { c[i] = Long.parseLong(parts[i]); }
                        catch (Exception e) { }
                    }
                    if (parts.length > 6) {
                        try { brierSum = Double.parseDouble(parts[6]); }
                        catch (Exception e) { }
                    }
                    if (parts.length > 7) {
                        try { brierN = Long.parseLong(parts[7]); }
                        catch (Exception e) { }
                    }
                } catch (Exception e) { }
                sb.append("\n").append(k.substring(9))
                  .append(" H/FA/M/U=").append(c[0]).append("/")
                  .append(c[1]).append("/").append(c[2]).append("/")
                  .append(c[3]);
                sb.append(" POD=").append(c[0] + c[2] == 0 ? "N/A"
                    : String.format(Locale.US, "%.2f",
                        c[0] / (double) (c[0] + c[2])));
                boolean thunder = k.contains("_thunder_")
                    || k.contains("openmeteo_thunder");
                sb.append(" FAR=").append(thunder || c[0] + c[1] == 0
                    ? "N/A" : String.format(Locale.US, "%.2f",
                        c[1] / (double) (c[0] + c[1])));
                sb.append(" lag=").append(c[5] == 0 ? "N/A"
                    : String.format(Locale.US, "%+dm",
                        Math.round(c[4] / (double) c[5])));
                sb.append(" brier=").append(brierN == 0 ? "N/A"
                    : String.format(Locale.US, "%.3f(n=%d)",
                        brierSum / brierN, brierN));
            }
            return sb.toString();
        } catch (Throwable ignored) { return ""; }
    }
}
