package com.asif.abohawa;
import android.content.*;
import android.os.PowerManager;
public class AlarmReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        final PendingResult pr=goAsync();
        final Context app=ctx.getApplicationContext();
        PowerManager pm=(PowerManager)app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:check");
        wl.acquire(60000);
        new Thread(new Runnable(){public void run(){
            try{ WeatherEngine.check(app); }catch(Exception e){}
            try{ UpdateManager.check(app,false); }catch(Exception e){}
            Scheduler.schedule(app);
            try{if(wl.isHeld())wl.release();}catch(Exception e){}
            pr.finish();
        }}).start();
    }
}
