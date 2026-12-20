package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.os.Build;
public class Scheduler{
    public static void schedule(Context ctx){
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        Intent i=new Intent(ctx,AlarmReceiver.class);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2001,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        long trigger=System.currentTimeMillis()+15*60*1000;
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
        // because alerts are deduplicated for 2 hours.
        try{
            Intent i2=new Intent(ctx,AlarmReceiver.class);
            PendingIntent pi2=PendingIntent.getBroadcast(ctx,2002,i2,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,trigger,15*60*1000,pi2);
        }catch(Exception e){}
    }
}
