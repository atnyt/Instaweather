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
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        Intent i=new Intent(ctx,AlarmReceiver.class);
        PendingIntent existing=PendingIntent.getBroadcast(ctx,2001,i,
            PendingIntent.FLAG_NO_CREATE|PendingIntent.FLAG_IMMUTABLE);
        SharedPreferences pr=ctx.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE);
        long next=pr.getLong("nextCheckAt",0);
        long now=System.currentTimeMillis();
        if(existing!=null && next>now+30*1000) return; // cadence already running
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2001,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        long trigger=now+15*60*1000;
        pr.edit().putLong("nextCheckAt",trigger).apply();
        try{
            if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms()){
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
            }else if(Build.VERSION.SDK_INT>=23){
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
            }else{
                am.set(AlarmManager.RTC_WAKEUP,trigger,pi);
            }
        }catch(Exception e){
            try{am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);}catch(Exception e2){}
        }
        // Backup repeating alarm: if the exact one-shot chain is killed by the
        // container/system, this keeps checks going. Duplicate checks are safe
        // because check() is synchronized and alerts are deduplicated for 2 hours.
        try{
            Intent i2=new Intent(ctx,AlarmReceiver.class);
            PendingIntent pi2=PendingIntent.getBroadcast(ctx,2002,i2,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,trigger,15*60*1000,pi2);
        }catch(Exception e){}
    }
}
