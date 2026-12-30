package com.asif.abohawa;
import android.content.*;
import android.os.PowerManager;
import java.text.SimpleDateFormat;
import java.util.*;
public class AlarmReceiver extends BroadcastReceiver{
    // v4.95 screen toggles (pure): the toggle matching the
    // CURRENT screen state decides. The old expression
    // (interactive || sysScreenOff) ignored Screen-on OFF
    // entirely, so the alarm chain checked with the screen
    // on even when the user turned that system off. An
    // open emergency window still overrides, as before.
    static boolean screenCheckAllowedPure(boolean interactive,
            boolean screenOnToggle,boolean screenOffToggle,
            boolean emergencyWindow){
        if(emergencyWindow) return true;
        return interactive?screenOnToggle:screenOffToggle;
    }
    public void onReceive(Context ctx,Intent intent){
        if(intent!=null&&"com.asif.abohawa.RETENTION_DELETE"
                .equals(intent.getAction())){
            long at=System.currentTimeMillis();
            String rec=intent.getStringExtra("retention_tag")
                +"|"+intent.getIntExtra("retention_id",0)
                +"|"+intent.getStringExtra("retention_title")
                +"|"+at+"|"
                +intent.getLongExtra("retention_at",0);
            SharedPreferences rp=ctx.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            String old=rp.getString("retentionDeletes","");
            String all=(old.length()>0?old+";":"")+rec;
            String[] parts=all.split(";");
            if(parts.length>20){
                StringBuilder sb=new StringBuilder();
                for(int i=parts.length-20;i<parts.length;i++){
                    if(sb.length()>0) sb.append(';');
                    sb.append(parts[i]);
                }
                all=sb.toString();
            }
            rp.edit().putString("retentionDeletes",all)
                .putString("retentionDelete",rec).commit();
            android.util.Log.i("InstaweatherRetention",
                "deleted "+rec);
            return;
        }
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
        // v4.16 pending-poll backup alarm: re-arm first, then
        // fetch+show pending only. Never touches the check
        // chain, weather check or test alarms.
        if(intent!=null&&intent.getBooleanExtra("pending_poll",false)){
            final Context papp=ctx.getApplicationContext();
            try{
                SharedPreferences ppr0=papp.getSharedPreferences(
                    WeatherEngine.PREFS,Context.MODE_PRIVATE);
                ppr0.edit().putLong("pendingPollNextAt",0).apply();
                // v4.19: Prefetch OFF — a stale armed alarm
                // must not re-arm the chain (local held flush
                // below still runs; no network fetch).
                if(ppr0.getBoolean("sysPrefetch",true))
                    Scheduler.schedulePendingPoll(papp);
            }catch(Exception e){}
            final PendingResult ppr=goAsync();
            PowerManager ppm=(PowerManager)papp.getSystemService(Context.POWER_SERVICE);
            final PowerManager.WakeLock pwl=ppm!=null
                ?ppm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:pendingpoll"):null;
            if(pwl!=null) try{ pwl.setReferenceCounted(false); pwl.acquire(60000); }catch(Exception e){}
            new Thread(new Runnable(){public void run(){
                try{
                    SharedPreferences pr2=papp.getSharedPreferences(
                        WeatherEngine.PREFS,Context.MODE_PRIVATE);
                    long now=System.currentTimeMillis();
                    long iv=ListenerProbeService.pendingPollIntervalMs(
                        ListenerProbeService.lowBattery(papp),
                        pr2.getInt("prefetchFailStreak",0));
                    // Shared gate with listener poll.
                    if(pr2.getBoolean("sysPrefetch",true)
                            && !ServerWatch.isServerDown(papp)
                            && ListenerProbeService.shouldPendingPoll(
                                pr2.getLong("prefetchAt",0),now,iv)){
                        boolean[] ok=new boolean[1];
                        PendingAlerts.flushServerHoldOk(papp,
                            "pending-poll",false,
                            PendingAlerts.prefetchHold(
                                PendingAlerts.screenOffSoundOn(papp)),
                            ok);
                        SharedPreferences pr3=papp.getSharedPreferences(
                            WeatherEngine.PREFS,Context.MODE_PRIVATE);
                        pr3.edit().putInt("prefetchFailStreak",
                            ok[0]?0:pr3.getInt("prefetchFailStreak",0)+1)
                            .putLong("pendingPollAlarmAt",now)
                            .apply();
                    }else{
                        PendingAlerts.flushLocal(papp,now,
                            PendingAlerts.interactive(papp));
                    }
                }catch(Exception e){}
                finally{
                    try{if(pwl!=null&&pwl.isHeld())pwl.release();}catch(Exception e){}
                    try{ppr.finish();}catch(Exception e){}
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
                    // v4.94 phase4: flush thread joined inside
                    // this wake-lock/goAsync lifecycle, so the
                    // container cannot freeze it mid-flush when
                    // the alarm thread finishes first. Bounded:
                    // a hung fetch cannot hold the alarm forever.
                    Thread flushThread=new Thread(new Runnable(){
                        public void run(){
                        try{ PendingAlerts.flush(fapp,"alarm wake"); }
                        catch(Exception e){}
                    }});
                    flushThread.start();
                    try{ flushThread.join(60000); }
                    catch(Exception e){}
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
                    boolean checkAllowed=screenCheckAllowedPure(
                        PendingAlerts.interactive(app),
                        apr.getBoolean("sysScreenOn",true),
                        apr.getBoolean("sysScreenOff",true),
                        EmergencyCoordinator.isWindowOpen(app));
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
                    try{ SharedPreferences upr=app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE);
                        if(screenCheckAllowedPure(
                            PendingAlerts.interactive(app),
                            upr.getBoolean("sysScreenOn",true),
                            upr.getBoolean("sysScreenOff",true),false))
                            UpdateManager.check(app,false); }catch(Exception e){}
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
