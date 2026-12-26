package com.asif.abohawa;
import android.app.job.*;
import android.content.*;
import android.net.*;
import android.os.Build;
import org.json.JSONObject;

// Net-return refresh while the app is closed. v3.31: the job is
// armed whenever the phone is offline (after every check, on app
// open, on boot), not only after a failed check, so a night with no
// background check at all no longer misses the morning net return.
// The constraint asks for VALIDATED internet (real internet, not
// just a router/data icon) where the platform supports it, so the
// job is not wasted on a dead network and then backed off for
// hours. v3.33 closes the remaining gap: while online the job is
// still armed, with a 10-minute minimum latency, instead of not
// armed at all. Arming with zero latency online would fire at
// once and loop; the latency job instead sits pending, so if net
// drops at night with no code running and returns in the morning,
// the already-armed job fires on the return. Every check/app-open
// re-arms it (pushing the latency out), so while the normal alarm
// chain lives it never fires; if that chain dies it also acts as
// a slow backup check. A failed check despite validated internet
// re-arms with a short latency, so it cannot spin either.
public class NetJobService extends JobService{
    static final int JOB_ID=3001;
    private volatile int jobGen=0;

    static boolean hasValidatedInternet(Context ctx){
        try{
            ConnectivityManager cm=(ConnectivityManager)
                ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if(cm==null) return false;
            if(Build.VERSION.SDK_INT>=23){
                Network n=cm.getActiveNetwork();
                if(n==null) return false;
                NetworkCapabilities cap=cm.getNetworkCapabilities(n);
                return cap!=null
                    &&cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    &&cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            }
            NetworkInfo ni=cm.getActiveNetworkInfo();
            return ni!=null&&ni.isConnected();
        }catch(Exception e){ return false; }
    }

    // Latency for the armed job: offline = fire the moment net
    // returns; online = pending backup (see header). Pure.
    static long netJobLatencyMs(boolean online){
        return online?10L*60*1000:0;
    }
    // Arm for the next net return (always armed; see header).
    public static void schedule(Context ctx){
        schedule(ctx,netJobLatencyMs(hasValidatedInternet(ctx)));
    }

    static void schedule(Context ctx,long minLatencyMs){
        try{
            JobScheduler js=(JobScheduler)ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if(js==null) return;
            JobInfo.Builder b=new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx,NetJobService.class))
                .setPersisted(true)
                // Short backoff: 30 s, doubling, instead of the old
                // 60 s start that could stretch toward hours.
                .setBackoffCriteria(30*1000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL);
            if(minLatencyMs>0) b.setMinimumLatency(minLatencyMs);
            boolean built=false;
            if(Build.VERSION.SDK_INT>=28){
                try{
                    NetworkRequest req=new NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        .build();
                    b.setRequiredNetwork(req);
                    built=true;
                }catch(Exception e){ built=false; }
            }
            if(!built) b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            js.schedule(b.build());
        }catch(Exception e){}
    }

    public boolean onStartJob(final JobParameters params){
        PendingAlerts.ensureRegistered(this);
        try{ EmergencyCoordinator.maybeRebind(this); }catch(Exception e){}
        final int gen=++jobGen;
        final Context app=getApplicationContext();
        Thread jobThread=new Thread(new Runnable(){public void run(){
            boolean retry=false;
            try{
                // Net return is also an Always-on revival point.
                try{
                    android.content.SharedPreferences sp=app.getSharedPreferences(
                        WeatherEngine.PREFS,Context.MODE_PRIVATE);
                    if((ServerWatch.isServerDown(app)
                       ||System.currentTimeMillis()
                           <sp.getLong("alwaysOnEmergencyUntil",0))
                       && !BgTest.survivalPhase(app))
                        AlwaysOnService.revive(app);
                }catch(Exception e){}
                // Net came back but the app already refreshed (user
                // opened it first): do not fetch twice.
                long fetchedAt=0;
                try{
                    String ui=WeatherEngine.p(app).getString("uiData","");
                    if(ui.length()>0) fetchedAt=new JSONObject(ui).optLong("fetchedAt",0);
                }catch(Exception e){}
                // v3.56 net-return wake: pending first, then check.
                if(gen!=jobGen) return; // v4.94 stopped mid-work
                try{ Reconcile.wake(app,"net-return"); }catch(Exception e){}
                // Net return is the recovery moment: probe now
                // (BACKUP -> RECOVERING -> journal ack path).
                try{ ServerWatch.maybeProbeAsync(app,"net-return",true); }catch(Exception e){}
                if(gen!=jobGen) return;
                try{ PendingAlerts.flush(app,"net wake"); }
                catch(Exception e){}
                if(fetchedAt<=0
                        ||fetchedAt>System.currentTimeMillis()
                        ||System.currentTimeMillis()-fetchedAt>2*60*1000L){
                    if(gen!=jobGen) return;
                    String r=WeatherEngine.check(app,true);
                    retry="error".equals(r);
                    // Failed even with validated internet (server
                    // side): jobFinished(retry) below re-runs after
                    // the short backoff, never an instant refire loop.
                }
            }catch(Exception e){ retry=true; }
            if(gen!=jobGen) return; // stopped: system reschedules
            try{ Scheduler.schedule(app); }catch(Exception e){}
            // Re-arm the pending net-return job for the next drop,
            // unless the system retry (backoff) already will.
            if(!retry) try{ NetJobService.schedule(app); }catch(Exception e){}
            jobFinished(params,retry);
        }});
        try{ jobThread.start(); }
        catch(Throwable th){
            // Thread-start failure: finish the job (retry via
            // backoff) instead of returning true for work
            // that will never run or finish.
            try{ jobFinished(params,true); }catch(Exception e){}
            return false;
        }
        return true; // work continues on the thread above
    }

    public boolean onStopJob(JobParameters params){
        jobGen++; // stale worker must not finish/re-arm this job
        return true; // reschedule: net went away again mid-check
    }
}
