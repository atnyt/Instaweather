package com.asif.abohawa;
import android.content.*;
import android.os.PowerManager;
import java.text.SimpleDateFormat;
import java.util.*;
public class AlarmReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        final PendingResult pr=goAsync();
        final Context app=ctx.getApplicationContext();
        final boolean bgTest=intent!=null && intent.getBooleanExtra("bgtest",false);
        // Re-arm the 15-minute chain FIRST: network work must never be able
        // to kill the chain if this process is stopped mid-check.
        try{ Scheduler.schedule(app); }catch(Exception e){}
        PowerManager pm=(PowerManager)app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl=pm!=null
            ?pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:check"):null;
        // Cap covers weather check + background health confirm
        // (two /health fetches + 5s); released in finally below.
        if(wl!=null) try{ wl.acquire(150000); }catch(Exception e){}
        new Thread(new Runnable(){public void run(){
            try{
                if(bgTest){
                    String time=new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date());
                    SharedPreferences pr=app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE);
                    // Measure BEFORE notifying: the popup itself can
                    // wake the screen, which must not flip the result.
                    boolean screenOff=pm!=null && !pm.isInteractive();
                    boolean removed=pr.getBoolean("bgTestDestroyed",false)
                        || (pr.getInt("bgTestPid",0)!=0
                            && pr.getInt("bgTestPid",0)!=android.os.Process.myPid());
                    String screenLine="Screen off: "+(screenOff?"PASS":"FAIL (screen was on)");
                    String removeLine="App removed: "+(removed?"PASS":"FAIL (app was not removed)");
                    boolean sent=WeatherEngine.notifyAlert(app,"Background test",
                        screenLine+"\n"+removeLine+"\nBackground test - "+time+".",9002);
                    pr.edit()
                        .putLong(sent?"bgTestFiredAt":"bgTestFailedAt",System.currentTimeMillis())
                        .putString("bgTestScreen",screenLine)
                        .putString("bgTestRemoved",removeLine)
                        .remove("bgTestAt").apply();
                }else{
                    // Revival: if Always-on should be running (server
                    // down / emergency window) but the service was
                    // killed, this alarm chain restarts it. revive()
                    // never renews the emergency window.
                    try{
                        if(AlwaysOnService.shouldBeOn(app))
                            AlwaysOnService.revive(app);
                    }catch(Exception e){}
                    // Skip duplicate fetch if a check just ran (watchdog overlap).
                    long last=app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE)
                        .getLong("lastCheck",0);
                    if(System.currentTimeMillis()-last>2*60*1000){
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
                    try{ UpdateManager.check(app,false); }catch(Exception e){}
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
