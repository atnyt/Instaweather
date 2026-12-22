package com.asif.abohawa;
import android.content.*;
import android.os.PowerManager;
import java.text.SimpleDateFormat;
import java.util.*;
public class AlarmReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        // v3.72 emergency Stop action: sound thame, monitoring chole.
        if(intent!=null&&EmergencyCoordinator.ACTION_STOP
                .equals(intent.getAction())){
            EmergencyCoordinator.ack(ctx,"stop-action",intent.getStringExtra("emergency_id"));
            return;
        }
        // v3.77 delayed Emergency test exact alarm.
        if(intent!=null&&EmergencyTest.ACTION_FIRE
                .equals(intent.getAction())){
            // v3.78 wake lock + goAsync: fire record + loop
            // process morle majhpothe thambe na.
            final PendingResult epr=goAsync();
            final Context eapp=ctx.getApplicationContext();
            final String eid=intent.getStringExtra("emerg_test_id");
            PowerManager epm=(PowerManager)eapp.getSystemService(Context.POWER_SERVICE);
            final PowerManager.WakeLock ewl=epm!=null
                ?epm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:emergtest"):null;
            if(ewl!=null) try{ ewl.setReferenceCounted(false); ewl.acquire(90000); }catch(Exception e){}
            new Thread(new Runnable(){public void run(){
                try{ EmergencyTest.onAlarm(eapp,eid); }
                catch(Exception e){}
                finally{
                    try{if(ewl!=null&&ewl.isHeld())ewl.release();}catch(Exception e){}
                    try{epr.finish();}catch(Exception e){}
                }
            }}).start();
            return;
        }
        PendingAlerts.ensureRegistered(ctx);
        try{ EmergencyCoordinator.maybeRebind(ctx); }catch(Exception e){}
        final PendingResult pr=goAsync();
        final Context app=ctx.getApplicationContext();
        final boolean bgFinal=intent!=null && (intent.getBooleanExtra("bgtest_final",false)
            || intent.getBooleanExtra("bgtest",false));
        final boolean bgWatchdog=intent!=null
            && intent.getBooleanExtra("bgtest_watchdog",false);
        final long bgSession=intent!=null
            ? intent.getLongExtra("bgtest_session",0) : 0;
        final boolean alarmTest=intent!=null
            && intent.getBooleanExtra("alarmtest_final",false);
        final long alarmSession=intent!=null
            ? intent.getLongExtra("alarmtest_session",0) : 0;
        // Decisive alarm test: record the fire synchronously
        // BEFORE anything else, so no chain re-arm, weather
        // check or revival can mask whether this alarm lived.
        if(alarmTest){
            try{ AlarmTest.fired(app,alarmSession); }catch(Exception e){}
        }else{
            // A regular chain alarm inside the test window is
            // the same registry surviving: record, then recover
            // a test alarm that never fired.
            try{ AlarmTest.recordChainAlarm(app); }catch(Exception e){}
            try{ AlarmTest.recoverIfExpired(app); }catch(Exception e){}
        }
        // Re-arm the 15-minute chain FIRST: network work must never be able
        // to kill the chain if this process is stopped mid-check.
        try{ Scheduler.schedule(app); BgTest.recoverIfExpired(app); }catch(Exception e){}
        PowerManager pm=(PowerManager)app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl=pm!=null
            ?pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:check"):null;
        // Cap covers weather check + background health confirm
        // (two /health fetches + 5s); released in finally below.
        if(wl!=null) try{ wl.acquire(150000); }catch(Exception e){}
        new Thread(new Runnable(){public void run(){
            try{
                if(bgWatchdog){
                    // Pre-scheduled revival: only on stale heartbeat.
                    BgTest.watchdog(app,bgSession);
                }else if(alarmTest){
                    // Already recorded synchronously above; no
                    // weather check here (it would mask purity).
                }else if(bgFinal){
                    // Verdict from heartbeat log BEFORE notifying;
                    // no weather check here (it could revive a
                    // dead app and mask the result).
                    BgTest.finish(app,bgSession);
                }else{
                    // v3.64 alarm flush sobar age, alada thread-e:
                    // pending kokhono weather/health check-er
                    // pechone atkabe na.
                    final Context fapp=app;
                    new Thread(new Runnable(){public void run(){
                        try{ PendingAlerts.flush(fapp,"alarm wake"); }
                        catch(Exception e){}
                    }}).start();
                    // Revival: if Always-on should be running (server
                    // down / emergency window) but the service was
                    // killed, this alarm chain restarts it. revive()
                    // never renews the emergency window.
                    try{
                        if(AlwaysOnService.shouldBeOn(app)
                                && !BgTest.survivalPhase(app))
                            AlwaysOnService.revive(app);
                    }catch(Exception e){}
                    // Skip duplicate fetch if a check just ran (watchdog
                    // overlap). The gap follows the adaptive interval:
                    // risk2 alarms every 90s must not be swallowed by
                    // the old fixed 2-min gate; calm/emergency keep it.
                    SharedPreferences apr=app.getSharedPreferences(
                        WeatherEngine.PREFS,Context.MODE_PRIVATE);
                    long last=apr.getLong("lastCheck",0);
                    boolean checkAllowed=PendingAlerts.interactive(app)
                        ||apr.getBoolean("sysScreenOff",true)
                        ||EmergencyCoordinator.isWindowOpen(app);
                    long dupGapMs=Math.min(2*60*1000L,
                        Scheduler.alarmIntervalMs(app,apr)*3/4);
                    if(checkAllowed&&System.currentTimeMillis()-last>dupGapMs){
                        try{ WeatherEngine.check(app,true); }catch(Exception e){}
                    }
                    // Background local watchdog (~12-min throttle,
                    // /health only, no weather quota): server down
                    // confirmed -> Always-on on even with app
                    // closed; healthy twice -> off (no emergency).
                    // Skips with no validated internet, so offline
                    // never false-alarms. After the weather check
                    // above, and Always-on dedupes its first check
                    // against lastCheck: no duplicate fetch.
                    try{ ServerWatch.backgroundHealthCheck(app); }
                    catch(Exception e){}
                    // Update check last: weather + health first.
                    try{ if(PendingAlerts.interactive(app)||app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE).getBoolean("sysScreenOff",true)) UpdateManager.check(app,false); }catch(Exception e){}
                }
            }catch(Exception e){
            }finally{
                try{ Scheduler.schedule(app); }catch(Exception e){}
                try{if(wl!=null&&wl.isHeld())wl.release();}catch(Exception e){}
                try{ pr.finish(); }catch(Exception e){}
            }
        }}).start();
    }
}
