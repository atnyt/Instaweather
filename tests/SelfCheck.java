import java.lang.reflect.*;
import java.util.*;

// Automated self-check for pure Instaweather logic. Run via
// tests/selfcheck.sh before every publish. Exits non-zero on failure.
public class SelfCheck{
    static int fails=0;
    static void ok(boolean cond,String name){
        System.out.println((cond?"PASS ":"FAIL ")+name);
        if(!cond) fails++;
    }
    static boolean close(double a,double b){ return Math.abs(a-b)<1e-9; }

    public static void main(String[] args) throws Exception{
        Class<?> we=Class.forName("com.asif.abohawa.WeatherEngine");
        Method rb=we.getDeclaredMethod("rainbowBucketsFromMinutes",
            long[].class,double[].class,long.class);
        rb.setAccessible(true);
        long now=1700000000L;

        // Full hour of 6 mm/h -> 1.5 mm per 15-min bucket.
        long[] ts=new long[60]; double[] rt=new double[60];
        for(int i=0;i<60;i++){ ts[i]=now+i*60; rt[i]=6.0; }
        double[] b=(double[])rb.invoke(null,ts,rt,now);
        ok(b!=null&&close(b[0],1.5)&&close(b[3],1.5),"rainbow full hour buckets");

        // Sparse (<30 minute rows) -> null, Open-Meteo fallback.
        long[] ts2=new long[10]; double[] rt2=new double[10];
        for(int i=0;i<10;i++){ ts2[i]=now+i*60; rt2[i]=6.0; }
        ok(rb.invoke(null,ts2,rt2,now)==null,"rainbow sparse returns null");

        // Time-shift: same rows read 10 minutes later must drop the
        // first 10 minutes (rain only in minutes 50-59 -> bucket 3
        // holds minutes 45-59 relative to fetch, 35-44 relative to
        // the later read... construct explicit case instead).
        long[] ts3=new long[70]; double[] rt3=new double[70];
        for(int i=0;i<70;i++){ ts3[i]=now+i*60; rt3[i]=(i>=10&&i<25)?12.0:0.0; }
        double[] atFetch=(double[])rb.invoke(null,ts3,rt3,now);
        double[] atLater=(double[])rb.invoke(null,ts3,rt3,now+10*60);
        // At fetch: rain minutes 10-24 -> bucket0 has 5 min, bucket1 10 min.
        ok(atFetch!=null&&close(atFetch[0],5*12.0/60)&&close(atFetch[1],10*12.0/60),
           "rainbow buckets at fetch time");
        // 10 min later: rain is minutes 0-14 from now -> all in bucket0.
        ok(atLater!=null&&close(atLater[0],15*12.0/60)&&close(atLater[1],0),
           "rainbow cache time-shifted to now");

        // Route expiry via a fake SharedPreferences proxy.
        Method expired=we.getDeclaredMethod("routeExpired",
            android.content.SharedPreferences.class,long.class);
        expired.setAccessible(true);
        ok(routeExpired(expired,now*1000,0,now*1000-25*3600*1000L),
           "route older than 24h expires");
        ok(!routeExpired(expired,now*1000,0,now*1000-2*3600*1000L),
           "fresh route does not expire");
        ok(routeExpired(expired,now*1000,now*1000-4*3600*1000L,now*1000-5*3600*1000L),
           "route expires 3h after departure");
        ok(!routeExpired(expired,now*1000,now*1000+3600*1000L,now*1000-30*3600*1000L),
           "future departure route kept even if set >24h ago");

        // Condition names / rain codes sanity.
        Method cond=we.getDeclaredMethod("conditionBn",int.class);
        ok("Fog".equals(cond.invoke(null,45)),"code 45 is Fog");
        Method isRain=we.getDeclaredMethod("isRainCode",int.class);
        isRain.setAccessible(true);
        ok((Boolean)isRain.invoke(null,61)&&!(Boolean)isRain.invoke(null,3),
           "rain code check");

        // Moon phase (Meeus): exact event instants Dec 2026 (UTC):
        // new 9 Dec 00:52, first quarter 17 Dec 05:43,
        // full 24 Dec 01:28, last quarter 30 Dec 19:00.
        Method moonPct=we.getDeclaredMethod("moonPercent",long.class);
        Method moonName=we.getDeclaredMethod("moonName",long.class);
        Method moonIllum=we.getDeclaredMethod("moonIllumFraction",long.class);
        Method moonWax=we.getDeclaredMethod("moonWaxing",long.class);
        Method moonSunX=we.getDeclaredMethod("moonSunX",double.class,boolean.class);
        Method moonSunZ=we.getDeclaredMethod("moonSunZ",double.class);
        moonPct.setAccessible(true); moonName.setAccessible(true);
        moonIllum.setAccessible(true); moonWax.setAccessible(true);
        moonSunX.setAccessible(true); moonSunZ.setAccessible(true);
        java.text.SimpleDateFormat iso=new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'");
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        long dec24=iso.parse("2026-12-24T12:00Z").getTime();
        long dec9=iso.parse("2026-12-09T12:00Z").getTime();
        long dec21=iso.parse("2026-12-21T10:41Z").getTime();
        long tNew=iso.parse("2026-12-09T00:52Z").getTime();
        long tFQ=iso.parse("2026-12-17T05:43Z").getTime();
        long tFull=iso.parse("2026-12-24T01:28Z").getTime();
        long tLQ=iso.parse("2026-12-30T19:00Z").getTime();
        ok((Integer)moonPct.invoke(null,dec24)>=98,"moon near full 24 Dec");
        ok("Full Moon".equals(moonName.invoke(null,dec24)),"moon name Full Moon");
        ok((Integer)moonPct.invoke(null,dec9)<=2,"moon near new 9 Dec");
        ok("New Moon".equals(moonName.invoke(null,dec9)),"moon name New Moon");
        // Meeus percent: 21 Dec 10:41Z real illumination ~90%
        // (the old synodic calc said 92%).
        int p21=(Integer)moonPct.invoke(null,dec21);
        ok(p21>=89&&p21<=91,"moon 21 Dec about 90 percent ("+p21+")");
        ok("Waxing Gibbous".equals(moonName.invoke(null,dec21)),
           "moon name Waxing Gibbous 21 Dec");
        // 0% new / 100% full / 50% quarters at the exact instants.
        ok((Integer)moonPct.invoke(null,tNew)==0,"moon 0 percent at new");
        ok((Double)moonIllum.invoke(null,tNew)<0.01,"moon illum ~0 at new");
        ok((Integer)moonPct.invoke(null,tFull)==100,"moon 100 percent at full");
        ok((Double)moonIllum.invoke(null,tFull)>0.99,"moon illum ~1 at full");
        int pFQ=(Integer)moonPct.invoke(null,tFQ);
        int pLQ=(Integer)moonPct.invoke(null,tLQ);
        ok(pFQ>=49&&pFQ<=51,"moon ~50 percent first quarter ("+pFQ+")");
        ok(pLQ>=49&&pLQ<=51,"moon ~50 percent last quarter ("+pLQ+")");
        // Waxing lit right, waning lit left (northern hemisphere).
        ok((Boolean)moonWax.invoke(null,tFQ),"first quarter waxing");
        ok(!(Boolean)moonWax.invoke(null,tLQ),"last quarter waning");
        ok((Double)moonSunX.invoke(null,0.5,true)>0.99,
           "waxing quarter sun from right, right half lit");
        ok((Double)moonSunX.invoke(null,0.5,false)<-0.99,
           "waning quarter sun from left, left half lit");
        ok(close((Double)moonSunZ.invoke(null,0.0),-1),"new moon sun behind");
        ok(close((Double)moonSunZ.invoke(null,1.0),1),"full moon sun in front");
        ok(close((Double)moonSunZ.invoke(null,0.5),0),"quarter sun side-on");
        // Percent text always matches the lit fraction the view draws.
        for(long t:new long[]{tNew,tFQ,dec21,tFull,tLQ,dec9,dec24}){
            double ill=(Double)moonIllum.invoke(null,t);
            int pct=(Integer)moonPct.invoke(null,t);
            ok(Math.abs(ill*100-pct)<=0.5,
               "percent matches lit fraction at "+new java.util.Date(t));
            ok(ill>=0&&ill<=1,"illum in range at "+new java.util.Date(t));
        }
        // Event finder lands within 30 min of the published instants.
        Method evNear=we.getDeclaredMethod("moonEventInstantNear",long.class,int.class);
        evNear.setAccessible(true);
        long evFull=(Long)evNear.invoke(null,tFull,1);
        long evNew=(Long)evNear.invoke(null,tNew,2);
        ok(Math.abs(evFull-tFull)<=30*60*1000L,
           "full event instant found ("+((evFull-tFull)/60000)+" min off)");
        ok(Math.abs(evNew-tNew)<=30*60*1000L,
           "new event instant found ("+((evNew-tNew)/60000)+" min off)");
        ok((Long)evNear.invoke(null,dec21,1)==0,
           "no full event within 36h of 21 Dec");
        // Notification decision: evening only, once per event.
        Method notifyKind=we.getDeclaredMethod("moonNotifyKind",
            long.class,int.class,long.class,long.class);
        notifyKind.setAccessible(true);
        // 23 Dec 18:00 Dhaka = 12:00Z, full is 24 Dec 01:28Z.
        long eveBeforeFull=iso.parse("2026-12-23T12:00Z").getTime();
        ok((Integer)notifyKind.invoke(null,eveBeforeFull,18,0L,0L)==1,
           "full moon notify evening before");
        long fullKey=evFull/3600000L;
        ok((Integer)notifyKind.invoke(null,eveBeforeFull,18,fullKey,0L)==0,
           "full moon notify deduped same event");
        // Evening after full, still in window, dedupe still blocks.
        long eveAfterFull=iso.parse("2026-12-24T12:00Z").getTime();
        ok((Integer)notifyKind.invoke(null,eveAfterFull,18,fullKey,0L)==0,
           "full moon notify deduped next evening");
        ok((Integer)notifyKind.invoke(null,eveAfterFull,18,0L,0L)==1,
           "full moon catch-up evening after within 30h v5.00");
        // No night spam, no daytime.
        ok((Integer)notifyKind.invoke(null,eveBeforeFull,2,0L,0L)==0,
           "no moon notify at night");
        ok((Integer)notifyKind.invoke(null,eveBeforeFull,12,0L,0L)==0,
           "no moon notify at midday");
        ok((Integer)notifyKind.invoke(null,eveBeforeFull,22,0L,0L)==0,
           "no moon notify after 22:00");
        // 8 Dec 18:00 Dhaka = 12:00Z, new is 9 Dec 00:52Z.
        long eveBeforeNew=iso.parse("2026-12-08T12:00Z").getTime();
        ok((Integer)notifyKind.invoke(null,eveBeforeNew,18,0L,0L)==2,
           "new moon notify evening before");
        long newKey=evNew/3600000L;
        ok((Integer)notifyKind.invoke(null,eveBeforeNew,18,0L,newKey)==0,
           "new moon notify deduped same event");
        // Ordinary evening far from any event: silent.
        ok((Integer)notifyKind.invoke(null,dec21,18,0L,0L)==0,
           "no moon notify on ordinary evening");

        // Radar tile math: Munshiganj z7 -> x96 y55.
        Method tx=we.getDeclaredMethod("tileXFrac",double.class,int.class);
        Method ty=we.getDeclaredMethod("tileYFrac",double.class,int.class);
        tx.setAccessible(true); ty.setAccessible(true);
        ok((int)Math.floor((Double)tx.invoke(null,90.527,7))==96,"radar tile x Munshiganj");
        ok((int)Math.floor((Double)ty.invoke(null,23.56,7))==55,"radar tile y Munshiganj");

        // Radar zoom tile math at 5/6/7 (Munshiganj 23.56, 90.527):
        // each zoom doubles the tile index of the previous one.
        ok((int)Math.floor((Double)tx.invoke(null,90.527,5))==24,"radar tile x z5");
        ok((int)Math.floor((Double)ty.invoke(null,23.56,5))==13,"radar tile y z5");
        ok((int)Math.floor((Double)tx.invoke(null,90.527,6))==48,"radar tile x z6");
        ok((int)Math.floor((Double)ty.invoke(null,23.56,6))==27,"radar tile y z6");
        // Marker fraction stays inside the centre tile at every zoom.
        for(int z=5;z<=7;z++){
            double fx=(Double)tx.invoke(null,90.527,z);
            double fy=(Double)ty.invoke(null,23.56,z);
            ok(fx-Math.floor(fx)>=0&&fx-Math.floor(fx)<1
               &&fy-Math.floor(fy)>=0&&fy-Math.floor(fy)<1,
               "radar marker fraction in tile z"+z);
        }
        // km per pixel: z7 at Munshiganj ~1.12, halves each zoom in.
        Method kpp=we.getDeclaredMethod("kmPerPixel",double.class,int.class);
        kpp.setAccessible(true);
        double k7=(Double)kpp.invoke(null,23.56,7);
        double k5=(Double)kpp.invoke(null,23.56,5);
        ok(k7>1.05&&k7<1.20,"km per pixel z7 ("+k7+")");
        ok(Math.abs(k5-4*k7)<1e-9,"km per pixel z5 is 4x z7");

        // Rain pixel threshold: opaque coloured = rain; transparent,
        // semi-transparent edge and opaque grey clutter = not rain.
        Method irp=we.getDeclaredMethod("isRainPixel",int.class);
        irp.setAccessible(true);
        ok((Boolean)irp.invoke(null,0xFF1E78D2),"opaque blue pixel is rain");
        ok(!(Boolean)irp.invoke(null,0x00000000),"transparent pixel not rain");
        ok(!(Boolean)irp.invoke(null,0x401E78D2),"faint edge pixel not rain");
        ok(!(Boolean)irp.invoke(null,0xFF8A8A8A),"grey clutter pixel not rain");

        // Direction names around the compass, incl. wrap past 360.
        Method dn=we.getDeclaredMethod("directionName",double.class);
        dn.setAccessible(true);
        ok("N".equals(dn.invoke(null,0.0)),"direction 0 = N");
        ok("NE".equals(dn.invoke(null,45.0)),"direction 45 = NE");
        ok("E".equals(dn.invoke(null,90.0)),"direction 90 = E");
        ok("S".equals(dn.invoke(null,180.0)),"direction 180 = S");
        ok("SW".equals(dn.invoke(null,225.0)),"direction 225 = SW");
        ok("NW".equals(dn.invoke(null,315.0)),"direction 315 = NW");
        ok("N".equals(dn.invoke(null,359.0)),"direction 359 = N");
        ok("N".equals(dn.invoke(null,22.4)),"direction 22.4 = N");
        ok("NE".equals(dn.invoke(null,22.6)),"direction 22.6 = NE");

        // Nearest rain: 3x3 rainy block NE of the user.
        Method nr=we.getDeclaredMethod("nearestRain",
            boolean[].class,int.class,int.class,double.class,double.class,double.class);
        nr.setAccessible(true);
        boolean[] grid=new boolean[100*100];
        for(int y=33;y<=40;y++)for(int x=60;x<=67;x++) grid[y*100+x]=true;
        double[] near=(double[])nr.invoke(null,grid,100,100,50.0,50.0,1.0);
        // Closest block pixel (60,40): 10 km east, 10 km north.
        ok(near!=null&&Math.abs(near[0]-Math.hypot(10,10))<1e-9,
           "nearest rain distance NE block");
        ok(near!=null&&"NE".equals(dn.invoke(null,near[1])),
           "nearest rain bearing NE");
        // Rain due south, nearer block wins over a farther one.
        boolean[] grid2=new boolean[100*100];
        for(int y=58;y<=65;y++)for(int x=46;x<=53;x++) grid2[y*100+x]=true;
        for(int y=5;y<=12;y++)for(int x=46;x<=53;x++) grid2[y*100+x]=true;
        double[] near2=(double[])nr.invoke(null,grid2,100,100,50.0,50.0,2.0);
        ok(near2!=null&&Math.abs(near2[0]-16.0)<1e-9
           &&"S".equals(dn.invoke(null,near2[1])),
           "nearest rain picks closer south block, km scale applied");
        // Empty grid and a lone noise pixel both give null.
        ok(nr.invoke(null,new boolean[100*100],100,100,50.0,50.0,1.0)==null,
           "nearest rain empty grid null");
        boolean[] lone=new boolean[100*100]; lone[20*100+20]=true;
        ok(nr.invoke(null,lone,100,100,50.0,50.0,1.0)==null,
           "nearest rain lone noise pixel ignored");
        // Rain on the user pixel itself -> 0 km.
        boolean[] here=new boolean[100*100];
        for(int y=47;y<=54;y++)for(int x=47;x<=54;x++) here[y*100+x]=true;
        double[] near3=(double[])nr.invoke(null,here,100,100,50.0,50.0,1.0);
        ok(near3!=null&&near3[0]==0,"nearest rain at user is 0 km");
        // v4.37 false echo: the verified 2026-12-24 clutter speck
        // (8 sampled px at zoom 7, ~2.24 km/px, ~40 km2) must be
        // ignored, while a real light-rain cell (5x5 px, ~125 km2)
        // at the same scale still counts.
        boolean[] speck=new boolean[100*100];
        for(int y=20;y<=22;y++)for(int x=20;x<=22;x++) speck[y*100+x]=true;
        speck[20*100+20]=false; // 8 px, like the real speck
        ok(nr.invoke(null,speck,100,100,50.0,50.0,2.24)==null,
           "tiny false echo cluster ignored v4.37");
        boolean[] cell=new boolean[100*100];
        for(int y=18;y<=22;y++)for(int x=18;x<=22;x++) cell[y*100+x]=true;
        ok(nr.invoke(null,cell,100,100,50.0,50.0,2.24)!=null,
           "real light rain cell still detected v4.37");
        // A tiny speck nearer than a real cell must not win.
        boolean[] mix=new boolean[100*100];
        for(int y=44;y<=46;y++)for(int x=44;x<=46;x++) mix[y*100+x]=true;
        mix[44*100+44]=false;
        for(int y=18;y<=22;y++)for(int x=18;x<=22;x++) mix[y*100+x]=true;
        double[] nearMix=(double[])nr.invoke(null,mix,100,100,50.0,50.0,2.24);
        ok(nearMix!=null&&nearMix[0]>50,
           "near speck skipped, farther real rain reported v4.37");

        // Tile cache TTL freshness.
        Method cf=we.getDeclaredMethod("cacheFresh",long.class,long.class,long.class);
        cf.setAccessible(true);
        long day=24L*3600*1000;
        ok((Boolean)cf.invoke(null,now*1000,now*1000+29*day,30*day),
           "OSM tile fresh at 29 days");
        ok(!(Boolean)cf.invoke(null,now*1000,now*1000+31*day,30*day),
           "OSM tile stale at 31 days");
        ok((Boolean)cf.invoke(null,now*1000,now*1000+2*3600*1000L,3*3600*1000L),
           "radar tile fresh at 2 hours");
        ok(!(Boolean)cf.invoke(null,now*1000,now*1000+4*3600*1000L,3*3600*1000L),
           "radar tile stale at 4 hours");
        ok(!(Boolean)cf.invoke(null,now*1000+60000,now*1000,3*3600*1000L),
           "future-dated tile not fresh");


        // Lightning (Xweather): risk gate, poll throttle/cap, parsing.
        Method lRisk=we.getDeclaredMethod("lightningRiskLevel",
            int.class,boolean.class,boolean.class,int.class,int.class,double.class);
        lRisk.setAccessible(true);
        ok((Integer)lRisk.invoke(null,95,false,false,0,0,0.0)==2,
           "lightning risk thunder now");
        ok((Integer)lRisk.invoke(null,3,true,false,0,0,0.0)==2,
           "lightning risk thunder next 2h");
        ok((Integer)lRisk.invoke(null,63,false,true,0,0,0.0)==1,
           "lightning risk raining now");
        ok((Integer)lRisk.invoke(null,3,false,false,70,0,0.0)==1,
           "lightning risk rain chance 70");
        ok((Integer)lRisk.invoke(null,3,false,false,50,0,40.0)==1,
           "lightning risk rain chance 50 + gust 40");
        ok((Integer)lRisk.invoke(null,1,false,false,20,10,15.0)==0,
           "lightning no risk clear calm");
        ok((Integer)lRisk.invoke(null,3,false,false,50,0,20.0)==0,
           "lightning no risk moderate chance calm");
        Method lDue=we.getDeclaredMethod("lightningPollDue",
            long.class,long.class,int.class,int.class,String.class);
        lDue.setAccessible(true);
        long t0=now*1000;
        ok((Boolean)lDue.invoke(null,t0,t0-6*60*1000L,2,0,"ok"),
           "lightning poll due thunder after 6 min");
        ok(!(Boolean)lDue.invoke(null,t0,t0-3*60*1000L,2,0,"ok"),
           "lightning poll throttled thunder at 3 min");
        ok(!(Boolean)lDue.invoke(null,t0,t0-6*60*1000L,1,0,"ok"),
           "lightning poll throttled rain-only at 6 min");
        ok((Boolean)lDue.invoke(null,t0,t0-11*60*1000L,1,0,"ok"),
           "lightning poll due rain-only after 11 min");
        ok(!(Boolean)lDue.invoke(null,t0,0L,0,0,"ok"),
           "lightning never polls without risk");
        ok(!(Boolean)lDue.invoke(null,t0,0L,2,450,"ok"),
           "lightning monthly cap blocks poll");
        ok((Boolean)lDue.invoke(null,t0,0L,2,449,"ok"),
           "lightning poll allowed under cap");
        ok(!(Boolean)lDue.invoke(null,t0,0L,2,0,"401"),
           "lightning bad keys stop polling");
        ok(!(Boolean)lDue.invoke(null,t0,0L,2,0,"429"),
           "lightning limit stops polling");
        ok(!(Boolean)lDue.invoke(null,t0,t0+60000L,2,0,"ok"),
           "lightning future last-poll not due");
        Method lKind=we.getDeclaredMethod("lightningErrorKindFrom",
            boolean.class,String.class);
        lKind.setAccessible(true);
        ok("ok".equals(lKind.invoke(null,true,"")),
           "lightning kind success ok");
        ok("ok".equals(lKind.invoke(null,false,"warn_no_data")),
           "lightning kind no strikes still ok");
        ok("401".equals(lKind.invoke(null,false,"invalid_client")),
           "lightning kind invalid client 401");
        ok("429".equals(lKind.invoke(null,false,"maxhits")),
           "lightning kind maxhits 429");
        ok("err".equals(lKind.invoke(null,false,"something_else")),
           "lightning kind unknown err");
        Method lParse=we.getDeclaredMethod("nearestLightning",
            double[].class,double[].class,long[].class);
        lParse.setAccessible(true);
        double[] hit=(double[])lParse.invoke(null,
            new double[]{12.4,6.6,40.0},new double[]{200,45,90},
            new long[]{120,60,120});
        ok(hit!=null&&Math.abs(hit[0]-6.6)<1e-9&&hit[1]==45&&hit[3]==2,
           "lightning nearest within 15km picked, far ignored");
        ok(lParse.invoke(null,new double[]{5.0},new double[]{45},
            new long[]{3600})==null,
           "lightning stale strike ignored");
        ok(lParse.invoke(null,new double[0],new double[0],new long[0])==null,
           "lightning no data gives no alert");
        ok(lParse.invoke(null,new double[]{15.1},new double[]{45},
            new long[]{60})==null,
           "lightning strike beyond 15km ignored");
        double[] hitAge=(double[])lParse.invoke(null,
            new double[]{14.9},new double[]{-1},new long[]{180});
        ok(hitAge!=null&&hitAge[1]==-1&&hitAge[3]==1,
           "lightning bearing optional");
        Method lText=we.getDeclaredMethod("lightningAlertText",
            double.class,double.class,int.class);
        lText.setAccessible(true);
        String lt1=(String)lText.invoke(null,6.6,45.0,1);
        ok(lt1.contains("about 7 km NE")&&lt1.contains("Stay indoors"),
           "lightning text single strike NE");
        String lt2=(String)lText.invoke(null,12.4,200.0,3);
        ok(lt2.contains("3 lightning strikes within 15 km")
           &&lt2.contains("about 12 km S."),
           "lightning text multiple strikes");
        String lt3=(String)lText.invoke(null,0.4,-1.0,1);
        ok(lt3.contains("about 1 km away"),
           "lightning text very close, no bearing");


        // v3.31 stale-age label: fresh hidden, then min/hour/day.
        Method stale=we.getDeclaredMethod("staleAgeLabel",long.class);
        stale.setAccessible(true);
        ok(stale.invoke(null,5*60*1000L)==null,"stale label hidden when fresh");
        ok(stale.invoke(null,10*60*1000L)==null,"stale label hidden at 10 min");
        ok("Updated 25 min ago".equals(stale.invoke(null,25*60*1000L)),
           "stale label minutes");
        ok("Updated 1 hour ago".equals(stale.invoke(null,65*60*1000L)),
           "stale label one hour");
        ok("Updated 6 hours ago".equals(stale.invoke(null,6*3600*1000L)),
           "stale label hours (overnight 16C case)");
        ok("Updated 2 days ago".equals(stale.invoke(null,50*3600*1000L)),
           "stale label days");
        // v3.31 deadlines: foreground bounded, background generous.
        java.lang.reflect.Field fg=we.getDeclaredField("FG_DEADLINE_MS");
        fg.setAccessible(true);
        java.lang.reflect.Field bg=we.getDeclaredField("BG_DEADLINE_MS");
        bg.setAccessible(true);
        ok(fg.getLong(null)>=5000&&fg.getLong(null)<=12000,
           "foreground deadline bounded");
        ok(bg.getLong(null)>fg.getLong(null),
           "background deadline longer than foreground");

        // Google Demo Key v3.32 pure logic: daily guard, fog flag,
        // agreed sky from key-API votes.
        Method gCap=we.getDeclaredMethod("googleUnderCap",int.class);
        gCap.setAccessible(true);
        ok((Boolean)gCap.invoke(null,0)&&(Boolean)gCap.invoke(null,44)
           &&!(Boolean)gCap.invoke(null,45)&&!(Boolean)gCap.invoke(null,100),
           "google daily guard stops at 45 (server shares demo quota)");
        Method gFog=we.getDeclaredMethod("googlePhenomPure",String.class);
        gFog.setAccessible(true);
        ok((Integer)gFog.invoke(null,"FOG")==1
           &&(Integer)gFog.invoke(null,"LIGHT_FOG")==0
           &&(Integer)gFog.invoke(null,"HAZE")==0
           &&(Integer)gFog.invoke(null,"CLEAR")==0,
           "google exact FOG partial phenom only");
        Method gRetry=we.getDeclaredMethod("googleRetryBlockedPure",
           long.class,long.class,boolean.class);
        gRetry.setAccessible(true);
        ok((Boolean)gRetry.invoke(null,1000L,2000L,false)
           &&!(Boolean)gRetry.invoke(null,1000L,2000L,true)
           &&!(Boolean)gRetry.invoke(null,3000L,2000L,false),
           "google stale-obs cooldown blocks, force bypasses");
        Method gSky=we.getDeclaredMethod("googleAgreedSky",double[].class);
        gSky.setAccessible(true);
        ok(close((Double)gSky.invoke(null,new double[]{-1,-1,-1}),-1),
           "google agreed sky no votes");
        ok(close((Double)gSky.invoke(null,new double[]{3,-1,-1}),2),
           "google agreed sky single vote capped partly");
        ok(close((Double)gSky.invoke(null,new double[]{3,2,-1}),2),
           "google agreed sky two votes lower");
        ok(close((Double)gSky.invoke(null,new double[]{3,3,1}),3),
           "google agreed sky three votes middle");

        // v3.33 audit fixes pure logic.
        Method chProb=we.getDeclaredMethod("channelProblem",
            boolean.class,int.class,boolean.class);
        chProb.setAccessible(true);
        ok("".equals(chProb.invoke(null,true,4,false))
           &&"no_popup".equals(chProb.invoke(null,true,3,false))
           &&"sound_off".equals(chProb.invoke(null,true,4,true))
           &&"importance_low".equals(chProb.invoke(null,true,2,false))
           &&"blocked".equals(chProb.invoke(null,false,4,false))
           &&"".equals(chProb.invoke(null,true,-1,false)),
           "channel sound/importance problem decision");
        Method thVote=we.getDeclaredMethod("thunderVote",int.class,int.class);
        Method thConf=we.getDeclaredMethod("thunderConfirmed",int.class,int.class);
        thVote.setAccessible(true); thConf.setAccessible(true);
        ok(!(Boolean)thVote.invoke(null,2,9)
           &&(Boolean)thVote.invoke(null,3,9)
           &&(Boolean)thVote.invoke(null,2,4)
           &&!(Boolean)thVote.invoke(null,2,5),
           "thunderstorm blend vote needs stronger proof");
        ok(!(Boolean)thConf.invoke(null,1,9)
           &&(Boolean)thConf.invoke(null,1,3)
           &&(Boolean)thConf.invoke(null,0,0)
           &&(Boolean)thConf.invoke(null,3,9),
           "main-model thunder downgraded against blend field");
        Method taf=we.getDeclaredMethod("tafDenseFogSoon",
            String.class,long.class,double.class,double.class);
        taf.setAccessible(true);
        long tafNow=iso.parse("2026-12-21T12:00Z").getTime();
        double mLat=23.5596, mLon=90.5268; // Munshiganj, near VGHS
        ok((Boolean)taf.invoke(null,
            "TAF VGHS 211100Z 2112/2212 0300 FG BKN010",tafNow,mLat,mLon),
           "taf dense fog now near Dhaka alerts");
        ok(!(Boolean)taf.invoke(null,
            "TAF VGHS 211100Z 2112/2212 8000 NSW BECMG 2206/2208 0300 FG",
            tafNow,mLat,mLon),
           "taf dense fog tomorrow does not alert today");
        ok((Boolean)taf.invoke(null,
            "TAF VGHS 211100Z 2112/2212 8000 NSW TEMPO 2114/2118 0500 FG",
            tafNow,mLat,mLon),
           "taf tempo dense fog within 12h alerts");
        ok(!(Boolean)taf.invoke(null,
            "TAF VGHS 211100Z 2112/2212 0300 FG BKN010",
            tafNow,22.3569,91.7832),
           "taf Dhaka fog does not alert far away");
        ok(!(Boolean)taf.invoke(null,
            "TAF VGHS 211100Z 2112/2212 1500 FG BKN010",tafNow,mLat,mLon)
           &&!(Boolean)taf.invoke(null,
            "TAF VGHS 211100Z 2112/2212 0300 -FG BKN010",tafNow,mLat,mLon),
           "taf light fog / better visibility does not alert");
        Method rawTaf=we.getDeclaredMethod("extractRawTaf",String.class);
        rawTaf.setAccessible(true);
        ok("TAF VGHS x".equals(rawTaf.invoke(null,
            "[{\"rawTAF\":\"TAF VGHS x\"}]")),
           "taf raw text extracted from json");
        Class<?> nj=Class.forName("com.asif.abohawa.NetJobService");
        Method njLat=nj.getDeclaredMethod("netJobLatencyMs",boolean.class);
        njLat.setAccessible(true);
        ok((Long)njLat.invoke(null,false)==0L
           &&(Long)njLat.invoke(null,true)==10L*60*1000,
           "net job armed offline instant, online pending");

        // v3.36 server sync + dedupe pure logic (PushReceiver).
        Class<?> push=Class.forName("com.asif.abohawa.PushReceiver");
        Method sup=push.getDeclaredMethod("serverSuppresses",
            long.class,long.class);
        sup.setAccessible(true);
        long tNow=now*1000;
        ok((Boolean)sup.invoke(null,tNow-3600*1000L,tNow)
           &&!(Boolean)sup.invoke(null,tNow-2*3600*1000L,tNow)
           &&!(Boolean)sup.invoke(null,tNow-3*3600*1000L,tNow)
           &&!(Boolean)sup.invoke(null,0L,tNow)
           &&(Boolean)sup.invoke(null,tNow+60*1000L,tNow)
           &&!(Boolean)sup.invoke(null,tNow+3600*1000L,tNow),
           "server alert suppresses local same type for 2h only");
        Method keys=push.getDeclaredMethod("serverLocalKeys",String.class);
        keys.setAccessible(true);
        String[] rainKeys=(String[])keys.invoke(null,"rain");
        ok(rainKeys.length==3&&rainKeys[0].equals("rain_start")
           &&rainKeys[1].equals("rain_now"),
           "server rain maps to local rain keys");
        String[] thKeys=(String[])keys.invoke(null,"Thunderstorm");
        ok(thKeys.length==1&&thKeys[0].equals("thunder"),
           "server thunderstorm maps to thunder");
        ok(((String[])keys.invoke(null,"lightning")).length==1
           &&((String[])keys.invoke(null,"fog")).length==2
           &&((String[])keys.invoke(null,"unknown_thing")).length==0
           &&((String[])keys.invoke(null,"")).length==0,
           "server type mapping lightning/fog/unknown");
        Method fromId=push.getDeclaredMethod("typeFromAlertId",String.class);
        fromId.setAccessible(true);
        ok("rain_start".equals(fromId.invoke(null,"rain_start:1718000000"))
           &&"rain".equals(fromId.invoke(null,"rain-1718000000"))
           &&"thunder".equals(fromId.invoke(null,"thunder_1718000000")),
           "alert type parsed from alertId");
        Method body=push.getDeclaredMethod("syncBody",
            double.class,double.class,String.class);
        body.setAccessible(true);
        String sb=(String)body.invoke(null,23.5596,90.5268,"tok:abc");
        ok(sb.equals("{\"lat\":23.559600,\"lon\":90.526800,\"token\":\"tok:abc\"}"),
           "sync body lat/lon/token json");
        Method due=push.getDeclaredMethod("syncDue",long.class,long.class,
            double.class,double.class,double.class,double.class,boolean.class);
        due.setAccessible(true);
        ok((Boolean)due.invoke(null,tNow,tNow,23.56,90.53,23.56,90.53,true)
           &&!(Boolean)due.invoke(null,tNow+5*60*1000L,tNow,
                23.56,90.53,23.56,90.53,false)
           &&(Boolean)due.invoke(null,tNow+11*60*1000L,tNow,
                23.56,90.53,23.56,90.53,false)
           &&(Boolean)due.invoke(null,tNow+60*1000L,tNow,
                23.60,90.53,23.56,90.53,false)
           &&(Boolean)due.invoke(null,tNow,0L,23.56,90.53,0.0,0.0,false),
           "sync throttle 10min same place, moved/forced goes");

        // v3.39 ServerWatch pure decision.
        Class<?> sw=Class.forName("com.asif.abohawa.ServerWatch");
        Method isDown=sw.getDeclaredMethod("isDown",boolean.class,long.class,long.class);
        isDown.setAccessible(true);
        ok(!(Boolean)isDown.invoke(null,true,30L,120L),"server healthy hb30 run120");
        ok((Boolean)isDown.invoke(null,true,91L,120L),"server down hb91");
        ok((Boolean)isDown.invoke(null,false,-1L,-1L),"server down unreachable");
        ok((Boolean)isDown.invoke(null,true,-1L,721L),"server down no hb run721");
        ok((Boolean)isDown.invoke(null,true,-1L,300L),"server missing hb stale v4.91");
        Method jl=sw.getDeclaredMethod("jsonLong",String.class,String.class);
        jl.setAccessible(true);
        ok((Long)jl.invoke(null,"{\"heartbeatAgeSec\":42,\"x\":1}","heartbeatAgeSec")==42L,"jsonLong 42");
        ok((Long)jl.invoke(null,"{\"heartbeatAgeSec\":null}","heartbeatAgeSec")==-1L,"jsonLong null -1");


        // v3.46 Background test verdict from heartbeat log.
        Class<?> bt=Class.forName("com.asif.abohawa.BgTest");
        Method eval=bt.getDeclaredMethod("evaluate",String.class,
            long.class,long.class,long.class,boolean.class);
        eval.setAccessible(true);
        long bs=t0, be=t0+180000L;
        StringBuilder logC=new StringBuilder();
        for(int i=0;i<=18;i++) logC.append(bs+i*10000L).append(",111,")
            .append(i==0?1:0).append(";");
        String[] rc=(String[])eval.invoke(null,logC.toString(),bs,be,bs+5000,true);
        ok("PASS-continuous".equals(rc[0])
           && rc[1].contains("PASS") && rc[2].contains("PASS"),
           "bgtest continuous pass");
        StringBuilder logR=new StringBuilder();
        for(int i=0;i<=3;i++) logR.append(bs+i*10000L).append(",111,0;");
        for(int i=9;i<=18;i++) logR.append(bs+i*10000L).append(",222,0;");
        String[] rr=(String[])eval.invoke(null,logR.toString(),bs,be,bs+5000,false);
        ok("PASS-revived".equals(rr[0]) && rr[2].contains("revived"),
           "bgtest revived pass with gap");
        StringBuilder logF=new StringBuilder();
        for(int i=0;i<=3;i++) logF.append(bs+i*10000L).append(",111,0;");
        String[] rf=(String[])eval.invoke(null,logF.toString(),bs,be,bs+5000,true);
        ok("FAIL".equals(rf[0]),"bgtest dead no recovery fails");
        String[] ri=(String[])eval.invoke(null,logC.toString(),bs,be,bs+5000,false);
        ok("INCONCLUSIVE".equals(ri[0]) && ri[2].contains("INCONCLUSIVE"),
           "bgtest remove not proven inconclusive");
        StringBuilder logS=new StringBuilder();
        for(int i=0;i<=18;i++) logS.append(bs+i*10000L).append(",111,1;");
        String[] rs=(String[])eval.invoke(null,logS.toString(),bs,be,0L,true);
        ok("INCONCLUSIVE".equals(rs[0]) && rs[1].contains("FAIL"),
           "bgtest screen on inconclusive");
        ok("FAIL".equals(((String[])eval.invoke(null,"",bs,be,bs+5000,true))[0])
           || "INCONCLUSIVE".equals(((String[])eval.invoke(null,"",bs,be,bs+5000,true))[0]),
           "bgtest empty log never passes");


        // v3.49 separate modes + death-first + sleep gap.
        Method evalM=bt.getDeclaredMethod("evaluate",String.class,
            long.class,long.class,long.class,boolean.class,String.class);
        evalM.setAccessible(true);
        String[] rm=(String[])evalM.invoke(null,logS.toString(),bs,be,0L,true,"remove");
        ok("PASS-continuous".equals(rm[0]),"bgtest remove-only screen on passes");
        String[] sm=(String[])evalM.invoke(null,logC.toString(),bs,be,bs+5000,false,"screen");
        ok("PASS-continuous".equals(sm[0]),"bgtest screen-only no remove passes");
        StringBuilder logSleep=new StringBuilder();
        for(int i=0;i<=3;i++) logSleep.append(bs+i*10000L).append(",111,0;");
        for(int i=15;i<=18;i++) logSleep.append(bs+i*10000L).append(",111,0;");
        String[] sl=(String[])evalM.invoke(null,logSleep.toString(),bs,be,bs+5000,true,"combined");
        ok("PASS-continuous".equals(sl[0]),"bgtest sleep gap same pid continuous not revived");
        String[] df=(String[])evalM.invoke(null,logF.toString(),bs,be,0L,false,"combined");
        ok("FAIL".equals(df[0]),"bgtest death without proof is FAIL not inconclusive");

        // v3.48 decisive alarm test verdict.
        Class<?> at=Class.forName("com.asif.abohawa.AlarmTest");
        Method aeval=at.getDeclaredMethod("evaluate",long.class,long.class,
            boolean.class,boolean.class,boolean.class,boolean.class);
        aeval.setAccessible(true);
        long aDue=t0+120000L;
        String[] ap=(String[])aeval.invoke(null,aDue,aDue+2000L,true,false,true,false);
        ok("PASS".equals(ap[0])&&ap[1].contains("PASS")&&ap[2].contains("PASS"),
           "alarmtest on-time removed screen-off passes");
        String[] apid=(String[])aeval.invoke(null,aDue,aDue+1000L,false,true,true,false);
        ok("PASS".equals(apid[0]),"alarmtest pid change proves remove");
        String[] alate=(String[])aeval.invoke(null,aDue,aDue+75000L,true,false,true,false);
        ok("PASS-late".equals(alate[0]),"alarmtest late fire is PASS-late");
        String[] afail=(String[])aeval.invoke(null,aDue,0L,true,false,false,false);
        ok("FAIL".equals(afail[0]),"alarmtest no fire fails");
        String[] ainc=(String[])aeval.invoke(null,aDue,aDue+1000L,false,false,true,false);
        ok("INCONCLUSIVE".equals(ainc[0])&&ainc[2].contains("INCONCLUSIVE"),
           "alarmtest remove not proven inconclusive");
        String[] ascr=(String[])aeval.invoke(null,aDue,aDue+1000L,true,false,false,false);
        ok("INCONCLUSIVE".equals(ascr[0])&&ascr[1].contains("FAIL"),
           "alarmtest screen on at fire inconclusive");
        Method ablock=at.getDeclaredMethod("blocking",long.class,
            boolean.class,long.class);
        ablock.setAccessible(true);
        ok((Boolean)ablock.invoke(null,aDue,true,aDue+60000L),
           "alarmtest fresh unwritten blocks bgtest");
        ok(!(Boolean)ablock.invoke(null,aDue,true,aDue+6*60000L),
           "alarmtest stale unwritten past expiry does not block");
        ok(!(Boolean)ablock.invoke(null,0L,true,aDue),
           "alarmtest invalid due does not block");

        // Pending alerts + screen-on catch-up (v3.54) pure helpers.
        Class<?> pa=Class.forName("com.asif.abohawa.PendingAlerts");
        Method exp=pa.getDeclaredMethod("expiryMs",int.class);
        exp.setAccessible(true);
        ok(((Long)exp.invoke(null,3))==6*3600*1000L,"pending sev3 expiry 6h");
        ok(((Long)exp.invoke(null,2))==3*3600*1000L,"pending sev2 expiry 3h");
        ok(((Long)exp.invoke(null,1))==3600*1000L,"pending sev1 expiry 1h");
        Method pexp=pa.getDeclaredMethod("pendingExpired",long.class,int.class,long.class);
        pexp.setAccessible(true);
        long pt0=1700000000000L;
        ok(!(Boolean)pexp.invoke(null,pt0,3,pt0+5*3600*1000L),"pending sev3 alive at 5h");
        ok((Boolean)pexp.invoke(null,pt0,3,pt0+7*3600*1000L),"pending sev3 expired at 7h");
        ok((Boolean)pexp.invoke(null,pt0,1,pt0+2*3600*1000L),"pending sev1 expired at 2h");

        // Step 1 typed hazard: title/icon/action/expiry source.
        Method hfk=we.getDeclaredMethod("hazardForKey",
            String.class,int.class,String.class);
        hfk.setAccessible(true);
        ok("fog_now".equals(hfk.invoke(null,"fog",2,"Dense fog.")),
           "step1 fog key hazard");
        ok("bad_air".equals(hfk.invoke(null,"aqi",2,"Air is hazardous.")),
           "step1 aqi key hazard");
        ok("temp_rising".equals(hfk.invoke(null,"temp_change",2,
            "Temperature suddenly risen.")),
           "step1 temp rising hazard");
        ok("thunderstorm_now".equals(hfk.invoke(null,
            "route_emergency",3,"Thunderstorm on your route.")),
           "step1 route hazard from text");
        Method hft=we.getDeclaredMethod("hazardFromText",
            String.class,String.class);
        hft.setAccessible(true);
        ok("new_moon".equals(hft.invoke(null,"New Moon tonight",
            "Tonight is the new moon.")),
           "step1 new moon before moon fallback");
        ok("bad_air".equals(hft.invoke(null,"Weather suddenly changed",
            "Air is hazardous. AQI 320.")),
           "step1 old payload bad air fallback");
        Method hexp=we.getDeclaredMethod("hazardExpiryMs",
            String.class,int.class);
        hexp.setAccessible(true);
        ok(((Long)hexp.invoke(null,"lightning",3))==20*60*1000L,
           "step1 lightning expiry 20m");
        ok(((Long)hexp.invoke(null,"fog_now",2))==2*3600*1000L,
           "step1 fog expiry 2h");
        ok(((Long)hexp.invoke(null,"bad_air",2))
            .equals((Long)hexp.invoke(null,"bad_air",3)),
           "step1 bad air sev2 sev3 same expiry");
        ok(((Long)hexp.invoke(null,"strong_wind",2))
            .equals((Long)hexp.invoke(null,"strong_wind",3)),
           "step1 wind sev2 sev3 same expiry");
        Method thz=we.getDeclaredMethod("titleForHazard",
            String.class,String.class);
        thz.setAccessible(true);
        ok("Dense fog".equals(thz.invoke(null,"fog_now","x")),
           "step1 fog title");
        ok("Bad air".equals(thz.invoke(null,"bad_air","x")),
           "step1 bad air title");
        ok("Temperature rising".equals(
            thz.invoke(null,"temp_rising","x")),
           "step1 temp rising title");
        Method act=we.getDeclaredMethod("actionLineHazard",
            String.class,int.class,String.class);
        act.setAccessible(true);
        ok("Visibility low. Drive slowly.".equals(
            act.invoke(null,"fog_now",2,"")),
           "step1 fog action");
        ok("Wear a mask outdoors.".equals(
            act.invoke(null,"bad_air",2,"")),
           "step1 bad air action");
        ok("".equals(act.invoke(null,"temp_rising",2,"")),
           "step1 temp rising no warm action");
        ok("".equals(act.invoke(null,"source_problem",2,"")),
           "step1 source no action");
        Method strip=we.getDeclaredMethod("stripDuplicateAdvice",
            String.class,String.class);
        strip.setAccessible(true);
        ok("Rain is coming suddenly. Chance 80%.".equals(
            strip.invoke(null,
              "Rain is coming suddenly. Chance 80%. Take an umbrella.",
              "rain_coming")),
           "step1 duplicate advice stripped");
        // Step 3 copy polish + quiet decision.
        Method polish=we.getDeclaredMethod("polishBodyPure",
            String.class,String.class,String.class,
            String.class,String.class,boolean.class);
        polish.setAccessible(true);
        ok("".equals(polish.invoke(null,
              "Dense fog. Be careful on the road.","fog_now",
              null,"","",false)),
           "step3 fog body action-only");
        ok("Chance of rain in the next 2 hours: 80%.".equals(
            polish.invoke(null,
              "Rain is coming suddenly. Chance of rain in the next 2 hours: 80%. Take an umbrella.",
              "rain_coming",null,"","",false)),
           "step3 rain detail kept");
        ok("AQI 320.".equals(polish.invoke(null,
              "Air is hazardous. AQI 320. Stay indoors if you can.",
              "bad_air",null,"","",false)),
           "step3 aqi detail kept");
        ok("Sky now: Clear.\nMunshiganj - now 18°C, Clear".equals(
            polish.invoke(null,
              "Rain has stopped. Sky now: Clear.\nMunshiganj - now 18°C, Clear",
              "rain_stopped",null,"","",false)),
           "step3 bundle place kept");
        ok("Dense fog.\nRain has stopped.".equals(
            polish.invoke(null,
              "Dense fog.\nRain has stopped.","fog_now",
              null,"","",false)),
           "step3 bundle secondary kept");
        // Blocker 6: secondary hazard name + detail survive
        // even when the primary line is polished.
        ok("Visibility 50 m.\nRain has stopped. Roads are wet.".equals(
            polish.invoke(null,
              "Dense fog. Visibility 50 m.\nRain has stopped. Roads are wet.",
              "fog_now",null,"","",false)),
           "step3 bundle secondary detail kept");
        ok("Chance 80%.\nDense fog. Be careful on the road.".equals(
            polish.invoke(null,
              "Rain is coming suddenly. Chance 80%.\nDense fog. Be careful on the road.",
              "rain_coming",null,"","",false)),
           "step3 bundle secondary line untouched");
        ok("Munshiganj - now 18°C, Fog".equals(
            polish.invoke(null,
              "Dense fog.\nMunshiganj - now 18°C, Fog",
              "fog_now",null,"","",false)),
           "step3 single plus place polished");
        ok("BMD warning text stays.".equals(polish.invoke(null,
              "BMD warning text stays.","bmd_warning",
              null,"","",false)),
           "step3 unknown untouched");
        // Blocker 2: BMD official text never polished,
        // even with a derived hazard.
        ok("Dense fog. Official text.".equals(
            polish.invoke(null,"Dense fog. Official text.",
              "fog_now",null,"","bmd_cap",false)),
           "step3 bmd keys not polished");
        ok("Dense fog. Official text.".equals(
            polish.invoke(null,"Dense fog. Official text.",
              "fog_now",null,"bmd:guid1","",false)),
           "step3 bmd event not polished");
        ok("Dense fog. Official text.".equals(
            polish.invoke(null,"Dense fog. Official text.",
              "rain_stopped","bmd-guid1","","",false)),
           "step3 bmd canonical not polished");
        ok("Dense fog. Official text.".equals(
            polish.invoke(null,"Dense fog. Official text.",
              "fog_now",null,"","",true)),
           "step3 nonNormal not polished");
        ok("Dense fog. Official text.".equals(
            polish.invoke(null,"Dense fog. Official text.",
              "bmd_warning",null,"","",false)),
           "step3 bmd text not polished");
        ok("Dense fog. Note text.".equals(
            polish.invoke(null,"Dense fog. Note text.",
              "reminder",null,"","",false)),
           "step3 calendar note not polished");
        // Blocker 1: quiet channel pre-create entry point
        // is public static for MainActivity startup.
        Method eqc=we.getMethod("ensureQuietChannel",
            android.content.Context.class);
        ok(Modifier.isPublic(eqc.getModifiers())
            &&Modifier.isStatic(eqc.getModifiers())
            &&"weather_info_quiet_v1".equals(
                we.getField("QUIET_CHANNEL").get(null)),
           "step3 quiet channel startup entry");
        Method quiet=we.getDeclaredMethod("quietInfoPure",
            String.class,int.class,String.class,
            String.class,String.class,String.class,
            boolean.class);
        quiet.setAccessible(true);
        ok(Boolean.TRUE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","rain_stop",false)),
           "step3 rain stopped quiet");
        ok(Boolean.TRUE.equals(quiet.invoke(null,
              "full_moon",1,"moon:1:1","","","",false)),
           "step3 moon quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",2,null,"","","rain_stop",false)),
           "step3 sev2 never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",3,null,"","","rain_stop",false)),
           "step3 sev3 never quiet");
        // Blocker 5: invalid sev never quiet (fail-safe).
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",0,null,"","","rain_stop",false)),
           "step3 sev0 never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",-1,null,"","","rain_stop",false)),
           "step3 sev-1 never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "reminder",1,"calendar:1:2","","",
              "calendar_reminder",false)),
           "step3 calendar never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,"calendar:1:2","","",
              "rain_stop",false)),
           "step3 calendar canonical never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","update-silent",
              "rain_stop",false)),
           "step3 update untouched");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","route_departure",
              false)),
           "step3 route never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "",1,null,"","","",false)),
           "step3 unknown buzzes");
        // Blocker 2: BMD official never quiet, even with
        // a derived info hazard at sev1.
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","bmd_cap",false)),
           "step3 bmd keys never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"bmd:guid1","","",false)),
           "step3 bmd event never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,"bmd-guid1","","","",false)),
           "step3 bmd canonical never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","rain_stop",true)),
           "step3 nonNormal never quiet");
        // Blocker 4: calendar/reminder/holiday/test/route
        // keys and calendar:/control: ids never quiet,
        // whatever the hazard says.
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","",
              "calendar_reminder",false)),
           "step3 calendar key never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","reminder",false)),
           "step3 reminder key never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","",
              "calendar_holiday",false)),
           "step3 holiday key never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","holiday",false)),
           "step3 holiday key2 never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","test",false)),
           "step3 test key never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"","","emergency_test",
              false)),
           "step3 test key2 never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"calendar:1:2","","",
              false)),
           "step3 calendar event never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "source_back",1,null,"control:server_ok","","",
              false)),
           "step3 control event never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "source_back",1,"control:server_ok","","","",
              false)),
           "step3 control canonical never quiet");
        ok("Stay indoors. Wear a mask outdoors.".equals(
            act.invoke(null,"bad_air",3,"")),
           "step3 aqi sev3 indoors action");
        // Step 3 audit fixes: bundle primary is the line
        // whose lead belongs to the primary hazard, even
        // when it is not first; secondary name/detail and
        // a place-line-first stay untouched.
        ok(("Rain has stopped. Roads are wet.\n"
            +"Visibility 50 m.").equals(polish.invoke(null,
              "Rain has stopped. Roads are wet.\n"
              +"Dense fog. Visibility 50 m.","fog_now",
              null,"","",false)),
           "step3 bundle primary not first secondary kept");
        ok(("Munshiganj - now 18°C, Fog\n"
            +"Rain has stopped. Roads are wet.\n"
            +"Visibility 50 m.").equals(polish.invoke(null,
              "Munshiganj - now 18°C, Fog\n"
              +"Rain has stopped. Roads are wet.\n"
              +"Dense fog. Visibility 50 m.","fog_now",
              null,"","",false)),
           "step3 bundle place first primary not first");
        ok(("Munshiganj - now 18°C, Clear\n"
            +"Sky now: Clear.").equals(polish.invoke(null,
              "Munshiganj - now 18°C, Clear\n"
              +"Rain has stopped. Sky now: Clear.",
              "rain_stopped",null,"","",false)),
           "step3 place first single polished");
        ok(("Rain has stopped. Roads are wet.\n"
            +"Strong wind suddenly. Gusts 40.").equals(
            polish.invoke(null,
              "Rain has stopped. Roads are wet.\n"
              +"Strong wind suddenly. Gusts 40.","fog_now",
              null,"","",false)),
           "step3 bundle no primary lead untouched");
        // Missing space after the thunderstorm lead.
        ok("Visibility 50 m.".equals(polish.invoke(null,
              "Thunderstorm happening now.Visibility 50 m.",
              "thunderstorm_now",null,"","",false)),
           "step3 thunderstorm lead missing space");
        ok(("May arrive within the next 2 hours. "
            +"Chance 80%.").equals(polish.invoke(null,
              "Thunderstorm may arrive within the next "
              +"2 hours.Chance 80%.","thunderstorm_coming",
              null,"","",false)),
           "step3 thunderstorm replacement space joined");
        // Guard parity: cal/calh, suffixed keys, prefixed
        // ids, sim/server/control identities never quiet.
        String[] guardKeys3={"cal","calh","reminder_1",
            "holiday_2027","bmd_alert","a_test_b","testing",
            "control_x","server_ok","server_down","sim",
            "route_x"};
        for(String gk:guardKeys3)
            ok(Boolean.FALSE.equals(quiet.invoke(null,
                  "rain_stopped",1,null,"","",gk,false)),
               "step3 guard key never quiet "+gk);
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,"ev-calendar-1","","","",
              false)),
           "step3 ev-calendar id never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"push:bmd:1","","",
              false)),
           "step3 push bmd event never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,null,"cal:42","","",false)),
           "step3 cal event never quiet");
        ok(Boolean.FALSE.equals(quiet.invoke(null,
              "rain_stopped",1,"calh:1","","","",false)),
           "step3 calh id never quiet");
        // Cancel/update actions guard case-insensitively.
        for(String ga:new String[]{"CANCEL","Cancel-silent",
                "All_Clear"," ALL-CLEAR ","UPDATE-SILENT"})
            ok(Boolean.FALSE.equals(quiet.invoke(null,
                  "rain_stopped",1,null,"",ga,"rain_stop",
                  false)),
               "step3 action never quiet "+ga.trim());
        // Guard keys/ids also block polish (holiday and
        // calendar/control copy stays exact).
        for(String gk:new String[]{"holiday_2027",
                "calendar_reminder","reminder_1",
                "control_x","a_test_b"})
            ok("Rain has stopped. Meeting at 5.".equals(
                polish.invoke(null,
                  "Rain has stopped. Meeting at 5.",
                  "rain_stopped",null,"",gk,false)),
               "step3 guard key not polished "+gk);
        ok("Rain has stopped. Meeting at 5.".equals(
            polish.invoke(null,
              "Rain has stopped. Meeting at 5.",
              "rain_stopped",null,"cal:42","",false)),
           "step3 cal event not polished");
        ok("Rain has stopped. Meeting at 5.".equals(
            polish.invoke(null,
              "Rain has stopped. Meeting at 5.",
              "rain_stopped","ev-calendar-1","","",false)),
           "step3 ev-calendar id not polished");
        // Guard must not overreach: source_ok stays quiet.
        ok(Boolean.TRUE.equals(quiet.invoke(null,
              "source_back",1,null,"","","source_ok",false)),
           "step3 source_ok still quiet");
        // Empty-body fallback: bad_air sev1 lead-only
        // polishes empty and has no action, so the final
        // body falls back to the original (every hazard).
        Method finalBody=we.getDeclaredMethod("finalBodyPure",
            String.class,String.class,String.class,int.class,
            String.class);
        finalBody.setAccessible(true);
        ok("".equals(polish.invoke(null,
              "Air quality turned unhealthy.","bad_air",
              null,"","",false)),
           "step3 bad_air lead-only polishes empty");
        ok("Air quality turned unhealthy.".equals(
            finalBody.invoke(null,"",
              "Air quality turned unhealthy.","bad_air",1,
              "Bad air")),
           "step3 bad_air sev1 final body fallback");
        ok("Temperature suddenly risen.".equals(
            finalBody.invoke(null,"",
              "Temperature suddenly risen.","temp_rising",1,
              "Temperature rising")),
           "step3 temp rising final body fallback");
        ok("Bad air".equals(finalBody.invoke(null,"","",
              "bad_air",1,"Bad air")),
           "step3 empty original title fallback");
        ok("".equals(finalBody.invoke(null,"","Dense fog.",
              "fog_now",2,"Dense fog")),
           "step3 fog action fills final body");
        // Quiet ternary wiring, pure channel choice.
        Method channelFor=we.getDeclaredMethod(
            "channelForPure",boolean.class,boolean.class);
        channelFor.setAccessible(true);
        ok("weather_info_quiet_v1".equals(
            channelFor.invoke(null,true,false)),
           "step3 quiet channel wiring");
        ok("emergency_direct_v1".equals(
            channelFor.invoke(null,false,true)),
           "step3 emergency channel wiring");
        ok("weather_alerts_direct_v1".equals(
            channelFor.invoke(null,false,false)),
           "step3 normal channel wiring");
        // Flush sev fail-safe: missing/garbage (optInt
        // fallback 0) buzzes at sev2, exact sev1 quiet.
        Method flushSev=pa.getDeclaredMethod("flushSevPure",
            int.class);
        flushSev.setAccessible(true);
        ok((Integer)flushSev.invoke(null,0)==2,
           "step3 flush missing sev buzzes");
        ok((Integer)flushSev.invoke(null,-1)==2,
           "step3 flush garbage sev buzzes");
        ok((Integer)flushSev.invoke(null,1)==1,
           "step3 flush exact sev1 unchanged");
        ok((Integer)flushSev.invoke(null,2)==2
            &&(Integer)flushSev.invoke(null,3)==3
            &&(Integer)flushSev.invoke(null,99)==3,
           "step3 flush sev2 sev3 unchanged");
        // key/localKeys fallback reaches the guard.
        Method chooseKeys3=pa.getDeclaredMethod("chooseKeys",
            String.class,String.class,String.class);
        chooseKeys3.setAccessible(true);
        String keyFallback=(String)chooseKeys3.invoke(null,
            "","calendar_reminder","");
        String localFallback=(String)chooseKeys3.invoke(
            null,"","","reminder_1:1");
        ok("calendar_reminder".equals(keyFallback)
            &&Boolean.FALSE.equals(quiet.invoke(null,
                  "rain_stopped",1,null,"","",keyFallback,
                  false)),
           "step3 key fallback guard quiet");
        ok("reminder_1:1".equals(localFallback)
            &&Boolean.FALSE.equals(quiet.invoke(null,
                  "rain_stopped",1,null,"","",localFallback,
                  false))
            &&"Rain has stopped. Meeting at 5.".equals(
                polish.invoke(null,
                  "Rain has stopped. Meeting at 5.",
                  "rain_stopped",null,"",localFallback,
                  false)),
           "step3 localKeys fallback guard polish quiet");
        // Step3 fix: guard union keys+key+localKeys+type
        // +scopeKind; a clean keys must not hide a guard
        // in any other field, on polish and quiet paths.
        Method guardUnion=we.getDeclaredMethod(
            "guardUnionPure",String.class,String.class,
            String.class,String.class,String.class);
        guardUnion.setAccessible(true);
        Method quietG=we.getDeclaredMethod("quietInfoPure",
            String.class,int.class,String.class,
            String.class,String.class,String.class,
            boolean.class,String.class);
        quietG.setAccessible(true);
        Method polishG=we.getDeclaredMethod("polishBodyPure",
            String.class,String.class,String.class,
            String.class,String.class,boolean.class,
            String.class);
        polishG.setAccessible(true);
        String[][] guardFields={
            {"rain_stop","reminder_1","","",""},
            {"rain_stop","","reminder_1:1","",""},
            {"rain_stop","","","calendar_reminder",""},
            {"rain_stop","","","","route"},
            {"rain_stop","","","","bmd"},
            {"rain_stop","cal","","",""}};
        for(String[] gf:guardFields){
            String union=(String)guardUnion.invoke(null,
                gf[0],gf[1],gf[2],gf[3],gf[4]);
            ok(Boolean.FALSE.equals(quietG.invoke(null,
                  "rain_stopped",1,null,"","",gf[0],false,
                  union)),
               "step3 guard union never quiet "+union);
            ok("Rain has stopped. Meeting at 5.".equals(
                polishG.invoke(null,
                  "Rain has stopped. Meeting at 5.",
                  "rain_stopped",null,"",gf[0],false,union)),
               "step3 guard union not polished "+union);
        }
        // scopeKind alone (clean keys) guards both paths;
        // clean scopeKind keeps quiet/polish.
        ok(Boolean.FALSE.equals(quietG.invoke(null,
              "rain_stopped",1,null,"","","rain_stop",false,
              "route")),
           "step3 scopeKind route never quiet");
        ok("Rain has stopped. Meeting at 5.".equals(
            polishG.invoke(null,
              "Rain has stopped. Meeting at 5.",
              "rain_stopped",null,"","rain_stop",false,
              "route")),
           "step3 scopeKind route not polished");
        ok(Boolean.TRUE.equals(quietG.invoke(null,
              "rain_stopped",1,null,"","","rain_stop",false,
              "primary")),
           "step3 scopeKind primary still quiet");
        // Exact sev: 1.9 never quiet (fetch/flush parse).
        Method sevExact=pa.getDeclaredMethod(
            "sevExactPure",Object.class);
        sevExact.setAccessible(true);
        Method flushSevObj=pa.getDeclaredMethod(
            "flushSevPure",Object.class);
        flushSevObj.setAccessible(true);
        ok((Integer)sevExact.invoke(null,Double.valueOf(1.9))==0
            &&(Integer)flushSevObj.invoke(null,
                Double.valueOf(1.9))==2,
           "step3 sev 1.9 buzzes not quiet");
        ok((Integer)sevExact.invoke(null,"1.9")==0
            &&(Integer)flushSevObj.invoke(null,"1abc")==2
            &&(Integer)flushSevObj.invoke(null,
                Boolean.TRUE)==2
            &&(Integer)flushSevObj.invoke(null,
                (Object)null)==2,
           "step3 sev garbage buzzes");
        ok((Integer)sevExact.invoke(null,Integer.valueOf(1))==1
            &&(Integer)sevExact.invoke(null,"1")==1
            &&(Integer)sevExact.invoke(null,
                Double.valueOf(2.0))==2
            &&(Integer)sevExact.invoke(null,
                Double.valueOf(3.0))==3,
           "step3 sev exact 1 2 3 unchanged");
        // temp forecast lead parity + empty-body fallback.
        ok("".equals(polish.invoke(null,
              "Temperature suddenly dropped.",
              "temp_falling_forecast",null,"","",false)),
           "step3 temp falling forecast lead polished");
        ok("Drop of 4 degrees expected.".equals(
            polish.invoke(null,
              "Temperature suddenly dropped. "
              +"Drop of 4 degrees expected.",
              "temp_falling_forecast",null,"","",false)),
           "step3 temp falling forecast detail kept");
        ok("".equals(polish.invoke(null,
              "Temperature suddenly risen.",
              "temp_rising_forecast",null,"","",false)),
           "step3 temp rising forecast lead polished");
        ok("Temperature suddenly risen.".equals(
            finalBody.invoke(null,"",
              "Temperature suddenly risen.",
              "temp_rising_forecast",1,
              "Temperature rising")),
           "step3 temp rising forecast final fallback");
        ok("".equals(finalBody.invoke(null,"",
              "Temperature suddenly dropped.",
              "temp_falling_forecast",1,
              "Temperature falling")),
           "step3 temp falling forecast action fills");
        Method holExp=we.getDeclaredMethod("holidayExpiryAt",long.class);
        holExp.setAccessible(true);
        long holCreated=java.time.Instant
            .parse("2026-12-30T05:54:00Z").toEpochMilli();
        ok(((Long)holExp.invoke(null,holCreated))
            ==java.time.Instant.parse("2026-12-30T17:59:59.999Z")
                .toEpochMilli(),
           "step1 holiday Asia Dhaka day end");
        Class<?> alertCls=Class.forName(
            "com.asif.abohawa.WeatherEngine$Alert");
        Constructor<?> alertCtor=alertCls.getDeclaredConstructor(
            String.class,int.class,String.class);
        alertCtor.setAccessible(true);
        Method bundle=we.getDeclaredMethod("bundleMeta",
            java.util.List.class,long.class);
        bundle.setAccessible(true);
        java.util.List<Object> bundleAlerts=new java.util.ArrayList<>();
        bundleAlerts.add(alertCtor.newInstance("fog",2,"Dense fog."));
        bundleAlerts.add(alertCtor.newInstance("rain_stop",1,
            "Rain has stopped."));
        Object meta=bundle.invoke(null,bundleAlerts,pt0);
        Field metaHazard=meta.getClass().getDeclaredField("hazard");
        Field metaExpires=meta.getClass().getDeclaredField("expiresAt");
        metaHazard.setAccessible(true); metaExpires.setAccessible(true);
        ok("fog_now".equals(metaHazard.get(meta))
            &&((Long)metaExpires.get(meta))==pt0+30*60*1000L,
           "step1 bundle primary hazard earliest expiry");
        java.util.List<Object> emergAlerts=new java.util.ArrayList<>();
        emergAlerts.add(alertCtor.newInstance("heavy_rain",3,
            "Heavy rain falling."));
        emergAlerts.add(alertCtor.newInstance("thunder",3,
            "Thunderstorm happening now."));
        Object emergMeta=bundle.invoke(null,emergAlerts,pt0);
        ok("thunderstorm_now".equals(metaHazard.get(emergMeta))
            &&((Long)metaExpires.get(emergMeta))==pt0+45*60*1000L,
           "step1 bundle urgency primary");


        // Step 1 review edge cases.
        ok("".equals(hfk.invoke(null,"alert",2,"Dense fog.")),
           "step1 unknown key empty hazard");
        ok("thunderstorm_now".equals(hft.invoke(null,"",
            "Thunderstorm with strong wind.")),
           "step1 thunderstorm before wind");
        ok("".equals(hft.invoke(null,"",
            "Window train scold latest.")),
           "step1 word boundary no false hazard");
        Method normal=we.getDeclaredMethod("isNormalWeather",
            String.class,int.class,String.class,String.class);
        normal.setAccessible(true);
        ok(!(Boolean)normal.invoke(null,"BMD warning",2,
            "fog_now","bmd_cap"),
           "step1 BMD sev2 never normal");
        ok(!(Boolean)normal.invoke(null,"Strong wind",2,
            "strong_wind","route_departure"),
           "step1 route sev2 never normal");
        ok((Boolean)normal.invoke(null,"Dense fog",2,
            "fog_now","fog"),
           "step1 fog sev2 normal");
        ok("Stay indoors, away from open fields, trees and water."
            .equals(act.invoke(null,"lightning",3,"")),
           "step1 lightning action trees water");
        java.util.List<Object> routeAlerts=new java.util.ArrayList<>();
        routeAlerts.add(alertCtor.newInstance("route_departure",2,
            "Strong wind on your route."));
        Object routeMeta=bundle.invoke(null,routeAlerts,pt0);
        Field metaNonNormal=routeMeta.getClass()
            .getDeclaredField("nonNormal");
        metaNonNormal.setAccessible(true);
        ok((Boolean)metaNonNormal.get(routeMeta),
           "step1 route bundle nonNormal");


        ok("extreme_heat".equals(hft.invoke(null,"",
            "Heat wave warning.")),
           "step1 heat wave hazard");
        ok("extreme_heat".equals(hft.invoke(null,"",
            "Heatwave warning.")),
           "step1 heatwave hazard");
        Class<?> pendingCls=Class.forName(
            "com.asif.abohawa.PendingAlerts");
        Class<?> metaCls=Class.forName(
            "com.asif.abohawa.WeatherEngine$AlertMeta");
        java.lang.reflect.Constructor<?> metaCtor=
            metaCls.getDeclaredConstructor(String.class,
                long.class,long.class,boolean.class);
        metaCtor.setAccessible(true);
        Method merge=pendingCls.getDeclaredMethod("mergeMetaValues",
            String.class,long.class,boolean.class,
            String.class,long.class,metaCls);
        merge.setAccessible(true);
        Field mergeHazard=metaCls.getDeclaredField("hazard");
        Field mergeExpires=metaCls.getDeclaredField("expiresAt");
        Field mergeNonNormal=metaCls.getDeclaredField("nonNormal");
        mergeHazard.setAccessible(true);
        mergeExpires.setAccessible(true);
        mergeNonNormal.setAccessible(true);
        Object incomingEmpty=metaCtor.newInstance(
            "fog_now",pt0,pt0+3600000L,false);
        Object mergedKeep=merge.invoke(null,"strong_wind",
            pt0+7200000L,true,"",0L,incomingEmpty);
        ok("strong_wind".equals(mergeHazard.get(mergedKeep))
            &&mergeExpires.getLong(mergedKeep)==pt0+7200000L
            &&mergeNonNormal.getBoolean(mergedKeep),
           "step1 merge empty zero false preserves old");
        Object incomingExplicit=metaCtor.newInstance(
            "fog_now",pt0,pt0+3600000L,false);
        Object mergedReplace=merge.invoke(null,"strong_wind",
            pt0+7200000L,true,"fog_now",pt0+3600000L,
            incomingExplicit);
        ok("fog_now".equals(mergeHazard.get(mergedReplace))
            &&mergeExpires.getLong(mergedReplace)==pt0+3600000L
            &&mergeNonNormal.getBoolean(mergedReplace),
           "step1 merge explicit replaces nonNormal stays");


        Method chooseKeys=pendingCls.getDeclaredMethod(
            "chooseKeys",String.class,String.class,String.class);
        chooseKeys.setAccessible(true);
        ok("route_departure".equals(chooseKeys.invoke(null,
            "","route_departure","")),
           "step1 empty keys falls back to key");
        ok("fog,wind".equals(chooseKeys.invoke(null,
            "fog,wind","route_departure","")),
           "step1 non-empty keys win");
        Method explicit=metaCls.getDeclaredMethod("explicit",
            String.class,long.class);
        explicit.setAccessible(true);
        Object fallbackMeta=metaCtor.newInstance(
            "fog_now",pt0,pt0+3600000L,false);
        explicit.invoke(fallbackMeta,"",0L);
        Method resolve=we.getDeclaredMethod("resolveMeta",
            metaCls,String.class,String.class,int.class,
            long.class,String.class);
        resolve.setAccessible(true);
        Object resolvedFallback=resolve.invoke(null,fallbackMeta,
            "Dense fog","Dense fog.",2,pt0,"alert-1");
        Field explicitHazardField=metaCls.getDeclaredField(
            "explicitHazard");
        Field explicitExpiresField=metaCls.getDeclaredField(
            "explicitExpiresAt");
        explicitHazardField.setAccessible(true);
        explicitExpiresField.setAccessible(true);
        ok("".equals(explicitHazardField.get(resolvedFallback))
            &&explicitExpiresField.getLong(resolvedFallback)==0,
           "step1 fallback meta explicit stays empty");

        Method scu=pa.getDeclaredMethod("shouldCatchUp",long.class,long.class,long.class);
        scu.setAccessible(true);
        ok((Boolean)scu.invoke(null,pt0,pt0,pt0+10*60*1000L),"catchup stale data fires");
        ok(!(Boolean)scu.invoke(null,pt0+599*1000L,0L,pt0+600*1000L),"catchup fresh data skips");
        ok(!(Boolean)scu.invoke(null,pt0,pt0+585*1000L,pt0+600*1000L),"catchup debounce 20s");
        Method ssf=pa.getDeclaredMethod("shouldScreenFlush",long.class,long.class);
        ssf.setAccessible(true);
        ok((Boolean)ssf.invoke(null,0L,pt0),"screen flush first time fires");
        ok(!(Boolean)ssf.invoke(null,pt0,pt0+2000L),"screen flush pair debounce 3s");
        ok((Boolean)ssf.invoke(null,pt0,pt0+4000L),"screen flush after 3s fires, no stale gate");


        // Smooth v3.60 pure helpers: duplicate gate + listener
        // off-screen check due logic.
        Class<?> we360=Class.forName("com.asif.abohawa.WeatherEngine");
        Method dup=we360.getDeclaredMethod("duplicateSuppressed",
            String.class,long.class,String.class,long.class);
        dup.setAccessible(true);
        ok((Boolean)dup.invoke(null,"9:123",pt0,"9:123",pt0+60000L),
           "duplicate same hash 1min suppressed");
        ok(!(Boolean)dup.invoke(null,"9:123",pt0,"9:123",pt0+31*60*1000L),
           "duplicate after 30min allowed");
        ok(!(Boolean)dup.invoke(null,"9:123",pt0,"9:999",pt0+60000L),
           "duplicate different hash allowed");
        Method ah=we360.getDeclaredMethod("alertHash",String.class,String.class);
        ah.setAccessible(true);
        ok(ah.invoke(null,"A","B").equals(ah.invoke(null,"A","B")),
           "alert hash stable");
        Class<?> lp=Class.forName("com.asif.abohawa.ListenerProbeService");
        Method soc=lp.getDeclaredMethod("shouldOffscreenCheck",
            long.class,long.class,long.class,boolean.class);
        soc.setAccessible(true);
        ok((Boolean)soc.invoke(null,pt0,pt0,pt0+3*60*1000L,false),
           "offscreen check due at 3min screen off v3.64");
        ok(!(Boolean)soc.invoke(null,pt0,pt0,pt0+3*60*1000L,true),
           "offscreen check skipped screen on");
        ok(!(Boolean)soc.invoke(null,pt0,pt0,pt0+2*60*1000L,false),
           "offscreen check not due at 2min");
        Method oi=lp.getDeclaredMethod("offscreenIntervalMs",
            boolean.class);
        oi.setAccessible(true);
        ok((Long)oi.invoke(null,false)==5*60*1000L,
           "offscreen interval 5min calm adaptive v3.83");
        ok((Long)oi.invoke(null,true)==10*60*1000L,
           "offscreen interval 10min calm low battery");
        ok((Boolean)soc.invoke(null,0L,0L,pt0,false),
           "offscreen check first time due");

        // Always-on auto-off v3.61 pure deadline decision:
        // past deadline never on, whatever the reason.
        Class<?> ao361=Class.forName("com.asif.abohawa.AlwaysOnService");
        Method wo=ao361.getDeclaredMethod("windowOpen",
            boolean.class,long.class,long.class,long.class);
        wo.setAccessible(true);
        ok((Boolean)wo.invoke(null,false,pt0+600000L,pt0+600000L,pt0),
           "always-on test window open before deadline");
        ok(!(Boolean)wo.invoke(null,false,pt0-1000L,pt0-1000L,pt0),
           "always-on test window closed past deadline");
        ok(!(Boolean)wo.invoke(null,true,0L,pt0-1000L,pt0),
           "always-on server-down closed past deadline");
        ok((Boolean)wo.invoke(null,true,0L,pt0+3600000L,pt0),
           "always-on server-down open inside deadline");
        ok(!(Boolean)wo.invoke(null,false,0L,pt0+3600000L,pt0),
           "always-on no reason closed even inside deadline");
        ok(!(Boolean)wo.invoke(null,true,pt0+600000L,0L,pt0),
           "always-on no deadline closed");

        // v3.62 serverDown false fix pure tests: tri-state
        // unknown != down, TTL expiry, migration cap.
        Class<?> sw362=Class.forName("com.asif.abohawa.ServerWatch");
        Method hs=sw362.getDeclaredMethod("healthStatePure",
            boolean.class,int.class,long.class,long.class);
        hs.setAccessible(true);
        ok((Integer)hs.invoke(null,true,200,14L,26L)==0,
           "health healthy hb14 run26");
        ok((Integer)hs.invoke(null,true,200,91L,26L)==1,
           "health down hb91");
        ok((Integer)hs.invoke(null,false,0,-1L,-1L)==2,
           "health unknown unreachable not down");
        ok((Integer)hs.invoke(null,true,500,-1L,-1L)==2,
           "health unknown http500 not down");
        ok((Integer)hs.invoke(null,true,200,-1L,-1L)!=0,
           "health no ages not healthy v4.91");
        Method ttl=sw362.getDeclaredMethod("serverDownFreshPure",
            boolean.class,long.class,long.class);
        ttl.setAccessible(true);
        ok((Boolean)ttl.invoke(null,true,pt0,pt0+19*60*1000L),
           "serverDown fresh inside TTL");
        ok(!(Boolean)ttl.invoke(null,true,pt0,pt0+21*60*1000L),
           "serverDown expired past TTL");
        ok(!(Boolean)ttl.invoke(null,true,0L,pt0),
           "serverDown no time not fresh");
        Method mig=ao361.getDeclaredMethod("migrationServerUntilPure",
            boolean.class,long.class,long.class,long.class);
        mig.setAccessible(true);
        ok((Long)mig.invoke(null,false,pt0-7200000L,0L,pt0)==0L,
           "migration stale flag no fresh 60min");
        ok((Long)mig.invoke(null,true,pt0,pt0+7200000L,pt0)
               ==pt0+3600000L,
           "migration fresh capped at downAt+60min");
        ok((Long)mig.invoke(null,true,pt0,0L,pt0)==pt0+3600000L,
           "migration fresh no existing capped");

        // v3.63 tatkhonik instant pure tests: hold eligibility,
        // prefetch interval/backoff/low-battery.
        Method he=pa.getDeclaredMethod("holdEligible",
            int.class,boolean.class,boolean.class,long.class,long.class);
        he.setAccessible(true);
        ok((Boolean)he.invoke(null,3,true,false,pt0,pt0),
           "hold sev3 buzzes at once screen off");
        ok(!(Boolean)he.invoke(null,2,true,false,pt0,pt0+60000L),
           "hold sev2 waits for screen-on");
        ok((Boolean)he.invoke(null,2,true,true,pt0,pt0+60000L),
           "hold sev2 instant at screen-on");
        ok((Boolean)he.invoke(null,2,true,false,pt0,pt0+16*60*1000L),
           "hold sev2 buzzes after max hold 15min");
        ok((Boolean)he.invoke(null,1,false,false,pt0,pt0),
           "no-hold sev1 shows at once");
        // v3.71 Screen-off sound toggle pure tests.
        Method ph=pa.getDeclaredMethod("prefetchHold",boolean.class);
        ph.setAccessible(true);
        ok(!(Boolean)ph.invoke(null,true),
           "screen-off sound ON prefetch no hold v3.71");
        ok((Boolean)ph.invoke(null,false),
           "screen-off sound OFF prefetch hold v3.71");
        Method he2=pa.getDeclaredMethod("holdEligible",
            int.class,boolean.class,boolean.class,long.class,
            long.class,boolean.class);
        he2.setAccessible(true);
        ok((Boolean)he2.invoke(null,2,true,false,pt0,pt0+60000L,true),
           "toggle ON sev2 screen-off eligible v3.71");
        ok((Boolean)he2.invoke(null,1,true,false,pt0,pt0,true),
           "toggle ON sev1 screen-off eligible v3.71");
        ok(!(Boolean)he2.invoke(null,2,true,false,pt0,pt0+60000L,false),
           "toggle OFF sev2 hold waits v3.71");
        ok((Boolean)he2.invoke(null,2,true,true,pt0,pt0+60000L,false),
           "toggle OFF sev2 screen-on instant v3.71");
        ok(!(Boolean)he2.invoke(null,2,true,false,pt0,pt0+16*60*1000L,false),
           "toggle OFF absolute sev2 waits past 15min v3.75");
        ok(!(Boolean)he2.invoke(null,2,false,false,pt0,pt0,false),
           "toggle OFF non-held sev2 waits v3.82");
        ok((Boolean)he2.invoke(null,3,false,false,pt0,pt0,false),
           "toggle OFF sev3 buzzes v3.82");
        Class<?> push2=Class.forName("com.asif.abohawa.PushReceiver");
        Method cs=push2.getDeclaredMethod("clampSev",int.class);
        cs.setAccessible(true);
        ok((Integer)cs.invoke(null,99)==3,"clampSev 99 v3.82");
        // Step 3 blocker 5: invalid sev buzzes (sev2),
        // never clamps into quiet-eligible sev1.
        ok((Integer)cs.invoke(null,0)==2,"clampSev 0 buzzes step3");
        ok((Integer)cs.invoke(null,-1)==2,"clampSev -1 buzzes step3");
        ok((Integer)cs.invoke(null,1)==1,"clampSev 1 unchanged step3");
        ok((Integer)cs.invoke(null,2)==2,"clampSev 2 unchanged step3");
        ok((Integer)cs.invoke(null,3)==3,"clampSev 3 unchanged step3");
        Method ps=push2.getDeclaredMethod("parseSevPure",
            String.class);
        ps.setAccessible(true);
        ok((Integer)ps.invoke(null,"1")==1,"parseSev 1 step3");
        ok((Integer)ps.invoke(null,"2")==2,"parseSev 2 step3");
        ok((Integer)ps.invoke(null,"3")==3,"parseSev 3 step3");
        ok((Integer)ps.invoke(null,"0")==2,"parseSev 0 buzzes step3");
        ok((Integer)ps.invoke(null,"-1")==2,"parseSev -1 buzzes step3");
        ok((Integer)ps.invoke(null,"abc")==2,
           "parseSev garbage buzzes step3");
        ok((Integer)ps.invoke(null,(String)null)==2,
           "parseSev missing buzzes step3");
        Method nt=push2.getDeclaredMethod("normalizeTsMs",long.class,long.class);
        nt.setAccessible(true);
        ok((Long)nt.invoke(null,1700000000L,1700000000000L)==1700000000000L,
           "normalizeTs seconds v3.82");
        ok((Long)nt.invoke(null,9999999999999L,1700000000000L)==1700000300000L,
           "normalizeTs future clamp v3.82");
        Method pi=lp.getDeclaredMethod("prefetchIntervalMs",
            boolean.class,int.class);
        pi.setAccessible(true);
        ok((Long)pi.invoke(null,false,0)==2*60*1000L,
           "prefetch interval 2min calm risk-aware");
        ok((Long)pi.invoke(null,true,0)==5*60*1000L,
           "prefetch interval 5min low battery");
        ok((Long)pi.invoke(null,false,1)==4*60*1000L,
           "prefetch backoff doubles from calm 2min");
        ok((Long)pi.invoke(null,false,9)==4*60*1000L,
           "prefetch backoff cap 4min v3.69");
        Method sp=lp.getDeclaredMethod("shouldPrefetch",
            long.class,long.class,long.class,boolean.class);
        sp.setAccessible(true);
        ok((Boolean)sp.invoke(null,pt0,pt0+60000L,60000L,false),
           "prefetch due at 60s screen off v3.64");
        ok(!(Boolean)sp.invoke(null,pt0,pt0+60000L,60000L,true),
           "prefetch skipped screen on");
        ok(!(Boolean)sp.invoke(null,pt0,pt0+30000L,60000L,false),
           "prefetch not due at 30s");
        Method stg=pa.getDeclaredMethod("shouldStagger",
            long.class,long.class,boolean.class);
        stg.setAccessible(true);
        ok((Boolean)stg.invoke(null,pt0,pt0+500L,false),
           "stagger second fetch at 500ms v3.64");
        ok(!(Boolean)stg.invoke(null,pt0,pt0+500L,true),
           "stagger skipped first done v3.64");
        ok(!(Boolean)stg.invoke(null,pt0,pt0+100L,false),
           "stagger not yet at 100ms v3.64");

        // v3.65 direct sound pure tests: usage by severity,
        // one-player interrupt rule.
        Class<?> ds=Class.forName("com.asif.abohawa.DirectSound");
        Method du=ds.getDeclaredMethod("directUsage",int.class);
        du.setAccessible(true);
        ok((Integer)du.invoke(null,3)==android.media.AudioAttributes.USAGE_ALARM,
           "direct sev3 alarm usage v3.65");
        ok((Integer)du.invoke(null,2)==android.media.AudioAttributes.USAGE_NOTIFICATION,
           "direct sev2 notification usage v3.65");
        ok((Integer)du.invoke(null,1)==android.media.AudioAttributes.USAGE_NOTIFICATION,
           "direct sev1 notification usage v3.65");
        Method si=ds.getDeclaredMethod("shouldInterrupt",int.class,int.class);
        si.setAccessible(true);
        ok((Boolean)si.invoke(null,0,2),"direct idle plays");
        ok((Boolean)si.invoke(null,2,3),"direct sev3 interrupts sev2");
        ok(!(Boolean)si.invoke(null,3,2),"direct sev2 never interrupts sev3");
        Method vf=ds.getDeclaredMethod("volumeFraction",int.class,int.class);
        vf.setAccessible(true);
        ok((Float)vf.invoke(null,0,7)==0.0f,"volume zero follows system v3.69");
        ok((Float)vf.invoke(null,7,7)==1.0f,"volume max follows system v3.69");
        ok(Math.abs((Float)vf.invoke(null,1,7)-1.0f/7)<0.001f,"volume low is quiet not max v3.69");

        // v3.80 details pure tests: delay second, phone mode.
        Class<?> et=Class.forName(
            "com.asif.abohawa.EmergencyTest");
        Method dsec=et.getDeclaredMethod("delaySec",
            long.class,long.class);
        dsec.setAccessible(true);
        ok((Long)dsec.invoke(null,pt0,pt0+40000L)==40L,
           "emergency delay +40s v3.80");
        ok((Long)dsec.invoke(null,pt0,pt0)==0L,
           "emergency delay on time v3.80");
        ok((Long)dsec.invoke(null,0L,pt0)==0L,
           "emergency delay no due v3.80");
        java.lang.reflect.Field dm=et.getDeclaredField("DELAY_MS");
        dm.setAccessible(true);
        ok(dm.getLong(null)==30000L,
           "emergency delayed 30 second v3.81");
        Method rmn=ds.getDeclaredMethod("ringerModeName",
            int.class);
        rmn.setAccessible(true);
        ok("silent".equals(rmn.invoke(null,
            android.media.AudioManager.RINGER_MODE_SILENT)),
           "sound mode silent v3.80");
        ok("vibrate".equals(rmn.invoke(null,
            android.media.AudioManager.RINGER_MODE_VIBRATE)),
           "sound mode vibrate v3.80");
        ok("normal".equals(rmn.invoke(null,
            android.media.AudioManager.RINGER_MODE_NORMAL)),
           "sound mode normal v3.80");

        // v3.72 emergency coordinator pure tests.
        Class<?> ec=Class.forName(
            "com.asif.abohawa.EmergencyCoordinator");
        Method sr=ec.getDeclaredMethod("shouldRenew",
            String.class,String.class,long.class,long.class);
        sr.setAccessible(true);
        ok(!(Boolean)sr.invoke(null,"a","a",pt0+3600000L,pt0),
           "emergency duplicate no renew v3.72");
        ok((Boolean)sr.invoke(null,"a","b",pt0+3600000L,pt0),
           "emergency new sev3 renews v3.72");
        ok((Boolean)sr.invoke(null,"a","a",pt0-1,pt0),
           "emergency expired window renews v3.72");
        Method ewo=ec.getDeclaredMethod("windowOpenPure",
            long.class,long.class);
        ewo.setAccessible(true);
        ok((Boolean)ewo.invoke(null,pt0+1000,pt0),
           "emergency window open v3.72");
        ok(!(Boolean)ewo.invoke(null,pt0,pt0),
           "emergency window closed at deadline v3.72");
        Method mv=ec.getDeclaredMethod("minVolumeTarget",
            int.class,int.class,boolean.class);
        mv.setAccessible(true);
        ok((Integer)mv.invoke(null,0,10,true)==4,
           "emergency min volume 40pct floor v3.72");
        ok((Integer)mv.invoke(null,7,10,true)==7,
           "emergency min volume keeps higher v3.72");
        ok((Integer)mv.invoke(null,0,10,false)==0,
           "emergency min volume OFF respects user v3.72");
        Method ehs=ec.getDeclaredMethod("heartbeatStalePure",
            long.class,long.class);
        ehs.setAccessible(true);
        ok((Boolean)ehs.invoke(null,pt0,pt0+91000L),
           "listener heartbeat stale warning v3.72");
        ok(!(Boolean)ehs.invoke(null,pt0,pt0+60000L),
           "listener heartbeat fresh no warning v3.72");

        // v3.84 +8 develop pure tests.
        Method qcap=we.getDeclaredMethod("quotaCapMonthly",String.class);
        qcap.setAccessible(true);
        ok((Integer)qcap.invoke(null,"rainbow")==4500,"quota rainbow app share 4500");
        ok((Integer)qcap.invoke(null,"xweather")==450,"quota xweather reserve v3.84");
        ok((Integer)qcap.invoke(null,"unknown")==1000,"quota unknown finite cap v4.91");
        ok((Integer)qcap.invoke(null,"weatherapi")>0,"quota weatherapi cap set");
        ok((Integer)qcap.invoke(null,"openweather")>0,"quota openweather cap set");
        ok((Integer)qcap.invoke(null,"google")==1200,"quota google monthly cap");
        Method lan=we.getDeclaredMethod("ledgerAllowN",
            int.class,int.class,int.class);
        lan.setAccessible(true);
        ok((Boolean)lan.invoke(null,4499,4500,1),"ledger last call fits cap");
        ok(!(Boolean)lan.invoke(null,4500,4500,1),"ledger capped at cap");
        ok(!(Boolean)lan.invoke(null,4495,4500,9),"ledger batch over cap refused");
        ok((Boolean)lan.invoke(null,999999,0,1),"ledger no cap claimed allows");
        Class<?> sch=Class.forName("com.asif.abohawa.Scheduler");
        Method ai=sch.getDeclaredMethod("alarmIntervalMs",
            int.class,boolean.class,boolean.class);
        ai.setAccessible(true);
        ok((Long)ai.invoke(null,2,false,false)==90*1000L,"alarm risk2 90s");
        ok((Long)ai.invoke(null,1,false,false)==3*60*1000L,"alarm risk1 3min");
        ok((Long)ai.invoke(null,0,false,false)==5*60*1000L,"alarm calm 5min");
        ok((Long)ai.invoke(null,0,true,false)==10*60*1000L,"alarm calm low 10min");
        ok((Long)ai.invoke(null,2,true,false)==3*60*1000L,"alarm risk2 low 3min");
        ok((Long)ai.invoke(null,0,true,true)==3*60*1000L,"alarm emergency unchanged 3min");
        Method pi4=lp.getDeclaredMethod("prefetchIntervalMs",
            boolean.class,int.class,int.class,boolean.class);
        pi4.setAccessible(true);
        ok((Long)pi4.invoke(null,false,0,2,false)==60*1000L,"prefetch risk2 60s");
        ok((Long)pi4.invoke(null,false,0,1,false)==60*1000L,"prefetch risk1 60s");
        ok((Long)pi4.invoke(null,true,0,0,true)==60*1000L,"prefetch emergency 60s low battery");
        ok((Long)pi4.invoke(null,true,0,1,false)==3*60*1000L,"prefetch risk1 low 3min");
        Method hb=lp.getDeclaredMethod("heartbeatDelayMs",
            int.class,boolean.class,boolean.class,long.class,boolean.class);
        hb.setAccessible(true);
        ok((Long)hb.invoke(null,0,false,false,20*60*1000L,true)==20*1000L,"heartbeat urgent 20s unchanged");
        ok((Long)hb.invoke(null,2,false,false,20*60*1000L,false)==20*1000L,"heartbeat risk2 20s");
        ok((Long)hb.invoke(null,0,false,false,20*60*1000L,false)==60*1000L,"heartbeat calm screen-off long 60s");
        ok((Long)hb.invoke(null,0,false,true,0L,false)==30*1000L,"heartbeat calm screen-on 30s");
        ok((Long)hb.invoke(null,1,true,false,20*60*1000L,false)==60*1000L,"heartbeat risk1 low 60s");
        Method sw84=we.getDeclaredMethod("sourceWeight",int.class,int.class);
        sw84.setAccessible(true);
        ok(close((Double)sw84.invoke(null,0,0),0.5),"source weight neutral v3.84");
        ok((Double)sw84.invoke(null,100,0)<=0.8,"source weight bounded high v3.84");
        ok((Double)sw84.invoke(null,0,100)>=0.2,"source weight bounded low v3.84");
        Method cal=we.getDeclaredMethod("calibratedRainProb",int.class,int.class,int.class);
        cal.setAccessible(true);
        ok((Integer)cal.invoke(null,70,2,2)==70,"calibration needs 8 samples v3.84");
        ok((Integer)cal.invoke(null,70,9,1)==78,"calibration proven hits raise v3.84");
        ok((Integer)cal.invoke(null,70,1,9)==62,"calibration misses lower v3.84");
        ok((Integer)cal.invoke(null,98,20,0)==100,"calibration clamp 100 v3.84");
        Method thr=we.getDeclaredMethod("rainStartThreshold",boolean.class,int.class,int.class);
        thr.setAccessible(true);
        ok((Integer)thr.invoke(null,false,0,0)==70,"threshold base 70 v3.84");
        ok((Integer)thr.invoke(null,true,0,0)==60,"threshold radar fresh 60 v3.84");
        ok((Integer)thr.invoke(null,false,1,9)==80,"threshold false alarms raise v3.84");
        ok((Integer)thr.invoke(null,true,9,1)==55,"threshold proven hits floor 55 v3.84");
        Method rt84=we.getDeclaredMethod("rainTrend",int.class,int.class);
        rt84.setAccessible(true);
        ok((Integer)rt84.invoke(null,100,150)==1,"rain trend growing v3.84");
        ok((Integer)rt84.invoke(null,100,50)==-1,"rain trend shrinking v3.84");
        ok((Integer)rt84.invoke(null,100,110)==0,"rain trend steady v3.84");
        ok((Integer)rt84.invoke(null,0,10)==0,"rain trend tiny ignored v3.84");
        Method pd=we.getDeclaredMethod("proofOutcomeDue",long.class,long.class);
        pd.setAccessible(true);
        ok(!(Boolean)pd.invoke(null,pt0,pt0+10*60*1000L),"proof not due 10min v3.84");
        ok((Boolean)pd.invoke(null,pt0,pt0+60*60*1000L),"proof due 1h v3.84");
        ok(!(Boolean)pd.invoke(null,pt0,pt0+4*3600*1000L),"proof expired 4h v3.84");

        Class<?> pt=Class.forName("com.asif.abohawa.PushTest");
        Method vd=pt.getDeclaredMethod("verdict",long.class,long.class,long.class);
        vd.setAccessible(true);
        ok(((String)vd.invoke(null,100000L,130000L,130000L)).startsWith("PASS"),"push test PASS v3.89");
        ok(((String)vd.invoke(null,100000L,220000L,220000L)).startsWith("LATE"),"push test LATE v3.89");
        ok(((String)vd.invoke(null,100000L,0L,500000L)).startsWith("FAIL"),"push test FAIL v3.89");
        // v4.16 delivery fix pure tests.
        Method ppi=lp.getDeclaredMethod("pendingPollIntervalMs",
            boolean.class,int.class);
        ppi.setAccessible(true);
        ok((Long)ppi.invoke(null,false,0)==60*1000L,"poll 60s normal v4.16");
        ok((Long)ppi.invoke(null,true,0)==2*60*1000L,"poll 120s low battery v4.16");
        ok((Long)ppi.invoke(null,false,1)==2*60*1000L,"poll backoff doubles v4.16");
        ok((Long)ppi.invoke(null,false,9)==4*60*1000L,"poll backoff cap 4min v4.16");
        Method spp=lp.getDeclaredMethod("shouldPendingPoll",
            long.class,long.class,long.class);
        spp.setAccessible(true);
        ok((Boolean)spp.invoke(null,pt0,pt0+60000L,60000L),"poll due 60s shared gate v4.16");
        ok(!(Boolean)spp.invoke(null,pt0,pt0+30000L,60000L),"poll gate blocks double-fetch v4.16");
        ok((Boolean)spp.invoke(null,0L,pt0,60000L),"poll first due v4.16");
        Method ppa=sch.getDeclaredMethod("pendingPollAlarmMs",boolean.class);
        ppa.setAccessible(true);
        ok((Long)ppa.invoke(null,false)==60*1000L,"poll alarm 60s v4.16");
        ok((Long)ppa.invoke(null,true)==2*60*1000L,"poll alarm 120s low v4.16");
        Class<?> pa416=Class.forName("com.asif.abohawa.PendingAlerts");
        Method adt=pa416.getDeclaredMethod("alertDiagText",
            long.class,long.class,long.class);
        adt.setAccessible(true);
        String diag=(String)adt.invoke(null,pt0,pt0+4000L,pt0+5000L);
        ok(diag.startsWith("sent ")&&diag.contains(", received ")
            &&diag.contains(", shown "),"alert diag sent/received/shown v4.16");
        ok(((String)adt.invoke(null,0L,0L,pt0)).contains("sent -"),
            "alert diag missing sent dash v4.16");
        // v4.19 bug-fix pure tests.
        Class<?> pr419=Class.forName("com.asif.abohawa.PushReceiver");
        Method ownAdd=pr419.getDeclaredMethod("ownNotifAdd",
            String.class,String.class,int.class,long.class);
        Method ownSeen=pr419.getDeclaredMethod("ownNotifSeen",
            String.class,String.class,int.class,long.class);
        Method idAdd=pr419.getDeclaredMethod("idSetAdd",
            String.class,String.class,long.class,long.class,int.class);
        Method idSeen=pr419.getDeclaredMethod("idSetSeen",
            String.class,String.class,long.class,long.class);
        ownAdd.setAccessible(true); ownSeen.setAccessible(true);
        idAdd.setAccessible(true); idSeen.setAccessible(true);
        long t419=1700000000000L;
        String ownSet=(String)ownAdd.invoke(null,"","thunder-3-x",5123,t419);
        ok((Boolean)ownSeen.invoke(null,ownSet,"thunder-3-x",5123,t419+1000),
           "own notif exact nid recognised v4.19");
        ok(!(Boolean)ownSeen.invoke(null,ownSet,"thunder-3-x",9999,t419+1000),
           "tray copy other nid not own v4.19");
        ok(!(Boolean)ownSeen.invoke(null,ownSet,"other",5123,t419+1000),
           "own notif other tag not own v4.19");
        String traySet=(String)idAdd.invoke(null,"","sev3-id",t419,
            6*3600*1000L,12);
        ok((Boolean)idSeen.invoke(null,traySet,"sev3-id",
            t419+5*3600*1000L,6*3600*1000L),
           "tray dedupe still seen at 5h v4.19");
        ok(!(Boolean)idSeen.invoke(null,traySet,"sev3-id",
            t419+6*3600*1000L+1000,6*3600*1000L),
           "tray dedupe expires after 6h v4.19");
        ok((Boolean)idSeen.invoke(null,traySet,"sev3-id",
            t419+31*60*1000L,6*3600*1000L),
           "tray dedupe beyond old 30min v4.19");
        // Deep-audit batch: DirectSound pending lock, simulate
        // isolation, flush lost-wakeup, deadline owner,
        // pending-poll trigger cap, secret save claim.
        Method pb=ds.getDeclaredMethod("pendingBlocksPure",
            int.class,int.class);
        pb.setAccessible(true);
        ok((Boolean)pb.invoke(null,3,2),
           "pending sev3 blocks sev2 displacement");
        ok(!(Boolean)pb.invoke(null,3,3),
           "pending sev3 yields to newer sev3");
        ok(!(Boolean)pb.invoke(null,2,3),
           "pending sev2 yields to sev3");
        ok(!(Boolean)pb.invoke(null,0,2),
           "no pending never blocks");
        Class<?> og=Class.forName("com.asif.abohawa.Outage");
        Method sda=og.getDeclaredMethod("simulateDownAllowedPure",
            int.class,boolean.class);
        Method sua=og.getDeclaredMethod("simulateUpAllowedPure",
            int.class,boolean.class);
        sda.setAccessible(true); sua.setAccessible(true);
        // NORMAL=0 SUSPECT=1 BACKUP=2 RECOVERING=3
        ok((Boolean)sda.invoke(null,0,false),
           "simulate down allowed from NORMAL");
        ok(!(Boolean)sda.invoke(null,2,false),
           "simulate down refused in real BACKUP");
        ok(!(Boolean)sda.invoke(null,1,false),
           "simulate down refused in real SUSPECT");
        ok(!(Boolean)sda.invoke(null,3,false),
           "simulate down refused in real RECOVERING");
        ok((Boolean)sua.invoke(null,2,true),
           "simulate up allowed for live simulation");
        ok(!(Boolean)sua.invoke(null,2,false),
           "simulate up refused for real BACKUP");
        ok(!(Boolean)sua.invoke(null,0,true),
           "simulate up refused in NORMAL");
        Class<?> paDA=Class.forName(
            "com.asif.abohawa.PendingAlerts");
        Method fqa=paDA.getDeclaredMethod("flushQueueAgainPure",
            boolean.class);
        fqa.setAccessible(true);
        ok((Boolean)fqa.invoke(null,true),
           "flush during flush queues one more pass");
        ok(!(Boolean)fqa.invoke(null,false),
           "flush idle starts immediately");
        Method dap=ec.getDeclaredMethod("deadlineAppliesPure",
            String.class,String.class);
        dap.setAccessible(true);
        ok((Boolean)dap.invoke(null,"alert-1","alert-1"),
           "deadline stops its own emergency loop");
        ok(!(Boolean)dap.invoke(null,"manual-sound","alert-1"),
           "deadline never cuts manual sev3 loop");
        ok(!(Boolean)dap.invoke(null,"alert-2","alert-1"),
           "deadline never cuts newer alert loop");
        ok(!(Boolean)dap.invoke(null,"",""),
           "deadline with no emergency is inert");
        Method ppt=sch.getDeclaredMethod(
            "pendingPollTriggerPure",long.class,long.class,
            long.class);
        ppt.setAccessible(true);
        ok((Long)ppt.invoke(null,pt0+30000L,pt0,60000L)
            ==pt0+30000L,"poll trigger kept inside interval");
        ok((Long)ppt.invoke(null,pt0+3600000L,pt0,60000L)
            ==pt0+60000L,"poll far-future trigger pulled in");
        ok((Long)ppt.invoke(null,pt0-1000L,pt0,60000L)
            ==pt0+60000L,"poll just-fired reanchors interval v5.00");
        Class<?> ss=Class.forName("com.asif.abohawa.SecretStore");
        Method sco=ss.getDeclaredMethod("saveClaimOk",
            boolean.class);
        sco.setAccessible(true);
        ok((Boolean)sco.invoke(null,true),
           "secret save claims only encrypted commit");
        ok(!(Boolean)sco.invoke(null,false),
           "secret save failure never claims saved");
        // v4.92 tombstone decision (pure).
        Class<?> bdc=Class.forName("com.asif.abohawa.BdCalendar");
        Method tw=bdc.getDeclaredMethod("tombstoneWins",long.class,long.class);
        tw.setAccessible(true);
        ok((Boolean)tw.invoke(null,2000L,1000L),"tombstone beats stale v4.92");
        ok((Boolean)tw.invoke(null,2000L,0L),"tombstone beats legacy v4.92");
        ok(!(Boolean)tw.invoke(null,2000L,3000L),"edit after delete wins v4.92");
        ok(!(Boolean)tw.invoke(null,0L,1000L),"no tombstone no delete v4.92");
        // v4.93 control dedupe set + same-type suppression.
        Class<?> pr93=Class.forName("com.asif.abohawa.PushReceiver");
        Method csup=pr93.getDeclaredMethod("controlSuppressPure",
            boolean.class,String.class,long.class,String.class,
            String.class,long.class);
        csup.setAccessible(true);
        long ct=1700000000000L;
        ok((Boolean)csup.invoke(null,true,"server_ok",ct,
            "server_down","down-a",ct+1000),
           "seen controlId suppressed v4.93");
        ok(!(Boolean)csup.invoke(null,false,"server_down",ct,
            "server_down","down-b",ct+60000),
           "other watchdog same-type buzzes v5.00");
        ok(!(Boolean)csup.invoke(null,false,"server_down",ct,
            "server_ok","ok-b",ct+60000),
           "opposite type still buzzes v4.93");
        ok(!(Boolean)csup.invoke(null,false,"server_down",ct,
            "server_down","down-b",ct+2*3600*1000L+1000),
           "same-type window expires without refresh v4.93");
        ok(!(Boolean)csup.invoke(null,false,"server_down",ct,
            "server_down","sim-x",ct+60000),
           "sim test exempt same-type v4.93");
        Method cseen=pr93.getDeclaredMethod("controlSeenPure",
            String.class,String.class,long.class);
        cseen.setAccessible(true);
        String cset="down-a@"+ct+";down-b@"+(ct+3600000L);
        ok((Boolean)cseen.invoke(null,cset,"down-a",
            ct+3*3600*1000L),
           "control set A-B-A still seen v4.93");
        ok(!(Boolean)cseen.invoke(null,cset,"down-c",ct),
           "control set unknown id not seen v4.93");
        // v4.93 DirectSound same-owner duplicate.
        Method sod=ds.getDeclaredMethod("sameOwnerDuplicatePure",
            String.class,String.class,int.class,int.class);
        sod.setAccessible(true);
        ok((Boolean)sod.invoke(null,"alert-1","alert-1",2,2),
           "same owner sev2 duplicate suppressed v4.93");
        ok(!(Boolean)sod.invoke(null,"alert-1","alert-1",3,2),
           "same owner escalation allowed v4.93");
        ok(!(Boolean)sod.invoke(null,"manual-sound",
            "manual-sound",2,2),
           "manual test owner exempt v4.93");
        ok(!(Boolean)sod.invoke(null,"alert-1","alert-2",2,2),
           "different owner not duplicate v4.93");
        // v4.93 PendingAlerts flush duplicate copy.
        Method fdp=paDA.getDeclaredMethod("flushDuplicatePure",
            java.util.List.class,String.class,String.class,int.class);
        fdp.setAccessible(true);
        java.util.List<String> dk=new java.util.ArrayList<>();
        dk.add("hash1#2"); dk.add("id:alert-1#2");
        ok(!(Boolean)fdp.invoke(null,dk,"hash1","alert-2",2),
           "flush same-text distinct id not duplicate v5.00");
        ok((Boolean)fdp.invoke(null,dk,"other","alert-1",1),
           "flush same-id copy duplicate v4.93");
        ok(!(Boolean)fdp.invoke(null,dk,"hash1","alert-2",3),
           "flush sev escalation not duplicate v4.93");
        ok(!(Boolean)fdp.invoke(null,dk,"hash2","alert-3",2),
           "flush distinct alert not duplicate v4.93");
        // v4.95 phase5 pure checks.
        Method cci=pr93.getDeclaredMethod("canonicalControlId",String.class);
        cci.setAccessible(true);
        ok("down-abc".equals(cci.invoke(null,"  DOWN-abc ")),
           "canonical control id trim+prefix v4.95");
        ok("down-AbC".equals(cci.invoke(null,"down-AbC")),
           "canonical control id body exact v4.95");
        Method csk=bdc.getDeclaredMethod("canonicalShownKey",String.class);
        csk.setAccessible(true);
        ok("123:456".equals(csk.invoke(null," 0123 : +456 ")),
           "canonical calendar key numeric v4.95");
        ok("holiday:2026-12-16:today".equals(
            csk.invoke(null,"Holiday:2026-12-16:TODAY")),
           "canonical holiday key v4.95");
        // v5.02 glue: renamed holiday = new key (name hash
        // kept), same name = same key (one-sound dedupe);
        // negative event id canonicalises, zero does not.
        ok("holiday:2026-12-16:today:abc123".equals(
            csk.invoke(null,"Holiday:2026-12-16:TODAY:ABC123")),
           "canonical holiday hash key v5.02");
        ok(!csk.invoke(null,"holiday:2026-12-16:today:aaa")
            .equals(csk.invoke(null,
                "holiday:2026-12-16:today:bbb")),
           "renamed holiday new key v5.02");
        ok("holiday-new:2026-12-16:abc123".equals(
            csk.invoke(null,"holiday-new:2026-12-16:ABC123")),
           "canonical holiday-new hash key v5.02");
        ok("-5:456".equals(csk.invoke(null," -5 : +456 ")),
           "canonical negative id key v5.02");
        Method hnh=bdc.getDeclaredMethod("holidayNameHash",
            String.class);
        hnh.setAccessible(true);
        ok("3f147a4890972eb9".equals(
            hnh.invoke(null,"Eid-ul-Fitr *")),
           "holiday name hash matches server v5.02");
        ok("796e92bb8cbea95d".equals(
            hnh.invoke(null,"Victory Day")),
           "holiday name hash 2 matches server v5.02");
        Method sem=bdc.getDeclaredMethod("shownEntryMatches",
            String.class,String.class);
        sem.setAccessible(true);
        ok((Boolean)sem.invoke(null,"0123:456","123:456"),
           "shown legacy raw entry matches v4.95");
        ok((Boolean)sem.invoke(null,"a%3Bb%40c","a;b@c"),
           "shown encoded separator entry matches v4.95");
        ok(!(Boolean)sem.invoke(null,"123:457","123:456"),
           "shown different occurrence no match v4.95");
        Method crp=bdc.getDeclaredMethod("clampRepeat",int.class);
        Method crm=bdc.getDeclaredMethod("clampReminderMin",int.class);
        Method sec=bdc.getDeclaredMethod("syncEventCountOk",int.class);
        crp.setAccessible(true); crm.setAccessible(true);
        sec.setAccessible(true);
        ok((Integer)crp.invoke(null,99)==4
            &&(Integer)crp.invoke(null,-3)==0,
           "sync repeat clamp v4.95");
        ok((Integer)crm.invoke(null,999999)==10080
            &&(Integer)crm.invoke(null,-9)==-1,
           "sync reminder clamp v4.95");
        ok((Boolean)sec.invoke(null,5000)
            &&!(Boolean)sec.invoke(null,5001),
           "sync count cap v4.95");
        Class<?> ar=Class.forName("com.asif.abohawa.AlarmReceiver");
        Method sca=ar.getDeclaredMethod("screenCheckAllowedPure",
            boolean.class,boolean.class,boolean.class,boolean.class);
        sca.setAccessible(true);
        ok(!(Boolean)sca.invoke(null,true,false,true,false),
           "screen-on OFF blocks alarm check v4.95");
        ok((Boolean)sca.invoke(null,true,true,false,false),
           "screen-on ON allows alarm check v4.95");
        ok(!(Boolean)sca.invoke(null,false,true,false,false),
           "screen-off OFF blocks alarm check v4.95");
        ok((Boolean)sca.invoke(null,false,false,false,true),
           "emergency window overrides toggles v4.95");
        Class<?> um=Class.forName("com.asif.abohawa.UpdateManager");
        Method mu=um.getDeclaredMethod("mirrorUsablePure",
            int.class,int.class,String.class,boolean.class);
        mu.setAccessible(true);
        ok(!(Boolean)mu.invoke(null,99999,215,"9.9",true),
           "poison mirror rejected v4.95");
        ok(!(Boolean)mu.invoke(null,216,215,"4.96",false),
           "bad-url newer mirror rejected v4.95");
        ok((Boolean)mu.invoke(null,216,215,"4.96",true),
           "valid newer mirror usable v4.95");
        ok((Boolean)mu.invoke(null,215,215,"",false),
           "latest mirror needs no url v4.95");
        Method x429=we.getDeclaredMethod("xweather429Expired",
            long.class,long.class);
        x429.setAccessible(true);
        ok(!(Boolean)x429.invoke(null,t0,t0+3600*1000L),
           "lightning 429 still blocked at 1h v4.95");
        ok((Boolean)x429.invoke(null,t0,t0+6*3600*1000L),
           "lightning 429 expires at 6h v4.95");
        ok(!(Boolean)x429.invoke(null,0L,t0),
           "lightning 429 unknown age blocked v4.95");
        Method lDue2=we.getDeclaredMethod("lightningPollDue",
            long.class,long.class,int.class,int.class,String.class,
            long.class);
        lDue2.setAccessible(true);
        ok((Boolean)lDue2.invoke(null,t0+6*3600*1000L,0L,2,0,"429",t0),
           "lightning poll retries after 429 expiry v4.95");
        ok(!(Boolean)lDue2.invoke(null,t0+24*3600*1000L,0L,2,0,"401",t0),
           "lightning 401 never expires v4.95");
        // v4.97 timezone migration + holiday deletion (pure).
        Method vdk=bdc.getDeclaredMethod("validDateKey",String.class);
        vdk.setAccessible(true);
        ok((Boolean)vdk.invoke(null,"2028-02-29")
            &&!(Boolean)vdk.invoke(null,"2027-02-29")
            &&!(Boolean)vdk.invoke(null,"2027-13-01"),
           "civil dateKey validation v4.97");
        Method zm=bdc.getDeclaredMethod("zonedMillis",
            String.class,int.class,String.class);
        zm.setAccessible(true);
        // 09:00 Asia/Dhaka 2027-01-15 = 03:00Z.
        ok((Long)zm.invoke(null,"2027-01-15",540,"Asia/Dhaka")
            ==java.time.Instant.parse("2027-01-15T03:00:00Z")
                .toEpochMilli(),
           "Dhaka wall time instant v4.97");
        // Berlin DST: Mar 27 09:00 CET = 08:00Z, Mar 29 CEST = 07:00Z.
        ok((Long)zm.invoke(null,"2027-03-27",540,"Europe/Berlin")
            ==java.time.Instant.parse("2027-03-27T08:00:00Z")
                .toEpochMilli()
            &&(Long)zm.invoke(null,"2027-03-29",540,"Europe/Berlin")
            ==java.time.Instant.parse("2027-03-29T07:00:00Z")
                .toEpochMilli(),
           "Berlin wall time across DST v4.97");
        Method dkm=bdc.getDeclaredMethod("dateKeyOfMillis",
            long.class,String.class);
        dkm.setAccessible(true);
        // Legacy Dhaka midnight millis read back as the same
        // civil day even though Berlin is still Jan 14 then.
        long legacyMid=java.time.Instant
            .parse("2027-01-14T18:00:00Z").toEpochMilli();
        ok("2027-01-15".equals(dkm.invoke(null,legacyMid,"Asia/Dhaka"))
            &&"2027-01-14".equals(
                dkm.invoke(null,legacyMid,"Europe/Berlin")),
           "legacy migration reads Dhaka civil day v4.97");
        Method ahd=bdc.getDeclaredMethod("applyHolidayDeletions",
            java.util.Map.class,java.util.Collection.class);
        ahd.setAccessible(true);
        java.util.TreeMap<String,String> holBase=
            new java.util.TreeMap<>();
        holBase.put("2027-03-10","Eid-ul-Fitr *");
        holBase.put("2027-03-11","Eid-ul-Fitr holiday *");
        java.util.TreeMap<?,?> holOut=(java.util.TreeMap<?,?>)
            ahd.invoke(null,holBase,
                java.util.Arrays.asList("2027-03-10","bad"));
        ok(!holOut.containsKey("2027-03-10")
            &&holOut.containsKey("2027-03-11"),
           "holiday deletion removes built-in v4.97");
        // Step 2 decision: flap guard, update, cancel.
        Method s2=we.getDeclaredMethod("step2Decision",
            String[].class,int.class,java.util.Set.class,
            int.class,int.class);
        s2.setAccessible(true);
        java.util.Set<String> danger=new java.util.HashSet<>(
            java.util.Arrays.asList("thunder"));
        ok("".equals(s2.invoke(null,new String[]{"thunder"},3,
            new java.util.HashSet<String>(),0,1)),
           "step2 one clear check stays");
        ok("cancel".equals(s2.invoke(null,
            new String[]{"thunder"},3,
            new java.util.HashSet<String>(),0,2)),
           "step2 two clear checks cancel");
        ok("update".equals(s2.invoke(null,
            new String[]{"thunder"},3,danger,2,0)),
           "step2 de-escalation updates");
        ok("".equals(s2.invoke(null,new String[]{"thunder"},2,
            danger,2,0)),"step2 same sev stays");
        ok("".equals(s2.invoke(null,
            new String[]{"temp_change"},2,
            new java.util.HashSet<String>(),0,5)),
           "step2 transient never cancels");
        Method s2u=we.getDeclaredMethod("step2UnknownBlocks",
            String[].class,java.util.Set.class,
            java.util.Set.class);
        s2u.setAccessible(true);
        ok((Boolean)s2u.invoke(null,
            new String[]{"lightning"},
            new java.util.HashSet<String>(),
            new java.util.HashSet<String>(
                java.util.Arrays.asList("lightning"))),
           "step2 unknown source blocks cancel");
        ok(!(Boolean)s2u.invoke(null,
            new String[]{"lightning"},
            new java.util.HashSet<String>(
                java.util.Arrays.asList("lightning")),
            new java.util.HashSet<String>(
                java.util.Arrays.asList("lightning"))),
           "step2 known danger not blocked");
        Method s2s=we.getDeclaredMethod("step2LocalScope",
            String.class,String.class);
        s2s.setAccessible(true);
        ok((Boolean)s2s.invoke(null,"local:fog",""),
           "step2 local scope local-first");
        ok(!(Boolean)s2s.invoke(null,"ev-1","dhaka"),
           "step2 local scope skips dual place");
        ok(!(Boolean)s2s.invoke(null,"ev-2","route"),
           "step2 local scope skips route");
        // Gemini audit fixes: resolveMeta keeps placeId.
        Method placeM=metaCls.getDeclaredMethod("place",
            String.class);
        placeM.setAccessible(true);
        Object dhakaMeta=metaCtor.newInstance(
            "thunderstorm_now",pt0,pt0+3600000L,false);
        placeM.invoke(dhakaMeta,"dhaka");
        Object resolvedDhaka=resolve.invoke(null,dhakaMeta,
            "Thunderstorm now","Thunderstorm now.",3,pt0,
            "alert-2");
        Field placeIdField=metaCls.getDeclaredField("placeId");
        placeIdField.setAccessible(true);
        ok("dhaka".equals(placeIdField.get(resolvedDhaka)),
           "step2 resolveMeta keeps placeId");
        // Cancel isolation: dual never removes local copy,
        // primary does, route only route keys, BMD only cap.
        Method s2c=we.getDeclaredMethod(
            "step2CancelLocalAllowed",String.class,
            String.class,String.class,String.class);
        s2c.setAccessible(true);
        ok(!(Boolean)s2c.invoke(null,"dhaka","dual","",
            "thunder"),"step2 dual cancel keeps local");
        ok((Boolean)s2c.invoke(null,"munshiganj","primary",
            "","thunder"),"step2 primary cancel removes local");
        ok(!(Boolean)s2c.invoke(null,"route","route","",
            "thunder"),"step2 route cancel keeps local thunder");
        ok((Boolean)s2c.invoke(null,"route","route","",
            "route_emergency"),
           "step2 route cancel removes route local");
        ok((Boolean)s2c.invoke(null,"dhaka","bmd","",
            "bmd_cap"),"step2 bmd cancel removes bmd local");
        ok(!(Boolean)s2c.invoke(null,"dhaka","bmd","",
            "thunder"),"step2 bmd cancel keeps local thunder");
        ok((Boolean)s2c.invoke(null,"dhaka","dual","dhaka",
            "thunder"),"step2 same place cancel allowed");
        ok(!(Boolean)s2c.invoke(null,"dhaka","","",
            "thunder"),"step2 unknown place cancel keeps local");
        ok(!(Boolean)s2s.invoke(null,"local:fog","dhaka"),
           "step2 local scope skips placed local id");
        // Update with no active slot buzzes by severity.
        Method s2a=we.getDeclaredMethod("step2UpdateAction",
            boolean.class,int.class,int.class);
        s2a.setAccessible(true);
        ok("update".equals(s2a.invoke(null,false,0,3)),
           "step2 no-slot sev3 update buzzes");
        ok("update".equals(s2a.invoke(null,false,0,2)),
           "step2 no-slot sev2 update buzzes");
        ok("update-silent".equals(s2a.invoke(null,true,3,2)),
           "step2 de-escalation silent");
        ok("update".equals(s2a.invoke(null,true,2,3)),
           "step2 escalation buzzes");
        // Empty/invalid TAF is unknown, real TAF is ok.
        Method tafOk=we.getDeclaredMethod("tafResponseOk",
            String.class);
        tafOk.setAccessible(true);
        ok(!(Boolean)tafOk.invoke(null,""),
           "step2 empty taf unknown");
        ok(!(Boolean)tafOk.invoke(null,"[]"),
           "step2 taf no raw unknown");
        // Validity window built from now (UTC) so the test
        // never goes stale: from 1h ago to 23h ahead.
        Calendar tafWinCal=Calendar.getInstance(
            TimeZone.getTimeZone("UTC"));
        tafWinCal.add(Calendar.HOUR_OF_DAY,-1);
        String tafFrom=String.format(Locale.US,"%02d%02d",
            tafWinCal.get(Calendar.DAY_OF_MONTH),
            tafWinCal.get(Calendar.HOUR_OF_DAY));
        tafWinCal.add(Calendar.HOUR_OF_DAY,24);
        String tafTo=String.format(Locale.US,"%02d%02d",
            tafWinCal.get(Calendar.DAY_OF_MONTH),
            tafWinCal.get(Calendar.HOUR_OF_DAY));
        ok((Boolean)tafOk.invoke(null,
            "[{\"rawTAF\":\"TAF VGHS 010000Z "+tafFrom+"/"+tafTo
            +" 00000KT 9999 FEW020\"}]"),
           "step2 real taf ok");
        // AQI unknown guard + no-slot double buzz.
        Method s2aq=we.getDeclaredMethod("step2AqiKnown",
            boolean.class,int.class,long.class,long.class);
        s2aq.setAccessible(true);
        ok((Boolean)s2aq.invoke(null,true,180,1000L,2000L),
           "step2 aqi fresh known");
        ok(!(Boolean)s2aq.invoke(null,false,-1,0L,2000L),
           "step2 aqi failed unknown");
        ok((Boolean)s2aq.invoke(null,false,120,1000L,
            1000L+30*60*1000L),"step2 aqi fallback recent known");
        ok(!(Boolean)s2aq.invoke(null,false,120,1000L,
            1000L+90*60*1000L),"step2 aqi fallback old unknown");
        Method s2ab=we.getDeclaredMethod("step2UpdateAction",
            boolean.class,int.class,int.class,boolean.class);
        s2ab.setAccessible(true);
        ok("update-silent".equals(s2ab.invoke(null,false,0,3,
            true)),"step2 no-slot already buzzed silent");
        ok("update".equals(s2ab.invoke(null,false,0,3,false)),
           "step2 no-slot not buzzed buzzes");
        // Step2 audit batch: tombstone floor (server 6h,
        // local id reused so no floor).
        Method tomb=we.getDeclaredMethod(
            "tombstoneUntilPure",String.class,long.class,
            long.class);
        tomb.setAccessible(true);
        long tombNow=1700000000000L;
        ok((Long)tomb.invoke(null,"ev-1",tombNow+60000L,tombNow)
            ==tombNow+6L*3600*1000,"step2 tombstone floor 6h");
        ok((Long)tomb.invoke(null,"ev-1",
            tombNow+12L*3600*1000,tombNow)==tombNow+12L*3600*1000,
           "step2 tombstone later until kept");
        ok((Long)tomb.invoke(null,"local:fog",
            tombNow+60000L,tombNow)==tombNow+60000L,
           "step2 local tombstone no floor");
        // Silent update blocked channel never sounds.
        Method sbM=we.getDeclaredMethod(
            "step2SilentBlocked",String.class,boolean.class);
        sbM.setAccessible(true);
        ok((Boolean)sbM.invoke(null,"update-silent",true),
           "step2 silent blocked terminal");
        ok(!(Boolean)sbM.invoke(null,"update",true),
           "step2 escalation blocked not silent");
        ok(!(Boolean)sbM.invoke(null,"update-silent",false),
           "step2 silent unblocked posts");
        // Fog/rain unknown guards.
        Method fk=we.getDeclaredMethod("fogKnownPure",
            double[].class,double[].class);
        fk.setAccessible(true);
        ok(!(Boolean)fk.invoke(null,new double[]{-1,0,0},
            new double[]{-1,0,0}),"step2 fog dead unknown");
        ok((Boolean)fk.invoke(null,new double[]{3,0,1},
            new double[]{-1,0,0}),"step2 fog vis known");
        ok((Boolean)fk.invoke(null,new double[]{-1,1,0},
            new double[]{-1,0,0}),"step2 fog measured known");
        Method rk=we.getDeclaredMethod("rainKnownPure",
            boolean.class,boolean.class,boolean.class);
        rk.setAccessible(true);
        ok(!(Boolean)rk.invoke(null,false,false,false),
           "step2 rain degraded unknown");
        ok((Boolean)rk.invoke(null,true,false,false),
           "step2 rain blend known");
        // Stale TAF unknown, current TAF ok.
        Method tafNowM=we.getDeclaredMethod(
            "tafResponseOk",String.class,long.class);
        tafNowM.setAccessible(true);
        java.util.Calendar tafCal=java.util.Calendar
            .getInstance(java.util.TimeZone
                .getTimeZone("UTC"));
        tafCal.setTimeInMillis(tombNow);
        int dd=tafCal.get(java.util.Calendar.DAY_OF_MONTH);
        int hh=tafCal.get(java.util.Calendar.HOUR_OF_DAY);
        String curTaf=String.format(
            "[{\"rawTAF\":\"TAF VGHS %02d%02d00Z "
            +"%02d%02d/%02d%02d 00000KT 9999 FEW020\"}]",
            dd,hh,dd,hh,dd,(hh+12)%24);
        ok((Boolean)tafNowM.invoke(null,curTaf,tombNow),
           "step2 current taf ok");
        long staleNow=tombNow+3L*24*3600*1000;
        ok(!(Boolean)tafNowM.invoke(null,curTaf,staleNow),
           "step2 stale taf unknown");
        // Pending: update exempt from normal collapse,
        // union merge, held supersede.
        Class<?> pa2=Class.forName(
            "com.asif.abohawa.PendingAlerts");
        Method ine=pa2.getDeclaredMethod(
            "isNormalEntryPure",String.class,boolean.class,
            String.class,int.class,String.class,
            String.class);
        ine.setAccessible(true);
        ok(!(Boolean)ine.invoke(null,"update-silent",
            false,"Dense fog",2,"fog_now","fog"),
           "step2 update not normal collapse");
        ok((Boolean)ine.invoke(null,"",false,"Dense fog",
            2,"fog_now","fog"),"step2 fog normal entry");
        Method uk=pa2.getDeclaredMethod("unionKeysCsv",
            String.class,String.class);
        uk.setAccessible(true);
        ok("fog,wind,rain_start".equals(uk.invoke(null,
            "fog,wind","fog,rain_start")),
           "step2 union keys no narrow");
        Method ulk=pa2.getDeclaredMethod(
            "unionLocalKeys",String.class,String.class);
        ulk.setAccessible(true);
        ok("fog:3,wind:2".equals(ulk.invoke(null,
            "fog:2,wind:2","fog:3")),
           "step2 union local keys max sev");
        Method hls=pa2.getDeclaredMethod(
            "heldLocalSupersedePure",String.class,
            String[].class,int.class);
        hls.setAccessible(true);
        ok((Boolean)hls.invoke(null,"fog:2",
            new String[]{"fog","fog_taf"},2)==false,
           "step2 held partial no supersede");
        ok((Boolean)hls.invoke(null,"fog:2,fog_taf:2",
            new String[]{"fog","fog_taf"},2),
           "step2 held full supersede");
        ok(!(Boolean)hls.invoke(null,"fog:2,wind:2",
            new String[]{"fog"},2),
           "step2 held extra key no supersede");
        // Blocker 1: queued escalation / in-flight /
        // deferred copy is never ack-dropped by cancel.
        Method cdp=pa2.getDeclaredMethod("cancelDropPure",
            int.class,int.class,boolean.class,boolean.class);
        cdp.setAccessible(true);
        ok(!(Boolean)cdp.invoke(null,3,2,false,false),
           "blocker1 sev3 above covering sev kept");
        ok(!(Boolean)cdp.invoke(null,3,99,true,false),
           "blocker1 in-flight sev3 kept");
        ok(!(Boolean)cdp.invoke(null,3,99,false,true),
           "blocker1 deferred sev3 kept");
        ok((Boolean)cdp.invoke(null,2,99,false,false),
           "blocker1 plain cancelled copy drops");
        Method sdp=pa2.getDeclaredMethod(
            "supersedeDropPure",int.class,int.class,
            boolean.class,boolean.class,long.class,
            long.class);
        sdp.setAccessible(true);
        ok(!(Boolean)sdp.invoke(null,3,2,false,false,
            1000L,2000L),
           "blocker1 queued sev3 escalation kept");
        ok(!(Boolean)sdp.invoke(null,3,3,true,false,
            1000L,2000L),
           "blocker1 in-flight update copy kept");
        // Blocker 2: empty current / failed route point
        // is unknown, never clear (no cancel).
        Method cap=we.getDeclaredMethod(
            "currentAnsweredPure",boolean.class,
            boolean.class,boolean.class);
        cap.setAccessible(true);
        ok(!(Boolean)cap.invoke(null,true,false,true),
           "blocker2 empty current unanswered");
        ok((Boolean)cap.invoke(null,true,true,true),
           "blocker2 full current answered");
        Method rkp=we.getDeclaredMethod("routeKnownPure",
            int.class,int.class);
        rkp.setAccessible(true);
        ok(!(Boolean)rkp.invoke(null,2,1),
           "blocker2 one route point failed unknown");
        ok(!(Boolean)rkp.invoke(null,2,0),
           "blocker2 route fetch fail unknown");
        ok((Boolean)rkp.invoke(null,2,2),
           "blocker2 all route points answered known");
        // Blocker: overlap supersede never drops a local
        // slot above the covering sev (sev3 under sev2).
        Method odp=we.getDeclaredMethod(
            "step2OverlapDropPure",int.class,int.class);
        odp.setAccessible(true);
        ok(!(Boolean)odp.invoke(null,3,2),
           "blocker sev3 local slot kept under sev2 cover");
        ok((Boolean)odp.invoke(null,2,2),
           "blocker sev2 local slot drops under sev2 cover");
        ok((Boolean)odp.invoke(null,2,3),
           "blocker sev2 local slot drops under sev3 cover");
        System.out.println(fails==0?"SELFCHECK_OK":"SELFCHECK_FAILED "+fails);
        if(fails>0) System.exit(1);
    }

    static boolean routeExpired(Method m,long now,long departAt,long setAt) throws Exception{
        final Map<String,Object> map=new HashMap<>();
        map.put("routeLat",23.5f);
        if(departAt>0) map.put("routeDepartAt",departAt);
        if(setAt>0) map.put("routeSetAt",setAt);
        Object prefs=Proxy.newProxyInstance(SelfCheck.class.getClassLoader(),
            new Class<?>[]{android.content.SharedPreferences.class},
            new InvocationHandler(){
                public Object invoke(Object proxy,Method method,Object[] a){
                    String n=method.getName();
                    if(n.equals("contains")) return map.containsKey(a[0]);
                    if(n.equals("getLong")){
                        Object v=map.get(a[0]);
                        return v!=null?v:a[1];
                    }
                    if(n.equals("getAll")) return map;
                    Class<?> r=method.getReturnType();
                    if(r==boolean.class) return false;
                    if(r==int.class) return 0;
                    if(r==long.class) return 0L;
                    if(r==float.class) return 0f;
                    return null;
                }
            });
        return (Boolean)m.invoke(null,prefs,now);
    }
}
