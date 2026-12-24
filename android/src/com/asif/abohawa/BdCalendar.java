package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import org.json.*;
import java.util.*;

// v4.47 Bangladesh calendar data: govt holidays, Bangla date,
// local events + reminders. No Google sync, no Meet, no Salat/weather.
public class BdCalendar{
    public static final String PREFS="bd_calendar";
    public static final String CHANNEL="calendar";
    static final String[] BANGA_MONTHS={"Boishakh","Jaishtha","Asharh","Shrabon",
        "Bhadro","Ashwin","Kartik","Agrahayan","Poush","Magh","Falgun","Chaitra"};
    static final int[] BANGA_LEN={31,31,31,31,31,31,30,30,30,30,29,30};

    // Returns {banglaDay, banglaMonthIndex, banglaYear}
    public static int[] banglaDate(Calendar c){
        int y=c.get(Calendar.YEAR);
        Calendar start=Calendar.getInstance();
        start.set(y,Calendar.APRIL,14,0,0,0); start.set(Calendar.MILLISECOND,0);
        Calendar day=Calendar.getInstance();
        day.set(c.get(Calendar.YEAR),c.get(Calendar.MONTH),
            c.get(Calendar.DAY_OF_MONTH),0,0,0);
        day.set(Calendar.MILLISECOND,0);
        int by;
        if(day.before(start)){ by=y-594; start.set(y-1,Calendar.APRIL,14,0,0,0); }
        else by=y-593;
        long diff=(day.getTimeInMillis()-start.getTimeInMillis())/86400000L;
        int[] len=BANGA_LEN.clone();
        int febYear=start.get(Calendar.YEAR)+1;
        if((febYear%4==0&&febYear%100!=0)||febYear%400==0) len[10]=30;
        int m=0;
        while(m<12&&diff>=len[m]){ diff-=len[m]; m++; }
        if(m>11){ m=11; diff=len[11]-1; }
        return new int[]{(int)diff+1,m,by};
    }
    public static String banglaLabel(Calendar c){
        int[] b=banglaDate(c);
        return b[0]+" "+BANGA_MONTHS[b[1]]+" "+b[2];
    }

    static final HashMap<String,String> HOLIDAYS=new HashMap<>();
    static void h(String d,String n){ HOLIDAYS.put(d,n); }
    static{
        // 2026 govt list (general + executive order). Moon dates may shift.
        h("2026-02-04","Shab-e-Barat *"); h("2026-02-21","Shaheed Day & Mother Language Day");
        h("2026-03-17","Shab-e-Qadr *"); h("2026-03-19","Eid-ul-Fitr holiday *");
        h("2026-03-20","Jumatul Bida *"); h("2026-03-21","Eid-ul-Fitr *");
        h("2026-03-22","Eid-ul-Fitr holiday *"); h("2026-03-23","Eid-ul-Fitr holiday *");
        h("2026-03-26","Independence & National Day");
        h("2026-04-14","Pahela Boishakh (Bangla New Year)");
        h("2026-05-01","May Day & Buddha Purnima");
        h("2026-05-26","Eid-ul-Azha holiday *"); h("2026-05-27","Eid-ul-Azha holiday *");
        h("2026-05-28","Eid-ul-Azha *"); h("2026-05-29","Eid-ul-Azha holiday *");
        h("2026-05-30","Eid-ul-Azha holiday *"); h("2026-05-31","Eid-ul-Azha holiday *");
        h("2026-06-26","Ashura *"); h("2026-08-05","July Mass Uprising Day");
        h("2026-08-26","Eid-e-Miladunnabi *"); h("2026-09-04","Janmashtami");
        h("2026-10-20","Durga Puja (Mahanabami)"); h("2026-10-21","Durga Puja (Bijoya Dashami)");
        h("2026-11-07","National Revolution & Solidarity Day");
        h("2026-12-16","Victory Day"); h("2026-12-25","Christmas Day");
        // 2027 govt list, gazette 5 Nov 2026: 15 general + 14 executive.
        h("2027-01-24","Shab-e-Barat *"); h("2027-02-21","Shaheed Day & Mother Language Day");
        h("2027-03-05","Jumatul Bida *"); h("2027-03-07","Shab-e-Qadr *");
        h("2027-03-08","Eid-ul-Fitr holiday *"); h("2027-03-09","Eid-ul-Fitr holiday *");
        h("2027-03-10","Eid-ul-Fitr *"); h("2027-03-11","Eid-ul-Fitr holiday *");
        h("2027-03-12","Eid-ul-Fitr holiday *");
        h("2027-03-26","Independence & National Day");
        h("2027-04-13","Chaitra Sankranti (hill districts)");
        h("2027-04-14","Pahela Boishakh (Bangla New Year)");
        h("2027-05-01","May Day");
        h("2027-05-15","Eid-ul-Azha holiday *"); h("2027-05-16","Eid-ul-Azha holiday *");
        h("2027-05-17","Eid-ul-Azha *"); h("2027-05-18","Eid-ul-Azha holiday *");
        h("2027-05-19","Eid-ul-Azha holiday *"); h("2027-05-20","Eid-ul-Azha holiday & Buddha Purnima *");
        h("2027-06-16","Ashura *"); h("2027-08-05","July Mass Uprising Day");
        h("2027-08-15","Eid-e-Miladunnabi *"); h("2027-08-25","Janmashtami");
        h("2027-10-09","Durga Puja (Mahanabami)"); h("2027-10-10","Durga Puja (Bijoya Dashami)");
        h("2027-11-07","National Revolution & Solidarity Day");
        h("2027-12-16","Victory Day"); h("2027-12-25","Christmas Day");
    }
    public static String holiday(Calendar c){
        return HOLIDAYS.get(String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH)));
    }

    // ---- events (local store; backup/restore = own local sync) ----
    public static JSONArray events(Context ctx){
        try{ return new JSONArray(ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
            .getString("events","[]")); }catch(Exception e){ return new JSONArray(); }
    }
    public static void saveEvents(Context ctx,JSONArray a){
        ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putString("events",a.toString()).apply();
        rescheduleAll(ctx);
    }
    public static List<JSONObject> eventsOn(Context ctx,Calendar day){
        List<JSONObject> out=new ArrayList<>();
        JSONArray a=events(ctx);
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i); if(e==null) continue;
            if(occursOn(e,day)) out.add(e);
        }
        Collections.sort(out,new Comparator<JSONObject>(){
            public int compare(JSONObject x,JSONObject y){
                return x.optInt("startMin")-y.optInt("startMin"); }});
        return out;
    }
    static boolean occursOn(JSONObject e,Calendar day){
        Calendar s=Calendar.getInstance(); s.setTimeInMillis(e.optLong("date"));
        int rep=e.optInt("repeat",0);
        if(sameDay(s,day)) return true;
        if(day.before(strip(s))) return false;
        if(rep==1) return true;
        if(rep==2) return s.get(Calendar.DAY_OF_WEEK)==day.get(Calendar.DAY_OF_WEEK);
        if(rep==3) return s.get(Calendar.DAY_OF_MONTH)==day.get(Calendar.DAY_OF_MONTH);
        if(rep==4) return s.get(Calendar.MONTH)==day.get(Calendar.MONTH)
            &&s.get(Calendar.DAY_OF_MONTH)==day.get(Calendar.DAY_OF_MONTH);
        return false;
    }
    static Calendar strip(Calendar c){
        Calendar x=Calendar.getInstance();
        x.set(c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH),0,0,0);
        x.set(Calendar.MILLISECOND,0); return x;
    }
    static boolean sameDay(Calendar a,Calendar b){
        return a.get(Calendar.YEAR)==b.get(Calendar.YEAR)
            &&a.get(Calendar.MONTH)==b.get(Calendar.MONTH)
            &&a.get(Calendar.DAY_OF_MONTH)==b.get(Calendar.DAY_OF_MONTH);
    }
    // Next occurrence start millis strictly after 'after', or -1.
    static long nextStart(JSONObject e,long after){
        Calendar s=Calendar.getInstance(); s.setTimeInMillis(e.optLong("date"));
        s.set(Calendar.HOUR_OF_DAY,e.optInt("startMin")/60);
        s.set(Calendar.MINUTE,e.optInt("startMin")%60);
        s.set(Calendar.SECOND,0); s.set(Calendar.MILLISECOND,0);
        int rep=e.optInt("repeat",0);
        for(int i=0;i<400;i++){
            if(s.getTimeInMillis()>after) return s.getTimeInMillis();
            if(rep==0) return -1;
            if(rep==1) s.add(Calendar.DAY_OF_YEAR,1);
            else if(rep==2) s.add(Calendar.DAY_OF_YEAR,7);
            else if(rep==3) s.add(Calendar.MONTH,1);
            else if(rep==4) s.add(Calendar.YEAR,1);
            else return -1;
        }
        return -1;
    }
    public static void ensureChannel(Context ctx){
        if(Build.VERSION.SDK_INT<26) return;
        NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null||nm.getNotificationChannel(CHANNEL)!=null) return;
        NotificationChannel ch=new NotificationChannel(CHANNEL,
            "Calendar reminders",NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Event reminders from the Bangladesh calendar");
        Uri snd=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        ch.setSound(snd,new android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        ch.enableVibration(true); // phone sound/vibrate/DND rules still apply
        nm.createNotificationChannel(ch);
    }
    public static void rescheduleAll(Context ctx){
        try{
            ensureChannel(ctx);
            AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
            if(am==null) return;
            JSONArray a=events(ctx); long now=System.currentTimeMillis();
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i); if(e==null) continue;
                int id=(int)(e.optLong("id")&0x3fffffff);
                Intent in=new Intent(ctx,CalendarReminderReceiver.class);
                in.putExtra("id",e.optLong("id"));
                PendingIntent pi=PendingIntent.getBroadcast(ctx,id,in,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                am.cancel(pi);
                int rem=e.optInt("reminderMin",-1);
                if(rem<0) continue;
                long start=nextStart(e,now+rem*60000L);
                if(start<0) continue;
                long at=start-rem*60000L;
                if(at<=now) continue;
                try{
                    if(Build.VERSION.SDK_INT>=31&&!am.canScheduleExactAlarms())
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi);
                    else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi);
                }catch(Exception ex){
                    try{ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi); }
                    catch(Exception ignored){}
                }
            }
        }catch(Exception ignored){}
    }
}
