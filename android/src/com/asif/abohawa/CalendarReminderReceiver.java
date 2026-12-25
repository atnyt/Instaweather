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
                BdCalendar.rescheduleAll(ctx); return; }
            BdCalendar.markShown(ctx,eventKey);
            String when=start>0?new SimpleDateFormat("EEE d MMM, h:mm a",Locale.ENGLISH)
                .format(new Date(start)):"";
            String body=when+(ev.optString("note","").length()>0
                ?"  \u00b7  "+ev.optString("note"):"");
            if(ev.optBoolean("important")||ev.optBoolean("importantDay"))
                notifyImportant(ctx,ev.optString("title","Event"),body,
                    (int)(id&0x3fffffff)+700000);
            else WeatherEngine.notifyAlertSev(ctx,
                ev.optString("title","Event"),body,
                (int)(id&0x3fffffff)+700000,2);
            BdCalendar.rescheduleAll(ctx); // arm next repeat
        }catch(Exception ignored){}
    }
    static void notifyImportant(Context ctx,String title,String body,int id){
        try{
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
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(pi)
                .setFullScreenIntent(pi,true)
                .setAutoCancel(true);
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm!=null) nm.notify(id,b.build());
        }catch(Exception ignored){}
    }
}
