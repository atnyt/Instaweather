package com.asif.abohawa;
import android.content.Context;
import android.hardware.*;
// v3.83 motion + barometer hints. HINT ONLY: never raises an
// alert by itself, never decides place. Significant motion just
// wakes reconcile (debounced); pressure drop only raises risk
// level for cadence. No false alert path.
public class MotionHint {
    private static boolean armed = false;
    // Pure: pressure drop >=3 hPa = weak storm hint (risk only).
    static boolean pressureDropHint(float prev, float now) {
        return prev > 0 && now > 0 && prev - now >= 3.0f;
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
    private static void readPressure(final Context app, SensorManager sm) {
        try {
            Sensor baro = sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
            if (baro == null) return; // weak optional: absent = nothing
            final SensorManager fsm = sm;
            SensorEventListener l = new SensorEventListener() {
                public void onSensorChanged(SensorEvent e) {
                    try {
                        float hpa = e.values[0];
                        android.content.SharedPreferences pr = WeatherEngine.p(app);
                        float prev = pr.getFloat("pressureHpa", 0);
                        pr.edit().putFloat("pressurePrevHpa", prev)
                            .putFloat("pressureHpa", hpa)
                            .putLong("pressureAt", System.currentTimeMillis())
                            .putBoolean("pressureDropHint",
                                pressureDropHint(prev, hpa)).apply();
                    } catch (Throwable ignored) {}
                    try { fsm.unregisterListener(this); } catch (Throwable ignored) {}
                }
                public void onAccuracyChanged(Sensor s, int a) {}
            };
            sm.registerListener(l, baro, SensorManager.SENSOR_DELAY_NORMAL);
        } catch (Throwable ignored) {}
    }
}
