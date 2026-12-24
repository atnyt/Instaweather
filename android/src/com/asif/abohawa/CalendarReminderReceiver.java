package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.media.RingtoneManager;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

// v4.47 calendar reminder: normal notification, phone sound rules apply.
public class CalendarReminderReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        try{
            long id=intent!=null?intent.getLongExtra("id",0):0;
            JSONArray a=BdCalendar.events(ctx); JSONObject ev=null;
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i);
                if(e!=null&&e.optLong("id")==id){ ev=e; break; }
            }
            if(ev==null) return;
            BdCalendar.ensureChannel(ctx);
            long start=BdCalendar.nextStart(ev,System.currentTimeMillis()-60000L);
            String when=start>0?new SimpleDateFormat("EEE d MMM, h:mm a",Locale.ENGLISH)
                .format(new Date(start)):"";
            Intent open=new Intent(ctx,CalendarActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi=PendingIntent.getActivity(ctx,(int)(id&0x3fffffff),open,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b=android.os.Build.VERSION.SDK_INT>=26
                ?new Notification.Builder(ctx,BdCalendar.CHANNEL)
                :new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
             .setContentTitle(ev.optString("title","Event"))
             .setContentText(when+(ev.optString("note","").length()>0
                 ?"  ·  "+ev.optString("note"):""))
             .setContentIntent(pi).setAutoCancel(true)
             .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
             .setVibrate(new long[]{0,250,120,250})
             .setPriority(Notification.PRIORITY_HIGH);
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm!=null) nm.notify((int)(id&0x3fffffff)+700000,b.build());
            BdCalendar.rescheduleAll(ctx); // arm next repeat
        }catch(Exception ignored){}
    }
}
