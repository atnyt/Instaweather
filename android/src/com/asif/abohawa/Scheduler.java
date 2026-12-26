package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.os.Build;
public class Scheduler{
    // schedule()/schedulePendingPoll() read-modify-write the
    // stored trigger + watchdog arming; synchronized so
    // parallel callers cannot push the chain out or starve
    // the watchdog.
    // Adaptive alarm-chain interval (pure, unit-tested). The old
    // fixed 3 min woke the phone 480x/day even when calm and on low
    // battery. Risk keeps the fast cadence (risk2 90s, risk1 3min,
    // same as the listener off-screen check); calm stretches to
    // 5 min, low battery stretches further. An open sev3 emergency
    // window is unchanged: exactly the old 3 min, whatever the
    // battery. Server push + listener remain the instant paths;
    // this chain is the local backup check.
    static long alarmIntervalMs(int risk,boolean lowBattery,
            boolean emergencyOpen){
        if(emergencyOpen) return 3*60*1000L;
        if(risk>=2) return lowBattery?3*60*1000L:90*1000L;
        if(risk==1) return lowBattery?5*60*1000L:3*60*1000L;
        return lowBattery?10*60*1000L:5*60*1000L;
    }
    static long alarmIntervalMs(Context ctx,SharedPreferences pr){
        int risk=System.currentTimeMillis()>pr.getLong("riskUntil",0)
            ?0:pr.getInt("riskLevel",0);
        boolean emerg=false;
        try{ emerg=EmergencyCoordinator.isWindowOpen(ctx); }
        catch(Exception e){}
        long iv=alarmIntervalMs(risk,
            ListenerProbeService.lowBattery(ctx),emerg);
        // v3.87 SUSPECT/BACKUP/RECOVERING: app is primary or
        // confirming, so the chain stays full speed (3 min,
        // 5 low battery) even in calm weather. NORMAL keeps
        // the adaptive cadence; the shadow gate inside the
        // engine saves the fetch quota.
        try{
            if(Outage.fullSpeed(ctx))
                iv=Math.min(iv,ListenerProbeService.lowBattery(ctx)
                    ?5*60*1000L:3*60*1000L);
        }catch(Exception e){}
        return iv;
    }
    // Keep the existing cadence: opening the app must NOT push the next
    // check into the future every time. A stored trigger still ahead
    // is kept, unless the adaptive interval just shrank (risk rose):
    // then it is pulled in, never pushed out.
    // v4.94 phase4: a just-fired trigger is only seconds
    // overdue; treating it as missed re-armed +10s forever
    // (10s loop). Catch-up +10s only when overdue by more
    // than a whole interval (genuinely missed alarm).
    static long nextTriggerPure(long next,long now,long interval){
        if(next>now) return Math.min(next,now+interval);
        if(next>0&&now-next>interval) return now+10000;
        return now+interval;
    }
    public static synchronized void schedule(Context ctx){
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
        long interval=alarmIntervalMs(ctx,pr);
        // v4.92 overdue stored trigger fires soon, not a full
        // interval later (missed alarm recovery)
        long trigger=nextTriggerPure(next,now,interval);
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
        schedulePendingPoll(ctx);
        // Durable companion fallback: recheck due entries
        // AND re-arm per-control alarms (boot/update/clock
        // change loses alarms; schedule() runs on all).
        try{ PushReceiver.checkPendingCompanionsAsync(ctx); }
        catch(Exception ignored){}
        try{ PushReceiver.rearmCompanionAlarms(ctx); }
        catch(Exception ignored){}
        // Backup repeating watchdog, offset so it does not duplicate the
        // exact alarm: if the one-shot chain is killed, this revives it.
        // Its period follows the adaptive interval (calm/low battery
        // wakes half as often as the old fixed 6 min; risk/emergency
        // keeps 6 min).
        try{
            Intent i2=new Intent(ctx,AlarmReceiver.class);
            PendingIntent pi2=PendingIntent.getBroadcast(ctx,2002,i2,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            // Cap the watchdog period: low-battery calm
            // stretched it to 20 min, delaying revival of
            // a dead chain far past usefulness.
            long watchdogMs=Math.min(12*60*1000L,
                Math.max(6*60*1000L,2*interval));
            // Re-arming on every schedule() would keep pushing
            // the watchdog first-fire forward and starve it.
            long armedAt=pr.getLong("watchdogArmedAt",0);
            long armedMs=pr.getLong("watchdogArmedMs",0);
            long firstAt=pr.getLong("watchdogFirstAt",0);
            if(watchdogRearmPure(armedAt,armedMs,watchdogMs,now)){
                // Preserve the original phase grid: the next
                // fire is the next grid point, never pushed
                // out by this re-arm. v5.01-A period change
                // (risk flapping) keeps the EARLIEST grid
                // point of old/new periods, so repeated
                // re-arms cannot starve the watchdog.
                long phase=watchdogPhasePure(firstAt,now,watchdogMs);
                if(firstAt>0&&armedMs>0&&armedMs!=watchdogMs)
                    phase=Math.min(phase,
                        watchdogPhasePure(firstAt,now,armedMs));
                if(firstAt<=0) phase=trigger+2*60*1000;
                am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                    phase,watchdogMs,pi2);
                pr.edit().putLong("watchdogArmedAt",now)
                    .putLong("watchdogArmedMs",watchdogMs)
                    .putLong("watchdogFirstAt",phase).apply();
            }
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
    public static synchronized void scheduleRevival(Context ctx){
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
    // v4.16 pending-poll alarm backup: if the listener is
    // dead/frozen, an exact alarm every ~60s (120s low
    // battery) fetches server pending and shows it at once.
    // Separate request code/action: the 3-min check chain
    // and its tests are untouched. Shared prefetchAt gate
    // stops poll+alarm double-fetch in the same minute.
    static long pendingPollAlarmMs(boolean lowBattery){
        return lowBattery?2*60*1000L:60*1000L;
    }
    // Pure: stored trigger is kept only inside one interval;
    // a far-future stored time (clock moved back, interval
    // shrank) is pulled in, never trusted as-is.
    static long pendingPollTriggerPure(long next,long now,
            long intervalMs){
        // Future trigger kept (never pushed out). Just-fired
        // (overdue within one interval) re-anchors to the
        // next interval -- a +5s catch-up there made every
        // poll reschedule 5s later forever. Genuinely missed
        // (overdue by more than an interval) catches up in
        // 5s once; the stored future trigger then holds.
        if(next>now) return Math.min(next,now+intervalMs);
        if(next>0&&now-next>intervalMs) return now+5000;
        return now+intervalMs;
    }
    // Watchdog repeat phase: next fire on the original
    // phase grid, never pushed out by re-arming.
    static long watchdogPhasePure(long firstAt,long now,long periodMs){
        // Clock-back: a phase far in the future would
        // starve the watchdog; pull it to the near grid.
        if(firstAt>now+periodMs) return now+2*60*1000L;
        if(firstAt>now) return firstAt;
        if(firstAt<=0||periodMs<=0) return now+2*60*1000L;
        long k=(now-firstAt)/periodMs+1;
        return firstAt+k*periodMs;
    }
    // Re-arm the repeating watchdog only when its period
    // changed or the last arming is a full period old
    // (update/permission cancellation recovery). Re-arming
    // on every schedule() reset the repeat phase and could
    // starve the watchdog indefinitely.
    static boolean watchdogRearmPure(long armedAt,long armedMs,
            long watchdogMs,long now){
        if(armedAt<=0||armedMs!=watchdogMs) return true;
        // Clock moved back: armedAt is in the future and
        // now-armedAt stays negative for hours, starving
        // the watchdog. Re-arm on any future arming stamp.
        if(armedAt>now) return true;
        return now-armedAt>=watchdogMs;
    }
    public static synchronized void schedulePendingPoll(Context ctx){
        try{
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        SharedPreferences pr=ctx.getSharedPreferences(
            WeatherEngine.PREFS,Context.MODE_PRIVATE);
        // v4.19: Prefetch OFF is absolute — cancel any armed
        // pending-poll alarm instead of letting it wake/fetch.
        if(!pr.getBoolean("sysPrefetch",true)){
            try{
                Intent ci=new Intent(ctx,AlarmReceiver.class);
                ci.setAction("com.asif.abohawa.PENDING_POLL");
                PendingIntent cpi=PendingIntent.getBroadcast(ctx,2030,ci,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                am.cancel(cpi);
            }catch(Exception e){}
            pr.edit().putLong("pendingPollNextAt",0).apply();
            return;
        }
        long now=System.currentTimeMillis();
        long next=pr.getLong("pendingPollNextAt",0);
        // Re-arm at the stored trigger even when it is ahead:
        // alarms are cancelled on app update / permission
        // change while the pref survives (same rule as the
        // main chain). Same PendingIntent + same trigger
        // keeps the cadence, never pushes it out.
        long trigger=pendingPollTriggerPure(next,now,
            pendingPollAlarmMs(
                ListenerProbeService.lowBattery(ctx)));
        Intent i=new Intent(ctx,AlarmReceiver.class);
        i.setAction("com.asif.abohawa.PENDING_POLL");
        i.putExtra("pending_poll",true);
        PendingIntent pi=PendingIntent.getBroadcast(ctx,2030,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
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
        pr.edit().putLong("pendingPollNextAt",ok?trigger:0).apply();
        }catch(Exception e){}
    }
    // v5.01-A durable companion fallback alarm: fires the
    // CalendarReminderReceiver companion_check branch at
    // the fallback deadline even if the process died.
    public static synchronized void scheduleCompanionCheck(
            Context ctx,long at){
        scheduleCompanionCheck(ctx,at,null);
    }
    // Per-control PendingIntent (unique request code +
    // data URI): several companions in flight must not
    // overwrite each other's fallback deadline.
    public static synchronized void scheduleCompanionCheck(
            Context ctx,long at,String controlId){
        try{
        AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        Intent i=new Intent(ctx,CalendarReminderReceiver.class);
        i.setAction("com.asif.abohawa.COMPANION_CHECK");
        i.putExtra("companion_check",true);
        int req=2031;
        if(controlId!=null&&controlId.length()>0){
            i.setData(android.net.Uri.parse(
                "abohawa://companion/"
                +android.net.Uri.encode(controlId)));
            req=2100+((controlId.hashCode()
                &Integer.MAX_VALUE)%800);
        }
        PendingIntent pi=PendingIntent.getBroadcast(ctx,req,i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        long trigger=Math.max(at,System.currentTimeMillis()+1000);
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
