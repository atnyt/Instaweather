package com.asif.abohawa;
import android.content.*;
import java.util.*;

// Shadow measurement only: records forecast-vs-truth counters
// beside the old proof log. Never alerts, never changes a
// decision, never fetches. Every entry point is fail-safe.
final class ShadowProof {
    static final int MAX_QUEUE = 40;
    static final int MAX_LOG = 4000;
    static final long PENDING_TTL_MS = 3L * 3600 * 1000;

    // HIGH: <=20 km and <=60 min. MEDIUM: <=40 km and
    // <=90 min (METAR) / <=120 min (SYNOP). Else NONE.
    static String truthTier(double distKm, long ageMin, boolean synop) {
        if (distKm < 0 || ageMin < 0) return "NONE";
        if (distKm <= 20 && ageMin <= 60) return "HIGH";
        long medAge = synop ? 120 : 90;
        if (distKm <= 40 && ageMin <= medAge) return "MEDIUM";
        return "NONE";
    }

    // Static region cluster from lat/lon, no API.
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

    // Episode dedup: same hazard+cluster counts once until
    // the episode has been quiet for gapMs.
    static boolean episodeNew(long lastAt, long now, long gapMs) {
        return lastAt <= 0 || now - lastAt > gapMs;
    }

    // Pending forecast queue entry:
    // at|expiry|source|cluster|hazard|prob|onsetAt
    static String pendingEntry(long at, String source, String cluster,
            String hazard, double prob, long onsetAt) {
        return at + "|" + (at + PENDING_TTL_MS) + "|" + source + "|"
            + cluster + "|" + hazard + "|" + prob + "|" + onsetAt;
    }

    static boolean pendingExpired(String entry, long now) {
        try {
            long expiry = Long.parseLong(entry.split("\\|")[1]);
            return now > expiry;
        } catch (Exception e) { return true; }
    }

    // Compact counters per source|cluster|hazard bucket:
    // hit,falseAlarm,miss,unverifiable,lagSumMin,lagN,brierSum,brierN
    static String counterKey(String source, String cluster, String hazard) {
        return "shadow_c_" + source + "_" + cluster + "_" + hazard;
    }

    static void recordOutcome(SharedPreferences pr, String source,
            String cluster, String hazard, String outcome,
            long lagMin, boolean hasLag, double prob, int observed,
            boolean hasProb) {
        String key = counterKey(source, cluster, hazard);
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
        if ("HIT".equals(outcome)) c[0]++;
        else if ("FALSE_ALARM".equals(outcome)) c[1]++;
        else if ("MISS".equals(outcome)) c[2]++;
        else c[3]++; // UNVERIFIABLE / NONE truth: never in POD/FAR
        if (hasLag) { c[4] += lagMin; c[5]++; }
        if (hasProb && !"UNVERIFIABLE".equals(outcome)
                && !"NONE".equals(outcome)) {
            brierSum += brier(prob, observed);
            brierN++;
        }
        pr.edit().putString(key, c[0] + "," + c[1] + "," + c[2] + ","
            + c[3] + "," + c[4] + "," + c[5] + "," + brierSum + ","
            + brierN).apply();
    }

    // POD = hit/(hit+miss), FAR = falseAlarm/(hit+falseAlarm).
    // -1 when there is not enough truth to say.
    static double pod(long hit, long miss) {
        return hit + miss == 0 ? -1 : hit / (double) (hit + miss);
    }
    static double far(long hit, long falseAlarm) {
        return hit + falseAlarm == 0 ? -1
            : falseAlarm / (double) (hit + falseAlarm);
    }

    // PLACEHOLDERS (not yet measuring): radar echo truth hook,
    // PushReceiver lightning timestamp, real forecast onsetAt,
    // 9 Open-Meteo models and Rainbow as separate sources.
    // Until those land, pending rain expires UNVERIFIABLE and
    // no HIT/MISS/timing_lag/Brier is recorded from truth alone.
    //
    // Main shadow hook. Reuses data already fetched this check;
    // no API call, no alert, no decision change.
    // fogObserved: -1 unknown, 0 no, 1 yes (station-gated flag;
    // distance unknown here, so tier is MEDIUM at best).
    // thunderObserved: server Xweather push seen recently = 1;
    // absence is never FALSE_ALARM (cooldown/filter/offline).
    static void observe(Context ctx, double lat, double lon,
            boolean nowRaining, boolean thunderNow, int fogObserved,
            int rainProbNext) {
        try {
            SharedPreferences pr = WeatherEngine.p(ctx);
            long now = System.currentTimeMillis();
            String cluster = regionCluster(lat, lon);

            // Expire pending forecasts past TTL as UNVERIFIABLE
            // (truth never arrived; never matched to a later event).
            String queue = pr.getString("shadow_pending", "");
            List<String> keep = new ArrayList<>();
            if (queue.length() > 0) {
                for (String e : queue.split(";")) {
                    if (e.length() == 0) continue;
                    if (pendingExpired(e, now)) {
                        String[] f = e.split("\\|");
                        if (f.length >= 5)
                            recordOutcome(pr, f[2], f[3], f[4],
                                "UNVERIFIABLE", 0, false, 0, 0, false);
                    } else keep.add(e);
                }
            }
            // One pending rain forecast per episode window.
            long lastPending = pr.getLong("shadow_pending_rain_at_" + cluster, 0);
            if (episodeNew(lastPending, now, 90L * 60 * 1000)
                    && keep.size() < MAX_QUEUE) {
                keep.add(pendingEntry(now, "openmeteo_main", cluster,
                    "rain", rainProbNext / 100.0, now));
                pr.edit().putLong("shadow_pending_rain_at_" + cluster, now).apply();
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

            // Fog episode: station-gated observed flag only.
            // T-Td / forecast is never fog truth.
            if (fogObserved == 1) {
                long lastFog = pr.getLong("shadow_fog_episode_at", 0);
                if (episodeNew(lastFog, now, 3L * 3600 * 1000)) {
                    pr.edit().putLong("shadow_fog_episode_at", now).apply();
                    // Observed episode only: no HIT until a pending
                    // forecast matches it (POD/FAR stays clean).
                }
            }
            // Thunder: positive truth only from a seen server
            // lightning push; no push = NONE, never FALSE_ALARM.
            long lightningPushAt = pr.getLong("shadow_lightning_push_at", 0);
            if (lightningPushAt > 0 && now - lightningPushAt < 30L * 60 * 1000) {
                long lastTh = pr.getLong("shadow_thunder_episode_at", 0);
                if (episodeNew(lastTh, now, 60L * 60 * 1000)) {
                    pr.edit().putLong("shadow_thunder_episode_at", now).apply();
                    // Observed episode only: no HIT until a pending
                    // forecast matches it (POD/FAR stays clean).
                }
            }
        } catch (Throwable ignored) {
            // Shadow must never affect the real app.
        }
    }
}
