package com.asif.abohawa;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.*;
import android.media.*;
import android.net.Uri;
import android.os.Build;
import org.json.*;
import java.io.*;
import java.net.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class WeatherEngine {
    public static final String PREFS="abohawa";
    public static final String CHANNEL="weather_alerts_sound";
    public static final String EMERGENCY_CHANNEL="emergency_alerts";
    // v3.65 silent HIGH channels: app plays direct sound itself,
    // host queue bypass. Old sounding channels stay as fallback.
    public static final String DIRECT_CHANNEL="weather_alerts_direct_v1";
    public static final String EMERGENCY_DIRECT_CHANNEL="emergency_direct_v1";
    // Step 3 quiet info channel: sev1 info only (rain
    // stopped, temp forecast, source back, update, moon).
    // DEFAULT importance, no sound/vibration, tray-visible.
    // Calendar/reminder/holiday/test/route never use it.
    public static final String QUIET_CHANNEL="weather_info_quiet_v1";
    public static final String RETENTION_DEFAULT_CHANNEL="instaweather_retention_default_test";
    static SharedPreferences p(Context c){return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);}

    // Single shared condition naming table: long (alerts/UI
    // payload) and short (home pill/day summary) can never
    // drift apart. Unknown codes stay honestly "Changing".
    public static String conditionName(int code,boolean shortForm){
        if(code==0)return shortForm?"Clear":"Clear Sky";
        if(code==1)return "Mostly Clear";
        if(code==2)return "Partly Cloudy";
        if(code==3)return "Cloudy";
        if(code==45||code==48)return "Fog";
        if(code==51||code==53||code==55)return "Drizzle";
        if(code==56||code==57)return shortForm?"Drizzle":"Freezing Drizzle";
        if(shortForm&&code>=51&&code<=57)return "Drizzle";
        if(code==61)return "Light Rain";
        if(code==63)return shortForm?"Rain":"Moderate Rain";
        if(code==65)return "Heavy Rain";
        if(code==66||code==67)return "Freezing Rain";
        if((code>=71&&code<=77))return "Snow";
        if(code==80)return shortForm?"Light Rain":"Light Rain Showers";
        if(code==81)return shortForm?"Rain":"Rain Showers";
        if(code==82)return shortForm?"Heavy Rain":"Violent Rain Showers";
        if(code==85||code==86)return shortForm?"Snow":"Snow Showers";
        if(code==96||code==99)return shortForm?"Thunderstorm":"Thunderstorm with Hail";
        // Unknown codes above 99 (and 95/97/98) are
        // thunderstorm-class, never plain "Changing".
        if(code>=95)return "Thunderstorm";
        return shortForm?"Changing":"Changing Weather";
    }
    public static String conditionBn(int code){
        return conditionName(code,false);
    }
    // Rain codes; unknown codes >=95 are rain/thunder
    // class (a future/extended code above 99 must not
    // read as dry).
    static boolean isRainCode(int c){
        return (c>=51&&c<=67)||(c>=80&&c<=82)||c>=95;
    }
    // Moon phase by calculation (no API), Meeus low-precision series
    // (Astronomical Algorithms ch. 25 Sun + ch. 47 Moon, largest terms).
    // The old mean-synodic age was up to ~2 percent off (21 Dec 2026 it
    // said 92%, real illumination ~90%); this tracks the real elongation
    // and puts full/new instants within a few minutes. TT-UTC (~1 min)
    // is ignored, far below the percent rounding.
    static double norm360(double x){ x%=360; return x<0?x+360:x; }
    // {elongationDeg 0..360 (Moon ecliptic longitude minus Sun's),
    //  illuminated fraction 0..1 of the visible disk}
    static double[] moonElongIllum(long epochMs){
        double jd=epochMs/86400000.0+2440587.5;
        double T=(jd-2451545.0)/36525.0;
        // Sun apparent longitude.
        double L0=norm360(280.46646+T*(36000.76983+0.0003032*T));
        double Msun=357.52911+T*(35999.05029-0.0001537*T);
        double mr=Math.toRadians(Msun);
        double sunLon=L0+(1.914602-T*(0.004817+0.000014*T))*Math.sin(mr)
            +(0.019993-0.000101*T)*Math.sin(2*mr)+0.000289*Math.sin(3*mr)
            -0.00569-0.00478*Math.sin(Math.toRadians(125.04-1934.136*T));
        // Moon mean elements.
        double Lp=norm360(218.3164477+481267.88123421*T-0.0015786*T*T
            +T*T*T/538841-T*T*T*T/65194000);
        double D=norm360(297.8501921+445267.1114034*T-0.0018819*T*T
            +T*T*T/545868-T*T*T*T/113065209);
        double M=norm360(357.5291092+35900.0502909*T-0.0001536*T*T
            +T*T*T/24490000);
        double Mp=norm360(134.9633964+477198.8675055*T+0.0087414*T*T
            +T*T*T/69699-T*T*T*T/14712000);
        double F=norm360(93.2720950+483202.0175233*T-0.0036539*T*T
            -T*T*T/3526000+T*T*T*T/863310000);
        double E=1-0.002516*T-0.0000074*T*T;
        double d=Math.toRadians(D), m=Math.toRadians(M),
               mp=Math.toRadians(Mp), f=Math.toRadians(F);
        // Largest longitude terms {D,M,M',F,coef 1e-6 deg} (Table 47.A).
        int[][] lt={{0,0,1,0,6288774},{2,0,-1,0,1274027},{2,0,0,0,658314},
            {0,0,2,0,213618},{0,1,0,0,-185116},{0,0,0,2,-114332},
            {2,0,-2,0,58793},{2,-1,-1,0,57066},{2,0,1,0,53322},
            {2,-1,0,0,45758},{0,1,-1,0,-40923},{1,0,0,0,-34720},
            {0,1,1,0,-30383},{2,0,0,-2,15327},{0,0,1,2,-12528},
            {0,0,1,-2,10980},{4,0,-1,0,10675},{0,0,3,0,10034},
            {4,0,-2,0,8548},{2,1,-1,0,-7888},{2,1,0,0,-6766},
            {1,0,-1,0,-5163},{1,1,0,0,4987},{2,-1,1,0,4036},
            {2,0,2,0,3994},{4,0,0,0,3861},{2,0,-3,0,3665},
            {0,1,-2,0,-2689},{2,0,-1,2,-2602},{2,-1,-2,0,2390},
            {1,0,1,0,-2348},{2,-2,0,0,2236},{0,1,2,0,-2120},
            {0,2,0,0,-2069},{2,-2,-1,0,2048},{2,0,1,-2,-1773},
            {2,0,0,2,-1495},{4,-1,-1,0,1215},{0,0,2,2,-1110},
            {3,0,-1,0,-892},{2,1,1,0,-810},{4,-1,-2,0,759},
            {0,2,-1,0,-713},{2,2,-1,0,-700},{2,1,-2,0,691},
            {2,-1,0,-2,596},{4,0,1,0,549},{0,0,4,0,537},
            {4,-1,0,0,520},{1,0,-2,0,-487},{2,1,0,-2,-399},
            {0,0,2,-2,-381},{1,1,1,0,351},{3,-2,-1,0,-340},
            {4,0,-3,0,330},{2,-1,2,0,327},{0,2,1,0,-323},
            {1,1,-1,0,299},{2,0,3,0,294}};
        double sl=0;
        for(int[] t:lt) sl+=t[4]*Math.pow(E,Math.abs(t[1]))
            *Math.sin(t[0]*d+t[1]*m+t[2]*mp+t[3]*f);
        double moonLon=Lp+sl/1e6;
        // Largest latitude terms, for the elongation's true angle.
        int[][] bt={{0,0,0,1,5128122},{0,0,1,1,280602},{0,0,1,-1,277693},
            {2,0,0,-1,173237},{2,0,-1,1,55413},{2,0,-1,-1,46271},
            {2,0,0,1,32573},{0,0,2,1,17198},{2,0,1,-1,9266},
            {0,0,2,-1,8822}};
        double sb=0;
        for(int[] t:bt) sb+=t[4]*Math.pow(E,Math.abs(t[1]))
            *Math.sin(t[0]*d+t[1]*m+t[2]*mp+t[3]*f);
        double moonLat=sb/1e6;
        double theta=norm360(moonLon-sunLon);
        double cosPsi=Math.cos(Math.toRadians(theta))
            *Math.cos(Math.toRadians(moonLat));
        double illum=(1-cosPsi)/2;
        if(illum<0) illum=0; if(illum>1) illum=1;
        return new double[]{theta,illum};
    }
    static double moonIllumFraction(long epochMs){
        return moonElongIllum(epochMs)[1];
    }
    static int moonPercent(long epochMs){
        return (int)Math.round(moonIllumFraction(epochMs)*100);
    }
    // Waxing = elongation under 180 (lit side grows, right side lit in
    // the northern hemisphere); waning = past full, left side lit.
    static boolean moonWaxing(long epochMs){
        return moonElongIllum(epochMs)[0]<180;
    }
    static String moonName(long epochMs){
        double th=moonElongIllum(epochMs)[0];
        if(th<18||th>342) return "New Moon";
        if(th<78) return "Waxing Crescent";
        if(th<102) return "First Quarter";
        if(th<168) return "Waxing Gibbous";
        if(th<205) return "Full Moon";
        if(th<258) return "Waning Gibbous";
        if(th<282) return "Last Quarter";
        return "Waning Crescent";
    }
    // Sun direction for drawing the disk: z toward the viewer is
    // 2k-1 for illuminated fraction k, x is +right when waxing and
    // -left when waning. The terminator this makes (normal . sun = 0)
    // is an ellipse whose lit area is exactly k of the disk.
    static double moonSunZ(double illum){ return 2*illum-1; }
    static double moonSunX(double illum,boolean waxing){
        double z=moonSunZ(illum);
        double x=Math.sqrt(Math.max(0,1-z*z));
        return waxing?x:-x;
    }
    // Instant of the full (kind 1) or new (kind 2) moon nearest to
    // nowMs, searched within +-36h; 0 when none is in that window.
    // Elongation grows ~0.5 deg/h, so a 3h scan + bisection is exact.
    static long moonEventInstantNear(long nowMs,int kind){
        double target=kind==1?180:0;
        long step=3L*3600*1000;
        long t0=nowMs-36L*3600*1000;
        double prev=moonSignedDiff(t0,target);
        for(long t=t0+step;t<=nowMs+36L*3600*1000;t+=step){
            double cur=moonSignedDiff(t,target);
            if(prev<0&&cur>=0){
                long lo=t-step, hi=t;
                for(int i=0;i<40;i++){
                    long mid=(lo+hi)/2;
                    if(moonSignedDiff(mid,target)<0) lo=mid; else hi=mid;
                }
                return (lo+hi)/2;
            }
            prev=cur;
        }
        return 0;
    }
    static double moonSignedDiff(long epochMs,double target){
        double diff=norm360(moonElongIllum(epochMs)[0]-target);
        return diff>180?diff-360:diff;
    }
    // Full/new moon notification decision (pure): evening only
    // (17:00-21:59 local, no night spam), on the evening
    // NEAREST the event (event up to 12h after tonight
    // 20:00), with a 30h catch-up: an event up to 30h
    // before tonight 20:00 still notifies tonight if its
    // evening was missed (phone off), dedupe key prevents
    // a second night. Never twice for the same event.
    // Returns 0 none, 1 full, 2 new.
    static int moonNotifyKind(long nowMs,int localHour,
                              long lastFullKey,long lastNewKey){
        return moonNotifyKind(nowMs,localHour,0,0,
            lastFullKey,lastNewKey);
    }
    // v5.01-A minute/second-exact tonight-20:00: the old
    // hour-only math shifted the window by up to 59 min.
    static int moonNotifyKind(long nowMs,int localHour,
                              int localMinute,int localSecond,
                              long lastFullKey,long lastNewKey){
        if(localHour<17||localHour>21) return 0;
        long tonight20=nowMs+((20-localHour)*60L-localMinute)
            *60*1000L-localSecond*1000L-(nowMs%1000);
        for(int kind=1;kind<=2;kind++){
            long ev=moonEventInstantNear(nowMs,kind);
            if(ev==0) continue;
            if(ev-tonight20>12L*3600*1000
                    ||tonight20-ev>30L*3600*1000) continue;
            long key=ev/3600000L;
            if(kind==1&&key==lastFullKey) continue;
            if(kind==2&&key==lastNewKey) continue;
            return kind;
        }
        return 0;
    }
    // Checked from the background path only; calculation needs no
    // network, so it runs even when the weather fetch failed. Same
    // sound channel and delivered-only dedupe as the weather alerts.
    // Supermoon/eclipse labels are deliberately not claimed: their
    // definitions vary and a wrong special label is worse than none.
    static void moonEventCheck(Context ctx){
        try{
            final SharedPreferences pr=p(ctx);
            final long now=System.currentTimeMillis();
            Calendar cal=Calendar.getInstance();
            int hour=cal.get(Calendar.HOUR_OF_DAY);
            final int kind=moonNotifyKind(now,hour,
                cal.get(Calendar.MINUTE),cal.get(Calendar.SECOND),
                pr.getLong("moonFullKey",0),pr.getLong("moonNewKey",0));
            if(kind==0) return;
            if(!PendingAlerts.interactive(ctx)
                    &&!PendingAlerts.screenOffSoundOn(ctx)) return;
            final long ev=moonEventInstantNear(now,kind);
            if(ev==0) return;
            String title=kind==1?"Full Moon tonight":"New Moon tonight";
            int pct=moonPercent(now);
            final String body=kind==1
                ?"Tonight the Moon is full ("+pct+"% lit). Look up after sunset."
                :"Tonight is the new moon ("+pct+"% lit). The Moon will not be visible.";
            // v5.01-A dedupe key burned only on confirmed
            // delivery (deferred sound included), never on
            // a blocked/deferred-dropped notify.
            notifyAlertSev(ctx,title,body,kind==1?1201:1202,1,
                "moon:"+kind+":"+(ev/3600000L),
                new Runnable(){public void run(){
                    pr.edit().putLong("lastAlertAt",
                            System.currentTimeMillis())
                        .putString("lastAlertText",body)
                        .putLong(kind==1?"moonFullKey":"moonNewKey",
                            ev/3600000L).apply();
                }},null,now);
        }catch(Exception e){}
    }
    // Slippy-map tile math for the RainViewer radar page.
    static double tileXFrac(double lon,int z){ return (lon+180)/360*(1<<z); }
    static double tileYFrac(double lat,int z){
        double r=Math.toRadians(lat);
        return (1-Math.log(Math.tan(r)+1/Math.cos(r))/Math.PI)/2*(1<<z);
    }
    // Ground km covered by one 256px tile pixel at this latitude/zoom.
    static double kmPerPixel(double lat,int z){
        return 40075.016686*Math.cos(Math.toRadians(lat))/(256.0*(1<<z));
    }
    // A radar pixel counts as real rain only when mostly opaque and
    // clearly coloured. Smoothed tile edges are semi-transparent and
    // faint ground-clutter echoes are near-grey; both are rejected so
    // the nearest-rain distance is not fooled by false echo.
    static boolean isRainPixel(int argb){
        int a=(argb>>>24)&0xFF;
        if(a<128) return false;
        int r=(argb>>16)&0xFF, g=(argb>>8)&0xFF, b=argb&0xFF;
        int mx=Math.max(r,Math.max(g,b)), mn=Math.min(r,Math.min(g,b));
        return mx-mn>=28;
    }
    // 8-point compass name for a bearing (degrees clockwise from north).
    static String directionName(double bearingDeg){
        String[] names={"N","NE","E","SE","S","SW","W","NW"};
        double b=bearingDeg%360; if(b<0) b+=360;
        return names[(int)Math.floor((b+22.5)/45.0)%8];
    }
    // v4.37 false-echo guard: a connected rain cluster must cover
    // at least this ground area to count as real rain for the
    // nearest-rain status / auto Play. Verified 2026-12-24: a tiny
    // RainViewer clutter echo 74 km NE of Munshiganj was 8 sampled
    // grid pixels at zoom 7 (~40 km2) with no real rain, yet it
    // triggered auto Play. 60 km2 ignores that speck while a real
    // light-rain cell (~9 km across, ~64 km2) still counts. The
    // threshold is a physical area, so it scales with zoom: at
    // zoom 7 a grid pixel is ~2.24 km (needs 12 px), zoom 6
    // ~4.48 km (3 px), zoom 5 ~8.96 km (1 px, neighbour rule
    // below still applies).
    static final double MIN_RAIN_CLUSTER_KM2=60.0;
    // Nearest real rain in a sampled pixel grid. rain[] is row-major
    // w*h, (userX,userY) the saved place in grid pixels, kmPerPx the
    // ground size of one grid pixel. A lone pixel with fewer than 2
    // rainy neighbours, and any connected cluster smaller than
    // MIN_RAIN_CLUSTER_KM2, is treated as false echo, not rain.
    // Returns {distanceKm, bearingDeg} or null when no real rain
    // cluster is in the grid.
    static double[] nearestRain(boolean[] rain,int w,int h,
                                double userX,double userY,double kmPerPx){
        if(rain==null||w<=0||h<=0||kmPerPx<=0) return null;
        // Label connected clusters (8-connectivity) and keep only
        // clusters covering at least MIN_RAIN_CLUSTER_KM2.
        int minPx=Math.max(1,(int)Math.ceil(
            MIN_RAIN_CLUSTER_KM2/(kmPerPx*kmPerPx)));
        boolean[] real=new boolean[w*h];
        boolean[] seen=new boolean[w*h];
        int[] stack=new int[w*h];
        int[] cluster=new int[w*h];
        for(int sy=0;sy<h;sy++)for(int sx=0;sx<w;sx++){
            int s=sy*w+sx;
            if(!rain[s]||seen[s]) continue;
            int sp=0, cn=0;
            stack[sp++]=s; seen[s]=true;
            while(sp>0){
                int c=stack[--sp];
                cluster[cn++]=c;
                int cx=c%w, cy=c/w;
                for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                    int nx=cx+dx, ny=cy+dy;
                    if(nx<0||nx>=w||ny<0||ny>=h) continue;
                    int n=ny*w+nx;
                    if(rain[n]&&!seen[n]){ seen[n]=true; stack[sp++]=n; }
                }
            }
            if(cn>=minPx) for(int i=0;i<cn;i++) real[cluster[i]]=true;
        }
        double bestKm=-1,bestBearing=0;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            if(!real[y*w+x]) continue;
            int nb=0;
            for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                if(dx==0&&dy==0) continue;
                int nx=x+dx, ny=y+dy;
                if(nx>=0&&nx<w&&ny>=0&&ny<h&&real[ny*w+nx]) nb++;
            }
            if(nb<2) continue;
            double eastKm=(x-userX)*kmPerPx;
            double northKm=(userY-y)*kmPerPx;
            double km=Math.hypot(eastKm,northKm);
            if(bestKm<0||km<bestKm){
                bestKm=km;
                double br=Math.toDegrees(Math.atan2(eastKm,northKm));
                bestBearing=br<0?br+360:br;
            }
        }
        if(bestKm<0) return null;
        return new double[]{bestKm,bestBearing};
    }
    // Disk tile cache freshness: entry younger than its TTL is used,
    // anything older (or from the future) is refetched.
    static boolean cacheFresh(long fileTimeMs,long nowMs,long ttlMs){
        long age=nowMs-fileTimeMs;
        return age>=0&&age<ttlMs;
    }
    static long parseIsoMs(String iso){
        try{ return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.ENGLISH).parse(iso).getTime(); }
        catch(Exception e){ return 0; }
    }
    // Day/night truth: sunrise/sunset of that date wins over the API flag.
    // After sunset or before sunrise = night (moon), even if a stale
    // current.is_day still says 1. Falls back to the API flag when the
    // daily sunrise/sunset for the date is missing.
    static int effectiveIsDay(long whenMs,int apiIsDay,JSONArray dTime,JSONArray dSun,JSONArray dSet){
        if(whenMs>0&&dTime!=null&&dSun!=null&&dSet!=null){
            String date=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH).format(new Date(whenMs));
            for(int i=0;i<dTime.length();i++){
                if(date.equals(dTime.optString(i,""))){
                    long rise=parseIsoMs(dSun.optString(i,""));
                    long set=parseIsoMs(dSet.optString(i,""));
                    if(rise>0&&set>rise) return (whenMs>=rise&&whenMs<set)?1:0;
                    break;
                }
            }
        }
        return apiIsDay==0?0:1;
    }
    // v5.01-A consistent with conditionName/isRainCode:
    // every code >=95 is thunderstorm-class (97/98 and
    // unknown 100+ included), so sev3/lightning/route
    // paths never miss a code named Thunderstorm.
    static boolean isThunder(int c){return c>=95;}

    // ---- TAF dense-fog, time- and place-aware (v3.33 audit) ----
    // The old check alerted on any "0300 FG" anywhere in Dhaka's
    // TAF, even tomorrow's, even far from Dhaka. Now: only within
    // 60 km of VGHS, only a group whose period overlaps the next
    // 12 hours, only FG with visibility <= 800 m (or <= 1/2 SM).
    static final double VGHS_LAT=23.8433, VGHS_LON=90.3978;
    static double distKm(double la1,double lo1,double la2,double lo2){
        double dLa=Math.toRadians(la2-la1), dLo=Math.toRadians(lo2-lo1);
        double a=Math.sin(dLa/2)*Math.sin(dLa/2)
            +Math.cos(Math.toRadians(la1))*Math.cos(Math.toRadians(la2))
            *Math.sin(dLo/2)*Math.sin(dLo/2);
        return 6371.0*2*Math.atan2(Math.sqrt(a),Math.sqrt(1-a));
    }
    // DDHH (TAF day/hour, UTC) -> epoch ms near nowMs. TAF days are
    // within a day or two of now, so pick the month (prev/this/next)
    // that lands closest; hour 24 means end of that day.
    static long tafDayHourMs(int dd,int hh,long nowMs){
        long best=0; long bestDiff=Long.MAX_VALUE;
        for(int dm=-1;dm<=1;dm++){
            Calendar c=Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.setTimeInMillis(nowMs);
            c.add(Calendar.MONTH,dm);
            c.set(Calendar.DAY_OF_MONTH,Math.min(dd,
                c.getActualMaximum(Calendar.DAY_OF_MONTH)));
            c.set(Calendar.HOUR_OF_DAY,0);
            c.set(Calendar.MINUTE,0); c.set(Calendar.SECOND,0);
            c.set(Calendar.MILLISECOND,0);
            long t=c.getTimeInMillis()+hh*3600L*1000L;
            long diff=Math.abs(t-nowMs);
            if(diff<bestDiff){ bestDiff=diff; best=t; }
        }
        return best;
    }
    // One TAF condition group is dense fog: FG token (not -FG light,
    // not VCFG nearby-only) with visibility <= 800 m / <= 1/2 SM.
    static boolean tafGroupDenseFog(String[] tok,int from,int to){
        boolean fg=false; int visM=-1;
        for(int i=from;i<to;i++){
            String t=tok[i];
            if(t.equals("FG")||t.equals("+FG")) fg=true;
            else if(t.matches("[0-9]{4}")) visM=Integer.parseInt(t);
            else if(t.equals("1/2SM")||t.equals("1/4SM")||t.equals("0SM"))
                visM=800;
            else if(t.endsWith("SM")) visM=9999;
        }
        return fg&&visM>=0&&visM<=800;
    }
    // rawTaf: the rawTAF text. True only when a dense-fog group
    // overlaps [now, now+12h]. Group periods: initial conditions
    // run from validity start to the first change group; BECMG /
    // TEMPO / PROB.. TEMPO carry DDHH/DDHH; FM carries DDHHMM and
    // runs to the next group or validity end.
    static boolean tafDenseFogSoon(String rawTaf,long nowMs,
                                   double lat,double lon){
        try{
            try{ ShadowProof.tafValidFrom=0; ShadowProof.tafValidTo=0;
            }catch(Throwable ignored){}
            if(rawTaf==null||distKm(lat,lon,VGHS_LAT,VGHS_LON)>60)
                return false;
            String[] tok=rawTaf.trim().split("\\s+");
            long validFrom=0, validTo=0;
            for(String t:tok){
                if(t.matches("[0-9]{4}/[0-9]{4}")){
                    validFrom=tafDayHourMs(
                        Integer.parseInt(t.substring(0,2)),
                        Integer.parseInt(t.substring(2,4)),nowMs);
                    validTo=tafDayHourMs(
                        Integer.parseInt(t.substring(5,7)),
                        Integer.parseInt(t.substring(7,9)),nowMs);
                    if(validTo<=validFrom) validTo+=24L*3600*1000;
                    break;
                }
            }
            if(validFrom==0) return false;
            long horizon=nowMs+12L*3600*1000;
            // Split into groups at change indicators.
            java.util.List<int[]> groups=new java.util.ArrayList<>();
            int start=0;
            for(int i=1;i<tok.length;i++){
                String t=tok[i];
                if(t.equals("BECMG")||t.equals("TEMPO")
                   ||t.matches("FM[0-9]{6}")||t.matches("PROB[0-9]{2}")){
                    groups.add(new int[]{start,i}); start=i;
                }
            }
            groups.add(new int[]{start,tok.length});
            for(int g=0;g<groups.size();g++){
                int a=groups.get(g)[0], b=groups.get(g)[1];
                long gFrom=validFrom, gTo=validTo;
                if(g>0){
                    String head=tok[a];
                    if(head.matches("FM[0-9]{6}")){
                        gFrom=tafDayHourMs(
                            Integer.parseInt(head.substring(2,4)),
                            Integer.parseInt(head.substring(4,6)),nowMs)
                            +Integer.parseInt(head.substring(6,8))*60000L;
                        gTo=validTo;
                    }else{
                        // BECMG/TEMPO/PROB: period token follows
                        // (PROB30 TEMPO DDHH/DDHH).
                        for(int i=a;i<Math.min(b,a+3);i++){
                            if(tok[i].matches("[0-9]{4}/[0-9]{4}")){
                                gFrom=tafDayHourMs(
                                    Integer.parseInt(tok[i].substring(0,2)),
                                    Integer.parseInt(tok[i].substring(2,4)),nowMs);
                                gTo=tafDayHourMs(
                                    Integer.parseInt(tok[i].substring(5,7)),
                                    Integer.parseInt(tok[i].substring(7,9)),nowMs);
                                if(gTo<=gFrom) gTo+=24L*3600*1000;
                                break;
                            }
                        }
                    }
                }else if(groups.size()>1){
                    // Initial conditions end where the first change
                    // group begins (its period start, approx: FM
                    // instant or BECMG/TEMPO period start).
                    int na=groups.get(1)[0];
                    String head=tok[na];
                    if(head.matches("FM[0-9]{6}"))
                        gTo=tafDayHourMs(
                            Integer.parseInt(head.substring(2,4)),
                            Integer.parseInt(head.substring(4,6)),nowMs)
                            +Integer.parseInt(head.substring(6,8))*60000L;
                    else for(int i=na;i<Math.min(tok.length,na+3);i++){
                        if(tok[i].matches("[0-9]{4}/[0-9]{4}")){
                            gTo=tafDayHourMs(
                                Integer.parseInt(tok[i].substring(0,2)),
                                Integer.parseInt(tok[i].substring(2,4)),nowMs);
                            break;
                        }
                    }
                }
                if(gTo<=nowMs||gFrom>horizon) continue;
                if(tafGroupDenseFog(tok,a,b)){
                    try{ ShadowProof.tafValidFrom=gFrom;
                        ShadowProof.tafValidTo=gTo;
                    }catch(Throwable ignored){}
                    return true;
                }
            }
            return false;
        }catch(Exception e){ return false; }
    }
    // Extract rawTAF from the aviationweather JSON without a JSON
    // parser (keeps the logic unit-testable); "" when absent.
    static String extractRawTaf(String json){
        if(json==null) return "";
        int i=json.indexOf("\"rawTAF\"");
        if(i<0) return "";
        int q=json.indexOf('"',json.indexOf(':',i)+1);
        if(q<0) return "";
        StringBuilder sb=new StringBuilder();
        for(int j=q+1;j<json.length();j++){
            char c=json.charAt(j);
            if(c=='\\'&&j+1<json.length()){ sb.append(json.charAt(++j)); continue; }
            if(c=='"') break;
            sb.append(c);
        }
        return sb.toString();
    }

    // Stronger thunderstorm proof (v3.33 audit): 2 of 9 models used
    // to raise a sev-3 emergency alone. Now the blend vote needs
    // 3 models, or 2 when they are at least half of the models that
    // actually answered (few answers = each vote weighs more).
    static boolean thunderVote(int votes,int answered){
        return votes>=3||(votes>=2&&answered>0&&votes*2>=answered);
    }
    // Main-model thunderstorm vs blend evidence: confirmed when the
    // blend vote passes, or when there is no blend evidence against
    // it (blend missing / too few answers). With 4+ answers and at
    // most 1 thunder vote the main model stands alone against the
    // field, so the emergency is downgraded (rain + hourly thunder
    // warning + lightning poll still run).
    static boolean thunderConfirmed(int votes,int answered){
        if(thunderVote(votes,answered)) return true;
        return answered<4;
    }

    // ---- Lightning alerts (Xweather; v3.36 server-only, app polling OFF) ----
    // Free plan: 15,000 accesses/month and the lightning endpoint costs
    // 10x, so one poll is 10 accesses and the whole month allows about
    // 1,500 polls. Polling all day would burn that in days, so the app
    // polls ONLY when there is thunderstorm/rain risk, gated at
    // 5 minutes in thunder risk (effective ~6 minutes on the
    // 3-minute check chain; the free data covers the past
    // 5 minutes) and 10 minutes in rain-only risk, with a hard
    // in-app cap of 1,300 polls a month (13,000 accesses, leaving room
    // for Safe status checks). No retry: a retried poll would cost
    // another 10 accesses. Alert: a real strike within 15 km, deduped
    // 20 minutes by the normal alert path (popup + sound, Emergency).
    static final int LIGHTNING_MONTH_CAP=450; // v3.83 partition: app reserve 450, server 900, safety 150
    static final int LIGHTNING_DAY_CAP=48;
    // v3.36: lightning polling OFF in the app; the server polls
    // Xweather and pushes. The code below stays as a dormant
    // fallback (flip this one flag to re-enable), but no poll
    // runs and no Xweather quota is spent from the phone.
    static final boolean LIGHTNING_POLLING=true; // v3.83 local reserve, risk-gated + caps
    // 2 = thunderstorm now or within 2 hours, 1 = rain risk only.
    static int lightningRiskLevel(int code,boolean thunderNext,
            boolean nowRaining,int rainProbNext,int minutelyProb,double gustNext){
        if(isThunder(code)||thunderNext) return 2;
        if(nowRaining||rainProbNext>=70||minutelyProb>=70
                ||(rainProbNext>=50&&gustNext>=40)) return 1;
        return 0;
    }
    // v4.95 lightning 429 expiry (pure): a 429 is a rate
    // limit, not a dead key. It blocks for 6h, then one
    // gated retry may probe again (ledger/day/month caps
    // still apply, and a fresh 429 re-arms the block).
    // 401 (bad keys) stays blocked until keys are re-saved.
    // Unknown status age (0) stays blocked, never guessed.
    static final long XWEATHER_429_BLOCK_MS=6*3600*1000L;
    static boolean xweather429Expired(long statusAt,long nowMs){
        return statusAt>0&&nowMs-statusAt>=XWEATHER_429_BLOCK_MS;
    }
    static boolean lightningPollDue(long nowMs,long lastPollMs,int risk,
            int monthCount,String xweatherStatus){
        return lightningPollDue(nowMs,lastPollMs,risk,monthCount,
            xweatherStatus,0);
    }
    static boolean lightningPollDue(long nowMs,long lastPollMs,int risk,
            int monthCount,String xweatherStatus,long statusAt){
        if(risk<=0) return false;
        if("401".equals(xweatherStatus)) return false;
        if("429".equals(xweatherStatus)
                &&!xweather429Expired(statusAt,nowMs)) return false;
        if(monthCount>=LIGHTNING_MONTH_CAP) return false;
        long interval=risk>=2?5*60*1000L:10*60*1000L;
        return nowMs-lastPollMs>=interval;
    }
    static int lightningMonthKey(long nowMs){
        Calendar c=Calendar.getInstance(); c.setTimeInMillis(nowMs);
        return c.get(Calendar.YEAR)*100+c.get(Calendar.MONTH);
    }
    // Xweather error kind from a response body: "ok" (success, or
    // warn_no_data = pair accepted, no strikes nearby), "401", "429"
    // or "err". Pure, unit-tested.
    static String lightningErrorKind(String json){
        try{
            JSONObject root=new JSONObject(json);
            JSONObject err=root.optJSONObject("error");
            return lightningErrorKindFrom(root.optBoolean("success",false),
                err!=null?err.optString("code",""):"");
        }catch(Exception e){ return "err"; }
    }
    static String lightningErrorKindFrom(boolean success,String code){
        if(success) return "ok";
        if(code==null) code="";
        if(code.contains("warn_no_data")) return "ok";
        if(code.contains("invalid")||code.contains("unauthorized")
                ||code.contains("auth")) return "401";
        if(code.contains("maxhits")||code.contains("limit")
                ||code.contains("429")) return "429";
        return "err";
    }
    // Nearest fresh strike within 15 km from a lightning/closest
    // response. Returns {distanceKm, bearingDeg or -1, ageSec,
    // countWithin15km} or null. Strikes older than 15 minutes (or
    // implausibly future-dated) are ignored, so stale data can never
    // raise a false alarm. Pure, unit-tested.
    static double[] parseLightningClosest(String json,long nowMs){
        try{
            JSONObject root=new JSONObject(json);
            if(!root.optBoolean("success",false)) return null;
            JSONArray resp=root.optJSONArray("response");
            if(resp==null) return null;
            double[] dist=new double[resp.length()];
            double[] bearing=new double[resp.length()];
            long[] age=new long[resp.length()];
            int n=0;
            for(int i=0;i<resp.length();i++){
                JSONObject o=resp.optJSONObject(i); if(o==null) continue;
                JSONObject rel=o.optJSONObject("relativeTo");
                if(rel==null||rel.isNull("distanceKM")) continue;
                JSONObject ob=o.optJSONObject("ob");
                long ageSec=-9999;
                if(ob!=null){
                    long ts=ob.optLong("timestamp",0);
                    if(ts>0) ageSec=nowMs/1000-ts;
                    else if(!ob.isNull("age")) ageSec=ob.optLong("age",-9999);
                }
                dist[n]=rel.optDouble("distanceKM",-1);
                bearing[n]=rel.isNull("bearing")?-1:rel.optDouble("bearing",-1);
                age[n]=ageSec; n++;
            }
            double[] d2=new double[n]; double[] b2=new double[n]; long[] a2=new long[n];
            System.arraycopy(dist,0,d2,0,n);
            System.arraycopy(bearing,0,b2,0,n);
            System.arraycopy(age,0,a2,0,n);
            return nearestLightning(d2,b2,a2);
        }catch(Exception e){ return null; }
    }
    // Pure selection: nearest strike within 15 km and 15 minutes old.
    static double[] nearestLightning(double[] distKm,double[] bearingDeg,long[] ageSec){
        double bestDist=-1,bestBearing=-1,bestAge=0; int count=0;
        for(int i=0;i<distKm.length;i++){
            if(distKm[i]<0||distKm[i]>15) continue;
            if(ageSec[i]<-120||ageSec[i]>15*60) continue;
            count++;
            if(bestDist<0||distKm[i]<bestDist){
                bestDist=distKm[i]; bestAge=ageSec[i];
                bestBearing=i<bearingDeg.length?bearingDeg[i]:-1;
            }
        }
        if(bestDist<0) return null;
        return new double[]{bestDist,bestBearing,bestAge,count};
    }
    static String lightningAlertText(double distKm,double bearingDeg,int count){
        String near="about "+Math.max(1,Math.round(distKm))+" km"
            +(bearingDeg>=0?" "+directionName(bearingDeg):" away");
        String head=count>1
            ?count+" lightning strikes within 15 km. Nearest "+near+"."
            :"Lightning strike "+near+" in the last few minutes.";
        return head+" Stay indoors, away from open fields, trees and water.";
    }
    // One gated lightning poll; returns the alert to merge into the
    // normal dedupe/notify path, or null. Silent when keys are absent,
    // there is no storm/rain risk, the interval/cap blocks it, or no
    // strike is within 15 km. Keys are read from Safe prefs only and
    // sent only to Xweather over HTTPS; never logged.
    static Alert lightningAlert(Context ctx,double lat,double lon,int code,
            boolean thunderNext,boolean nowRaining,int rainProbNext,
            int minutelyProb,double gustNext){
        if(!LIGHTNING_POLLING) return null; // server-only (v3.36)
        try{
            SharedPreferences pr=p(ctx);
            String id=SecretStore.get(pr,"xweatherClientId");
            String secret=SecretStore.get(pr,"xweatherClientSecret");
            if(id==null||secret==null||id.length()<8||secret.length()<8) return null;
            int risk=lightningRiskLevel(code,thunderNext,nowRaining,
                rainProbNext,minutelyProb,gustNext);
            long now=System.currentTimeMillis();
            int monthKey=lightningMonthKey(now);
            int monthCount=pr.getInt("lightningPollMonth",0)==monthKey
                ?pr.getInt("lightningPollCount",0):0;
            int dayKey=lightningMonthKey(now)*100+Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
            int dayCount=pr.getInt("lightningPollDay",0)==dayKey?pr.getInt("lightningPollDayCount",0):0;
            if(dayCount>=LIGHTNING_DAY_CAP) return null;
            if(!lightningPollDue(now,pr.getLong("lightningLastPollAt",0),risk,
                    monthCount,pr.getString("xweatherStatus",""),
                    pr.getLong("xweatherStatusAt",0))) return null;
            // Shared monthly ledger budget with the Safe key-check:
            // polls + checks together stay inside the app reserve.
            // Capped = no poll; the server push still carries lightning.
            if(!ledgerAllowAndCount(ctx,"xweather")) return null;
            // Record the poll BEFORE fetching: a failed poll still costs
            // accesses and must still throttle the next attempt.
            pr.edit().putLong("lightningLastPollAt",now)
                .putInt("lightningPollMonth",monthKey)
                .putInt("lightningPollCount",monthCount+1)
                .putInt("lightningPollDay",dayKey)
                .putInt("lightningPollDayCount",dayCount+1).apply();
            String url="https://data.api.xweather.com/lightning/closest?p="
                +lat+","+lon+"&radius=15km&limit=10&format=json"
                +"&client_id="+URLEncoder.encode(id,"UTF-8")
                +"&client_secret="+URLEncoder.encode(secret,"UTF-8");
            String body=httpGet(url); // no retry: each poll costs 10 accesses
            String kind=lightningErrorKind(body);
            if("ok".equals(kind)) pr.edit().putString("xweatherStatus","ok").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            else if("401".equals(kind)||"429".equals(kind))
                pr.edit().putString("xweatherStatus",kind).putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            double[] hit=parseLightningClosest(body,now);
            if(hit==null) return null;
            return new Alert("lightning",3,
                lightningAlertText(hit[0],hit[1],(int)hit[3]));
        }catch(Exception e){
            // Definitive HTTP auth/limit answers stop further polling
            // until the keys are re-saved in Safe; transient network
            // failures keep the last known status and just throttle.
            try{
                String m=e.getMessage()==null?"":e.getMessage();
                if(m.contains("401")||m.contains("403"))
                    p(ctx).edit().putString("xweatherStatus","401").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
                else if(m.contains("429"))
                    p(ctx).edit().putString("xweatherStatus","429").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            }catch(Exception e2){}
            return null;
        }
    }

    // v3.83 pure: API ledger guard + stale weight + schedule hint.
    static boolean apiLedgerAllow(int used,int cap){ return cap<=0||used<cap; }
    static double staleWeight(long ageMs,long ttlMs){
        if(ageMs<0||ttlMs<=0) return 0;
        if(ageMs<=ttlMs) return 1.0;
        if(ageMs>=2*ttlMs) return 0;
        return 1.0-(ageMs-ttlMs)/(double)ttlMs;
    }
    // Fri/Sat evening (16:00-23:00) second place likely. Pure.
    static boolean dhanmondiScheduleHint(int dayOfWeek,int hour){
        return (dayOfWeek==Calendar.FRIDAY||dayOfWeek==Calendar.SATURDAY)
            &&hour>=16&&hour<23;
    }
    static boolean locationOff(Context ctx){
        try{
            android.location.LocationManager lm=(android.location.LocationManager)
                ctx.getSystemService(Context.LOCATION_SERVICE);
            if(lm==null) return true;
            return !lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
                &&!lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER);
        }catch(Exception e){ return true; }
    }
    // Dual place: location OFF + saved place near one generic
    // district centre -> also check the other centre, alert
    // with place name so a trip never misses. No precise
    // personal coordinates in source (public repo): generic
    // district centroids only, unless the user saved an exact
    // second place on-phone in prefs (dualLat/dualLon/dualName,
    // never in code). Lightweight current+2h only.
    // The other place the dual check covers, or null. Exact
    // saved second place wins; else the generic other district
    // centre when near one. Used by the local dual check, the
    // /sync payload (server covers it in NORMAL) and BMD area
    // relevance. Location-off is the caller's gate for alerting;
    // sync sends the target either way with locationOff beside it.
    static double[] dualTarget(Context ctx,double lat,double lon){
        try{
            SharedPreferences dp=p(ctx);
            double mLa=23.5422,mLo=90.5305,dLa=23.8103,dLo=90.4125;
            if(dp.contains("dualLat")&&dp.contains("dualLon")){
                double oLa=dp.getFloat("dualLat",0);
                double oLo=dp.getFloat("dualLon",0);
                if(!validLatLon(oLa,oLo)
                        ||distKm(lat,lon,oLa,oLo)<3) return null;
                return new double[]{oLa,oLo};
            }
            if(distKm(lat,lon,mLa,mLo)<15) return new double[]{dLa,dLo};
            if(distKm(lat,lon,dLa,dLo)<15) return new double[]{mLa,mLo};
        }catch(Exception e){}
        return null;
    }
    static String dualTargetName(Context ctx,double lat,double lon){
        try{
            SharedPreferences dp=p(ctx);
            if(dp.contains("dualLat")&&dp.contains("dualLon"))
                return dp.getString("dualName","second place");
            if(distKm(lat,lon,23.5422,90.5305)<15) return "Dhaka";
            if(distKm(lat,lon,23.8103,90.4125)<15) return "Munshiganj";
        }catch(Exception e){}
        return "second place";
    }
    // Points a BMD CAP area must cover: saved + dual + route.
    static double[][] relevancePoints(Context ctx){
        java.util.List<double[]> pts=new java.util.ArrayList<>();
        try{
            SharedPreferences pr=p(ctx);
            if(pr.contains("lat")&&pr.contains("lon")){
                double la=pr.getFloat("lat",0), lo=pr.getFloat("lon",0);
                if(validLatLon(la,lo)){
                    pts.add(new double[]{la,lo});
                    double[] dual=dualTarget(ctx,la,lo);
                    if(dual!=null) pts.add(dual);
                }
            }
            // v4.95 expired route relevance: an expired
            // route must not make a BMD warning relevant.
            if(pr.contains("routeLat")&&pr.contains("routeLon")
                    &&!routeExpired(pr,System.currentTimeMillis())){
                double la=pr.getFloat("routeLat",0);
                double lo=pr.getFloat("routeLon",0);
                if(validLatLon(la,lo)) pts.add(new double[]{la,lo});
            }
        }catch(Exception e){}
        return pts.toArray(new double[0][]);
    }
    // Names matching relevancePoints, for BMD areaDesc text
    // relevance (saved place + dual + route).
    static String[] relevancePlaceNames(Context ctx){
        java.util.List<String> names=new java.util.ArrayList<>();
        try{
            SharedPreferences pr=p(ctx);
            String place=pr.getString("place","");
            if(place!=null&&place.length()>0) names.add(place);
            if(pr.contains("lat")&&pr.contains("lon")){
                double la=pr.getFloat("lat",0), lo=pr.getFloat("lon",0);
                if(validLatLon(la,lo)&&dualTarget(ctx,la,lo)!=null)
                    names.add(dualTargetName(ctx,la,lo));
            }
            String route=pr.getString("routeName","");
            if(route!=null&&route.length()>0
                    &&pr.contains("routeLat")
                    &&!routeExpired(pr,System.currentTimeMillis()))
                names.add(route); // v4.95 expired route excluded
        }catch(Exception e){}
        return names.toArray(new String[0]);
    }
    // Last dual check answered (danger or clear) vs
    // failed/unknown: local sweep must not cancel a dual
    // episode on an unanswered check.
    static volatile boolean dualCheckOk=false;
    static Alert dualPlaceAlert(Context ctx,double lat,double lon){
        dualCheckOk=false;
        try{
            if(!locationOff(ctx)){ dualCheckOk=true; return null; }
            double[] target=dualTarget(ctx,lat,lon);
            if(target==null){ dualCheckOk=true; return null; }
            double oLa=target[0],oLo=target[1];
            String oName=dualTargetName(ctx,lat,lon);
            Calendar c=Calendar.getInstance();
            boolean hint=dhanmondiScheduleHint(c.get(Calendar.DAY_OF_WEEK),
                c.get(Calendar.HOUR_OF_DAY));
            p(ctx).edit().putBoolean("dualHintDhanmondi",hint)
                .putString("dualPlace",oName).apply();
            if(!ledgerAllowAndCount(ctx,"openmeteo")) return null;
            String url="https://api.open-meteo.com/v1/forecast?latitude="+oLa
                +"&longitude="+oLo+"&current=weather_code,precipitation"
                +"&hourly=precipitation_probability,weather_code"
                +"&timezone=Asia%2FDhaka&forecast_days=1";
            JSONObject root=new JSONObject(httpGet(url));
            JSONObject cur=root.optJSONObject("current");
            // Empty current / missing fields / missing
            // hourly = unanswered, never "danger gone":
            // defaults read clear and cancelled episodes.
            if(cur==null||!currentAnsweredPure(
                    !cur.isNull("time"),
                    !cur.isNull("weather_code"),
                    !cur.isNull("precipitation")))
                return null;
            JSONObject h0=root.optJSONObject("hourly");
            JSONArray hc0=h0==null?null
                :h0.optJSONArray("weather_code");
            JSONArray ht0=h0==null?null
                :h0.optJSONArray("time");
            JSONArray hp0=h0==null?null
                :h0.optJSONArray(
                    "precipitation_probability");
            String ct0=cur.optString("time","");
            boolean hourCovered=false;
            if(ht0!=null&&hc0!=null&&ct0.length()>=13)
                for(int i=0;i<ht0.length();i++)
                    if(ht0.optString(i,"").startsWith(
                            ct0.substring(0,13))
                            &&i<hc0.length()
                            &&!hc0.isNull(i)){
                        hourCovered=true; break; }
            if(hc0==null||hc0.length()==0
                    ||ht0==null||ht0.length()==0
                    ||hp0==null||hp0.length()==0
                    ||!hourCovered)
                return null;
            dualCheckOk=true;
            int code=cur.optInt("weather_code",3);
            double precip=cur.optDouble("precipitation",0);
            int prob=0; boolean thunderNext=false;
            JSONObject h=root.optJSONObject("hourly");
            if(h!=null){
                JSONArray hp=h.optJSONArray("precipitation_probability");
                JSONArray hc=h.optJSONArray("weather_code");
                String ct=cur.optString("time","");
                JSONArray ht=h.optJSONArray("time");
                int idx=0;
                if(ht!=null&&ct.length()>=13)
                    for(int i=0;i<ht.length();i++)
                        if(ht.optString(i,"").startsWith(ct.substring(0,13))){idx=i;break;}
                for(int i=idx;i<Math.min(idx+2,Math.max(hp==null?0:hp.length(),hc==null?0:hc.length()));i++){
                    if(hp!=null&&i<hp.length()&&!hp.isNull(i)) prob=Math.max(prob,hp.optInt(i,0));
                    if(hc!=null&&i<hc.length()&&isThunder(hc.optInt(i,-1))) thunderNext=true;
                }
            }
            if(isThunder(code)||thunderNext)
                return new Alert("dual_thunder",isThunder(code)?3:2,
                    oName+": thunderstorm "+(isThunder(code)?"happening now":"may arrive within 2 hours")+".");
            if(code==65||code==82)
                return new Alert("dual_heavy_rain",3,oName+": heavy rain falling.");
            if(prob>=80&&precip<0.1)
                return new Alert("dual_rain_start",2,
                    oName+": rain is coming suddenly. Chance "+prob+"%.");
            return null;
        }catch(Exception e){ return null; }
    }
    // API ledger: count app-side calls per provider per month.
    // Synchronized + commit: parallel model/vote threads must not
    // lose increments (read-modify-write race) and a process death
    // must not resurrect spent quota. Count BEFORE the fetch: a
    // failed call still cost quota at the provider.
    static void ledgerCount(Context ctx,String name){
        ledgerCountN(ctx,name,1);
    }
    static synchronized void ledgerCountN(Context ctx,String name,int n){
        if(n<=0) return;
        try{
            SharedPreferences pr=p(ctx);
            int mk=lightningMonthKey(System.currentTimeMillis());
            String k="ledger_"+name+"_"+mk;
            SharedPreferences.Editor ed=pr.edit()
                .putInt(k,pr.getInt(k,0)+n);
            // Prune old monthly ledger keys (keep this month
            // and last): they otherwise accumulate forever.
            int prevMk=mk%100==0?(mk/100-1)*100+11:mk-1;
            for(String key:pr.getAll().keySet()){
                if(!key.startsWith("ledger_")) continue;
                int us=key.lastIndexOf('_');
                if(us<0) continue;
                try{
                    int kmk=Integer.parseInt(key.substring(us+1));
                    if(kmk!=mk&&kmk!=prevMk) ed.remove(key);
                }catch(Exception ignored){}
            }
            ed.commit();
        }catch(Exception e){}
    }
    // Pure: n more calls fit only if the whole batch stays in cap.
    static boolean ledgerAllowN(int used,int cap,int n){
        return cap<=0||used+n<=cap;
    }
    // ---- v3.84 +8 develop: calibration, alert tuning, quota caps,
    // radar trend, natural-proof instrumentation. All pure helpers
    // unit-tested; wiring never raises volume, never false-alerts
    // from a hint alone, and bounded so tuning cannot run away.
    static int quotaCapMonthly(String name){
        if("rainbow".equals(name)) return 4500;      // app share: server 5000, total 9500 < 10,000 free
        if("xweather".equals(name)) return 450;      // app reserve partition
        if("google".equals(name)) return 1200;       // ~40/day, under 45 guard
        if("weatherapi".equals(name)) return 40000;
        if("openweather".equals(name)) return 40000;
        if("openmeteo".equals(name)) return 250000;
        if("rainviewer".equals(name)) return 20000;
        return 1000; // unknown provider: finite safety cap, never unlimited
    }
    static int ledgerUsed(Context ctx,String name){
        try{
            int mk=lightningMonthKey(System.currentTimeMillis());
            return p(ctx).getInt("ledger_"+name+"_"+mk,0);
        }catch(Exception e){ return 0; }
    }
    // Check cap BEFORE spending quota; count only when allowed.
    // False = capped: caller must fall back (cached/other source),
    // never fetch anyway.
    static synchronized boolean ledgerAllowAndCount(Context ctx,String name){
        return ledgerAllowAndCountN(ctx,name,1);
    }
    static synchronized boolean ledgerAllowAndCountN(Context ctx,String name,int n){
        int cap=quotaCapMonthly(name);
        if(!ledgerAllowN(ledgerUsed(ctx,name),cap,n)) return false;
        ledgerCountN(ctx,name,n);
        return true;
    }
    // Laplace-smoothed source reliability, bounded 0.2..0.8 so one
    // lucky/unlucky streak can never dominate voting.
    static double sourceWeight(int hits,int misses){
        if(hits<0)hits=0; if(misses<0)misses=0;
        double w=(hits+2.0)/(hits+misses+4.0);
        return Math.max(0.2,Math.min(0.8,w));
    }
    // Calibrated rain probability: needs 8+ scored samples, moves
    // at most +/-10 points toward observed reliability.
    static int calibratedRainProb(int prob,int hits,int misses){
        if(prob<0)prob=0; if(prob>100)prob=100;
        int total=hits+misses;
        if(total<8) return prob;
        double rate=hits/(double)total;
        int adj=(int)Math.round((rate-0.5)*20.0);
        if(adj>10)adj=10; if(adj<-10)adj=-10;
        return Math.max(0,Math.min(100,prob+adj));
    }
    // Alert tuning: radar-fresh lowers bar to 60 (existing rule);
    // many false alarms raise it, proven hits lower it slightly.
    // Hard bounds 55..80: tuning can never silence or spam.
    static int rainStartThreshold(boolean radarFresh,int hits,int misses){
        int t=radarFresh?60:70;
        int total=hits+misses;
        if(total>=8){
            double rate=hits/(double)total;
            if(rate<0.35) t+=10;
            else if(rate>0.75) t-=5;
        }
        return Math.max(55,Math.min(80,t));
    }
    // Radar rain-area trend between oldest and latest frame pixels.
    static int rainTrend(int oldPx,int newPx){
        if(oldPx<20&&newPx>=60) return 1;
        if(oldPx<20) return 0;
        if(newPx>oldPx*1.3&&newPx-oldPx>=20) return 1;
        if(newPx<oldPx*0.7&&oldPx-newPx>=20) return -1;
        return 0;
    }
    // Guarded trend: only same-layer, full (9/9 tile) frames
    // may be compared. Satellite fallback or a partial frame
    // (missing tiles read as no-rain) must never produce a
    // false growing/shrinking label.
    static int rainTrendGuarded(int oldPx,int newPx,
            int oldTiles,int newTiles,boolean sameLayer){
        if(!sameLayer||oldTiles<9||newTiles<9) return 0;
        return rainTrend(oldPx,newPx);
    }
    static String rainTrendLabel(int trend){
        return trend>0?"rain area growing":trend<0?"rain area shrinking":"";
    }
    // Natural proof: an alert outcome is scored 30 min..3 h later
    // against real observed rain/thunder. Outside = unscored.
    static boolean proofOutcomeDue(long alertAt,long now){
        return alertAt>0&&now-alertAt>=30*60*1000L
            &&now-alertAt<=3*3600*1000L;
    }
    // Rolling calibration window: last 60 scored outcomes
    // (1=hit,0=miss, oldest first). Lifetime counts never
    // decayed, so ancient weather permanently skewed the
    // probability/threshold; now old outcomes fall out, and
    // a window untouched for 45+ days resets entirely.
    static final int CALIB_WINDOW=60;
    static final long CALIB_STALE_MS=45L*24*3600*1000;
    static String windowAppend(String window,boolean hit){
        String w=(window==null?"":window)+(hit?"1":"0");
        if(w.length()>CALIB_WINDOW)
            w=w.substring(w.length()-CALIB_WINDOW);
        return w;
    }
    static int[] windowCounts(String window){
        int hits=0,misses=0;
        if(window!=null) for(int i=0;i<window.length();i++){
            if(window.charAt(i)=='1') hits++;
            else if(window.charAt(i)=='0') misses++;
        }
        return new int[]{hits,misses};
    }
    // Seed a window from legacy lifetime counts, preserving
    // the observed rate (capped at window size) so calibration
    // does not reset on upgrade; new outcomes then decay it.
    static String windowSeed(int hits,int misses){
        int total=hits+misses;
        if(total<=0) return "";
        int n=Math.min(CALIB_WINDOW,total);
        int h=(int)Math.round(n*(hits/(double)total));
        StringBuilder sb=new StringBuilder();
        // Interleave so early eviction keeps the rate stable.
        for(int i=0;i<n;i++)
            sb.append((i+1)*h/n>i*h/n?"1":"0");
        return sb.toString();
    }
    // Append one outcome to pref windowKey, migrating legacy
    // lifetime hit/miss prefs on first use, and write the
    // rolling counts back to those prefs for existing readers.
    static void recordWindowOutcome(SharedPreferences pr,
            String windowKey,String hitKey,String missKey,
            boolean hit){
        long now=System.currentTimeMillis();
        String w=pr.getString(windowKey,null);
        if(w==null) w=windowSeed(pr.getInt(hitKey,0),
            pr.getInt(missKey,0));
        long at=pr.getLong(windowKey+"At",0);
        if(at>0&&now-at>CALIB_STALE_MS) w=""; // decay: stale reset
        w=windowAppend(w,hit);
        int[] c=windowCounts(w);
        pr.edit().putString(windowKey,w)
            .putLong(windowKey+"At",now)
            .putInt(hitKey,c[0]).putInt(missKey,c[1]).apply();
    }
    static void recordProof(Context ctx,String kind,boolean hit){
        try{
            SharedPreferences pr=p(ctx);
            String log=pr.getString("proofLog","");
            String entry=System.currentTimeMillis()+":"+kind+":"+(hit?"hit":"miss");
            log=log.length()==0?entry:entry+";"+log;
            if(log.length()>2000) log=log.substring(0,2000);
            pr.edit().putLong("lastProofAt",System.currentTimeMillis())
                .putString("proofLog",log).apply();
            recordWindowOutcome(pr,"proof_"+kind+"_window",
                "proof_"+kind+"_hit","proof_"+kind+"_miss",hit);
        }catch(Exception e){}
    }
    // Score pending rain_start/thunder alerts + the stored rain
    // forecast (90 min..3 h old) against what is happening now.
    static void evaluateProofAndCalibration(Context ctx,boolean nowRaining,
            boolean thunderNow,int rainProbNext){
        try{
            SharedPreferences pr=p(ctx);
            long now=System.currentTimeMillis();
            long rainAlertAt=pr.getLong("proofPendingRainAt",0);
            if(proofOutcomeDue(rainAlertAt,now)){
                recordProof(ctx,"rain_start",nowRaining);
                pr.edit().remove("proofPendingRainAt").apply();
            }else if(rainAlertAt>0&&now-rainAlertAt>3*3600*1000L){
                pr.edit().remove("proofPendingRainAt").apply();
            }
            long thAlertAt=pr.getLong("proofPendingThunderAt",0);
            if(proofOutcomeDue(thAlertAt,now)){
                recordProof(ctx,"thunder",thunderNow||nowRaining);
                pr.edit().remove("proofPendingThunderAt").apply();
            }else if(thAlertAt>0&&now-thAlertAt>3*3600*1000L){
                pr.edit().remove("proofPendingThunderAt").apply();
            }
            long predAt=pr.getLong("calibPredAt",0);
            if(predAt>0&&now-predAt>=90*60*1000L&&now-predAt<=3*3600*1000L){
                int predProb=pr.getInt("calibPredProb",0);
                boolean hit=(predProb>=50)==nowRaining;
                pr.edit().remove("calibPredAt").apply();
                recordWindowOutcome(pr,"calib_rain_window",
                    "calib_rain_hit","calib_rain_miss",hit);
                predAt=0;
            }else if(predAt>0&&now-predAt>3*3600*1000L){
                pr.edit().remove("calibPredAt").apply();
                predAt=0;
            }
            if(predAt==0){
                pr.edit().putLong("calibPredAt",now)
                    .putInt("calibPredProb",rainProbNext).apply();
            }
        }catch(Exception e){}
    }
    // Pure channel-health decision for Self-test / notifyAlert.
    // importance: NotificationManager importance (-1 = no channel /
    // pre-Oreo). Returns "" when sound+popup should really happen,
    // else a short problem code. DND is reported separately by the
    // caller: alarm-category alerts may still pass some DND modes,
    // so DND alone never marks an alert undelivered.
    static String channelProblem(boolean notifEnabled,int importance,
                                 boolean soundNull){
        if(!notifEnabled) return "blocked";
        if(importance>=0&&importance<NotificationManager.IMPORTANCE_DEFAULT)
            return "importance_low";
        if(importance>=0&&soundNull) return "sound_off";
        if(importance==NotificationManager.IMPORTANCE_DEFAULT)
            return "no_popup";
        return "";
    }
    // Live channel state: {importance or -1, soundNull 1/0,
    // dndOn 1/0, notificationsEnabled 1/0}. Ensures the channel
    // exists first so a fresh install reports the real defaults.
    static int[] channelState(Context ctx){
        return channelStateFor(ctx,CHANNEL);
    }
    // Same live state for any channel id (Self-test checks the
    // local, server-alerts and alwayson_hidden channels). The
    // caller ensures that channel exists first; a missing one
    // reports importance -1, never a guessed OK.
    static int[] channelStateFor(Context ctx,String channelId){
        int[] out={-1,0,0,1};
        try{
            if(CHANNEL.equals(channelId)) ensureChannel(ctx);
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null){ out[3]=0; return out; }
            out[3]=nm.areNotificationsEnabled()?1:0;
            if(Build.VERSION.SDK_INT>=23)
                out[2]=nm.getCurrentInterruptionFilter()
                    !=NotificationManager.INTERRUPTION_FILTER_ALL?1:0;
            if(Build.VERSION.SDK_INT>=26){
                NotificationChannel ch=nm.getNotificationChannel(channelId);
                if(ch!=null){
                    out[0]=ch.getImportance();
                    out[1]=ch.getSound()==null?1:0;
                }
            }
        }catch(Exception e){}
        return out;
    }

    public static void ensureChannel(Context ctx){
        if(Build.VERSION.SDK_INT>=26){
            NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm!=null&&nm.getNotificationChannel(CHANNEL)==null){
                NotificationChannel ch=new NotificationChannel(CHANNEL,"Instaweather Alerts",NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Sound + popup alerts when weather suddenly changes");
                Uri sound=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                AudioAttributes aa=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                ch.setSound(sound,aa);
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0,250,120,250});
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }
    // Emergency channel (v3.60): alarm-stream sound + DND bypass
    // request. Bypass only takes effect if Asif grants DND policy
    // access; without the grant the system ignores it safely.
    public static void ensureEmergencyChannel(Context ctx){
        if(Build.VERSION.SDK_INT>=26){
            NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm!=null&&nm.getNotificationChannel(EMERGENCY_CHANNEL)==null){
                NotificationChannel ch=new NotificationChannel(EMERGENCY_CHANNEL,"Instaweather Emergency",NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Emergency weather alerts, alarm sound");
                Uri sound=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
                if(sound==null) sound=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                AudioAttributes aa=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                ch.setSound(sound,aa);
                ch.enableVibration(true);
                ch.setVibrationPattern(new long[]{0,400,150,400});
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                try{ ch.setBypassDnd(true); }catch(Exception ignored){}
                nm.createNotificationChannel(ch);
            }
        }
    }
    // Silent HIGH direct channels (v3.65): heads-up/lock
    // visibility stays, channel sound null + vibration off so
    // host cannot double-sound late. DirectSound plays itself.
    public static void ensureDirectChannels(Context ctx){
        if(Build.VERSION.SDK_INT>=26){
            NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null) return;
            if(nm.getNotificationChannel(DIRECT_CHANNEL)==null){
                NotificationChannel ch=new NotificationChannel(DIRECT_CHANNEL,"Instaweather Alerts Direct",NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Instant direct-sound weather alerts");
                ch.setSound(null,null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
            if(nm.getNotificationChannel(EMERGENCY_DIRECT_CHANNEL)==null){
                NotificationChannel ch=new NotificationChannel(EMERGENCY_DIRECT_CHANNEL,"Instaweather Emergency Direct",NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("Emergency alerts, instant direct alarm sound");
                ch.setSound(null,null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                try{ ch.setBypassDnd(true); }catch(Exception ignored){}
                nm.createNotificationChannel(ch);
            }
        }
    }
    // Step 3 quiet info channel (new ID: existing channel
    // importance/sound cannot be lowered by code).
    public static void ensureQuietChannel(Context ctx){
        if(Build.VERSION.SDK_INT>=26){
            NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm!=null&&nm.getNotificationChannel(QUIET_CHANNEL)==null){
                NotificationChannel ch=new NotificationChannel(QUIET_CHANNEL,"Instaweather Info",NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Quiet info: rain stopped, forecast, update, moon");
                ch.setSound(null,null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }
    // Central duplicate gate (v3.60, duplicate prai sunno): every
    // path (local check, push, pending flush, listener) funnels
    // through notifyAlertSev. Identical title+body delivered
    // within 30 min never buzzes twice. Test alerts exempt so
    // repeated phone tests still sound.
    static final long DUPLICATE_WINDOW_MS=30*60*1000L;
    static String alertHash(String title,String body){
        String s=(title==null?"":title)+"\n"+(body==null?"":body);
        // Two independent hashes: length+hashCode alone let a
        // distinct alert collide and be suppressed as duplicate.
        long h2=1469598103934665603L;
        for(int i=0;i<s.length();i++){ h2^=s.charAt(i); h2*=1099511628211L; }
        return s.length()+":"+s.hashCode()+":"+h2;
    }
    // Identical text dedupes within the window when the
    // canonical id is the same or either side has none;
    // distinct non-empty ids (distinct calendar events,
    // repeats) are NOT duplicates. The hash itself is
    // text-only; the claimed id rides in the entry.
    static String alertHashFor(String title,String body,String canonicalId){
        return alertHash(title,body);
    }
    static boolean duplicateIdMatches(String claimedId,
            String incomingId){
        if(claimedId==null||claimedId.length()==0) return true;
        if(incomingId==null||incomingId.length()==0) return true;
        return claimedId.equals(incomingId);
    }
    static boolean duplicateSuppressed(String lastHash,long lastAt,
            String hash,long now){
        return hash!=null&&hash.equals(lastHash)&&lastAt>0
            &&now-lastAt>=0&&now-lastAt<DUPLICATE_WINDOW_MS;
    }
    static boolean isTestAlert(String title,String body){
        String s=((title==null?"":title)+" "+(body==null?"":body))
            .toLowerCase(java.util.Locale.US);
        return s.contains(" test")||s.startsWith("test ")||s.contains("test alert")||s.contains("emergency test");
    }
    // Entry format hash@ts#sev, written ONLY after confirmed
    // delivery (see notifyAlertSevInner). Legacy hash@ts entries
    // (claimed before delivery by old builds) count as sev1, so
    // a sev2/3 rise is never suppressed by a possibly-blocked
    // old claim. Suppression is severity-aware: an identical
    // alert already delivered at >= this severity suppresses;
    // a higher severity always bypasses and buzzes.
    static boolean notifyHashSeen(SharedPreferences pr,String hash,long now){
        return notifyHashSeen(pr,hash,now,1,null);
    }
    static boolean notifyHashSeen(SharedPreferences pr,String hash,long now,int sev){
        return notifyHashSeen(pr,hash,now,sev,null);
    }
    // Entry: textHash@ts#sev|encCanonicalId (legacy entries
    // may carry the id inside the hash segment: hash|id@ts).
    static boolean notifyHashSeen(SharedPreferences pr,String hash,
            long now,int sev,String canonicalId){
        for(String e:pr.getString("lastNotifyHashes","").split(";")){
            int at=e.lastIndexOf('@'); if(at<=0) continue;
            String hashSeg=e.substring(0,at);
            String claimedId="";
            int bar=hashSeg.indexOf('|');
            if(bar>=0){
                claimedId=hashSeg.substring(bar+1);
                hashSeg=hashSeg.substring(0,bar);
            }
            if(!hashSeg.equals(hash)) continue;
            try{
                String rest=e.substring(at+1);
                int hashMark=rest.indexOf('#');
                long ts=Long.parseLong(hashMark<0?rest
                    :rest.substring(0,hashMark));
                int seenSev=1;
                if(hashMark>=0){
                    String tail=rest.substring(hashMark+1);
                    int bar2=tail.indexOf('|');
                    if(bar2>=0){
                        claimedId=java.net.URLDecoder.decode(
                            tail.substring(bar2+1),"UTF-8");
                        tail=tail.substring(0,bar2);
                    }
                    seenSev=Integer.parseInt(tail);
                }
                if(seenSev>=sev&&now-ts>=0
                        &&now-ts<DUPLICATE_WINDOW_MS
                        &&duplicateIdMatches(claimedId,canonicalId))
                    return true;
            }catch(Exception ignored){}
        }
        // Legacy single slot: only suppresses sev1 (see above).
        return sev<=1&&duplicateSuppressed(
            pr.getString("lastNotifyHash",""),
            pr.getLong("lastNotifyAt",0),hash,now);
    }
    static void claimNotifyHash(SharedPreferences pr,String hash,long now){
        claimNotifyHash(pr,hash,now,1,null);
    }
    static void claimNotifyHash(SharedPreferences pr,String hash,long now,int sev){
        claimNotifyHash(pr,hash,now,sev,null);
    }
    static void claimNotifyHash(SharedPreferences pr,String hash,
            long now,int sev,String canonicalId){
        String encId="";
        try{ encId=canonicalId==null?""
            :java.net.URLEncoder.encode(canonicalId,"UTF-8"); }
        catch(Exception ignored){}
        StringBuilder sb=new StringBuilder(hash).append('@')
            .append(now).append('#').append(Math.max(1,sev));
        if(encId.length()>0) sb.append('|').append(encId);
        int kept=1;
        for(String e:pr.getString("lastNotifyHashes","").split(";")){
            int at=e.lastIndexOf('@');
            if(at<=0||kept>=12) continue;
            String hashSeg=e.substring(0,at);
            int bar=hashSeg.indexOf('|');
            String oldId=bar>=0?hashSeg.substring(bar+1):"";
            if(bar>=0) hashSeg=hashSeg.substring(0,bar);
            if(oldId.length()==0){
                String rest0=e.substring(at+1);
                int bar2=rest0.indexOf('|');
                if(bar2>=0) try{ oldId=java.net.URLDecoder
                    .decode(rest0.substring(bar2+1),"UTF-8"); }
                    catch(Exception ignored){}
            }
            // Drop only the same text+same/empty id entry;
            // a distinct-id identical-text entry stays.
            if(hashSeg.equals(hash)
                    &&duplicateIdMatches(oldId,canonicalId)
                    &&duplicateIdMatches(canonicalId,oldId))
                continue;
            try{
                String rest=e.substring(at+1);
                int hashMark=rest.indexOf('#');
                long ts=Long.parseLong(hashMark<0?rest
                    :rest.substring(0,hashMark));
                if(now-ts>=0&&now-ts<DUPLICATE_WINDOW_MS){sb.append(';').append(e);kept++;}
            }catch(Exception ignored){}
        }
        pr.edit().putString("lastNotifyHashes",sb.toString())
          .putString("lastNotifyHash",hash).putLong("lastNotifyAt",now).commit();
    }
    // v4.54 notification rules (Asif, 25 Dec): ONLY normal
    // weather changes collapse to the latest one; emergency
    // (sev3 / BMD warning) stays pinned first with a red dot
    // at the very start of the title; an emergency delivered
    // long after it happened keeps the red dot but sorts
    // below the latest. Calendar, moon and every other
    // notification are untouched by these rules.
    static final String RED_DOT="\uD83D\uDD34 ";
    static String plainTitle(String title){
        String t=title==null?"":title.trim();
        if(t.startsWith(RED_DOT.trim())) t=t.substring(RED_DOT.trim().length()).trim();
        return t;
    }

    // Step 1 typed alert identity. Hazard drives title/icon/
    // action/expiry; severity only drives sound/channel.
    static class AlertMeta{
        String hazard; long createdAt; long expiresAt;
        boolean nonNormal;
        // Raw source values for strict pending merge. Fallback
        // hazard/expiry in hazard/expiresAt must not replace an
        // older explicit value.
        String explicitHazard=""; long explicitExpiresAt=0;
        // Step 2: stable episode identity + UPDATE/CANCEL.
        String eventId=""; String action=""; String keysCsv="";
        String placeId=""; String prevAlertId="";
        String scopeKind="";
        // Step 3 guard union: keys+key+localKeys+type+
        // scopeKind, never narrowed by chooseKeys/merge.
        String guardCsv="";
        AlertMeta(String h,long c,long e){
            hazard=h;createdAt=c;expiresAt=e;
            explicitHazard=h==null?"":h;explicitExpiresAt=e;
        }
        AlertMeta(String h,long c,long e,boolean nn){
            hazard=h;createdAt=c;expiresAt=e;nonNormal=nn;
            explicitHazard=h==null?"":h;explicitExpiresAt=e;
        }
        AlertMeta explicit(String h,long e){
            explicitHazard=h==null?"":h;explicitExpiresAt=e;
            return this;
        }
        AlertMeta event(String ev,String act,String keys){
            eventId=ev==null?"":ev;
            action=act==null?"":act;
            keysCsv=keys==null?"":keys;
            return guard(keysCsv);
        }
        AlertMeta guard(String csv){
            guardCsv=guardUnionPure(guardCsv,csv,"","","");
            return this;
        }
        AlertMeta identity(String key,String localKeys,
                String type){
            return guard(guardUnionPure("",key,localKeys,
                type,""));
        }
        AlertMeta place(String pid){
            placeId=pid==null?"":pid; return this;
        }
        AlertMeta prev(String pid){
            prevAlertId=pid==null?"":pid; return this;
        }
        AlertMeta scope(String sk){
            scopeKind=sk==null?"":sk;
            return guard(scopeKind);
        }
    }
    static boolean nonNormalKeys(String keysCsv){
        if(keysCsv==null) return false;
        for(String part:keysCsv.toLowerCase(Locale.US).split("[,+]")){
            String k=part.trim();
            int colon=k.indexOf(':');
            if(colon>0) k=k.substring(0,colon);
            if(k.equals("bmd_cap")||k.startsWith("route_"))
                return true;
        }
        return false;
    }
    static String hazardForKey(String key,int sev,String text){
        String k=key==null?"":key.toLowerCase(Locale.US);
        String t=text==null?"":text.toLowerCase(Locale.US);
        if(k.equals("lightning")) return "lightning";
        if(k.equals("thunder")||k.equals("dual_thunder"))
            return sev>=3?"thunderstorm_now":"thunderstorm_coming";
        if(k.equals("rain_start")||k.equals("dual_rain_start"))
            return "rain_coming";
        if(k.equals("rain_now")) return "rain_started";
        if(k.equals("rain_stop")) return "rain_stopped";
        if(k.equals("heavy_rain")||k.equals("dual_heavy_rain"))
            return "heavy_rain";
        if(k.equals("temp_change"))
            return t.contains("risen")||t.contains("rising")
                ?"temp_rising":"temp_falling";
        if(k.equals("temp_swing"))
            return t.contains("rise")||t.contains("rising")
                ?"temp_rising_forecast":"temp_falling_forecast";
        if(k.equals("heat")) return "extreme_heat";
        if(k.equals("wind")) return "strong_wind";
        if(k.equals("fog")) return "fog_now";
        if(k.equals("fog_taf")) return "fog_forecast";
        if(k.equals("aqi")) return "bad_air";
        if(k.equals("route_departure")||k.equals("route_emergency")){
            return hazardFromText("",text);
        }
        if(k.equals("bmd_cap")) return "bmd_warning";
        if(k.equals("source_down")) return "source_problem";
        if(k.equals("source_ok")) return "source_back";
        if(k.equals("calendar_reminder")) return "reminder";
        if(k.equals("calendar_holiday")) return "holiday";
        if(k.contains("test")) return "test";
        return "";
    }

    static String hazardFromKeys(String keysCsv,int sev,String text){
        if(keysCsv==null||keysCsv.trim().length()==0) return "";
        String best=""; int bestUrgency=99;
        for(String part:keysCsv.split("[,+]")){
            String hz=hazardForKey(part.trim(),sev,text);
            int urg=hazardUrgency(hz);
            if(hz.length()>0&&urg<bestUrgency){
                best=hz; bestUrgency=urg;
            }
        }
        return best;
    }
    static boolean hasWord(String t,String regex){
        return java.util.regex.Pattern.compile(
            "\\b(?:"+regex+")\\b").matcher(t).find();
    }
    static String hazardFromText(String title,String body){
        String t=((title==null?"":title)+" "+(body==null?"":body))
            .toLowerCase(Locale.US);
        if(t.contains("new moon")) return "new_moon";
        if(t.contains("full moon")) return "full_moon";
        if(t.contains("lightning")) return "lightning";
        if(t.contains("heavy rain")) return "heavy_rain";
        if(t.contains("rain has stopped")||t.contains("rain stopped"))
            return "rain_stopped";
        if(t.contains("rain has started")||t.contains("rain started"))
            return "rain_started";
        if(t.contains("rain is coming")||t.contains("rain coming"))
            return "rain_coming";
        if(t.contains("thunderstorm may")||t.contains("thunderstorm coming"))
            return "thunderstorm_coming";
        if(t.contains("thunderstorm"))
            return "thunderstorm_now";
        if(t.contains("dense fog is forecast")||t.contains("fog forecast"))
            return "fog_forecast";
        if(t.contains("fog")) return "fog_now";
        if(t.contains("air is hazardous")||t.contains("air is very unhealthy")
                ||t.contains("air quality")||t.contains("bad air")
                ||t.contains("poor air")) return "bad_air";
        if(t.contains("extreme heat")||t.contains("heat suddenly")
                ||t.contains("heat wave")||t.contains("heatwave"))
            return "extreme_heat";
        if(t.contains("strong wind")||t.contains("stormy wind")
                ||hasWord(t,"wind|winds")) return "strong_wind";
        if(t.contains("temperature suddenly risen")
                ||t.contains("temperature rising")) return "temp_rising";
        if(t.contains("temperature will suddenly rise"))
            return "temp_rising_forecast";
        if(t.contains("temperature will suddenly drop"))
            return "temp_falling_forecast";
        if(t.contains("temperature")||hasWord(t,"cold"))
            return "temp_falling";
        if(t.contains("bmd warning")) return "bmd_warning";
        if(t.contains("source problem")||t.contains("server problem"))
            return "source_problem";
        if(t.contains("source back")||t.contains("server back"))
            return "source_back";
        if(t.contains("govt holiday")||t.contains("holiday"))
            return "holiday";
        if(t.contains("update available")) return "update";
        if(t.contains("reminder")||t.contains("calendar"))
            return "reminder";
        if(hasWord(t,"test|tests|testing")) return "test";
        if(hasWord(t,"rain|rainfall")) return "rain_coming";
        return "";
    }
    static long hazardExpiryMs(String hazard,int sev){
        String h=hazard==null?"":hazard;
        if(h.equals("lightning")) return 20*60*1000L;
        if(h.equals("thunderstorm_now")) return 45*60*1000L;
        if(h.equals("heavy_rain")||h.equals("rain_started"))
            return 60*60*1000L;
        if(h.equals("rain_stopped")||h.equals("source_back")
                ||h.equals("test")) return 30*60*1000L;
        if(h.equals("thunderstorm_coming")||h.equals("rain_coming")
                ||h.equals("fog_now")||h.equals("fog_forecast"))
            return 2*3600*1000L;
        if(h.equals("strong_wind")||h.equals("temp_falling")
                ||h.equals("temp_rising")) return 90*60*1000L;
        if(h.equals("extreme_heat")||h.equals("bad_air")
                ||h.equals("source_problem")
                ||h.equals("temp_falling_forecast")
                ||h.equals("temp_rising_forecast"))
            return 3*3600*1000L;
        if(h.equals("full_moon")||h.equals("new_moon"))
            return 6*3600*1000L;
        if(h.equals("update")) return 24*3600*1000L;
        if(h.equals("reminder")) return 60*60*1000L;
        return (sev>=3?6:sev==2?3:1)*3600*1000L;
    }
    static long holidayExpiryAt(long createdAt){
        try{
            Calendar c=Calendar.getInstance(
                java.util.TimeZone.getTimeZone("Asia/Dhaka"));
            c.setTimeInMillis(createdAt);
            c.set(Calendar.HOUR_OF_DAY,23);
            c.set(Calendar.MINUTE,59);
            c.set(Calendar.SECOND,59);
            c.set(Calendar.MILLISECOND,999);
            return c.getTimeInMillis();
        }catch(Exception e){return createdAt+12*3600*1000L;}
    }
    static AlertMeta resolveMeta(AlertMeta meta,String title,
            String body,int sev,long eventTs,String canonicalId){
        long now=System.currentTimeMillis();
        long created=meta!=null&&meta.createdAt>0?meta.createdAt
            :(eventTs>0?eventTs:now);
        if(created>now+5*60*1000L) created=now;
        String hazard=meta!=null&&meta.hazard!=null
            ?meta.hazard.trim().toLowerCase(Locale.US):"";
        if(hazard.length()==0&&canonicalId!=null){
            if(canonicalId.startsWith("calendar:")) hazard="reminder";
            else if(canonicalId.startsWith("moon:1")) hazard="full_moon";
            else if(canonicalId.startsWith("moon:2")) hazard="new_moon";
            else if(canonicalId.startsWith("control:"))
                hazard=hazardFromText(title,body);
        }
        if(hazard.length()==0) hazard=hazardFromText(title,body);
        long expires=meta!=null?meta.expiresAt:0;
        if(expires<=0){
            expires="holiday".equals(hazard)
                ?holidayExpiryAt(created)
                :created+hazardExpiryMs(hazard,sev);
        }
        boolean nonNormal=(meta!=null&&meta.nonNormal)
            ||"BMD warning".equals(plainTitle(title))
            ||"bmd_warning".equals(hazard);
        AlertMeta out=new AlertMeta(hazard,created,expires,nonNormal)
            .explicit(meta==null?"":meta.explicitHazard,
                meta==null?0:meta.explicitExpiresAt);
        if(meta!=null) out.event(meta.eventId,meta.action,
            meta.keysCsv).place(meta.placeId)
            .prev(meta.prevAlertId).scope(meta.scopeKind)
            .guard(meta.guardCsv);
        return out;
    }
    static String titleForHazard(String hazard,String fallback){
        String h=hazard==null?"":hazard;
        if(h.equals("lightning")) return "Lightning nearby";
        if(h.equals("thunderstorm_now")) return "Thunderstorm now";
        if(h.equals("thunderstorm_coming")) return "Thunderstorm coming";
        if(h.equals("heavy_rain")) return "Heavy rain";
        if(h.equals("rain_started")) return "Rain started";
        if(h.equals("rain_coming")) return "Rain coming";
        if(h.equals("rain_stopped")) return "Rain stopped";
        if(h.equals("fog_now")||h.equals("fog_forecast"))
            return "Dense fog";
        if(h.equals("strong_wind")) return "Strong wind";
        if(h.equals("extreme_heat")) return "Extreme heat";
        if(h.equals("bad_air")) return "Bad air";
        if(h.equals("temp_falling")||h.equals("temp_falling_forecast"))
            return "Temperature falling";
        if(h.equals("temp_rising")||h.equals("temp_rising_forecast"))
            return "Temperature rising";
        if(h.equals("bmd_warning")) return "BMD warning";
        if(h.equals("source_problem")) return "Weather source problem";
        if(h.equals("source_back")) return "Weather source back";
        if(h.equals("full_moon")) return "Full Moon tonight";
        if(h.equals("new_moon")) return "New Moon tonight";
        if(h.equals("update")) return "Instaweather update available";
        if(h.equals("holiday")) return fallback!=null
            &&fallback.length()>0?fallback:"Govt holiday";
        return fallback;
    }
    static boolean isNormalHazard(String hazard){
        String h=hazard==null?"":hazard;
        return h.equals("thunderstorm_coming")||h.equals("rain_coming")
            ||h.equals("rain_started")||h.equals("rain_stopped")
            ||h.equals("fog_now")||h.equals("fog_forecast")
            ||h.equals("strong_wind")||h.equals("extreme_heat")
            ||h.equals("bad_air")||h.startsWith("temp_")
            ||h.equals("dual_place");
    }
    static String stripDuplicateAdvice(String body,String hazard){
        String b=body==null?"":body;
        String[] drop={
            " Take an umbrella."," Roads may flood, move carefully.",
            " Drink water, avoid the sun."," Be careful on the road.",
            " Stay indoors if you can."," Wear a mask outside.",
            " A mask is a good idea outside.",
            " Stay indoors, away from open fields, trees and water.",
            " If you are outside, go to a safe place."};
        for(String d:drop) b=b.replace(d,"");
        return b.trim();
    }
    // Step 3 identity guards (pure): a derived hazard
    // (e.g. fog_now read from BMD text) must not hide the
    // official/calendar/control origin carried by the
    // canonical id, event id or bundle keys.
    static boolean idHasTokenPure(String id,String token){
        if(id==null) return false;
        for(String p:id.trim().toLowerCase(Locale.US)
                .split("[^a-z0-9]+"))
            if(p.equals(token)) return true;
        return false;
    }
    static java.util.List<String> keyTokensPure(
            String keysCsv){
        java.util.List<String> out=new ArrayList<String>();
        if(keysCsv==null) return out;
        for(String part:keysCsv.split("[,+]")){
            String k=part.trim().toLowerCase(Locale.US);
            int colon=k.indexOf(':');
            if(colon>0) k=k.substring(0,colon);
            if(k.length()>0) out.add(k);
        }
        return out;
    }
    static boolean bmdIdentityPure(String canonicalId,
            String eventId,String keysCsv){
        return idHasTokenPure(canonicalId,"bmd")
            ||idHasTokenPure(eventId,"bmd")
            ||idHasTokenPure(keysCsv,"bmd");
    }
    static boolean calendarControlIdPure(String canonicalId,
            String eventId){
        String[] tokens={"calendar","control","cal","calh"};
        for(String t:tokens)
            if(idHasTokenPure(canonicalId,t)
                    ||idHasTokenPure(eventId,t))
                return true;
        return false;
    }
    // Guard parity (pure): calendar/control/cal/calh,
    // holiday, reminder, test/testing, route, bmd, sim
    // and server_ok/server_down identities never go
    // quiet and are never copy-polished, whatever the
    // derived hazard says. Token-exact, so prefixed ids
    // (ev-calendar-1, push:bmd:1, cal:42, calh:1) and
    // suffixed keys (reminder_1, holiday_2027,
    // bmd_alert, a_test_b, control_*) all match, while
    // source_ok / rain_stop / temp_swing stay clean.
    static boolean guardTokenPure(String s){
        if(s==null) return false;
        String low=s.trim().toLowerCase(Locale.US);
        if(low.contains("server_ok")
                ||low.contains("server-ok")
                ||low.contains("server_down")
                ||low.contains("server-down"))
            return true;
        String[] tokens={"calendar","control","cal",
            "calh","holiday","reminder","test","testing",
            "route","bmd","sim"};
        for(String t:tokens)
            if(idHasTokenPure(low,t)) return true;
        return false;
    }
    static boolean guardIdentityPure(String canonicalId,
            String eventId,String keysCsv){
        return bmdIdentityPure(canonicalId,eventId,keysCsv)
            ||calendarControlIdPure(canonicalId,eventId)
            ||guardTokenPure(canonicalId)
            ||guardTokenPure(eventId)
            ||guardKeysPure(keysCsv);
    }
    // Keys that must never go quiet, whatever the hazard
    // says (same guard set as ids above).
    static boolean guardKeysPure(String keysCsv){
        if(guardTokenPure(keysCsv)) return true;
        for(String k:keyTokensPure(keysCsv))
            if(guardTokenPure(k)) return true;
        return false;
    }
    // Guard identity union (pure): every identity field
    // counts, a guard in key/localKeys/type/scopeKind
    // is not hidden by a clean keys value (chooseKeys
    // picks one; this unions all). Raw parts kept so
    // prefixed/suffixed tokens still match.
    static String guardUnionPure(String keys,String key,
            String localKeys,String type,String scopeKind){
        java.util.LinkedHashSet<String> out=
            new java.util.LinkedHashSet<String>();
        for(String part:new String[]{keys,key,localKeys,
                type,scopeKind})
            if(part!=null) for(String k:part.split("[,+\\s]+")){
                String t=k.trim();
                if(t.length()>0) out.add(t);
            }
        StringBuilder sb=new StringBuilder();
        for(String k:out){
            if(sb.length()>0) sb.append(",");
            sb.append(k);
        }
        return sb.toString();
    }
    static boolean guardIdentityPure(String canonicalId,
            String eventId,String keys,String key,
            String localKeys,String type,String scopeKind){
        return guardIdentityPure(canonicalId,eventId,
            guardUnionPure(keys,key,localKeys,type,
                scopeKind));
    }
    // Step 3 copy polish (pure, server parity): the title
    // already names the hazard and the action line already
    // gives the advice, so a body lead-in that only repeats
    // the hazard is dropped; the detail after it stays.
    // Only the real primary line (the line whose lead
    // belongs to the primary hazard, wherever it sits in
    // the bundle) is polished: secondary bundle lines
    // keep their hazard name and detail untouched, and
    // the place line survives wherever it sits.
    // Unknown text is untouched.
    // Hash-variant callers without identity use this form
    // only to enumerate owner hashes; the notify path
    // always passes the full identity below.
    // Lead table: {hazard, lead-in, replacement}. The
    // lead-in core ends at its period, so a missing space
    // after it ("Thunderstorm happening now.Visibility")
    // still polishes, and the replacement is re-joined
    // with a space. Null = no lead matched.
    static String applyLeadPure(String p,String hazard,
            boolean anyHazard){
        String[][] lead={
            {"thunderstorm_now",
             "Thunderstorm happening now.",""},
            {"thunderstorm_coming",
             "Thunderstorm may arrive within the next 2 hours.",
             "May arrive within the next 2 hours."},
            {"rain_coming","Rain is coming suddenly.",""},
            {"rain_started","Rain has started.",""},
            {"rain_stopped","Rain has stopped.",""},
            {"heavy_rain","Heavy rain falling.",""},
            {"extreme_heat","Extreme heat.",""},
            {"extreme_heat","Heat suddenly increased.",""},
            {"strong_wind","Stormy wind coming.",""},
            {"strong_wind","Strong wind suddenly.",""},
            {"fog_forecast",
             "Dense fog is forecast in the coming hours.",
             "Expected in the coming hours."},
            {"fog_now","Dense fog.",""},
            {"bad_air","Air is hazardous.",""},
            {"bad_air","Air is very unhealthy.",""},
            {"bad_air","Air quality turned unhealthy.",""},
            {"temp_rising",
             "Temperature suddenly risen.",""},
            {"temp_rising_forecast",
             "Temperature suddenly risen.",""},
            {"temp_falling",
             "Temperature suddenly dropped.",""},
            {"temp_falling_forecast",
             "Temperature suddenly dropped.",""}};
        for(String[] pair:lead){
            if(!anyHazard&&!pair[0].equals(hazard))
                continue;
            if(p.equals(pair[1])) return pair[2];
            if(p.startsWith(pair[1])){
                String rest=p.substring(
                    pair[1].length()).trim();
                if(pair[2].length()==0) return rest;
                return rest.length()==0?pair[2]
                    :pair[2]+" "+rest;
            }
        }
        return null;
    }
    static String polishBodyPure(String body,String hazard){
        return polishBodyPure(body,hazard,null,"","",false);
    }
    static String polishBodyPure(String body,String hazard,
            String canonicalId,String eventId,
            String keysCsv,boolean nonNormal){
        return polishBodyPure(body,hazard,canonicalId,
            eventId,keysCsv,nonNormal,"");
    }
    static String polishBodyPure(String body,String hazard,
            String canonicalId,String eventId,
            String keysCsv,boolean nonNormal,
            String guardCsv){
        // Official BMD text (bmd_cap/nonNormal/derived
        // hazard alike), Calendar/control/holiday/
        // reminder/test/route/sim/server identities
        // (id, event or keys) are never rewritten by
        // weather copy polish.
        String hz=hazard==null?"":hazard;
        if(nonNormal||hz.equals("bmd_warning")
                ||hz.equals("reminder")
                ||hz.equals("holiday")
                ||guardTokenPure(hz)
                ||guardIdentityPure(canonicalId,eventId,
                    keysCsv,"","",guardCsv,""))
            return body==null?"":body.trim();
        String b=body==null?"":body;
        // Bundle guard: title/action name only the primary
        // hazard, so only its line is polished, even when
        // it is not the first line. Secondary lines stay
        // exactly as written (hazard name and detail),
        // never polished away. No primary lead found in a
        // bundle = polish nothing (fail-safe).
        String[] lines=b.split("\n",-1);
        int alertLines=0; int firstAlert=-1; int primary=-1;
        for(int i=0;i<lines.length;i++){
            String t=lines[i].trim();
            // Place line is not an alert line, wherever
            // it sits (first, middle or last).
            if(t.length()>0&&!t.matches(
                    ".* - now -?[0-9]+(\\.[0-9]+)?°C,.*")){
                alertLines++;
                if(firstAlert<0) firstAlert=i;
                if(primary<0&&applyLeadPure(
                        stripDuplicateAdvice(t,hazard),
                        hz,false)!=null)
                    primary=i;
            }
        }
        if(alertLines<=1) primary=firstAlert;
        StringBuilder out=new StringBuilder();
        for(int i=0;i<lines.length;i++){
            String l=lines[i].trim();
            if(i==primary){
                String p0=stripDuplicateAdvice(l,hazard);
                String p=applyLeadPure(p0,hz,
                    alertLines<=1);
                if(p==null) p=p0;
                // Whole-line primary in a bundle stays:
                // dropping it would leave the bundle body
                // naming only the secondary hazard.
                if(p.length()==0&&alertLines>1) p=p0;
                l=p;
            }
            if(l.length()==0) continue;
            if(out.length()>0) out.append("\n");
            out.append(l);
        }
        return out.toString();
    }
    // Final body fallback (pure, every hazard): polish
    // may empty a lead-only body (e.g. bad_air sev1,
    // whose action line is empty). The posted body must
    // never be blank: keep the original text, else the
    // title. When an action line exists it fills the
    // display body, so an empty polished body stays.
    static String finalBodyPure(String polished,
            String original,String hazard,int sev,
            String title){
        String p=polished==null?"":polished.trim();
        if(p.length()>0) return polished;
        if(actionLineHazard(hazard,sev,p).length()>0)
            return p;
        String o=original==null?"":original.trim();
        if(o.length()>0) return o;
        String t=title==null?"":title.trim();
        return t.length()>0?t
            :titleForHazard(hazard,"Instaweather");
    }
    // Quiet/emergency/normal channel choice (pure wiring
    // for the notify ternary).
    static String channelForPure(boolean quiet,
            boolean emerg){
        return quiet?QUIET_CHANNEL
            :emerg?EMERGENCY_DIRECT_CHANNEL
            :DIRECT_CHANNEL;
    }
    // Step 3 silent decision (pure, server parity): only
    // exact sev1 info hazards go quiet. BMD official
    // (bmd_cap/nonNormal/derived hazard), calendar,
    // control, reminder/holiday/test/route keys, source
    // problem and Step 2 updates never go quiet; invalid
    // sev (0/-1) and unknown/old payloads keep buzzing
    // (fail-safe).
    static boolean quietInfoPure(String hazard,int sev,
            String canonicalId,String eventId,String action,
            String keysCsv,boolean nonNormal){
        return quietInfoPure(hazard,sev,canonicalId,eventId,
            action,keysCsv,nonNormal,"");
    }
    static boolean quietInfoPure(String hazard,int sev,
            String canonicalId,String eventId,String action,
            String keysCsv,boolean nonNormal,
            String guardCsv){
        if(sev!=1||nonNormal) return false;
        String h=hazard==null?"":hazard;
        if(!(h.equals("rain_stopped")
                ||h.equals("temp_falling_forecast")
                ||h.equals("temp_rising_forecast")
                ||h.equals("source_back")
                ||h.equals("update")
                ||h.equals("full_moon")
                ||h.equals("new_moon"))) return false;
        // Guard parity: BMD/calendar/control/cal/calh/
        // holiday/reminder/test/route/sim/server_ok/
        // server_down identity in id, event or keys
        // never goes quiet.
        if(guardIdentityPure(canonicalId,eventId,keysCsv,
                "","",guardCsv,""))
            return false;
        // Step 2 update/cancel actions never go quiet,
        // case-insensitively.
        String a=action==null?""
            :action.trim().toLowerCase(Locale.US);
        if(a.startsWith("update")||a.startsWith("cancel")
                ||a.startsWith("all_clear")
                ||a.startsWith("all-clear"))
            return false;
        return true;
    }
    static boolean isNormalWeather(String title,int sev){
        if(sev>=3) return false;
        String t=plainTitle(title);
        if("BMD warning".equals(t)) return false;
        return "Weather suddenly changed".equals(t)
            ||isNormalHazard(hazardFromText(t,""));
    }
    static boolean isNormalWeather(String title,int sev,String hazard){
        return isNormalWeather(title,sev,hazard,false);
    }
    static boolean isNormalWeather(String title,int sev,
            String hazard,boolean nonNormal){
        if(sev>=3||nonNormal||"bmd_warning".equals(hazard))
            return false;
        return isNormalHazard(hazard)
            ||isNormalWeather(title,sev);
    }
    static boolean isNormalWeather(String title,int sev,
            String hazard,String keysCsv){
        return isNormalWeather(title,sev,hazard,
            nonNormalKeys(keysCsv));
    }
    static boolean isEmergencyNotif(String title,int sev){
        String t=plainTitle(title);
        return sev>=3||"BMD warning".equals(t);
    }
    static boolean emergencyOld(long eventTs,long now){
        return eventTs>0&&now-eventTs>2*3600*1000L;
    }
    static String displayTitle(String title,int sev){
        if(!isEmergencyNotif(title,sev)) return title;
        String t=plainTitle(title);
        return RED_DOT+(t.length()>0?t:"Emergency");
    }
    static void applySyntheticDeleteProbe(Context ctx,
            Notification.Builder b,String canonicalId,int id,
            String title,long nowMs){
        if(canonicalId==null||!canonicalId.startsWith(
                "control:synthetic-weather:")) return;
        Intent di=new Intent(ctx,AlarmReceiver.class);
        di.setAction("com.asif.abohawa.RETENTION_DELETE");
        di.setData(Uri.parse("abohawa://delete/"
            +Uri.encode(canonicalId)));
        di.putExtra("retention_tag",canonicalId);
        di.putExtra("retention_id",id);
        di.putExtra("retention_title",title);
        di.putExtra("retention_at",nowMs);
        b.setDeleteIntent(PendingIntent.getBroadcast(ctx,
            id+90000,di,PendingIntent.FLAG_UPDATE_CURRENT
            |PendingIntent.FLAG_IMMUTABLE));
    }

    // ---- Step 2: UPDATE / CANCEL / all-clear ----
    // Stable episode identity is eventId. The tray slot
    // (tag=alertId, nid) of the first post is remembered in
    // prefs "activeEvents" so an UPDATE replaces that exact
    // notification in place and a CANCEL removes it (plus
    // any tray-track copy under a later alertId). A cancel
    // also tombstones the eventId ("cancelledEvents") so a
    // late repush / pending copy can never resurrect it.
    static boolean isCancellableHazard(String hazard){
        String h=hazard==null?"":hazard;
        return h.equals("lightning")
            ||h.equals("thunderstorm_now")
            ||h.equals("thunderstorm_coming")
            ||h.equals("heavy_rain")||h.equals("rain_started")
            ||h.equals("rain_coming")||h.equals("fog_now")
            ||h.equals("fog_forecast")||h.equals("strong_wind")
            ||h.equals("extreme_heat")||h.equals("bad_air")
            ||h.equals("bmd_warning");
    }
    // Pure decision: given the active episode and the keys
    // still dangerous now, should it cancel / update / stay?
    // Returns "cancel", "update" or "" (stay). Two clear
    // checks in a row are required before cancel (flap
    // guard); severity change while danger remains = update.
    static String step2Decision(String[] activeKeys,int activeSev,
            java.util.Set<String> dangerKeys,int dangerSev,
            int clearStreak){
        boolean any=false; boolean checkable=false;
        if(activeKeys!=null) for(String k:activeKeys){
            String key=k==null?"":k.trim();
            if(key.length()==0) continue;
            if(key.startsWith("temp_")||key.equals("rain_stop")
                    ||key.equals("route_departure")) continue;
            checkable=true;
            if(dangerKeys!=null&&dangerKeys.contains(key))
                any=true;
        }
        if(!checkable) return "";
        if(!any) return clearStreak>=2?"cancel":"";
        if(dangerSev>0&&dangerSev!=activeSev) return "update";
        return "";
    }
    // Source-fail guard: a checkable key whose source did
    // not answer is unknown, never "danger gone".
    static boolean step2UnknownBlocks(String[] activeKeys,
            java.util.Set<String> dangerKeys,
            java.util.Set<String> unknownKeys){
        if(activeKeys==null||unknownKeys==null) return false;
        for(String k:activeKeys){
            String key=k==null?"":k.trim();
            if(key.length()==0||key.startsWith("temp_")
                    ||key.equals("rain_stop")
                    ||key.equals("route_departure")
                    ||key.equals("bmd_cap")) continue;
            if(unknownKeys.contains(key)
                    &&(dangerKeys==null
                        ||!dangerKeys.contains(key)))
                return true;
        }
        return false;
    }
    // Local sweep may only judge episodes from this place:
    // local-first (placeId empty) only. Server dual/route/
    // primary episodes are server-swept; judging a Dhaka
    // episode by Munshiganj weather wrongly cancelled it.
    static boolean step2LocalScope(String eventId,
            String placeId){
        // Any recorded placeId = server episode (primary
        // included), server-swept. Only placeId-empty
        // local-first episodes are judged locally.
        return placeId==null||placeId.length()==0;
    }
    // Overlap supersede: a covering copy may only drop a
    // local slot at/below its own sev. A sev3 local slot
    // under a sev2 server copy stays (escalation kept).
    static boolean step2OverlapDropPure(int localSev,
            int coveringSev){
        return localSev<=coveringSev;
    }
    // Cancel isolation: a dual-place cancel must never
    // remove the local (primary) copy of the same danger.
    // Local-first episodes carry no placeId, so the server
    // scope kind decides: primary (and legacy cancels with
    // no scope) may remove it; route/BMD only when the
    // overlapping key is route/BMD-owned; dual never.
    static boolean step2CancelLocalAllowed(
            String cancelPlaceId,String scopeKind,
            String localPlaceId,String overlapKeysCsv){
        String lp=localPlaceId==null?"":localPlaceId;
        if(lp.length()>0)
            return lp.equals(cancelPlaceId==null
                ?"":cancelPlaceId);
        String sk=scopeKind==null?"":scopeKind;
        if(sk.equals("primary")) return true;
        // Legacy cancel with no scope AND no place: old
        // primary behaviour. Unknown place, no scope:
        // isolation wins, local copy stays for local sweep.
        if(sk.length()==0)
            return cancelPlaceId==null
                ||cancelPlaceId.length()==0;
        if(overlapKeysCsv!=null)
            for(String k:overlapKeysCsv.split("[,+]")){
                String key=k.trim();
                if(sk.equals("route")
                        &&key.startsWith("route_"))
                    return true;
                if(sk.equals("bmd")
                        &&key.equals("bmd_cap"))
                    return true;
            }
        return false;
    }
    // Update with no active slot (first alert missed /
    // data cleared) is a fresh alert for the user: buzz
    // by severity, never forced silent. De-escalation
    // against a known slot stays silent.
    static String step2UpdateAction(boolean hasActive,
            int activeSev,int sev){
        return step2UpdateAction(hasActive,activeSev,sev,
            false);
    }
    // No slot but this danger already buzzed locally / in
    // the tray: post the update silently, never buzz twice
    // for one danger.
    static String step2UpdateAction(boolean hasActive,
            int activeSev,int sev,boolean alreadyBuzzed){
        if(!hasActive)
            return sev>=2&&!alreadyBuzzed
                ?"update":"update-silent";
        return sev>activeSev?"update":"update-silent";
    }
    // AQI known only fresh, or from a fallback at most
    // 60 min old; a dead AQI source is unknown, never
    // "air clear" (bad_air must not cancel on it).
    static boolean step2AqiKnown(boolean fresh,int aqi,
            long aqiAt,long now){
        if(aqi<0) return false;
        if(fresh) return true;
        return aqiAt>0&&now-aqiAt<=60*60*1000L;
    }
    // TAF answered only when a real raw TAF with a
    // validity window came back; empty/invalid body is
    // unknown, never "fog gone".
    static boolean tafResponseOk(String json){
        return tafResponseOk(json,System.currentTimeMillis());
    }
    // Stale TAF (validity already ended) is unknown, never
    // "fog gone": only a validity window covering now (or
    // starting within 12h) counts as answered.
    static boolean tafResponseOk(String json,long now){
        String raw=extractRawTaf(json);
        if(raw==null||raw.trim().length()==0) return false;
        for(String t:raw.trim().split("\\s+"))
            if(t.matches("[0-9]{4}/[0-9]{4}")){
                long from=tafDayHourMs(
                    Integer.parseInt(t.substring(0,2)),
                    Integer.parseInt(t.substring(2,4)),now);
                long to=tafDayHourMs(
                    Integer.parseInt(t.substring(5,7)),
                    Integer.parseInt(t.substring(7,9)),now);
                if(to<=from) to+=24L*3600*1000;
                return to>now&&from<=now+12L*3600*1000;
            }
        return false;
    }
    // Tombstone floor: a cancel near episode expiry must
    // still block a late copy for the full pending life
    // (6h). Local-first ids are reused next episode, so
    // they keep the caller's until (no floor).
    static long tombstoneUntilPure(String eventId,
            long tombstoneUntil,long now){
        if(eventId!=null&&eventId.startsWith("local:"))
            return tombstoneUntil>0?tombstoneUntil
                :now+6L*3600*1000;
        return Math.max(tombstoneUntil,
            now+6L*3600*1000);
    }
    // Silent update on a blocked channel: never sound,
    // terminal (nothing to retry-buzz).
    static boolean step2SilentBlocked(String action,
            boolean blocked){
        return blocked&&"update-silent".equals(action);
    }
    // Fog known only when a measured visibility answered
    // (3rd element) or fog itself was measured. Sky-only
    // votes with no visibility are unknown.
    static boolean fogKnownPure(double[] ms,double[] extra){
        return (ms!=null&&ms.length>2&&ms[2]==1)
            ||(extra!=null&&extra.length>2&&extra[2]==1)
            ||(ms!=null&&ms.length>1&&ms[1]==1)
            ||(extra!=null&&extra.length>1&&extra[1]==1);
    }
    // Rain known when any auxiliary rain source answered
    // beside the main model; all dead = degraded, unknown.
    static boolean rainKnownPure(boolean blend,
            boolean minutely,boolean rainbow){
        return blend||minutely||rainbow;
    }
    // An empty current object is NOT an answered check:
    // defaults (code 3, precip 0) read as "danger gone"
    // and cancelled live episodes. Time+code+precip must
    // all be present.
    static boolean currentAnsweredPure(boolean hasTime,
            boolean hasCode,boolean hasPrecip){
        return hasTime&&hasCode&&hasPrecip;
    }
    // Route known only when EVERY point answered: one
    // failed point is unknown danger there, never clear.
    static boolean routeKnownPure(int points,int answered){
        return points>0&&answered>=points;
    }
    // BMD visibility votes/known only while fresh (<=2h):
    // a 3-4h-old reading neither proves fog now nor
    // proves fog gone now.
    static boolean bmdVisFreshPure(double visM,long visAt,
            long now){
        return visM>=0&&obsFreshPure(visAt,now,
            2*3600*1000L);
    }
    // Observation age guard: stale or future-dated
    // readings neither vote fog nor prove fog gone.
    static boolean obsFreshPure(long at,long now,
            long maxAgeMs){
        return at>0&&now-at<=maxAgeMs
            &&at<=now+5*60*1000L;
    }
    // Cached fog-known must expire with the visibility
    // behind it: a BMD-only reading already near the
    // 2h limit must not serve fog-known from the
    // 10-minute vote cache past that limit (stale
    // visibility cancelling a live fog episode).
    static boolean fogKnownCachePure(boolean fogKnown,
            boolean otherVisKnown,long bmdVisAt,long now){
        if(!fogKnown) return false;
        if(otherVisKnown) return true;
        return bmdVisAt>0&&now-bmdVisAt
            <=2*3600*1000L-10*60*1000L;
    }

    // ---- Batch1 weighted fog/sky evidence (mirrored in JS) ----
    // Evidence row 10 cols {kind,distKm,obsMs,visM,phenom,
    // cloudPct,visObsMs,phenomObsMs,cloudObsMs}: cols 6-8
    // are the per-field report times; a 6-col row ages
    // every field by obsMs. kind 0 METAR,1 BMD,
    // 2 WeatherAPI,3 OpenWeather,4 Google; phenom 2 exact
    // FG,1 partial (MI/BC/PR/VC),0 none,-1 non-fog HZ/FU.
    // local {spreadC,rh,modelVisM,modelCloudPct,
    // modelFogCode}. Returns {state,score,skyCode,visM,
    // visSource}: state 3 confirmed,2 likely,1 possible,
    // 0 unknown,-1 clear; visSource 2 station,1 api,
    // 0 model,-1 none.
    static double fogAgeFactor(double kind,double obsAtMs,long now){
        if(!(obsAtMs>0)||Double.isNaN(obsAtMs)
                ||Double.isInfinite(obsAtMs)) return 0;
        double ageMin=(now-obsAtMs)/60000.0;
        if(ageMin<-5) return 0; // future-dated >5 min: no vote
        if(kind==1) return ageMin<=90?1:ageMin<=180?0.5:0;
        return ageMin<=45?1:ageMin<=75?0.5:0;
    }
    static double fogBaseWeight(double kind,double distKm){
        if(kind<=1){
            if(!(distKm>=0)||Double.isNaN(distKm)
                    ||Double.isInfinite(distKm)) return 0;
            if(distKm<=10) return 4;
            if(distKm<=25) return 2.5;
            if(distKm<=45) return 1.2;
            return 0;
        }
        return 1.5;
    }
    static double[] fogSkyPure(double[][] ev,double[] local,
            long now,int prevSkyCode){
        double spread=local!=null&&local.length>0?local[0]:Double.NaN;
        double rh=local!=null&&local.length>1?local[1]:-1;
        double modelVis=local!=null&&local.length>2?local[2]:-1;
        double modelCloud=local!=null&&local.length>3?local[3]:-1;
        double modelFog=local!=null&&local.length>4?local[4]:0;
        double stationFog=0,stationClear=0,apiFog=0,apiClear=0;
        double cloudSum=0,cloudW=0;
        boolean nearExactFog=false;
        // Canonical visibility candidates: freshest first
        // (age factor), then nearest station / newest API.
        double bestStVis=-1,bestStAge=-1,bestStDist=0,bestStObs=0;
        double bestStKind=99;
        double bestApiVis=-1,bestApiAge=-1,bestApiObs=0;
        double bestApiKind=99;
        if(ev!=null) for(double[] r:ev){
            if(r==null||r.length<6) continue;
            double kind=r[0];
            if(Double.isNaN(kind)||Double.isInfinite(kind)
                    ||kind<0||kind>4) continue;
            boolean station=kind<=1;
            double dist=r[1],obs=r[2],cloud=r[5];
            double baseW=fogBaseWeight(kind,dist);
            // Per-field age: vis/phenom/cloud each age by
            // their own report time (cols 6-8, default
            // obsMs on a 6-col row). An old BMD fog
            // description beside a fresh visibility must
            // not vote fresh, and a fresh fog description
            // must not be cancelled by an old clear
            // visibility (or the reverse).
            double visObs=r.length>6?r[6]:obs;
            double phenomObs=r.length>7?r[7]:obs;
            double cloudObs=r.length>8?r[8]:obs;
            double visAge=fogAgeFactor(kind,visObs,now);
            double phenomAge=fogAgeFactor(kind,phenomObs,now);
            double cloudAge=fogAgeFactor(kind,cloudObs,now);
            // NaN visibility is a broken reading, not
            // "missing" (-1): neither fog nor clear
            // credit, never canonical visibility.
            boolean visNaN=Double.isNaN(r[3]);
            double vis=!visNaN&&!Double.isInfinite(r[3])?r[3]:-1;
            double phenom=Double.isNaN(r[4])
                    ||Double.isInfinite(r[4])?0:r[4];
            double fogDelta=0,clearDelta=0;
            if(!visNaN&&baseW>0){
                if(phenom==2){
                    // Description alone 0.7, measured
                    // <1000 m full; a dead visibility
                    // field cannot kill a fresh
                    // description, a fresh >=1000 m
                    // measurement overrides it (clearDelta
                    // below).
                    fogDelta=baseW*Math.max(0.7*phenomAge,
                        vis>=0&&vis<1000
                            ?Math.min(phenomAge,visAge):0);
                    // Contradiction (fog desc vs >=1000 m
                    // vis): the fresher field wins by RAW
                    // report time, not bucketed age factor
                    // (BMD bucket is 90 min wide: an 80-min
                    // clear vis and a 5-min fog desc share
                    // factor 1.0, and the old clear must
                    // not kill the new fog). Equal times:
                    // measured vis wins. A dead/future
                    // vis field (visAge 0) never kills.
                    if(vis>=1000&&visAge>0
                            &&visObs>=phenomObs)
                        fogDelta=0;
                }else if(phenom==1&&vis>=0&&vis<1000)
                    fogDelta=0.35*baseW
                        *Math.min(phenomAge,visAge);
                else if(phenom==0&&station&&vis>=0&&vis<1000)
                    fogDelta=0.5*baseW*visAge;
                if(vis>=1500) clearDelta=-baseW*visAge;
                else if(vis>=1000)
                    clearDelta=-0.3*baseW*visAge;
                if(phenom==2&&vis>=1000&&phenomAge>0
                        &&phenomObs>visObs)
                    clearDelta=0;
                else if(phenom==-1&&vis>=0&&vis<1000)
                    clearDelta=-0.5*baseW
                        *Math.min(phenomAge,visAge);
            }
            // A clear visibility superseded by a newer
            // exact-fog description on the same row is
            // not current truth: it must not become the
            // canonical visibility ("5.0 km / Dense fog")
            // beside the fog state it no longer supports.
            // Another row / API / model may still supply
            // the displayed visibility. Mirrors JS.
            boolean visSuperseded=phenom==2&&vis>=1000
                &&phenomAge>0&&phenomObs>visObs;
            if(station){
                stationFog+=fogDelta;
                stationClear+=clearDelta;
                if(dist>=0&&dist<=25&&phenom==2
                        &&fogDelta>0) nearExactFog=true;
                if(!visSuperseded&&!visNaN&&vis>=0&&visAge>0
                        &&!Double.isNaN(dist)
                        &&!Double.isInfinite(dist)
                        &&dist>=0&&dist<=45){
                    // Deterministic tie-break (evidence
                    // order must not decide): freshest,
                    // nearest, newest, then LOWEST vis
                    // (conservative), then lowest kind.
                    if(bestStAge<0||visAge>bestStAge
                            ||(visAge==bestStAge
                                &&(dist<bestStDist
                                    ||(dist==bestStDist
                                        &&(visObs>bestStObs
                                            ||(visObs==bestStObs
                                                &&(vis<bestStVis
                                                    ||(vis==bestStVis
                                                        &&kind<bestStKind)))))))){
                        bestStVis=vis; bestStAge=visAge;
                        bestStDist=dist; bestStObs=visObs;
                        bestStKind=kind;
                    }
                }
            }else{
                if(fogDelta>0) apiFog+=fogDelta;
                apiClear+=clearDelta;
                if(!visSuperseded&&!visNaN&&vis>=0&&visAge>0){
                    if(bestApiAge<0||visAge>bestApiAge
                            ||(visAge==bestApiAge
                                &&(visObs>bestApiObs
                                    ||(visObs==bestApiObs
                                        &&(vis<bestApiVis
                                            ||(vis==bestApiVis
                                                &&kind<bestApiKind)))))){
                        bestApiVis=vis; bestApiAge=visAge;
                        bestApiObs=visObs; bestApiKind=kind;
                    }
                }
            }
            // Borrowed cloud (nearest cloud station
            // filling a fog/vis pick with no cloud)
            // carries its OWN distance in col 9: weight
            // by the cloud station's distance, never
            // the pick's, exactly as cloudObs ages it
            // by the cloud report time. A far pick
            // (baseW 0) must not kill a near borrowed
            // cloud, nor a near pick inflate a far one.
            double cloudDist=r.length>9?r[9]:dist;
            double cloudBaseW=station
                ?fogBaseWeight(kind,cloudDist):baseW;
            if(!Double.isNaN(cloud)&&!Double.isInfinite(cloud)
                    &&cloud>=0&&cloudBaseW>0&&cloudAge>0){
                double w=cloudBaseW*cloudAge;
                cloudSum+=Math.min(100,cloud)*w;
                cloudW+=w;
            }
        }
        double fogEvidence=stationFog+Math.min(apiFog,1.5);
        // API contradiction never erases station fog: API
        // clear votes only count when no station fog
        // evidence exists.
        double score=fogEvidence+stationClear
            +(stationFog>0?0:Math.max(apiClear,-1.5));
        if(fogEvidence>0){
            double localScore=0;
            if(!Double.isNaN(spread)&&!Double.isInfinite(spread))
                localScore+=spread<=1?2.5:spread<=2?1.5
                    :spread<=3?0.5:0;
            if(modelVis>=0)
                localScore+=modelVis<1000?1
                    :modelVis<2000?0.5:0;
            if(modelFog!=0&&!Double.isNaN(modelFog))
                localScore+=0.5;
            score+=Math.min(localScore,2.5);
        }
        // Soft veto: dry air + clear model vis, no near
        // exact station fog: at most POSSIBLE, never
        // LIKELY.
        if(!Double.isNaN(spread)&&!Double.isInfinite(spread)
                &&spread>4&&!Double.isNaN(rh)
                &&!Double.isInfinite(rh)&&rh>=0&&rh<80
                &&modelVis>5000&&!nearExactFog)
            score=Math.min(score,1.4);
        int state=score>=4?3:score>=2.5?2:score>=1?1
            :score<=-2?-1:0;
        // API-only fog is at most LIKELY (2), never
        // CONFIRMED: only a station can confirm fog (and
        // raise the alert).
        if(stationFog<=0&&state>2) state=2;
        if(!Double.isNaN(modelCloud)
                &&!Double.isInfinite(modelCloud)
                &&modelCloud>=0){
            cloudSum+=Math.min(100,modelCloud)*3;
            cloudW+=3;
        }
        double sky=-1;
        if(cloudW>0){
            double pct=cloudSum/cloudW;
            double[] up={15,40,75},down={10,32,65};
            if(prevSkyCode>=0&&prevSkyCode<=3){
                int s=prevSkyCode;
                while(s<3&&pct>=up[s]) s++;
                while(s>0&&pct<down[s-1]) s--;
                sky=s;
            }else sky=pct<15?0:pct<40?1:pct<75?2:3;
        }
        double visM,visSource;
        if(bestStAge>=0){ visM=bestStVis; visSource=2; }
        else if(bestApiAge>=0){ visM=bestApiVis; visSource=1; }
        else if(modelVis>=0&&!Double.isNaN(modelVis)
                &&!Double.isInfinite(modelVis)){
            visM=modelVis; visSource=0;
        }else{ visM=-1; visSource=-1; }
        return new double[]{state,score,sky,visM,visSource};
    }
    // Fog alert re-trigger guard (pure, mirrors JS
    // fogAlertDuePure): confirmed fog alerts once per
    // episode. A dip to likely/possible/unknown (2/1/0)
    // inside the same episode (alert already fired
    // within 6 h) must not alert again; only a clear
    // (-1, which also erases alert_fog), an alert older
    // than 6 h, or a first confirmation alerts.
    // prevFogState -99 = unknown (fall back to
    // prevCode 45 = was confirmed).
    static boolean fogAlertDuePure(boolean fogNow,
            boolean hasPrev,int prevFogState,int prevCode,
            long fogAlertAt,long now){
        if(!fogNow) return false;
        if(!hasPrev) return true;
        int prevState=prevFogState!=-99?prevFogState
            :(prevCode==45||prevCode==48)?3:0;
        if(prevState==3) return false;
        if(prevState>=0&&fogAlertAt>0
                &&now-fogAlertAt<6L*3600*1000
                &&now-fogAlertAt>=-5L*60*1000) return false;
        return true;
    }
    // Fog baseline store state (pure, server
    // fogBaselinePure parity): confirmed fog stores 3
    // only when delivered/held fresh, alerted within
    // 6 h, server-suppressed, or continuously evaluated
    // (last fog evaluation <=45 min ago). A long
    // fog-evaluation gap (rain checks refresh lastCheck
    // but not lastFogEvalAt) stores likely (2) so the
    // next recent check alerts once instead of prev=3
    // blocking forever.
    static int fogStoreStatePure(int fogState,
            int prevFogState,long lastFogEvalAt,
            boolean fogInFresh,boolean alertedRecently,
            boolean serverSuppressed,long now){
        if(fogState!=3) return fogState;
        boolean fogRecent=lastFogEvalAt>0
            &&now-lastFogEvalAt<=45L*60*1000
            &&now-lastFogEvalAt>=-5L*60*1000;
        if(prevFogState==3&&fogRecent) return 3;
        if(fogInFresh||alertedRecently||serverSuppressed)
            return 3;
        return 2;
    }
    // Held/deferred fog re-due (pure): the baseline stores
    // lastFogState=3 when a sev2 fog alert is only HELD
    // (screen off + sound off) or deferred, so prev=3 alone
    // must not burn the guard forever. fogHeldAt is stamped
    // at that hold; a later confirmed delivery burns
    // alert_fog (flush) or serverAlert_fog (server) at/after
    // the hold and blocks re-due for the episode. Only when
    // the held entry is gone/expired (no live queued fog
    // copy) and the sev2 hold window (3 h) has passed does
    // continuing confirmed fog alert again, once per hold.
    static boolean fogHeldReduePure(boolean fogNow,
            int prevFogState,long fogAlertAt,long serverFogAt,
            long fogHeldAt,boolean liveQueuedFog,long now){
        return fogNow&&prevFogState==3&&fogHeldAt>0
            &&now-fogHeldAt>=3L*3600*1000
            &&fogAlertAt<fogHeldAt&&serverFogAt<fogHeldAt
            &&!liveQueuedFog;
    }
    // Fog alert creation gate (pure): due or held-re-due,
    // but never while a live queued fog copy is still
    // waiting. A 3 -> 2 -> 3 dip makes fogAlertDuePure
    // due again while the first sev2 copy is still held;
    // creating a second alert then buzzes twice (once
    // now, once when the held entry flushes). The held
    // copy is the episode's alert; re-due only fires
    // after it expires undelivered (fogHeldReduePure).
    static boolean fogAlertCreatePure(boolean fogNow,
            boolean hasPrev,int prevFogState,int prevCode,
            long fogAlertAt,long serverFogAt,long fogHeldAt,
            boolean liveQueuedFog,long now){
        if(!fogNow||liveQueuedFog) return false;
        return fogAlertDuePure(fogNow,hasPrev,prevFogState,
                prevCode,fogAlertAt,now)
            ||fogHeldReduePure(fogNow,prevFogState,
                fogAlertAt,serverFogAt,fogHeldAt,
                liveQueuedFog,now);
    }
    // Live (non-expired) queued local copy carrying the fog
    // key: a held/deferred entry still waiting must not be
    // duplicated by the re-due above. Entries stay in prefs
    // until delivery is confirmed, so in-flight copies count.
    static boolean liveQueuedFog(SharedPreferences pr,long now){
        try{
            JSONArray arr=new JSONArray(
                pr.getString("localPending","[]"));
            for(int i=0;i<arr.length();i++){
                JSONObject q=arr.optJSONObject(i);
                if(q==null
                        ||PendingAlerts.pendingExpiredEntry(q,now))
                    continue;
                // Cancel/update entries are not a live fog
                // alert copy; counting them blocked a real
                // new fog alert.
                String action=q.optString("action","")
                    .trim().toLowerCase(Locale.ENGLISH);
                if(action.startsWith("update")
                        ||isCancelActionPure(action))
                    continue;
                // Full queue identity union (old payloads
                // may carry only key/type/hazard), any
                // separator/case.
                String keys=PendingAlerts.entryGuardCsv(q)
                    +","+q.optString("hazard","");
                for(String tok:keys.toLowerCase(
                        Locale.ENGLISH).split("[,+\\s]+")){
                    String k=tok.trim();
                    if(k.equals("fog")||k.startsWith("fog:")
                            ||k.equals("fog_now")
                            ||k.startsWith("fog_now:"))
                        return true;
                }
            }
        }catch(Exception ignored){}
        return false;
    }
    // METAR wxString exact-token phenom: FG/FZFG=2,
    // MIFG/BCFG/PRFG/VCFG=1, HZ/FU (no FG)=-1, else 0.
    // Case-insensitive (lowercase wxString still counts);
    // substrings never match (BR/FZRA/CAVOK stay 0).
    static int metarPhenom(String wx){
        if(wx==null) return 0;
        int out=0;
        for(String tok:wx.trim().split("\\s+")){
            String t=tok.toUpperCase(Locale.ENGLISH);
            while(t.startsWith("+")||t.startsWith("-"))
                t=t.substring(1);
            if(t.equals("FG")||t.equals("FZFG")) return 2;
            if(t.equals("MIFG")||t.equals("BCFG")
                    ||t.equals("PRFG")||t.equals("VCFG"))
                out=Math.max(out,1);
            else if((t.equals("HZ")||t.equals("FU"))&&out==0)
                out=-1;
        }
        return out;
    }
    static double metarCloudPct(String cover){
        if(cover==null) return -1;
        String c=cover.toUpperCase(Locale.ENGLISH);
        if(c.equals("CLR")||c.equals("SKC")
                ||c.equals("NSC")||c.equals("CAVOK")) return 0;
        if(c.equals("FEW")) return 25;
        if(c.equals("SCT")) return 50;
        if(c.equals("BKN")) return 75;
        if(c.equals("OVC")||c.equals("VV")) return 100;
        return -1;
    }
    // Highest layer wins across cover + clouds[] array:
    // a SCT cover beside an OVC layer must not understate
    // cloudiness, and CAVOK-only reports still answer 0.
    static double metarCloudPct(String cover,JSONArray clouds){
        double out=metarCloudPct(cover);
        if(clouds!=null) for(int i=0;i<clouds.length();i++){
            JSONObject layer=clouds.optJSONObject(i);
            if(layer!=null) out=Math.max(out,
                metarCloudPct(layer.optString("cover","")));
        }
        return out;
    }
    // METAR visib (statute miles) -> metres, -1 unknown.
    // The JSON value is a number OR a string like "10+"
    // (more than 10 SM): optDouble("10+") fell back to
    // -1 and a clear station lost its clear vote. Also
    // parses fractions ("1/2", "1 1/2") exactly.
    static double metarVisibM(Object v){
        double miles=-1;
        if(v instanceof Number){
            miles=((Number)v).doubleValue();
        }else if(v instanceof String){
            String s=((String)v).trim();
            // Strict METAR visibility shapes only, JS
            // mirror identical: integer/decimal, integer+
            // ("10+"), one proper fraction ("1/2"), or
            // one mixed number ("1 1/2"). Anything else
            // ("1 1 1/2", "1/2 1/2", "1 3/2", "3/2",
            // "1.5/2", "1/2+", "1e2") is malformed -1,
            // never silently summed into a clear vote.
            try{
                if(s.matches("[0-9]+\\+"))
                    miles=Double.parseDouble(
                        s.substring(0,s.length()-1));
                else if(s.matches("[0-9]+(\\.[0-9]+)?"))
                    miles=Double.parseDouble(s);
                else if(s.matches("[0-9]+/[0-9]+")){
                    String[] ab=s.split("/",-1);
                    double num=Double.parseDouble(ab[0]);
                    double den=Double.parseDouble(ab[1]);
                    if(den==0||num>den) return -1;
                    miles=num/den;
                }else if(s.matches("[0-9]+ [0-9]+/[0-9]+")){
                    String[] p=s.split(" ",-1);
                    String[] ab=p[1].split("/",-1);
                    double num=Double.parseDouble(ab[0]);
                    double den=Double.parseDouble(ab[1]);
                    if(den==0||num>=den) return -1;
                    miles=Double.parseDouble(p[0])+num/den;
                }else return -1;
            }catch(Exception e){ return -1; }
        }
        if(Double.isNaN(miles)||Double.isInfinite(miles)
                ||miles<0) return -1;
        return miles*1609.34;
    }
    // RFC3339 (Google currentTime) -> epoch ms, 0 on
    // failure. java.time (minSdk 26) first: Instant.parse
    // takes Z/fractional seconds, OffsetDateTime takes
    // +06:00 offsets; SimpleDateFormat stays as a safe
    // fallback for odd shapes, never throwing out.
    static long parseRfc3339Ms(String str){
        if(str==null) return 0;
        String s=str.trim();
        if(s.length()==0) return 0;
        try{
            return java.time.Instant.parse(s).toEpochMilli();
        }catch(Exception e){}
        try{
            return java.time.OffsetDateTime.parse(s)
                .toInstant().toEpochMilli();
        }catch(Exception e){}
        String[] pats={"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX"};
        for(String pat:pats){
            try{
                SimpleDateFormat f=new SimpleDateFormat(pat,
                    Locale.ENGLISH);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                f.setLenient(false);
                return f.parse(s).getTime();
            }catch(Exception e){}
        }
        return 0;
    }
    // UPDATE recognition: update / update-silent /
    // update_silent all are episode updates.
    static boolean isUpdateActionPure(String action){
        if(action==null) return false;
        String a=action.trim().toLowerCase(Locale.US);
        return a.equals("update")
            ||a.startsWith("update-")
            ||a.startsWith("update_");
    }
    // CANCEL recognition: cancel / all_clear / all-clear.
    // A queued cancel is never supersede-dropped.
    static boolean isCancelActionPure(String action){
        if(action==null) return false;
        String a=action.trim().toLowerCase(Locale.US);
        return a.equals("cancel")||a.equals("all_clear")
            ||a.equals("all-clear");
    }
    // Queue merge action: at equal sev a buzzing update
    // is never overwritten by an incoming update-silent
    // (buzz lost); a cancel always wins over an update;
    // a sev upgrade un-silences. Lower-sev arrival never
    // changes the queued action.
    static String mergeActionPure(String oldAction,
            String newAction,int oldSev,int newSev){
        String o=oldAction==null?"":oldAction;
        String n=newAction==null?"":newAction;
        if(isCancelActionPure(n)) return n;
        if(isCancelActionPure(o)&&newSev<=oldSev) return o;
        if(newSev>oldSev)
            return isUpdateActionPure(o)
                ||isUpdateActionPure(n)?"update"
                :(n.length()>0?n:o);
        if(newSev<oldSev) return o.length()>0?o:n;
        if(o.equals("update")||n.equals("update"))
            return "update";
        return n.length()>0?n:o;
    }
    // Local tombstone reuse: a fresh check that STARTED
    // after the cancel instant is a new episode; its
    // merged held copy must refresh past the tombstone
    // or flush drops it. An old copy re-stored (check
    // started at/before cancel) never refreshes.
    static boolean tombstoneReuseRefreshPure(
            long oldEntryAt,long cancelledAt,
            long incomingCreatedAt){
        return cancelledAt>0&&oldEntryAt<=cancelledAt
            &&incomingCreatedAt>cancelledAt;
    }
    // Deferred owner variants for one queued entry: the
    // notify path hashes hazard-title + advice-stripped
    // body, the queue stores the original title/body.
    // Owner matching must try every variant or a cancel
    // stops a hash nobody deferred under.
    static java.util.List<String> deferredOwnerVariants(
            String title,String body,String hazard){
        java.util.List<String> out=
            new ArrayList<String>();
        String t=title==null?"":title;
        String b=body==null?"":body;
        String stripped=stripDuplicateAdvice(b,hazard);
        // Step 3: notify now hashes the polished body.
        String polished=polishBodyPure(b,hazard);
        String hzTitle=titleForHazard(hazard,t);
        String[] hashes={
            alertHash(t,b),alertHash(t,stripped),
            alertHash(hzTitle,stripped),
            alertHash(hzTitle,polished),
            alertHash(t,polished),
            alertHash(hzTitle,b)};
        for(String h:hashes)
            if(!out.contains(h)) out.add(h);
        return out;
    }
    // Tray adopt merge: severity never goes down.
    static int adoptSevPure(int existingSev,int traySev){
        return Math.max(existingSev,traySev);
    }
    // Tray adopt hazard fallback from bundle keys.
    static String adoptHazardPure(String hazard,
            String keysCsv,int sev){
        String h=hazard==null?""
            :hazard.trim().toLowerCase(Locale.US);
        if(isCancellableHazard(h)) return h;
        String fromKeys=hazardFromKeys(keysCsv,sev,"");
        return fromKeys.length()>0?fromKeys:h;
    }
    static final int TOMBSTONE_CAP=256;
    // Tombstone block decision. Server ids: absolute
    // until expiry. Local ids are reused next episode,
    // so only copies at/before the cancel instant block;
    // a genuinely new local episode after it must buzz.
    // Legacy local tombstone (no cancel instant) blocks
    // until its expiry, as before.
    static boolean tombstoneBlocksPure(String eventId,
            long until,long cancelledAt,long entryAt,
            long now){
        if(eventId==null||eventId.length()==0) return false;
        if(until<=now) return false;
        if(!eventId.startsWith("local:")) return true;
        if(cancelledAt<=0||entryAt<=0) return true;
        return entryAt<=cancelledAt;
    }
    static JSONObject activeEventsJson(Context ctx){
        try{ return new JSONObject(p(ctx).getString(
            "activeEvents","{}")); }
        catch(Exception e){ return new JSONObject(); }
    }
    static synchronized void recordActiveEvent(Context ctx,
            String eventId,String tag,int nid,int sev,
            String hazard,String keysCsv,long expiresAt,
            String placeId){
        recordActiveEvent(ctx,eventId,tag,nid,sev,hazard,
            keysCsv,expiresAt,placeId,"","");
    }
    // owner = DirectSound owner of this slot (hash for a
    // local post, alertId for a server post); extraTag =
    // another tray tag this episode used (tray copy).
    // Both unions survive merges so cancel/update can
    // stop every deferred sound and remove every tray.
    static synchronized void recordActiveEvent(Context ctx,
            String eventId,String tag,int nid,int sev,
            String hazard,String keysCsv,long expiresAt,
            String placeId,String owner,String extraTag){
        if(eventId==null||eventId.length()==0) return;
        // Cancelled server episode never resurrects a
        // slot; a new local episode (id reused) after the
        // cancel instant records normally.
        if(eventCancelledForEntry(ctx,eventId,
                System.currentTimeMillis())) return;
        try{
            JSONObject all=activeEventsJson(ctx);
            long now=System.currentTimeMillis();
            // Prune expired episodes, cap 32.
            java.util.Iterator<String> it=all.keys();
            java.util.List<String> drop=new ArrayList<String>();
            while(it.hasNext()){
                String k=it.next();
                JSONObject o=all.optJSONObject(k);
                if(o==null||o.optLong("expiresAt",0)<=now)
                    drop.add(k);
            }
            for(String k:drop) all.remove(k);
            JSONObject prev=all.optJSONObject(eventId);
            JSONObject o=new JSONObject();
            o.put("tag",tag==null?"":tag); o.put("nid",nid);
            o.put("sev",sev); o.put("hazard",
                hazard==null?"":hazard);
            o.put("keys",keysCsv==null||keysCsv.length()==0
                ?(prev==null?"":prev.optString("keys",""))
                :keysCsv);
            o.put("placeId",placeId==null
                    ||placeId.length()==0
                ?(prev==null?"":prev.optString("placeId",""))
                :placeId);
            o.put("clear",0);
            // Remember every tray tag this episode ever used
            // (tray-track copies) so cancel/update removes
            // them all, not only the latest slot.
            JSONArray tags=new JSONArray();
            java.util.Set<String> seenTag=
                new java.util.HashSet<String>();
            if(prev!=null){
                String pt=prev.optString("tag","");
                if(pt.length()>0&&seenTag.add(pt)) tags.put(pt);
                JSONArray old=prev.optJSONArray("tags");
                if(old!=null) for(int i=0;i<old.length();i++){
                    String t=old.optString(i,"");
                    if(t.length()>0&&seenTag.add(t))
                        tags.put(t);
                }
            }
            if(tag!=null&&tag.length()>0&&seenTag.add(tag))
                tags.put(tag);
            if(extraTag!=null&&extraTag.length()>0
                    &&seenTag.add(extraTag))
                tags.put(extraTag);
            while(tags.length()>8) tags.remove(0);
            o.put("tags",tags);
            JSONArray owners=new JSONArray();
            java.util.Set<String> seenOwner=
                new java.util.HashSet<String>();
            if(prev!=null){
                String po=prev.optString("owner","");
                if(po.length()>0&&seenOwner.add(po))
                    owners.put(po);
                JSONArray oldO=prev.optJSONArray("owners");
                if(oldO!=null)
                    for(int i=0;i<oldO.length();i++){
                        String t=oldO.optString(i,"");
                        if(t.length()>0&&seenOwner.add(t))
                            owners.put(t);
                    }
            }
            if(owner!=null&&owner.length()>0
                    &&seenOwner.add(owner))
                owners.put(owner);
            if(tag!=null&&tag.length()>0
                    &&seenOwner.add(tag))
                owners.put(tag);
            if(extraTag!=null&&extraTag.length()>0
                    &&seenOwner.add(extraTag))
                owners.put(extraTag);
            while(owners.length()>8) owners.remove(0);
            o.put("owners",owners);
            o.put("owner",owner!=null&&owner.length()>0
                ?owner:(prev==null?""
                    :prev.optString("owner","")));
            o.put("expiresAt",expiresAt); o.put("at",now);
            all.put(eventId,o);
            while(all.length()>32){
                String oldest=null; long oldestAt=Long.MAX_VALUE;
                java.util.Iterator<String> it2=all.keys();
                while(it2.hasNext()){
                    String k=it2.next();
                    if(k.equals(eventId)) continue;
                    long at=all.optJSONObject(k)==null?0
                        :all.optJSONObject(k).optLong("at",0);
                    if(at<oldestAt){ oldestAt=at; oldest=k; }
                }
                if(oldest==null) break;
                all.remove(oldest);
            }
            p(ctx).edit().putString("activeEvents",
                all.toString()).commit();
        }catch(Exception ignored){}
    }
    static synchronized JSONObject activeEvent(Context ctx,
            String eventId){
        if(eventId==null||eventId.length()==0) return null;
        JSONObject o=activeEventsJson(ctx)
            .optJSONObject(eventId);
        if(o==null) return null;
        if(o.optLong("expiresAt",0)<=System.currentTimeMillis())
            return null;
        return o;
    }
    // Tombstone value: {u:until,a:cancelledAt}; legacy
    // plain long = until with unknown cancel instant.
    static long tombstoneUntilOf(Object v){
        if(v instanceof JSONObject)
            return ((JSONObject)v).optLong("u",0);
        if(v instanceof Number)
            return ((Number)v).longValue();
        return 0;
    }
    static long tombstoneAtOf(Object v){
        if(v instanceof JSONObject)
            return ((JSONObject)v).optLong("a",0);
        return 0;
    }
    static boolean eventCancelled(Context ctx,String eventId){
        return eventCancelledForEntry(ctx,eventId,0);
    }
    static boolean eventCancelledForEntry(Context ctx,
            String eventId,long entryAt){
        if(eventId==null||eventId.length()==0) return false;
        try{
            JSONObject all=new JSONObject(p(ctx).getString(
                "cancelledEvents","{}"));
            Object v=all.opt(eventId);
            return tombstoneBlocksPure(eventId,
                tombstoneUntilOf(v),tombstoneAtOf(v),
                entryAt,System.currentTimeMillis());
        }catch(Exception e){ return false; }
    }
    // Cancel instant of a live tombstone, 0 when none.
    static long cancelledAtOf(Context ctx,String eventId){
        if(eventId==null||eventId.length()==0) return 0;
        try{
            JSONObject all=new JSONObject(p(ctx).getString(
                "cancelledEvents","{}"));
            Object v=all.opt(eventId);
            if(tombstoneUntilOf(v)
                    <=System.currentTimeMillis()) return 0;
            return tombstoneAtOf(v);
        }catch(Exception e){ return 0; }
    }
    // Write/refresh one tombstone. Prune expired, cap
    // TOMBSTONE_CAP evicting soonest-expiring first (a
    // small cap evicted still-valid tombstones and a
    // late copy resurrected the cancelled episode).
    static synchronized void tombstoneEvent(Context ctx,
            String eventId,long tombstoneUntil){
        if(eventId==null||eventId.length()==0) return;
        try{
            long now=System.currentTimeMillis();
            JSONObject tomb;
            try{ tomb=new JSONObject(p(ctx).getString(
                "cancelledEvents","{}")); }
            catch(Exception e){ tomb=new JSONObject(); }
            long until=tombstoneUntilPure(eventId,
                tombstoneUntil,now);
            Object prev=tomb.opt(eventId);
            if(tombstoneUntilOf(prev)>until)
                until=tombstoneUntilOf(prev);
            JSONObject rec=new JSONObject();
            rec.put("u",until); rec.put("a",now);
            tomb.put(eventId,rec);
            java.util.Iterator<String> it=tomb.keys();
            java.util.List<String> drop=
                new ArrayList<String>();
            while(it.hasNext()){
                String k=it.next();
                if(tombstoneUntilOf(tomb.opt(k))<=now)
                    drop.add(k);
            }
            for(String k:drop) tomb.remove(k);
            while(tomb.length()>TOMBSTONE_CAP){
                String oldest=null;
                long oldestUntil=Long.MAX_VALUE;
                java.util.Iterator<String> it2=tomb.keys();
                while(it2.hasNext()){
                    String k=it2.next();
                    if(k.equals(eventId)) continue;
                    long u=tombstoneUntilOf(tomb.opt(k));
                    if(u<oldestUntil){
                        oldestUntil=u; oldest=k;
                    }
                }
                if(oldest==null) break;
                tomb.remove(oldest);
            }
            p(ctx).edit().putString("cancelledEvents",
                tomb.toString()).commit();
        }catch(Exception ignored){}
    }
    // Stop every sound owner an active record knows
    // (owner/owners/tag/tags + queued-copy owners for
    // legacy records): a cancelled/superseded slot must
    // never buzz deferred after its tray left.
    // Every sound owner one active record knows.
    static java.util.Set<String> slotOwners(JSONObject o){
        java.util.Set<String> owners=
            new java.util.HashSet<String>();
        if(o!=null){
            String ow=o.optString("owner","");
            if(ow.length()>0) owners.add(ow);
            JSONArray owArr=o.optJSONArray("owners");
            if(owArr!=null) for(int i=0;i<owArr.length();i++){
                String t=owArr.optString(i,"");
                if(t.length()>0) owners.add(t);
            }
            String tag=o.optString("tag","");
            if(tag.length()>0) owners.add(tag);
            JSONArray tags=o.optJSONArray("tags");
            if(tags!=null) for(int i=0;i<tags.length();i++){
                String t=tags.optString(i,"");
                if(t.length()>0) owners.add(t);
            }
        }
        return owners;
    }
    static void stopSlotSounds(Context ctx,String eventId,
            JSONObject o){
        stopSlotSounds(ctx,eventId,o,99);
    }
    // Sev-capped: queued copies above sevCap keep their
    // deferred sound (escalation under a covering copy).
    static void stopSlotSounds(Context ctx,String eventId,
            JSONObject o,int sevCap){
        java.util.Set<String> owners=slotOwners(o);
        try{
            for(String q:PendingAlerts
                    .queuedOwnersForEventCapped(
                        ctx,eventId,sevCap))
                owners.add(q);
        }catch(Exception ignored){}
        for(String ow:owners)
            try{ DirectSound.stopIfOwnerCapped(ow,sevCap); }
            catch(Exception ignored){}
    }
    // Merge extra sound owners into an existing active
    // slot (silent update removed the local record but
    // its deferred buzz survives as the episode buzz;
    // a later CANCEL must still find and stop it).
    static synchronized void mergeSlotOwners(Context ctx,
            String eventId,java.util.Collection<String> extra){
        if(eventId==null||eventId.length()==0
                ||extra==null||extra.isEmpty()) return;
        try{
            JSONObject all=activeEventsJson(ctx);
            JSONObject o=all.optJSONObject(eventId);
            if(o==null) return;
            java.util.Set<String> seen=
                new java.util.HashSet<String>();
            JSONArray owners=new JSONArray();
            JSONArray old=o.optJSONArray("owners");
            if(old!=null) for(int i=0;i<old.length();i++){
                String t=old.optString(i,"");
                if(t.length()>0&&seen.add(t)) owners.put(t);
            }
            String ow=o.optString("owner","");
            if(ow.length()>0&&seen.add(ow)) owners.put(ow);
            for(String t:extra)
                if(t!=null&&t.length()>0&&seen.add(t))
                    owners.put(t);
            while(owners.length()>8) owners.remove(0);
            o.put("owners",owners);
            all.put(eventId,o);
            p(ctx).edit().putString("activeEvents",
                all.toString()).commit();
        }catch(Exception ignored){}
    }
    // Tray-first: the system tray copy (tag=alertId, nid
    // unknown) buzzed before any data copy. Record that
    // slot so a later UPDATE replaces it (silent unless
    // escalation) and CANCEL removes it; drop the local-
    // first duplicate tray of the same danger.
    static synchronized void adoptTraySlot(Context ctx,
            String eventId,String alertId,int sev,
            String hazard,String keysCsv,long expiresAt,
            String placeId,String scopeKind){
        if(eventId==null||eventId.length()==0
                ||alertId==null||alertId.length()==0) return;
        if(eventCancelled(ctx,eventId)) return;
        // Hazard fallback from bundle keys; an unknown
        // hazard with known keys still records (cancel by
        // eventId must find the tray slot).
        String hz=adoptHazardPure(hazard,keysCsv,sev);
        long now=System.currentTimeMillis();
        long exp=expiresAt>now?expiresAt
            :now+hazardExpiryMs(hz,sev);
        JSONObject active=activeEvent(ctx,eventId);
        // Unknown hazard + no keys: no NEW slot, but an
        // existing record still merges sev/tag -- a sev3
        // tray buzz leaving record sev2 made the next
        // sev3 update buzz again.
        if(active==null&&!isCancellableHazard(hz)
                &&(keysCsv==null||keysCsv.trim().length()==0))
            return;
        if(active==null){
            recordActiveEvent(ctx,eventId,alertId,0,sev,
                hz,keysCsv,exp,placeId,alertId,alertId);
        }else{
            // Merge, never keep stale sev/tag: a tray
            // escalation raises the recorded sev and the
            // tray tag joins tags, or a later update
            // buzzes again / cancel misses the tray copy.
            String aTag=active.optString("tag","");
            int aNid=active.optInt("nid",0);
            boolean ownSlot=aTag.length()>0&&aNid!=0;
            recordActiveEvent(ctx,eventId,
                ownSlot?aTag:alertId,ownSlot?aNid:0,
                adoptSevPure(active.optInt("sev",0),sev),
                isCancellableHazard(hz)?hz
                    :active.optString("hazard",""),
                keysCsv!=null&&keysCsv.length()>0
                    ?keysCsv:active.optString("keys",""),
                Math.max(exp,active.optLong("expiresAt",0)),
                placeId!=null&&placeId.length()>0
                    ?placeId:active.optString("placeId",""),
                alertId,alertId);
        }
        cancelLocalOverlapSlots(ctx,keysCsv,placeId,
            scopeKind,null,0,sev);
    }
    // Cancel local-first tray slots overlapping keysCsv
    // (scope-isolated), removing their active records.
    // keepTag/keepId spares the slot just posted. The
    // local deferred/playing sound stops, the local
    // episode tombstones (in-flight copy cannot buzz
    // after), and queued local copies at/below the
    // covering sev drop: tray-only cancel left a
    // deferred buzz + a queued re-buzz (double buzz).
    static synchronized void cancelLocalOverlapSlots(
            Context ctx,String keysCsv,String placeId,
            String scopeKind,String keepTag,int keepId){
        cancelLocalOverlapSlots(ctx,keysCsv,placeId,
            scopeKind,keepTag,keepId,99);
    }
    static synchronized void cancelLocalOverlapSlots(
            Context ctx,String keysCsv,String placeId,
            String scopeKind,String keepTag,int keepId,
            int coveringSev){
        cancelLocalOverlapSlots(ctx,keysCsv,placeId,
            scopeKind,keepTag,keepId,coveringSev,true);
    }
    // dropSoundQueue=false: tray merge only (silent
    // update); held/deferred local buzz survives, no
    // tombstone, queued copy stays. Returns the local
    // sound owners that survive, so the caller merges
    // them into the server slot (later CANCEL stops
    // the deferred buzz). dropSoundQueue=true returns
    // empty: owners were stopped here.
    static synchronized java.util.List<String>
            cancelLocalOverlapSlots(
            Context ctx,String keysCsv,String placeId,
            String scopeKind,String keepTag,int keepId,
            int coveringSev,boolean dropSoundQueue){
        java.util.List<String> preserved=
            new ArrayList<String>();
        if(keysCsv==null||keysCsv.length()==0)
            return preserved;
        try{
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            java.util.Set<String> want=
                new java.util.HashSet<String>();
            for(String k:keysCsv.split("[,+]"))
                if(k.trim().length()>0) want.add(k.trim());
            JSONObject all=activeEventsJson(ctx);
            java.util.Iterator<String> it=all.keys();
            java.util.List<String> drop=
                new ArrayList<String>();
            java.util.List<JSONObject> dropRecs=
                new ArrayList<JSONObject>();
            while(it.hasNext()){
                String id2=it.next();
                if(!id2.startsWith("local:")) continue;
                JSONObject lo=all.optJSONObject(id2);
                if(lo==null) continue;
                StringBuilder overlap=
                    new StringBuilder();
                for(String k:lo.optString("keys","")
                        .split("[,+]"))
                    if(want.contains(k.trim())){
                        if(overlap.length()>0)
                            overlap.append(",");
                        overlap.append(k.trim());
                    }
                if(overlap.length()==0
                        ||!step2CancelLocalAllowed(placeId,
                            scopeKind,
                            lo.optString("placeId",""),
                            overlap.toString())) continue;
                if(!step2OverlapDropPure(
                        lo.optInt("sev",1),coveringSev))
                    continue;
                drop.add(id2); dropRecs.add(lo);
                if(nm==null) continue;
                String tag=lo.optString("tag","");
                int nid=lo.optInt("nid",0);
                if(tag.length()>0&&nid!=0
                        &&!(tag.equals(keepTag)
                            &&nid==keepId)){
                    invalidateRetentionSlot(tag,nid);
                    nm.cancel(tag,nid);
                }else if(tag.length()==0&&nid!=0
                        &&nid!=keepId){
                    invalidateRetentionSlot(null,nid);
                    nm.cancel(nid);
                }
                JSONArray lt=lo.optJSONArray("tags");
                if(lt!=null) for(int i=0;i<lt.length();i++){
                    String t=lt.optString(i,"");
                    if(t.length()>0&&nid!=0
                            &&!(t.equals(keepTag)
                                &&nid==keepId)){
                        invalidateRetentionSlot(t,nid);
                        nm.cancel(t,nid);
                    }
                }
            }
            if(!drop.isEmpty()){
                for(String id2:drop) all.remove(id2);
                p(ctx).edit().putString("activeEvents",
                    all.toString()).commit();
            }
            if(!dropSoundQueue){
                // Silent merge: local record/tray gone,
                // deferred buzz survives -- hand its
                // owners to the server slot.
                for(JSONObject lo:dropRecs)
                    for(String ow:slotOwners(lo))
                        if(!preserved.contains(ow))
                            preserved.add(ow);
                for(String ow:PendingAlerts
                        .queuedLocalOverlapOwners(ctx,keysCsv,
                            placeId,scopeKind,coveringSev,
                            false,0))
                    if(!preserved.contains(ow))
                        preserved.add(ow);
                return preserved;
            }
            long cancelAt=System.currentTimeMillis();
            for(int i=0;i<drop.size();i++){
                String id2=drop.get(i);
                JSONObject lo=dropRecs.get(i);
                stopSlotSounds(ctx,id2,lo,coveringSev);
                // A queued higher-sev copy survives the
                // sev-capped drop below; a tombstone
                // would silently drop it at flush
                // (entryTime <= cancelledAt), losing
                // the escalation. Lower tray/copy only.
                if(!PendingAlerts.hasQueuedHigherSev(
                        ctx,id2,coveringSev))
                    tombstoneEvent(ctx,id2,
                        lo.optLong("expiresAt",0));
                PendingAlerts.removePendingByEventBefore(
                    ctx,id2,cancelAt,coveringSev);
            }
            // Held local copy with NO active record
            // (screen-off hold, never posted): the tray
            // duplicate left but this queued copy would
            // still buzz at flush -- drop + stop it too.
            for(String ow:PendingAlerts
                    .queuedLocalOverlapOwners(ctx,keysCsv,
                        placeId,scopeKind,coveringSev,true,
                        cancelAt))
                try{ DirectSound.stopIfOwnerCapped(
                        ow,coveringSev); }
                catch(Exception ignored){}
        }catch(Exception ignored){}
        return preserved;
    }
    // Tray cancel for one episode: own post + tray-track
    // copies (tag = any alertId recorded for the event),
    // watchdog invalidated first so it never reposts.
    // Returns true when a slot was known/cancelled.
    static synchronized boolean cancelEventTray(Context ctx,
            String eventId,String extraTag,long tombstoneUntil){
        return cancelEventTray(ctx,eventId,extraTag,
            tombstoneUntil,"","","");
    }
    static synchronized boolean cancelEventTray(Context ctx,
            String eventId,String extraTag,long tombstoneUntil,
            String keysCsv){
        return cancelEventTray(ctx,eventId,extraTag,
            tombstoneUntil,keysCsv,"","");
    }
    static synchronized boolean cancelEventTray(Context ctx,
            String eventId,String extraTag,long tombstoneUntil,
            String keysCsv,String placeId,String scopeKind){
        boolean known=false;
        try{
            NotificationManager nm=(NotificationManager)
                ctx.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            JSONObject all=activeEventsJson(ctx);
            JSONObject o=eventId==null?null
                :all.optJSONObject(eventId);
            java.util.List<String[]> slots=
                new ArrayList<String[]>();
            if(o!=null){
                known=true;
                slots.add(new String[]{o.optString("tag",""),
                    String.valueOf(o.optInt("nid",0))});
                JSONArray tags=o.optJSONArray("tags");
                if(tags!=null) for(int i=0;i<tags.length();i++)
                    slots.add(new String[]{
                        tags.optString(i,""),
                        String.valueOf(o.optInt("nid",0))});
                all.remove(eventId);
            }
            if(extraTag!=null&&extraTag.length()>0)
                slots.add(new String[]{extraTag,"0"});
            java.util.List<String> localDropIds=
                new ArrayList<String>();
            java.util.List<JSONObject> localDropRecsAll=
                new ArrayList<JSONObject>();
            // Local-first copy of the same danger (local:
            // eventId, overlapping keys) must leave too:
            // a server cancel alone never matched it.
            if(keysCsv!=null&&keysCsv.length()>0){
                java.util.Set<String> want=
                    new java.util.HashSet<String>();
                for(String k:keysCsv.split("[,+]"))
                    if(k.trim().length()>0) want.add(k.trim());
                java.util.Iterator<String> lit=all.keys();
                java.util.List<String> localDrop=
                    new ArrayList<String>();
                java.util.List<JSONObject> localDropRecs=
                    new ArrayList<JSONObject>();
                while(lit.hasNext()){
                    String id2=lit.next();
                    if(!id2.startsWith("local:")) continue;
                    JSONObject lo=all.optJSONObject(id2);
                    if(lo==null) continue;
                    StringBuilder overlapKeys=
                        new StringBuilder();
                    for(String k:lo.optString("keys","")
                            .split("[,+]"))
                        if(want.contains(k.trim())){
                            if(overlapKeys.length()>0)
                                overlapKeys.append(",");
                            overlapKeys.append(k.trim());
                        }
                    boolean overlap=overlapKeys.length()>0
                        &&step2CancelLocalAllowed(placeId,
                            scopeKind,
                            lo.optString("placeId",""),
                            overlapKeys.toString());
                    if(overlap){
                        known=true; localDrop.add(id2);
                        localDropRecs.add(lo);
                        slots.add(new String[]{
                            lo.optString("tag",""),
                            String.valueOf(lo.optInt("nid",0))});
                        JSONArray lt=lo.optJSONArray("tags");
                        if(lt!=null) for(int i=0;i<lt.length();i++)
                            slots.add(new String[]{
                                lt.optString(i,""),
                                String.valueOf(
                                    lo.optInt("nid",0))});
                    }
                }
                for(String id2:localDrop) all.remove(id2);
                localDropIds.addAll(localDrop);
                localDropRecsAll.addAll(localDropRecs);
            }
            // Silence deferred/playing sounds FIRST (main
            // slot owners incl. nid-only local hash owner,
            // extra tag, local-overlap owners): tray-only
            // cancel left a deferred buzz after all-clear.
            long cancelAt=System.currentTimeMillis();
            stopSlotSounds(ctx,eventId,o);
            if(extraTag!=null&&extraTag.length()>0)
                try{ DirectSound.stopIfOwner(extraTag); }
                catch(Exception ignored){}
            for(int i=0;i<localDropIds.size();i++)
                stopSlotSounds(ctx,localDropIds.get(i),
                    localDropRecsAll.get(i));
            if(nm!=null){
                // Also sweep active tray by stored extras:
                // a tray-track copy carries no eventId extra,
                // but its tag is an alertId of this event.
                if(Build.VERSION.SDK_INT>=23){
                    try{
                        for(android.service.notification
                                .StatusBarNotification sbn:
                                nm.getActiveNotifications()){
                            if(sbn==null) continue;
                            String ev=sbn.getNotification()
                                .extras.getString("eventId","");
                            if(eventId!=null
                                    &&eventId.equals(ev)){
                                known=true;
                                invalidateRetentionSlot(
                                    sbn.getTag(),sbn.getId());
                                nm.cancel(sbn.getTag(),
                                    sbn.getId());
                            }
                        }
                    }catch(Exception ignored){}
                }
                for(String[] slot:slots){
                    String tag=slot[0];
                    int nid=0;
                    try{ nid=Integer.parseInt(slot[1]); }
                    catch(Exception ignored){}
                    // Cancel also silences a deferred /
                    // playing sound of this episode: no
                    // stale buzz after all-clear.
                    if(tag!=null&&tag.length()>0)
                        try{ DirectSound.stopIfOwner(tag); }
                        catch(Exception ignored){}
                    if((tag==null||tag.length()==0)
                            &&nid!=0){
                        // Local-first slot: nid only.
                        invalidateRetentionSlot(null,nid);
                        nm.cancel(nid);
                    }else if(tag!=null&&tag.length()>0&&nid!=0){
                        invalidateRetentionSlot(tag,nid);
                        nm.cancel(tag,nid);
                    }else if(tag!=null&&tag.length()>0){
                        // Tray copy nid unknown: cancel every
                        // active slot with this tag.
                        if(Build.VERSION.SDK_INT>=23){
                            try{
                                for(android.service.notification
                                        .StatusBarNotification sbn:
                                        nm.getActiveNotifications()){
                                    if(sbn!=null&&tag.equals(
                                            sbn.getTag())){
                                        known=true;
                                        invalidateRetentionSlot(
                                            tag,sbn.getId());
                                        nm.cancel(tag,
                                            sbn.getId());
                                    }
                                }
                            }catch(Exception ignored){}
                        }
                    }
                }
            }
            p(ctx).edit().putString("activeEvents",
                all.toString()).commit();
            if(eventId!=null&&eventId.length()>0)
                tombstoneEvent(ctx,eventId,tombstoneUntil);
            // Local-overlap episodes tombstone + queued
            // copies drop (time-gated: a new local episode
            // queued after this cancel is untouched).
            for(int i=0;i<localDropIds.size();i++){
                tombstoneEvent(ctx,localDropIds.get(i),
                    localDropRecsAll.get(i)
                        .optLong("expiresAt",0));
                PendingAlerts.removePendingByEventBefore(
                    ctx,localDropIds.get(i),cancelAt,99);
            }
            // Held local copy with no active record:
            // cancel must drop + silence it too, or it
            // buzzes at flush after the all-clear.
            if(keysCsv!=null&&keysCsv.length()>0)
                for(String ow:PendingAlerts
                        .queuedLocalOverlapOwners(ctx,keysCsv,
                            placeId,scopeKind,99,true,
                            cancelAt))
                    try{ DirectSound.stopIfOwner(ow); }
                    catch(Exception ignored){}
            android.util.Log.i("InstaweatherStep2",
                "cancelEvent eventId="+eventId
                +" known="+known);
        }catch(Exception ignored){}
        return known;
    }

    // Step 2 local sweep: danger gone for 2 checks in a row
    // -> tray cancel + tombstone. BMD/route-departure are
    // source-owned, never cancelled from local weather.
    static synchronized void step2LocalSweep(Context ctx,
            java.util.Set<String> dangerKeys,
            java.util.Set<String> unknownKeys){
        try{
            JSONObject all=activeEventsJson(ctx);
            java.util.List<String> ids=new ArrayList<String>();
            java.util.Iterator<String> it=all.keys();
            while(it.hasNext()) ids.add(it.next());
            for(String eventId:ids){
                JSONObject o=all.optJSONObject(eventId);
                if(o==null) continue;
                String hazard=o.optString("hazard","");
                if(hazard.equals("bmd_warning")) continue;
                // Synthetic test episodes are not weather:
                // the sweep must never cancel/tombstone
                // them (that blocked the Step 2 test
                // button for 6h).
                if(eventId.startsWith("control:")) continue;
                if(!step2LocalScope(eventId,
                        o.optString("placeId",""))) continue;
                String[] keys=o.optString("keys","")
                    .split(",");
                boolean any=false; boolean checkable=false;
                for(String k:keys){
                    String key=k.trim();
                    if(key.length()==0||key.startsWith("temp_")
                            ||key.equals("rain_stop")
                            ||key.equals("route_departure")
                            ||key.equals("bmd_cap")) continue;
                    checkable=true;
                    if(dangerKeys.contains(key)) any=true;
                }
                if(!checkable) continue;
                if(!any&&step2UnknownBlocks(keys,dangerKeys,
                        unknownKeys)) continue;
                if(any){
                    if(o.optInt("clear",0)!=0){
                        o.put("clear",0);
                        all.put(eventId,o);
                        p(ctx).edit().putString(
                            "activeEvents",all.toString())
                            .commit();
                    }
                    continue;
                }
                int clear=o.optInt("clear",0)+1;
                if(step2Decision(keys,o.optInt("sev",1),
                        dangerKeys,0,clear)
                        .equals("cancel")){
                    long sweepCancelAt=
                        System.currentTimeMillis();
                    cancelEventTray(ctx,eventId,null,
                        o.optLong("expiresAt",0));
                    PendingAlerts.removePendingByEventBefore(
                        ctx,eventId,sweepCancelAt,99);
                    all=activeEventsJson(ctx);
                }else{
                    o.put("clear",clear);
                    all.put(eventId,o);
                    p(ctx).edit().putString("activeEvents",
                        all.toString()).commit();
                }
            }
        }catch(Exception ignored){}
    }
    // Cancel every older normal-weather notification still in
    // the tray (own posts + server tray copies), so only the
    // latest normal weather change remains visible.

    private static final java.util.concurrent.ScheduledExecutorService
        RETENTION_WD=java.util.concurrent.Executors
        .newSingleThreadScheduledExecutor(
        new java.util.concurrent.ThreadFactory(){
            public Thread newThread(Runnable r){
                Thread t=new Thread(r,"iw-retention-wd");
                t.setDaemon(true); return t;
            }});
    private static final java.util.concurrent.atomic.AtomicLong
        RETENTION_SEQ=new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.Map<String,Long>
        RETENTION_SLOT_GEN=new java.util.LinkedHashMap<String,Long>(
        64,0.75f,true){
            protected boolean removeEldestEntry(
                    java.util.Map.Entry<String,Long> e){
                return size()>128;
            }};
    private static String retentionSlotKey(String tag,int id){
        return (tag==null?"<null>":"T:"+tag)+"#"+id;
    }
    public static void invalidateRetentionSlot(String tag,int id){
        synchronized(WeatherEngine.class){
            RETENTION_SLOT_GEN.remove(retentionSlotKey(tag,id));
        }
    }
    static int retentionLastReason(Context ctx,String tag){
        try{
            String rs=p(ctx).getString("retentionReasons","");
            int reason=-1;
            for(String rec:rs.split(";")){
                String[] f=rec.split("\\|");
                if(f.length==5&&f[0].equals(tag))
                    reason=Integer.parseInt(f[2]);
            }
            return reason;
        }catch(Exception e){ return -1; }
    }
    static boolean shouldRetentionRepost(boolean gone500,
            boolean present,boolean alreadyReposted,
            boolean expired,boolean supersededOrCancelled,
            boolean stopped,boolean notificationsEnabled){
        return gone500&&!present&&!alreadyReposted&&!expired
            &&!supersededOrCancelled&&!stopped
            &&notificationsEnabled;
    }
    private static boolean activeNotifPresent(
            NotificationManager nm,String tag,int id){
        if(nm==null||Build.VERSION.SDK_INT<23) return true;
        android.service.notification.StatusBarNotification[] act=
            nm.getActiveNotifications();
        if(act==null) return true;
        for(android.service.notification.StatusBarNotification sbn:act){
            if(sbn==null||sbn.getId()!=id) continue;
            String st=sbn.getTag();
            if(tag==null?st==null:tag.equals(st)) return true;
        }
        return false;
    }
    private static void scheduleRetentionWatchdog(Context ctx,
            final Notification.Builder silentBuilder,
            final String tag,final int id,final long expiresAt,
            final long postedAt,final long eventTs,final int sev,
            final boolean testAlert){
        if(silentBuilder==null||Build.VERSION.SDK_INT<23) return;
        if(expiresAt<=postedAt) return;
        final Context app=ctx.getApplicationContext();
        final String slot=retentionSlotKey(tag,id);
        final long gen;
        synchronized(WeatherEngine.class){
            gen=RETENTION_SEQ.incrementAndGet();
            RETENTION_SLOT_GEN.put(slot,gen);
        }
        final java.util.concurrent.atomic.AtomicBoolean gone500=
            new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicInteger reposted=
            new java.util.concurrent.atomic.AtomicInteger(0);
        long[] delays=new long[]{500L,2000L,4000L,10000L};
        final String[] labels=new String[]{"500ms","2s","4s","10s"};
        for(int i=0;i<delays.length;i++){
            final String label=labels[i];
            final boolean isLast=(i==delays.length-1);
            RETENTION_WD.schedule(new Runnable(){
                public void run(){
                    synchronized(WeatherEngine.class){
                    try{
                        Long cur=RETENTION_SLOT_GEN.get(slot);
                        if(cur==null||cur.longValue()!=gen){
                            android.util.Log.i("InstaweatherRetention",
                                "wd "+label
                                +" SKIP_SUPERSEDED_OR_CANCELLED tag="
                                +tag+" id="+id);
                            return;
                        }
                        long now=System.currentTimeMillis();
                        boolean expired=expiresAt<=now;
                        boolean stopped=!testAlert
                            &&DirectSound.suppressedByStopPure(
                            sev,eventTs,
                            EmergencyCoordinator.stopAt(app));
                        NotificationManager nm=(NotificationManager)
                            app.getSystemService(
                            Context.NOTIFICATION_SERVICE);
                        boolean enabled=nm!=null
                            &&(Build.VERSION.SDK_INT<24
                            ||nm.areNotificationsEnabled());
                        boolean present=activeNotifPresent(nm,tag,id);
                        String wdStatus="wd "+label+"="
                            +(present?"PRESENT":"GONE")
                            +" reposted="+reposted.get()
                            +" tag="+tag+" id="+id;
                        p(app).edit().putString(
                            "retentionWdStatus",wdStatus).commit();
                        android.util.Log.i("InstaweatherRetention",
                            wdStatus);
                        if(present&&isLast){
                            RETENTION_SLOT_GEN.remove(slot);
                            return;
                        }
                        if(!present&&label.equals("500ms"))
                            gone500.set(true);
                        if(!shouldRetentionRepost(gone500.get(),
                                present,reposted.get()>=3,expired,
                                false,stopped,enabled)){
                            if(isLast) RETENTION_SLOT_GEN.remove(slot);
                            return;
                        }
                        // User swipe/click (reason 1/2/3) must
                        // never bounce back; only group-cancel
                        // 12/13 or unknown early loss reposts.
                        int lastReason=retentionLastReason(app,tag);
                        if(lastReason==1||lastReason==2
                                ||lastReason==3){
                            RETENTION_SLOT_GEN.remove(slot);
                            return;
                        }
                        int attempt=reposted.incrementAndGet();
                        {
                            if(Build.VERSION.SDK_INT>=26)
                                silentBuilder.setTimeoutAfter(
                                    expiresAt-now);
                            silentBuilder.setOngoing(false)
                                .setAutoCancel(true)
                                .setOnlyAlertOnce(true);
                            Notification repost=silentBuilder.build();
                            if(tag!=null&&tag.length()>0){
                                PushReceiver.recordOwnNotif(app,tag,id);
                                nm.notify(tag,id,repost);
                            }else nm.notify(id,repost);
                            String rep="wd "+label
                                +"=GONE reposted="+attempt+" default at="
                                +(now-postedAt)+"ms tag="+tag
                                +" id="+id;
                            p(app).edit().putString(
                                "retentionWdStatus",rep).commit();
                            android.util.Log.i(
                                "InstaweatherRetention",rep);
                        }
                    }catch(Throwable t){
                        android.util.Log.e("InstaweatherRetention",
                            "wd "+label+"=ERROR "
                            +t.getClass().getSimpleName()
                            +" tag="+tag+" id="+id);
                    }
                    }
                }
            },delays[i],java.util.concurrent.TimeUnit.MILLISECONDS);
        }
    }
    static void cancelOtherEventSlots(Context ctx,
            NotificationManager nm,String eventId,
            String keepTag,int keepId){
        cancelOtherEventSlots(ctx,nm,eventId,keepTag,
            keepId,"","","","",99,true);
    }
    // updateBuzzes=false (silent update): tray slots
    // still merge, but a deferred/held original sound
    // is the episode's one buzz and must survive.
    // Buzzing update: old deferred sounds stop first,
    // or they buzz again after the escalation.
    // Returns surviving local sound owners on a silent
    // update (caller merges them into the server slot);
    // empty on a buzzing update (owners stopped here).
    static java.util.List<String> cancelOtherEventSlots(
            Context ctx,
            NotificationManager nm,String eventId,
            String keepTag,int keepId,String prevTag,
            String keysCsv,String placeId,String scopeKind,
            int coveringSev,boolean updateBuzzes){
        java.util.List<String> preserved=
            new ArrayList<String>();
        try{
            JSONObject o=activeEvent(ctx,eventId);
            java.util.Set<String> tags=
                new java.util.HashSet<String>();
            if(o!=null){
                String t=o.optString("tag","");
                if(t.length()>0) tags.add(t);
                JSONArray arr=o.optJSONArray("tags");
                if(arr!=null) for(int i=0;i<arr.length();i++){
                    String x=arr.optString(i,"");
                    if(x.length()>0) tags.add(x);
                }
            }
            // prevAlertId: original tray slot identity
            // even when no active record was ever made.
            if(prevTag!=null&&prevTag.length()>0)
                tags.add(prevTag);
            if(updateBuzzes){
                stopSlotSounds(ctx,eventId,o,coveringSev);
                if(prevTag!=null&&prevTag.length()>0
                        &&!prevTag.equals(keepTag))
                    try{ DirectSound.stopIfOwnerCapped(
                            prevTag,coveringSev); }
                    catch(Exception ignored){}
            }
            if(nm!=null&&Build.VERSION.SDK_INT>=23){
                for(android.service.notification
                        .StatusBarNotification sbn:
                        nm.getActiveNotifications()){
                    if(sbn==null) continue;
                    if(sbn.getId()==keepId&&keepTag!=null
                            &&keepTag.equals(sbn.getTag()))
                        continue;
                    String ev=sbn.getNotification().extras
                        .getString("eventId","");
                    if(eventId.equals(ev)
                            ||(sbn.getTag()!=null
                                &&tags.contains(sbn.getTag()))){
                        String ow=sbn.getNotification()
                            .extras.getString("ownerId","");
                        if(ow!=null&&ow.length()>0){
                            if(updateBuzzes){
                                try{ DirectSound
                                    .stopIfOwnerCapped(ow,
                                        coveringSev); }
                                catch(Exception ignored){}
                            }else if(!preserved.contains(ow))
                                preserved.add(ow);
                        }
                        invalidateRetentionSlot(
                            sbn.getTag(),sbn.getId());
                        nm.cancel(sbn.getTag(),sbn.getId());
                    }
                }
            }
            // Local-first duplicate tray of same danger.
            // Silent update keeps the held/deferred local
            // buzz (its one buzz); buzzing update drops it.
            for(String ow:cancelLocalOverlapSlots(ctx,
                    keysCsv,placeId,scopeKind,keepTag,
                    keepId,coveringSev,updateBuzzes))
                if(!preserved.contains(ow))
                    preserved.add(ow);
        }catch(Exception ignored){}
        return preserved;
    }
    static void cancelOlderNormalWeather(Context ctx,
            NotificationManager nm,String keepTag,int keepId){
        try{
            if(nm==null||Build.VERSION.SDK_INT<23) return;
            android.service.notification.StatusBarNotification[] act=
                nm.getActiveNotifications();
            if(act==null) return;
            for(android.service.notification.StatusBarNotification sbn:act){
                if(sbn==null||sbn.getNotification()==null) continue;
                String sbnTag=sbn.getTag();
                if(sbnTag!=null&&sbnTag.startsWith("control:"))
                    continue;
                // v4.92 untagged keep must not cancel itself
                if(sbn.getId()==keepId&&((keepTag==null
                        &&sbn.getTag()==null)||(keepTag!=null
                        &&keepTag.equals(sbn.getTag())))) continue;
                CharSequence t=sbn.getNotification().extras
                    .getCharSequence(Notification.EXTRA_TITLE);
                // Real severity: stored extra when ours, else
                // infer emergency from the title. A sev3 must
                // never be cancelled as "older normal weather".
                int sev=sbn.getNotification().extras.getInt("sev",-1);
                if(sev<0) sev=isEmergencyNotif(t==null?"":t.toString(),1)?3:1;
                String hz=sbn.getNotification().extras
                    .getString("hazard","");
                boolean nn=sbn.getNotification().extras
                    .getBoolean("nonNormal",false);
                // An UPDATE slot is an episode tray, not
                // older normal weather: never collapse it.
                if(sbn.getNotification().extras
                        .getBoolean("step2Update",false))
                    continue;
                if(isNormalWeather(t==null?"":t.toString(),sev,hz,nn)){
                    android.util.Log.i("InstaweatherRetention",
                        "cancelOlder tag="+sbn.getTag()
                        +" id="+sbn.getId()+" sev="+sev
                        +" hz="+hz+" nn="+nn+" title="+t);
                    nm.cancel(sbn.getTag(),sbn.getId());
                    invalidateRetentionSlot(sbn.getTag(),sbn.getId());
                    // Deferred older-normal sound + queued
                    // copy must not buzz after the latest.
                    // Untagged local tray: owner rides the
                    // notification extras (tag is null, so
                    // the old tag-only stop never fired and
                    // the deferred buzz played later).
                    String ow=sbn.getNotification().extras
                        .getString("ownerId","");
                    if(ow!=null&&ow.length()>0)
                        try{ DirectSound.stopIfOwner(ow); }
                        catch(Exception ignored){}
                    if(sbnTag!=null&&sbnTag.length()>0){
                        try{ DirectSound.stopIfOwner(sbnTag); }
                        catch(Exception ignored){}
                        PendingAlerts.removePendingByAlertId(
                            ctx,sbnTag);
                    }else{
                        String ev=sbn.getNotification()
                            .extras.getString("eventId","");
                        if(ev!=null&&ev.length()>0)
                            PendingAlerts
                                .removePendingByEventBefore(
                                    ctx,ev,
                                    System.currentTimeMillis(),
                                    sev);
                    }
                }
            }
        }catch(Exception ignored){}
    }
    public static boolean notifyAlert(Context ctx,String title,String body,int id){
        return notifyAlertSev(ctx,title,body,id,1);
    }
    public static synchronized boolean notifyAlertSev(Context ctx,String title,String body,int id,int sev){
        return notifyAlertSev(ctx,title,body,id,sev,null);
    }
    public static boolean notifyAlertSev(final Context ctx,final String title,final String body,final int id,final int sev,final String canonicalId){
        return notifyAlertSev(ctx,title,body,id,sev,canonicalId,null);
    }
    // onDelivered (optional) runs ONLY after confirmed
    // delivery, for callers that must not ack or mark-seen
    // before that (control pushes, pending, calendar).
    // onFailed (v5.01-A) runs when delivery definitely did
    // not happen (blocked/failed/deferred-expired/dropped),
    // so a claim taken before the buzz can be released.
    public static boolean notifyAlertSev(final Context ctx,final String title,final String body,final int id,final int sev,final String canonicalId,final Runnable onDelivered){
        return notifyAlertSev(ctx,title,body,id,sev,canonicalId,onDelivered,null,0);
    }
    public static boolean notifyAlertSev(final Context ctx,final String title,final String body,final int id,final int sev,final String canonicalId,final Runnable onDelivered,final long eventTs){
        return notifyAlertSev(ctx,title,body,id,sev,canonicalId,onDelivered,null,eventTs);
    }
    // eventTs = when the alert actually happened (0 = now);
    // old-emergency sort + pre-Stop suppression for sev1/2.
    // Set by notifyAlertSevInner on the calling thread when
    // the sound was deferred (posted, not yet heard): the
    // wrapper/flush must not ack/mark-seen until it plays.
    static final ThreadLocal<Boolean> LAST_DEFERRED=
        new ThreadLocal<Boolean>();
    static boolean wasLastNotifyDeferred(){
        Boolean b=LAST_DEFERRED.get();
        return b!=null&&b.booleanValue();
    }
    // Synthetic canonical ids (control/calendar/moon) are
    // not server pending alertIds: never ack/record them
    // as delivered server alerts.
    static boolean isPendingAlertId(String canonicalId){
        return canonicalId!=null&&canonicalId.length()>0
            &&!canonicalId.startsWith("control:")
            &&!canonicalId.startsWith("calendar:")
            &&!canonicalId.startsWith("moon:");
    }
    static void runQuiet(Runnable r){
        if(r!=null) try{ r.run(); }catch(Exception ignored){}
    }
    public static boolean notifyAlertSev(final Context ctx,final String title,final String body,final int id,final int sev,final String canonicalId,final Runnable onDelivered,final Runnable onFailed,final long eventTs0){
        return notifyAlertSevMeta(ctx,title,body,id,sev,canonicalId,
            onDelivered,onFailed,eventTs0,null);
    }
    public static boolean notifyAlertSevMeta(final Context ctx,final String title0,final String body0,final int id,final int sev,final String canonicalId,final Runnable onDelivered,final Runnable onFailed,final long eventTs0,final AlertMeta meta0){
        final AlertMeta meta=resolveMeta(meta0,title0,body0,sev,
            eventTs0,canonicalId);
        String hazardTitle=titleForHazard(meta.hazard,title0);
        final String title=title0!=null
                &&(title0.equals("BMD warning")
                ||title0.endsWith(": "+hazardTitle))
            ?title0:hazardTitle;
        final String body=finalBodyPure(
            polishBodyPure(body0,meta.hazard,
                canonicalId,meta.eventId,meta.keysCsv,
                meta.nonNormal,meta.guardCsv),
            body0,meta.hazard,sev,title);
        // eventTs=0 means "requested now": stamp the ENTRY
        // instant, so a call queued (main-thread hop, lock
        // wait) before an Emergency Stop is suppressed by
        // the stop-epoch instead of buzzing after Stop.
        // Callers with a real queued/created time pass it.
        final long eventTs=eventTs0>0?eventTs0
            :System.currentTimeMillis();
        // v3.82 audit: main thread-e sound copy/prepare na.
        // Truthful return: main-thread delivery is async, so
        // return false (not confirmed) instead of assuming
        // delivered. Callers keep/requeue pending and do not
        // ack; on confirmed success the callback below acks
        // the canonical pending alert and drops its local copy.
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper()){
            final Context app=ctx.getApplicationContext();
            new Thread(new Runnable(){public void run(){
                boolean ok=notifyAlertSevInner(app,title,body,id,sev,canonicalId,eventTs,meta);
                settleNotify(app,title,body,canonicalId,ok,
                    onDelivered,onFailed,true);
            }}).start();
            return false;
        }
        boolean ok=notifyAlertSevInner(ctx,title,body,id,sev,canonicalId,eventTs,meta);
        settleNotify(ctx.getApplicationContext(),title,body,
            canonicalId,ok,onDelivered,onFailed,false);
        // Deferred = posted but NOT yet heard: return false
        // so no caller burns dedupe / marks shown at defer
        // time (local weather, holiday, calendar summary).
        // Confirmation arrives via onDelivered when the
        // deferred sound actually plays.
        return ok&&!wasLastNotifyDeferred();
    }
    // Shared settle for main/off-main: deferred (including
    // deferred-dropped waiters) confirms only when the
    // sound plays; expiry/drop releases via onFailed and
    // retries the pending queue. Off-main deferred also
    // acks/removes the pending entry promptly (v5.01-A:
    // it hung until the next flush and re-buzzed).
    static void settleNotify(final Context app,String title,
            String body,final String canonicalId,boolean ok,
            final Runnable onDelivered,final Runnable onFailed,
            boolean asyncPath){
        if(ok&&wasLastNotifyDeferred()){
            String outcome=DirectSound.lastPlayOutcome();
            if("stopped".equals(outcome)){
                // Terminally suppressed by Emergency Stop:
                // release claims, never retry into a buzz.
                runQuiet(onFailed);
                return;
            }
            if("superseded".equals(outcome)){
                // Preparing sound discarded (newer play /
                // Stop): not heard, so release + retry path
                // instead of confirming delivery.
                runQuiet(onFailed);
                PendingAlerts.flushAsync(app,"superseded-retry");
                return;
            }
            if("deferred".equals(outcome)
                    ||"deferred-dropped".equals(outcome)
                    ||"duplicate".equals(outcome)){
                final String owner=canonicalId!=null
                    &&canonicalId.length()>0?canonicalId
                    :alertHash(title,body);
                DirectSound.registerDeferredCallback(owner,
                    DirectSound.lastDeferredToken(),
                    new Runnable(){public void run(){
                        if(isPendingAlertId(canonicalId))
                            PendingAlerts.onAsyncDelivered(
                                app,canonicalId);
                        runQuiet(onDelivered);
                    }},
                    new Runnable(){public void run(){
                        runQuiet(onFailed);
                        PendingAlerts.flushAsync(app,
                            "deferred-expired");
                    }});
                return;
            }
        }
        if(ok){
            // Main-thread path: pending copy settled here.
            // Off-main flush settles its own entry after the
            // return, so only the caller callback runs.
            if(asyncPath&&isPendingAlertId(canonicalId))
                PendingAlerts.onAsyncDelivered(app,canonicalId);
            runQuiet(onDelivered);
        }else runQuiet(onFailed);
    }

    // Notification large icon by typed hazard. Fail-safe.
    static void applyLargeIcon(Context ctx,
            Notification.Builder b,String title,int sev){
        applyLargeIconHazard(ctx,b,
            hazardFromText(title,""),sev,"",title,"");
    }
    static void applyLargeIconHazard(Context ctx,
            Notification.Builder b,String hazard,int sev,
            String body,String displayTitle,String dispBody){
        try{
            String h=hazard==null?"":hazard;
            if(h.equals("bmd_warning"))
                h=hazardFromText("",body);
            int res=0;
            if(h.equals("thunderstorm_now")&&sev>=3)
                res=R.drawable.ic_notif_emerg_thunder;
            else if(h.equals("lightning"))
                res=R.drawable.ic_notif_lightning;
            else if(h.equals("thunderstorm_now")
                    ||h.equals("thunderstorm_coming"))
                res=R.drawable.ic_notif_thunderstorm;
            else if(h.equals("heavy_rain"))
                res=R.drawable.ic_notif_heavy_rain;
            else if(h.equals("fog_now")||h.equals("fog_forecast"))
                res=R.drawable.ic_notif_dense_fog;
            else if(h.equals("strong_wind"))
                res=R.drawable.ic_notif_strong_wind;
            else if(h.equals("extreme_heat"))
                res=R.drawable.ic_notif_extreme_heat;
            else if(h.equals("bad_air"))
                res=R.drawable.ic_notif_bad_air;
            else if(h.equals("rain_stopped"))
                res=R.drawable.ic_notif_rain_stopped;
            else if(h.equals("rain_coming")||h.equals("rain_started"))
                res=R.drawable.ic_notif_rain_coming;
            else if(h.equals("temp_falling")
                    ||h.equals("temp_falling_forecast"))
                res=R.drawable.ic_notif_temp_falling;
            else if(h.equals("full_moon"))
                res=R.drawable.ic_notif_full_moon;
            else if(h.equals("new_moon"))
                res=R.drawable.ic_notif_new_moon;
            else if(h.equals("reminder")||h.equals("holiday"))
                res=R.drawable.ic_notif_reminder;
            else if(h.equals("update"))
                res=R.drawable.ic_notif_update;
            if(res!=0){
                android.graphics.Bitmap bmp=
                    android.graphics.BitmapFactory.decodeResource(
                        ctx.getResources(),res);
                if(bmp!=null){
                    // HarmonyOS container ignores the standard
                    // large-icon slot; BigPicture thumbnail is
                    // phone-proven. Cap decoded pixels at 128.
                    int w=bmp.getWidth(),hgt=bmp.getHeight();
                    if(w>128||hgt>128){
                        double scale=Math.min(128.0/w,128.0/hgt);
                        bmp=android.graphics.Bitmap
                            .createScaledBitmap(bmp,
                                Math.max(1,(int)Math.round(w*scale)),
                                Math.max(1,(int)Math.round(hgt*scale)),
                                true);
                    }
                    b.setLargeIcon(bmp);
                    Notification.BigPictureStyle style=
                        new Notification.BigPictureStyle()
                            .bigPicture(bmp)
                            .bigLargeIcon(bmp)
                            .setBigContentTitle(displayTitle)
                            .setSummaryText(dispBody);
                    if(Build.VERSION.SDK_INT>=31)
                        style.showBigPictureWhenCollapsed(true);
                    b.setStyle(style);
                }
            }
        }catch(Throwable ignored){}
    }
    static String actionLine(String title,int sev){
        return actionLineHazard(hazardFromText(title,""),sev,"");
    }
    static String actionLineHazard(String hazard,int sev,
            String body){
        String h=hazard==null?"":hazard;
        if(h.equals("bmd_warning")) h=hazardFromText("",body);
        if(h.equals("lightning"))
            return "Stay indoors, away from open fields, trees and water.";
        if(h.equals("thunderstorm_now")
                ||h.equals("thunderstorm_coming"))
            return "Move indoors and avoid open ground.";
        if(h.equals("heavy_rain"))
            return "Water may collect. Move carefully.";
        if(h.equals("rain_stopped")) return "Roads may stay wet.";
        if(h.equals("rain_coming")||h.equals("rain_started"))
            return "Keep an umbrella ready.";
        if(h.equals("fog_now")||h.equals("fog_forecast"))
            return "Visibility low. Drive slowly.";
        if(h.equals("strong_wind")) return "Secure light objects.";
        if(h.equals("extreme_heat"))
            return "Drink water and avoid direct sun.";
        if(h.equals("bad_air"))
            return sev>=3?"Stay indoors. Wear a mask outdoors."
                :sev>=2?"Wear a mask outdoors.":"";
        if(h.equals("temp_falling")
                ||h.equals("temp_falling_forecast"))
            return "Wear warm clothing.";
        return "";
    }
    // Unique singleton group: container auto-bundle summary
    // cancel (reason=12, phone-proven 2026-12-30) must not
    // cascade-delete the real alert. No summary is posted.
    static void applyUniqueGroup(Notification.Builder b,
            String uniqueId){
        try{
            if(Build.VERSION.SDK_INT>=20)
                b.setGroup("iw:"+(uniqueId==null?"alert"
                    :uniqueId));
            if(Build.VERSION.SDK_INT>=26)
                b.setGroupAlertBehavior(
                    Notification.GROUP_ALERT_CHILDREN);
        }catch(Throwable ignored){}
    }
    static void applyAlertPresentation(Context ctx,
            Notification.Builder b,AlertMeta meta,int sev,
            String body,long nowMs,String displayTitle,
            String dispBody){
        long remaining=meta.expiresAt-nowMs;
        b.setWhen(meta.createdAt).setShowWhen(true);
        if(Build.VERSION.SDK_INT>=26&&remaining>0)
            b.setTimeoutAfter(remaining);
        // Default text style; BigPicture replaces it only
        // when a supported hazard icon actually decodes.
        b.setStyle(new Notification.BigTextStyle()
            .bigText(dispBody));
        applyLargeIconHazard(ctx,b,meta.hazard,sev,body,
            displayTitle,dispBody);
        b.getExtras().putString("hazard",meta.hazard);
        b.getExtras().putString("eventId",meta.eventId);
        b.getExtras().putLong("createdAt",meta.createdAt);
        b.getExtras().putLong("expiresAt",meta.expiresAt);
        b.getExtras().putBoolean("nonNormal",meta.nonNormal);
    }
    static synchronized boolean notifyAlertSevInner(Context ctx,String title,String body,int id,int sev,String canonicalId,long eventTs,AlertMeta meta){
        LAST_DEFERRED.set(Boolean.FALSE);
        try{
        boolean emerg=sev>=3;
        // Step 3: sev1 info posts quiet (tray only, no
        // sound/heads-up); everything else unchanged.
        boolean quiet=quietInfoPure(meta.hazard,sev,
            canonicalId,meta.eventId,meta.action,
            meta.keysCsv,meta.nonNormal,meta.guardCsv);
        ensureDirectChannels(ctx);
        if(quiet) ensureQuietChannel(ctx);
        if(emerg) ensureEmergencyChannel(ctx); else ensureChannel(ctx);
        NotificationManager nm0=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        String directId=channelForPure(quiet,emerg);
        // v3.72 sev3 sound notification permission theke
        // alada: notification blocked/channel namano thakleo
        // emergency sound+vibration bajbe, status-e sotorkota.
        boolean notifBlocked=nm0==null
            ||!nm0.areNotificationsEnabled()
            ||(Build.VERSION.SDK_INT>=33
               &&ctx.checkSelfPermission(android.Manifest
                   .permission.POST_NOTIFICATIONS)
                   !=PackageManager.PERMISSION_GRANTED);
        if(!notifBlocked&&Build.VERSION.SDK_INT>=26){
            NotificationChannel ch0=nm0.getNotificationChannel(directId);
            if(ch0!=null&&ch0.getImportance()
                <NotificationManager.IMPORTANCE_DEFAULT)
                notifBlocked=true;
        }
        long nowMs=System.currentTimeMillis();
        String hash=alertHashFor(title,body,canonicalId);
        SharedPreferences pr=p(ctx);
        boolean testAlert=isTestAlert(title,body);
        if(meta.expiresAt<=nowMs) return true; // expired: terminal, never post
        // Cancel-vs-flush race: cancel landed after the
        // flush claim check but before this post (same
        // class lock as cancelEventTray). Never resurrect.
        // Entry instant = max(created, queued/eventTs):
        // a merge upgrade can carry an old createdAt with
        // a new queuedAt past the tombstone.
        if(meta.eventId!=null&&meta.eventId.length()>0
                &&eventCancelledForEntry(ctx,meta.eventId,
                    Math.max(meta.createdAt,eventTs)))
            return true;
        // v5.01-A pre-Stop sev1/2 (queued/created at or
        // before the Stop instant, e.g. a pending entry
        // dequeued just before Stop) is terminally
        // suppressed: return true so the caller acks/
        // removes it, but never post or buzz. New alerts
        // created after Stop have a later eventTs.
        if(!testAlert&&DirectSound.suppressedByStopPure(
                sev,eventTs,EmergencyCoordinator.stopAt(ctx)))
            return true;
        if(!testAlert&&meta.action.length()==0
                &&notifyHashSeen(pr,hash,nowMs,sev,canonicalId))
            return true; // already delivered at >=sev, duplicate sunno
        // No dedupe claim yet: claim only after confirmed
        // delivery below, so a blocked/failed alert is never
        // suppressed for 30 min and a severity rise can buzz.
        if(notifBlocked){
            // Silent update never sounds, even sev3 on a
            // blocked channel.
            if(step2SilentBlocked(meta.action,true)){
                // Terminal silent update: still record the
                // episode slot/sev so a later cancel or
                // escalation finds it (blocked tray or not).
                if(meta.eventId!=null
                        &&meta.eventId.length()>0
                        &&isCancellableHazard(meta.hazard))
                    recordActiveEvent(ctx,meta.eventId,
                        canonicalId,id,sev,meta.hazard,
                        meta.keysCsv,meta.expiresAt,
                        meta.placeId,
                        canonicalId!=null
                            &&canonicalId.length()>0
                            ?canonicalId:hash,canonicalId);
                return true;
            }
            // Quiet info muted/off by the user: terminal,
            // never retry-loop an info note into a buzz.
            if(quiet) return true;
            if(!emerg) return false; // unclaimed: retry can deliver
            EmergencyCoordinator.onSev3(ctx,canonicalId!=null&&canonicalId.length()>0?canonicalId:hash,"blocked-notif");
            pr.edit().putString("emergNotifBlockedAt",
                String.valueOf(nowMs)).apply();
            boolean ok=DirectSound.play(ctx,sev,canonicalId!=null&&canonicalId.length()>0?canonicalId:hash,
                eventTs>0?eventTs:nowMs);
            String bOutcome=DirectSound.lastPlayOutcome();
            if("superseded".equals(bOutcome)
                    ||"stopped".equals(bOutcome))
                LAST_DEFERRED.set(Boolean.TRUE);
            if(ok&&!testAlert
                    &&!"superseded".equals(bOutcome)
                    &&!"stopped".equals(bOutcome))
                claimNotifyHash(pr,hash,nowMs,sev,canonicalId);
            // Blocked-channel sev3 heard by sound only:
            // record the episode slot, or a later update
            // buzzes again and cancel finds nothing.
            if(ok&&meta.eventId!=null
                    &&meta.eventId.length()>0
                    &&isCancellableHazard(meta.hazard))
                recordActiveEvent(ctx,meta.eventId,
                    canonicalId,id,sev,meta.hazard,
                    meta.keysCsv,meta.expiresAt,
                    meta.placeId,
                    canonicalId!=null
                        &&canonicalId.length()>0
                        ?canonicalId:hash,canonicalId);
            return ok;
        }
        // v3.72 central sev3 window: sob path (push/local/
        // pending-prefetch/offline queue) ekhanei ashe.
        if(emerg) EmergencyCoordinator.onSev3(ctx,canonicalId!=null&&canonicalId.length()>0?canonicalId:hash,"notify");
        String ownerId=canonicalId!=null&&canonicalId.length()>0?canonicalId:hash;
        Intent i=new Intent(ctx,MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        // Extras are not PendingIntent identity: without an
        // owner-unique data URI, a later alert reusing this
        // request code overwrites the earlier notification's
        // emergency_id extra (FLAG_UPDATE_CURRENT).
        i.setData(Uri.parse("abohawa://alert/"
            +Uri.encode(ownerId)));
        if(emerg){i.putExtra("emergency_ack",true);i.putExtra("emergency_id",ownerId);}
        PendingIntent pi=PendingIntent.getActivity(ctx,id,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        NotificationManager nm=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null) return false; // before sound: unclaimed, retryable
        // v5.01-A post FIRST on the silent direct channel,
        // then play: sound-before-confirmed-post meant a
        // failed post still buzzed and the retry buzzed
        // again. A definite play failure reposts the same
        // tag/id on the sounding fallback channel below.
        String act=actionLineHazard(meta.hazard,sev,body);
        String dispBody=act.length()>0
            &&!(body!=null&&body.contains(act))
            ?act+(body!=null&&body.length()>0?"\n"+body:"")
            :(body==null?"":body);
        String channelId=directId;
        Notification.Builder b;
        if(Build.VERSION.SDK_INT>=26) b=new Notification.Builder(ctx,channelId);
        else b=new Notification.Builder(ctx);
        // v4.54: emergency = red dot first + highest priority
        // + first sort key (pinned first as far as the phone
        // allows); old emergency keeps the dot, sorts below
        // the latest; normal weather sorts between the two.
        boolean emergNotif=isEmergencyNotif(title,sev);
        boolean oldEmerg=emergNotif&&emergencyOld(eventTs,nowMs);
        b.setSmallIcon(R.drawable.ic_launcher)
         .setContentTitle(displayTitle(title,sev))
         .setContentText(dispBody)
         .setStyle(new Notification.BigTextStyle().bigText(dispBody))
         .setContentIntent(pi)
         .setAutoCancel(true)
         .setPriority(quiet?Notification.PRIORITY_DEFAULT
             :emergNotif&&!oldEmerg
             ?Notification.PRIORITY_MAX:Notification.PRIORITY_HIGH)
         .setCategory(quiet?Notification.CATEGORY_STATUS
             :Notification.CATEGORY_ALARM)
         // Calendar reminders (normal, important backup)
         // are private on the lock screen, consistently.
         .setVisibility((canonicalId!=null
             &&canonicalId.startsWith("calendar:"))
             ||(title!=null&&title.endsWith(
                 "calendar reminders missed"))
             ?Notification.VISIBILITY_PRIVATE
             :Notification.VISIBILITY_PUBLIC)
         .setShowWhen(true);
        applyUniqueGroup(b,canonicalId+":"+id);
        applyAlertPresentation(ctx,b,meta,sev,body,nowMs,
            displayTitle(title,sev),dispBody);
        if(emergNotif) b.setSortKey(oldEmerg?"2-emergency-old":"0-emergency");
        else if(isNormalWeather(title,sev,meta.hazard,meta.nonNormal)) b.setSortKey("1-weather-normal");
        if(emerg){
            // Stop action: sound thame, monitoring chole.
            Intent stopI=new Intent(ctx,AlarmReceiver.class);
            stopI.setAction(EmergencyCoordinator.ACTION_STOP);
            stopI.setData(Uri.parse("abohawa://emergency-stop/"
                +Uri.encode(ownerId)));
            stopI.putExtra("emergency_id",ownerId);
            PendingIntent stopPi=PendingIntent.getBroadcast(ctx,
                id+50000,stopI,PendingIntent.FLAG_UPDATE_CURRENT
                |PendingIntent.FLAG_IMMUTABLE);
            b.addAction(android.R.drawable.ic_media_pause,
                "Stop",stopPi);
        }
        // v4.16 tag=alertId so the listener can match/cancel
        // the server tray-track duplicate of the same alert.
        // v4.19: record (alertId, own nid) BEFORE posting, so
        // the listener never cancels this own notification
        // thinking it is the tray copy (same tag, other nid).
        b.getExtras().putInt("sev",sev);
        // Sound owner rides the tray copy: an untagged
        // local slot cancelled later must still silence
        // its deferred buzz (tag alone never matched).
        b.getExtras().putString("ownerId",ownerId);
        if(meta.action!=null
                &&meta.action.startsWith("update"))
            b.getExtras().putBoolean("step2Update",true);
        if(meta.eventId!=null&&meta.eventId.length()>0)
            b.getExtras().putString("eventId",meta.eventId);
        boolean silentUpdate0=
            "update-silent".equals(meta.action);
        if(silentUpdate0||quiet) b.setOnlyAlertOnce(true);
        applySyntheticDeleteProbe(ctx,b,canonicalId,id,
            displayTitle(title,sev),nowMs);
        if(canonicalId!=null&&canonicalId.length()>0){
            PushReceiver.recordOwnNotif(ctx,canonicalId,id);
            nm.notify(canonicalId,id,b.build());
        }
        else nm.notify(id,b.build());
        // UPDATE: remove every other tray slot this episode
        // ever used (tray-track copy under a later alertId),
        // keeping only the slot just posted.
        java.util.List<String> preservedOwners=null;
        if(meta.action!=null&&meta.action.startsWith("update")
                &&meta.eventId!=null
                &&meta.eventId.length()>0)
            preservedOwners=cancelOtherEventSlots(ctx,nm,
                meta.eventId,canonicalId,id,meta.prevAlertId,
                meta.keysCsv,meta.placeId,meta.scopeKind,
                sev,!"update-silent".equals(meta.action));
        if(meta.eventId!=null&&meta.eventId.length()>0
                &&isCancellableHazard(meta.hazard))
            recordActiveEvent(ctx,meta.eventId,canonicalId,id,
                sev,meta.hazard,meta.keysCsv,meta.expiresAt,
                meta.placeId,ownerId,canonicalId);
        // Silent update: the surviving local deferred
        // buzz owner merges into this server slot, so a
        // later CANCEL can stop it (local record gone).
        if(preservedOwners!=null&&!preservedOwners.isEmpty()
                &&meta.eventId!=null
                &&meta.eventId.length()>0)
            mergeSlotOwners(ctx,meta.eventId,preservedOwners);
        scheduleRetentionWatchdog(ctx,b,
            canonicalId!=null&&canonicalId.length()>0
                ?canonicalId:null,
            id,meta.expiresAt,nowMs,eventTs,sev,testAlert);
        // v4.54: latest normal weather replaces every older
        // normal weather notification still in the tray.
        // AFTER posting: cancelling first lost the older alert
        // when this post then failed.
        if(!(meta.action!=null
                &&meta.action.startsWith("update"))
                &&isNormalWeather(title,sev,meta.hazard,meta.nonNormal))
            cancelOlderNormalWeather(ctx,nm,
                canonicalId!=null&&canonicalId.length()>0?canonicalId:null,id);
        // Confirmed posted: now the direct sound, same
        // moment for the user, never before the post.
        // Step 2 silent UPDATE: replace in place, no sound.
        // Escalation arrives as plain update and buzzes.
        boolean silentUpdate=silentUpdate0;
        // Step 3 quiet info: posted, deliberately no sound
        // and no sounding fallback (directOk stays true).
        boolean directOk=(silentUpdate||quiet)?true
            :DirectSound.play(ctx,sev,ownerId,
            eventTs>0?eventTs:nowMs);
        String playOutcome=(silentUpdate||quiet)?"played"
            :DirectSound.lastPlayOutcome();
        // Duplicate arrival while the SAME owner's sound is
        // still deferred: not heard yet. Treat as deferred
        // (attach to the live token below) so no caller
        // acks/removes/claims before it actually plays --
        // a heartbeat re-flush used to ack it here.
        boolean duplicateDeferred=directOk
            &&"duplicate".equals(playOutcome)
            &&DirectSound.isDeferred(ownerId);
        boolean deferredSound=directOk
            &&("deferred".equals(playOutcome)
                ||"deferred-dropped".equals(playOutcome)
                ||duplicateDeferred);
        // Superseded/stopped: posted silent, never heard.
        // LAST_DEFERRED routes settle to onFailed+retry
        // (superseded) / terminal release (stopped), but
        // NO hash claim and NO deferred callback: the old
        // code registered the claim on a stale token and
        // hash-suppressed the retry.
        if(deferredSound||"superseded".equals(playOutcome)
                ||"stopped".equals(playOutcome))
            LAST_DEFERRED.set(Boolean.TRUE);
        boolean fallbackBlocked=false;
        if(!directOk){
            // Definite play failure: repost the SAME
            // tag/id on the sounding fallback channel so
            // the alert still sounds exactly once.
            Notification.Builder fb;
            String fbChannel=emerg?EMERGENCY_CHANNEL:CHANNEL;
            if(Build.VERSION.SDK_INT>=26)
                fb=new Notification.Builder(ctx,fbChannel);
            else fb=new Notification.Builder(ctx);
            Uri sound=RingtoneManager.getDefaultUri(emerg
                ?RingtoneManager.TYPE_ALARM
                :RingtoneManager.TYPE_NOTIFICATION);
            if(sound==null) sound=RingtoneManager.getDefaultUri(
                RingtoneManager.TYPE_NOTIFICATION);
            fb.setSmallIcon(R.drawable.ic_launcher)
             .setContentTitle(displayTitle(title,sev))
             .setContentText(dispBody)
             .setStyle(new Notification.BigTextStyle().bigText(dispBody))
             .setContentIntent(pi)
             .setAutoCancel(true)
             .setPriority(emergNotif&&!oldEmerg
                 ?Notification.PRIORITY_MAX
                 :Notification.PRIORITY_HIGH)
             .setCategory(Notification.CATEGORY_ALARM)
             .setVisibility((canonicalId!=null
                 &&canonicalId.startsWith("calendar:"))
                 ||(title!=null&&title.endsWith(
                     "calendar reminders missed"))
                 ?Notification.VISIBILITY_PRIVATE
                 :Notification.VISIBILITY_PUBLIC)
             .setShowWhen(true)
             .setSound(sound)
             .setVibrate(emerg?new long[]{0,400,150,400}
                 :new long[]{0,250,120,250})
             .setDefaults(Notification.DEFAULT_SOUND
                 |Notification.DEFAULT_VIBRATE);
            applyUniqueGroup(fb,canonicalId+":"+id);
            applyAlertPresentation(ctx,fb,meta,sev,body,nowMs,
                displayTitle(title,sev),dispBody);
            if(emergNotif) fb.setSortKey(
                oldEmerg?"2-emergency-old":"0-emergency");
            else if(isNormalWeather(title,sev,meta.hazard,meta.nonNormal))
                fb.setSortKey("1-weather-normal");
            if(emerg){
                // Fallback emergency keeps the Stop action:
                // the sounding-channel copy must be just as
                // stoppable as the direct-channel one.
                Intent stopI2=new Intent(ctx,AlarmReceiver.class);
                stopI2.setAction(
                    EmergencyCoordinator.ACTION_STOP);
                stopI2.setData(Uri.parse(
                    "abohawa://emergency-stop/"
                    +Uri.encode(ownerId)));
                stopI2.putExtra("emergency_id",ownerId);
                PendingIntent stopPi2=PendingIntent
                    .getBroadcast(ctx,id+50000,stopI2,
                        PendingIntent.FLAG_UPDATE_CURRENT
                        |PendingIntent.FLAG_IMMUTABLE);
                fb.addAction(android.R.drawable.ic_media_pause,
                    "Stop",stopPi2);
            }
            fb.getExtras().putInt("sev",sev);
            fb.getExtras().putString("ownerId",ownerId);
            if(meta.action!=null
                    &&meta.action.startsWith("update"))
                fb.getExtras().putBoolean("step2Update",true);
            if(meta.eventId!=null&&meta.eventId.length()>0)
                fb.getExtras().putString("eventId",meta.eventId);
            applySyntheticDeleteProbe(ctx,fb,canonicalId,id,
                displayTitle(title,sev),nowMs);
            // Fallback channel blocked (importance NONE /
            // notifications off): the repost would neither
            // show nor sound. Do not claim delivery; the
            // caller keeps/retries the alert instead.
            if(Build.VERSION.SDK_INT>=26){
                NotificationChannel fbCh=
                    nm.getNotificationChannel(fbChannel);
                if(fbCh!=null&&fbCh.getImportance()
                        ==NotificationManager.IMPORTANCE_NONE)
                    fallbackBlocked=true;
            }
            if(!nm.areNotificationsEnabled())
                fallbackBlocked=true;
            if(canonicalId!=null&&canonicalId.length()>0)
                nm.notify(canonicalId,id,fb.build());
            else nm.notify(id,fb.build());
        }
        // Claim the dedupe hash after confirmed post+sound
        // -- unless deferred, where the claim waits until
        // the sound actually plays (token-guarded callback,
        // replayed if registration raced the playback).
        if(!testAlert&&!deferredSound&&!fallbackBlocked
                &&!"superseded".equals(playOutcome)
                &&!"stopped".equals(playOutcome))
            claimNotifyHash(pr,hash,nowMs,sev,canonicalId);
        if(!testAlert&&deferredSound){
            final SharedPreferences fpr=pr;
            final String fHash=hash; final int fSev=sev;
            final String fCanon=canonicalId;
            long cbToken=DirectSound.lastDeferredToken();
            if(cbToken<=0)
                cbToken=DirectSound.deferredTokenFor(ownerId);
            DirectSound.registerDeferredCallback(ownerId,
                cbToken,
                new Runnable(){public void run(){
                    claimNotifyHash(fpr,fHash,
                        System.currentTimeMillis(),fSev,fCanon);
                }},null);
        }
        // Fallback blocked = not delivered (retryable).
        return !fallbackBlocked;
        }catch(Exception e){ return false; }
    }

    static String httpGet(String url) throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(8000); con.setReadTimeout(10000);
        con.setRequestProperty("Accept-Encoding","gzip");
        con.setRequestProperty("User-Agent","Instaweather/3.41 (personal weather app)");
        InputStream in=null;
        try{
            int rc=con.getResponseCode();
            if(rc<200||rc>=300) throw new Exception("HTTP "+rc);
            in=con.getInputStream();
            String enc=con.getContentEncoding();
            if(enc!=null&&enc.toLowerCase(Locale.US).contains("gzip"))
                in=new java.util.zip.GZIPInputStream(in);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[8192]; int n;
            long deadline=System.currentTimeMillis()+25000;
            while((n=in.read(buf))>0){
                out.write(buf,0,n);
                if(out.size()>4*1024*1024) throw new Exception("response too large");
                if(System.currentTimeMillis()>deadline) throw new Exception("request timed out");
            }
            return out.toString("UTF-8");
        }finally{
            try{if(in!=null)in.close();}catch(Exception e){}
            try{con.disconnect();}catch(Exception e){}
        }
    }

    // Retry once with a short pause: a single dropped connection in the
    // background must not fail the whole 15-minute check.
    static String httpGetRetry(String url) throws Exception{
        return httpGetRetry(url,3);
    }
    // Foreground refresh uses 1 attempt (fast fail, stale data stays
    // on screen, auto-refresh retries); background keeps 3 attempts
    // so a dropped connection does not fail the whole check.
    static String httpGetRetry(String url,int attempts) throws Exception{
        return httpGetRetry(url,attempts,0);
    }
    // Total-time bound: attempts unchanged, but a slow drip cannot
    // hold foreground pull / broadcast goAsync without limit.
    static String httpGetRetry(String url,int attempts,long budgetMs) throws Exception{
        Exception last=null;
        long start=System.currentTimeMillis();
        for(int attempt=0;attempt<attempts;attempt++){
            if(budgetMs>0&&attempt>0
                    &&System.currentTimeMillis()-start>budgetMs) break;
            try{ return httpGet(url); }
            catch(Exception e){
                last=e;
                if(attempt<attempts-1){ try{ Thread.sleep(1500L*(attempt+1)); }catch(Exception ie){} }
            }
        }
        throw last;
    }
    // Same retry, but every attempt is a real provider call: check
    // the ledger cap and count BEFORE each attempt, so retries can
    // neither undercount nor spend past the cap.
    static String httpGetRetryCounted(Context ctx,String url,int attempts,
            long budgetMs,String ledgerName) throws Exception{
        Exception last=null;
        long start=System.currentTimeMillis();
        for(int attempt=0;attempt<attempts;attempt++){
            if(budgetMs>0&&attempt>0
                    &&System.currentTimeMillis()-start>budgetMs) break;
            if(!ledgerAllowAndCount(ctx,ledgerName))
                throw last!=null?last:new Exception("quota cap "+ledgerName);
            try{ return httpGet(url); }
            catch(Exception e){
                last=e;
                if(attempt<attempts-1){ try{ Thread.sleep(1500L*(attempt+1)); }catch(Exception ie){} }
            }
        }
        throw last;
    }
    // ---- v3.32 Google Demo Key (optional, Safe: googleDemoKey) ----
    // Free Maps Demo Key: 100 calls/day per API, no billing. The app
    // guards itself at 45/day per API (v3.36: the server shares the
    // same demo quota; Weather and Places counted
    // separately) and always falls back to the existing sources, so
    // the demo limit or Google ending the demo never breaks weather
    // or search. Key stays only in this phone's private prefs.
    static final int GOOGLE_DAY_CAP=45;
    static boolean googleUnderCap(int count){ return count<GOOGLE_DAY_CAP; }
    static String googleDayKey(long now){
        return new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH).format(new Date(now));
    }
    // Counts one call against today's guard; false = do not call.
    static synchronized boolean googleCallAllowed(SharedPreferences pr,String pref){
        String day=googleDayKey(System.currentTimeMillis());
        String c=pr.getString(pref,"");
        int n=0;
        if(c.startsWith(day+":")){
            try{ n=Integer.parseInt(c.substring(11)); }catch(Exception e){}
        }
        if(!googleUnderCap(n)) return false;
        pr.edit().putString(pref,day+":"+(n+1)).commit(); // counter: no recount after process death
        return true;
    }
    static int googleCallsToday(SharedPreferences pr,String pref){
        String c=pr.getString(pref,"");
        if(!c.startsWith(googleDayKey(System.currentTimeMillis())+":")) return 0;
        try{ return Integer.parseInt(c.substring(11)); }catch(Exception e){ return 0; }
    }
    // Both Google guards atomically, checked BEFORE counting either:
    // the per-API daily demo guard (45/day) AND the shared monthly
    // ledger cap ("google", Weather + Places together). Counting
    // one then being refused by the other would burn quota that was
    // never spent. False = capped, caller falls back.
    static synchronized boolean googleAllowAndCount(Context ctx,
            SharedPreferences pr,String pref){
        if(!ledgerAllowN(ledgerUsed(ctx,"google"),
                quotaCapMonthly("google"),1)) return false;
        if(!googleUnderCap(googleCallsToday(pr,pref))) return false;
        ledgerCountN(ctx,"google",1);
        String day=googleDayKey(System.currentTimeMillis());
        pr.edit().putString(pref,day+":"
            +(googleCallsToday(pr,pref)+1)).commit();
        return true;
    }
    // Google condition type -> phenom: exact FOG only is
    // partial fog evidence (1); LIGHT_FOG/HAZE/etc. never
    // invent a fog vote (mirrors JS googlePhenomPure).
    // Corroboration only: fogSkyPure scores phenom 1
    // solely beside a measured visibility under 1 km,
    // so an exact FOG type with no visibility reading
    // votes 0 by design (the old googleFogFlag helper
    // claiming otherwise was dead code, removed).
    static int googlePhenomPure(String type){
        return type!=null&&type.toUpperCase(Locale.ENGLISH)
            .equals("FOG")?1:0;
    }
    // Google refetch cooldown (pure): a response whose
    // currentTime is missing/unparseable or already
    // stale can never satisfy the cache freshness
    // check, so without a cooldown every weather check
    // bypassed the 30 min cache and burned demo quota
    // until the daily cap. Blocked until retryAt;
    // force (Safe status check) always goes through.
    static boolean googleRetryBlockedPure(long now,
            long retryAt,boolean force){
        return !force&&retryAt>now;
    }
    // Per-place Google cooldown map: "lat,lon,until;..."
    // (max 8 live entries). One global retryAt+lat/lon
    // was overwritten by a fetch at another place, so
    // returning inside the cooldown burned quota again.
    // A place is the same within 0.02 deg, as the cache.
    static boolean googleRetryBlockedForPlacePure(
            String map,double lat,double lon,long now,
            boolean force){
        if(force||map==null) return false;
        for(String e:map.split(";")){
            String[] p=e.split(",",-1);
            if(p.length!=3) continue;
            try{
                double la=Double.parseDouble(p[0]);
                double lo=Double.parseDouble(p[1]);
                long until=Long.parseLong(p[2]);
                if(until>now&&Math.abs(lat-la)<0.02
                        &&Math.abs(lon-lo)<0.02)
                    return true;
            }catch(Exception ex){}
        }
        return false;
    }
    // Set (retryAt>now) or clear (retryAt<=now) this
    // place's cooldown, prune expired/malformed entries,
    // keep at most the 8 latest-expiring places.
    static String googleRetryMapPure(String map,
            double lat,double lon,long now,long retryAt){
        java.util.List<String> keep=
            new java.util.ArrayList<>();
        java.util.List<Long> untils=
            new java.util.ArrayList<>();
        if(map!=null) for(String e:map.split(";")){
            String[] p=e.split(",",-1);
            if(p.length!=3) continue;
            try{
                double la=Double.parseDouble(p[0]);
                double lo=Double.parseDouble(p[1]);
                long until=Long.parseLong(p[2]);
                if(until<=now) continue;
                if(Math.abs(lat-la)<0.02
                        &&Math.abs(lon-lo)<0.02) continue;
                keep.add(e); untils.add(until);
            }catch(Exception ex){}
        }
        if(retryAt>now){
            keep.add(String.format(Locale.ENGLISH,
                "%.5f,%.5f,%d",lat,lon,retryAt));
            untils.add(retryAt);
        }
        while(keep.size()>8){
            int drop=0;
            for(int i=1;i<keep.size();i++)
                if(untils.get(i)<untils.get(drop)) drop=i;
            keep.remove(drop); untils.remove(drop);
        }
        StringBuilder b=new StringBuilder();
        for(String e:keep){
            if(b.length()>0) b.append(';');
            b.append(e);
        }
        return b.toString();
    }
    // Observation time usable as evidence/cache proof:
    // present, not future-dated beyond clock skew, and
    // inside the 75 min score-age window.
    static boolean googleObsUsablePure(long obsMs,long now){
        return obsMs>0&&obsMs<=now+5*60*1000L
            &&now-obsMs<=75*60*1000L;
    }
    // Google visibility distance -> metres, explicit
    // unit only: KILOMETERS x1000, MILES x1609.34,
    // METERS as-is; anything else (missing/lowercase/
    // unknown enum) is -1 unknown, never guessed km
    // (a metres value read as km would fake clear).
    static double googleVisMetersPure(double d,String unit){
        if(Double.isNaN(d)||Double.isInfinite(d)||d<0)
            return -1;
        if("KILOMETERS".equals(unit)) return d*1000;
        if("MILES".equals(unit)) return d*1609.34;
        if("METERS".equals(unit)) return d;
        return -1;
    }
    // BMD present-weather description -> phenom (mirrors
    // JS bmdFogPhenomPure). BMD WIS2 labels are WMO BUFR
    // 0-20-003 text (verified live 2027-01-02):
    // "FOG OR ICE FOG, SKY VISIBLE/INVISIBLE" is fog at
    // the station now = exact (2); "...AT A DISTANCE..."
    // (ww40, VCFG analogue) and "...IN PATCHES" (ww41,
    // BCFG analogue) are partial (1), voting only beside
    // measured visibility under 1 km; plain exact
    // "FOG OR ICE FOG" is ww28, fog in the PRECEDING
    // hour, not now = 0 (checked first: it prefixes
    // every other fog label); shallow-fog labels
    // "PATCHES"/"MORE OR LESS CONTINUOUS" (ww11/12, no
    // FOG substring) are partial (1); MIST/HAZE = 0.
    // The old contains("FOG") scored distance, patches
    // and ceased fog all exact, and missed shallow fog.
    static int bmdFogPhenomPure(String description){
        if(description==null) return 0;
        String d=description.trim()
            .toUpperCase(Locale.ENGLISH);
        if(d.equals("FOG OR ICE FOG")) return 0;
        if(d.equals("PATCHES")
                ||d.equals("MORE OR LESS CONTINUOUS")
                ||d.contains("SHALLOW")) return 1;
        if(!d.contains("FOG")) return 0;
        if(d.contains("AT A DISTANCE")
                ||d.contains("IN PATCHES")
                ||d.contains("PATCHES OF")
                ||d.contains("PATCHY")
                ||d.contains("VICINITY")
                ||d.contains("PARTIAL")
                ||d.contains("NEARBY")) return 1;
        return 2;
    }
    // Agreed sky from key-API votes: one vote raises at most to
    // Partly Cloudy (2); two or more raise to their agreed level
    // (lower of two, middle of three). -1 = no vote.
    static double googleAgreedSky(double[] skies){
        java.util.List<Double> v=new java.util.ArrayList<>();
        for(double s:skies) if(s>=0) v.add(s);
        if(v.isEmpty()) return -1;
        if(v.size()==1) return Math.min(v.get(0),2);
        java.util.Collections.sort(v);
        return v.get(v.size()-2);
    }
    // Google Weather current conditions as one evidence row
    // {4,0,obsAtMs,visM,phenom,cloudPct}; FOG type is partial
    // (phenom 1, corroboration only). Cached 30 min per place;
    // a cached row whose obsAt is >75 min old is refetched
    // (score age factor also zeroes it). Old 3-field cache
    // format is ignored. force=true skips cache (Safe check;
    // a short row there only needs the status side effect).
    static boolean googleSkyFetch(Context ctx,SharedPreferences pr,double lat,double lon,
            double[] row,boolean force){
        double[] r=row!=null&&row.length>=6?row
            :new double[]{-1,0,0,-1,0,-1};
        r[0]=-1; r[1]=0; r[2]=0; r[3]=-1; r[4]=0; r[5]=-1;
        String key=SecretStore.get(pr,"googleDemoKey");
        if(key==null||key.length()<8) return false;
        long now=System.currentTimeMillis();
        if(!force&&now>=pr.getLong("googleVoteAt",0)&&now-pr.getLong("googleVoteAt",0)<30*60*1000L
                &&Math.abs(lat-pr.getFloat("googleVoteLat",0))<0.02
                &&Math.abs(lon-pr.getFloat("googleVoteLon",0))<0.02){
            try{
                String[] parts=pr.getString("googleVoteCache","").split(",");
                if(parts.length==6){
                    double[] c=new double[6];
                    for(int i=0;i<6;i++) c[i]=Double.parseDouble(parts[i]);
                    if(c[0]==4&&googleObsUsablePure(
                            (long)c[2],now)){
                        System.arraycopy(c,0,r,0,6);
                        return r[5]>=0||r[3]>=0;
                    }
                }
            }catch(Exception e){}
        }
        // Stale/missing-currentTime cooldown: the cached
        // row above can never pass freshness, so refetch
        // at most every 15 min for this place instead of
        // on every check (quota). A place move refetches
        // at once; force (Safe) bypasses.
        if(googleRetryBlockedForPlacePure(
                pr.getString("googleVoteRetryMap",""),
                lat,lon,now,force)
                ||(googleRetryBlockedPure(now,
                        pr.getLong("googleVoteRetryAt",0),
                        force)
                    &&Math.abs(lat-pr.getFloat(
                        "googleVoteRetryLat",0))<0.02
                    &&Math.abs(lon-pr.getFloat(
                        "googleVoteRetryLon",0))<0.02))
            return false;
        if(!googleAllowAndCount(ctx,pr,"googleWeatherCalls")){
            pr.edit().putString("googleStatus","cap").putLong("googleStatusAt",System.currentTimeMillis()).apply();
            return false; // capped: other sky votes still run
        }
        try{
            // Key in header, never in URL query (URLs get
            // logged/cached by intermediaries; headers do not).
            String url="https://weather.googleapis.com/v1/currentConditions:lookup"
                +"?location.latitude="+lat+"&location.longitude="+lon
                +"&unitsSystem=METRIC";
            JSONObject root=new JSONObject(httpGetWithHeader(
                url,"X-Goog-Api-Key",key));
            r[0]=4;
            r[2]=parseRfc3339Ms(root.optString("currentTime",""));
            if(!root.isNull("cloudCover"))
                r[5]=root.optDouble("cloudCover",-1);
            JSONObject vis=root.optJSONObject("visibility");
            if(vis!=null&&!vis.isNull("distance")){
                double d=vis.optDouble("distance",-1);
                String unit=vis.optString("unit","");
                r[3]=googleVisMetersPure(d,unit);
            }
            JSONObject cond=root.optJSONObject("weatherCondition");
            String type=cond!=null?cond.optString("type",""):"";
            r[4]=googlePhenomPure(type);
            // Missing/stale currentTime: arm the 15 min
            // refetch cooldown (this row's score age is
            // already 0, so nothing is lost by waiting);
            // a usable observation clears it.
            long retryAt=googleObsUsablePure((long)r[2],now)
                ?0:now+15*60*1000L;
            pr.edit().putString("googleStatus","ok").putLong("googleStatusAt",System.currentTimeMillis())
                .putLong("googleVoteAt",now)
                .putString("googleVoteRetryMap",
                    googleRetryMapPure(pr.getString(
                        "googleVoteRetryMap",""),
                        lat,lon,now,retryAt))
                .putLong("googleVoteRetryAt",retryAt)
                .putFloat("googleVoteRetryLat",(float)lat)
                .putFloat("googleVoteRetryLon",(float)lon)
                .putFloat("googleVoteLat",(float)lat)
                .putFloat("googleVoteLon",(float)lon)
                .putString("googleVoteCache",
                    r[0]+","+r[1]+","+r[2]+","+r[3]+","+r[4]+","+r[5])
                .apply();
            return true;
        }catch(Exception e){
            r[0]=-1;
            String m=e.getMessage()==null?"":e.getMessage();
            String st=m.startsWith("HTTP ")?m.substring(5):"error";
            // Quota was already counted for this call;
            // Cache coords/cache stay untouched here: writing
            // this place's coords over another place's cached
            // row would serve that row here after cooldown
            // (cache poisoning). Retry coords are separate.
            // a 10 min cooldown stops an error loop
            // burning the daily cap check after check.
            pr.edit().putString("googleStatus",st).putLong("googleStatusAt",System.currentTimeMillis())
                .putString("googleVoteRetryMap",
                    googleRetryMapPure(pr.getString(
                        "googleVoteRetryMap",""),lat,lon,
                        now,now+10*60*1000L))
                .putLong("googleVoteRetryAt",now+10*60*1000L)
                .putFloat("googleVoteRetryLat",(float)lat)
                .putFloat("googleVoteRetryLon",(float)lon)
                .apply();
            return false;
        }
    }
    // Places API (New) request with the demo key in the header (never
    // in a logged URL). body=null means GET (Place Details).
    static String httpGooglePlaces(String url,String body,String key,String fieldMask)
            throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(8000); con.setReadTimeout(10000);
        con.setRequestProperty("Accept-Encoding","gzip");
        con.setRequestProperty("User-Agent","Instaweather/3.41 (personal weather app)");
        con.setRequestProperty("X-Goog-Api-Key",key);
        if(fieldMask!=null) con.setRequestProperty("X-Goog-FieldMask",fieldMask);
        if(body!=null){
            con.setRequestMethod("POST");
            con.setRequestProperty("Content-Type","application/json");
            con.setDoOutput(true);
            OutputStream os=con.getOutputStream();
            os.write(body.getBytes("UTF-8")); os.close();
        }
        InputStream in=null;
        try{
            int rc=con.getResponseCode();
            if(rc<200||rc>=300) throw new Exception("HTTP "+rc);
            in=con.getInputStream();
            String enc=con.getContentEncoding();
            if(enc!=null&&enc.toLowerCase(Locale.US).contains("gzip"))
                in=new java.util.zip.GZIPInputStream(in);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[8192]; int n;
            long deadline=System.currentTimeMillis()+25000;
            while((n=in.read(buf))>0){
                out.write(buf,0,n);
                if(out.size()>4*1024*1024) throw new Exception("response too large");
                if(System.currentTimeMillis()>deadline) throw new Exception("request timed out");
            }
            return out.toString("UTF-8");
        }finally{
            try{if(in!=null)in.close();}catch(Exception e){}
            try{con.disconnect();}catch(Exception e){}
        }
    }

    // v3.31 refresh speed: side fetches run in parallel with the main
    // fetch and are joined against one deadline. Foreground (pull /
    // app open) waits at most ~9 s total for side data; background
    // waits ~30 s, effectively as before, so alert accuracy there is
    // unchanged. A side fetch that misses the deadline is treated
    // exactly like a failed fetch today (default/null), and its
    // thread may still finish and refresh its cache for next time.
    static final long FG_DEADLINE_MS=9000;
    static final long BG_DEADLINE_MS=30000;
    static boolean joinUntil(Thread t,long deadlineMs){
        if(t==null) return true;
        long wait=deadlineMs-System.currentTimeMillis();
        if(wait>0){ try{ t.join(wait); }catch(Exception e){} }
        return !t.isAlive();
    }
    // Stale-data age label (pure, unit-tested): null while fresh
    // (<=10 min), then "Updated 25 min ago" / "Updated 6 hours ago"
    // / "Updated 2 days ago", so old data never looks current.
    static String staleAgeLabel(long ageMs){
        if(ageMs<=10*60*1000L) return null;
        long min=ageMs/60000L;
        if(min<60) return "Updated "+min+" min ago";
        long hr=min/60;
        if(hr<24) return "Updated "+hr+(hr==1?" hour ago":" hours ago");
        long day=hr/24;
        return "Updated "+day+(day==1?" day ago":" days ago");
    }

    // If location permission + provider on and moved >2km, update main location.
    public static boolean maybeAutoUpdateLocation(Context ctx){
        if(p(ctx).getBoolean("manualPlace",false)) return false; // searched place sticks until Update Location
        try{
            if(ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED
               && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED) return false;
            LocationManager lm=(LocationManager)ctx.getSystemService(Context.LOCATION_SERVICE);
            Location best=null;
            String[] providers={LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER,LocationManager.PASSIVE_PROVIDER};
            for(String prov:providers){
                try{
                    if(!lm.isProviderEnabled(prov)) continue;
                    Location l=lm.getLastKnownLocation(prov);
                    if(l==null) continue;
                    long age=System.currentTimeMillis()-l.getTime();
                    if(age<0||age>15*60*1000) continue; // stale/future: never switch
                    if(!l.hasAccuracy()||l.getAccuracy()>200) continue;
                    if(best==null||l.getTime()>best.getTime()) best=l;
                }catch(Exception e){}
            }
            if(best==null) return false;
            SharedPreferences pr=p(ctx);
            if(!pr.contains("lat")){ saveLocation(ctx,best); bgPlaceName(ctx,best); return true; }
            float[] d=new float[1];
            Location.distanceBetween(pr.getFloat("lat",23.8103f),pr.getFloat("lon",90.4125f),best.getLatitude(),best.getLongitude(),d);
            if(d[0]>2000){ saveLocation(ctx,best); bgPlaceName(ctx,best); return true; }
        }catch(Exception e){}
        return false;
    }
    static void bgPlaceName(final Context ctx,final Location loc){
        new Thread(new Runnable(){public void run(){
            updatePlaceName(ctx,loc.getLatitude(),loc.getLongitude()); }}).start();
    }
    // Clear previous-weather + alert-dedupe state so a move never looks like
    // a sudden change at the old place.
    static void resetWeatherState(SharedPreferences pr,SharedPreferences.Editor ed){
        ed.remove("lastTemp").remove("lastFeels").remove("lastCode")
          .remove("lastFogState").remove("fogHeldAt")
          .remove("lastFogEvalAt")
          .remove("lastPrecip").remove("stableCode").remove("stableAt").remove("lastAqi").remove("lastAqiAt").remove("lastCheck").remove("lastGustNext").remove("lastPm25");
        for(String k:pr.getAll().keySet())
            if(k.startsWith("alert_")||k.startsWith("alertsev_")
               ||k.startsWith("serverAlert_")) ed.remove(k);
        // Held alerts belong to the old place: never buzz
        // them after a far move as if they were here.
        ed.remove("localPending");
        ed.remove("serverAlertId").remove("serverAlertType")
          .remove("serverAlertAt").remove("serverAlertDelivered")
          .remove("serverAlertIds").remove("serverEventIds")
          .remove("serverEventId").remove("localEventIds");
        // v4.95 place reset notify hash: the central
        // duplicate gate must reset with the place too, or
        // the same title+body at the NEW place inside
        // 30 min was suppressed as an old-place duplicate.
        ed.remove("lastNotifyHash").remove("lastNotifyHashes")
          .remove("lastNotifyAt");
        // Tray/own registries are old-place alert ids too:
        // keeping them could suppress or mislabel a new-place
        // alert that reuses an id/nid.
        ed.remove("trayAlertIds").remove("ownNotifIds");
        // Old place UI must not look fresh at the new place.
        try{
            String uiS=pr.getString("uiData","");
            if(uiS.length()>0){
                JSONObject ui=new JSONObject(uiS);
                ui.put("fetchedAt",0);
                ed.putString("uiData",ui.toString());
            }
        }catch(Exception e){}
    }
    static boolean movedFar(SharedPreferences pr,double lat,double lon){
        if(!pr.contains("lat")) return true;
        float[] d=new float[1];
        Location.distanceBetween(pr.getFloat("lat",23.8103f),pr.getFloat("lon",90.4125f),lat,lon,d);
        return d[0]>2000;
    }
    static boolean validLatLon(double lat,double lon){
        return !Double.isNaN(lat)&&!Double.isNaN(lon)
            &&lat>=-90&&lat<=90&&lon>=-180&&lon<=180&&!(lat==0&&lon==0);
    }
    public static void saveLocation(Context ctx,Location loc){
        if(loc==null||!validLatLon(loc.getLatitude(),loc.getLongitude())) return;
        SharedPreferences pr=p(ctx);
        boolean far=movedFar(pr,loc.getLatitude(),loc.getLongitude());
        // Save coordinates FIRST (before the slow reverse geocode), so a
        // check running meanwhile already uses the new place.
        SharedPreferences.Editor ed=pr.edit()
            .putFloat("lat",(float)loc.getLatitude())
            .putFloat("lon",(float)loc.getLongitude())
            .putFloat("locAccuracy",loc.hasAccuracy()?loc.getAccuracy():-1f)
            .putLong("locTime",loc.getTime()>0?loc.getTime():System.currentTimeMillis())
            .putBoolean("manualPlace",false);
        // v4.94: queue/dedupe reset under SHOW_LOCK so a
        // concurrent flush/enqueue cannot resurrect old-place
        // alerts after the reset.
        synchronized(PendingAlerts.SHOW_LOCK){
            if(far){ resetWeatherState(pr,ed);
                ed.putLong("placeGen",pr.getLong("placeGen",0)+1); }
            ed.commit();
        }
        if(far) Outage.journalAdd(ctx,"place","",0,"",
            "location place changed");
        PushReceiver.syncAsync(ctx,true,false); // place change -> server
    }
    // Slow reverse-geocode, run AFTER weather is already shown.
    public static void updatePlaceName(Context ctx,double lat,double lon){
        String place=placeName(ctx,lat,lon);
        SharedPreferences pr=p(ctx);
        // A slow geocode for an old place must not rename the new place.
        if(Math.abs(pr.getFloat("lat",0)-lat)>0.002||Math.abs(pr.getFloat("lon",0)-lon)>0.002) return;
        pr.edit().putString("place",place).apply();
        // Keep cached UI place in sync without a full refetch.
        try{
            String uiS=pr.getString("uiData",null);
            if(uiS!=null){ JSONObject ui=new JSONObject(uiS); ui.put("place",place);
                pr.edit().putString("uiData",ui.toString()).apply(); }
        }catch(Exception e){}
    }
    // Place chosen in search: sticks (no auto-switch) until Update Location.
    public static void saveManualPlace(Context ctx,double lat,double lon,String place){
        if(!validLatLon(lat,lon)||place==null||place.length()==0) return;
        SharedPreferences pr=p(ctx);
        boolean far=movedFar(pr,lat,lon);
        SharedPreferences.Editor ed=pr.edit()
            .putFloat("lat",(float)lat).putFloat("lon",(float)lon)
            .putString("place",place)
            .putFloat("locAccuracy",-1f)
            .putLong("locTime",System.currentTimeMillis())
            .putBoolean("manualPlace",true);
        synchronized(PendingAlerts.SHOW_LOCK){
            if(far){ resetWeatherState(pr,ed);
                ed.putLong("placeGen",pr.getLong("placeGen",0)+1); }
            ed.commit();
        }
        Outage.journalAdd(ctx,"place","",0,"",
            "manual place: "+place);
        PushReceiver.syncAsync(ctx,true,false); // place change -> server
    }
    // 64 districts: Bangla name, HQ lat, HQ lon (fallback when reverse geocode fails)
    static final Object[][] DISTRICTS={
        {"Bagerhat",22.6516,89.7859},{"Bandarban",22.1953,92.2184},{"Barguna",22.1596,90.1218},
        {"Barishal",22.7010,90.3535},{"Bhola",22.6859,90.6482},{"Bogura",24.8510,89.3711},
        {"Brahmanbaria",23.9571,91.1119},{"Chandpur",23.2333,90.6667},{"Chattogram",22.3569,91.7832},
        {"Chuadanga",23.6400,88.8500},{"Cumilla",23.4607,91.1809},{"Cox's Bazar",21.4272,92.0058},
        {"Dhaka",23.8103,90.4125},{"Dinajpur",25.6279,88.6332},{"Faridpur",23.6070,89.8429},
        {"Feni",23.0159,91.3976},{"Gaibandha",25.3288,89.5281},{"Gazipur",23.9999,90.4203},
        {"Gopalganj",23.0050,89.8267},{"Habiganj",24.3745,91.4155},{"Jamalpur",24.9375,89.9375},
        {"Jashore",23.1667,89.2167},{"Jhalokati",22.6406,90.1987},{"Jhenaidah",23.5448,89.1539},
        {"Joypurhat",25.0968,89.0377},{"Khagrachhari",23.1193,91.9847},{"Khulna",22.8456,89.5403},
        {"Kishoreganj",24.4260,90.9821},{"Kurigram",25.8054,89.6362},{"Kushtia",23.9013,89.1205},
        {"Lakshmipur",22.9425,90.8412},{"Lalmonirhat",25.9923,89.2847},{"Madaripur",23.1641,90.1897},
        {"Magura",23.4855,89.4198},{"Manikganj",23.8644,90.0047},{"Meherpur",23.7623,88.6318},
        {"Moulvibazar",24.4829,91.7774},{"Munshiganj",23.5422,90.5305},{"Mymensingh",24.7471,90.4203},
        {"Naogaon",24.7936,88.9318},{"Narail",23.1725,89.5127},{"Narayanganj",23.6238,90.5000},
        {"Narsingdi",23.9223,90.7151},{"Natore",24.4206,88.9854},{"Netrokona",24.8700,90.7279},
        {"Nilphamari",25.9310,88.8560},{"Noakhali",22.8246,91.1017},{"Pabna",24.0064,89.2372},
        {"Panchagarh",26.3411,88.5542},{"Patuakhali",22.3596,90.3299},{"Pirojpur",22.5841,89.9720},
        {"Rajbari",23.7574,89.6444},{"Rajshahi",24.3745,88.6042},{"Rangamati",22.7324,92.2985},
        {"Rangpur",25.7439,89.2752},{"Satkhira",22.7185,89.0705},{"Shariatpur",23.2423,90.4348},
        {"Sherpur",25.0205,90.0153},{"Sirajganj",24.4533,89.7007},{"Sunamganj",25.0658,91.3950},
        {"Sylhet",24.9045,91.8611},{"Tangail",24.2513,89.9167},{"Thakurgaon",26.0337,88.4617},
        {"Chapai Nawabganj",24.5965,88.2775}
    };
    public static String nearestDistrict(double lat,double lon){
        String best=null; double bestD=Double.MAX_VALUE; float[] d=new float[1];
        for(Object[] row:DISTRICTS){
            Location.distanceBetween(lat,lon,(Double)row[1],(Double)row[2],d);
            if(d[0]<bestD){bestD=d[0];best=(String)row[0];}
        }
        return best;
    }
    // Place name via internet reverse geocode (Nominatim, Bangla). Android Geocoder
    // is unreliable in the HarmonyOS container (returns division "ঢাকা" for Munshiganj),
    // so it is NOT used. Fallback: nearest of 64 districts.
    public static String placeName(Context ctx,double lat,double lon){
        try{
            String url="https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat="+lat+"&lon="+lon
                +"&zoom=14&addressdetails=1&accept-language=en";
            JSONObject root=new JSONObject(httpGetRetry(url));
            JSONObject addr=root.optJSONObject("address");
            if(addr!=null){
                String area=addr.optString("suburb","");
                if(area.isEmpty()) area=addr.optString("neighbourhood","");
                if(area.isEmpty()) area=addr.optString("village","");
                if(area.isEmpty()) area=addr.optString("town","");
                String city=addr.optString("city","");
                String district=addr.optString("state_district","");
                district=district.replace(" District","").trim();
                String main=!city.isEmpty()?city:district;
                if(!area.isEmpty()&&!main.isEmpty()&&!area.equals(main)) return area+", "+main;
                if(!main.isEmpty()) return main;
                if(!area.isEmpty()) return area;
            }
            String name=root.optString("name","");
            if(!name.isEmpty()) return name;
        }catch(Exception e){}
        String dist=nearestDistrict(lat,lon);
        if(dist!=null) return dist+" District";
        return String.format(Locale.US,"%.4f, %.4f",lat,lon);
    }

    static class Alert{String key;int sev;String text;String hazard;
        long expiresAt;String titlePlace="";
        Alert(String k,int s,String t){key=k;sev=s;text=t;
            hazard=hazardForKey(k,s,t);
            if(k!=null&&k.startsWith("dual_")){
                int c=t==null?-1:t.indexOf(':');
                if(c>0) titlePlace=t.substring(0,c).trim();
            }
            if(k!=null&&k.startsWith("route_")){
                hazard=hazardFromText("",t);
                if(k.equals("route_departure")
                        &&hazard.equals("thunderstorm_now"))
                    hazard="thunderstorm_coming";
            }
        }}


    // ---- v3.3: route destination (priority emergency updates) ----
    public static void saveRoute(Context ctx,double lat,double lon,String name){
        if(!validLatLon(lat,lon)||name==null||name.length()==0) return;
        // A new route must not inherit the old route's departure time,
        // departure dedupe, emergency dedupe, or offline cache.
        p(ctx).edit().putFloat("routeLat",(float)lat).putFloat("routeLon",(float)lon)
            .putString("routeName",name).putLong("routeSetAt",System.currentTimeMillis())
            .remove("routeCache").remove("routeDepartAt").remove("departAlertFor")
            .remove("alert_route_emergency").remove("alertsev_route_emergency")
            .remove("alert_route_departure").remove("alertsev_route_departure")
            .apply();
        Outage.journalAdd(ctx,"route","",0,"","route set: "+name);
        PushReceiver.syncAsync(ctx,true,false);
    }
    // Route expiry: 3 hours after the set departure, else 24 hours
    // after the route was set. An old route must not alert forever.
    static boolean routeExpired(SharedPreferences pr,long now){
        if(!pr.contains("routeLat")) return false;
        long departAt=pr.getLong("routeDepartAt",0);
        if(departAt>0) return now>departAt+3*3600*1000L;
        long setAt=pr.getLong("routeSetAt",0);
        return setAt>0&&now>setAt+24*3600*1000L;
    }
    static void clearRoute(SharedPreferences pr){
        pr.edit().remove("routeLat").remove("routeLon").remove("routeName")
            .remove("routeSetAt").remove("routeDepartAt").remove("departAlertFor")
            .remove("routeCache")
            .remove("alert_route_emergency").remove("alertsev_route_emergency")
            .remove("alert_route_departure").remove("alertsev_route_departure")
            .apply();
    }
    // GET with the API key in a header. Providers that only
    // accept query keys (WeatherAPI, OpenWeather, Barikoi,
    // Xweather) still use query over HTTPS; those URLs are
    // never logged and error messages carry only HTTP codes.
    static String httpGetKey(String url,String key) throws Exception{
        return httpGetWithHeader(url,"Ocp-Apim-Subscription-Key",key);
    }
    static String httpGetWithHeader(String url,String header,
            String key) throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(6000); con.setReadTimeout(8000);
        con.setRequestProperty("User-Agent","Instaweather/3.41 (personal weather app)");
        con.setRequestProperty(header,key);
        try{
            int rc=con.getResponseCode();
            if(rc<200||rc>=300) throw new Exception("HTTP "+rc);
            InputStream in=con.getInputStream();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[8192]; int n;
            long deadline=System.currentTimeMillis()+20000;
            try{
                while((n=in.read(buf))>0){ out.write(buf,0,n);
                    if(out.size()>2*1024*1024) throw new Exception("too large");
                    if(System.currentTimeMillis()>deadline)
                        throw new Exception("timed out"); }
            }finally{ try{in.close();}catch(Exception e){} }
            return out.toString("UTF-8");
        }finally{ try{con.disconnect();}catch(Exception e){} }
    }
    // Rainbow nowcast (1km, 1-min) when an API key is saved; any failure
    // silently falls back to Open-Meteo buckets. Returns 4x15min mm or null.
    // Official endpoint: /nowcast/v1/precip-global/{lon}/{lat} with the
    // Ocp-Apim-Subscription-Key header; response "forecast" rows carry
    // timestampBegin (epoch seconds) and precipRate (mm/h). Results and
    // failures are cached 10 minutes (Rainbow updates every 10 minutes),
    // so the 5-minute check chain uses about 4,320 calls a month, well
    // under the 10,000 free-plan limit. Last result is kept in
    // rainbowStatus so Settings can show whether Rainbow really answers.
    // Pure helper (unit-tested by tests/selfcheck): build 4 now-aligned
    // 15-minute buckets (mm) from per-minute precipRate rows (mm/h).
    // Returns null when coverage of the next 60 minutes is sparse
    // (<30 minute-rows), so the caller falls back to Open-Meteo
    // instead of trusting a near-empty Rainbow answer.
    static double[] rainbowBucketsFromMinutes(long[] tsSec,double[] rates,long nowSec){
        if(tsSec==null||rates==null) return null;
        double[] b=new double[4];
        boolean[] seen=new boolean[60];
        int covered=0;
        for(int i=0;i<tsSec.length&&i<rates.length;i++){
            long minute=(tsSec[i]-nowSec)/60;
            if(tsSec[i]<nowSec&&nowSec-tsSec[i]<60) minute=0; // current minute row
            if(minute<0||minute>=60) continue;
            if(!seen[(int)minute]){ seen[(int)minute]=true; covered++; }
            double rate=rates[i];
            if(rate<0||Double.isNaN(rate)) rate=0;
            b[(int)minute/15]+=rate/60.0; // mm/h for 1 minute -> mm
        }
        if(covered<30) return null; // sparse: Open-Meteo is safer
        return b;
    }
    static double[] rainbowBuckets(Context ctx,double lat,double lon){
        android.content.SharedPreferences pr=p(ctx);
        String key=SecretStore.get(pr,"rainbowKey");
        if(key==null||key.length()<8) return null;
        long now=System.currentTimeMillis();
        long cacheAt=pr.getLong("rainbowCacheAt",0);
        if(cacheAt>0&&now>=cacheAt&&now-cacheAt<10*60*1000L
                &&Math.abs(lat-pr.getFloat("rainbowCacheLat",0))<0.02
                &&Math.abs(lon-pr.getFloat("rainbowCacheLon",0))<0.02){
            String cached=pr.getString("rainbowCache","");
            if(cached==null||cached.length()==0) return null;
            // v2 cache holds raw minute rows, so a cache read minutes
            // later is TIME-SHIFTED to now instead of pretending the
            // fetch moment is still "now" (rain up to 10 min late).
            if(!cached.startsWith("m2:")) return null; // old format: fall back this once, v2 written after expiry
            try{
                String[] rows=cached.substring(3).split(";");
                long[] ts=new long[rows.length]; double[] rt=new double[rows.length];
                int n=0;
                for(String row:rows){
                    int c=row.indexOf(':'); if(c<0) continue;
                    ts[n]=Long.parseLong(row.substring(0,c));
                    rt[n]=Double.parseDouble(row.substring(c+1)); n++;
                }
                long[] ts2=new long[n]; double[] rt2=new double[n];
                System.arraycopy(ts,0,ts2,0,n); System.arraycopy(rt,0,rt2,0,n);
                return rainbowBucketsFromMinutes(ts2,rt2,now/1000);
            }catch(Exception e){ return null; }
        }
        if(!ledgerAllowAndCount(ctx,"rainbow")){
            // App share (4500) spent; server keeps its 5000 share.
            // Null = Open-Meteo buckets take over, as on any failure.
            pr.edit().putString("rainbowStatus","cap")
                .putLong("rainbowStatusAt",now).apply();
            return null;
        }
        try{
            String url="https://api.rainbow.ai/nowcast/v1/precip-global/"+lon+"/"+lat;
            JSONObject root=new JSONObject(httpGetKey(url,key));
            JSONArray data=root.optJSONArray("forecast");
            if(data==null||data.length()==0) throw new Exception("nodata");
            long nowSec=now/1000;
            StringBuilder cache=new StringBuilder("m2:");
            long[] ts=new long[data.length()]; double[] rt=new double[data.length()];
            int n=0;
            for(int i=0;i<data.length();i++){
                JSONObject o=data.optJSONObject(i); if(o==null) continue;
                long t=o.optLong("timestampBegin",0);
                if(t==0) continue;
                double rate=o.optDouble("precipRate",0);
                if(rate<0||Double.isNaN(rate)) rate=0;
                ts[n]=t; rt[n]=rate; n++;
                // Cache rows covering now..now+70min so time-shifting
                // still has a full next hour near cache expiry.
                if(t>=nowSec-60&&t<nowSec+70*60){
                    if(cache.length()>3) cache.append(';');
                    cache.append(t).append(':').append(rate);
                }
            }
            if(n==0) throw new Exception("nodata");
            long[] ts2=new long[n]; double[] rt2=new double[n];
            System.arraycopy(ts,0,ts2,0,n); System.arraycopy(rt,0,rt2,0,n);
            double[] b=rainbowBucketsFromMinutes(ts2,rt2,nowSec);
            pr.edit().putLong("rainbowCacheAt",now)
                .putFloat("rainbowCacheLat",(float)lat)
                .putFloat("rainbowCacheLon",(float)lon)
                .putString("rainbowCache",b==null?"":cache.toString())
                .putString("rainbowStatus",b==null?"nodata":"ok")
                .putLong("rainbowStatusAt",now).apply();
            // Shadow pending: buckets only, no real prob.
            try{ if(b!=null) ShadowProof.pending(ctx,lat,lon,
                "rainbow","rain",0,false); }catch(Throwable ignored){}
            return b; // null when sparse -> Open-Meteo fallback
        }catch(Exception e){
            String msg=e.getMessage()==null?"":e.getMessage();
            String status=msg.startsWith("HTTP ")?msg.substring(5)
                :("nodata".equals(msg)?"nodata":"error");
            pr.edit().putLong("rainbowCacheAt",now)
                .putFloat("rainbowCacheLat",(float)lat)
                .putFloat("rainbowCacheLon",(float)lon)
                .putString("rainbowCache","")
                .putString("rainbowStatus",status)
                .putLong("rainbowStatusAt",now).apply();
            return null;
        }
    }
    // Multi-model blend: ECMWF + GFS + ICON + JMA current values in
    // parallel. Median temperature, severe code only on 2-model agreement.
    static volatile String blendMembers=""; // model identity of last blend
    static double[] modelBlend(final Context ctx,final double lat,final double lon){
        final String[] models={"ecmwf_ifs","gfs_seamless","icon_seamless","jma_seamless","ukmo_seamless","meteofrance_seamless","gem_seamless","cma_grapes_global","ecmwf_aifs025"};
        final double[][] vals=new double[models.length][5]; // temp,code,precip,gust,cloud
        final boolean[] ok=new boolean[models.length];
        Thread[] th=new Thread[models.length];
        for(int i=0;i<models.length;i++){
            final int idx=i;
            th[i]=new Thread(new Runnable(){public void run(){
                try{
                    // Each model is its own Open-Meteo call: count
                    // per model, not once per blend. Capped model
                    // is skipped; <2 models = no blend, main wins.
                    if(!ledgerAllowAndCount(ctx,"openmeteo")) return;
                    String url="https://api.open-meteo.com/v1/forecast?latitude="+lat+"&longitude="+lon
                        +"&current=temperature_2m,weather_code,cloud_cover,precipitation,wind_gusts_10m"
                        +"&models="+models[idx]+"&timezone=Asia%2FDhaka";
                    JSONObject cur=new JSONObject(httpGet(url)).optJSONObject("current");
                    if(cur==null||cur.isNull("temperature_2m")) return;
                    vals[idx][0]=cur.optDouble("temperature_2m",0);
                    vals[idx][1]=cur.isNull("weather_code")?-1:cur.optInt("weather_code",-1);
                    vals[idx][2]=cur.isNull("precipitation")?0:cur.optDouble("precipitation",0);
                    vals[idx][3]=cur.isNull("wind_gusts_10m")?0:cur.optDouble("wind_gusts_10m",0);
                    vals[idx][4]=cur.isNull("cloud_cover")?-1:cur.optDouble("cloud_cover",-1);
                    ok[idx]=true;
                }catch(Exception e){}
            }}); th[i].start();
        }
        // One total deadline (not 4s per model = 36s worst case);
        // only finished threads are read, never a half-written row.
        long blendDeadline=System.currentTimeMillis()+4000;
        for(Thread t:th){
            long wait=blendDeadline-System.currentTimeMillis();
            if(wait<=0) break;
            try{ t.join(wait); }catch(Exception e){}
        }
        List<Double> temps=new ArrayList<>(), precs=new ArrayList<>(), gusts=new ArrayList<>();
        int thunderVotes=0, heavyVotes=0, rainVotes=0, n=0, cloudyVotes=0;
        List<Double> clouds=new ArrayList<>();
        for(int i=0;i<models.length;i++) if(ok[i]&&!th[i].isAlive()){
            n++; temps.add(vals[i][0]); precs.add(vals[i][2]); gusts.add(vals[i][3]);
            int c=(int)vals[i][1];
            if(isThunder(c)) thunderVotes++;
            if(c==65||c==82) heavyVotes++;
            if(isRainCode(c)) rainVotes++;
            if(c==3) cloudyVotes++;
            if(vals[i][4]>=0) clouds.add(vals[i][4]);
        }
        // Shadow pending per model that actually arrived;
        // no real probability/onset, so hasProb=false.
        try{ for(int i=0;i<models.length;i++) if(ok[i]&&!th[i].isAlive())
            ShadowProof.pending(ctx,lat,lon,"om_"+models[i],"rain",0,false);
        }catch(Throwable ignored){}
        if(n<2){ blendMembers=""; return null; }
        Collections.sort(temps); Collections.sort(precs); Collections.sort(gusts);
        // Outlier rejection: a model >4C from the median never
        // moves the canonical temperature, and is not a blend
        // member (server parity: members = filtered models).
        double med0=temps.get(temps.size()/2);
        List<Double> inT=new ArrayList<>();
        for(double t:temps) if(Math.abs(t-med0)<=4) inT.add(t);
        if(inT.size()<2){ blendMembers=""; return null; }
        StringBuilder mb=new StringBuilder();
        for(int i=0;i<models.length;i++) if(ok[i]&&!th[i].isAlive()
                &&Math.abs(vals[i][0]-med0)<=4){
            if(mb.length()>0) mb.append(","); mb.append(models[i]); }
        blendMembers=mb.toString();
        double medT=inT.get(inT.size()/2);
        if(inT.get(inT.size()-1)-inT.get(0)>7) medT=Double.NaN; // inliers disagree: keep main
        double codeVote=thunderVote(thunderVotes,n)?95:heavyVotes>=2?65:rainVotes>=3?63:-1;
        // Trimmed mean: drop lowest+highest cloud outlier (one model
        // saying 0% or 100% alone must not flip the sky status).
        double cloudMean=-1;
        if(!clouds.isEmpty()){
            Collections.sort(clouds);
            int lo=clouds.size()>=6?1:0, hi=clouds.size()>=6?clouds.size()-1:clouds.size();
            double sum=0; for(int i=lo;i<hi;i++) sum+=clouds.get(i);
            cloudMean=sum/(hi-lo);
        }
        return new double[]{medT,codeVote,precs.get(precs.size()/2),gusts.get(gusts.size()/2),n,cloudMean,cloudyVotes,thunderVotes};
    }

    // Temperature accuracy gate (pure, mirrors server): a
    // >=3C blend-median jump is rejected (last accepted stays
    // canonical) unless fresh METAR confirms same direction
    // >=2C; 1C uncertain hold, flat/opposite veto. Returns
    // {canonical, alert 1/0, hold 1/0}. No clamp/smoothing.
    static double[] tempGatePure(double cand,double acc,long accAt,
            long now,double mTemp,long mObs,double mPrev,long mPrevObs){
        if(Double.isNaN(cand)) return new double[]{acc,0,1};
        if(Double.isNaN(acc)||accAt<=0||now-accAt>60*60*1000L)
            return new double[]{cand,0,0};
        double d=cand-acc;
        if(Math.abs(d)<3.0) return new double[]{cand,0,0};
        double dir=d>0?1:-1;
        if(!Double.isNaN(mTemp)&&mObs>0&&now-mObs<=90*60*1000L
                &&now-mObs>=-5*60*1000L&&!Double.isNaN(mPrev)
                &&mPrevObs>0&&mObs-mPrevObs>=15*60*1000L
                &&mObs-mPrevObs<=105*60*1000L){
            double md=(mTemp-mPrev)*dir;
            if(md>=2) return new double[]{cand,1,0};
            return new double[]{acc,0,1};
        }
        return new double[]{acc,0,1};
    }
    // METAR temp pair (latest + previous, VGHS only,
    // observation times). Trigger-only. {temp,obs,prev,prevObs}
    static double[] metarTempPair(final double lat,final double lon){
        final double[] out={Double.NaN,0,Double.NaN,0};
        Thread t=new Thread(new Runnable(){public void run(){
            try{
                String url="https://aviationweather.gov/api/data/metar?bbox="
                    +String.format(Locale.ENGLISH,"%.2f,%.2f,%.2f,%.2f",
                        lat-0.9,lon-0.9,lat+0.9,lon+0.9)
                    +"&format=json&hours=3";
                JSONArray arr=new JSONArray(httpGet(url));
                double best=1e9; long bestObs=0;
                double bestTemp=Double.NaN;
                boolean bestConflict=false;
                for(int i=0;i<arr.length();i++){
                    JSONObject o=arr.optJSONObject(i); if(o==null) continue;
                    double la=o.optDouble("lat",999), lo=o.optDouble("lon",999);
                    if(!validLatLon(la,lo)||o.isNull("temp")
                        ||!"VGHS".equals(o.optString("icaoId",""))) continue; // VGHS only, never nearest other station
                    float[] dd=new float[1];
                    android.location.Location.distanceBetween(lat,lon,la,lo,dd);
                    long obs=o.optLong("obsTime",0);
                    // Latest observation wins (all VGHS rows share
                    // lat/lon, distance cannot order them).
                    // Equal-obsTime conflicting temps are
                    // unknown (NaN), never JSON-order
                    // first-wins (JS metarPairPick parity).
                    if(dd[0]<=90000&&obs>bestObs){
                        best=dd[0]; bestObs=obs;
                        bestTemp=o.optDouble("temp",Double.NaN);
                        bestConflict=false;
                    }else if(dd[0]<=90000&&obs==bestObs
                            &&o.optDouble("temp",Double.NaN)
                                !=bestTemp)
                        bestConflict=true;
                }
                if(best>90000||bestObs<=0) return;
                out[0]=bestConflict?Double.NaN:bestTemp;
                out[1]=bestObs*1000L;
                String id="VGHS";
                boolean prevConflict=false;
                for(int i=0;i<arr.length();i++){
                    JSONObject o=arr.optJSONObject(i); if(o==null) continue;
                    if(!id.equals(o.optString("icaoId",""))||o.isNull("temp")) continue;
                    long obs=o.optLong("obsTime",0)*1000L;
                    long gap=(long)out[1]-obs;
                    if(gap<15*60*1000L||gap>105*60*1000L)
                        continue;
                    double tp=o.optDouble("temp",Double.NaN);
                    if(out[3]==0||obs>out[3]){
                        out[2]=tp; out[3]=obs;
                        prevConflict=false;
                    }else if(obs==out[3]&&tp!=out[2])
                        prevConflict=true;
                }
                if(prevConflict) out[2]=Double.NaN;
            }catch(Exception e){}
        }}); t.start();
        try{ t.join(4000); }catch(Exception e){}
        return t.isAlive()?new double[]{Double.NaN,0,Double.NaN,0}:out;
    }
    // Real station observation (METAR, aviationweather.gov, no
    // key): latest obs per station first, then nearest station
    // within 90 km with obs <=75 min old. Returns one evidence
    // row {0,distKm,obsAtMs,visM,phenom,cloudPct,visObsMs,
    // phenomObsMs,cloudObsMs,cloudDistKm}, kind -1 = absent.
    // Borrowed cloud keeps its own obs/dist (cols 8-9), so
    // fogSkyPure never ages/weights it as the pick's.
    // Distance/age weighting happens in fogSkyPure
    // (a 36 km station alone can no longer force local FOG).
    // Deterministic equal tier+distance tie-break
    // (HashMap order must not decide, JS parity):
    // phenom desc, vis asc (missing last), cloud desc,
    // newest obs, station id. Rows {distM,obsMs,visM,
    // phenom,cloudPct}.
    static boolean metarPickBetterPure(double[] a,String aId,
            double[] b,String bId){
        if(b==null) return true;
        if(a[3]!=b[3]) return a[3]>b[3];
        double av=a[2]>=0?a[2]:Double.POSITIVE_INFINITY;
        double bv=b[2]>=0?b[2]:Double.POSITIVE_INFINITY;
        if(av!=bv) return av<bv;
        if(a[4]!=b[4]) return a[4]>b[4];
        if(a[1]!=b[1]) return a[1]>b[1];
        return aId.compareTo(bId)<0;
    }
    // BMD equal tier+distance tie-break (JS parity):
    // fogDesc desc, vis asc (missing last), cloud desc,
    // newest field rep, station id. Row {distM,maxRep,
    // visM,cloudPct,fogPhenom,visRep,cloudRep,pwRep,...}.
    static boolean bmdPickBetterPure(double[] a,String aId,
            double[] b,String bId){
        if(b==null) return true;
        if(a[4]!=b[4]) return a[4]>b[4];
        double av=a[2]>=0?a[2]:Double.POSITIVE_INFINITY;
        double bv=b[2]>=0?b[2]:Double.POSITIVE_INFINITY;
        if(av!=bv) return av<bv;
        if(a[3]!=b[3]) return a[3]>b[3];
        double ar=Math.max(a[5],Math.max(a[7],a[6]));
        double br=Math.max(b[5],Math.max(b[7],b[6]));
        if(ar!=br) return ar>br;
        return aId.compareTo(bId)<0;
    }
    static double[] metarSky(final double lat,final double lon){
        final double[] out={-1,0,0,-1,0,-1,0,0,0,0};
        Thread t=new Thread(new Runnable(){public void run(){
            try{
                String url="https://aviationweather.gov/api/data/metar?bbox="
                    +String.format(Locale.ENGLISH,"%.2f,%.2f,%.2f,%.2f",
                        lat-0.9,lon-0.9,lat+0.9,lon+0.9)+"&format=json";
                JSONArray arr=new JSONArray(httpGet(url));
                long now=System.currentTimeMillis();
                // station -> {distM,obsMs,visM,phenom,cloudPct}
                Map<String,double[]> latest=new HashMap<>();
                for(int i=0;i<arr.length();i++){
                    JSONObject o=arr.optJSONObject(i); if(o==null) continue;
                    double la=o.optDouble("lat",999), lo=o.optDouble("lon",999);
                    if(!validLatLon(la,lo)) continue;
                    float[] d=new float[1];
                    android.location.Location.distanceBetween(lat,lon,la,lo,d);
                    if(d[0]>90000) continue;
                    long obs=o.optLong("obsTime",0)*1000L;
                    if(obs<=0||obs>now+5*60*1000L) continue;
                    String id=o.optString("icaoId","");
                    if(id.length()==0)
                        id=o.optString("stationId","");
                    if(id.length()==0)
                        id=o.optString("name","");
                    if(id.length()==0) id=Math.round(la*1000)
                        +","+Math.round(lo*1000);
                    // visib may be the string "10+": parse
                    // it, never optDouble (fell back to -1).
                    double v=metarVisibM(o.opt("visib"));
                    String wx=o.optString("wxString","");
                    int ph=metarPhenom(wx);
                    double cl=metarCloudPct(
                        o.optString("cover",""),
                        o.optJSONArray("clouds"));
                    // CAVOK: visibility >=10 km and no
                    // significant cloud, even when the JSON
                    // visib/cover/clouds fields are absent.
                    boolean cavok="CAVOK".equalsIgnoreCase(
                            o.optString("cover",""));
                    if(!cavok) for(String tok:wx.trim().split("\\s+"))
                        if(tok.equalsIgnoreCase("CAVOK")){
                            cavok=true; break;
                        }
                    if(cavok){
                        if(v<0) v=10000;
                        if(cl<0) cl=0;
                    }
                    double[] rec={d[0],obs,v,ph,cl};
                    double[] prev=latest.get(id);
                    if(prev==null||obs>prev[1]){
                        latest.put(id,rec);
                    }else if(obs==prev[1]){
                        // Equal-obsTime duplicates merge
                        // deterministically (JSON order
                        // must not decide, JS parity):
                        // lowest present vis, highest
                        // phenom/cloud, farthest distance.
                        double mv=prev[2]>=0&&v>=0
                            ?Math.min(prev[2],v)
                            :Math.max(prev[2],v);
                        latest.put(id,new double[]{
                            Math.max(prev[0],d[0]),obs,mv,
                            Math.max(prev[3],ph),
                            Math.max(prev[4],cl)});
                    }
                }
                // Evidence tier before distance: a nearest
                // fresh obs with no usable field (no vis,
                // no exact FG, no cloud) is a zero-vote row
                // and must not shadow a farther station
                // with real fog/vis evidence; cloud-only
                // ranks below fog/vis evidence. Within a
                // tier nearest wins, equal distance by
                // metarPickBetterPure. Row format unchanged.
                double[] best=null; String bestId=null;
                int bestTier=3;
                double[] cloudCand=null; String cloudCandId=null;
                for(Map.Entry<String,double[]> e:latest.entrySet()){
                    double[] rec=e.getValue();
                    long obs=(long)rec[1];
                    if(!obsFreshPure(obs,now,75L*60*1000)) continue;
                    double v=rec[2],cl=rec[4];
                    int ph=(int)rec[3];
                    int tier=(v>=0||ph==2)?1:cl>=0?2:3;
                    if(tier>=3) continue;
                    double d=rec[0];
                    // Beyond 45 km fog/vis weight is zero:
                    // such a row must not shadow a nearer
                    // cloud-only station (demote to tier 2,
                    // nearest then wins).
                    if(tier==1&&d>45000) tier=2;
                    if(cl>=0&&d<=45000&&(cloudCand==null
                            ||d<cloudCand[0]
                            ||(d==cloudCand[0]
                                &&metarPickBetterPure(rec,
                                    e.getKey(),cloudCand,
                                    cloudCandId)))){
                        cloudCand=rec; cloudCandId=e.getKey();
                    }
                    if(best==null||tier<bestTier
                            ||(tier==bestTier&&(d<best[0]
                                ||(d==best[0]
                                    &&metarPickBetterPure(rec,
                                        e.getKey(),best,
                                        bestId))))){
                        bestTier=tier; best=rec;
                        bestId=e.getKey();
                    }
                }
                if(best==null) return;
                long obsMs=(long)best[1];
                double visM=best[2],cloudPct=best[4];
                int phenom=(int)best[3];
                // Picked fog/vis station may carry no cloud:
                // nearest cloud station fills cloud only,
                // fog/vis identity stays with the pick, and
                // the borrowed cloud keeps its OWN obs time
                // and distance (cols 8-9) instead of
                // borrowing the pick's freshness/weight.
                double cloudObs=obsMs,cloudDistKm=best[0]/1000.0;
                if(cloudPct<0&&cloudCand!=null){
                    cloudPct=cloudCand[4];
                    cloudObs=cloudCand[1];
                    cloudDistKm=cloudCand[0]/1000.0;
                }
                out[0]=0; out[1]=best[0]/1000.0; out[2]=obsMs;
                out[3]=visM; out[4]=phenom;
                out[5]=cloudPct;
                out[6]=obsMs; out[7]=obsMs;
                out[8]=cloudObs; out[9]=cloudDistKm;
                // Shadow sidecar only (no behaviour change): FG
                // phenom + visibility, never HZ/FU/BR alone.
                try{
                    double fogSnapFlag=-1;
                    if(visM>=0){
                        if(phenom>=1&&visM<1000) fogSnapFlag=1;
                        else if(visM>=1000&&phenom<1) fogSnapFlag=0;
                    }
                    ShadowProof.metarSnap=new double[]{best[0]/1000.0, obsMs,
                        visM, fogSnapFlag, lat, lon,
                        System.currentTimeMillis()};
                }catch(Throwable ignored){}
            }catch(Exception e){}
        }}); t.start();
        try{ t.join(2500); }catch(Exception e){}
        // Still running = no vote yet; never read a half-written out.
        return t.isAlive()?new double[]{-1,0,0,-1,0,-1}:out;
    }
    // Sky code 0-3 from real cloud cover % (WMO okta-ish bands), so a
    // cloudy sky never shows CLEAR just because one model said code 0.
    static int cloudCode(int code,double cover){
        if(code>3||cover<0) return code;
        if(cover<15) return 0;
        if(cover<40) return 1;
        if(cover<75) return 2;
        return 3;
    }

    // ---- extra Fog/Cloudy evidence ----
    // BMD WIS2 SYNOP (wis2node.bmd.gov.bd, free, no key):
    // nearest BMD station's measured visibility + total cloud
    // cover + present weather. WeatherAPI.com / OpenWeather
    // classic free vote only when the user saved their own key
    // in Safe (weatherApiKey / openWeatherKey); no key = silent
    // skip, never a hardcoded key. Returns evidence rows
    // {BMD,WeatherAPI,OpenWeather,Google}, kind -1 = absent;
    // weighting/ageing happens in fogSkyPure, so cached rows
    // keep their per-field report times and cannot vote
    // stale. Cache is 10 min fetch TTL, rows serialized
    // with their field times ("v4;...", BMD row 10 cols
    // incl. borrowed-cloud distance); an old cache
    // format is ignored and refetched, so a collapsed-
    // timestamp v2 / cloud-dist-less v3 BMD row never
    // votes again.
    static double[][] extraSkyVote(Context ctx,final double lat,final double lon){
        final SharedPreferences pr=p(ctx);
        long now=System.currentTimeMillis();
        if(now>=pr.getLong("extraVoteAt",0)&&now-pr.getLong("extraVoteAt",0)<10*60*1000L
                &&Math.abs(lat-pr.getFloat("extraVoteLat",0))<0.02
                &&Math.abs(lon-pr.getFloat("extraVoteLon",0))<0.02){
            try{
                String c=pr.getString("extraVoteCache","");
                if(c.startsWith("v4;")){
                    String[] rows=c.substring(3).split(";");
                    if(rows.length==4){
                        double[][] out=new double[4][];
                        boolean ok=true;
                        for(int i=0;i<4&&ok;i++){
                            String[] parts=rows[i].split(",");
                            if(parts.length!=6&&parts.length!=9
                                    &&parts.length!=10){
                                ok=false; break;
                            }
                            out[i]=new double[parts.length];
                            for(int k=0;k<parts.length;k++)
                                out[i][k]=Double.parseDouble(parts[k]);
                            if(out[i][0]!=-1&&out[i][0]!=i+1) ok=false;
                        }
                        if(ok) return out;
                    }
                }
            }catch(Exception e){}
        }
        final double[][] src={{-1,0,0,-1,0,-1},{-1,0,0,-1,0,-1},
            {-1,0,0,-1,0,-1},{-1,0,0,-1,0,-1}}; // BMD, WA, OW, Google
        Thread[] th=new Thread[4];
        th[0]=new Thread(new Runnable(){public void run(){
            try{
                SimpleDateFormat utc=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'",Locale.ENGLISH);
                utc.setTimeZone(TimeZone.getTimeZone("UTC"));
                String since=utc.format(new Date(System.currentTimeMillis()-6*3600*1000L));
                String url="https://wis2node.bmd.gov.bd/oapi/collections/urn:wmo:md:bd-bmd:synop/items"
                    +"?limit=600&sortby=-reportTime&f=json&bbox="
                    +String.format(Locale.ENGLISH,"%.3f,%.3f,%.3f,%.3f",lon-0.7,lat-0.6,lon+0.7,lat+0.6)
                    +"&datetime="+URLEncoder.encode(since+"/..","UTF-8");
                JSONArray feats=new JSONObject(httpGet(url)).optJSONArray("features");
                if(feats==null) return;
                // station -> {distM,maxRep,visM,cloudPct,fogPhenom,
                // visRep,cloudRep,pwRep,fogRep,cloudDistM}
                Map<String,double[]> stations=new HashMap<>();
                for(int i=0;i<feats.length();i++){
                    JSONObject f=feats.optJSONObject(i); if(f==null) continue;
                    JSONObject props=f.optJSONObject("properties");
                    JSONObject geom=f.optJSONObject("geometry");
                    if(props==null||geom==null) continue;
                    String name=props.optString("name","");
                    if(!name.equals("horizontal_visibility")&&!name.equals("cloud_cover_total")
                            &&!name.equals("present_weather")) continue;
                    JSONArray co=geom.optJSONArray("coordinates");
                    if(co==null||co.length()<2) continue;
                    double slo=co.optDouble(0,999), sla=co.optDouble(1,999);
                    if(!validLatLon(sla,slo)) continue;
                    // RFC3339 incl. fractional/offset
                    // forms (JS Date.parse parity).
                    long rep=parseRfc3339Ms(
                        props.optString("reportTime",""));
                    long nowMs=System.currentTimeMillis();
                    if(rep<=0||rep>nowMs+5*60*1000L
                            ||nowMs-rep>4*3600*1000L) continue;
                    float[] d=new float[1];
                    Location.distanceBetween(lat,lon,sla,slo,d);
                    if(d[0]>60000) continue;
                    String id=props.optString("wigos_station_identifier","");
                    if(id.length()==0) id="geo:"+Math.round(sla*1000)+","+Math.round(slo*1000);
                    double[] st=stations.get(id);
                    if(st==null){ st=new double[]{d[0],0,-1,-1,0,0,0,0,0,d[0]}; stations.put(id,st); }
                    else if(d[0]>st[0]){ st[0]=d[0]; st[9]=d[0]; }
                    double val=props.isNull("value")?Double.NaN
                        :props.optDouble("value",Double.NaN);
                    boolean valOk=!Double.isNaN(val)
                        &&!Double.isInfinite(val);
                    // Per-field newest wins: a newer report
                    // carrying only one field must not wipe
                    // the other field, and each field keeps
                    // its OWN report time (visRep/cloudRep/
                    // pwRep) so fogSkyPure ages it alone.
                    // Same station+field+reportTime
                    // duplicates merge deterministically
                    // (JSON order must not decide): lowest
                    // visibility, highest cloud, highest
                    // fog phenom wins the tie.
                    if(name.equals("horizontal_visibility")&&valOk
                            &&rep>=st[5]){
                        st[2]=rep==st[5]
                            ?(st[2]>=0&&val>=0
                                ?Math.min(st[2],val)
                                :st[2]>=0?st[2]
                                :val>=0?val
                                :Math.min(st[2],val))
                            :val;
                        st[5]=rep;
                        st[1]=Math.max(st[1],rep); }
                    else if(name.equals("cloud_cover_total")&&valOk
                            &&rep>=st[6]){
                        st[3]=rep==st[6]&&st[3]>=0
                            ?Math.max(st[3],val):val;
                        st[6]=rep;
                        st[1]=Math.max(st[1],rep); }
                    else if(name.equals("present_weather")&&rep>=st[7]){
                        // Tombstone: the newest present-weather
                        // report (any description) sets fogDesc
                        // on/off with its own timestamp; an old
                        // FOG description cannot stick past a
                        // newer non-fog report, nor vote fog
                        // hours later beside a fresh visibility.
                        int ph=bmdFogPhenomPure(
                            props.optString("description",""));
                        st[4]=rep==st[7]
                            ?Math.max(st[4],ph):ph;
                        st[7]=rep; st[8]=st[4]>0?rep:0;
                        st[1]=Math.max(st[1],rep);
                    }
                }
                long nowMs=System.currentTimeMillis();
                double[] best=null; int bestTier=3;
                String bestId=null;
                double[] cloudCand=null; String cloudCandId=null;
                for(Map.Entry<String,double[]> en:stations.entrySet()){
                    double[] st=en.getValue();
                    // Evidence tier before distance, fields
                    // fresh <=180 min and not future-dated:
                    // tier1 = fresh visibility or fresh FOG
                    // present-weather (a fog-desc-only
                    // station still counts, JS bmdPickPure),
                    // tier2 = fresh cloud only. A fresh
                    // NON-fog present-weather alone (dead
                    // vis/cloud) is a zero-vote row and must
                    // not shadow a farther real-fog station.
                    // Within a tier nearest wins, equal
                    // distance by bmdPickBetterPure.
                    if(!(st[0]>=0&&st[0]<=60000)) continue;
                    boolean freshVis=st[2]>=0&&st[5]>0
                        &&nowMs-st[5]<=180*60*1000L
                        &&st[5]<=nowMs+5*60*1000L;
                    // Exact fog desc alone is tier1; a
                    // partial (shallow/patchy/vicinity)
                    // desc votes only beside fresh vis,
                    // which is tier1 on its own.
                    boolean freshFogPw=st[4]==2&&st[7]>0
                        &&nowMs-st[7]<=180*60*1000L
                        &&st[7]<=nowMs+5*60*1000L;
                    boolean freshCloud=st[3]>=0&&st[6]>0
                        &&nowMs-st[6]<=180*60*1000L
                        &&st[6]<=nowMs+5*60*1000L;
                    int tier=(freshVis||freshFogPw)?1
                        :freshCloud?2:3;
                    if(tier>=3) continue;
                    if(tier==1&&st[0]>45000) tier=2;
                    if(freshCloud&&st[0]<=45000
                            &&(cloudCand==null
                                ||st[0]<cloudCand[0]
                                ||(st[0]==cloudCand[0]
                                    &&bmdPickBetterPure(st,
                                        en.getKey(),cloudCand,
                                        cloudCandId)))){
                        cloudCand=st; cloudCandId=en.getKey();
                    }
                    if(best==null||tier<bestTier
                            ||(tier==bestTier&&(st[0]<best[0]
                                ||(st[0]==best[0]
                                    &&bmdPickBetterPure(st,
                                        en.getKey(),best,
                                        bestId))))){
                        best=st; bestTier=tier;
                        bestId=en.getKey();
                    }
                }
                if(best==null){ pr.edit().putString("bmdStatus","nodata").putLong("bmdStatusAt",System.currentTimeMillis()).apply(); return; }
                if(cloudCand!=null&&cloudCand!=best
                        &&!(best[3]>=0&&best[6]>0
                            &&nowMs-best[6]<=180*60*1000L
                            &&best[6]<=nowMs+5*60*1000L)){
                    best=best.clone();
                    best[3]=cloudCand[3]; best[6]=cloudCand[6];
                    // Borrowed cloud keeps its own
                    // station distance for weighting.
                    best[9]=cloudCand[0];
                }
                int fogPhenom=(int)best[4];
                boolean fogDesc=fogPhenom>0;
                // Tombstone: a newer clear visibility
                // (>=1500 m reported after the fog
                // description) also turns fogDesc off, so a
                // sticky FOG description cannot outlive
                // measured clear. An OLD clear visibility
                // (visRep <= fogRep) never tombstones a
                // fresh fog description.
                if(fogDesc&&best[2]>=1500&&best[5]>best[8]){
                    fogDesc=false; fogPhenom=0;
                }
                // 10-col row: fogSkyPure ages visibility,
                // fog description and cloud by their OWN
                // timestamps and weights cloud by its OWN
                // station distance (col 9), so an old fog
                // description never borrows a fresh
                // visibility's age (and fresh fog is never
                // cancelled by an old clear visibility).
                // obsMs stays the newest field time for
                // cache bookkeeping.
                double obsAt=Math.max(best[5],
                    Math.max(best[7],best[6]));
                src[0]=new double[]{1,best[0]/1000.0,obsAt,best[2],
                    fogPhenom,best[3],best[5],
                    fogDesc?best[8]:best[7],best[6],
                    best[9]/1000.0};
                // Shadow sidecar only: fog needs present_weather
                // FOG + visibility <1 km, never smoke/haze alone.
                try{ double fogSnapFlag=-1;
                    if(best[2]>=0){
                        if(fogDesc&&best[2]<1000) fogSnapFlag=1;
                        else if(best[2]>=1000&&!fogDesc) fogSnapFlag=0;
                    }
                    ShadowProof.synopSnap=new double[]{best[0]/1000.0,
                        best[2]>=0?best[5]:best[1], best[2],
                        fogSnapFlag, lat, lon,
                        System.currentTimeMillis()};
                }catch(Throwable ignored){}
                pr.edit().putString("bmdStatus","ok").putLong("bmdStatusAt",System.currentTimeMillis()).apply();
            }catch(Exception e){ pr.edit().putString("bmdStatus","error").putLong("bmdStatusAt",System.currentTimeMillis()).apply(); }
        }});
        th[1]=new Thread(new Runnable(){public void run(){
            String key=SecretStore.get(pr,"weatherApiKey");
            if(key==null||key.length()<8) return;
            if(!ledgerAllowAndCount(ctx,"weatherapi")){
                pr.edit().putString("weatherApiStatus","cap").putLong("weatherApiStatusAt",System.currentTimeMillis()).apply();
                return; // capped: BMD/OpenWeather/Google/main still vote
            }
            try{
                String url="https://api.weatherapi.com/v1/current.json?key="
                    +URLEncoder.encode(key,"UTF-8")+"&q="+lat+","+lon+"&aqi=no";
                JSONObject cur=new JSONObject(httpGet(url)).optJSONObject("current");
                if(cur==null) throw new Exception("nodata");
                double cloud=cur.isNull("cloud")?-1:cur.optDouble("cloud",-1);
                double vis=cur.isNull("vis_km")?-1:cur.optDouble("vis_km",-1)*1000;
                JSONObject cond=cur.optJSONObject("condition");
                int condCode=cond!=null?cond.optInt("code",0):0;
                src[1]=new double[]{2,0,
                    cur.optLong("last_updated_epoch",0)*1000L,vis,
                    (condCode==1135||condCode==1147)?2:0,cloud};
                pr.edit().putString("weatherApiStatus","ok").putLong("weatherApiStatusAt",System.currentTimeMillis()).apply();
            }catch(Exception e){
                String m=e.getMessage()==null?"":e.getMessage();
                pr.edit().putString("weatherApiStatus",m.startsWith("HTTP ")?m.substring(5):"error").putLong("weatherApiStatusAt",System.currentTimeMillis()).apply();
            }
        }});
        th[2]=new Thread(new Runnable(){public void run(){
            String key=SecretStore.get(pr,"openWeatherKey");
            if(key==null||key.length()<8) return;
            if(!ledgerAllowAndCount(ctx,"openweather")){
                pr.edit().putString("openWeatherStatus","cap").putLong("openWeatherStatusAt",System.currentTimeMillis()).apply();
                return; // capped: BMD/WeatherAPI/Google/main still vote
            }
            try{
                // Classic free Current Weather only, never One Call.
                String url="https://api.openweathermap.org/data/2.5/weather?lat="+lat+"&lon="+lon
                    +"&appid="+URLEncoder.encode(key,"UTF-8")+"&units=metric";
                JSONObject root=new JSONObject(httpGet(url));
                JSONObject clouds=root.optJSONObject("clouds");
                double cloud=clouds!=null&&!clouds.isNull("all")
                    ?clouds.optDouble("all",-1):-1;
                double vis=root.isNull("visibility")?-1
                    :root.optDouble("visibility",-1);
                JSONArray wx=root.optJSONArray("weather");
                boolean owFog=false;
                if(wx!=null) for(int i=0;i<wx.length();i++){
                    JSONObject w=wx.optJSONObject(i);
                    if(w!=null&&w.optInt("id",0)==741)
                        owFog=true;
                }
                src[2]=new double[]{3,0,root.optLong("dt",0)*1000L,
                    vis,owFog?2:0,cloud};
                pr.edit().putString("openWeatherStatus","ok").putLong("openWeatherStatusAt",System.currentTimeMillis()).apply();
            }catch(Exception e){
                String m=e.getMessage()==null?"":e.getMessage();
                pr.edit().putString("openWeatherStatus",m.startsWith("HTTP ")?m.substring(5):"error").putLong("openWeatherStatusAt",System.currentTimeMillis()).apply();
            }
        }});
        th[3]=new Thread(new Runnable(){public void run(){
            // Google Weather vote (Demo Key in Safe, 30-min cache,
            // daily+monthly guards inside). No key = silent skip.
            googleSkyFetch(ctx,pr,lat,lon,src[3],false);
        }});
        for(Thread t:th) t.start();
        long deadline=System.currentTimeMillis()+3500;
        for(Thread t:th){
            long wait=deadline-System.currentTimeMillis();
            if(wait<=0) break;
            try{ t.join(wait); }catch(Exception e){}
        }
        boolean anyPending=false;
        for(Thread t:th) if(t.isAlive()) anyPending=true;
        // Pending source = no vote this round (never read its row
        // while its thread may still be writing it).
        for(int i=0;i<th.length;i++) if(th[i].isAlive())
            src[i]=new double[]{-1,0,0,-1,0,-1};
        // Partial result (slow source still running) is used now
        // but never cached, so its vote is not lost for 10 min.
        if(!anyPending){
            StringBuilder sb=new StringBuilder("v4;");
            for(int i=0;i<4;i++){
                if(i>0) sb.append(";");
                for(int k=0;k<src[i].length;k++){
                    if(k>0) sb.append(",");
                    sb.append(src[i][k]);
                }
            }
            pr.edit().putLong("extraVoteAt",System.currentTimeMillis())
                .putFloat("extraVoteLat",(float)lat).putFloat("extraVoteLon",(float)lon)
                .putString("extraVoteCache",sb.toString()).apply();
        }
        return src;
    }
    // Last route check answered at EVERY point vs
    // failed/unknown: sweep must not cancel a route
    // episode when a point fetch failed/empty.
    static volatile boolean routeCheckOk=false;
    // Route weather (destination + midpoint if far). Same emergency rules
    // and same alert style as home. Cached for offline emergency use.
    static List<Alert> routeAlerts(Context ctx,double homeLat,double homeLon){
        List<Alert> out=new ArrayList<>();
        SharedPreferences pr=p(ctx);
        routeCheckOk=false;
        if(!pr.contains("routeLat")){
            routeCheckOk=true; return out;
        }
        if(routeExpired(pr,System.currentTimeMillis())){
            clearRoute(pr); routeCheckOk=true; return out;
        }
        if(pr.getLong("routeSetAt",0)==0&&pr.getLong("routeDepartAt",0)==0)
            pr.edit().putLong("routeSetAt",System.currentTimeMillis()).apply();
        double rLat=pr.getFloat("routeLat",0), rLon=pr.getFloat("routeLon",0);
        String rName=pr.getString("routeName","destination");
        if(!validLatLon(rLat,rLon)) return out;
        int routeAnswered=0;
        float[] d=new float[1];
        Location.distanceBetween(homeLat,homeLon,rLat,rLon,d);
        List<double[]> pts=new ArrayList<>();
        pts.add(new double[]{rLat,rLon});
        if(d[0]>15000) pts.add(new double[]{(homeLat+rLat)/2,(homeLon+rLon)/2});
        boolean emerg=false; String worst=""; boolean anyRouteOk=false;
        int worstSev=0, departSev=0; boolean destDone=false;
        double lastRouteTemp=0; int lastRouteCode=3;
        // Departure-time check: only in the 3 hours before the set
        // departure, look at the forecast AT departure hour (+1h).
        // Emergency only, never a routine notification.
        long departAt=pr.getLong("routeDepartAt",0);
        long nowMs=System.currentTimeMillis();
        boolean departWindow=departAt>nowMs&&departAt-nowMs<=3*3600*1000L;
        String departWhy=null;
        for(double[] pt:pts){
            try{
                // One Open-Meteo call per route point. Capped =
                // skip the point; the cached route emergency and
                // home check still run.
                if(!ledgerAllowAndCount(ctx,"openmeteo")) continue;
                String url="https://api.open-meteo.com/v1/forecast?latitude="+pt[0]+"&longitude="+pt[1]
                    +"&current=temperature_2m,weather_code,precipitation,wind_gusts_10m"
                    +"&hourly=weather_code,precipitation_probability,precipitation,wind_gusts_10m"
                    +"&timezone=Asia%2FDhaka&forecast_days=2";
                JSONObject root=new JSONObject(httpGet(url));
                JSONObject cur=root.optJSONObject("current");
                // Empty current = point unanswered, never
                // clear and never cache-clearing.
                if(cur==null||!currentAnsweredPure(
                        !cur.isNull("time"),
                        !cur.isNull("weather_code"),
                        !cur.isNull("precipitation"))
                        ||cur.isNull("temperature_2m")
                        ||cur.isNull("wind_gusts_10m"))
                    continue;
                JSONObject rh0=root.optJSONObject("hourly");
                JSONArray rht=rh0==null?null
                    :rh0.optJSONArray("time");
                JSONArray rhc=rh0==null?null
                    :rh0.optJSONArray("weather_code");
                String rct=cur.optString("time","");
                boolean rHour=false;
                if(rht!=null&&rhc!=null&&rct.length()>=13)
                    for(int i=0;i<rht.length();i++)
                        if(rht.optString(i,"").startsWith(
                                rct.substring(0,13))
                                &&i<rhc.length()
                                &&!rhc.isNull(i)){
                            rHour=true; break; }
                if(!rHour) continue;
                routeAnswered++;
                int c=cur.optInt("weather_code",3);
                double g=cur.optDouble("wind_gusts_10m",0), prc=cur.optDouble("precipitation",0);
                double t=cur.optDouble("temperature_2m",0);
                int prob=0; boolean thNext=false;
                JSONObject h=root.optJSONObject("hourly");
                if(h!=null){
                    JSONArray ht=h.optJSONArray("time"), hc=h.optJSONArray("weather_code");
                    JSONArray hp=h.optJSONArray("precipitation_probability"), hg=h.optJSONArray("wind_gusts_10m");
                    String curT=cur.optString("time","");
                    int idx=-1;
                    if(ht!=null) for(int i=0;i<ht.length();i++)
                        if(ht.optString(i,"").startsWith(curT.length()>=13?curT.substring(0,13):curT)){idx=i;break;}
                    if(idx>=0) for(int i=idx;i<Math.min(idx+2,ht.length());i++){
                        if(hp!=null&&i<hp.length()&&!hp.isNull(i)) prob=Math.max(prob,hp.optInt(i,0));
                        if(hc!=null&&i<hc.length()&&!hc.isNull(i)&&isThunder(hc.optInt(i,-1))) thNext=true;
                        if(hg!=null&&i<hg.length()&&!hg.isNull(i)) g=Math.max(g,hg.optDouble(i,0));
                    }
                }
                if(departWindow&&h!=null){
                    JSONArray dt2=h.optJSONArray("time"), dc2=h.optJSONArray("weather_code");
                    JSONArray dp2=h.optJSONArray("precipitation_probability"), dg2=h.optJSONArray("wind_gusts_10m");
                    JSONArray dpr2=h.optJSONArray("precipitation");
                    if(dt2!=null){
                        int di=-1;
                        for(int i=0;i<dt2.length();i++){
                            long tms=parseIsoMs(dt2.optString(i,""));
                            if(tms>0&&departAt<tms+3600*1000L){di=i;break;}
                        }
                        if(di>=0){
                            int dprob=0; boolean dth=false; double dgust=0,dprec=0; int dcode=-1;
                            for(int i=di;i<Math.min(di+2,dt2.length());i++){
                                if(dp2!=null&&i<dp2.length()&&!dp2.isNull(i)) dprob=Math.max(dprob,dp2.optInt(i,0));
                                if(dc2!=null&&i<dc2.length()&&!dc2.isNull(i)){
                                    if(isThunder(dc2.optInt(i,-1))) dth=true;
                                    if(dcode<0) dcode=dc2.optInt(i,-1);
                                }
                                if(dg2!=null&&i<dg2.length()&&!dg2.isNull(i)) dgust=Math.max(dgust,dg2.optDouble(i,0));
                                if(dpr2!=null&&i<dpr2.length()&&!dpr2.isNull(i)) dprec+=dpr2.optDouble(i,0);
                            }
                            String depTime=new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date(departAt));
                            String dw=null; int ds=0;
                            if(dth){ dw="Thunderstorm on your route to "+rName+" around your "+depTime+" departure."; ds=4; }
                            else if(dcode==65||dcode==82||dprec>=2){ dw="Heavy rain on your route to "+rName+" around your "+depTime+" departure."; ds=3; }
                            else if(dgust>=40){ dw="Strong wind on your route to "+rName+" around your "+depTime+" departure. Gusts about "+Math.round(dgust)+" km/h."; ds=2; }
                            else if(dprob>=80){ dw="Rain is very likely on your route to "+rName+" around your "+depTime+" departure ("+dprob+"%)."; ds=1; }
                            if(dw!=null&&ds>departSev){ departWhy=dw; departSev=ds; }
                        }
                    }
                }
                String why=null; int wsev=0;
                if(isThunder(c)||thNext){ why="Thunderstorm on your route to "+rName+"."; wsev=4; }
                else if(c==65||c==82||prc>=2){ why="Heavy rain on your route to "+rName+"."; wsev=3; }
                else if(g>=40){ why="Strong wind on your route to "+rName+". Gusts about "+Math.round(g)+" km/h."; wsev=2; }
                else if(prob>=80){ why="Rain is very likely on your route to "+rName+" in the next 2 hours ("+prob+"%)."; wsev=1; }
                if(why!=null&&wsev>worstSev){ emerg=true; worstSev=wsev;
                    worst=why+" Now "+Math.round(t)+"°C, "+conditionBn(c)+"."; }
                anyRouteOk=true;
                if(!destDone){ lastRouteTemp=t; lastRouteCode=c; destDone=true; }
            }catch(Exception e){}
        }
        // Offline cache written AFTER destination + midpoint are both
        // evaluated, so a midpoint emergency is cached too (before, only
        // the destination was cached, before the midpoint even ran).
        // If every fetch failed, keep the previous cache untouched.
        routeCheckOk=routeKnownPure(pts.size(),
            routeAnswered);
        if(anyRouteOk&&routeCheckOk){
            try{
                JSONObject cache=new JSONObject();
                cache.put("name",rName); cache.put("temp",lastRouteTemp);
                cache.put("code",lastRouteCode);
                cache.put("emergency",emerg); cache.put("why",worst);
                cache.put("at",System.currentTimeMillis());
                cache.put("destLat",rLat); cache.put("destLon",rLon);
                if(pts.size()>1){ cache.put("midLat",pts.get(1)[0]); cache.put("midLon",pts.get(1)[1]); }
                pr.edit().putString("routeCache",cache.toString()).apply();
            }catch(Exception e){}
        }
        if(emerg){ Alert ra=new Alert("route_emergency",3,worst);
            if(departAt>0) ra.expiresAt=departAt+30*60*1000L;
            out.add(ra); }
        // One departure alert per set departure time (dedupe in check()
        // also applies). Recorded only via alert timestamps after delivery.
        if(departWhy!=null&&pr.getLong("departAlertFor",0)!=departAt)
            { Alert ra=new Alert("route_departure",3,departWhy);
              if(departAt>0)
                  ra.expiresAt=departAt+30*60*1000L;
              out.add(0,ra); }
        return out;
    }
    // Offline: last cached emergency (home or route) still alerts once,
    // same style, if it is fresh (<6h) and not already sent offline.
    static void offlineEmergency(Context ctx){
        try{
            SharedPreferences pr=p(ctx);
            long now=System.currentTimeMillis();
            long loa=pr.getLong("lastOfflineAlert",0); if(loa>0&&now>=loa&&now-loa<2*3600*1000L) return;
            if(PushReceiver.serverSuppresses(
                    pr.getLong("serverAlertAt",0),now)) return;
            String body=null; long sourceAt=now;
            String rc=routeExpired(pr,now)?"":pr.getString("routeCache","");
            if(rc.length()>0){
                JSONObject c=new JSONObject(rc);
                if(c.optBoolean("emergency",false)&&now>=c.optLong("at",0)&&now-c.optLong("at",0)<6*3600*1000L){
                    body=c.optString("why","")+" (offline, last update)";
                    sourceAt=c.optLong("at",now);
                }
            }
            if(body==null){
                String uiS=pr.getString("uiData","");
                if(uiS.length()>0){
                    JSONObject ui=new JSONObject(uiS);
                    if(ui.optBoolean("emergency",false)&&now>=ui.optLong("fetchedAt",0)&&now-ui.optLong("fetchedAt",0)<6*3600*1000L){
                        body="Emergency weather at "+ui.optString("place","your place")
                            +": "+conditionBn(ui.optInt("code",3))+", "
                            +Math.round(ui.optDouble("temp",0))+"°C. (offline, last update)";
                        sourceAt=ui.optLong("fetchedAt",now);
                    }
                }
            }
            if(body!=null&&body.length()>10){
                String offlineHazard=hazardFromText("",body);
                if(notifyAlertSevMeta(ctx,"Emergency",body,1099,3,
                        null,null,null,sourceAt,
                        new AlertMeta(offlineHazard,sourceAt,0)))
                    pr.edit().putLong("lastOfflineAlert",now)
                        .putLong("lastAlertAt",now).putString("lastAlertText",body).apply();
            }
        }catch(Exception e){}
    }


    static int hazardUrgency(String h){
        String[] order={"lightning","thunderstorm_now","heavy_rain",
            "strong_wind","extreme_heat","bad_air","fog_now",
            "rain_started","thunderstorm_coming","rain_coming",
            "fog_forecast","temp_falling","temp_rising",
            "temp_falling_forecast","temp_rising_forecast",
            "rain_stopped"};
        for(int i=0;i<order.length;i++) if(order[i].equals(h)) return i;
        return 99;
    }
    static AlertMeta bundleMeta(List<Alert> alerts,long createdAt){
        Alert primary=null; long earliest=Long.MAX_VALUE;
        boolean nonNormal=false;
        for(Alert a:alerts){
            if(nonNormalKeys(a.key)) nonNormal=true;
            long exp=a.expiresAt>0?a.expiresAt
                :createdAt+hazardExpiryMs(a.hazard,a.sev);
            earliest=Math.min(earliest,exp);
            if(primary==null||a.sev>primary.sev
                    ||(a.sev==primary.sev
                    &&hazardUrgency(a.hazard)
                        <hazardUrgency(primary.hazard)))
                primary=a;
        }
        if(primary==null)
            return new AlertMeta("",createdAt,0,nonNormal);
        return new AlertMeta(primary.hazard,createdAt,
            earliest==Long.MAX_VALUE?0:earliest,nonNormal);
    }
    static String bundleTitle(List<Alert> alerts,AlertMeta meta){
        for(Alert a:alerts)
            if(a.hazard.equals(meta.hazard)
                    &&a.titlePlace.length()>0)
                return a.titlePlace+": "
                    +titleForHazard(meta.hazard,"Weather");
        return titleForHazard(meta.hazard,"Weather");
    }
    // Returns status string for UI. Notifies ONLY on sudden change.
    public static String check(Context ctx){ return check(ctx,false); }
    // In-flight dedupe: pull-refresh + location update + auto-refresh
    // used to queue behind synchronized check() and each run a full
    // fetch back to back. Now callers for the same place join the
    // running check and share its result; a caller whose saved place
    // moved meanwhile waits, then runs a fresh check for the new
    // place (never silently gets the old place's result).
    private static final Object CHECK_LOCK=new Object();
    private static boolean checkRunning=false;
    private static String checkResult=null;
    private static double checkLat=0, checkLon=0;
    // background=true for alarm/boot checks: log time+result so the menu can
    // show proof the 15-minute background checks are really running.
    static boolean radarFresh(Context ctx){
        try{
            if(!ledgerAllowAndCount(ctx,"rainviewer")) return false;
            String j=httpGet("https://api.rainviewer.com/public/weather-maps.json");
            JSONObject o=new JSONObject(j); JSONArray past=o.optJSONObject("radar").optJSONArray("past");
            if(past==null||past.length()==0) return false;
            long t=past.optJSONObject(past.length()-1).optLong("time",0)*1000L;
            long age=System.currentTimeMillis()-t; return age>=-5*60*1000L&&age<=15*60*1000L;
        }catch(Exception e){ return false; }
    }
    public static String check(Context ctx,boolean background){
        // v3.87 NORMAL shadow gate: server is primary, so a
        // background full check runs only at the slow shadow
        // cadence (calm 15 min) - quota/battery saved, server
        // push stays instant. SUSPECT/BACKUP/RECOVERING,
        // foreground and emergency windows are never gated.
        // Dual/route in NORMAL are the server's via /sync;
        // only a stale sync keeps them local at full speed
        // (overlap safe, gap dangerous).
        if(background){
            try{
                SharedPreferences gp=p(ctx);
                int risk=System.currentTimeMillis()
                    >gp.getLong("riskUntil",0)
                    ?0:gp.getInt("riskLevel",0);
                boolean emerg=EmergencyCoordinator.isWindowOpen(ctx)
                    ||gp.getBoolean("emergTestOn",false);
                boolean dualOrRoute=false;
                if(gp.contains("routeLat")
                        &&!routeExpired(gp,System.currentTimeMillis()))
                    dualOrRoute=true;
                if(!dualOrRoute&&locationOff(ctx)
                        &&gp.contains("lat")&&gp.contains("lon")
                        &&dualTarget(ctx,gp.getFloat("lat",0),
                            gp.getFloat("lon",0))!=null)
                    dualOrRoute=true;
                if(!Outage.bgCheckAllowedPure(Outage.state(ctx),
                        true,emerg,risk,
                        ListenerProbeService.lowBattery(ctx),
                        gp.getLong("lastCheck",0),
                        System.currentTimeMillis(),
                        PushReceiver.syncStaleForDualRoute(ctx),
                        dualOrRoute)){
                    gp.edit().putLong("shadowGateAt",
                        System.currentTimeMillis()).apply();
                    return finishCheck(ctx,true,"shadow",true);
                }
            }catch(Exception ignored){}
            // BMD CAP app poll: BACKUP only (inside Outage).
            try{ Outage.maybeBmdPoll(ctx); }catch(Exception ignored){}
        }
        String r="error";
        synchronized(CHECK_LOCK){
            while(checkRunning){
                try{ CHECK_LOCK.wait(60000); }catch(Exception e){}
                // Recompute AFTER wake: place may have moved in wait.
                SharedPreferences pr0=p(ctx);
                double la=pr0.getFloat("lat",0), lo=pr0.getFloat("lon",0);
                boolean samePlace=Math.abs(la-checkLat)<0.001
                    &&Math.abs(lo-checkLon)<0.001;
                if(samePlace&&!checkRunning&&checkResult!=null){
                    r=checkResult;
                    // Joined run already did the work; still fall
                    // through to the per-caller bookkeeping below.
                    return finishCheck(ctx,background,r,true);
                }
            }
            checkRunning=true; checkResult=null;
            SharedPreferences pr0=p(ctx);
            checkLat=pr0.getFloat("lat",0); checkLon=pr0.getFloat("lon",0);
        }
        try{ r=checkInner(ctx,background); }
        catch(Throwable e){ r="error"; p(ctx).edit().putString("lastError",String.valueOf(e)).putLong("lastErrorAt",System.currentTimeMillis()).apply(); }
        finally{
            synchronized(CHECK_LOCK){
                checkResult=r; checkRunning=false; CHECK_LOCK.notifyAll();
            }
        }
        return finishCheck(ctx,background,r,false);
    }
    private static String finishCheck(Context ctx,boolean background,String r,boolean joined){
        // Offline label in UI: true only when the last fetch really failed.
        if(!"shadow".equals(r)&&!"moved".equals(r))
            p(ctx).edit().putBoolean("offline","error".equals(r)).apply();
        if("error".equals(r)&&!joined) offlineEmergency(ctx);
        // Always keep the net-return job armed when offline (it is a
        // no-op while validated internet is present, so no loop).
        NetJobService.schedule(ctx);
        if(background) moonEventCheck(ctx);
        if(background){
            String result="alert".equals(r)?"Alert sent"
                :"shadow".equals(r)?"OK, server primary (shadow)"
                :"moved".equals(r)?"Place changed, rechecking"
                :"ok".equals(r)?"OK, no sudden change"
                :"noloc".equals(r)?"Location not set yet"
                :"alert_failed".equals(r)?"Alert could not be shown (notification permission?)"
                :"Failed (internet?)";
            p(ctx).edit().putLong("lastBgCheckAt",System.currentTimeMillis())
                .putString("lastBgCheckResult",result).apply();
        }
        return r;
    }
    private static volatile long checkStartedAt=0;
    private static String checkInner(Context ctx,boolean background){
        checkStartedAt=System.currentTimeMillis();
        maybeAutoUpdateLocation(ctx);
        SharedPreferences pr=p(ctx);
        if(!pr.contains("lat")||!pr.contains("lon")) return "noloc";
        double lat=pr.getFloat("lat",0);
        double lon=pr.getFloat("lon",0);
        if(!validLatLon(lat,lon)) return "noloc";
        // v4.13 M4: place generation; a far move during the
        // long fetch must not let old-place writes land.
        final long placeGen0=pr.getLong("placeGen",0);
        String place=pr.getString("place","");
        if(place==null||place.length()==0||place.matches(".*[\u0980-\u09FF].*")){
            String dist=nearestDistrict(lat,lon);
            place=dist!=null?dist:"Your place";
        }
        final double fLat=lat, fLon=lon;
        final Context fCtx=ctx;
        final long deadline=System.currentTimeMillis()
            +(background?BG_DEADLINE_MS:FG_DEADLINE_MS);
        // v3.31: every independent side fetch starts NOW, in parallel
        // with the main fetch, instead of one after another after it.
        // Same sources, same votes, same thresholds: only the waiting
        // changes. Results are joined against the deadline below.
        final int[] aqiBox={-1}; final double[] pmBox={-1};
        Thread aqiThread=new Thread(new Runnable(){public void run(){
            try{
                if(!ledgerAllowAndCount(fCtx,"openmeteo")) return; // last AQI baseline kept
                String aurl="https://air-quality-api.open-meteo.com/v1/air-quality?latitude="+fLat+"&longitude="+fLon+"&current=pm2_5,us_aqi&timezone=Asia%2FDhaka";
                JSONObject acur=new JSONObject(httpGet(aurl)).optJSONObject("current");
                if(acur!=null&&!acur.isNull("us_aqi")) aqiBox[0]=acur.optInt("us_aqi",-1);
                if(acur!=null&&!acur.isNull("pm2_5")) pmBox[0]=acur.optDouble("pm2_5",-1);
            }catch(Exception e){}
        }}); aqiThread.start();
        // WAQI shadow only: nearest ground station vs model AQI.
        // Never changes displayed AQI or alerts in this phase.
        final int[] waqiBox={-1}; final double[] waqiDistBox={-1};
        Thread waqiThread=new Thread(new Runnable(){public void run(){
            try{
                String key=SecretStore.get(p(fCtx),"waqiKey");
                if(key.length()==0) return;
                String wurl="https://api.waqi.info/feed/geo:"+fLat+";"+fLon+"/?token="
                    +java.net.URLEncoder.encode(key,"UTF-8");
                JSONObject root=new JSONObject(httpGet(wurl));
                if(!"ok".equals(root.optString("status",""))){
                    p(fCtx).edit().putString("waqiStatus","401")
                        .putLong("waqiStatusAt",System.currentTimeMillis()).apply();
                    return;
                }
                JSONObject d=root.optJSONObject("data");
                if(d==null||d.isNull("aqi")) return;
                waqiBox[0]=d.optInt("aqi",-1);
                JSONObject city=d.optJSONObject("city");
                org.json.JSONArray geo=city==null?null:city.optJSONArray("geo");
                String station=city==null?"":city.optString("name","");
                if(geo!=null&&geo.length()>=2)
                    waqiDistBox[0]=distKm(fLat,fLon,geo.optDouble(0),geo.optDouble(1));
                p(fCtx).edit().putString("waqiStatus","ok")
                    .putLong("waqiStatusAt",System.currentTimeMillis())
                    .putInt("waqiShadowAqi",waqiBox[0])
                    .putFloat("waqiShadowDistKm",(float)waqiDistBox[0])
                    .putString("waqiShadowStation",station).apply();
            }catch(Exception e){}
        }}); waqiThread.start();
        final double[][] blendBox=new double[1][];
        Thread blendThread=new Thread(new Runnable(){public void run(){
            try{ blendBox[0]=modelBlend(fCtx,fLat,fLon); }catch(Exception e){}
        }}); blendThread.start();
        final double[][] rainbowBox=new double[1][];
        Thread rainbowThread=new Thread(new Runnable(){public void run(){
            try{ rainbowBox[0]=rainbowBuckets(fCtx,fLat,fLon); }catch(Exception e){}
        }}); rainbowThread.start();
        final boolean[] tafBox={false};
        final boolean[] tafOkBox={false};
        Thread tafThread=new Thread(new Runnable(){public void run(){
            try{
                String taf=httpGet("https://aviationweather.gov/api/data/taf?ids=VGHS&format=json");
                tafOkBox[0]=tafResponseOk(taf);
                tafBox[0]=tafDenseFogSoon(extractRawTaf(taf),
                    System.currentTimeMillis(),fLat,fLon);
            }catch(Exception e){}
        }}); tafThread.start();
        final java.util.List[] routeBox=new java.util.List[1];
        Thread routeThread=new Thread(new Runnable(){public void run(){
            try{ routeBox[0]=routeAlerts(fCtx,fLat,fLon); }catch(Exception e){}
        }}); routeThread.start();
        try{
            String url="https://api.open-meteo.com/v1/forecast?latitude="+lat+"&longitude="+lon
                +"&current=temperature_2m,relative_humidity_2m,dew_point_2m,apparent_temperature,is_day,precipitation,rain,weather_code,cloud_cover,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m"
                +"&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,cloud_cover,relative_humidity_2m,dew_point_2m,apparent_temperature,uv_index,visibility,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m,is_day"
                +"&minutely_15=precipitation,precipitation_probability,weather_code"
                +"&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max,precipitation_sum,precipitation_probability_max,wind_gusts_10m_max"
                +"&timezone=Asia%2FDhaka&forecast_days=7";
            // Main forecast counted per attempt. Capped -> error
            // path -> cached UI + offline emergency still show.
            JSONObject root=new JSONObject(httpGetRetryCounted(ctx,url,background?3:1,background?45000:15000,"openmeteo"));
            JSONObject cur=root.optJSONObject("current");
            if(cur==null||cur.isNull("temperature_2m")||cur.isNull("weather_code")
               ||cur.isNull("precipitation")||cur.isNull("wind_gusts_10m")
               ||cur.isNull("time")) return "error";
            double temp=cur.optDouble("temperature_2m",0);
            // Main-model temp kept for the fog spread pair:
            // blend median / temp-gate hold below replace
            // temp for display, but dew/RH are main-model,
            // so spread must use this same-source temp.
            double mainTemp=temp;
            double feels=cur.isNull("apparent_temperature")?temp:cur.optDouble("apparent_temperature",temp);
            int code=cur.isNull("weather_code")?3:cur.optInt("weather_code",3);
            double precip=cur.optDouble("precipitation",0);
            double gust=cur.optDouble("wind_gusts_10m",0);
            double wind=cur.optDouble("wind_speed_10m",0);
            String curTime=cur.optString("time","");
            // Station sky votes only matter for sky codes; radar
            // freshness only for the rain-start threshold. Start them
            // now (parallel with the blend join) only when usable, so
            // call counts stay as before.
            final double[][] metarBox=new double[1][];
            final double[][][] extraBox=new double[1][][];
            Thread metarThread=null, extraThread=null;
            boolean fogMeasured=false; boolean fogLikely=false;
            boolean fogKnown=false;
            int fogState=0; double fogScore=0;
            boolean fogEvaluated=false;
            int prevFogState=-99;
            double canonVis=-1; int visSource=-1;
            boolean minutelyKnown=false;
            if(code<=3||code==45||code==48){
                metarThread=new Thread(new Runnable(){public void run(){
                    try{ metarBox[0]=metarSky(fLat,fLon); }catch(Exception e){}
                }}); metarThread.start();
                extraThread=new Thread(new Runnable(){public void run(){
                    try{ extraBox[0]=extraSkyVote(fCtx,fLat,fLon); }catch(Exception e){}
                }}); extraThread.start();
            }
            final boolean[] radarBox={false};
            Thread radarThread=null;
            if(!isRainCode(code)&&precip<0.1){
                radarThread=new Thread(new Runnable(){public void run(){
                    try{ radarBox[0]=radarFresh(fCtx); }catch(Exception e){}
                }}); radarThread.start();
            }
            // Multi-model blend (ECMWF/GFS/ICON/JMA) for current values.
            double cloudCover=cur.isNull("cloud_cover")?-1:cur.optDouble("cloud_cover",-1);
            double[] blend=joinUntil(blendThread,deadline)?blendBox[0]:null;
            if(blend!=null){
                if(!Double.isNaN(blend[0])&&Math.abs(blend[0]-temp)<=3) temp=blend[0];
                if(blend[1]>=0) code=(int)blend[1];
                if(blend[2]>precip) precip=blend[2];
                if(blend[3]>gust) gust=blend[3];
                // Live sky from cloud cover: main + 4 models averaged.
                // One model fully cloudy (code 3) while the average is
                // already >=30% means at least Partly Cloudy, never Clear.
                if(blend.length>6&&blend[5]>=0){
                    cloudCover=blend[5]; // 4-model mean, main model not double-counted
                    if(code<=3){
                        code=cloudCode(code,cloudCover);
                        if(code<2&&blend[6]>=1&&cloudCover>=30) code=2;
                    }
                }
            }
            // Temperature accuracy gate: one canonical temp
            // for display + notification Now.
            boolean tempGateAlert=false; boolean tempGateHold=false;
            String tempGateMembers="main";
            {
                double accT=pr.contains("lastTemp")
                    ?pr.getFloat("lastTemp",0):Double.NaN;
                long accAt=pr.getLong("lastTempAt",pr.getLong("lastCheck",0));
                String members=blend!=null&&!Double.isNaN(blend[0])
                    &&blendMembers.length()>0?blendMembers:"main";
                String prevMembers=pr.getString("lastBlendMembers","");
                if(prevMembers.length()>0&&!members.equals(prevMembers))
                    accAt=0; // source identity changed: reset
                double[] mp={Double.NaN,0,Double.NaN,0};
                if(!Double.isNaN(accT)&&accAt>0
                        &&System.currentTimeMillis()-accAt<=60*60*1000L
                        &&Math.abs(temp-accT)>=3.0)
                    mp=metarTempPair(fLat,fLon);
                double[] g=tempGatePure(temp,accT,accAt,
                    System.currentTimeMillis(),mp[0],(long)mp[1],mp[2],(long)mp[3]);
                temp=g[0]; tempGateAlert=g[1]==1; tempGateHold=g[2]==1;
                // Hold neighbours: candidate feels must not
                // cross heat thresholds while temp is held.
                if(tempGateHold&&pr.contains("lastFeels"))
                    feels=pr.getFloat("lastFeels",(float)feels);
                // Saved only with the final baseline below: a
                // "moved" return must not overwrite identity.
                tempGateMembers=members;
            }
            // Main-model-only thunderstorm against a clear blend
            // field is not emergency proof (see thunderConfirmed).
            if(isThunder(code)&&blend!=null&&blend.length>7
               &&!thunderConfirmed((int)blend[7],(int)blend[4]))
                code=63;
            if(code<=3&&cloudCover>=0) code=cloudCode(code,cloudCover);
            int modelFogCode=(code==45||code==48)?1:0;
            if(code==45||code==48) code=3; // model fog alone is not proof; weighted evidence below can restore Fog
            JSONObject hourly=root.optJSONObject("hourly");
            if(hourly==null) hourly=new JSONObject();
            JSONArray hTime=hourly.optJSONArray("time"); if(hTime==null)hTime=new JSONArray();
            JSONArray hTemp=hourly.optJSONArray("temperature_2m"); if(hTemp==null)hTemp=new JSONArray();
            JSONArray hProb=hourly.optJSONArray("precipitation_probability"); if(hProb==null)hProb=new JSONArray();
            JSONArray hPrec=hourly.optJSONArray("precipitation"); if(hPrec==null)hPrec=new JSONArray();
            JSONArray hCode=hourly.optJSONArray("weather_code"); if(hCode==null)hCode=new JSONArray();
            JSONArray hGust=hourly.optJSONArray("wind_gusts_10m"); if(hGust==null)hGust=new JSONArray();
            if(curTime.length()<13) return "error";
            int idx=-1;
            String hourPrefix=curTime.substring(0,13);
            for(int i=0;i<hTime.length();i++){ if(hTime.optString(i,"").startsWith(hourPrefix)){idx=i;break;} }
            if(idx<0) return "error"; // never read forecast from midnight
            int rainProbNext=0; double rainAmtNext=0; boolean thunderNext=false; double gustNext=gust;
            double tempIn3h=temp;
            for(int i=idx;i<Math.min(idx+2,hTime.length());i++){
                if(i<hProb.length()&&!hProb.isNull(i)) rainProbNext=Math.max(rainProbNext,hProb.optInt(i,0));
                if(i<hPrec.length()&&!hPrec.isNull(i)) rainAmtNext+=hPrec.optDouble(i,0);
                if(i<hCode.length()&&!hCode.isNull(i)&&isThunder(hCode.optInt(i,-1))) thunderNext=true;
                if(i<hGust.length()&&!hGust.isNull(i)) gustNext=Math.max(gustNext,hGust.optDouble(i,0));
            }
            if(idx+3<hTemp.length()&&!hTemp.isNull(idx+3)) tempIn3h=hTemp.optDouble(idx+3,temp);
            // Weighted fog/sky evidence (fogSkyPure): station
            // distance/age, API family cap, local spread/model.
            // Sky code can raise AND lower; fog pill needs
            // LIKELY+, fog alert/danger CONFIRMED/LIKELY.
            if(code<=3){
                // Blend can turn a rain/thunder main code
                // into sky/fog after the early thread gate:
                // start evidence threads late rather than
                // evaluating fog on absent rows forever.
                if(metarThread==null){
                    metarThread=new Thread(new Runnable(){
                        public void run(){
                            try{ metarBox[0]=metarSky(fLat,fLon); }
                            catch(Exception e){}
                        }}); metarThread.start();
                }
                if(extraThread==null){
                    extraThread=new Thread(new Runnable(){
                        public void run(){
                            try{ extraBox[0]=extraSkyVote(
                                fCtx,fLat,fLon); }
                            catch(Exception e){}
                        }}); extraThread.start();
                }
                double[] absent={-1,0,0,-1,0,-1};
                double[] ms=(metarThread!=null&&joinUntil(metarThread,deadline)
                    &&metarBox[0]!=null)?metarBox[0]:absent;
                double[][] extra=(extraThread!=null&&joinUntil(extraThread,deadline)
                    &&extraBox[0]!=null)?extraBox[0]
                    :new double[][]{absent,absent,absent,absent};
                double[][] ev=new double[5][];
                ev[0]=ms;
                for(int i2=0;i2<4;i2++)
                    ev[i2+1]=i2<extra.length&&extra[i2]!=null
                        ?extra[i2]:absent;
                JSONArray hVis0=hourly.optJSONArray("visibility");
                JSONArray hDew0=hourly.optJSONArray("dew_point_2m");
                double modelVis=hVis0!=null&&idx<hVis0.length()
                    &&!hVis0.isNull(idx)?hVis0.optDouble(idx,-1):-1;
                double dew=Double.NaN;
                if(!cur.isNull("dew_point_2m"))
                    dew=cur.optDouble("dew_point_2m",Double.NaN);
                else if(hDew0!=null&&idx<hDew0.length()
                        &&!hDew0.isNull(idx))
                    dew=hDew0.optDouble(idx,Double.NaN);
                // Same-source pair only: main-model temp
                // minus main-model dew. Canonical temp
                // (blend median / gate-held) against main
                // dew distorted spread both ways (false
                // <=1 localScore, false >4 soft veto).
                double spread=Double.isNaN(dew)?Double.NaN
                    :mainTemp-dew;
                JSONArray hRh0=hourly.optJSONArray(
                    "relative_humidity_2m");
                double rh=Double.NaN;
                if(!cur.isNull("relative_humidity_2m"))
                    rh=cur.optDouble("relative_humidity_2m",
                        Double.NaN);
                else if(hRh0!=null&&idx<hRh0.length()
                        &&!hRh0.isNull(idx))
                    rh=hRh0.optDouble(idx,Double.NaN);
                int prevSky=pr.getInt("lastCode",-1);
                long prevSkyAt=pr.getLong("lastCheck",0);
                if(prevSky<0||prevSky>3||prevSkyAt<=0
                        ||System.currentTimeMillis()-prevSkyAt
                            >6*3600*1000L
                        ||prevSkyAt-System.currentTimeMillis()
                            >5*60*1000L)
                    prevSky=-1;
                double[] fs=fogSkyPure(ev,new double[]{spread,rh,
                    modelVis,cloudCover,modelFogCode},
                    System.currentTimeMillis(),prevSky);
                fogState=(int)fs[0]; fogScore=fs[1];
                fogEvaluated=true;
                prevFogState=pr.getInt("lastFogState",-99);
                canonVis=fs[3]; visSource=(int)fs[4];
                fogMeasured=fogState==3;
                fogLikely=fogState==2;
                fogKnown=fogState==3||fogState==2||fogState==-1;
                if(fogState>=2) code=45;
                else if(fs[2]>=0) code=(int)fs[2];
            }
            if(pr.getLong("placeGen",0)!=placeGen0) return "moved";

            // Shadow: real main-model rain probability; onset is
            // first future hour crossing threshold, else 0.
            try{ long onsetAt=0;
                int startIdx=(isRainCode(code)||isThunder(code))?idx+1:idx;
                for(int i=startIdx;i<Math.min(idx+6,hTime.length());i++){
                    int pr2=i<hProb.length()&&!hProb.isNull(i)
                        ?hProb.optInt(i,0):0;
                    double pc=i<hPrec.length()&&!hPrec.isNull(i)
                        ?hPrec.optDouble(i,0):0;
                    if(pr2>=50||pc>0){ onsetAt=parseIsoMs(
                        hTime.optString(i,"")); break; }
                }
                ShadowProof.pending(ctx,lat,lon,"openmeteo_main","rain",
                    rainProbNext/100.0,true,onsetAt,0);
                if(thunderNext){
                    long tOnset=0;
                    for(int i=idx;i<Math.min(idx+6,hTime.length());i++)
                        if(i<hCode.length()&&!hCode.isNull(i)
                                &&isThunder(hCode.optInt(i,-1))){
                            tOnset=parseIsoMs(hTime.optString(i,""));
                            break;
                        }
                    ShadowProof.pending(ctx,lat,lon,"openmeteo_thunder",
                        "thunder",0,false,tOnset,0);
                }
            }catch(Throwable ignored){}

            // Open-Meteo precipitation at time T is the sum of the PRECEDING
            // 15 minutes (T-15..T), clock-aligned (:00/:15/:30/:45). The
            // ring means "next 60 minutes from NOW", so clock buckets are
            // prorated by overlap into 4 NOW-aligned 15-minute segments;
            // taking the first 4 clock buckets showed rain up to ~14
            // minutes late. rainBuckets8 keeps the raw clock buckets.
            double minutelyRain=0; int minutelyProbNext=0;
            JSONArray rainBuckets=new JSONArray();   // first 4 = next 60 min (ring)
            JSONArray rainBuckets8=new JSONArray();  // 8 x {time,mm,prob}
            try{
                JSONObject m=root.optJSONObject("minutely_15");
                if(m!=null){
                    JSONArray mt=m.optJSONArray("time");
                    JSONArray mp=m.optJSONArray("precipitation");
                    JSONArray mprob=m.optJSONArray("precipitation_probability");
                    if(mt!=null&&mp!=null&&mt.length()>0
                            &&mp.length()>0) minutelyKnown=true;
                    if(mt!=null&&mp!=null){
                        // Raw clock buckets for rainBuckets8 (next 2h).
                        int mi=-1;
                        for(int i=0;i<mt.length();i++){
                            if(mt.optString(i,"").compareTo(curTime)>0){mi=i;break;}
                        }
                        if(mi>=0) for(int i=mi;i<Math.min(mi+8,mp.length());i++){
                            double v=mp.isNull(i)?0:mp.optDouble(i,0);
                            int prob=(mprob!=null&&i<mprob.length()&&!mprob.isNull(i))?mprob.optInt(i,0):0;
                            JSONObject b=new JSONObject();
                            b.put("time",mt.optString(i,"")); b.put("mm",v); b.put("prob",prob);
                            rainBuckets8.put(b);
                        }
                        // Now-aligned prorating for the ring + totals.
                        long nowMs=System.currentTimeMillis();
                        double[] aligned=new double[4];
                        for(int i=0;i<mt.length()&&i<mp.length();i++){
                            long endMs=parseIsoMs(mt.optString(i,""));
                            if(endMs<=0) continue;
                            long startMs=endMs-15*60*1000L;
                            if(endMs<=nowMs||startMs>=nowMs+60*60*1000L) continue;
                            double v=mp.isNull(i)?0:mp.optDouble(i,0);
                            int prob=(mprob!=null&&i<mprob.length()&&!mprob.isNull(i))?mprob.optInt(i,0):0;
                            if(prob>minutelyProbNext&&endMs>nowMs) minutelyProbNext=prob;
                            for(int s=0;s<4;s++){
                                long segStart=nowMs+s*15*60*1000L;
                                long segEnd=segStart+15*60*1000L;
                                long ov=Math.min(endMs,segEnd)-Math.max(startMs,segStart);
                                if(ov>0) aligned[s]+=v*(ov/(15.0*60*1000L));
                            }
                        }
                        for(double v:aligned){ rainBuckets.put(v); minutelyRain+=v; }
                    }
                }
            }catch(Exception e){}

            double[] rb=joinUntil(rainbowThread,deadline)?rainbowBox[0]:null;
            if(rb!=null){
                double rbTotal=0; for(double v:rb) rbTotal+=v;
                // A completely dry Rainbow hour must not erase a clearly
                // wet Open-Meteo hour (sparse/local miss); keep the
                // model buckets then. Otherwise Rainbow (1-min) wins.
                if(!(rbTotal<0.05&&minutelyRain>=1.0)){
                    rainBuckets=new JSONArray();
                    minutelyRain=0;
                    for(double v:rb){ rainBuckets.put(v); minutelyRain+=v; }
                    if(minutelyRain>=0.5) minutelyProbNext=Math.max(minutelyProbNext,80);
                }
            }
            JSONObject daily=root.optJSONObject("daily");
            if(daily==null) daily=new JSONObject();
            JSONArray dMaxArr=daily.optJSONArray("temperature_2m_max");
            JSONArray dMinArr=daily.optJSONArray("temperature_2m_min");
            // H/L from TODAY's daily index (matched by date),
            // never blindly index 0.
            JSONArray dTimeArr=daily.optJSONArray("time");
            int todayIdx=0;
            if(dTimeArr!=null&&curTime.length()>=10)
                for(int i=0;i<dTimeArr.length();i++)
                    if(curTime.substring(0,10).equals(
                            dTimeArr.optString(i,""))){ todayIdx=i; break; }
            double tmax=(dMaxArr!=null&&todayIdx<dMaxArr.length()&&!dMaxArr.isNull(todayIdx))?dMaxArr.optDouble(todayIdx,temp):temp;
            double tmin=(dMinArr!=null&&todayIdx<dMinArr.length()&&!dMinArr.isNull(todayIdx))?dMinArr.optDouble(todayIdx,temp):temp;

            // Only read the boxes when the join actually
            // finished (happens-before); a still-running fetch
            // is treated as failed, baseline kept below.
            boolean aqiJoined=joinUntil(aqiThread,
                Math.min(deadline,System.currentTimeMillis()+1000));
            int aqi=aqiJoined?aqiBox[0]:-1;
            double pm25=aqiJoined?pmBox[0]:-1;
            // A failed AQI fetch must not erase the baseline (false alerts).
            // v4.13 M13: AQI age travels with the value; a
            // fallback lastAqi is never re-stamped as fresh.
            boolean aqiFresh=aqi>=0;
            long aqiAt=aqi>=0?System.currentTimeMillis()
                :pr.getLong("lastAqiAt",0);
            if(aqi<0) aqi=pr.getInt("lastAqi",-1);
            if(pm25<0) pm25=pr.getFloat("lastPm25",-1);
            // WAQI shadow aggregate only (no raw archive).
            try{
                boolean waqiJoined=joinUntil(waqiThread,
                    Math.min(deadline,System.currentTimeMillis()+1000));
                if(waqiJoined&&waqiBox[0]>=0&&aqi>=0&&aqiAt>0
                        &&System.currentTimeMillis()-aqiAt<5*60*1000L){
                    int wn=pr.getInt("waqiShadowN",0)+1;
                    float wdiff=pr.getFloat("waqiShadowAbsDiff",0)
                        +Math.abs(waqiBox[0]-aqi);
                    pr.edit().putInt("waqiShadowN",wn)
                        .putFloat("waqiShadowAbsDiff",wdiff).apply();
                }
            }catch(Throwable ignored){}

            // Previous state
            boolean hasPrev=pr.contains("lastTemp");
            double lastTemp=pr.getFloat("lastTemp",(float)temp);
            int lastCode=pr.getInt("lastCode",code);
            double lastPrecip=pr.getFloat("lastPrecip",0);
            long lastCheck=pr.getLong("lastCheck",0);
            int lastAqi=pr.getInt("lastAqi",-1);
            // Sudden = compared with a RECENT check (<=45 min). After a long
            // gap (app killed / phone off) the change is not proven sudden:
            // update the baseline silently, never alert on stale comparison.
            boolean recent=hasPrev&&lastCheck>0
                &&System.currentTimeMillis()-lastCheck<=45*60*1000L;
            double lastGustNext=pr.getFloat("lastGustNext",-1);
            boolean wasRaining=isRainCode(lastCode)||lastPrecip>=0.1;
            boolean nowRaining=isRainCode(code)||precip>=0.1;

            int riskLvl=lightningRiskLevel(code,thunderNext,nowRaining,
                rainProbNext,minutelyProbNext,gustNext);
            // Barometer weak hint: cadence risk only, never an alert.
            // Pressure hint only while fresh (6h): a stale
            // stored hint must not raise cadence forever.
            if(riskLvl<1&&pr.getBoolean("pressureDropHint",false)
                    &&pr.getLong("pressureAt",0)<=System.currentTimeMillis()
                    &&System.currentTimeMillis()
                        -pr.getLong("pressureAt",0)<6*3600*1000L
                    &&pr.getLong("pressureAt",0)>0) riskLvl=1;
            if(pr.getLong("placeGen",0)!=placeGen0) return "moved";
            pr.edit().putInt("riskLevel",riskLvl)
                .putLong("riskUntil",riskLvl>0?System.currentTimeMillis()+60*60*1000L:0)
                .apply();
            // Open-Meteo already counted per call above (main per
            // attempt + 9 blend models + AQI + route/dual points);
            // the old single count here undercounted ~12x.
            // v3.84: score past alerts/forecast vs reality now,
            // then calibrate this check's rain probability.
            evaluateProofAndCalibration(ctx,nowRaining,isThunder(code),rainProbNext);
            // Shadow measurement only (fail-safe, no API, no alert).
            try{ ShadowProof.observe(ctx,lat,lon,nowRaining,
                isThunder(code),-1,rainProbNext);
            }catch(Throwable ignored){}
            int calibHits=pr.getInt("calib_rain_hit",0);
            int calibMisses=pr.getInt("calib_rain_miss",0);
            int rainProbCal=calibratedRainProb(rainProbNext,calibHits,calibMisses);
            int proofHits=pr.getInt("proof_rain_start_hit",0);
            int proofMisses=pr.getInt("proof_rain_start_miss",0);
            pr.edit().putInt("rainProbCalibrated",rainProbCal).apply();
            List<Alert> alerts=new ArrayList<>();
            if(background){
                Alert dual=dualPlaceAlert(ctx,lat,lon);
                if(dual!=null) alerts.add(dual);
            }
            // Lightning: server-only since v3.36 (no phone polling;
            // the server push carries the strike alert, and the
            // dedupe below suppresses a same-type local duplicate).
            if(LIGHTNING_POLLING){
                Alert lightning=lightningAlert(ctx,lat,lon,code,thunderNext,
                    nowRaining,rainProbNext,minutelyProbNext,gustNext);
                if(lightning!=null) alerts.add(lightning);
            }
            if(isThunder(code)) alerts.add(new Alert("thunder",3,"Thunderstorm happening now. If you are outside, go to a safe place."));
            else if(thunderNext) alerts.add(new Alert("thunder",2,"Thunderstorm may arrive within the next 2 hours."));

            boolean radarFreshNow=radarThread!=null&&joinUntil(radarThread,deadline)&&radarBox[0];
            int rainThresh=rainStartThreshold(radarFreshNow,proofHits,proofMisses);
            if(!nowRaining && (rainProbCal>=rainThresh||(minutelyRain>=0.5&&minutelyProbNext>=50)||(rainAmtNext>=1.0&&rainProbCal>=50))){
                int sev=(rainProbCal>=80||rainAmtNext>=5)?3:2;
                alerts.add(new Alert("rain_start",sev,"Rain is coming suddenly. Chance of rain in the next 2 hours: "+rainProbNext+"%. Take an umbrella."));
            }
            if(nowRaining && !wasRaining && recent){
                alerts.add(new Alert("rain_now",2,"Rain has started. Now: "+conditionBn(code)+"."));
            }
            if(wasRaining && !nowRaining && rainProbNext<30 && recent){
                alerts.add(new Alert("rain_stop",1,"Rain has stopped. Sky now: "+conditionBn(code)+"."));
            }
            if(code==65||code==82) alerts.add(new Alert("heavy_rain",3,"Heavy rain falling. Roads may flood, move carefully."));

            if(tempGateAlert){
                String dir=temp>lastTemp?"risen":"dropped";
                java.text.SimpleDateFormat tf=new java.text.SimpleDateFormat("h:mm a",Locale.ENGLISH);
                tf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Dhaka"));
                alerts.add(new Alert("temp_change",2,"Temperature suddenly "+dir+". Now "+Math.round(temp)+"°C, was "+Math.round(lastTemp)+"°C at "+tf.format(new java.util.Date(pr.getLong("lastTempAt",lastCheck)))+"."));
            } else if(!tempGateHold&&Math.abs(tempIn3h-temp)>=6.0){
                String dir=tempIn3h>temp?"rise":"drop";
                java.text.SimpleDateFormat tf=new java.text.SimpleDateFormat("h:mm a",Locale.ENGLISH);
                tf.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Dhaka"));
                alerts.add(new Alert("temp_swing",1,"Temperature will suddenly "+dir+". Now "+Math.round(temp)+"°C, expected "+Math.round(tempIn3h)+"°C by "+tf.format(new java.util.Date(System.currentTimeMillis()+3*3600*1000L))+"."));
            }
            if(feels>=40 && (!hasPrev||pr.getFloat("lastFeels",0)<40)) alerts.add(new Alert("heat",3,"Extreme heat. Feels like "+Math.round(feels)+"°C. Drink water, avoid the sun."));
            else if(feels>=38 && (!hasPrev||pr.getFloat("lastFeels",0)<38)) alerts.add(new Alert("heat",2,"Heat suddenly increased. Feels like "+Math.round(feels)+"°C."));

            if(gustNext>=50 && lastGustNext<50) alerts.add(new Alert("wind",3,"Stormy wind coming. Gusts about "+Math.round(gustNext)+" km/h."));
            else if(gustNext>=40 && lastGustNext<40) alerts.add(new Alert("wind",2,"Strong wind suddenly. Gusts about "+Math.round(gustNext)+" km/h."));

            // Once per episode: a 3 -> 2 -> 3 score flap
            // inside 6 h must not re-trigger (the 2 h
            // dedupe below alone let it buzz again once
            // its window expired while fog was still
            // likely). prevCode falls back to lastCode
            // until lastFogState exists.
            long fogDueNow=System.currentTimeMillis();
            if(code==45&&fogAlertCreatePure(fogMeasured,
                    hasPrev&&recent,
                    prevFogState,pr.getInt("lastCode",-1),
                    pr.getLong("alert_fog",0),
                    pr.getLong("serverAlert_fog",0),
                    pr.getLong("fogHeldAt",0),
                    liveQueuedFog(pr,fogDueNow),fogDueNow))
                alerts.add(new Alert("fog",2,"Dense fog. Be careful on the road."));
            // TAF dense-fog forecast (nearest station): warn hours ahead.
            if(joinUntil(tafThread,deadline)&&tafBox[0]){
                { Alert fa=new Alert("fog_taf",2,"Dense fog is forecast in the coming hours. Be careful on the road.");
                  if(ShadowProof.tafValidTo>System.currentTimeMillis())
                      fa.expiresAt=ShadowProof.tafValidTo;
                  alerts.add(fa); }
                // Fog forecast source: TAF dense-fog forecast.
                try{ long nowMs=System.currentTimeMillis();
                    long ttl=ShadowProof.tafValidTo>nowMs
                        ? Math.max(3600_000L,Math.min(24L*3600*1000,
                            ShadowProof.tafValidTo-nowMs))
                        : 12L*3600*1000;
                    ShadowProof.pending(ctx,lat,lon,"taf_fog","fog",0,false,
                        ShadowProof.tafValidFrom,ttl);
                    ShadowProof.tafValidFrom=0; ShadowProof.tafValidTo=0;
                }catch(Throwable ignored){}
            }

            if(aqi>300 && lastAqi<=300) alerts.add(new Alert("aqi",3,"Air is hazardous. AQI "+aqi+". Stay indoors if you can."));
            else if(aqi>200 && lastAqi<=200) alerts.add(new Alert("aqi",2,"Air is very unhealthy. AQI "+aqi+". Wear a mask outside."));
            else if(aqi>150 && lastAqi<=150 && lastAqi!=-1) alerts.add(new Alert("aqi",2,"Air quality turned unhealthy. AQI "+aqi+". A mask is a good idea outside."));
            // No known previous AQI -> no crossing alert (avoid false alert).

            // Danger keys before the urgent filter drops
            // sev2 dual/fog_taf alerts from the list.
            java.util.Set<String> alertDangerKeys=
                new java.util.HashSet<String>();
            for(Alert a:alerts)
                if(a.key.equals("fog_taf")
                        ||a.key.equals("lightning")
                        ||a.key.startsWith("dual_"))
                    alertDangerKeys.add(a.key);
            // Long gap / first run: only current-danger (sev 3), not "sudden".
            if(!hasPrev||!recent){
                List<Alert> urgent=new ArrayList<>();
                for(Alert a:alerts) if(a.sev>=3) urgent.add(a);
                alerts=urgent;
            }
            // Route emergency has priority, same alert style.
            if(joinUntil(routeThread,deadline)&&routeBox[0]!=null)
                alerts.addAll(0,routeBox[0]);
            // Dedupe: same key within window unless severity increased.
            // Timestamps are written only after the notification is shown,
            // so a blocked notification does not burn the alert.
            List<Alert> fresh=new ArrayList<>();
            long now=System.currentTimeMillis();
            for(Alert a:alerts){
                // Server already alerted this type within 2 hours:
                // local copy suppressed. No server alert -> the
                // local alert below is the backup and still fires.
                if(PushReceiver.serverSuppresses(
                        pr.getLong("serverAlert_"+a.key,0),now)) continue;
                long window=("rain_start".equals(a.key)||"temp_swing".equals(a.key))
                    ?6*3600*1000L:"lightning".equals(a.key)?20*60*1000L:2*3600*1000L;
                long lastT=pr.getLong("alert_"+a.key,0);
                int lastSev=pr.getInt("alertsev_"+a.key,0);
                if(lastT>0&&now>=lastT&&now-lastT<window && a.sev<=lastSev) continue;
                fresh.add(a);
            }
            // Step 2: current danger state (not crossing
            // alerts) drives all-clear tray cancel.
            try{
                java.util.Set<String> danger=
                    new java.util.HashSet<String>();
                if(isThunder(code)||thunderNext)
                    danger.add("thunder");
                if(code==65||code==82) danger.add("heavy_rain");
                if(nowRaining){ danger.add("rain_now");
                    danger.add("rain_start"); }
                else if(rainProbNext>=50||minutelyRain>=0.5)
                    danger.add("rain_start");
                if(fogMeasured||fogLikely)
                    danger.add("fog");
                if(feels>=38) danger.add("heat");
                if(gustNext>=40) danger.add("wind");
                if(aqi>150) danger.add("aqi");
                for(Alert a:alerts){
                    if(a.key.equals("fog_taf")
                            ||a.key.equals("lightning")
                            ||a.key.equals("route_emergency")
                            ||a.key.startsWith("dual_"))
                        danger.add(a.key);
                }
                for(String k:alertDangerKeys) danger.add(k);
                // Unknown != gone: lightning is server-only,
                // TAF/route only count when their fetch
                // actually answered this check.
                java.util.Set<String> unknown=
                    new java.util.HashSet<String>();
                unknown.add("lightning");
                boolean tafOk=false;
                try{ tafOk=joinUntil(tafThread,0)&&tafOkBox[0]; }
                catch(Exception ignored){}
                if(!tafOk) unknown.add("fog_taf");
                boolean routeOk=false;
                try{ routeOk=joinUntil(routeThread,0)
                    &&routeBox[0]!=null&&routeCheckOk; }
                catch(Exception ignored){}
                if(!routeOk) unknown.add("route_emergency");
                if(!step2AqiKnown(aqiFresh,aqi,aqiAt,
                        System.currentTimeMillis()))
                    unknown.add("aqi");
                // Fog not evaluated (rain/thunder) or
                // evidence unknown: fog unknown, never
                // "fog gone" (server parity: a rain check
                // between fog checks keeps the episode).
                if(!fogKnown&&!fogMeasured)
                    unknown.add("fog");
                // Rain degraded: every auxiliary rain
                // source dead beside the main model.
                if(!rainKnownPure(blend!=null,
                        minutelyKnown,rb!=null)){
                    unknown.add("rain_start");
                    unknown.add("rain_now");
                    unknown.add("heavy_rain");
                }
                // Dual local episode: judged only when
                // this background check actually answered.
                if(!background||!dualCheckOk){
                    unknown.add("dual_thunder");
                    unknown.add("dual_heavy_rain");
                    unknown.add("dual_rain_start");
                }
                step2LocalSweep(ctx,danger,unknown);
            }catch(Exception ignored){}

            String updated=new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date());
            // Effective day/night for NOW from today's sunrise/sunset
            // (API is_day can lag at sunset); stored so cached UI is right.
            JSONArray ddTime=daily.optJSONArray("time");
            JSONArray ddSun=daily.optJSONArray("sunrise");
            JSONArray ddSet=daily.optJSONArray("sunset");
            int effIsDay=effectiveIsDay(System.currentTimeMillis(),
                cur.isNull("is_day")?1:cur.optInt("is_day",1),ddTime,ddSun,ddSet);
            // Full UI payload for premium screen
            JSONObject ui=new JSONObject();
            ui.put("place",place); ui.put("temp",temp); ui.put("feels",feels);
            ui.put("code",code); ui.put("isDay",effIsDay);
            ui.put("cond",conditionBn(code)); ui.put("rainProb",rainProbNext);
            ui.put("tmin",tmin); ui.put("tmax",tmax); ui.put("wind",wind);
            ui.put("gust",gust); ui.put("windDir",cur.optDouble("wind_direction_10m",0));
            ui.put("humidity",cur.optDouble("relative_humidity_2m",0));
            ui.put("pressure",cur.optDouble("pressure_msl",0));
            ui.put("precip",precip); ui.put("cloudCover",cloudCover); ui.put("aqi",aqi); ui.put("pm25",pm25); ui.put("aqiAt",aqiAt);
            ui.put("updated",updated); ui.put("curTime",curTime);
            boolean emergNow=isThunder(code)||thunderNext||code==65||code==82
                ||gustNext>=40;
            ui.put("emergency",emergNow);
            ui.put("fetchedAt",System.currentTimeMillis());
            ui.put("rainBuckets",rainBuckets);
            ui.put("rainBuckets8",rainBuckets8);
            ui.put("minutelyProb",minutelyProbNext);
            // hourly next 24h from idx
            JSONArray uh=new JSONArray();
            JSONArray hHum=hourly.optJSONArray("relative_humidity_2m");
            JSONArray hDew=hourly.optJSONArray("dew_point_2m");
            JSONArray hUv=hourly.optJSONArray("uv_index");
            JSONArray hVis=hourly.optJSONArray("visibility");
            JSONArray hDay=hourly.optJSONArray("is_day");
            for(int i=idx;i<Math.min(idx+24,hTime.length());i++){
                JSONObject o=new JSONObject();
                o.put("time",hTime.optString(i,""));
                o.put("temp",(i<hTemp.length()&&!hTemp.isNull(i))?hTemp.optDouble(i,temp):temp);
                o.put("prob",(i<hProb.length()&&!hProb.isNull(i))?hProb.optInt(i,0):0);
                o.put("prec",(i<hPrec.length()&&!hPrec.isNull(i))?hPrec.optDouble(i,0):0);
                int hCodeI=(i<hCode.length()&&!hCode.isNull(i))?hCode.optInt(i,code):code;
                JSONArray hCloud=hourly.optJSONArray("cloud_cover");
                if(hCloud!=null&&i<hCloud.length()&&!hCloud.isNull(i))
                    hCodeI=cloudCode(hCodeI,hCloud.optDouble(i,-1));
                // Now column parity with the canonical pill code.
                if(i==idx) hCodeI=code;
                o.put("code",hCodeI);
                // Hourly icon by the MIDDLE of that hour vs sunrise/sunset:
                // the 17:00 column with sunset 17:15 is mostly night, so it
                // must show the moon, not the sun (API is_day is hour-start).
                int apiDay=hDay!=null&&i<hDay.length()&&!hDay.isNull(i)?hDay.optInt(i,1):1;
                long hourMid=parseIsoMs(hTime.optString(i,""))+30*60*1000L;
                o.put("isDay",effectiveIsDay(hourMid,apiDay,ddTime,ddSun,ddSet));
                uh.put(o);
            }
            ui.put("hourly",uh);
            // v4.38 daily detail: full 7-day hourly (real Open-Meteo
            // fields already fetched) so any day click shows its
            // whole day, not only the next 24 hours.
            JSONArray hWind=hourly.optJSONArray("wind_speed_10m");
            JSONArray hWdir=hourly.optJSONArray("wind_direction_10m");
            JSONArray hFeels=hourly.optJSONArray("apparent_temperature");
            JSONArray ua=new JSONArray();
            for(int i=0;i<hTime.length();i++){
                JSONObject o=new JSONObject();
                o.put("time",hTime.optString(i,""));
                if(i<hTemp.length()&&!hTemp.isNull(i))o.put("temp",hTemp.optDouble(i));
                if(i<hProb.length()&&!hProb.isNull(i))o.put("prob",hProb.optInt(i));
                if(i<hPrec.length()&&!hPrec.isNull(i))o.put("prec",hPrec.optDouble(i));
                int hc=(i<hCode.length()&&!hCode.isNull(i))?hCode.optInt(i,3):3;
                JSONArray hCl=hourly.optJSONArray("cloud_cover");
                if(hCl!=null&&i<hCl.length()&&!hCl.isNull(i))hc=cloudCode(hc,hCl.optDouble(i,-1));
                if(i==idx) hc=code;
                o.put("code",hc);
                if(hHum!=null&&i<hHum.length()&&!hHum.isNull(i))o.put("hum",hHum.optDouble(i));
                if(hWind!=null&&i<hWind.length()&&!hWind.isNull(i))o.put("wind",hWind.optDouble(i));
                if(hWdir!=null&&i<hWdir.length()&&!hWdir.isNull(i))o.put("wdir",hWdir.optDouble(i));
                if(i<hGust.length()&&!hGust.isNull(i))o.put("gust",hGust.optDouble(i));
                if(hUv!=null&&i<hUv.length()&&!hUv.isNull(i))o.put("uv",hUv.optDouble(i));
                if(hFeels!=null&&i<hFeels.length()&&!hFeels.isNull(i))o.put("feels",hFeels.optDouble(i));
                int ad=hDay!=null&&i<hDay.length()&&!hDay.isNull(i)?hDay.optInt(i,1):1;
                o.put("isDay",effectiveIsDay(parseIsoMs(hTime.optString(i,""))+30*60*1000L,ad,ddTime,ddSun,ddSet));
                ua.put(o);
            }
            ui.put("hourlyAll",ua);
            if(hUv!=null&&idx<hUv.length()&&!hUv.isNull(idx)) ui.put("uv",hUv.optDouble(idx,-1));
            // Canonical visibility: station > api > model.
            // The hourly-model fallback must carry the
            // Model source label too (visSource 0), not
            // an unlabelled number.
            if(canonVis>=0&&!Double.isNaN(canonVis))
                ui.put("visibility",canonVis);
            else if(hVis!=null&&idx<hVis.length()&&!hVis.isNull(idx)){
                double modelHourVis=hVis.optDouble(idx,-1);
                if(modelHourVis>=0&&!Double.isNaN(modelHourVis)){
                    ui.put("visibility",modelHourVis);
                    visSource=0;
                }
            }
            ui.put("fogState",fogState); ui.put("visSource",visSource);
            ui.put("fogScore",fogScore);
            if(hDew!=null&&idx<hDew.length()&&!hDew.isNull(idx)) ui.put("dew",hDew.optDouble(idx,0));
            // daily 7
            JSONArray ud=new JSONArray();
            JSONArray dTime=daily.optJSONArray("time"); if(dTime==null)dTime=new JSONArray();
            JSONArray dCode=daily.optJSONArray("weather_code"); if(dCode==null)dCode=new JSONArray();
            JSONArray dMax=daily.optJSONArray("temperature_2m_max"); if(dMax==null)dMax=new JSONArray();
            JSONArray dMin=daily.optJSONArray("temperature_2m_min"); if(dMin==null)dMin=new JSONArray();
            JSONArray dSun=daily.optJSONArray("sunrise"); if(dSun==null)dSun=new JSONArray();
            JSONArray dSet=daily.optJSONArray("sunset"); if(dSet==null)dSet=new JSONArray();
            JSONArray dUv=daily.optJSONArray("uv_index_max");
            JSONArray dRain=daily.optJSONArray("precipitation_sum");
            JSONArray dProb=daily.optJSONArray("precipitation_probability_max");
            JSONArray dGust=daily.optJSONArray("wind_gusts_10m_max");
            for(int i=0;i<dTime.length();i++){
                JSONObject o=new JSONObject();
                o.put("date",dTime.optString(i,""));
                o.put("code",(i<dCode.length()&&!dCode.isNull(i))?dCode.optInt(i,3):3);
                o.put("max",(i<dMax.length()&&!dMax.isNull(i))?dMax.optDouble(i,temp):temp);
                o.put("min",(i<dMin.length()&&!dMin.isNull(i))?dMin.optDouble(i,temp):temp);
                o.put("sunrise",dSun.optString(i,"")); o.put("sunset",dSet.optString(i,""));
                if(dUv!=null&&i<dUv.length()&&!dUv.isNull(i))o.put("uvMax",dUv.optDouble(i,0));
                if(dRain!=null&&i<dRain.length()&&!dRain.isNull(i))o.put("rainSum",dRain.optDouble(i,0));
                if(dProb!=null&&i<dProb.length()&&!dProb.isNull(i))o.put("probMax",dProb.optInt(i,0));
                if(dGust!=null&&i<dGust.length()&&!dGust.isNull(i))o.put("gustMax",dGust.optDouble(i,0));
                ud.put(o);
            }
            ui.put("daily",ud);
            if(pr.getLong("placeGen",0)!=placeGen0) return "moved";
            // UI data always updates; baseline+dedupe only when any alert
            // was actually delivered (else retry next check).
            // v4.76 lastUpdatedMillis advances only when the
            // API data epoch (curTime) actually changes, so
            // reopening/resuming with same data never resets
            // "Updated just now" and the age stays truthful.
            long lastUpd=pr.getLong("lastUpdatedMillis",0);
            String prevCur="";
            try{ String pu=pr.getString("uiData","");
                if(pu.length()>0) prevCur=new JSONObject(pu).optString("curTime",""); }catch(Exception e){}
            if(lastUpd<=0||!curTime.equals(prevCur))
                lastUpd=System.currentTimeMillis();
            pr.edit().putString("uiData",ui.toString())
              .putLong("lastUpdatedMillis",lastUpd)
              .putInt("uiCode",code).putInt("uiIsDay",effIsDay).apply();
            boolean delivered=true;
            boolean heldStored=false;
            // Recheck right before notify/store: a far move
            // during UI build must not buzz old-place alerts.
            if(!fresh.isEmpty()
                    &&pr.getLong("placeGen",0)!=placeGen0)
                return "moved";
            if(!fresh.isEmpty()){
                StringBuilder body=new StringBuilder();
                for(Alert a:fresh){ if(body.length()>0)body.append("\n"); body.append(a.text); }
                body.append("\n").append(place).append(" - now ").append(Math.round(temp)).append("°C, ").append(conditionBn(code));
                int nid=100000+(fresh.get(0).key.hashCode()&Integer.MAX_VALUE)%90000;
                boolean anyEmerg=false;
                for(Alert a:fresh) if(a.sev>=3) anyEmerg=true;
                int maxSev0=1; for(Alert a:fresh) if(a.sev>maxSev0) maxSev0=a.sev;
                boolean mayBuzz=anyEmerg||PendingAlerts.interactive(ctx)
                    ||PendingAlerts.screenOffSoundOn(ctx);
                // eventTs = check start (now): a check that
                // began before an Emergency Stop must not
                // buzz after it. Deferred returns false now.
                long bundleCreated=checkStartedAt>0?checkStartedAt:now;
                AlertMeta bundleMeta=bundleMeta(fresh,bundleCreated);
                {
                    StringBuilder lk2=new StringBuilder();
                    for(Alert a:fresh){
                        if(lk2.length()>0) lk2.append(",");
                        lk2.append(a.key);
                    }
                    bundleMeta.event("local:"+lk2.toString(),"",
                        lk2.toString());
                }
                String bundleTitle=bundleTitle(fresh,bundleMeta);
                delivered=mayBuzz?notifyAlertSevMeta(ctx,bundleTitle,body.toString(),nid,maxSev0,null,null,null,
                        bundleCreated,bundleMeta):false;
                boolean deferredLocal=mayBuzz&&!delivered
                    &&wasLastNotifyDeferred()
                    &&!"stopped".equals(
                        DirectSound.lastPlayOutcome());
                if(!delivered){
                    int maxSev=1; for(Alert a:fresh) if(a.sev>maxSev) maxSev=a.sev;
                    // v4.13 H6: held (screen off + sound OFF) is
                    // NOT delivered. Queue carries keys; dedupe
                    // burns only on confirmed flush delivery.
                    // Deferred is the same: dedupe must NOT
                    // burn at defer time and a retry entry
                    // must exist, or an expired/cancelled
                    // deferred sound was never heard and
                    // never retried. The queued entry burns
                    // localKeys only when flush confirms it
                    // (played, or hash-confirmed after play).
                    StringBuilder lk=new StringBuilder();
                    for(Alert a:fresh){
                        if(lk.length()>0) lk.append(",");
                        lk.append(a.key).append(":").append(a.sev);
                    }
                    heldStored=(!mayBuzz||deferredLocal)
                        &&PendingAlerts.storeLocalMeta(ctx,
                        bundleTitle,body.toString(),maxSev,nid,
                        !mayBuzz,lk.toString(),bundleMeta);
                    if(!mayBuzz&&!heldStored)
                        heldStored=PendingAlerts.storeLocalMeta(
                            ctx,bundleTitle,body.toString(),
                            maxSev,nid,false,lk.toString(),
                            bundleMeta);
                }
                // Local emergency (sev 3, already deduped above:
                // server-suppressed and repeat alerts never reach
                // fresh): Always-on on for a bounded 60-min
                // window, same as a sev-3 server push, so checks
                // tighten to 3 min while danger lasts and then
                // stop by themselves. Started even if this one
                // notification was blocked: the loop re-checks
                // and the dedupe timestamps below are not burned
                // when undelivered, so the alert can still fire.
                if(anyEmerg){
                    try{ EmergencyCoordinator.onSev3(ctx,alertHash(bundleTitle,polishBodyPure(body.toString(),bundleMeta.hazard,null,bundleMeta.eventId,bundleMeta.keysCsv,bundleMeta.nonNormal,bundleMeta.guardCsv)),"local"); }
                    catch(Exception ignored){}
                }
            }
            if(pr.getLong("placeGen",0)!=placeGen0) return "moved";
            if(delivered||heldStored){
              // v4.94: localEventIds RMW under SHOW_LOCK, cap 64
              synchronized(PendingAlerts.SHOW_LOCK){
                // Final guard inside the lock the place reset
                // also takes: a move that landed during
                // notify must not let old-place baseline/
                // dedupe commit over the reset state.
                if(pr.getLong("placeGen",0)!=placeGen0)
                    return "moved";
                SharedPreferences.Editor ed=pr.edit();
                ed.putFloat("lastTemp",(float)temp).putFloat("lastFeels",(float)feels)
                  .putString("lastBlendMembers",tempGateMembers)
                  .putBoolean("tempGateHold",tempGateHold)
                  .putLong("lastTempAt",tempGateHold
                      ?pr.getLong("lastTempAt",pr.getLong("lastCheck",now)):now)
                  .putInt("lastCode",code).putFloat("lastPrecip",(float)precip)
                  .putInt("lastAqi",aqi).putLong("lastAqiAt",aqiAt).putFloat("lastPm25",(float)pm25)
                  .putFloat("lastGustNext",(float)gustNext).putLong("lastCheck",now);
                // Fog episode state advances with the
                // baseline only (delivered/held): an
                // undelivered fog alert does not burn the
                // guard, the next check can still fire it.
                // Rain/thunder checks (fog not evaluated)
                // never reset the episode state. A first
                // confirmation whose sev2 alert was
                // urgent-dropped (first run / long gap)
                // stores 2, not 3, so the next recent
                // check still alerts once instead of the
                // guard reading prev=3 forever.
                if(!fogEvaluated
                        &&pr.getInt("lastFogState",-99)==-99
                        &&(lastCode==45||lastCode==48)
                        &&pr.getLong("alert_fog",0)<=0
                        &&lastCheck>0){
                    // Legacy episode through a rain/thunder
                    // check: seed state+guard before lastCode
                    // is overwritten, else the next confirmed
                    // fog duplicates (server parity).
                    ed.putInt("lastFogState",3);
                    ed.putLong("alert_fog",lastCheck);
                    ed.putLong("lastFogEvalAt",lastCheck);
                }
                if(fogEvaluated){
                    int storeFogState=fogState;
                    // Legacy baseline (no lastFogState yet,
                    // lastCode 45, no alert_fog): seed the
                    // guard from the last check time, server
                    // parity. Without it the first confirmed
                    // check stored likely (2) guard-free and
                    // the next check re-alerted the same
                    // episode once dedupe expired.
                    long legacyFogAt=(prevFogState==-99
                        &&(lastCode==45||lastCode==48)
                        &&pr.getLong("alert_fog",0)<=0)
                        ?lastCheck:0;
                    {
                        boolean fogInFresh=false;
                        for(Alert a:fresh)
                            if(a.key.equals("fog"))
                                fogInFresh=true;
                        long fogAlertAt=pr.getLong("alert_fog",0);
                        if(fogAlertAt<=0) fogAlertAt=legacyFogAt;
                        boolean alertedRecently=fogAlertAt>0
                            &&now-fogAlertAt<6L*3600*1000
                            &&now-fogAlertAt>=-5L*60*1000;
                        long lastFogEvalAt=pr.getLong(
                            "lastFogEvalAt",0);
                        if(lastFogEvalAt<=0&&legacyFogAt>0)
                            lastFogEvalAt=legacyFogAt;
                        // Legacy continuous fog (upgrade, old
                        // alert_fog present): effective prev
                        // is confirmed and lastCheck is the
                        // last fog evaluation, server parity.
                        int effPrevFogState=prevFogState;
                        if(prevFogState==-99&&(lastCode==45||lastCode==48)){
                            effPrevFogState=3;
                            if(lastFogEvalAt<=0)
                                lastFogEvalAt=lastCheck;
                        }
                        storeFogState=fogStoreStatePure(
                            fogState,effPrevFogState,lastFogEvalAt,
                            fogInFresh,alertedRecently,
                            PushReceiver.serverSuppresses(
                                pr.getLong("serverAlert_fog",0),
                                now),now);
                    }
                    ed.putInt("lastFogState",storeFogState);
                    ed.putLong("lastFogEvalAt",now);
                    // Held/deferred fog stamp: fog in fresh
                    // but not delivered means the guard is
                    // only borrowed by the queue; if that
                    // entry expires undelivered, fogHeldAt
                    // lets fogHeldReduePure alert again
                    // instead of prev=3 blocking forever.
                    // Delivered fog clears the stamp.
                    boolean fogInFresh2=false;
                    for(Alert a:fresh)
                        if(a.key.equals("fog")) fogInFresh2=true;
                    if(fogInFresh2&&heldStored&&!delivered)
                        ed.putLong("fogHeldAt",now);
                    else if(fogInFresh2&&delivered)
                        ed.remove("fogHeldAt");
                    // Clear ends the episode (server parity):
                    // drop the alert guard so a later new
                    // fog episode can alert again. Unknown/
                    // possible dips keep it.
                    if(storeFogState==-1){
                        ed.remove("alert_fog");
                        ed.remove("fogHeldAt");
                    }else if(legacyFogAt>0
                            &&pr.getLong("alert_fog",0)<=0){
                        // Persist the legacy seed (a delivered
                        // fog alert below overwrites it with
                        // now). Clear above erases instead.
                        ed.putLong("alert_fog",legacyFogAt);
                    }
                }
                if(delivered) for(Alert a:fresh){
                    ed.putLong("alert_"+a.key,now).putInt("alertsev_"+a.key,a.sev);
                    if("rain_start".equals(a.key)) ed.putLong("proofPendingRainAt",now);
                    if("thunder".equals(a.key)) ed.putLong("proofPendingThunderAt",now);
                }
                if(delivered&&!fresh.isEmpty()){
                    StringBuilder lt=new StringBuilder();
                    for(Alert a:fresh){ if(lt.length()>0)lt.append("\n"); lt.append(a.text); }
                    ed.putLong("lastAlertAt",now).putString("lastAlertText",lt.toString());
                    // v3.87: record each local event identity so
                    // a later server push of the same event is
                    // acked, not buzzed a second time; journal
                    // the fired alerts during an outage episode.
                    String localEvents=pr.getString("localEventIds","");
                    for(Alert a:fresh){
                        String ev=PushReceiver.eventIdFor(a.key,now);
                        localEvents=PushReceiver.eventSetAdd(
                            localEvents,ev,now,64);
                        Outage.journalAdd(ctx,"alert",a.key,a.sev,ev,
                            a.text);
                    }
                    ed.putString("localEventIds",localEvents);
                    for(Alert a:fresh) if("route_departure".equals(a.key))
                        ed.putLong("departAlertFor",pr.getLong("routeDepartAt",0));
                }
                ed.commit();
              }
            }
            if(!fresh.isEmpty())
                return (delivered||heldStored)?"alert":"alert_failed";
            return "ok";
        }catch(Exception e){
            p(ctx).edit().putString("lastError",String.valueOf(e)).putLong("lastErrorAt",System.currentTimeMillis()).apply();
            return "error";
        }
    }
}
