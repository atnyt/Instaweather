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
// v4.48: own server sync + FCM reminder/holiday backup. Phone
// reminder stays primary; server copy dedupes by eventKey so
// one sound only, through the same Instaweather alert path.
public class BdCalendar{
    public static final String PREFS="bd_calendar";
    public static final String CHANNEL="calendar";
    // v4.50 Important = real alarm-priority channel, distinct
    // from the normal reminder channel.
    public static final String CHANNEL_IMPORTANT="calendar_important";
    // One lock for save/apply/reschedule persist paths:
    // concurrent edit + sync-apply + boot reschedule must
    // never interleave read-modify-write of the event set.
    static final Object LOCK=new Object();
    static final String[] BANGA_MONTHS={"Boishakh","Jaishtha","Asharh","Shrabon",
        "Bhadro","Ashwin","Kartik","Agrahayan","Poush","Magh","Falgun","Chaitra"};
    static final int[] BANGA_LEN={31,31,31,31,31,31,30,30,30,30,29,30};

    // v4.78 dynamic Bangla Academy 2019 revised rule engine:
    // Pohela Boishakh = 14 Apr; first 6 months 31d, next 4 30d,
    // Falgun 29d (30d in Gregorian leap year), Chaitra 30d.
    // Nothing hardcoded per-date.
    // Returns {banglaDay, banglaMonthIndex, banglaYear}
    // Days-from-civil (Howard Hinnant): pure calendar math, so a
    // DST 23/25-hour day can never shift a date difference.
    static long civilDays(int y,int m,int d){
        int yy=m<=2?y-1:y;
        int era=(yy>=0?yy:yy-399)/400;
        int yoe=yy-era*400;
        int mp=(m+9)%12;
        int doy=(153*mp+2)/5+d-1;
        int doe=yoe*365+yoe/4-yoe/100+doy;
        return era*146097L+doe-719468L;
    }
    static long civilDays(Calendar c){
        return civilDays(c.get(Calendar.YEAR),
            c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH));
    }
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
        long diff=civilDays(day)-civilDays(start); // DST-safe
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
    // v4.58 Bangla-script label, e.g. ১০ পৌষ ১৪৩৩
    static final String[] BANGA_MONTHS_BN={"বৈশাখ","জ্যৈষ্ঠ","আষাঢ়","শ্রাবণ",
        "ভাদ্র","আশ্বিন","কার্তিক","অগ্রহায়ণ","পৌষ","মাঘ","ফাল্গুন","চৈত্র"};
    static String bnNum(int n){
        String[] d={"০","১","২","৩","৪","৫","৬","৭","৮","৯"};
        StringBuilder sb=new StringBuilder();
        for(char ch:String.valueOf(n).toCharArray())
            sb.append(d[ch-'0']);
        return sb.toString();
    }
    public static String banglaLabelBn(Calendar c){
        int[] b=banglaDate(c);
        return bnNum(b[0])+" "+BANGA_MONTHS_BN[b[1]]+" "+bnNum(b[2]);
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
        h("2026-04-13","Chaitra Sankranti (Hill Districts only)");
        h("2026-05-01","May Day & Buddha Purnima *");
        h("2026-05-26","Eid-ul-Azha holiday *"); h("2026-05-27","Eid-ul-Azha holiday *");
        h("2026-05-28","Eid-ul-Azha *"); h("2026-05-29","Eid-ul-Azha holiday *");
        h("2026-05-30","Eid-ul-Azha holiday *"); h("2026-05-31","Eid-ul-Azha holiday *");
        h("2026-06-26","Ashura *"); h("2026-08-05","July Mass Uprising Day");
        h("2026-08-26","Eid-e-Miladunnabi *"); h("2026-09-04","Janmashtami");
        h("2026-10-20","Durga Puja (Mahanabami)"); h("2026-10-21","Durga Puja (Bijoya Dashami)");
        h("2026-10-22","Durga Puja (extended holiday)"); // gazette 7 Oct 2026, executive order
        h("2026-11-07","National Revolution & Solidarity Day");
        h("2026-12-16","Victory Day"); h("2026-12-25","Christmas Day");
        // 2027 govt list, gazette 5 Nov 2026: 15 general + 14 executive.
        h("2027-01-24","Shab-e-Barat *"); h("2027-02-21","Shaheed Day & Mother Language Day");
        h("2027-03-05","Jumatul Bida *"); h("2027-03-07","Shab-e-Qadr *");
        h("2027-03-08","Eid-ul-Fitr holiday *"); h("2027-03-09","Eid-ul-Fitr holiday *");
        h("2027-03-10","Eid-ul-Fitr *"); h("2027-03-11","Eid-ul-Fitr holiday *");
        h("2027-03-12","Eid-ul-Fitr holiday *");
        h("2027-03-26","Independence & National Day");
        h("2027-04-13","Chaitra Sankranti (Hill Districts only)");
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
    // v4.78 holiday category for Search badges (gazette lists):
    // Regional = hill districts only; Exec. = executive order;
    // everything else on the list is General.
    static final java.util.HashSet<String> EXEC=new java.util.HashSet<>(
        java.util.Arrays.asList(
        "2026-02-04","2026-03-17","2026-03-19","2026-03-22","2026-03-23",
        "2026-04-14","2026-05-26","2026-05-27","2026-05-29","2026-05-30",
        "2026-05-31","2026-06-26","2026-10-20","2026-10-22",
        "2027-01-24","2027-03-07","2027-03-08","2027-03-09","2027-03-11",
        "2027-03-12","2027-04-14","2027-05-15","2027-05-16","2027-05-18",
        "2027-05-19","2027-05-20","2027-06-16","2027-10-09"));
    public static String holidayType(String key,String name){
        // v4.85 Regional even if server name drops the suffix
        if(name!=null&&(name.contains("Hill Districts only")
                ||name.contains("Chaitra Sankranti"))) return "Regional";
        if(key!=null&&key.endsWith("-04-13")) return "Regional";
        if(EXEC.contains(key)) return "Exec.";
        return "General";
    }
    public static boolean moonDependent(String name){
        return name!=null&&name.trim().endsWith("*");
    }
    // Display name: the moon-dependent " *" marker is part of
    // the shown name everywhere (v4.90); never strip it.
    public static String displayHoliday(String name){
        if(name==null) return "";
        return name.trim();
    }
    public static boolean isRegional(Calendar c,String name){
        if(name!=null&&(name.contains("Hill Districts only")
                ||name.contains("Chaitra Sankranti"))) return true;
        return c!=null&&c.get(Calendar.MONTH)==Calendar.APRIL
            &&c.get(Calendar.DAY_OF_MONTH)==13;
    }
    public static String holiday(Calendar c){
        return HOLIDAYS.get(String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH)));
    }
    // Server list wins (sudden holiday added server-side shows
    // without an app update); built-in list is the offline floor.
    // v4.97 deletion protocol: a server holidayDeleted tombstone
    // removes even a built-in holiday (moon-shift: the old date
    // must disappear, not just be overridden).
    // Parsed-holiday cache: holiday() is called per calendar
    // cell (365x in Year); re-parsing both JSON blobs per cell
    // was the Year/Month scroll jank. Keyed by the raw stored
    // strings, so any sync write invalidates it automatically.
    static String cachedDeletedRaw=null;
    static java.util.HashSet<String> cachedDeleted=null;
    static String cachedServerHolRaw=null;
    static JSONObject cachedServerHol=null;
    static java.util.HashSet<String> deletedHolidayKeys(Context ctx){
        String raw=ctx.getSharedPreferences(PREFS,
            Context.MODE_PRIVATE).getString("serverHolidayDeleted","[]");
        synchronized(LOCK){
            if(cachedDeleted!=null&&raw.equals(cachedDeletedRaw))
                return cachedDeleted;
            java.util.HashSet<String> out=new java.util.HashSet<>();
            try{
                JSONArray a=new JSONArray(raw);
                for(int i=0;i<a.length();i++){
                    String k=a.optString(i,"");
                    if(validDateKey(k)) out.add(k);
                }
            }catch(Exception ignored){}
            cachedDeletedRaw=raw; cachedDeleted=out;
            return out;
        }
    }
    static JSONObject serverHolidaysParsed(Context ctx){
        String raw=ctx.getSharedPreferences(PREFS,
            Context.MODE_PRIVATE).getString("serverHolidays","{}");
        synchronized(LOCK){
            if(cachedServerHol!=null&&raw.equals(cachedServerHolRaw))
                return cachedServerHol;
            JSONObject out;
            try{ out=new JSONObject(raw); }
            catch(Exception e){ out=new JSONObject(); }
            cachedServerHolRaw=raw; cachedServerHol=out;
            return out;
        }
    }
    public static String holiday(Context ctx,Calendar c){
        String key=String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH));
        if(deletedHolidayKeys(ctx).contains(key)) return null;
        String v=serverHolidaysParsed(ctx).optString(key,"");
        if(v.length()>0) return v;
        return HOLIDAYS.get(key);
    }
    // Built-in + server holidays minus server deletions, sorted.
    // One merge for Search / Next holiday so a deleted built-in
    // can never reappear in a list while hidden in the grid.
    public static java.util.TreeMap<String,String> allHolidays(Context ctx){
        java.util.TreeMap<String,String> all=new java.util.TreeMap<>(HOLIDAYS);
        JSONObject srv=serverHolidaysParsed(ctx);
        java.util.Iterator<String> it=srv.keys();
        while(it.hasNext()){ String k=it.next();
            if(validDateKey(k)&&srv.optString(k,"").length()>0)
                all.put(k,srv.optString(k)); }
        for(String k:deletedHolidayKeys(ctx)) all.remove(k);
        return all;
    }
    // Pure deletion merge (tested): deletions win over both lists.
    static java.util.TreeMap<String,String> applyHolidayDeletions(
            java.util.Map<String,String> base,
            java.util.Collection<String> deleted){
        java.util.TreeMap<String,String> out=
            new java.util.TreeMap<>(base);
        if(deleted!=null) for(String k:deleted)
            if(validDateKey(k)) out.remove(k);
        return out;
    }

    // ---- events (local store; backup/restore = own local sync) ----
    // Corrupt store is quarantined verbatim (never silently
    // dropped) and sync is paused until a restore/server set
    // replaces it, so an empty/corrupt local set can never
    // overwrite the server backup.
    static void quarantine(Context ctx,String raw){
        if(raw==null||raw.length()==0||"[]".equals(raw)) return;
        SharedPreferences pr=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        if(raw.equals(pr.getString("eventsQuarantine",""))) return;
        pr.edit().putString("eventsQuarantine",raw)
            .putLong("eventsQuarantineAt",System.currentTimeMillis())
            .putBoolean("eventsQuarantined",true).commit();
    }
    public static boolean eventsQuarantined(Context ctx){
        return ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
            .getBoolean("eventsQuarantined",false);
    }
    public static void clearQuarantine(Context ctx){
        ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putBoolean("eventsQuarantined",false).commit();
    }
    public static JSONArray events(Context ctx){
        SharedPreferences pr=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        String raw=pr.getString("events","[]");
        try{
            JSONArray a=new JSONArray(raw); JSONArray out=new JSONArray();
            boolean bad=false;
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i);
                if(e==null) bad=true; else out.put(e);
            }
            if(bad) quarantine(ctx,raw);
            // v4.97 one-time timezone migration of the stored
            // set (no sync churn: migrated fields ride the next
            // normal sync; canonical compare sees no user edit
            // because old/new are both read migrated).
            if(!bad&&migrateEvents(out))
                pr.edit().putString("events",out.toString()).commit();
            return out;
        }catch(Exception e){
            quarantine(ctx,raw);
            pr.edit().putString("events","[]")
                .putBoolean("eventsQuarantined",true).apply();
            return new JSONArray();
        }
    }
    // ---- v4.97 timezone storage migration ----
    // An event's day is a CIVIL date (dateKey yyyy-MM-dd) plus the
    // timezone it was created in (tz, IANA). Legacy events stored
    // only `date` = local-midnight epoch millis, so moving the
    // phone BD(+6) -> Germany(+1/+2) shifted every event a day
    // earlier. Legacy `date` was written by this Bangladesh
    // calendar in Asia/Dhaka, so migration interprets it there
    // deterministically, whatever the phone zone is now. `date`
    // is kept as midnight in the event tz for older builds and
    // the server; display/occurrence use dateKey + tz only.
    static final String LEGACY_TZ="Asia/Dhaka";
    static boolean validDateKey(String k){
        if(k==null||!k.matches("\\d{4}-\\d{2}-\\d{2}")) return false;
        try{
            int y=Integer.parseInt(k.substring(0,4));
            int m=Integer.parseInt(k.substring(5,7));
            int d=Integer.parseInt(k.substring(8,10));
            if(y<1970||y>2100||m<1||m>12||d<1) return false;
            Calendar c=Calendar.getInstance(
                TimeZone.getTimeZone("UTC"));
            c.setLenient(false); c.set(y,m-1,d,0,0,0);
            c.getTimeInMillis();
            return c.get(Calendar.DAY_OF_MONTH)==d;
        }catch(Exception e){ return false; }
    }
    static String dateKeyOfMillis(long ms,String tzId){
        Calendar c=Calendar.getInstance(TimeZone.getTimeZone(
            validTz(tzId)?tzId:LEGACY_TZ));
        c.setTimeInMillis(ms);
        return String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,
            c.get(Calendar.DAY_OF_MONTH));
    }
    static boolean validTz(String tzId){
        if(tzId==null||tzId.length()==0||tzId.length()>64) return false;
        // getTimeZone silently falls back to GMT for unknown ids;
        // only accept an exact round-trip (GMT/UTC included).
        return TimeZone.getTimeZone(tzId).getID().equals(tzId);
    }
    static String eventTz(JSONObject e){
        String tz=e==null?"":e.optString("tz","");
        return validTz(tz)?tz:LEGACY_TZ;
    }
    static String eventDateKey(JSONObject e){
        if(e==null) return null;
        String k=e.optString("dateKey","");
        if(validDateKey(k)) return k;
        long date=e.optLong("date",0);
        return date>0?dateKeyOfMillis(date,LEGACY_TZ):null;
    }
    // Epoch millis of dateKey + mins wall-clock in tzId (DST-safe:
    // Calendar resolves the offset for that civil date).
    static long zonedMillis(String dateKey,int mins,String tzId){
        int y=Integer.parseInt(dateKey.substring(0,4));
        int m=Integer.parseInt(dateKey.substring(5,7));
        int d=Integer.parseInt(dateKey.substring(8,10));
        Calendar c=Calendar.getInstance(TimeZone.getTimeZone(
            validTz(tzId)?tzId:LEGACY_TZ));
        c.set(y,m-1,d,mins/60,mins%60,0);
        c.set(Calendar.MILLISECOND,0);
        return c.getTimeInMillis();
    }
    // Civil date as a local Calendar (display only; Y/M/D exact
    // in any phone zone).
    static Calendar civilCalendar(String dateKey){
        Calendar c=Calendar.getInstance();
        c.set(Integer.parseInt(dateKey.substring(0,4)),
            Integer.parseInt(dateKey.substring(5,7))-1,
            Integer.parseInt(dateKey.substring(8,10)),0,0,0);
        c.set(Calendar.MILLISECOND,0);
        return c;
    }
    static String civilKey(Calendar c){
        return String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,
            c.get(Calendar.DAY_OF_MONTH));
    }
    // Add dateKey/tz to a legacy event and normalise `date` to
    // midnight in the event tz. Returns true when changed.
    static boolean migrateEvent(JSONObject e){
        if(e==null) return false;
        try{
            String key=eventDateKey(e);
            if(key==null) return false;
            String tz=eventTz(e);
            long date=zonedMillis(key,0,tz);
            boolean changed=!key.equals(e.optString("dateKey",""))
                ||!tz.equals(e.optString("tz",""))
                ||e.optLong("date",0)!=date;
            if(changed){
                e.put("dateKey",key); e.put("tz",tz);
                e.put("date",date);
            }
            return changed;
        }catch(Exception ex){ return false; }
    }
    static boolean migrateEvents(JSONArray a){
        boolean changed=false;
        if(a!=null) for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i);
            if(e!=null&&migrateEvent(e)) changed=true;
        }
        return changed;
    }

    // Unique id even for several creates/duplicates in the
    // same millisecond: millis scaled + counter, checked
    // against the live set.
    private static final java.util.concurrent.atomic.AtomicInteger ID_SEQ=
        new java.util.concurrent.atomic.AtomicInteger(
            new java.util.Random().nextInt(1024));
    public static synchronized long newEventId(JSONArray a){
        java.util.HashSet<Long> used=new java.util.HashSet<>();
        if(a!=null) for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i);
            if(e!=null) used.add(e.optLong("id"));
        }
        long cand=System.currentTimeMillis()*1024L
            +(ID_SEQ.getAndIncrement()&1023);
        while(used.contains(cand)) cand++;
        return cand;
    }
    // Persisted, locally-unique alarm request code per event
    // (legacy id&mask collided). Range avoids reserved codes.
    static int derivedAlarmCode(long id,java.util.HashSet<Integer> used){
        long h=id^(id>>>33); h*=0xff51afd7ed558ccdL; h^=h>>>33;
        int code=1000000+(int)Math.floorMod(h,900000L);
        while(used.contains(code)){
            code++; if(code>=1900000) code=1000000;
        }
        return code;
    }
    static boolean ensureAlarmCodes(JSONArray a){
        java.util.HashSet<Integer> used=new java.util.HashSet<>();
        boolean changed=false;
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i); if(e==null) continue;
            int code=e.optInt("alarmCode",0);
            if(code<1000000||code>=1900000||used.contains(code)){
                code=derivedAlarmCode(e.optLong("id"),used);
                try{ e.put("alarmCode",code); }catch(Exception ignored){}
                changed=true;
            }
            used.add(code);
        }
        return changed;
    }
    static void cancelCode(Context ctx,int code){
        try{
            AlarmManager am=(AlarmManager)ctx.getSystemService(
                Context.ALARM_SERVICE);
            if(am==null) return;
            Intent in=new Intent(ctx,CalendarReminderReceiver.class);
            PendingIntent pi=PendingIntent.getBroadcast(ctx,code,in,
                PendingIntent.FLAG_UPDATE_CURRENT
                |PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
        }catch(Exception ignored){}
    }
    // Cancel an event's reminder (new persisted code + legacy
    // code, unless the legacy code now belongs to a survivor).
    public static void cancelReminder(Context ctx,JSONObject e){
        if(e==null) return;
        java.util.HashSet<Integer> survivorCodes=new java.util.HashSet<>();
        JSONArray cur=events(ctx);
        for(int i=0;i<cur.length();i++){
            JSONObject x=cur.optJSONObject(i);
            if(x!=null&&x.optLong("id")!=e.optLong("id"))
                survivorCodes.add(x.optInt("alarmCode",0));
        }
        int code=e.optInt("alarmCode",0);
        if(code>=1000000&&code<1900000) cancelCode(ctx,code);
        int legacy=(int)(e.optLong("id")&0x3fffffff);
        if(legacy!=code&&!survivorCodes.contains(legacy))
            cancelCode(ctx,legacy);
    }
    static void cancelRemoved(Context ctx,JSONArray oldA,JSONArray newA){
        java.util.HashMap<Long,Integer> newCodes=new java.util.HashMap<>();
        java.util.HashSet<Integer> newCodeSet=new java.util.HashSet<>();
        for(int i=0;i<newA.length();i++){
            JSONObject e=newA.optJSONObject(i); if(e==null) continue;
            newCodes.put(e.optLong("id"),e.optInt("alarmCode",0));
            newCodeSet.add(e.optInt("alarmCode",0));
        }
        for(int i=0;i<oldA.length();i++){
            JSONObject e=oldA.optJSONObject(i); if(e==null) continue;
            Integer nc=newCodes.get(e.optLong("id"));
            if(nc!=null&&nc.intValue()==e.optInt("alarmCode",0)) continue;
            int code=e.optInt("alarmCode",0);
            if(code>=1000000&&code<1900000&&!newCodeSet.contains(code))
                cancelCode(ctx,code);
            int legacy=(int)(e.optLong("id")&0x3fffffff);
            if(legacy!=code&&!newCodeSet.contains(legacy))
                cancelCode(ctx,legacy);
        }
    }

    // v4.92 tombstones: a deleted event id is remembered with
    // its deletion time, so a stale server/phone copy can never
    // resurrect it. An event edited/restored AFTER the deletion
    // wins and clears the tombstone. Merge is per-event (by id +
    // modifiedAt), not whole-set, so concurrent adds/edits on
    // phone and server both survive.
    static boolean tombstoneWins(long deletedAt,long modifiedAt){
        return deletedAt>0&&deletedAt>=modifiedAt;
    }
    static String canonicalEvent(JSONObject e){
        if(e==null) return "";
        try{
            JSONObject c=new JSONObject(e.toString());
            // Volatile/derived fields never count as a user
            // edit: server-added createdAt or re-derived date
            // otherwise re-stamps modifiedAt every sync and
            // the set never converges.
            c.remove("alarmCode"); c.remove("modifiedAt");
            c.remove("createdAt"); c.remove("date");
            java.util.ArrayList<String> keys=new java.util.ArrayList<>();
            java.util.Iterator<String> it=c.keys();
            while(it.hasNext()) keys.add(it.next());
            Collections.sort(keys);
            StringBuilder sb=new StringBuilder();
            for(String k:keys) sb.append(k).append('=')
                .append(String.valueOf(c.opt(k))).append(';');
            return sb.toString();
        }catch(Exception ex){ return e.toString(); }
    }
    static int eventTextLen(JSONObject e){
        if(e==null) return 0;
        return e.optString("title","").length()
            +e.optString("location","").length()
            +e.optString("note","").length();
    }
    // Equal modifiedAt: fuller text wins (truncated copy must
    // never beat the full one), then canonical for determinism.
    static boolean eventBeats(JSONObject a,JSONObject b){
        if(b==null) return true;
        int la=eventTextLen(a), lb=eventTextLen(b);
        if(la!=lb) return la>lb;
        return canonicalEvent(a).compareTo(canonicalEvent(b))>0;
    }
    public static JSONArray tombstones(Context ctx){
        String raw=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
            .getString("eventTombstones","[]");
        try{
            JSONArray a=new JSONArray(raw); JSONArray out=new JSONArray();
            java.util.HashMap<Long,Long> m=tombstoneMap(a);
            for(java.util.Map.Entry<Long,Long> en:m.entrySet()){
                JSONObject t=new JSONObject();
                t.put("id",en.getKey().longValue());
                t.put("deletedAt",en.getValue().longValue());
                out.put(t);
            }
            return out;
        }catch(Exception e){ return new JSONArray(); }
    }
    static java.util.HashMap<Long,Long> tombstoneMap(JSONArray a){
        java.util.HashMap<Long,Long> m=new java.util.HashMap<>();
        if(a==null) return m;
        long now=System.currentTimeMillis();
        for(int i=0;i<a.length();i++){
            JSONObject t=a.optJSONObject(i); if(t==null) continue;
            long id=t.optLong("id",0), at=t.optLong("deletedAt",0);
            if(id==0||at<=0) continue; // negative ids are real
            if(at>now) at=now; // future clock skew clamps to now
            if(at<now-365L*86400000L) continue; // 1y retention
            Long old=m.get(id);
            if(old==null||at>old.longValue()) m.put(id,at);
        }
        // cap: keep newest 5000 (same contract as server)
        if(m.size()>5000){
            java.util.ArrayList<java.util.Map.Entry<Long,Long>> list=
                new java.util.ArrayList<>(m.entrySet());
            Collections.sort(list,new Comparator<java.util.Map.Entry<Long,Long>>(){
                public int compare(java.util.Map.Entry<Long,Long> x,
                        java.util.Map.Entry<Long,Long> y){
                    return Long.compare(y.getValue(),x.getValue()); }});
            java.util.HashMap<Long,Long> keep=new java.util.HashMap<>();
            for(int i=0;i<5000;i++) keep.put(list.get(i).getKey(),
                list.get(i).getValue());
            return keep;
        }
        return m;
    }
    static JSONArray tombstoneArray(java.util.HashMap<Long,Long> m){
        JSONArray out=new JSONArray();
        java.util.ArrayList<Long> ids=new java.util.ArrayList<>(m.keySet());
        Collections.sort(ids);
        for(Long id:ids){
            try{ JSONObject t=new JSONObject();
                t.put("id",id.longValue());
                t.put("deletedAt",m.get(id).longValue()); out.put(t);
            }catch(Exception ignored){}
        }
        return out;
    }
    // Per-event merge of two sets + tombstones. Returns
    // {events, tombstones, updatedAt}. Legacy events without
    // modifiedAt fall back to their set's updatedAt only when
    // choosing between two copies; a tombstone still beats a
    // legacy copy (modifiedAt 0), which is the delete case.
    static JSONObject mergeCalendar(JSONArray aEv,JSONArray aTomb,long aAt,
            JSONArray bEv,JSONArray bTomb,long bAt){
        java.util.HashMap<Long,Long> tombs=tombstoneMap(aTomb);
        for(java.util.Map.Entry<Long,Long> en:tombstoneMap(bTomb).entrySet()){
            Long old=tombs.get(en.getKey());
            if(old==null||en.getValue()>old.longValue())
                tombs.put(en.getKey(),en.getValue());
        }
        java.util.HashMap<Long,JSONObject> byId=new java.util.HashMap<>();
        java.util.HashMap<Long,Long> ver=new java.util.HashMap<>();
        JSONArray[] sets={aEv,bEv}; long[] ats={aAt,bAt};
        for(int si=0;si<2;si++){
            JSONArray set=sets[si]; if(set==null) continue;
            for(int i=0;i<set.length();i++){
                JSONObject e=set.optJSONObject(i); if(e==null) continue;
                long id=e.optLong("id",0); if(id==0) continue;
                long mod=e.optLong("modifiedAt",0);
                // Future modifiedAt clamps to now (clock skew
                // must not break sync or win merges forever).
                long nowMs=System.currentTimeMillis();
                if(mod>nowMs) mod=nowMs;
                long v=mod>0?mod:Math.min(nowMs,ats[si]);
                Long oldV=ver.get(id);
                JSONObject curEv=byId.get(id);
                if(oldV==null||v>oldV.longValue()
                        ||(v==oldV.longValue()
                            &&eventBeats(e,curEv))){
                    JSONObject copy;
                    try{ copy=new JSONObject(e.toString()); }
                    catch(Exception ignored){ copy=e; }
                    try{
                        if(mod>0) copy.put("modifiedAt",mod);
                        long cc=copy.optLong("createdAt",0);
                        if(cc>nowMs) copy.put("createdAt",nowMs);
                        // earliest creation wins (restore keeps
                        // old createdAt: no reminder burst)
                        if(curEv!=null){
                            long oc=curEv.optLong("createdAt",0);
                            if(oc>0&&(cc<=0||oc<cc))
                                copy.put("createdAt",oc);
                        }
                    }catch(Exception ignored){}
                    byId.put(id,copy);
                    ver.put(id,v);
                }else if(curEv!=null){
                    long cc=e.optLong("createdAt",0);
                    long oc=curEv.optLong("createdAt",0);
                    if(cc>0&&cc<=nowMs&&(oc<=0||cc<oc))
                        try{ curEv.put("createdAt",cc); }
                        catch(Exception ignored){}
                }
            }
        }
        JSONArray outEv=new JSONArray();
        java.util.ArrayList<Long> ids=new java.util.ArrayList<>(byId.keySet());
        Collections.sort(ids);
        for(Long id:ids){
            JSONObject e=byId.get(id);
            long mod=e.optLong("modifiedAt",0);
            if(mod>System.currentTimeMillis()){
                mod=System.currentTimeMillis();
                try{ e.put("modifiedAt",mod); }catch(Exception ignored){}
            }
            Long del=tombs.get(id);
            if(del!=null&&tombstoneWins(del.longValue(),mod)) continue;
            if(del!=null) tombs.remove(id); // edited/restored after delete
            outEv.put(e);
        }
        // Merged over cap: trim deterministically (newest
        // modifiedAt, then id) like the server, never deadlock.
        if(outEv.length()>5000){
            java.util.ArrayList<JSONObject> all=
                new java.util.ArrayList<>();
            for(int i=0;i<outEv.length();i++)
                all.add(outEv.optJSONObject(i));
            Collections.sort(all,new Comparator<JSONObject>(){
                public int compare(JSONObject x,JSONObject y){
                    int c=Long.compare(y.optLong("modifiedAt",0),
                        x.optLong("modifiedAt",0));
                    return c!=0?c:Long.compare(x.optLong("id",0),
                        y.optLong("id",0)); }});
            JSONArray kept=new JSONArray();
            java.util.ArrayList<JSONObject> top=
                new java.util.ArrayList<>(all.subList(0,5000));
            Collections.sort(top,new Comparator<JSONObject>(){
                public int compare(JSONObject x,JSONObject y){
                    return Long.compare(x.optLong("id",0),
                        y.optLong("id",0)); }});
            for(JSONObject e:top) kept.put(e);
            outEv=kept;
        }
        JSONObject r=new JSONObject();
        try{
            r.put("events",outEv);
            r.put("tombstones",tombstoneArray(tombs));
            r.put("updatedAt",Math.max(0L,Math.min(
                System.currentTimeMillis(),
                Math.max(aAt,bAt))));
        }catch(Exception ignored){}
        return r;
    }
    // Stamp new/changed events, tombstone removed ids, clear a
    // tombstone only for an event (re)created/edited after it.
    static JSONArray prepareSave(Context ctx,JSONArray old,JSONArray a,long now){
        java.util.HashMap<Long,JSONObject> oldBy=new java.util.HashMap<>();
        for(int i=0;i<old.length();i++){
            JSONObject e=old.optJSONObject(i);
            if(e!=null) oldBy.put(e.optLong("id"),e);
        }
        java.util.HashSet<Long> newIds=new java.util.HashSet<>();
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i); if(e==null) continue;
            long id=e.optLong("id"); newIds.add(id);
            JSONObject o=oldBy.get(id);
            try{
                if(o==null||!canonicalEvent(o).equals(canonicalEvent(e))){
                    if(e.optLong("modifiedAt",0)<=0
                            ||o!=null&&e.optLong("modifiedAt",0)
                                <=o.optLong("modifiedAt",0))
                        e.put("modifiedAt",now);
                } else if(o.optLong("modifiedAt",0)>0
                        &&e.optLong("modifiedAt",0)<=0)
                    e.put("modifiedAt",o.optLong("modifiedAt"));
            }catch(Exception ignored){}
            // createdAt: no reminder for a time before the
            // event existed. Legacy events approximate it
            // from their previous modifiedAt.
            try{
                long cr=e.optLong("createdAt",0);
                if(cr>now) e.put("createdAt",now); // skew clamp
                else if(o!=null&&o.optLong("createdAt",0)>0
                        &&(cr<=0||o.optLong("createdAt",0)<cr))
                    e.put("createdAt",o.optLong("createdAt",0));
                else if(cr<=0){
                    if(o==null) e.put("createdAt",now);
                    else if(o.optLong("modifiedAt",0)>0)
                        e.put("createdAt",o.optLong("modifiedAt"));
                }
            }catch(Exception ignored){}
        }
        java.util.HashMap<Long,Long> tombs=tombstoneMap(tombstones(ctx));
        for(Long id:oldBy.keySet())
            if(!newIds.contains(id)) tombs.put(id,now);
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i); if(e==null) continue;
            Long del=tombs.get(e.optLong("id"));
            if(del!=null&&e.optLong("modifiedAt",0)>del.longValue())
                tombs.remove(e.optLong("id"));
        }
        return tombstoneArray(tombs);
    }
    // v4.95 sync/save validation clamps (pure).
    static int clampRepeat(int repeat){
        return Math.max(0,Math.min(4,repeat)); }
    static int clampReminderMin(int reminderMin){
        return Math.max(-1,Math.min(10080,reminderMin)); }
    static boolean syncEventCountOk(int count){
        return count>=0&&count<=5000; }
    // A save/restore set is validated only when every event
    // is a well-formed object with a unique non-zero id
    // (negative ids exist on the server and are valid), a
    // non-empty title and a sane date/repeat/reminder.
    static boolean validatedEvents(JSONArray a){
        if(a==null||!syncEventCountOk(a.length())) return false;
        java.util.HashSet<Long> ids=new java.util.HashSet<>();
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i);
            if(e==null) return false;
            long id=e.optLong("id",0);
            if(id==0||ids.contains(id)) return false;
            ids.add(id);
            if(!(e.opt("title") instanceof String)
                    ||e.optString("title").trim().length()==0
                    ||e.optString("title").length()>300) return false;
            if(!(e.opt("date") instanceof Number)
                    ||e.optLong("date")<=0
                    ||e.optLong("date")>4102444800000L) return false;
            if(e.has("dateKey")&&(!(e.opt("dateKey") instanceof String)
                    ||!validDateKey(e.optString("dateKey")))) return false;
            if(e.has("tz")&&(!(e.opt("tz") instanceof String)
                    ||!validTz(e.optString("tz")))) return false;
            if(e.has("repeat")&&(!(e.opt("repeat") instanceof Number)
                    ||e.optInt("repeat",0)!=clampRepeat(
                        e.optInt("repeat",0)))) return false;
            if(e.has("reminderMin")
                    &&(!(e.opt("reminderMin") instanceof Number)
                    ||e.optInt("reminderMin",-1)!=clampReminderMin(
                        e.optInt("reminderMin",-1)))) return false;
            // Same text caps as server (300/2000/2000).
            if(e.optString("location","").length()>2000
                    ||e.optString("note","").length()>2000)
                return false;
        }
        return true;
    }
    public static void saveEvents(Context ctx,JSONArray a){
        synchronized(LOCK){ saveEventsLocked(ctx,a); }
    }
    private static void saveEventsLocked(Context ctx,JSONArray a){
        JSONArray old=events(ctx);
        long now=System.currentTimeMillis();
        JSONArray tombs=prepareSave(ctx,old,a,now); // v4.92 tombstones
        ensureAlarmCodes(a);
        cancelRemoved(ctx,old,a); // delete/restore: no orphan alarms
        SharedPreferences.Editor ed=ctx.getSharedPreferences(
            PREFS,Context.MODE_PRIVATE).edit()
            .putString("events",a.toString())
            .putString("eventTombstones",tombs.toString())
            .putLong("eventsUpdatedAt",now);
        // v4.95 quarantine clear on validated save/restore,
        // in the SAME edit and before syncAsync below: the
        // old code cleared it only after restore's save had
        // already tried (and skipped) the sync, and a
        // normal validated save never cleared it at all,
        // so sync stayed paused forever after corruption.
        // An unvalidated set never clears quarantine.
        if(validatedEvents(a)) ed.putBoolean("eventsQuarantined",false);
        ed.commit(); // durability: edit must survive process death
        rescheduleAll(ctx);
        syncAsync(ctx,null); // own server backup, quota-safe: on change only
    }
    // Merge server set with the CURRENT local set (an edit made
    // while sync was in flight is never overwritten), honouring
    // tombstones from both sides. Returns true when the merged
    // result differs from what the server sent, so the caller
    // can push the merge back once.
    static boolean applyServerEvents(Context ctx,JSONArray a,JSONArray srvTomb,long updatedAt){
        synchronized(LOCK){
            return applyServerEventsLocked(ctx,a,srvTomb,updatedAt);
        }
    }
    private static boolean applyServerEventsLocked(Context ctx,JSONArray a,JSONArray srvTomb,long updatedAt){
        // Clamp server clock: a future updatedAt must not
        // poison every later merge comparison.
        updatedAt=Math.max(0L,Math.min(
            System.currentTimeMillis(),updatedAt));
        SharedPreferences pr=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        JSONArray old=events(ctx);
        JSONObject merged=mergeCalendar(old,tombstones(ctx),
            pr.getLong("eventsUpdatedAt",0),a,srvTomb,updatedAt);
        JSONArray out=merged.optJSONArray("events");
        JSONArray tombs=merged.optJSONArray("tombstones");
        if(out==null) out=new JSONArray();
        if(tombs==null) tombs=new JSONArray();
        // keep local alarm codes for surviving events
        java.util.HashMap<Long,Integer> codes=new java.util.HashMap<>();
        java.util.HashMap<Long,Long> created=new java.util.HashMap<>();
        for(int i=0;i<old.length();i++){
            JSONObject e=old.optJSONObject(i);
            if(e!=null&&e.optInt("alarmCode",0)>0)
                codes.put(e.optLong("id"),e.optInt("alarmCode"));
            if(e!=null&&e.optLong("createdAt",0)>0)
                created.put(e.optLong("id"),e.optLong("createdAt"));
        }
        for(int i=0;i<out.length();i++){
            JSONObject e=out.optJSONObject(i);
            if(e==null) continue;
            Integer code=codes.get(e.optLong("id"));
            try{
                if(code!=null) e.put("alarmCode",code.intValue());
                else e.remove("alarmCode");
                Long cr=created.get(e.optLong("id"));
                if(cr!=null&&e.optLong("createdAt",0)<=0)
                    e.put("createdAt",cr.longValue());
            }catch(Exception ignored){}
        }
        ensureAlarmCodes(out);
        cancelRemoved(ctx,old,out);
        long mergedAt=Math.max(0L,Math.min(
            System.currentTimeMillis(),
            Math.max(updatedAt,pr.getLong("eventsUpdatedAt",0))));
        pr.edit()
            .putString("events",out.toString())
            .putString("eventTombstones",tombs.toString())
            .putLong("eventsUpdatedAt",mergedAt)
            .putBoolean("eventsQuarantined",false).commit();
        rescheduleAll(ctx);
        // Full tombstone-map compare (size alone missed a
        // same-size different-id/deletedAt divergence).
        return !canonicalSet(out).equals(canonicalSet(a))
            ||!tombstoneMap(tombs).equals(tombstoneMap(srvTomb));
    }
    // Strict server-event validation: typed/ranged fields
    // like restore; repeat/reminder clamped, everything
    // else out of range rejects the whole server set so a
    // poisoned response never arms alarms or balloons store.
    static boolean sanitizeServerEvents(JSONArray a){
        if(a==null||!syncEventCountOk(a.length())) return false;
        java.util.HashSet<Long> ids=new java.util.HashSet<>();
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i);
            if(e==null) return false;
            if(!(e.opt("id") instanceof Number)) return false;
            long id=e.optLong("id",0);
            if(id==0||ids.contains(id)) return false;
            ids.add(id);
            if(!(e.opt("title") instanceof String)
                    ||e.optString("title").trim().length()==0
                    ||e.optString("title").length()>300) return false;
            if(!(e.opt("date") instanceof Number)
                    ||e.optLong("date")<=0
                    ||e.optLong("date")>4102444800000L) return false;
            String[] numFields={"startMin","endMin","birthYear",
                "modifiedAt","createdAt","repeat","reminderMin"};
            for(String f:numFields)
                if(e.has(f)&&!(e.opt(f) instanceof Number))
                    return false;
            int startMin=e.optInt("startMin",540);
            int endMin=e.optInt("endMin",600);
            int birthYear=e.optInt("birthYear",0);
            if(startMin<0||startMin>1439||endMin<0||endMin>1440
                    ||(!(e.optBoolean("allDay")
                        ||e.optBoolean("importantDay"))
                        &&endMin<=startMin)
                    ||(birthYear!=0&&(birthYear<1900
                        ||birthYear>2100))
                    ||e.optLong("modifiedAt",0)<0
                    ||e.optLong("createdAt",0)<0) return false;
            String[] boolFields={"allDay","important","importantDay"};
            for(String f:boolFields)
                if(e.has(f)&&!(e.opt(f) instanceof Boolean))
                    return false;
            String[] tzFields={"dateKey","tz"};
            for(String f:tzFields)
                if(e.has(f)&&!(e.opt(f) instanceof String))
                    return false;
            String[] strFields={"location","note"};
            for(String f:strFields){
                if(e.has(f)&&!(e.opt(f) instanceof String))
                    return false;
                if(e.optString(f).length()>2000) return false;
            }
            try{
                e.put("repeat",clampRepeat(e.optInt("repeat",0)));
                e.put("reminderMin",clampReminderMin(
                    e.optInt("reminderMin",-1)));
                e.remove("alarmCode"); // local codes only
                // v4.97: legacy server copy gains dateKey/tz;
                // an invalid dateKey/tz is repaired from the
                // legacy Dhaka date, never trusted as-is.
                if(!validDateKey(e.optString("dateKey","")))
                    e.remove("dateKey");
                if(!validTz(e.optString("tz",""))) e.remove("tz");
                migrateEvent(e);
            }catch(Exception ignored){ return false; }
        }
        return true;
    }
    static String canonicalSet(JSONArray a){
        if(a==null) return "";
        java.util.ArrayList<String> parts=new java.util.ArrayList<>();
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i);
            if(e!=null) parts.add(e.optLong("id")+":"
                +e.optLong("modifiedAt",0)+":"+canonicalEvent(e));
        }
        Collections.sort(parts);
        return parts.toString();
    }
    // v4.95 canonical dedupe key (pure): one spelling for
    // phone alarm, server FCM copy and holiday notice.
    // Numeric id:start loses leading zeros/plus/space;
    // holiday:date:when lower-cases the when; anything
    // else is trimmed. Storage additionally URL-encodes
    // the key so a server-supplied ';'/'@' can never forge
    // or split a shownKeys entry; legacy raw entries are
    // still recognised on read (canonical compare).
    static String canonicalShownKey(String key){
        if(key==null) return null;
        String k=key.trim();
        if(k.length()==0) return k;
        String[] parts=k.split(":",-1);
        if(parts.length==2){
            try{
                long id=Long.parseLong(parts[0].trim());
                long start=Long.parseLong(parts[1].trim());
                if(id!=0&&start>0) return id+":"+start;
            }catch(Exception ignored){}
        }
        // Holiday keys carry the name hash as a 4th part
        // (server sentKey/eventKey): a renamed holiday is a
        // NEW key and re-announces once, the same name keeps
        // the same key so one-sound dedupe still holds. The
        // legacy 3-part spelling stays recognised.
        if(parts.length==4&&"holiday".equalsIgnoreCase(parts[0].trim()))
            return "holiday:"+parts[1].trim()+":"
                +parts[2].trim().toLowerCase(Locale.US)+":"
                +parts[3].trim().toLowerCase(Locale.US);
        if(parts.length==3&&"holiday".equalsIgnoreCase(parts[0].trim()))
            return "holiday:"+parts[1].trim()+":"
                +parts[2].trim().toLowerCase(Locale.US);
        if(parts.length==3&&"holiday-new".equalsIgnoreCase(parts[0].trim()))
            return "holiday-new:"+parts[1].trim()+":"
                +parts[2].trim().toLowerCase(Locale.US);
        if(parts.length==2&&"holiday-new".equalsIgnoreCase(parts[0].trim()))
            return "holiday-new:"+parts[1].trim();
        return k;
    }
    // Same hash as the server's hashStr (UTF-16 code units,
    // 32-bit imul arithmetic): phone and server derive the
    // identical holiday name hash for dedupe keys.
    static String holidayNameHash(String name){
        String s=name==null?"":name;
        int h1=0xdeadbeef,h2=0x41c6ce57;
        for(int i=0;i<s.length();i++){
            int ch=s.charAt(i);
            h1=(h1^ch)*0x9e3779b1;
            h2=(h2^ch)*0x5f356495;
        }
        h1=(h1^(h1>>>16))*0x85ebca6b
            ^((h2^(h2>>>13))*0xc2b2ae35);
        h2=(h2^(h2>>>16))*0x85ebca6b
            ^((h1^(h1>>>13))*0xc2b2ae35);
        return String.format(Locale.US,"%08x%08x",
            Integer.valueOf(h2),Integer.valueOf(h1));
    }
    static String encShownKey(String canonical){
        try{ return java.net.URLEncoder.encode(canonical,"UTF-8"); }
        catch(Exception e){ return canonical; }
    }
    static boolean shownEntryMatches(String storedKey,String canonical){
        if(storedKey==null||canonical==null) return false;
        if(storedKey.equals(encShownKey(canonical))) return true;
        // Legacy raw entry from older builds.
        return canonical.equals(canonicalShownKey(storedKey));
    }
    // One-sound dedupe between phone alarm and server FCM copy.
    public static synchronized boolean wasShown(Context ctx,String key){
        String canon=canonicalShownKey(key);
        if(canon==null||canon.length()==0) return false;
        String all=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
            .getString("shownKeys","");
        long now=System.currentTimeMillis();
        for(String e:all.split(";")){
            int at=e.lastIndexOf('@'); if(at<=0) continue;
            if(shownEntryMatches(e.substring(0,at),canon)){
                try{ long ts=Long.parseLong(e.substring(at+1));
                    // 30d retention (7-day reminder key must
                    // outlive the event); future ts = corrupt.
                    if(ts<=now&&now-ts<30*86400000L) return true;
                }catch(Exception ignored){}
            }
        }
        return false;
    }
    public static synchronized void markShown(Context ctx,String key){ // v4.94 RMW lock
        String canon=canonicalShownKey(key);
        if(canon==null||canon.length()==0) return;
        SharedPreferences pr=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        long now=System.currentTimeMillis();
        StringBuilder sb=new StringBuilder(encShownKey(canon)+"@"+now);
        int kept=1;
        // Prune by age (30d), cap 2000: the old 500 cap
        // evicted still-relevant keys, and an evicted key
        // re-fired its reminder.
        for(String e:pr.getString("shownKeys","").split(";")){
            int at=e.lastIndexOf('@'); if(at<=0||kept>=2000) continue;
            if(shownEntryMatches(e.substring(0,at),canon)) continue;
            try{ long ts=Long.parseLong(e.substring(at+1));
                if(ts<=now&&now-ts<30*86400000L){
                    sb.append(';').append(e); kept++; }
            }catch(Exception ignored){}
        }
        pr.edit().putString("shownKeys",sb.toString()).commit(); // v4.94
    }
    static final String CAL_SYNC_URL=
        "https://instaweather-push.pallobhasan62.workers.dev/calendar-sync";
    // POST events+tombstones+updatedAt; server merges per-event
    // and returns the merged set + holiday list. Runs on change and on
    // calendar open only (no polling, quota-safe). Failure is
    // silent: phone calendar keeps working fully offline.
    public interface SyncDone{ void done(boolean ok); }
    // Single-flight sync: concurrent triggers coalesce into
    // at most a bounded rerun, callbacks all delivered once.
    private static final Object SYNC_LOCK=new Object();
    private static boolean SYNC_RUNNING=false;
    private static boolean SYNC_AGAIN=false;
    private static final java.util.List<SyncDone> SYNC_CBS=
        new ArrayList<>();
    // Legacy callback fires ONLY on success ("Sync done"
    // must never show for a failed sync).
    public static void syncAsync(final Context ctx0,final Runnable done){
        syncAsyncResult(ctx0,new SyncDone(){ public void done(boolean ok){
            if(ok&&done!=null) done.run(); }});
    }
    public static void syncAsyncResult(final Context ctx0,final SyncDone done){
        final Context ctx=ctx0.getApplicationContext();
        boolean start=false;
        synchronized(SYNC_LOCK){
            if(done!=null) SYNC_CBS.add(done);
            if(SYNC_RUNNING) SYNC_AGAIN=true;
            else{ SYNC_RUNNING=true; start=true; }
        }
        if(!start) return;
        new Thread(new Runnable(){ public void run(){
            boolean ok=false;
            for(int pass=0;pass<3;pass++){
                synchronized(SYNC_LOCK){ SYNC_AGAIN=false; }
                ok=syncOnce(ctx);
                java.util.List<SyncDone> deliver=null;
                synchronized(SYNC_LOCK){
                    if(SYNC_AGAIN&&pass<2) continue;
                    SYNC_RUNNING=false; SYNC_AGAIN=false;
                    deliver=new ArrayList<>(SYNC_CBS);
                    SYNC_CBS.clear();
                }
                for(SyncDone cb:deliver)
                    try{ cb.done(ok); }catch(Exception ignored){}
                break;
            }
        }}).start();
    }
    // One calendar-sync POST. Returns {httpCode, bodyText}
    // or null on network failure.
    private static String[] postCalendarChunk(String auth,
            JSONObject body){
        java.net.HttpURLConnection con=null;
        try{
            con=(java.net.HttpURLConnection)
                new java.net.URL(CAL_SYNC_URL).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(10000); con.setReadTimeout(15000);
            con.setRequestProperty("content-type","application/json");
            con.setRequestProperty("x-app-secret",auth);
            con.setDoOutput(true);
            byte[] out=body.toString().getBytes("UTF-8");
            java.io.OutputStream os=con.getOutputStream();
            try{ os.write(out); }finally{ os.close(); }
            int code=con.getResponseCode();
            if(code!=200) return new String[]{String.valueOf(code),""};
            // Capped response read: a poisoned/huge body
            // must not exhaust memory.
            java.io.InputStream in=con.getInputStream();
            try{
                java.io.ByteArrayOutputStream bos=
                    new java.io.ByteArrayOutputStream();
                byte[] buf=new byte[8192]; int n;
                while((n=in.read(buf))>0){
                    bos.write(buf,0,n);
                    if(bos.size()>10*1024*1024) return null;
                }
                return new String[]{"200",
                    new String(bos.toByteArray(),"UTF-8")};
            }finally{ in.close(); }
        }catch(Exception e){ return null; }
        finally{
            if(con!=null) try{ con.disconnect(); }
                catch(Exception ignored){}
        }
    }
    private static boolean syncOnce(Context ctx){
            try{
                if(eventsQuarantined(ctx)) return false;
                SharedPreferences pr=ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE);
                JSONArray allEvents=events(ctx);
                JSONArray allTomb=tombstones(ctx);
                long updAt=pr.getLong("eventsUpdatedAt",0);
                String token=PushReceiver.prefs(ctx).getString("fcmToken","");
                String auth=PushReceiver.authHeader(ctx,token);
                if(auth==null||auth.length()==0) return false;
                // Chunked sync: server merges per-event, so a
                // large set uploads in parts (<=500 events and
                // ~1.2MB each, under the server 5000/2MB caps)
                // instead of one body that 413s forever. A 413
                // chunk splits in half and retries; only a
                // single-event 413 gives up, with the reason
                // kept for the UI/retry instead of silent fail.
                java.util.ArrayDeque<JSONArray> queue=
                    new java.util.ArrayDeque<>();
                JSONArray chunk=new JSONArray(); int chunkBytes=0;
                for(int i=0;i<allEvents.length();i++){
                    JSONObject e=allEvents.optJSONObject(i);
                    int len=e==null?2:e.toString().length()+1;
                    if(chunk.length()>0&&(chunk.length()>=500
                            ||chunkBytes+len>1200000)){
                        queue.add(chunk);
                        chunk=new JSONArray(); chunkBytes=0;
                    }
                    chunk.put(e); chunkBytes+=len;
                }
                queue.add(chunk); // at least one (pull) chunk
                String respText=null; boolean firstChunk=true;
                int guard=0;
                while(!queue.isEmpty()){
                    if(++guard>64) return false; // split bound
                    JSONArray part=queue.poll();
                    JSONObject body=new JSONObject();
                    body.put("events",part);
                    body.put("tombstones",
                        firstChunk?allTomb:new JSONArray());
                    body.put("updatedAt",updAt);
                    // Chunked download too: merged set comes
                    // back in id-cursor pages (see below), so
                    // 5000 big events never exceed the 10MB
                    // read cap. Old server ignores this and
                    // returns the full set as before.
                    body.put("downloadLimit",500);
                    String[] res=postCalendarChunk(auth,body);
                    if(res==null) return false;
                    if("413".equals(res[0])){
                        if(part.length()<=1){
                            pr.edit().putString("lastSyncError",
                                "Calendar event too large to sync"
                                +" (413); will retry").commit();
                            return false;
                        }
                        int half=part.length()/2;
                        JSONArray a=new JSONArray(), b=new JSONArray();
                        for(int i=0;i<part.length();i++)
                            (i<half?a:b).put(part.opt(i));
                        // Re-queue halves first, order kept; the
                        // tombstone chunk stays first overall.
                        java.util.ArrayDeque<JSONArray> rest=
                            new java.util.ArrayDeque<>(queue);
                        queue.clear(); queue.add(a); queue.add(b);
                        queue.addAll(rest);
                        continue;
                    }
                    if(!"200".equals(res[0])) return false;
                    firstChunk=false;
                    respText=res[1]; // last chunk = merged page 1
                }
                if(respText==null) return false;
                JSONObject r=new JSONObject(respText);
                // Chunked download: collect id-cursor pages
                // (empty-upload pulls) until eventsNextAfterId
                // is null/absent (absent = old server, full
                // set in one response). Tombstones/holidays/
                // updatedAt come from the FIRST page only.
                // If the set changes mid-download (version/
                // total mismatch) restart paging from page 1
                // (bounded), never mix two snapshots.
                JSONArray srvEvents=null;
                for(int restart=0;;restart++){
                    if(!r.optBoolean("ok")) return false;
                    // Events array is required: a response
                    // without it is malformed, never "success".
                    if(!r.has("events")||r.isNull("events"))
                        return false;
                    JSONArray page=r.optJSONArray("events");
                    if(page==null) return false;
                    srvEvents=new JSONArray();
                    for(int i=0;i<page.length();i++)
                        srvEvents.put(page.opt(i));
                    String version=r.optString("eventsVersion","");
                    long total=r.optLong("eventsTotal",-1);
                    JSONObject cur=r; boolean changed=false;
                    int pages=0;
                    long prevAfter=0; boolean havePrev=false;
                    while(cur.has("eventsNextAfterId")
                            &&!cur.isNull("eventsNextAfterId")){
                        if(++pages>64) return false; // page bound
                        long after=cur.optLong(
                            "eventsNextAfterId",0);
                        // Negative cursors are real (negative
                        // event ids page first); 0/null means
                        // first page and is never a cursor.
                        // Cursors must strictly increase.
                        if(after==0||page.length()==0
                                ||(havePrev&&after<=prevAfter))
                            return false;
                        prevAfter=after; havePrev=true;
                        JSONObject pull=new JSONObject();
                        pull.put("events",new JSONArray());
                        pull.put("tombstones",new JSONArray());
                        pull.put("updatedAt",updAt);
                        pull.put("downloadLimit",500);
                        pull.put("downloadAfterId",after);
                        String[] res=postCalendarChunk(auth,pull);
                        if(res==null||!"200".equals(res[0]))
                            return false;
                        JSONObject nxt=new JSONObject(res[1]);
                        if(!nxt.optBoolean("ok")) return false;
                        page=nxt.optJSONArray("events");
                        if(page==null) return false;
                        if((version.length()>0&&!version.equals(
                                nxt.optString("eventsVersion","")))
                                ||(total>=0&&nxt.optLong(
                                    "eventsTotal",-1)!=total)){
                            changed=true; break;
                        }
                        for(int i=0;i<page.length();i++)
                            srvEvents.put(page.opt(i));
                        if(!syncEventCountOk(srvEvents.length()))
                            return false;
                        cur=nxt;
                    }
                    if(!changed&&total>=0
                            &&srvEvents.length()!=total)
                        changed=true; // short/overlong snapshot
                    if(!changed) break;
                    if(restart>=2) return false;
                    JSONObject pull=new JSONObject();
                    pull.put("events",new JSONArray());
                    pull.put("tombstones",new JSONArray());
                    pull.put("updatedAt",updAt);
                    pull.put("downloadLimit",500);
                    String[] res=postCalendarChunk(auth,pull);
                    if(res==null||!"200".equals(res[0]))
                        return false;
                    r=new JSONObject(res[1]); // fresh page 1
                }
                if(!sanitizeServerEvents(srvEvents)) return false;
                JSONArray srvTomb=null;
                if(r.has("tombstones")&&!r.isNull("tombstones")){
                    srvTomb=r.optJSONArray("tombstones");
                    if(srvTomb==null
                            ||!syncEventCountOk(srvTomb.length()))
                        return false;
                    for(int i=0;i<srvTomb.length();i++){
                        JSONObject t=srvTomb.optJSONObject(i);
                        if(t==null
                                ||!(t.opt("id") instanceof Number)
                                ||!(t.opt("deletedAt")
                                    instanceof Number)
                                ||t.optLong("id",0)==0
                                ||t.optLong("deletedAt",0)<=0)
                            return false;
                    }
                }
                long srvAt=Math.max(0L,Math.min(
                    System.currentTimeMillis(),
                    r.optLong("updatedAt",0)));
                boolean pushBack=applyServerEvents(ctx,srvEvents,
                    srvTomb,srvAt);
                // Local edit/delete during flight merged in:
                // rerun (single-flight) so server converges.
                if(pushBack) syncAsync(ctx,null);
                JSONObject hol=r.optJSONObject("holidays");
                JSONArray holDel=null;
                if(r.has("holidayDeleted")&&!r.isNull("holidayDeleted")){
                    holDel=r.optJSONArray("holidayDeleted");
                    if(holDel==null||holDel.length()>1000) return false;
                    for(int i=0;i<holDel.length();i++)
                        if(!validDateKey(holDel.optString(i,"")))
                            return false;
                }
                if((hol!=null&&hol.length()>0)||holDel!=null)
                    mergeServerHolidays(ctx,hol,holDel);
                else attemptPendingHolidayNotifies(ctx);
                pr.edit().putLong("lastSyncAt",
                    System.currentTimeMillis())
                    .remove("lastSyncError").commit();
                return true;
            }catch(Exception ignored){ return false; }
    }
    // Store server holidays; a new/changed upcoming holiday
    // (sudden govt holiday) is told once, same alert sound.
    // Pending-notify list persists until delivery succeeds,
    // so a failed/blocked notify retries on the next sync
    // instead of being lost when prev is updated.
    static long parseHolidayDate(String date){
        try{
            java.text.SimpleDateFormat f=new java.text
                .SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH);
            f.setLenient(false);
            return f.parse(date).getTime();
        }catch(Exception e){ return 0; }
    }
    static java.util.LinkedHashMap<String,String>
            loadPendingHolidays(SharedPreferences pr){
        java.util.LinkedHashMap<String,String> m=
            new java.util.LinkedHashMap<>();
        try{
            JSONArray a=new JSONArray(pr.getString(
                "holidayNotifyPending","[]"));
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i);
                if(e==null) continue;
                String d=e.optString("date",""),
                    n=e.optString("name","");
                if(parseHolidayDate(d)>0&&n.length()>0
                        &&n.length()<=200) m.put(d,n);
            }
        }catch(Exception ignored){}
        return m;
    }
    static JSONArray pendingHolidayArray(
            java.util.Map<String,String> m){
        JSONArray a=new JSONArray();
        for(java.util.Map.Entry<String,String> en:m.entrySet()){
            try{ JSONObject e=new JSONObject();
                e.put("date",en.getKey()); e.put("name",en.getValue());
                a.put(e);
            }catch(Exception ignored){}
        }
        return a;
    }
    private static final java.util.concurrent.atomic.AtomicBoolean
        HOLIDAY_NOTIFYING=new java.util.concurrent.atomic
            .AtomicBoolean(false);
    static void attemptPendingHolidayNotifies(Context ctx){
        if(!HOLIDAY_NOTIFYING.compareAndSet(false,true)) return;
        try{
            SharedPreferences pr=ctx.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE);
            java.util.LinkedHashMap<String,String> pending=
                loadPendingHolidays(pr);
            if(pending.isEmpty()) return;
            if(!pr.getBoolean("holidayNotify",true)){
                // Opted out: drop, do not spam later.
                pr.edit().remove("holidayNotifyPending").commit();
                return;
            }
            long now=System.currentTimeMillis();
            // No evening/night spam: late-added holiday is
            // announced 08:00-20:00 (same day if added in the
            // window, else next morning; server 08:00 tick is
            // the other path). Pending survives the wait.
            int hour=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            if(hour<8||hour>=20) return;
            String todayKey=new java.text.SimpleDateFormat(
                "yyyy-MM-dd",Locale.ENGLISH).format(new Date(now));
            boolean changed=false;
            for(String date:new ArrayList<>(pending.keySet())){
                String name=pending.get(date);
                long at=parseHolidayDate(date);
                // Name hash in the key: a renamed holiday
                // re-announces once; same name dedupes.
                String key="holiday-new:"+date+":"
                    +holidayNameHash(name);
                if(at<=0||date.compareTo(todayKey)<0
                        ||at>now+60*86400000L||wasShown(ctx,key)){
                    pending.remove(date); changed=true; continue;
                }
                boolean delivered=false;
                long holExpires=0;
                try{
                    java.text.SimpleDateFormat hf=new java.text
                        .SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",
                            Locale.ENGLISH);
                    hf.setTimeZone(java.util.TimeZone
                        .getTimeZone("Asia/Dhaka"));
                    hf.setLenient(false);
                    holExpires=hf.parse(date+" 23:59:59.999")
                        .getTime();
                }catch(Exception ignored){}
                try{ delivered=WeatherEngine.notifyAlertSevMeta(ctx,
                    "Govt holiday",displayHoliday(name)+" \u00b7 "+date,
                    730000+Math.abs(date.hashCode()%9000),2,null,null,
                    null,now,new WeatherEngine.AlertMeta(
                        "holiday",now,holExpires)); }
                catch(Exception ignored){}
                if(delivered){
                    markShown(ctx,key);
                    pending.remove(date); changed=true;
                }
                // else: stays pending, retried next sync
            }
            if(changed) pr.edit().putString("holidayNotifyPending",
                pendingHolidayArray(pending).toString()).commit();
        }catch(Exception ignored){}
        finally{ HOLIDAY_NOTIFYING.set(false); }
    }
    static void mergeServerHolidays(Context ctx,JSONObject hol,
            JSONArray holDel){
        try{
            if((hol==null||hol.length()==0||hol.length()>1000)
                    &&(holDel==null||holDel.length()>1000)){
                attemptPendingHolidayNotifies(ctx); return;
            }
            java.util.HashSet<String> deleted=new java.util.HashSet<>();
            if(holDel!=null) for(int i=0;i<holDel.length();i++){
                String k=holDel.optString(i,"");
                if(validDateKey(k)) deleted.add(k);
            }
            JSONObject clean=new JSONObject();
            java.util.Iterator<String> kit=hol==null
                ?java.util.Collections.<String>emptyIterator()
                :hol.keys();
            while(kit.hasNext()){
                String k=kit.next(); Object v=hol.opt(k);
                if(parseHolidayDate(k)>0&&v instanceof String
                        &&((String)v).trim().length()>0
                        &&((String)v).trim().length()<=200)
                    clean.put(k,((String)v).trim());
            }
            // Deletions win over a same-date server entry too.
            for(String k:deleted) clean.remove(k);
            if(clean.length()==0&&deleted.isEmpty()){
                attemptPendingHolidayNotifies(ctx); return;
            }
            synchronized(LOCK){
                SharedPreferences pr=ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE);
                JSONObject prev;
                try{ prev=new JSONObject(pr.getString(
                    "serverHolidays","{}")); }
                catch(Exception e){ prev=new JSONObject(); }
                boolean first=prev.length()==0;
                java.util.LinkedHashMap<String,String> pending=
                    loadPendingHolidays(pr);
                // Prune pending the server no longer lists
                // (or that now matches the built-in list).
                for(String date:new ArrayList<>(pending.keySet()))
                    if(deleted.contains(date)||!clean.has(date)
                            ||clean.optString(date,"")
                            .equals(HOLIDAYS.get(date)))
                        pending.remove(date);
                {
                    java.util.Iterator<String> it=clean.keys();
                    while(it.hasNext()){
                        String date=it.next();
                        String name=clean.optString(date,"");
                        if(name.equals(prev.optString(date,"")))
                            continue;
                        if(name.equals(HOLIDAYS.get(date))) continue;
                        long at=parseHolidayDate(date);
                        long now=System.currentTimeMillis();
                        // First sync: only a today/tomorrow
                        // extra (sudden holiday) is announced,
                        // not every stored extra at once.
                        long horizon=first?2*86400000L
                            :60*86400000L;
                        String todayKey=new java.text
                            .SimpleDateFormat("yyyy-MM-dd",
                            Locale.ENGLISH).format(new Date(now));
                        if(date.compareTo(todayKey)<0
                                ||at>now+horizon) continue;
                        pending.put(date,name);
                    }
                }
                JSONArray delArr=new JSONArray();
                java.util.ArrayList<String> delSorted=
                    new ArrayList<>(deleted);
                Collections.sort(delSorted);
                for(String k:delSorted) delArr.put(k);
                pr.edit().putString("serverHolidays",clean.toString())
                    .putString("serverHolidayDeleted",delArr.toString())
                    .putString("holidayNotifyPending",
                        pendingHolidayArray(pending).toString())
                    .commit();
            }
            attemptPendingHolidayNotifies(ctx);
        }catch(Exception ignored){}
    }
    // Read-only parsed-events cache for per-cell rendering
    // (Year calls eventsOn ~365x; events() re-parsed the whole
    // store per cell). Callers must NOT mutate the result;
    // events() stays the fresh-copy path for edit/save.
    static String cachedEventsRaw=null;
    static JSONArray cachedEvents=null;
    static JSONArray eventsReadOnly(Context ctx){
        SharedPreferences pr=ctx.getSharedPreferences(PREFS,
            Context.MODE_PRIVATE);
        String raw=pr.getString("events","[]");
        synchronized(LOCK){
            if(cachedEvents!=null&&raw.equals(cachedEventsRaw))
                return cachedEvents;
            JSONArray out;
            try{
                JSONArray a=new JSONArray(raw); out=new JSONArray();
                boolean bad=false;
                for(int i=0;i<a.length();i++){
                    JSONObject e=a.optJSONObject(i);
                    if(e==null) bad=true; else out.put(e);
                }
                if(bad) quarantine(ctx,raw);
                else if(migrateEvents(out)){
                    String migrated=out.toString();
                    pr.edit().putString("events",migrated).commit();
                    raw=migrated;
                }
            }catch(Exception e){
                quarantine(ctx,raw);
                pr.edit().putString("events","[]")
                    .putBoolean("eventsQuarantined",true).apply();
                out=new JSONArray(); raw="[]";
            }
            cachedEventsRaw=raw; cachedEvents=out;
            return out;
        }
    }
    public static List<JSONObject> eventsOn(Context ctx,Calendar day){
        List<JSONObject> out=new ArrayList<>();
        JSONArray a=eventsReadOnly(ctx);
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i); if(e==null) continue;
            if(occursOn(e,day)) out.add(e);
        }
        Collections.sort(out,new Comparator<JSONObject>(){
            public int compare(JSONObject x,JSONObject y){
                return x.optInt("startMin")-y.optInt("startMin"); }});
        return out;
    }
    // All-day / important-day reminders anchor at 09:00
    // regardless of any legacy stored startMin.
    static int anchorMin(JSONObject e){
        if(e.optBoolean("allDay")||e.optBoolean("importantDay")) return 540;
        return Math.max(0,Math.min(1439,e.optInt("startMin",540)));
    }
    // Monthly/yearly clamp: Jan 31 -> Feb 28/29 -> Mar 31;
    // Feb 29 yearly -> Feb 28 in non-leap years. occursOn and
    // nextStart use this same rule, so they always agree.
    // v4.97 civil-date occurrence: the viewed day and the
    // event base are compared as yyyy-MM-dd civil dates, so a
    // phone timezone change can never shift an event's day.
    static boolean occursOn(JSONObject e,Calendar day){
        String key=eventDateKey(e);
        if(key==null||day==null) return false;
        Calendar base=civilCalendar(key), d=strip(day);
        if(d.before(base)) return false;
        int rep=e.optInt("repeat",0);
        if(rep==0) return sameDay(base,d);
        if(rep==1) return true;
        if(rep==2) return base.get(Calendar.DAY_OF_WEEK)
            ==d.get(Calendar.DAY_OF_WEEK);
        if(rep==3) return d.get(Calendar.DAY_OF_MONTH)==Math.min(
            base.get(Calendar.DAY_OF_MONTH),
            d.getActualMaximum(Calendar.DAY_OF_MONTH));
        if(rep==4) return base.get(Calendar.MONTH)==d.get(Calendar.MONTH)
            &&d.get(Calendar.DAY_OF_MONTH)==Math.min(
                base.get(Calendar.DAY_OF_MONTH),
                d.getActualMaximum(Calendar.DAY_OF_MONTH));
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
    // Civil date monthsLater from base (day clamped), as a key.
    static String clampedMonthKey(Calendar base,int monthsLater){
        int total=base.get(Calendar.YEAR)*12+base.get(Calendar.MONTH)
            +monthsLater;
        Calendar c=Calendar.getInstance();
        c.set(total/12,total%12,1,0,0,0);
        c.set(Calendar.MILLISECOND,0);
        c.set(Calendar.DAY_OF_MONTH,Math.min(
            base.get(Calendar.DAY_OF_MONTH),
            c.getActualMaximum(Calendar.DAY_OF_MONTH)));
        return civilKey(c);
    }
    // Next occurrence start millis strictly after 'after', or -1.
    // Wall time (startMin) is read in the EVENT timezone, so the
    // phone and the server backup compute the identical instant
    // (same dedupe key) wherever the phone is. Repeat steps are
    // civil, so DST changes the instant, never the wall time.
    static long nextStart(JSONObject e,long after){
        String key=eventDateKey(e);
        if(key==null) return -1;
        String tz=eventTz(e);
        Calendar base=civilCalendar(key);
        int mins=anchorMin(e);
        int rep=e.optInt("repeat",0);
        if(rep==0){
            long t=zonedMillis(key,mins,tz);
            return t>after?t:-1;
        }
        // 'after' as a civil date in the event timezone.
        Calendar afterCal=civilCalendar(dateKeyOfMillis(after,tz));
        if(rep==1||rep==2){
            long stepDays=rep==1?1:7;
            long diffDays=civilDays(afterCal)-civilDays(base); // DST-safe
            long k=Math.max(0,diffDays/stepDays-1);
            for(int i=0;i<4;i++,k++){
                Calendar c=(Calendar)base.clone();
                c.add(Calendar.DAY_OF_YEAR,(int)(k*stepDays));
                long t=zonedMillis(civilKey(c),mins,tz);
                if(t>after) return t;
            }
            return -1;
        }
        if(rep==3){
            int diff=(afterCal.get(Calendar.YEAR)-base.get(Calendar.YEAR))*12
                +afterCal.get(Calendar.MONTH)-base.get(Calendar.MONTH);
            int k=Math.max(0,diff-1);
            for(int i=0;i<4;i++,k++){
                long t=zonedMillis(clampedMonthKey(base,k),mins,tz);
                if(t>after) return t;
            }
            return -1;
        }
        if(rep==4){
            int diff=afterCal.get(Calendar.YEAR)-base.get(Calendar.YEAR);
            int k=Math.max(0,diff-1);
            for(int i=0;i<4;i++,k++){
                long t=zonedMillis(clampedMonthKey(base,k*12),mins,tz);
                if(t>after) return t;
            }
            return -1;
        }
        return -1;
    }
    public static void ensureChannel(Context ctx){
        if(Build.VERSION.SDK_INT<26) return;
        NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null) return;
        if(nm.getNotificationChannel(CHANNEL)==null){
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
        if(nm.getNotificationChannel(CHANNEL_IMPORTANT)==null){
            NotificationChannel ch=new NotificationChannel(CHANNEL_IMPORTANT,
                "Calendar Important alarms",NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("High-priority alarm for Important calendar events");
            Uri snd=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if(snd==null) snd=RingtoneManager.getDefaultUri(
                RingtoneManager.TYPE_NOTIFICATION);
            ch.setSound(snd,new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            ch.enableVibration(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            nm.createNotificationChannel(ch);
        }
    }
    // v4.50 schedule one reminder: Important uses setAlarmClock
    // (real alarm), falling back gracefully; normal stays exact.
    static void scheduleOne(Context ctx,AlarmManager am,long at,
            PendingIntent pi,boolean important){
        try{
            if(important){
                Intent show=new Intent(ctx,CalendarActivity.class);
                PendingIntent showPi=PendingIntent.getActivity(ctx,710001,show,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(at,showPi),pi);
                return;
            }
            if(Build.VERSION.SDK_INT>=31&&!am.canScheduleExactAlarms())
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi);
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi);
        }catch(SecurityException se){
            try{ am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi); }
            catch(Exception ex){
                try{ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi); }
                catch(Exception ignored){}
            }
        }catch(Exception ex){
            try{ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi); }
            catch(Exception ignored){}
        }
    }
    // v4.67 test buttons: fire in 10 seconds.
    public static void testReminder(Context ctx,boolean important){
        try{
            ensureChannel(ctx);
            AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
            if(am==null) return;
            Intent in=new Intent(ctx,CalendarReminderReceiver.class);
            in.putExtra("test",true);
            in.putExtra("testImportant",important);
            int req=important?710002:710003;
            PendingIntent pi=PendingIntent.getBroadcast(ctx,req,in,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            scheduleOne(ctx,am,System.currentTimeMillis()+10000L,pi,important);
        }catch(Exception ignored){}
    }
    public static void rescheduleAll(Context ctx){
        rescheduleAll(ctx,null);
    }
    // excludeKey = occurrence that just fired: arm the NEXT
    // occurrence, never catch-up re-arm the same one (v4.95
    // normal rearm loop; see CalendarReminderReceiver).
    public static void rescheduleAll(Context ctx,String excludeKey){
        synchronized(LOCK){ rescheduleAllLocked(ctx,excludeKey); }
    }
    private static void rescheduleAllLocked(Context ctx,String excludeKey){
        final String exclude=canonicalShownKey(excludeKey);
        try{
            ensureChannel(ctx);
            AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
            if(am==null) return;
            JSONArray a=events(ctx); long now=System.currentTimeMillis();
            if(ensureAlarmCodes(a)) // persist codes quietly, no sync churn
                ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
                    .putString("events",a.toString()).commit();
            int catchUps=0;
            // Important overflow: capped like the rest, but
            // NOT summary-marked shown — the next reschedule
            // (first catch-up alarm firing) arms them for
            // real, so the burst spreads over ticks.
            java.util.ArrayList<String> overflowImportant=
                new java.util.ArrayList<>();
            java.util.ArrayList<String> overflowKeys=
                new java.util.ArrayList<>();
            java.util.ArrayList<String> overflowTitles=
                new java.util.ArrayList<>();
            java.util.HashSet<Integer> usedCodes=new java.util.HashSet<>();
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i);
                if(e!=null) usedCodes.add(e.optInt("alarmCode",0));
            }
            for(int i=0;i<a.length();i++){
                JSONObject e=a.optJSONObject(i); if(e==null) continue;
                int code=e.optInt("alarmCode",0);
                Intent in=new Intent(ctx,CalendarReminderReceiver.class);
                in.putExtra("id",e.optLong("id"));
                PendingIntent pi=PendingIntent.getBroadcast(ctx,code,in,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                am.cancel(pi);
                int legacy=(int)(e.optLong("id")&0x3fffffff);
                if(legacy!=code&&!usedCodes.contains(legacy))
                    cancelCode(ctx,legacy); // clear pre-fix alarm
                int rem=clampReminderMin(e.optInt("reminderMin",-1));
                if(rem<0) continue;
                // Catch-up: reminder time passed while off
                // but event not started (10-min grace past
                // start, same as server) fires staggered,
                // never for a reminder time before the event
                // was created (restore keeps old createdAt,
                // so a restored set does not burst).
                long start=nextStart(e,now-600000L);
                long at=-1; boolean skip=false;
                long created=e.optLong("createdAt",0);
                if(created<=0) created=e.optLong("modifiedAt",0);
                for(int iter=0;start>=0&&iter<40;iter++){
                    String occKey=e.optLong("id")+":"+start;
                    at=start-rem*60000L;
                    if(exclude!=null&&exclude.equals(occKey)){
                        long nx=nextStart(e,start);
                        if(nx<0){ skip=true; break; }
                        start=nx; continue;
                    }
                    if(at>now) break;
                    if(!wasShown(ctx,occKey)&&at>=created){
                        boolean important=e.optBoolean("important")
                            ||e.optBoolean("importantDay");
                        // Burst cap per reschedule: 5 normal,
                        // 10 total incl. important (important
                        // used to bypass the cap entirely).
                        if(catchUps>=10
                                ||(!important&&catchUps>=5)){
                            if(important){
                                overflowImportant.add(occKey);
                            }else{
                                // Overflow goes in one summary
                                // below, not N alarms.
                                overflowKeys.add(occKey);
                                overflowTitles.add(
                                    e.optString("title","Event"));
                            }
                            skip=true; break;
                        }
                        // Stagger 1/sec so missed reminders
                        // do not all sound at the same instant.
                        at=now+1000L+catchUps*1000L;
                        catchUps++;
                        break;
                    }
                    long nx=nextStart(e,start);
                    if(nx<0){ skip=true; break; }
                    start=nx;
                }
                if(skip||start<0||at<=now) continue;
                in.putExtra("occurrence",start);
                pi=PendingIntent.getBroadcast(ctx,code,in,
                    PendingIntent.FLAG_UPDATE_CURRENT
                    |PendingIntent.FLAG_IMMUTABLE);
                scheduleOne(ctx,am,at,pi,
                    e.optBoolean("important")||e.optBoolean("importantDay"));
            }
            if(!overflowKeys.isEmpty()){
                StringBuilder sb=new StringBuilder();
                for(int i=0;i<overflowTitles.size()&&i<5;i++){
                    if(i>0) sb.append(", ");
                    sb.append(overflowTitles.get(i));
                }
                if(overflowTitles.size()>5)
                    sb.append(" +").append(overflowTitles.size()-5)
                        .append(" more");
                boolean delivered=false;
                long missNow=System.currentTimeMillis();
                try{ delivered=WeatherEngine.notifyAlertSevMeta(ctx,
                    overflowKeys.size()+" calendar reminders missed",
                    sb.toString(),729999,2,null,null,null,missNow,
                    new WeatherEngine.AlertMeta("reminder",missNow,0)); }
                catch(Exception ignored){}
                // Only mark shown when the summary actually
                // delivered; else next reschedule retries.
                if(delivered)
                    for(String k:overflowKeys) markShown(ctx,k);
            }
        }catch(Exception ignored){}
    }
}
