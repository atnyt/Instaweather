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
// hours. While validated internet is already present schedule() is
// a no-op: arming then would fire immediately and loop. A failed
// check despite validated internet re-arms with a short latency
// instead, so it also cannot spin.
public class NetJobService extends JobService{
    static final int JOB_ID=3001;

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

    // Arm for the next net return. No-op while online (see above).
    public static void schedule(Context ctx){ schedule(ctx,0); }

    static void schedule(Context ctx,long minLatencyMs){
        try{
            if(minLatencyMs<=0&&hasValidatedInternet(ctx)) return;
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
        final Context app=getApplicationContext();
        new Thread(new Runnable(){public void run(){
            boolean retry=false;
            try{
                // Net came back but the app already refreshed (user
                // opened it first): do not fetch twice.
                long fetchedAt=0;
                try{
                    String ui=WeatherEngine.p(app).getString("uiData","");
                    if(ui.length()>0) fetchedAt=new JSONObject(ui).optLong("fetchedAt",0);
                }catch(Exception e){}
                if(System.currentTimeMillis()-fetchedAt>2*60*1000L){
                    String r=WeatherEngine.check(app,true);
                    retry="error".equals(r);
                    // Failed even with validated internet (server
                    // side): jobFinished(retry) below re-runs after
                    // the short backoff, never an instant refire loop.
                }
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
