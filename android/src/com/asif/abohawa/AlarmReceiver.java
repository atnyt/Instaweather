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
        if(wl!=null) try{ wl.acquire(90000); }catch(Exception e){}
        new Thread(new Runnable(){public void run(){
            try{
                if(bgTest){
                    String time=new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date());
                    boolean sent=WeatherEngine.notifyAlert(app,"Background test",
                        "Background test - "+time+". Background alerts are working, even with the app closed.",9002);
                    app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE).edit()
                        .putLong(sent?"bgTestFiredAt":"bgTestFailedAt",System.currentTimeMillis())
                        .remove("bgTestAt").apply();
                }else{
                    // Skip duplicate fetch if a check just ran (watchdog overlap).
                    long last=app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE)
                        .getLong("lastCheck",0);
                    if(System.currentTimeMillis()-last>2*60*1000){
                        try{ WeatherEngine.check(app,true); }catch(Exception e){}
                    }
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
