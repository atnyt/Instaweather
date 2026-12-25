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
    static final String[] BANGA_MONTHS={"Boishakh","Jaishtha","Asharh","Shrabon",
        "Bhadro","Ashwin","Kartik","Agrahayan","Poush","Magh","Falgun","Chaitra"};
    static final int[] BANGA_LEN={31,31,31,31,31,31,30,30,30,30,29,30};

    // v4.78 dynamic Bangla Academy 2019 revised rule engine:
    // Pohela Boishakh = 14 Apr; first 6 months 31d, next 4 30d,
    // Falgun 29d (30d in Gregorian leap year), Chaitra 30d.
    // Nothing hardcoded per-date.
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
    // Display name: moon-dependent marker is data, not display
    // (footnote removed), so strip a trailing " *" everywhere shown.
    public static String displayHoliday(String name){
        if(name==null) return "";
        String n=name.trim();
        if(n.endsWith("*")) n=n.substring(0,n.length()-1).trim();
        return n;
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
    public static String holiday(Context ctx,Calendar c){
        String key=String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH));
        try{
            JSONObject srv=new JSONObject(ctx.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE).getString("serverHolidays","{}"));
            String v=srv.optString(key,"");
            if(v.length()>0) return v;
        }catch(Exception ignored){}
        return HOLIDAYS.get(key);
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
            .putBoolean("eventsQuarantined",true).apply();
    }
    public static boolean eventsQuarantined(Context ctx){
        return ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
            .getBoolean("eventsQuarantined",false);
    }
    public static void clearQuarantine(Context ctx){
        ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putBoolean("eventsQuarantined",false).apply();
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
            return out;
        }catch(Exception e){
            quarantine(ctx,raw);
            pr.edit().putString("events","[]")
                .putBoolean("eventsQuarantined",true).apply();
            return new JSONArray();
        }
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
    public static void saveEvents(Context ctx,JSONArray a){
        JSONArray old=events(ctx);
        ensureAlarmCodes(a);
        cancelRemoved(ctx,old,a); // delete/restore: no orphan alarms
        long now=System.currentTimeMillis();
        ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putString("events",a.toString())
            .putLong("eventsUpdatedAt",now).apply();
        rescheduleAll(ctx);
        syncAsync(ctx,null); // own server backup, quota-safe: on change only
    }
    static void applyServerEvents(Context ctx,JSONArray a,long updatedAt){
        JSONArray old=events(ctx);
        ensureAlarmCodes(a);
        cancelRemoved(ctx,old,a);
        ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putString("events",a.toString())
            .putLong("eventsUpdatedAt",updatedAt)
            .putBoolean("eventsQuarantined",false).apply();
        rescheduleAll(ctx);
    }
    // One-sound dedupe between phone alarm and server FCM copy.
    public static boolean wasShown(Context ctx,String key){
        if(key==null||key.length()==0) return false;
        String all=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
            .getString("shownKeys","");
        long now=System.currentTimeMillis();
        for(String e:all.split(";")){
            int at=e.lastIndexOf('@'); if(at<=0) continue;
            if(e.substring(0,at).equals(key)){
                try{ long ts=Long.parseLong(e.substring(at+1));
                    if(now-ts<7*86400000L) return true;
                }catch(Exception ignored){}
            }
        }
        return false;
    }
    public static void markShown(Context ctx,String key){
        if(key==null||key.length()==0) return;
        SharedPreferences pr=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
        long now=System.currentTimeMillis();
        StringBuilder sb=new StringBuilder(key+"@"+now);
        int kept=1;
        for(String e:pr.getString("shownKeys","").split(";")){
            int at=e.lastIndexOf('@'); if(at<=0||kept>=40) continue;
            if(e.substring(0,at).equals(key)) continue;
            try{ long ts=Long.parseLong(e.substring(at+1));
                if(now-ts<7*86400000L){ sb.append(';').append(e); kept++; }
            }catch(Exception ignored){}
        }
        pr.edit().putString("shownKeys",sb.toString()).apply();
    }
    static final String CAL_SYNC_URL=
        "https://instaweather-push.pallobhasan62.workers.dev/calendar-sync";
    // POST events+updatedAt; server keeps the newer set and
    // returns its set + holiday list. Runs on change and on
    // calendar open only (no polling, quota-safe). Failure is
    // silent: phone calendar keeps working fully offline.
    public interface SyncDone{ void done(boolean ok); }
    // Legacy callback fires ONLY on success ("Sync done"
    // must never show for a failed sync).
    public static void syncAsync(final Context ctx0,final Runnable done){
        syncAsyncResult(ctx0,new SyncDone(){ public void done(boolean ok){
            if(ok&&done!=null) done.run(); }});
    }
    public static void syncAsyncResult(final Context ctx0,final SyncDone done){
        final Context ctx=ctx0.getApplicationContext();
        new Thread(new Runnable(){ public void run(){
            boolean ok=false;
            try{
                if(eventsQuarantined(ctx)) return; // never push corrupt/empty set
                SharedPreferences pr=ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE);
                JSONObject body=new JSONObject();
                body.put("events",events(ctx));
                body.put("updatedAt",pr.getLong("eventsUpdatedAt",0));
                String token=PushReceiver.prefs(ctx).getString("fcmToken","");
                String auth=PushReceiver.authHeader(ctx,token);
                if(auth==null||auth.length()==0) return;
                java.net.HttpURLConnection con=(java.net.HttpURLConnection)
                    new java.net.URL(CAL_SYNC_URL).openConnection();
                con.setRequestMethod("POST");
                con.setConnectTimeout(10000); con.setReadTimeout(15000);
                con.setRequestProperty("content-type","application/json");
                con.setRequestProperty("x-app-secret",auth);
                con.setDoOutput(true);
                byte[] out=body.toString().getBytes("UTF-8");
                java.io.OutputStream os=con.getOutputStream();
                os.write(out); os.close();
                if(con.getResponseCode()!=200) return;
                java.io.BufferedReader br=new java.io.BufferedReader(
                    new java.io.InputStreamReader(con.getInputStream(),"UTF-8"));
                StringBuilder sb=new StringBuilder(); String line;
                while((line=br.readLine())!=null) sb.append(line);
                br.close();
                JSONObject r=new JSONObject(sb.toString());
                if(!r.optBoolean("ok")) return;
                JSONArray srvEvents=null;
                if(r.has("events")&&!r.isNull("events")){
                    srvEvents=r.optJSONArray("events");
                    if(srvEvents==null) return; // malformed: not success
                    for(int i=0;i<srvEvents.length();i++)
                        if(srvEvents.optJSONObject(i)==null) return;
                }
                long srvAt=r.optLong("updatedAt",0);
                if(srvAt>pr.getLong("eventsUpdatedAt",0)
                        && srvEvents!=null)
                    applyServerEvents(ctx,srvEvents,srvAt);
                JSONObject hol=r.optJSONObject("holidays");
                if(hol!=null&&hol.length()>0) // empty list never wipes local
                    mergeServerHolidays(ctx,hol);
                pr.edit().putLong("lastSyncAt",System.currentTimeMillis()).apply();
                ok=true;
            }catch(Exception ignored){}
            finally{ if(done!=null) done.done(ok); }
        }}).start();
    }
    // Store server holidays; a new/changed upcoming holiday
    // (sudden govt holiday) is told once, same alert sound/popup.
    static void mergeServerHolidays(Context ctx,JSONObject hol){
        try{
            if(hol==null||hol.length()==0) return; // empty = ignore
            JSONObject clean=new JSONObject();
            java.util.Iterator<String> kit=hol.keys();
            while(kit.hasNext()){
                String k=kit.next(); Object v=hol.opt(k);
                if(v instanceof String&&((String)v).trim().length()>0)
                    clean.put(k,((String)v).trim());
            }
            if(clean.length()==0) return; // all-empty = ignore
            SharedPreferences pr=ctx.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE);
            JSONObject prev;
            try{ prev=new JSONObject(pr.getString("serverHolidays","{}")); }
            catch(Exception e){ prev=new JSONObject(); }
            boolean first=prev.length()==0;
            pr.edit().putString("serverHolidays",clean.toString()).apply();
            if(first) return; // first sync: list is not news
            if(!pr.getBoolean("holidayNotify",true)) return;
            long now=System.currentTimeMillis();
            java.util.Iterator<String> it=clean.keys();
            while(it.hasNext()){
                String date=it.next(); String name=clean.optString(date,"");
                if(name.length()==0) continue;
                if(name.equals(prev.optString(date,""))) continue;
                if(name.equals(HOLIDAYS.get(date))) continue;
                long at=0;
                try{ at=new java.text.SimpleDateFormat("yyyy-MM-dd",
                    Locale.ENGLISH).parse(date).getTime(); }
                catch(Exception ignored){}
                if(at<now-86400000L||at>now+60*86400000L) continue;
                String key="holiday-new:"+date;
                if(wasShown(ctx,key)) continue;
                boolean delivered=false;
                try{ delivered=WeatherEngine.notifyAlertSev(ctx,
                    "Govt holiday",displayHoliday(name)+" \u00b7 "+date,
                    730000+Math.abs(date.hashCode()%9000),2); }
                catch(Exception ignored){}
                if(delivered) markShown(ctx,key); // only after notify
            }
        }catch(Exception ignored){}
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
    // All-day / important-day reminders anchor at 09:00
    // regardless of any legacy stored startMin.
    static int anchorMin(JSONObject e){
        if(e.optBoolean("allDay")||e.optBoolean("importantDay")) return 540;
        return Math.max(0,Math.min(1439,e.optInt("startMin",540)));
    }
    // Monthly/yearly clamp: Jan 31 -> Feb 28/29 -> Mar 31;
    // Feb 29 yearly -> Feb 28 in non-leap years. occursOn and
    // nextStart use this same rule, so they always agree.
    static boolean occursOn(JSONObject e,Calendar day){
        Calendar s=Calendar.getInstance(); s.setTimeInMillis(e.optLong("date"));
        Calendar d=strip(day), base=strip(s);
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
    static Calendar clampedMonth(Calendar base,int monthsLater,int mins){
        int total=base.get(Calendar.YEAR)*12+base.get(Calendar.MONTH)
            +monthsLater;
        Calendar c=Calendar.getInstance();
        c.set(total/12,total%12,1,mins/60,mins%60,0);
        c.set(Calendar.MILLISECOND,0);
        c.set(Calendar.DAY_OF_MONTH,Math.min(
            base.get(Calendar.DAY_OF_MONTH),
            c.getActualMaximum(Calendar.DAY_OF_MONTH)));
        return c;
    }
    // Next occurrence start millis strictly after 'after', or -1.
    // Arithmetic jump (no 400-step cap): a daily event created
    // years ago still resolves.
    static long nextStart(JSONObject e,long after){
        Calendar base0=Calendar.getInstance();
        base0.setTimeInMillis(e.optLong("date"));
        Calendar base=strip(base0);
        int mins=anchorMin(e);
        int rep=e.optInt("repeat",0);
        Calendar afterCal=Calendar.getInstance();
        afterCal.setTimeInMillis(after);
        if(rep==0){
            Calendar c=(Calendar)base.clone();
            c.set(Calendar.HOUR_OF_DAY,mins/60);
            c.set(Calendar.MINUTE,mins%60);
            return c.getTimeInMillis()>after?c.getTimeInMillis():-1;
        }
        if(rep==1||rep==2){
            long stepDays=rep==1?1:7;
            long diffDays=(strip(afterCal).getTimeInMillis()
                -base.getTimeInMillis())/86400000L;
            long k=Math.max(0,diffDays/stepDays-1);
            for(int i=0;i<4;i++,k++){
                Calendar c=(Calendar)base.clone();
                c.add(Calendar.DAY_OF_YEAR,(int)(k*stepDays));
                c.set(Calendar.HOUR_OF_DAY,mins/60);
                c.set(Calendar.MINUTE,mins%60);
                c.set(Calendar.SECOND,0); c.set(Calendar.MILLISECOND,0);
                if(c.getTimeInMillis()>after) return c.getTimeInMillis();
            }
            return -1;
        }
        if(rep==3){
            int diff=(afterCal.get(Calendar.YEAR)-base.get(Calendar.YEAR))*12
                +afterCal.get(Calendar.MONTH)-base.get(Calendar.MONTH);
            int k=Math.max(0,diff-1);
            for(int i=0;i<4;i++,k++){
                Calendar c=clampedMonth(base,k,mins);
                if(c.getTimeInMillis()>after) return c.getTimeInMillis();
            }
            return -1;
        }
        if(rep==4){
            int diff=afterCal.get(Calendar.YEAR)-base.get(Calendar.YEAR);
            int k=Math.max(0,diff-1);
            for(int i=0;i<4;i++,k++){
                Calendar c=clampedMonth(base,k*12,mins);
                if(c.getTimeInMillis()>after) return c.getTimeInMillis();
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
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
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
        try{
            ensureChannel(ctx);
            AlarmManager am=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
            if(am==null) return;
            JSONArray a=events(ctx); long now=System.currentTimeMillis();
            if(ensureAlarmCodes(a)) // persist codes quietly, no sync churn
                ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
                    .putString("events",a.toString()).apply();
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
                int rem=e.optInt("reminderMin",-1);
                if(rem<0) continue;
                long start=nextStart(e,now+rem*60000L);
                if(start<0) continue;
                long at=start-rem*60000L;
                if(at<=now) continue;
                scheduleOne(ctx,am,at,pi,
                    e.optBoolean("important")||e.optBoolean("importantDay"));
            }
        }catch(Exception ignored){}
    }
}
