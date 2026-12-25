package com.asif.abohawa;
import android.content.Context;
import android.hardware.*;
// v3.83 motion + barometer hints. HINT ONLY: never raises an
// alert by itself, never decides place. Significant motion just
// wakes reconcile (debounced); pressure drop only raises risk
// level for cadence. No false alert path.
public class MotionHint {
    private static boolean armed = false;
    private static boolean pressureArmed = false;
    // Pure: pressure drop >=3 hPa = weak storm hint (risk
    // only), and only inside a real time window: a reading
    // from days ago compared with now is not a sudden drop.
    static final long PRESSURE_WINDOW_MS = 3 * 3600 * 1000L;
    static boolean pressureDropHint(float prev, float now) {
        return prev > 0 && now > 0 && prev - now >= 3.0f;
    }
    static boolean pressureDropHint(float prev, float now,
            long prevAt, long nowMs) {
        return prevAt > 0 && nowMs >= prevAt
            && nowMs - prevAt <= PRESSURE_WINDOW_MS
            && pressureDropHint(prev, now);
    }
    public static synchronized void arm(final Context ctx) {
        if (armed) return;
        try {
            final Context app = ctx.getApplicationContext();
            SensorManager sm = (SensorManager)
                app.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return;
            Sensor sig = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION);
            if (sig != null) {
                armed = sm.requestTriggerSensor(new TriggerEventListener() {
                    public void onTrigger(TriggerEvent e) {
                        synchronized (MotionHint.class) { armed = false; }
                        try {
                            WeatherEngine.p(app).edit()
                                .putLong("motionAt", System.currentTimeMillis())
                                .apply();
                            Reconcile.wake(app, "motion");
                        } catch (Throwable ignored) {}
                        arm(app); // re-arm one-shot
                    }
                }, sig);
            }
            readPressure(app, sm);
        } catch (Throwable ignored) { armed = false; }
    }
    private static synchronized void readPressure(final Context app, SensorManager sm) {
        try {
            if (pressureArmed) return; // one listener only
            Sensor baro = sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
            if (baro == null) return; // weak optional: absent = nothing
            pressureArmed = true;
            final SensorManager fsm = sm;
            SensorEventListener l = new SensorEventListener() {
                public void onSensorChanged(SensorEvent e) {
                    try {
                        float hpa = e.values[0];
                        android.content.SharedPreferences pr = WeatherEngine.p(app);
                        float prev = pr.getFloat("pressureHpa", 0);
                        long prevAt = pr.getLong("pressureAt", 0);
                        long nowMs = System.currentTimeMillis();
                        pr.edit().putFloat("pressurePrevHpa", prev)
                            .putFloat("pressureHpa", hpa)
                            .putLong("pressureAt", nowMs)
                            .putBoolean("pressureDropHint",
                                pressureDropHint(prev, hpa,
                                    prevAt, nowMs)).apply();
                    } catch (Throwable ignored) {}
                    synchronized (MotionHint.class) { pressureArmed = false; }
                    try { fsm.unregisterListener(this); } catch (Throwable ignored) {}
                }
                public void onAccuracyChanged(Sensor s, int a) {}
            };
            if (!sm.registerListener(l, baro, SensorManager.SENSOR_DELAY_NORMAL))
                pressureArmed = false;
        } catch (Throwable ignored) { pressureArmed = false; }
    }
}
