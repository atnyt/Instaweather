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
        PowerManager pm=(PowerManager)app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:check");
        wl.acquire(60000);
        new Thread(new Runnable(){public void run(){
            if(bgTest){
                // Same sound+popup path as a real sudden-change alert.
                String time=new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date());
                app.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE).edit()
                    .putLong("bgTestFiredAt",System.currentTimeMillis())
                    .remove("bgTestAt").apply();
                WeatherEngine.notifyAlert(app,"Background test",
                    "Background test - "+time+". Background alerts are working, even with the app closed.",9002);
                Scheduler.schedule(app);
            }else{
                try{ WeatherEngine.check(app,true); }catch(Exception e){}
                try{ UpdateManager.check(app,false); }catch(Exception e){}
                Scheduler.schedule(app);
            }
            try{if(wl.isHeld())wl.release();}catch(Exception e){}
            pr.finish();
        }}).start();
    }
}
