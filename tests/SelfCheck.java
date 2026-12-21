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

        // Moon phase: 2026-12-24 ~full, 2026-12-09 ~new (UTC noon).
        Method moonPct=we.getDeclaredMethod("moonPercent",long.class);
        Method moonName=we.getDeclaredMethod("moonName",long.class);
        moonPct.setAccessible(true); moonName.setAccessible(true);
        long dec24=1798113600000L; // 2026-12-24T12:00Z approx check below
        java.text.SimpleDateFormat iso=new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'");
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        dec24=iso.parse("2026-12-24T12:00Z").getTime();
        long dec9=iso.parse("2026-12-09T12:00Z").getTime();
        long dec21=iso.parse("2026-12-21T10:41Z").getTime();
        ok((Integer)moonPct.invoke(null,dec24)>=98,"moon near full 24 Dec");
        ok("Full Moon".equals(moonName.invoke(null,dec24)),"moon name Full Moon");
        ok((Integer)moonPct.invoke(null,dec9)<=2,"moon near new 9 Dec");
        ok("New Moon".equals(moonName.invoke(null,dec9)),"moon name New Moon");
        int p21=(Integer)moonPct.invoke(null,dec21);
        ok(p21>=88&&p21<=96,"moon 21 Dec about 92 percent ("+p21+")");

        // Radar tile math: Munshiganj z7 -> x96 y55.
        Method tx=we.getDeclaredMethod("tileXFrac",double.class,int.class);
        Method ty=we.getDeclaredMethod("tileYFrac",double.class,int.class);
        tx.setAccessible(true); ty.setAccessible(true);
        ok((int)Math.floor((Double)tx.invoke(null,90.527,7))==96,"radar tile x Munshiganj");
        ok((int)Math.floor((Double)ty.invoke(null,23.56,7))==55,"radar tile y Munshiganj");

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
