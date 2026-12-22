package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.os.Build;
public class Scheduler{
    // Keep the existing cadence: opening the app must NOT push the next
    // check 15 minutes into the future every time. Only (re)schedule when
    // there is no live alarm or its time has already passed (alarm fired,
    // boot, first run).
    public static void schedule(Context ctx){
        try{
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        Intent i=new Intent(ctx,AlarmReceiver.class);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2001,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        SharedPreferences pr=ctx.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE);
        long next=pr.getLong("nextCheckAt",0);
        long now=System.currentTimeMillis();
        // Never trust PendingIntent existence: alarms are cancelled on app
        // update / permission change while the PI survives. Always re-arm,
        // at the stored time if it is still ahead (cadence preserved).
        long trigger=(next>now&&next<=now+3*60*1000)?next:now+3*60*1000;
        boolean ok=false;
        try{
            if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms()){
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi); ok=true;
            }else if(Build.VERSION.SDK_INT>=23){
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi); ok=true;
            }else{
                am.set(AlarmManager.RTC_WAKEUP,trigger,pi); ok=true;
            }
        }catch(Exception e){
            try{am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi); ok=true;}catch(Exception e2){}
        }
        pr.edit().putLong("nextCheckAt",ok?trigger:0).apply();
        // Backup repeating watchdog, offset so it does not duplicate the
        // exact alarm: if the one-shot chain is killed, this revives it.
        try{
            Intent i2=new Intent(ctx,AlarmReceiver.class);
            PendingIntent pi2=PendingIntent.getBroadcast(ctx,2002,i2,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,trigger+2*60*1000,6*60*1000,pi2);
        }catch(Exception e){}
        }catch(Exception e){}
    }

    // Background alert test: one exact alarm 10 seconds from now that fires
    // the same sound+popup path as a real sudden-change alert. Separate
    // request code + action so it never disturbs the 15-minute check chain.
    // Returns the trigger time (epoch millis).
    public static long scheduleBackgroundTest(Context ctx){
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return -1;
        Intent i=new Intent(ctx,AlarmReceiver.class);
        i.setAction("com.asif.abohawa.BACKGROUND_TEST");
        i.putExtra("bgtest",true);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2003,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        // 20 seconds: enough time to remove the app from recents
        // AND lock the screen, so one click tests both together.
        long trigger=System.currentTimeMillis()+20*1000;
        boolean ok=false;
        // User-requested test must fire with screen off / app closed.
        // setExactAndAllowWhileIdle is quota-limited in Doze (the
        // 3-minute check chain can exhaust it), so the system deferred
        // this test until screen-on. setAlarmClock is the critical,
        // never-adjusted alarm class: system leaves low-power mode to
        // deliver it. Only this 10-second test uses it, never the
        // regular chain (that would leave a permanent alarm icon).
        try{
            Intent show=new Intent(ctx,MainActivity.class);
            PendingIntent showPi=PendingIntent.getActivity(ctx,2004,show,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(trigger,showPi),pi);
            ok=true;
        }catch(Exception e){
            try{
                if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms()){
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi); ok=true;
                }else if(Build.VERSION.SDK_INT>=23){
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi); ok=true;
                }
            }catch(Exception e2){}
        }
        if(!ok) return -1;
        ctx.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE)
            .edit().putLong("bgTestAt",trigger)
            // Process id at arm time: if the alarm fires in a new
            // process, the app really was removed/killed in between.
            .putInt("bgTestPid",android.os.Process.myPid())
            .putBoolean("bgTestDestroyed",false)
            .remove("bgTestScreen").remove("bgTestRemoved").apply();
        return trigger;
    }
    // Immediate Always-on revival (onTaskRemoved / service killed
    // while server down or emergency window): one-shot alarm about
    // 8 seconds out, exact when allowed, separate request code so
    // it never disturbs the 3-minute check chain. AlarmReceiver
    // restarts Always-on if it should be running; its weather
    // check stays deduped by lastCheck, so no duplicate fetch.
    // Limit: exact alarms are Doze-quota limited and a force-stop
    // or container host kill can still block delivery.
    public static void scheduleRevival(Context ctx){
        try{
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        Intent i=new Intent(ctx,AlarmReceiver.class);
        i.setAction("com.asif.abohawa.ALWAYS_ON_REVIVAL");
        i.putExtra("revival",true);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2005,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        long trigger=System.currentTimeMillis()+8*1000;
        try{
            if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
            else if(Build.VERSION.SDK_INT>=23)
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
            else
                am.set(AlarmManager.RTC_WAKEUP,trigger,pi);
        }catch(Exception e){
            try{am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);}
            catch(Exception e2){}
        }
        }catch(Exception e){}
    }
    public static boolean canExact(Context ctx){
        try{
            AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
            return Build.VERSION.SDK_INT<31 || am.canScheduleExactAlarms();
        }catch(Exception e){ return false; }
    }
}
