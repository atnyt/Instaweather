package com.asif.abohawa;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.content.SharedPreferences;

// Expedited-job half of the v3.53 API-stack test: records when
// the system actually ran it and revives Always-on if it
// should be on. No weather fetch here (the Always-on loop and
// alarm chain own checks); this only proves whether the
// expedited path reaches the app inside the container.
public class ApiJobService extends JobService {
    public boolean onStartJob(JobParameters params) {
        try {
            Context app = getApplicationContext();
            SharedPreferences pr = ApiTest.prefs(app);
            pr.edit()
                .putLong("apiTestExpeditedFiredAt",
                    System.currentTimeMillis())
                .putBoolean("apiTestExpeditedScreenOff",
                    ApiTest.screenOff(app))
                .putString("apiTestExpeditedState", "fired")
                .apply();
            if (AlwaysOnService.shouldBeOn(app)
                    && !BgTest.survivalPhase(app))
                AlwaysOnService.revive(app);
        } catch (Exception ignored) {}
        jobFinished(params, false);
        return false;
    }
    public boolean onStopJob(JobParameters params) {
        return false; // one-shot test job; do not reschedule
    }
}
