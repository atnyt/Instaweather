package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.media.RingtoneManager;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

// v4.47 calendar reminder. Same Instaweather alert
// sound/popup path as weather (notifyAlertSev), phone rules
// (silent/vibrate/DND) still apply; eventKey dedupe vs the
// server FCM backup copy so one sound only. Important
// events use the dedicated alarm channel; normal reminders
// stay on the standard path. ALL calendar reminders
// (normal, important, server backup) are lock-screen
// PRIVATE consistently.
public class CalendarReminderReceiver extends BroadcastReceiver{
    // Stable notification id from the eventKey alone, so
    // the phone alarm and the server backup copy address
    // the same notification (never two tray entries).
    static int stableNid(String eventKey){
        String k=eventKey==null?"":eventKey;
        // v5.01-A wider slot: 90k hash slots collided
        // distinct events onto one untagged important
        // notification, replacing each other.
        return 740000+((k.hashCode()&Integer.MAX_VALUE)%900000);
    }
    // v5.01-A claim is NOT shown: an in-flight claim (TTL
    // 4 min, covering deferred sound) stops the phone
    // alarm and server backup racing into two sounds,
    // but shown is marked only after confirmed delivery.
    // Failure/blocked/deferred-dropped releases the claim
    // so the server backup (or a later catch-up) can
    // still deliver; process death lets the claim expire
    // instead of burning the reminder forever.
    static final long CLAIM_TTL_MS=4*60*1000L;
    static boolean claimShown(Context ctx,String eventKey){
        if(eventKey==null||eventKey.length()==0) return true;
        synchronized(BdCalendar.class){
            if(BdCalendar.wasShown(ctx,eventKey)) return false;
            String canon=BdCalendar.canonicalShownKey(eventKey);
            SharedPreferences pr=ctx.getSharedPreferences(
                BdCalendar.PREFS,Context.MODE_PRIVATE);
            long now=System.currentTimeMillis();
            StringBuilder sb=new StringBuilder();
            for(String e:pr.getString("calendarClaims","")
                    .split(";")){
                int at=e.lastIndexOf('@'); if(at<=0) continue;
                try{
                    long ts=Long.parseLong(e.substring(at+1));
                    if(now-ts>=CLAIM_TTL_MS) continue;
                }catch(Exception ignored){ continue; }
                if(BdCalendar.shownEntryMatches(
                        e.substring(0,at),canon)) return false;
                if(sb.length()>0) sb.append(';');
                sb.append(e);
            }
            if(sb.length()>0) sb.append(';');
            sb.append(BdCalendar.encShownKey(canon))
              .append('@').append(now);
            pr.edit().putString("calendarClaims",sb.toString())
                .commit();
            return true;
        }
    }
    static void confirmShown(Context ctx,String eventKey){
        if(eventKey==null||eventKey.length()==0) return;
        synchronized(BdCalendar.class){
            BdCalendar.markShown(ctx,eventKey);
            releaseShownLocked(ctx,eventKey);
        }
    }
    static void releaseShown(Context ctx,String eventKey){
        if(eventKey==null||eventKey.length()==0) return;
        synchronized(BdCalendar.class){
            releaseShownLocked(ctx,eventKey);
        }
    }
    private static void releaseShownLocked(Context ctx,
            String eventKey){
        try{
            String canon=BdCalendar.canonicalShownKey(eventKey);
            SharedPreferences pr=ctx.getSharedPreferences(
                BdCalendar.PREFS,Context.MODE_PRIVATE);
            StringBuilder sb=new StringBuilder();
            long stopAt=EmergencyCoordinator.stopAt(ctx);
            for(String e:pr.getString("calendarClaims","")
                    .split(";")){
                int at=e.lastIndexOf('@'); if(at<=0) continue;
                if(BdCalendar.shownEntryMatches(
                        e.substring(0,at),canon)){
                    // Claim taken before an Emergency Stop:
                    // settle as shown instead of releasing,
                    // so the backup cannot buzz after Stop.
                    try{
                        long ts=Long.parseLong(e.substring(at+1));
                        if(stopAt>0&&ts<=stopAt)
                            BdCalendar.markShown(ctx,canon);
                    }catch(Exception ignored){}
                    continue;
                }
                if(sb.length()>0) sb.append(';');
                sb.append(e);
            }
            pr.edit().putString("calendarClaims",sb.toString())
                .commit();
        }catch(Exception ignored){}
    }
    // Emergency Stop: in-flight calendar claims settle as
    // shown, so a deferred-dropped release or a late
    // server backup cannot buzz after Stop.
    static void onEmergencyStop(Context ctx){
        onEmergencyStop(ctx,EmergencyCoordinator.stopAt(ctx));
    }
    // Only claims taken at/before the Stop settle as
    // shown. A claim taken AFTER Stop (a reminder that
    // fired post-Stop, racing this async settle) stays
    // live and delivers normally instead of being
    // marked shown and lost.
    static void onEmergencyStop(Context ctx,long stopAt){
        synchronized(BdCalendar.class){
            try{
                SharedPreferences pr=ctx.getSharedPreferences(
                    BdCalendar.PREFS,Context.MODE_PRIVATE);
                StringBuilder keep=new StringBuilder();
                for(String e:pr.getString("calendarClaims","")
                        .split(";")){
                    int at=e.lastIndexOf('@'); if(at<=0) continue;
                    long ts=0;
                    try{ ts=Long.parseLong(e.substring(at+1)); }
                    catch(Exception ignored){}
                    if(stopAt>0&&ts>stopAt){
                        if(keep.length()>0) keep.append(';');
                        keep.append(e);
                        continue;
                    }
                    String key=e.substring(0,at);
                    try{ key=java.net.URLDecoder.decode(
                        key,"UTF-8"); }catch(Exception ignored){}
                    BdCalendar.markShown(ctx,key);
                }
                pr.edit().putString("calendarClaims",
                    keep.toString()).commit();
            }catch(Exception ignored){}
        }
    }
    static Runnable confirmRunnable(final Context ctx,
            final String eventKey){
        final Context app=ctx.getApplicationContext();
        return new Runnable(){public void run(){
            confirmShown(app,eventKey); }};
    }
    static Runnable releaseRunnable(final Context ctx,
            final String eventKey){
        final Context app=ctx.getApplicationContext();
        return new Runnable(){public void run(){
            releaseShown(app,eventKey); }};
    }
    // Channel lock-screen visibility update: existing
    // channels keep their importance/sound (Android rule),
    // but lockscreen visibility can be updated in place.
    static void ensurePrivateChannels(Context ctx){
        try{
            BdCalendar.ensureChannel(ctx);
            if(android.os.Build.VERSION.SDK_INT<26) return;
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null) return;
            for(String id:new String[]{BdCalendar.CHANNEL,
                    BdCalendar.CHANNEL_IMPORTANT}){
                NotificationChannel ch=
                    nm.getNotificationChannel(id);
                if(ch!=null&&ch.getLockscreenVisibility()
                        !=Notification.VISIBILITY_PRIVATE){
                    ch.setLockscreenVisibility(
                        Notification.VISIBILITY_PRIVATE);
                    nm.createNotificationChannel(ch);
                }
            }
        }catch(Exception ignored){}
    }
    public void onReceive(Context ctx,Intent intent){
        try{
            // v5.01-A durable companion fallback alarm: this
            // receiver is the alarm target (exported=false,
            // calendar alarms already prove delivery).
            if(intent!=null&&intent.getBooleanExtra(
                    "companion_check",false)){
                final Context app=ctx.getApplicationContext();
                final PendingResult pr=goAsync();
                new Thread(new Runnable(){public void run(){
                    try{ PushReceiver.checkPendingCompanions(app); }
                    catch(Exception ignored){}
                    finally{ try{ pr.finish(); }
                        catch(Exception ignored){} }
                }}).start();
                return;
            }
            if(intent!=null&&intent.getBooleanExtra("test",false)){
                boolean imp=intent.getBooleanExtra("testImportant",false);
                ensurePrivateChannels(ctx);
                long testNow=System.currentTimeMillis();
                WeatherEngine.AlertMeta testMeta=
                    new WeatherEngine.AlertMeta("test",testNow,0);
                if(imp){
                    if(!notifyImportant(ctx,"Test Important alarm",
                            "Important alarm test from Calendar",710002,
                            null,testMeta))
                        WeatherEngine.notifyAlertSevMeta(ctx,
                            "Test Important alarm",
                            "Important alarm test from Calendar",
                            710002,2,"calendar:test-important",null,
                            null,testNow,testMeta);
                }else WeatherEngine.notifyAlertSevMeta(ctx,"Test reminder",
                    "Normal reminder test from Calendar",710003,2,
                    "calendar:test-normal",null,null,testNow,testMeta);
                return;
            }
            long id=intent!=null?intent.getLongExtra("id",0):0;
            JSONArray a=BdCalendar.events(ctx); JSONObject ev=null;
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i);
                if(e!=null&&e.optLong("id")==id){ ev=e; break; }
            }
            if(ev==null) return;
            ensurePrivateChannels(ctx);
            // Occurrence carried by the alarm itself: a late
            // firing (container freeze) still names the
            // occurrence it was for.
            long start=intent!=null?intent.getLongExtra("occurrence",0):0;
            if(start<=0)
                start=BdCalendar.nextStart(ev,System.currentTimeMillis()-60000L);
            String eventKey=id+":"+start;
            long claimAt=System.currentTimeMillis();
            // Atomic claim before buzz (see claimShown).
            if(!claimShown(ctx,eventKey)){
                BdCalendar.rescheduleAll(ctx,eventKey); return; }
            // Stop landed between claim and post: settle
            // as shown, never buzz after Stop. (A reminder
            // first firing after an old Stop has
            // claimAt>stopAt and delivers normally.)
            if(EmergencyCoordinator.stopAt(ctx)>claimAt){
                confirmShown(ctx,eventKey);
                BdCalendar.rescheduleAll(ctx,eventKey); return;
            }
            String when=start>0?new SimpleDateFormat("EEE d MMM, h:mm a",Locale.ENGLISH)
                .format(new Date(start)):"";
            String body=when+(ev.optString("note","").length()>0
                ?"  \u00b7  "+ev.optString("note"):"");
            int notifId=stableNid(eventKey);
            String title=ev.optString("title","Event");
            WeatherEngine.AlertMeta reminderMeta=
                new WeatherEngine.AlertMeta("reminder",claimAt,
                    start>0?start+3600000L:0);
            if(ev.optBoolean("important")||ev.optBoolean("importantDay")){
                boolean posted=notifyImportant(ctx,title,body,
                    notifId,"calendar:"+eventKey,reminderMeta);
                if(posted) confirmShown(ctx,eventKey);
                else{
                    // Fallback notification always: important
                    // channel blocked/FSI refused must not
                    // lose the reminder entirely. Shown only
                    // on confirmed delivery; failure releases
                    // the claim for the server backup.
                    WeatherEngine.notifyAlertSevMeta(ctx,title,body,
                        notifId,2,"calendar:"+eventKey,
                        confirmRunnable(ctx,eventKey),
                        releaseRunnable(ctx,eventKey),claimAt,
                        reminderMeta);
                }
            } else WeatherEngine.notifyAlertSevMeta(ctx,
                title,body,notifId,2,"calendar:"+eventKey,
                confirmRunnable(ctx,eventKey),
                releaseRunnable(ctx,eventKey),claimAt,reminderMeta);
            // Rearm EXCLUDING this occurrence (next repeat).
            BdCalendar.rescheduleAll(ctx,eventKey);
        }catch(Exception ignored){}
    }
    static boolean notifyImportant(Context ctx,String title,String body,int id){
        return notifyImportant(ctx,title,body,id,null,null);
    }
    static boolean notifyImportant(Context ctx,String title,String body,int id,String tag){
        return notifyImportant(ctx,title,body,id,tag,null);
    }
    static boolean notifyImportant(Context ctx,String title,String body,int id,String tag,WeatherEngine.AlertMeta meta0){
        try{
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null||!nm.areNotificationsEnabled()) return false;
            ensurePrivateChannels(ctx);
            if(android.os.Build.VERSION.SDK_INT>=26){
                NotificationChannel ch=nm.getNotificationChannel(
                    BdCalendar.CHANNEL_IMPORTANT);
                if(ch!=null&&ch.getImportance()
                        ==NotificationManager.IMPORTANCE_NONE)
                    return false;
            }
            Intent open=new Intent(ctx,CalendarActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                |Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi=PendingIntent.getActivity(ctx,id,open,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b=new Notification.Builder(ctx,
                BdCalendar.CHANNEL_IMPORTANT)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(body)
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                // Private: event title/note must not show on
                // the lock screen; the alarm still rings.
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(pi)
                .setAutoCancel(true);
            // Full-screen only where the OS permits it
            // (API 34+ needs the grant; no grant UI here).
            // Without it the heads-up alarm still posts --
            // the fallback notification always happens.
            boolean fsi=android.os.Build.VERSION.SDK_INT<34
                ||nm.canUseFullScreenIntent();
            if(fsi) b.setFullScreenIntent(pi,true);
            long nowMs=System.currentTimeMillis();
            WeatherEngine.AlertMeta meta=WeatherEngine.resolveMeta(
                meta0,title,body,2,nowMs,tag);
            if(meta.expiresAt<=nowMs) return true;
            WeatherEngine.applyUniqueGroup(b,tag+":"+id);
            WeatherEngine.applyAlertPresentation(ctx,b,meta,2,body,
                nowMs,title,body);
            try{
                if(tag!=null) nm.notify(tag,id,b.build());
                else nm.notify(id,b.build());
            }catch(Exception fsiErr){
                if(!fsi) return false;
                // FSI refused at post time: repost plain.
                Notification.Builder plain=new Notification.Builder(ctx,
                    BdCalendar.CHANNEL_IMPORTANT)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setPriority(Notification.PRIORITY_MAX)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
                WeatherEngine.applyUniqueGroup(plain,tag+":"+id);
                WeatherEngine.applyAlertPresentation(ctx,plain,meta,2,
                    body,nowMs,title,body);
                if(tag!=null) nm.notify(tag,id,plain.build());
                else nm.notify(id,plain.build());
            }
            return true;
        }catch(Exception ignored){ return false; }
    }
}
