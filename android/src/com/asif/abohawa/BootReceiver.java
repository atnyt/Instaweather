package com.asif.abohawa;
import android.content.*;
import android.os.PowerManager;
public class BootReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        PendingAlerts.ensureRegistered(ctx);
        try{ EmergencyCoordinator.maybeRebind(ctx); }catch(Exception e){}
        String action=intent!=null?intent.getAction():null;
        // v4.94 phase4: clock/timezone/exact-alarm-permission
        // change re-arms chain + calendar (stored epochs and
        // inexact fallbacks are stale after such a change).
        if(Intent.ACTION_TIME_CHANGED.equals(action)
           ||Intent.ACTION_TIMEZONE_CHANGED.equals(action)
           ||"android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
               .equals(action)){
            try{ Scheduler.schedule(ctx); }catch(Exception e){}
            try{ BdCalendar.rescheduleAll(ctx); }catch(Exception e){}
            return;
        }
        if(!Intent.ACTION_BOOT_COMPLETED.equals(action)
           &&!"android.intent.action.MY_PACKAGE_REPLACED".equals(action)) return;
        final PendingResult pr=goAsync();
        final Context app=ctx.getApplicationContext();
        try{ UpdateManager.clearStalePending(app); }catch(Exception e){}
        // Alarms do not survive boot/update: force the
        // watchdog repeating alarm to re-arm in schedule().
        try{ app.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE).edit()
            .putLong("watchdogArmedAt",0).apply(); }catch(Exception e){}
        try{ Scheduler.schedule(app); }catch(Exception e){}
        try{ BdCalendar.rescheduleAll(app); }catch(Exception e){}
        try{ NetJobService.schedule(app); }catch(Exception e){}
        // Restore Always-on after reboot/update if it was needed;
        // otherwise clear the stale flag so Safe never lies.
        try{
            SharedPreferences sp=app.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            if(ServerWatch.isServerDown(app)
               ||System.currentTimeMillis()<sp.getLong("alwaysOnEmergencyUntil",0))
                AlwaysOnService.revive(app);
            else sp.edit().putBoolean("alwaysOn",false).apply();
        }catch(Exception e){}
        PowerManager pm=(PowerManager)app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl=pm!=null
            ?pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"abohawa:boot"):null;
        if(wl!=null) try{ wl.acquire(90000); }catch(Exception e){}
        Thread bootThread=new Thread(new Runnable(){public void run(){
            try{
                try{Reconcile.wake(app,"boot");}catch(Exception e){}
                try{PendingAlerts.flush(app,"boot wake");}catch(Exception e){}
                try{WeatherEngine.check(app,true);}catch(Exception e){}
                try{UpdateManager.check(app,true);}catch(Exception e){}
            }finally{
                try{ Scheduler.schedule(app); }catch(Exception e){}
                try{if(wl!=null&&wl.isHeld())wl.release();}catch(Exception e){}
                try{ pr.finish(); }catch(Exception e){}
            }
        }});
        try{ bootThread.start(); }
        catch(Throwable th){
            // Thread-start failure: finish the goAsync result
            // and release the wake lock instead of leaking
            // both until their timeouts.
            try{ Scheduler.schedule(app); }catch(Exception e){}
            try{if(wl!=null&&wl.isHeld())wl.release();}
            catch(Exception e){}
            try{ pr.finish(); }catch(Exception e){}
        }
    }
}
