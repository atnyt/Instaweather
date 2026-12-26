package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.media.RingtoneManager;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

// v4.47 calendar reminder. v4.48: same Instaweather alert
// sound/popup path as weather (notifyAlertSev), phone rules
// (silent/vibrate/DND) still apply; eventKey dedupe vs the
// server FCM backup copy so one sound only.
// v4.50: Important events use the dedicated alarm channel
// (audible alarm sound + vibration + lock-screen public +
// full-screen intent where permitted); normal reminders stay
// on the standard path, so the two are genuinely distinct.
public class CalendarReminderReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        try{
            if(intent!=null&&intent.getBooleanExtra("test",false)){
                boolean imp=intent.getBooleanExtra("testImportant",false);
                BdCalendar.ensureChannel(ctx);
                if(imp) notifyImportant(ctx,"Test Important alarm",
                    "Important alarm test from Calendar",710002);
                else WeatherEngine.notifyAlertSev(ctx,"Test reminder",
                    "Normal reminder test from Calendar",710003,2);
                return;
            }
            long id=intent!=null?intent.getLongExtra("id",0):0;
            JSONArray a=BdCalendar.events(ctx); JSONObject ev=null;
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i);
                if(e!=null&&e.optLong("id")==id){ ev=e; break; }
            }
            if(ev==null) return;
            BdCalendar.ensureChannel(ctx);
            // v4.92 occurrence carried by the alarm itself: a late
            // firing (container freeze) still names the occurrence
            // it was for, never the next repeat / empty date.
            long start=intent!=null?intent.getLongExtra("occurrence",0):0;
            if(start<=0)
                start=BdCalendar.nextStart(ev,System.currentTimeMillis()-60000L);
            String eventKey=id+":"+start;
            if(BdCalendar.wasShown(ctx,eventKey)){
                BdCalendar.rescheduleAll(ctx,eventKey); return; }
            String when=start>0?new SimpleDateFormat("EEE d MMM, h:mm a",Locale.ENGLISH)
                .format(new Date(start)):"";
            String body=when+(ev.optString("note","").length()>0
                ?"  \u00b7  "+ev.optString("note"):"");
            // Notification id from the persisted unique
            // alarmCode (legacy id&mask collided across events).
            int alarmCode=ev.optInt("alarmCode",0);
            int notifId=(alarmCode>=1000000&&alarmCode<1900000)
                ?alarmCode:(int)(id&0x3fffffff)+700000;
            // v4.94: burn dedupe only after delivery confirmed,
            // so a failed notify does not suppress server backup
            final String shownKey=eventKey; final Context app=ctx;
            if(ev.optBoolean("important")||ev.optBoolean("importantDay")){
                // v4.95 important markShown only on success:
                // a failed post must not burn the dedupe, so
                // the server backup copy can still deliver.
                boolean posted=notifyImportant(ctx,
                    ev.optString("title","Event"),body,notifId);
                if(posted) BdCalendar.markShown(ctx,eventKey);
            } else WeatherEngine.notifyAlertSev(ctx,
                ev.optString("title","Event"),body,
                notifId,2,null,
                new Runnable(){ public void run(){
                    BdCalendar.markShown(app,shownKey); }});
            // v4.95 normal rearm loop fix: rearm EXCLUDING
            // this occurrence. The old plain rescheduleAll
            // ran before the async markShown landed, saw
            // this occurrence unshown and catch-up re-armed
            // it ~1s later, firing again and again. The
            // next repeat is armed now; a failed delivery
            // stays unmarked for the server backup copy.
            BdCalendar.rescheduleAll(ctx,eventKey);
        }catch(Exception ignored){}
    }
    static boolean notifyImportant(Context ctx,String title,String body,int id){
        try{
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null||!nm.areNotificationsEnabled()) return false;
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
                // Private: event title/note must not show on
                // the lock screen; the alarm still rings.
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(pi)
                .setAutoCancel(true);
            // Full-screen only where the OS permits it
            // (API 34+ needs USE_FULL_SCREEN_INTENT grant);
            // otherwise the heads-up alarm still posts.
            if(android.os.Build.VERSION.SDK_INT<34
                    ||nm.canUseFullScreenIntent())
                b.setFullScreenIntent(pi,true);
            nm.notify(id,b.build());
            return true;
        }catch(Exception ignored){ return false; }
    }
}
