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

    // Background test v3.46: one click starts the REAL
    // Always-on emergency path for 3 minutes (see BgTest).
    // Returns the result time (test end), or -1 on failure.
    public static long scheduleBackgroundTest(Context ctx){
        return BgTest.start(ctx);
    }
    public static long scheduleBackgroundTest(Context ctx,String mode){
        return BgTest.start(ctx,mode);
    }
    // Pre-scheduled test alarms, armed at click time before the
    // service starts: watchdogs at 60/90/120/150s revive only
    // on a stale heartbeat; the final alarm-clock alarm at the
    // test end posts the verdict. Separate request codes so the
    // 3-minute check chain is never disturbed. Alarm-clock
    // class only for the final result (never the regular
    // chain: that would leave a permanent alarm icon).
    public static boolean scheduleBackgroundTestAlarms(
            Context ctx,long session,long end){
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return false;
        long start=System.currentTimeMillis();
        int[] watchdogSec={60,90,120,150};
        for(int k=0;k<watchdogSec.length;k++){
            Intent i=new Intent(ctx,AlarmReceiver.class);
            i.setAction("com.asif.abohawa.BACKGROUND_TEST_WATCHDOG");
            i.putExtra("bgtest_watchdog",true);
            i.putExtra("bgtest_session",session);
            PendingIntent pi=PendingIntent.getBroadcast(ctx,2010+k,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            long trigger=start+watchdogSec[k]*1000L;
            try{
                if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms())
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
                else if(Build.VERSION.SDK_INT>=23)
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
                else am.set(AlarmManager.RTC_WAKEUP,trigger,pi);
            }catch(Exception e){
                try{am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);}
                catch(Exception e2){}
            }
        }
        // Extra final alarms 195/225s if first missed
        for(int k=0;k<2;k++){ Intent ix=new Intent(ctx,AlarmReceiver.class); ix.setAction("com.asif.abohawa.BACKGROUND_TEST"); ix.putExtra("bgtest_final",true); ix.putExtra("bgtest_session",session); PendingIntent pix=PendingIntent.getBroadcast(ctx,2014+k,ix,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE); try{ if(Build.VERSION.SDK_INT>=31&&am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,end+(k==0?15000:45000),pix); else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,end+(k==0?15000:45000),pix);}catch(Exception e){} }
        Intent i=new Intent(ctx,AlarmReceiver.class);
        i.setAction("com.asif.abohawa.BACKGROUND_TEST");
        i.putExtra("bgtest_final",true);
        i.putExtra("bgtest_session",session);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2003,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        try{
            Intent show=new Intent(ctx,MainActivity.class);
            PendingIntent showPi=PendingIntent.getActivity(ctx,2004,show,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(end,showPi),pi);
            return true;
        }catch(Exception e){
            try{
                if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms()){
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,end,pi);
                    return true;
                }else if(Build.VERSION.SDK_INT>=23){
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,end,pi);
                    return true;
                }
            }catch(Exception e2){}
        }
        return false;
    }
    // Decisive alarm test v3.48: ONE alarm-clock alarm only
    // (see AlarmTest). Alarm-clock class is the strongest
    // delivery Android offers and is exactly what a revival
    // chain would need; no watchdog/backup alarm is armed, so
    // a fire proves this single alarm survived. Separate
    // request codes, regular chain untouched.
    public static boolean scheduleAlarmTest(
            Context ctx,long session,long due){
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return false;
        Intent i=new Intent(ctx,AlarmReceiver.class);
        i.setAction("com.asif.abohawa.ALARM_TEST");
        i.putExtra("alarmtest_final",true);
        i.putExtra("alarmtest_session",session);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2020,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        try{
            Intent show=new Intent(ctx,MainActivity.class);
            PendingIntent showPi=PendingIntent.getActivity(ctx,2021,show,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(due,showPi),pi);
            return true;
        }catch(Exception e){
            try{
                if(Build.VERSION.SDK_INT>=31 && am.canScheduleExactAlarms()){
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,due,pi);
                    return true;
                }else if(Build.VERSION.SDK_INT>=23){
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,due,pi);
                    return true;
                }
            }catch(Exception e2){}
        }
        return false;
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
