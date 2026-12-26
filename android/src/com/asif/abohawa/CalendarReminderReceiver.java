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
        return 740000+((k.hashCode()&Integer.MAX_VALUE)%90000);
    }
    // Atomic wasShown claim before buzz: check + mark under
    // BdCalendar's class lock (wasShown/markShown are
    // synchronized on it), so the phone alarm and the
    // server backup racing cannot both sound. Returns
    // true when this caller won the claim.
    static boolean claimShown(Context ctx,String eventKey){
        if(eventKey==null||eventKey.length()==0) return true;
        synchronized(BdCalendar.class){
            if(BdCalendar.wasShown(ctx,eventKey)) return false;
            BdCalendar.markShown(ctx,eventKey);
            return true;
        }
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
            if(intent!=null&&intent.getBooleanExtra("test",false)){
                boolean imp=intent.getBooleanExtra("testImportant",false);
                ensurePrivateChannels(ctx);
                if(imp){
                    if(!notifyImportant(ctx,"Test Important alarm",
                            "Important alarm test from Calendar",710002))
                        WeatherEngine.notifyAlertSev(ctx,
                            "Test Important alarm",
                            "Important alarm test from Calendar",
                            710002,2,"calendar:test-important",null);
                }else WeatherEngine.notifyAlertSev(ctx,"Test reminder",
                    "Normal reminder test from Calendar",710003,2,
                    "calendar:test-normal",null);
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
            // Atomic claim before buzz (see claimShown).
            if(!claimShown(ctx,eventKey)){
                BdCalendar.rescheduleAll(ctx,eventKey); return; }
            String when=start>0?new SimpleDateFormat("EEE d MMM, h:mm a",Locale.ENGLISH)
                .format(new Date(start)):"";
            String body=when+(ev.optString("note","").length()>0
                ?"  \u00b7  "+ev.optString("note"):"");
            int notifId=stableNid(eventKey);
            String title=ev.optString("title","Event");
            if(ev.optBoolean("important")||ev.optBoolean("importantDay")){
                boolean posted=notifyImportant(ctx,title,body,notifId);
                if(!posted){
                    // Fallback notification always: important
                    // channel blocked/FSI refused must not
                    // lose the reminder entirely.
                    WeatherEngine.notifyAlertSev(ctx,title,body,
                        notifId,2,"calendar:"+eventKey,null);
                }
            } else WeatherEngine.notifyAlertSev(ctx,
                title,body,notifId,2,"calendar:"+eventKey,null);
            // Rearm EXCLUDING this occurrence (next repeat).
            BdCalendar.rescheduleAll(ctx,eventKey);
        }catch(Exception ignored){}
    }
    static boolean notifyImportant(Context ctx,String title,String body,int id){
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
            try{
                nm.notify(id,b.build());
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
                nm.notify(id,plain.build());
            }
            return true;
        }catch(Exception ignored){ return false; }
    }
}
