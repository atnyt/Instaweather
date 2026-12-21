package com.asif.abohawa;
import android.app.job.*;
import android.content.*;

// Net-return refresh while the app is closed: when a weather check
// fails (no internet), a JobScheduler job with a network constraint is
// armed. Android itself runs it as soon as a network comes back, even
// if the app process is dead (unless force-stopped), so saved-place
// data and sudden-change alerts recover immediately instead of
// waiting for the next 3-minute alarm. The in-app connectivity
// callback still handles the app-open case.
public class NetJobService extends JobService{
    static final int JOB_ID=3001;

    public static void schedule(Context ctx){
        try{
            JobScheduler js=(JobScheduler)ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if(js==null) return;
            JobInfo job=new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx,NetJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(60*1000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build();
            js.schedule(job);
        }catch(Exception e){}
    }

    public boolean onStartJob(final JobParameters params){
        final Context app=getApplicationContext();
        new Thread(new Runnable(){public void run(){
            boolean retry=false;
            try{
                String r=WeatherEngine.check(app,true);
                retry="error".equals(r);
            }catch(Exception e){ retry=true; }
            try{ Scheduler.schedule(app); }catch(Exception e){}
            jobFinished(params,retry);
        }}).start();
        return true; // work continues on the thread above
    }

    public boolean onStopJob(JobParameters params){
        return true; // reschedule: net went away again mid-check
    }
}
