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
            String eventKey=id+":"+start;
            if(BdCalendar.wasShown(ctx,eventKey)){
                BdCalendar.rescheduleAll(ctx); return; }
            BdCalendar.markShown(ctx,eventKey);
            String when=start>0?new SimpleDateFormat("EEE d MMM, h:mm a",Locale.ENGLISH)
                .format(new Date(start)):"";
            WeatherEngine.notifyAlertSev(ctx,
                ev.optString("title","Event"),
                when+(ev.optString("note","").length()>0
                    ?"  \u00b7  "+ev.optString("note"):""),
                (int)(id&0x3fffffff)+700000,2);
            BdCalendar.rescheduleAll(ctx); // arm next repeat
        }catch(Exception ignored){}
    }
}
