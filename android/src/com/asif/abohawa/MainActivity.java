package com.asif.abohawa;
import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.text.TextUtils;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import org.json.*;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.*;

// Instaweather v2.1 - Samsung pure black-white UI (approved preview v19).
public class MainActivity extends Activity{
    static final int BLACK=0xFF000000;
    static final int CARD=0xFF111111;
    static final int LABEL=0xFFCFCFCF;   // monochrome labels (v19)
    static final int MUTED=0xFFBDBDBD;
    static final int SUB=0xFF9A9A9A;

    SharedPreferences pr;
    LinearLayout root, content;
    TextView statusTv, rainbowStatusTv, weatherApiStatusTv, openWeatherStatusTv, barikoiStatusTv, xweatherStatusTv, googleStatusTv, pushStatusTv, appSecretStatusTv;
    Button updateBtn;
    LocationListener listener;
    boolean setupOpen=false;
    FrameLayout frame;
    LinearLayout menuPanel;
    TextView bgInfoTv;
    View menuScrim;
    ScrollView menuScroll, searchScroll, salatScroll, settingsScroll, testScroll, selfTestScroll, safeScroll, radarScroll, hostScroll, channelScroll, pendingScroll, listenerScroll, soundScroll;
    // Back navigation stack: one step at a time to homepage
    // (subpage -> Test -> Settings -> menu -> home), never
    // one click straight home from a deep page.
    final java.util.ArrayDeque<ScrollView> panelStack=new java.util.ArrayDeque<>();
    TextView channelStatusTv, pendingStatusTv, listenerStatusTv, soundStatusTv, volumeLabelTv;
    PremiumViews.VolumeBarView volumeBar;
    final Handler volumeSyncHandler=new Handler(Looper.getMainLooper());
    Runnable volumeSync=null; int lastVolumePct=-1;
    RadarView radarView; TextView radarStatusTv; int radarGen=0;
    int radarZoom=7; TextView[] radarZoomPills=new TextView[3];
    final Handler radarHandler=new Handler(Looper.getMainLooper());
    Runnable radarStep=null; boolean radarPlaying=false;
    java.util.List<Bitmap[][]> radarFrames=null;
    long[] radarFrameTimes=null; int radarFrameIdx=0;
    // v4.20 radar premium controls (radar page only).
    SeekBar radarSeek; TextView radarPlayPill;
    TextView[] radarSpeedPills=new TextView[3];
    int radarSpeedIdx=1; boolean radarUserPaused=false, radarSeekSync=false;
    ValueAnimator radarFadeAnim=null;
    double radarSpeed(){ return radarSpeedIdx==0?0.5:(radarSpeedIdx==2?2.0:1.0); }
    // v4.21 radar batch 2: auto setup + manual override.
    boolean radarManualZoom=false, radarManualPlay=false;
    boolean radarSatellite=false, radarFullscreen=false, radarAutoZoomDone=false;
    LinearLayout radarLegendRow, radarZoomRow;
    TextView radarSatPill, radarFullPill;
    Runnable radarRefresh=null;
    TextView selfTestTv, lastAlertTv, departTv, routeInfoTv;
    LinearLayout salatBody;
    PremiumViews.MoonView moonView;
    LinearLayout searchResults;
    EditText searchInput;
    PremiumViews.MinuteRingView ringView;
    PremiumViews.IconView heroIcon;
    ObjectAnimator floatAnim;
    boolean firstBuild=true, ringSwept=false, resumed=false;
    ScrollView mainScroll;
    PremiumViews.GlobeView pullSpinner;
    float pullDownX, pullDownY, pullOffset;
    boolean pulling=false, pullRefreshing=false;
    int pullPointerId=-1, pullPartsLeft=0;
    boolean locating=false, pendingLocAfterPerm=false;
    ConnectivityManager.NetworkCallback netCb=null;
    BroadcastReceiver locReceiver=null;
    final Handler netHandler=new Handler(Looper.getMainLooper());
    boolean autoRefreshing=false;
    int searchGen=0; final Object searchLock=new Object(); int lastUiHash=0;
    boolean routeMode=true; String googleSession=null; TextView modeRouteTv, modeSearchTv, departPill;
    LinearLayout recentBox; final Handler searchHandler=new Handler(Looper.getMainLooper());
    Runnable liveRunnable;
    static final java.util.Map<String,Typeface> TF_CACHE=new java.util.HashMap<>();
    TextView popupTv; final Handler popupHandler=new Handler(Looper.getMainLooper());
    Runnable popupHide;
    // Small readable popup, auto-hides after 2 seconds. B/W premium pill.
    void showPopup(String msg){
        if(popupTv==null){
            popupTv=tv("",15,Color.WHITE,2);
            popupTv.setGravity(Gravity.CENTER);
            popupTv.setPadding(dp(8),dp(4),dp(8),dp(4));
            popupTv.setBackground(null); // normal text only, no box
            popupTv.setShadowLayer(dp(3),0,dp(1),Color.BLACK);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
            lp.setMargins(dp(24),statusBarH()+dp(8),dp(24),0); // much higher, normal text
            frame.addView(popupTv,lp);
        }
        popupTv.animate().cancel();
        popupTv.setText(msg);
        popupTv.setVisibility(View.VISIBLE); popupTv.setAlpha(0f);
        popupTv.animate().alpha(1f).setDuration(160).start();
        if(popupHide!=null) popupHandler.removeCallbacks(popupHide);
        popupHide=new Runnable(){public void run(){
            if(popupTv!=null) popupTv.animate().alpha(0f).setDuration(220)
                .withEndAction(new Runnable(){public void run(){
                    if(popupTv!=null) popupTv.setVisibility(View.GONE);}}).start();
        }};
        popupHandler.postDelayed(popupHide,msg.length()>34?3200:2000);
    }
    boolean locationOn(){
        try{
            LocationManager lm=(LocationManager)getSystemService(LOCATION_SERVICE);
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                ||lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        }catch(Exception e){ return false; }
    }

    int dp(int v){ return (int)(v*getResources().getDisplayMetrics().density+0.5f); }
    int hairline(){ return Math.max(1,Math.round(getResources().getDisplayMetrics().density*0.8f)); }
    GradientDrawable cardBg(){
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF171717,0xFF0D0D0D});
        g.setCornerRadius(dp(20));
        g.setStroke(hairline(),Color.argb(36,255,255,255)); // hairline white
        return g;
    }
    GradientDrawable glassBg(){ // Apple glassy blur look: translucent, hairline edge
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(46,255,255,255),Color.argb(22,255,255,255)});
        g.setCornerRadius(dp(22));
        g.setStroke(hairline(),Color.argb(70,255,255,255));
        return g;
    }
    GradientDrawable solid(String color,int radius){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.parseColor(color)); g.setCornerRadius(dp(radius));
        return g;
    }
    GradientDrawable darkBtnBg(){
        GradientDrawable g=new GradientDrawable();
        g.setColor(0xFF161616); g.setCornerRadius(dp(16));
        g.setStroke(hairline(),Color.argb(38,255,255,255));
        return g;
    }
    // weight: 0 light, 1 normal, 2 medium, 3 bold
    TextView tv(String text,int size,int color,int weight){
        TextView t=new TextView(this);
        t.setText(text); t.setTextSize(size); t.setTextColor(color);
        String fam=weight==0?"sans-serif-light":weight==2?"sans-serif-medium":"sans-serif";
        String tk=fam+"|"+weight;
        Typeface tf=TF_CACHE.get(tk);
        if(tf==null){ tf=Typeface.create(fam,weight==3?Typeface.BOLD:Typeface.NORMAL); TF_CACHE.put(tk,tf); }
        t.setTypeface(tf);
        t.setLineSpacing(dp(2),1.0f);
        return t;
    }
    TextView label(String text){
        TextView t=tv(text.toUpperCase(Locale.ENGLISH),12,LABEL,3);
        t.setLetterSpacing(0.12f);
        return t;
    }
    Button btn(String text){
        Button b=new Button(this);
        b.setText(text); b.setTextSize(15); b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setBackground(darkBtnBg()); b.setAllCaps(false);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(52));
        lp.setMargins(0,dp(5),0,dp(5)); b.setLayoutParams(lp);
        return b;
    }
    // Premium serial menu row: tiny dot, label, chevron, hairline divider.
    TextView menuRowLabel;
    TextView alwaysOnLabel;
    TextView emergTestLabel, emergTestStatusTv, pushTestStatusTv;
    boolean pendingBusy=false;
    TextView emergPillTv; String emergPillNormal=""; boolean emergBase=false;
    LinearLayout menuRow(String text,View.OnClickListener click){
        LinearLayout r=new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(4),0,dp(4),0);
        r.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(42)));
        TextView t=tv(text,15,Color.WHITE,2);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        r.addView(t); menuRowLabel=t;
        TextView ch=tv("\u203A",18,SUB,1); r.addView(ch);
        r.setOnClickListener(click);
        android.util.TypedValue ripple=new android.util.TypedValue();
        if(getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true))
            r.setBackgroundResource(ripple.resourceId);
        return r;
    }
    View menuDivider(){
        View d=new View(this);
        d.setBackgroundColor(Color.argb(28,255,255,255));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,Math.max(1,dp(1)/2));
        lp.setMargins(dp(4),0,0,0); d.setLayoutParams(lp);
        return d;
    }
    LinearLayout card(){
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBg());
        c.setPadding(dp(16),dp(14),dp(16),dp(14));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0,dp(6),0,dp(6)); c.setLayoutParams(lp);
        return c;
    }
    // v3.73 premium serial section header: eksathe jegula
    // eksathe, alada jegula alada card-e.
    TextView sectionHeader(String text){
        TextView t=tv(text,11,SUB,3);
        t.setLetterSpacing(0.14f);
        t.setPadding(dp(6),dp(16),0,dp(2));
        return t;
    }
    String fmtTime(String iso){
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.ENGLISH);
            SimpleDateFormat out=new SimpleDateFormat("hh:mm a",Locale.ENGLISH);
            return out.format(in.parse(iso));
        }catch(Exception e){ return iso!=null&&iso.length()>=16?iso.substring(11,16):""; }
    }
    long parseIso(String iso){
        try{ return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.ENGLISH).parse(iso).getTime(); }
        catch(Exception e){ return 0; }
    }
    // Day/night at render time from the stored daily sunrise/sunset, so a
    // cached pre-sunset screen flips to the moon after sunset (and to the
    // sun after sunrise) even before the next network refresh.
    int isDayAt(long whenMs,JSONArray daily,int fallback){
        if(whenMs>0&&daily!=null){
            String date=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH).format(new Date(whenMs));
            for(int i=0;i<daily.length();i++){
                JSONObject d=daily.optJSONObject(i); if(d==null) continue;
                if(date.equals(d.optString("date",""))){
                    long rise=parseIso(d.optString("sunrise",""));
                    long set=parseIso(d.optString("sunset",""));
                    if(rise>0&&set>rise) return (whenMs>=rise&&whenMs<set)?1:0;
                    break;
                }
            }
        }
        return fallback==0?0:1;
    }
    int currentIsDay(JSONObject ui){
        JSONArray daily=ui!=null?ui.optJSONArray("daily"):null;
        return isDayAt(System.currentTimeMillis(),daily,ui!=null?ui.optInt("isDay",1):1);
    }
    String dayLabel(String date,int i){
        String today=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH)
            .format(new Date());
        if(today.equals(date)) return "Today";
        Calendar cal=Calendar.getInstance(); cal.add(Calendar.DAY_OF_YEAR,1);
        String tomorrow=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH)
            .format(cal.getTime());
        if(tomorrow.equals(date)) return "Tomorrow";
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH);
            return new SimpleDateFormat("EEE",Locale.ENGLISH).format(in.parse(date));
        }catch(Exception e){ return date; }
    }
    String dateLabel(String date){
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH);
            return new SimpleDateFormat("MM/dd",Locale.ENGLISH).format(in.parse(date));
        }catch(Exception e){ return ""; }
    }
    String shortCond(int code){
        if(code==0)return "Clear";
        if(code==1)return "Mostly Clear";
        if(code==2)return "Partly Cloudy";
        if(code==3)return "Cloudy";
        if(code==45||code==48)return "Fog";
        if(code>=51&&code<=57)return "Drizzle";
        if(code==61||code==80)return "Light Rain";
        if(code==63||code==81)return "Rain";
        if(code==65||code==82)return "Heavy Rain";
        if(code==66||code==67)return "Freezing Rain";
        if((code>=71&&code<=77)||code==85||code==86)return "Snow";
        if(code>=95)return "Thunderstorm";
        return "Changing";
    }
    String windDir(double deg){
        String[] d={"N","NE","E","SE","S","SW","W","NW"};
        return d[(int)Math.round(((deg%360)+360)%360/45.0)%8];
    }
    String uvLevel(double uv){
        if(uv<3)return "Low"; if(uv<6)return "Moderate"; if(uv<8)return "High";
        if(uv<11)return "Very High"; return "Extreme";
    }
    String aqiShort(int aqi){
        if(aqi<0)return "No data"; if(aqi<=50)return "Good"; if(aqi<=100)return "Moderate";
        if(aqi<=150)return "Sensitive"; if(aqi<=200)return "Unhealthy";
        if(aqi<=300)return "Very Unhealthy"; return "Hazardous";
    }
    String aqiAdvice(int aqi){
        if(aqi<0)return "";
        if(aqi<=50)return "Air is clean. Enjoy being outside.";
        if(aqi<=100)return "Air is acceptable for most people.";
        if(aqi<=150)return "Sensitive people should limit long outdoor effort.";
        if(aqi<=200)return "Wear a mask outside. Limit long outdoor effort.";
        return "Wear a mask outside. Avoid outdoor effort if possible.";
    }
    int statusBarH(){
        int id=getResources().getIdentifier("status_bar_height","dimen","android");
        return id>0?getResources().getDimensionPixelSize(id):dp(24);
    }

    protected void onNewIntent(Intent intent){
        super.onNewIntent(intent); setIntent(intent);
        handleEmergencyTap(intent);
    }
    void handleEmergencyTap(Intent intent){
        try{
            if(intent==null||!intent.getBooleanExtra("emergency_ack",false)) return;
            String owner=intent.getStringExtra("emergency_id");
            intent.removeExtra("emergency_ack");
            intent.removeExtra("emergency_id");
            EmergencyCoordinator.ack(this,"tap",owner);
        }catch(Exception e){}
    }
    protected void onCreate(Bundle saved){
        super.onCreate(saved);
        pr=getSharedPreferences(WeatherEngine.PREFS,MODE_PRIVATE);
        WeatherEngine.ensureChannel(this);
        PushReceiver.ensureChannel(this);
        if(pr.getString("fcmToken","").length()==0) PushReceiver.register(this);
        else PushReceiver.syncAsync(this,false,false); // app open -> server
        requestPerms();
        Scheduler.schedule(this);
        // v3.72 tap emergency notification: sound thame.
        handleEmergencyTap(getIntent());
        try{ EmergencyCoordinator.maybeRebind(this); }catch(Exception e){}

        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BLACK));
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);
        frame=new FrameLayout(this);
        frame.setBackgroundColor(BLACK);

        ScrollView scroll=new ScrollView(this);
        mainScroll=scroll;
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackgroundColor(BLACK);
        scroll.setVerticalScrollBarEnabled(false);
        root=new LinearLayout(this);
        root.setBackgroundColor(BLACK);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14),statusBarH()+dp(4),dp(14),dp(28));
        buildTopBanner();
        buildTopBar();
        content=new LinearLayout(this);
        content.setBackgroundColor(BLACK);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content);
        buildBottom();
        scroll.addView(root,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(scroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
        pullSpinner=new PremiumViews.GlobeView(this);
        pullSpinner.setVisibility(View.GONE);
        pullSpinner.setAlpha(0f);
        FrameLayout.LayoutParams splp=new FrameLayout.LayoutParams(dp(40),dp(40));
        splp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
        splp.setMargins(0,statusBarH()+dp(14),0,0);
        frame.addView(pullSpinner,splp);
        setContentView(frame);
        buildMenu();
        buildSearch();

        refreshUi();
        NetJobService.schedule(this); // arm net-return job if offline
        if(!pr.contains("locAccuracy"))
            statusTv.setText("Turn Location ON and pull down to refresh.");
        UpdateManager.clearStalePending(this);
        refreshUpdateBtn();
        new Thread(new Runnable(){public void run(){
            UpdateManager.check(MainActivity.this,true);
            runOnUiThread(new Runnable(){public void run(){refreshUpdateBtn();}});
        }}).start();
        new Thread(new Runnable(){public void run(){
            WeatherEngine.maybeAutoUpdateLocation(MainActivity.this);
            WeatherEngine.check(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){refreshUi();}});
        }}).start();
    }
    long uiFetchedAt(){
        try{ String u=pr.getString("uiData",""); return u.length()>0?new JSONObject(u).optLong("fetchedAt",0):0; }
        catch(Exception e){ return 0; }
    }
    // Auto refresh with retry: net just back can fail first try, so retry
    // after 5s, 15s, 30s until data is fresh. Only when stale (>3 min).
    void autoRefreshIfStale(){
        if(autoRefreshing) return;
        long fa=uiFetchedAt(), nowMs=System.currentTimeMillis();
        if(fa>0&&nowMs>=fa&&nowMs-fa<=3*60*1000L) return;
        autoRefreshing=true;
        new Thread(new Runnable(){public void run(){
            long[] waits={0,5000,15000,30000};
            for(long w:waits){
                if(w>0){ try{Thread.sleep(w);}catch(Exception e){} }
                String r="error";
                try{ r=WeatherEngine.check(MainActivity.this); }catch(Exception e){}
                runOnUiThread(new Runnable(){public void run(){refreshUi();}});
                if(!"error".equals(r)) break;
            }
            autoRefreshing=false;
        }}).start();
    }
    void registerAutoRefresh(){
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
            if(cm!=null&&netCb==null&&Build.VERSION.SDK_INT>=24){
                netCb=new ConnectivityManager.NetworkCallback(){
                    public void onAvailable(Network n){
                        // Wait for net to stabilise, then refresh stale data.
                        netHandler.postDelayed(new Runnable(){public void run(){autoRefreshIfStale();}},2500);
                    }
                };
                cm.registerDefaultNetworkCallback(netCb);
            }
        }catch(Exception e){}
        try{
            if(locReceiver==null){
                locReceiver=new BroadcastReceiver(){
                    public void onReceive(Context c,Intent i){
                        netHandler.postDelayed(new Runnable(){public void run(){
                            // Location just turned on: update place + data.
                            autoRefreshing=false;
                            new Thread(new Runnable(){public void run(){
                                try{WeatherEngine.check(MainActivity.this);}catch(Exception e){}
                                runOnUiThread(new Runnable(){public void run(){refreshUi();}});
                            }}).start();
                        }},2000);
                    }
                };
                registerReceiver(locReceiver,new IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION));
            }
        }catch(Exception e){}
    }
    void unregisterAutoRefresh(){
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
            if(cm!=null&&netCb!=null){ cm.unregisterNetworkCallback(netCb); netCb=null; }
        }catch(Exception e){}
        try{ if(locReceiver!=null){ unregisterReceiver(locReceiver); locReceiver=null; } }catch(Exception e){}
    }
    protected void onResume(){
        super.onResume(); try{BgTest.recoverIfExpired(this); AlarmTest.recoverIfExpired(this);}catch(Exception e){} resumed=true; registerAutoRefresh(); startFloat(); if(ringView!=null) ringView.startRotation();
        // Returning from the installer: the update may now be installed.
        // Hide the banner at once if so, then recheck in the background.
        UpdateManager.clearStalePending(this);
        refreshUpdateBtn();
        refreshUi(); // day/night icon may have flipped while away
        PendingAlerts.ensureRegistered(this);
        try{ EmergencyCoordinator.maybeRebind(this); }catch(Exception e){}
        PendingAlerts.flushAsync(this,"app open"); // pending + new
        PushReceiver.syncAsync(this,false,false); // app open -> server
        ServerWatch.checkAsync(this); // app open -> server health, Always-on auto
        Scheduler.schedule(this); // local check chain on
        NetJobService.schedule(this); // arm net-return job if offline
        autoRefreshIfStale();
        if(content!=null) for(int i=0;i<content.getChildCount();i++){
            View v=content.getChildAt(i); v.animate().cancel();
            v.setAlpha(1f); v.setTranslationY(0);
        }
        if(radarScroll!=null&&radarScroll.getVisibility()==View.VISIBLE) startRadarAnim();
        if(salatScroll!=null&&salatScroll.getVisibility()==View.VISIBLE&&moonView!=null) moonView.startBreathing();
        if(channelScroll!=null&&channelScroll.getVisibility()==View.VISIBLE) refreshChannelStatus();
        UpdateManager.checkOnResume(this,new Runnable(){public void run(){
            runOnUiThread(new Runnable(){public void run(){refreshUpdateBtn();}});
        }});
    }
    public void onBackPressed(){
        if(visiblePanel()!=null){ backOneStep(); return; }
        super.onBackPressed();
    }
    protected void onDestroy(){
        // Background test: activity destroyed by recents-remove
        // (not back-press finish, not rotation) while a test is
        // armed = the app really was removed. If the process is
        // killed outright this never runs; the pid change at fire
        // time covers that case instead.
        try{
            SharedPreferences pr2=getSharedPreferences(WeatherEngine.PREFS,MODE_PRIVATE);
            if(pr2.getLong("bgTestAt",0)>System.currentTimeMillis()
               && !isFinishing() && !isChangingConfigurations())
                BgTest.recordDestroyed(this);
            if(!isFinishing() && !isChangingConfigurations())
                AlarmTest.recordDestroyed(this);
        }catch(Exception e){}
        if(listener!=null){
            try{ LocationManager lm=(LocationManager)getSystemService(LOCATION_SERVICE);
                 lm.removeUpdates(listener); }catch(Exception e){}
            listener=null;
        }
        if(pullSpinner!=null) pullSpinner.stopSpin();
        stopRadarAnim();
        if(moonView!=null) moonView.stopBreathing();
        super.onDestroy();
    }
    protected void onPause(){
        super.onPause(); unregisterAutoRefresh(); resumed=false;
        stopRadarAnim();
        if(moonView!=null) moonView.stopBreathing();
        if(floatAnim!=null){ floatAnim.cancel(); floatAnim=null; }
        if(ringView!=null) ringView.cancelAnim();
        if(pullSpinner!=null&&!pullRefreshing) pullSpinner.stopSpin();
        if(content!=null) for(int i=0;i<content.getChildCount();i++){
            View v=content.getChildAt(i); v.animate().cancel();
            v.setAlpha(1f); v.setTranslationY(0);
        }
    }
    // Pull down anywhere from the top: refresh + location update, only on pull.
    // Nothing visible before the pull (no icon, no text).
    public boolean dispatchTouchEvent(MotionEvent e){
        boolean panelOpen=(menuScroll!=null&&menuScroll.getVisibility()==View.VISIBLE)
            ||(settingsScroll!=null&&settingsScroll.getVisibility()==View.VISIBLE)
            ||(testScroll!=null&&testScroll.getVisibility()==View.VISIBLE)
           ||(selfTestScroll!=null&&selfTestScroll.getVisibility()==View.VISIBLE)
            ||(safeScroll!=null&&safeScroll.getVisibility()==View.VISIBLE)
           ||(hostScroll!=null&&hostScroll.getVisibility()==View.VISIBLE)
           ||(channelScroll!=null&&channelScroll.getVisibility()==View.VISIBLE)
           ||(listenerScroll!=null&&listenerScroll.getVisibility()==View.VISIBLE)
           ||(soundScroll!=null&&soundScroll.getVisibility()==View.VISIBLE)
            ||(salatScroll!=null&&salatScroll.getVisibility()==View.VISIBLE)
            ||(radarScroll!=null&&radarScroll.getVisibility()==View.VISIBLE)
             ||(searchScroll!=null&&searchScroll.getVisibility()==View.VISIBLE);
        if(panelOpen||mainScroll==null) return super.dispatchTouchEvent(e);
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                pullDownX=e.getX(); pullDownY=e.getY(); pulling=false; pullOffset=0;
                pullPointerId=e.getPointerId(0);
                if(root!=null) root.animate().cancel();
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if(e.getPointerId(e.getActionIndex())==pullPointerId){
                    pulling=false; pullOffset=0; pullPointerId=-1;
                    if(root!=null) root.animate().translationY(0).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
                    if(pullSpinner!=null){ pullSpinner.setVisibility(View.GONE); pullSpinner.setAlpha(0f); }
                }
                break;
            case MotionEvent.ACTION_MOVE:{
                int pi=pullPointerId>=0?e.findPointerIndex(pullPointerId):0;
                if(pi<0) pi=0;
                float dy=e.getY(pi)-pullDownY, dx=e.getX(pi)-pullDownX;
                if(!pulling&&mainScroll.getScrollY()>0){
                    pullDownX=e.getX(pi); pullDownY=e.getY(pi); dy=0; dx=0;
                }
                if(!pulling&&!pullRefreshing&&mainScroll.getScrollY()==0
                        &&dy>dp(14)&&dy>Math.abs(dx)*1.4f){
                    pulling=true;
                    // Cancel children's pressed state cleanly.
                    MotionEvent cancel=MotionEvent.obtain(e);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
                if(pulling){
                    pullOffset=Math.min(dp(96),Math.max(0,(dy-dp(14))*0.55f));
                    root.setTranslationY(pullOffset);
                    if(pullOffset>dp(8)){
                        pullSpinner.setVisibility(View.VISIBLE);
                        pullSpinner.setAlpha(Math.min(1f,pullOffset/dp(56)));
                        pullSpinner.setPull(pullOffset/dp(96));
                    }else{
                        pullSpinner.setVisibility(View.GONE);
                        pullSpinner.setAlpha(0f);
                    }
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if(pulling){
                    boolean go=pullOffset>dp(52)&&!pullRefreshing
                        &&e.getActionMasked()==MotionEvent.ACTION_UP;
                    pulling=false; pullOffset=0;
                    if(go) startPullRefresh();
                    else{
                        root.animate().translationY(0).setDuration(220)
                            .setInterpolator(new DecelerateInterpolator()).start();
                        pullSpinner.setVisibility(View.GONE);
                        pullSpinner.setAlpha(0f);
                    }
                    return true;
                }
                break;
        }
        return super.dispatchTouchEvent(e);
    }
    void startPullRefresh(){
        pullRefreshing=true;
        pullSpinner.setVisibility(View.VISIBLE);
        pullSpinner.setAlpha(1f);
        pullSpinner.startSpin();
        root.animate().cancel();
        root.animate().translationY(dp(52)).setDuration(200)
            .setInterpolator(new DecelerateInterpolator()).start();
        boolean locOff=!locationOn();
        if(locOff) showPopup("Please turn your location on");
        statusTv.setText("Refreshing...");
        pullPartsLeft=1; // spinner waits only for weather, location runs behind
        // Saved-place weather refreshes even with location OFF.
        new Thread(new Runnable(){public void run(){
            WeatherEngine.check(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){
                refreshUi(); pullPartDone();
            }});
        }}).start();
        if(!locOff){
            // updateLocation does its own weather check; no third fetch.
            updateLocation(null); // background: does not block refresh
        }
    }
    void pullPartDone(){
        if(--pullPartsLeft<=0) endPullRefresh();
    }
    void endPullRefresh(){
        pullRefreshing=false;
        if("Refreshing...".equals(statusTv.getText().toString())) statusTv.setText("");
        pullSpinner.stopSpin();
        pullSpinner.setVisibility(View.GONE);
        pullSpinner.setAlpha(0f);
        root.animate().translationY(0).setDuration(260)
            .setInterpolator(new DecelerateInterpolator()).start();
    }
    void startFloat(){ /* no infinite animation: zero idle redraw, no lag */ }

    // Top bar: clean white icons, no circle/blur behind. 44dp touch, 18dp visual.
    View topIcon(int type,String desc,View.OnClickListener click){
        PremiumViews.TopIconView v=new PremiumViews.TopIconView(this,type);
        v.setContentDescription(desc);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        v.setPadding(dp(15),dp(15),dp(15),dp(15)); // 18dp visual icon in 48dp touch
        android.util.TypedValue rip=new android.util.TypedValue();
        if(getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,rip,true))
            v.setBackgroundResource(rip.resourceId);
        v.setOnClickListener(click);
        return v;
    }
    void buildTopBar(){
        LinearLayout bar=new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(48)));
        bar.addView(topIcon(PremiumViews.TopIconView.PLUS,"Search and route",
            new View.OnClickListener(){public void onClick(View v){toggleSearch();}}));
        View spacer=new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0,1,1));
        bar.addView(spacer);
        // 4-dot menu: Settings on top, Salat at the bottom.
        bar.addView(topIcon(PremiumViews.TopIconView.DOTS,"Menu",
            new View.OnClickListener(){public void onClick(View v){toggleSettings();}}));
        root.addView(bar);
    }
    void buildBottom(){
        statusTv=tv("",13,MUTED,1);
        statusTv.setGravity(Gravity.CENTER);
        statusTv.setPadding(dp(8),dp(10),dp(8),dp(4));
        root.addView(statusTv);
        refreshUpdateBtn();
    }
    void buildTopBanner(){
        updateBtn=new Button(this);
        updateBtn.setText("Update available - Tap to update");
        updateBtn.setTextSize(16); updateBtn.setTextColor(Color.WHITE);
        updateBtn.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        GradientDrawable g=new GradientDrawable();
        g.setColor(0xFF141414); g.setCornerRadius(dp(18));
        g.setStroke(hairline(),Color.argb(90,255,255,255));
        updateBtn.setBackground(g); updateBtn.setAllCaps(false);
        updateBtn.setStateListAnimator(null);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(54));
        lp.setMargins(0,0,0,dp(10));
        updateBtn.setLayoutParams(lp);
        updateBtn.setVisibility(View.GONE);
        updateBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            UpdateManager.downloadAndInstall(MainActivity.this,new UpdateManager.Status(){
                public void show(final String msg){ runOnUiThread(new Runnable(){
                    public void run(){statusTv.setText(msg);refreshUpdateBtn();}}); }
            });
        }});
        root.addView(updateBtn);
    }
    void refreshUpdateBtn(){
        if(updateBtn==null) return;
        if(UpdateManager.hasPending(this)&&!UpdateManager.installerLaunched(this)){
            updateBtn.setText("Update available v"+pr.getString("pendingName","")+" - Tap to update");
            updateBtn.setVisibility(View.VISIBLE);
        }else updateBtn.setVisibility(View.GONE);
    }

    // ---------- panels (4-dot / menu / search) ----------
    ScrollView visiblePanel(){
        ScrollView[] all={menuScroll,settingsScroll,testScroll,
            selfTestScroll,safeScroll,hostScroll,channelScroll,
            pendingScroll,listenerScroll,soundScroll,salatScroll,radarScroll,
            searchScroll};
        for(ScrollView p:all)
            if(p!=null&&p.getVisibility()==View.VISIBLE) return p;
        return null;
    }
    void hidePanels(){
        stopRadarAnim();
        if(moonView!=null) moonView.stopBreathing();
        ScrollView[] all={menuScroll,settingsScroll,testScroll,
            selfTestScroll,safeScroll,hostScroll,channelScroll,
            pendingScroll,listenerScroll,soundScroll,salatScroll,radarScroll,
            searchScroll};
        for(ScrollView p:all) if(p!=null) p.setVisibility(View.GONE);
        if(menuScrim!=null) menuScrim.setVisibility(View.GONE);
        try{
            android.view.inputmethod.InputMethodManager imm=
                (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if(imm!=null&&getCurrentFocus()!=null)
                imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(),0);
        }catch(Exception e){}
    }
    // Explicit close (scrim/home): straight to homepage.
    void closePanels(){
        panelStack.clear();
        hidePanels();
    }
    // One step back: previous page, or homepage when the
    // stack is empty. Refreshes the page landed on.
    void backOneStep(){
        ScrollView prev=panelStack.poll();
        if(prev==null){ closePanels(); return; }
        hidePanels();
        prev.setVisibility(View.VISIBLE);
        if(menuScrim!=null) menuScrim.setVisibility(View.VISIBLE);
        if(prev==settingsScroll){ refreshAlwaysOnBtn(); refreshBgInfo(); }
        else if(prev==testScroll||prev==selfTestScroll) refreshBgInfo();
        else if(prev==channelScroll) refreshChannelStatus();
        else if(prev==pendingScroll) refreshPendingStatus();
        else if(prev==listenerScroll) refreshListenerStatus();
        else if(prev==soundScroll) refreshSoundStatus();
        else if(prev==radarScroll) startRadarAnim();
        else if(prev==salatScroll&&moonView!=null) moonView.startBreathing();
    }
    void showPanel(ScrollView panel){
        boolean show=panel.getVisibility()!=View.VISIBLE;
        ScrollView cur=visiblePanel();
        if(!show){ closePanels(); return; }
        if(cur!=null&&cur!=panel) panelStack.push(cur);
        hidePanels();
        panel.setVisibility(View.VISIBLE);
        menuScrim.setVisibility(View.VISIBLE);
        panel.animate().cancel();
        panel.setAlpha(0f); panel.setTranslationY(-dp(10));
        panel.animate().alpha(1f).translationY(0).setDuration(220)
            .setInterpolator(new DecelerateInterpolator()).start();
    }
    void toggleSettings(){ showPanel(menuScroll); }
    void openSalat(){ showPanel(salatScroll); loadSalat(); }
    // Small proof line in the menu: last background (15-min) check + test state.
    void refreshBgInfo(){
        if(bgInfoTv==null) return;
        SharedPreferences pr2=getSharedPreferences(WeatherEngine.PREFS,MODE_PRIVATE);
        SimpleDateFormat f=new SimpleDateFormat("hh:mm a",Locale.ENGLISH);
        long last=pr2.getLong("lastBgCheckAt",0);
        StringBuilder sb=new StringBuilder();
        if(last>0) sb.append("Last background check: ").append(f.format(new Date(last)))
            .append(" - ").append(pr2.getString("lastBgCheckResult",""));
        else sb.append("Last background check: not yet");
        long testAt=pr2.getLong("bgTestAt",0);
        if(testAt>System.currentTimeMillis())
            sb.append("\nBackground test running, result at ").append(f.format(new Date(testAt)));
        long alarmDue=pr2.getLong("alarmTestDueAt",0);
        if(alarmDue>System.currentTimeMillis()
                && pr2.getString("alarmTestVerdict","").length()==0)
            sb.append("\nAlarm test running, result at ").append(f.format(new Date(alarmDue)));
        sb.append(bgTestResultText(pr2));
        sb.append(alarmTestResultText(pr2));
        bgInfoTv.setText(sb.toString());
        if(lastAlertTv!=null){
            long la=pr2.getLong("lastAlertAt",0);
            String lt=pr2.getString("lastAlertText","");
            if(la>0&&lt.length()>0){
                String diag=PendingAlerts.lastAlertDiagText(this);
                lastAlertTv.setText(new SimpleDateFormat("dd MMM, hh:mm a",Locale.ENGLISH)
                    .format(new Date(la))+"\n"+lt
                    +(diag.length()>0?"\n"+diag:""));
            }
            else lastAlertTv.setText("No alert yet");
        }
    }
    void refreshAlwaysOnBtn(){
        if(alwaysOnLabel==null) return;
        boolean on=AlwaysOnService.shouldBeOn(this);
        long until=AlwaysOnService.deadlineOf(this);
        alwaysOnLabel.setText(on
            ? "Always-on: ON ("+AlwaysOnService.liveReason(this)
                +", auto-off "+clockText(until)+") - tap to turn OFF"
            : "Always-on: OFF - tap to turn ON (60 min)");
    }
    void refreshEmergTest(){
        if(emergTestLabel!=null)
            emergTestLabel.setText(EmergencyTest.isOn(this)
                ? "Emergency test: ON - tap to turn OFF"
                : "Emergency test: OFF - tap to turn ON");
        if(emergTestStatusTv!=null){
            // v3.80 details status background-e compute,
            // pending page-er moto screen atke na.
            new Thread(new Runnable(){public void run(){
                final String txt=
                    EmergencyTest.statusLine(MainActivity.this);
                runOnUiThread(new Runnable(){public void run(){
                    if(emergTestStatusTv!=null)
                        emergTestStatusTv.setText(txt);
                }});
            }}).start();
        }
        boolean ge=emergBase||EmergencyTest.graphEmergency(this);
        if(ringView!=null) ringView.setEmergency(ge);
        // v3.78 EMERGENCY pill instant update, refresh chara.
        if(emergPillTv!=null){
            emergPillTv.setText(ge?"EMERGENCY":emergPillNormal);
            emergPillTv.setTextColor(ge?0xFFFF453A:Color.WHITE);
            GradientDrawable pg=new GradientDrawable();
            pg.setColor(BLACK); pg.setCornerRadius(dp(999));
            pg.setStroke(hairline(),ge?0xFFFF453A:Color.argb(200,255,255,255));
            emergPillTv.setBackground(pg);
        }
    }
    void openSettings(){
        showPanel(settingsScroll);
        refreshAlwaysOnBtn();
        if(rainbowStatusTv!=null) rainbowStatusTv.setText(rainbowStatusText());
        refreshBgInfo();
    }
    // Test is its own separate page like Safe (Asif, 22 Dec 2026);
    // Self-test is an option inside Test with the other tests.
    void openTest(){
        showPanel(testScroll);
        refreshAlwaysOnBtn();
        refreshEmergTest();
        refreshBgInfo();
    }
    void openSound(){
        showPanel(soundScroll);
        refreshSoundStatus();
        startVolumeSync();
    }
    void refreshSoundStatus(){
        if(soundStatusTv!=null)
            soundStatusTv.setText(DirectSound.exposureLine(this));
        syncVolumeBar();
    }
    // Bar = app main volume. Phone volume buttons change
    // the stream; while Sound page is open we mirror that
    // into the bar (read-only sync, never raises volume).
    void syncVolumeBar(){
        int pct=DirectSound.appVolumePct(this);
        lastVolumePct=pct;
        if(volumeBar!=null) volumeBar.setFrac(pct/100f);
        if(volumeLabelTv!=null)
            volumeLabelTv.setText("App volume: "+pct+"%");
    }
    void startVolumeSync(){
        stopVolumeSync();
        volumeSync=new Runnable(){ public void run(){
            if(soundScroll!=null
                    &&soundScroll.getVisibility()==View.VISIBLE){
                int pct=DirectSound.appVolumePct(MainActivity.this);
                if(pct!=lastVolumePct) syncVolumeBar();
                volumeSyncHandler.postDelayed(this,500);
            }
        }};
        volumeSyncHandler.postDelayed(volumeSync,500);
    }
    void stopVolumeSync(){
        if(volumeSync!=null)
            volumeSyncHandler.removeCallbacks(volumeSync);
        volumeSync=null;
    }
    void openSelfTest(){
        showPanel(selfTestScroll);
        refreshBgInfo();
        runSelfTest();
    }
    void openHost(){
        showPanel(hostScroll);
    }
    void openChannelTest(){
        showPanel(channelScroll);
        refreshChannelStatus();
    }
    void refreshPushTest(){
        if(pushTestStatusTv!=null)
            pushTestStatusTv.setText(PushTest.statusLine(this));
    }
    void openPendingTest(){
        showPanel(pendingScroll);
        refreshPendingStatus();
    }
    void openListenerTest(){
        showPanel(listenerScroll);
        refreshListenerStatus();
    }
    void refreshListenerStatus(){
        if(listenerStatusTv!=null)
            listenerStatusTv.setText(
                ListenerProbeService.statusText(this));
    }
    void refreshPendingStatus(){
        // v3.78 freeze fix: status compute background-e,
        // main thread kokhono atke na.
        if(pendingStatusTv==null) return;
        new Thread(new Runnable(){public void run(){
            final String txt=PendingAlerts.statusText(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){
                if(pendingStatusTv!=null) pendingStatusTv.setText(txt);
            }});
        }}).start();
    }
    // Pending alert test page (v3.54): server creates a pending
    // alert with NO push. Only app-open flush can deliver it.
    void buildPendingPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Pending alert test",20,Color.WHITE,3));
        page.addView(head);
        LinearLayout box=card();
        TextView body=tv("Goal: an alert that cannot arrive while "
            +"the screen is off stays pending on the server. "
            +"Screen on/unlock holei pending asbe, app open lagbe na.\n\n"
            +"1. Tap Create pending test alert below. "
            +"No push is sent.\n"
            +"2. Wait for Created time below, then remove the app and lock the screen for 30 seconds. "
            +"Nothing should arrive.\n"
            +"3. Unlock. Do NOT open Instaweather. "
            +"The pending test alert must arrive with sound "
            +"within a few seconds.\n"
            +"4. Close and open the app again. "
            +"It must NOT arrive again (no duplicate).\n\n"
            +"Delayed test (real proof): tap Create delayed "
            +"pending test, wait for Scheduled time, remove + "
            +"lock. Pending is created on the server 2 minutes "
            +"later while locked. Unlock after the scheduled "
            +"time, do NOT open the app. Sound = screen-on "
            +"pending works.\n\n"
            +"Real alerts: sev3 pending 6 hours, sev2 3 hours, "
            +"sev1 1 hour. Older pending is dropped, never buzzes.\n\n"
            +"Limit: screen-on flush needs the app process alive. "
            +"If it died while locked, pending still arrives on "
            +"app open, and on any wake (alarm/net/push).",
            13,SUB,1);
        body.setPadding(dp(4),dp(6),dp(4),dp(6));
        body.setLineSpacing(dp(4),1f);
        box.addView(body);
        page.addView(box);
        LinearLayout statusBox=card();
        pendingStatusTv=tv("Checking...",13,Color.WHITE,1);
        pendingStatusTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        pendingStatusTv.setLineSpacing(dp(4),1f);
        statusBox.addView(pendingStatusTv);
        page.addView(statusBox);
        LinearLayout actionBox=card();
        actionBox.addView(menuRow("Create pending test alert",new View.OnClickListener(){
            public void onClick(View v){
                if(pendingBusy){ showPopup("Wait, kaj cholse..."); return; }
                pendingBusy=true;
                PendingAlerts.createTestPendingAsync(MainActivity.this,
                    new Runnable(){public void run(){
                        runOnUiThread(new Runnable(){public void run(){
                            pendingBusy=false;
                            refreshPendingStatus();
                            showPopup("Created. Now remove app, lock 30 seconds, then unlock. Do not open app.");
                        }});
                    }});
                showPopup("Creating pending test alert...");
            }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Create delayed pending test (2 min)",new View.OnClickListener(){
            public void onClick(View v){
                if(pendingBusy){ showPopup("Wait, kaj cholse..."); return; }
                pendingBusy=true;
                PendingAlerts.createDelayedTestPendingAsync(MainActivity.this,
                    new Runnable(){public void run(){
                        runOnUiThread(new Runnable(){public void run(){
                            pendingBusy=false;
                            refreshPendingStatus();
                            showPopup("Scheduled. Now remove app + lock. Unlock after the scheduled time, do not open app.");
                        }});
                    }});
                showPopup("Scheduling delayed pending test...");
            }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Flush pending now",new View.OnClickListener(){
            public void onClick(View v){
                PendingAlerts.flushAsync(MainActivity.this,"manual");
                showPopup("Flushing pending alerts...");
                refreshPendingStatus();
            }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Refresh status",new View.OnClickListener(){
            public void onClick(View v){ refreshPendingStatus(); }}));
        page.addView(actionBox);
        pendingScroll=new ScrollView(this);
        pendingScroll.setBackgroundColor(BLACK);
        pendingScroll.setVerticalScrollBarEnabled(false);
        pendingScroll.setVisibility(View.GONE);
        pendingScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(pendingScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // Live truth for the channel-hide test: read the real
    // channel importance and heartbeat, never guess. Channel
    // OFF (importance none) hides only the panel note; it does
    // not stop the Always-on service by itself.
    void refreshChannelStatus(){
        if(channelStatusTv==null) return;
        try{ AlwaysOnService.ensureChannel(this); }catch(Exception e){}
        int[] ao=WeatherEngine.channelStateFor(this,AlwaysOnService.CHANNEL);
        int[] al=WeatherEngine.channelStateFor(this,WeatherEngine.CHANNEL);
        StringBuilder sb=new StringBuilder();
        if(ao[0]<0) sb.append("Always-on channel: missing");
        else if(ao[0]==0) sb.append("Always-on channel: OFF - turn notifications ON");
        else sb.append("Always-on channel: ON (panel note visible)");
        if(al[0]<0) sb.append("\nAlerts channel: missing");
        else if(al[0]==0) sb.append("\nAlerts channel: OFF - real alerts will NOT show");
        else sb.append("\nAlerts channel: ON");
        long hb=pr.getLong("alwaysOnHeartbeatAt",0);
        long age=hb>0?(System.currentTimeMillis()-hb)/1000:-1;
        if(AlwaysOnService.isReallyOn(this))
            sb.append("\nAlways-on: ON, heartbeat ").append(age).append("s ago");
        else if(hb>0)
            sb.append("\nAlways-on: not fresh, heartbeat ").append(age).append("s ago");
        else sb.append("\nAlways-on: off");
        // v3.61 truthful window: reason + hard auto-off time.
        long aoUntil=AlwaysOnService.deadlineOf(this);
        if(AlwaysOnService.shouldBeOn(this)&&aoUntil>System.currentTimeMillis())
            sb.append("\nAlways-on reason: ")
              .append(AlwaysOnService.liveReason(this))
              .append(", auto-off at ")
              .append(new java.text.SimpleDateFormat("HH:mm:ss",
                  java.util.Locale.US).format(new java.util.Date(aoUntil)));
        else if(pr.getBoolean("alwaysOn",false))
            sb.append("\nAlways-on window ended - auto-off in progress");
        // v3.62 diagnostics: last health proof on screenshot.
        long shAt=pr.getLong("serverHealthAt",0);
        sb.append("\nServer health: ")
          .append(pr.getString("serverHealthResult","unknown"))
          .append(" http ").append(pr.getInt("serverHealthHttp",0))
          .append(" hb ").append(pr.getLong("serverHealthHeartbeatAge",-1))
          .append("s run ").append(pr.getLong("serverHealthLastRunAge",-1))
          .append("s via ").append(pr.getString("serverHealthSource","-"))
          .append(shAt>0?" at "+new java.text.SimpleDateFormat("HH:mm:ss",
              java.util.Locale.US).format(new java.util.Date(shAt)):"")
          .append(pr.getString("serverHealthError","").length()>0
              ?" err "+pr.getString("serverHealthError",""):"");
        sb.append("\n").append(Outage.statusLine(this));
        long sdAt=pr.getLong("serverDownAt",0);
        sb.append("\nServer down: ")
          .append(ServerWatch.isServerDown(this)?"BACKUP":"no")
          .append(sdAt>0?" since "+new java.text.SimpleDateFormat("HH:mm:ss",
              java.util.Locale.US).format(new java.util.Date(sdAt)):"")
          .append(" via ").append(pr.getString("serverDownSource","-"));
        boolean wlHeld=pr.getBoolean("alwaysOnWakeLockHeld",false);
        boolean fresh=AlwaysOnService.isReallyOn(this);
        sb.append("\nWake lock: ").append(!wlHeld?"not held"
            :fresh?"held (live, heartbeat fresh)"
            :"stale record only - not live proof");
        long tStart=pr.getLong("apiTestStartAt",0);
        if(tStart>0){
            java.text.SimpleDateFormat tf=
                new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.US);
            sb.append("\nTest started: ").append(tf.format(new java.util.Date(tStart)));
            sb.append("\nHeartbeats: ").append(
                pr.getLong("apiTestHeartbeatCount",0)).append(" (this test)");
            sb.append("\nMax heartbeat gap: ").append(
                pr.getLong("apiTestMaxGapMs",0)/1000).append("s");
            long until=AlwaysOnService.deadlineOf(this);
            long remain=until-System.currentTimeMillis();
            sb.append("\nWindow remaining: ").append(
                remain>0?(remain/1000)+"s":"ended");
            int b0=pr.getInt("apiTestBatteryStart",-1);
            int b1=ApiTest.batteryPct(this);
            sb.append("\nBattery: ").append(b0>=0?b0+"%":"?")
                .append(" -> ").append(b1>=0?b1+"%":"?");
            long lastCheck=pr.getLong("lastCheck",0);
            sb.append("\nLast weather check: ").append(lastCheck>0
                ?tf.format(new java.util.Date(lastCheck)):"none yet");
            long aAt=pr.getLong("apiTestAlertAt",0);
            long aFired=pr.getLong("apiTestAlertFiredAt",0);
            sb.append("\nScheduled alert: ").append(
                pr.getString("apiTestAlertState","-"));
            if(aAt>0) sb.append(" (due ").append(tf.format(new java.util.Date(aAt))).append(")");
            if(aFired>0) sb.append("\nAlert fired: ")
                .append(tf.format(new java.util.Date(aFired)))
                .append(", delay ").append(Math.max(0,(aFired-aAt)/1000)).append("s")
                .append(", screen ").append(pr.getBoolean(
                    "apiTestAlertScreenOff",false)?"off":"on");
            long eFired=pr.getLong("apiTestExpeditedFiredAt",0);
            sb.append("\nExpedited job: ").append(
                pr.getString("apiTestExpeditedState","-"));
            if(eFired>0) sb.append(" at ")
                .append(tf.format(new java.util.Date(eFired)))
                .append(", screen ").append(pr.getBoolean(
                    "apiTestExpeditedScreenOff",false)?"off":"on");
            sb.append("\nFull-screen intent: not used (Android 14+ permission is for calling/alarm apps)");
        } else {
            sb.append("\nHeartbeats: ").append(
                pr.getLong("alwaysOnHeartbeatCount",0));
        }
        channelStatusTv.setText(sb.toString());
    }
    // One tap to the exact Always-on channel page. The app
    // cannot switch the channel off itself; only the user can.
    // Fallbacks stay truthful if the container blocks the page.
    void openAlwaysOnChannelSettings(){
        try{
            if(Build.VERSION.SDK_INT>=26){
                Intent i=new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());
                i.putExtra(Settings.EXTRA_CHANNEL_ID,AlwaysOnService.CHANNEL);
                startActivity(i);
                return;
            }
        }catch(Exception e){}
        try{ openNotifSettings(); }
        catch(Exception e){ showPopup("Open phone Settings > Apps > Instaweather > Notifications > Always-on"); }
    }
    // Channel hide test page (v3.50): prove on this phone
    // whether turning ONLY the Always-on channel off hides
    // the panel note while the service and real alerts live.

    // Listener probe test page (v3.57): does a notification
    // listener keep the process alive through remove + lock
    // so screen-on pending flush fires at unlock?
    // Privacy-safe: other apps' notifications never read.
    void buildListenerPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Listener probe test",20,Color.WHITE,3));
        page.addView(head);
        LinearLayout box=card();
        TextView body=tv("Goal: screen on korlei pending "
            +"notification asbe, app open lagbe na. Always-on "
            +"freeze hoy, tai listener process bachay kina "
            +"ei probe.\n\n"
            +"1. Tap Grant listener access below, turn ON "
            +"Instaweather in the system list.\n"
            +"2. Come back, check status says GRANTED and "
            +"heartbeat fresh.\n"
            +"3. Pending alert test page-e Create pending "
            +"test alert, Created dekhle app remove + lock "
            +"30 seconds.\n"
            +"4. Unlock. Do NOT open Instaweather. Sound "
            +"asle probe PASS.\n"
            +"5. App open kore ei page-e heartbeat gap ar "
            +"last screen-on dekho.\n\n"
            +"Privacy: onno app-er notification pora ba "
            +"rakha hoy na. Shudhu Instaweather-er nijer "
            +"notification-er time rakha hoy.\n\n"
            +"Limit: grant na dile probe cholbe na. Host "
            +"listener-keo freeze korle screen-on-e asbe na, "
            +"app open-e pending asbei.",
            13,SUB,1);
        body.setPadding(dp(4),dp(6),dp(4),dp(6));
        body.setLineSpacing(dp(4),1f);
        box.addView(body);
        page.addView(box);
        LinearLayout statusBox=card();
        listenerStatusTv=tv("Checking...",13,Color.WHITE,1);
        listenerStatusTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        listenerStatusTv.setLineSpacing(dp(4),1f);
        statusBox.addView(listenerStatusTv);
        page.addView(statusBox);
        LinearLayout actionBox=card();
        actionBox.addView(menuRow("Grant listener access",
            new View.OnClickListener(){
            public void onClick(View v){
                try{
                    startActivity(new Intent(
                        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                }catch(Exception e){
                    showPopup("Could not open listener settings on this phone.");
                }
            }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Refresh status",
            new View.OnClickListener(){
            public void onClick(View v){
                refreshListenerStatus(); }}));
        page.addView(actionBox);
        listenerScroll=new ScrollView(this);
        listenerScroll.setBackgroundColor(BLACK);
        listenerScroll.setVerticalScrollBarEnabled(false);
        listenerScroll.setVisibility(View.GONE);
        listenerScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(listenerScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT));
    }
    void buildChannelPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Panel Always-on test",20,Color.WHITE,3));
        page.addView(head);
        LinearLayout box=card();
        TextView body=tv("Goal: keep the Always-on panel note ON, "
            +"like Telegram, and prove the service survives.\n\n"
            +"1. Tap Start Always-on below.\n"
            +"2. Pull down the panel. The Instaweather "
            +"Always-on note must stay visible. Do not hide it.\n"
            +"3. Keep notifications ON. "
            +"Do NOT turn off Service notifications or Alerts.\n"
            +"4. Come back here. Status must read: Always-on "
            +"channel ON, Alerts channel ON, heartbeat fresh.\n"
            +"5. Remove the app and lock the screen at once. "
            +"Do not send a manual alert first.\n"
            +"6. At 3 minutes a scheduled test alert must arrive "
            +"with sound while locked. Note if you hear it. "
            +"Wait 5 minutes total. "
            +"Do not touch the screen during the wait. "
            +"Open the app and check this page: heartbeat must "
            +"still be fresh.\n\n"
            +"Pass only if all are true: panel note visible, "
            +"scheduled alert sound heard while locked, heartbeat "
            +"fresh, max gap small. The manual alert below is "
            +"separate and is not proof.\n\n"
            +"Wake lock is held and heartbeat runs every 20 seconds "
            +"while Always-on is on.\n\n"
            +"Limit: panel note and wake lock use battery, "
            +"and this phone may still freeze "
            +"the service. This test is the proof.",13,SUB,1);
        body.setPadding(dp(4),dp(6),dp(4),dp(6));
        body.setLineSpacing(dp(4),1f);
        box.addView(body);
        page.addView(box);
        LinearLayout statusBox=card();
        channelStatusTv=tv("Checking...",13,Color.WHITE,1);
        channelStatusTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        channelStatusTv.setLineSpacing(dp(4),1f);
        statusBox.addView(channelStatusTv);
        page.addView(statusBox);
        LinearLayout actionBox=card();
        actionBox.addView(menuRow("Start Always-on (5 min test)",new View.OnClickListener(){
            public void onClick(View v){
                ApiTest.start(MainActivity.this);
                AlwaysOnService.startTest(MainActivity.this,
                    System.currentTimeMillis()+6*60*1000L);
                showPopup("Test started. Remove the app and lock now. Scheduled alert sound should come at 3 minutes. Wait 5 minutes, do not touch.");
                refreshChannelStatus();
            }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Open Always-on channel settings",new View.OnClickListener(){
            public void onClick(View v){ openAlwaysOnChannelSettings(); }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Send test alert now (manual, not proof)",new View.OnClickListener(){
            public void onClick(View v){
                // Main-thread notify is async: popup only on
                // confirmed delivery, never assumed sent.
                showPopup("Sending test alert...");
                WeatherEngine.notifyAlertSev(MainActivity.this,
                    "Panel Always-on test",
                    "Test alert arrived. Real alerts still work.",778,1,null,
                    new Runnable(){public void run(){
                        runOnUiThread(new Runnable(){public void run(){
                            showPopup("Test alert sent");
                            refreshChannelStatus();
                        }});
                    }});
                refreshChannelStatus();
            }}));
        actionBox.addView(menuDivider());
        actionBox.addView(menuRow("Refresh status",new View.OnClickListener(){
            public void onClick(View v){ refreshChannelStatus(); }}));
        page.addView(actionBox);
        channelScroll=new ScrollView(this);
        channelScroll.setBackgroundColor(BLACK);
        channelScroll.setVerticalScrollBarEnabled(false);
        channelScroll.setVisibility(View.GONE);
        channelScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(channelScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // Host settings guidance on its own page (v3.48 overlap
    // fix: the long text used to float as a popup over the
    // Test page and could not be read). Truthful for
    // HarmonyOS 7: no menu here guarantees host survival.
    void buildHostPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Host background settings",20,Color.WHITE,3));
        page.addView(head);
        LinearLayout box=card();
        TextView body=tv("Instaweather runs inside a host container app "
            +"(EasyAbroad/DroiTong) on this phone. If the host is "
            +"killed, Instaweather stops with it.\n\n"
            +"In phone Settings, search each name. Apply it to the "
            +"host app, and to Instaweather too if it is shown:\n\n"
            +"DroiTong Notifications: Allow ON, Banners ON, "
            +"Lock screen ON, Gentle notifications OFF\n"
            +"EasyAbroad Notifications: Allow ON, Banners ON, "
            +"Lock screen ON, Gentle notifications OFF\n"
            +"Instaweather: Background pop-ups ON\n"
            +"Battery: Battery saver OFF, Ultra battery saver OFF, "
            +"Notifications during sleep ON\n"
            +"Battery optimization: Don't allow, if shown\n\n"
            +"If a menu is missing in search, it does not exist on "
            +"this phone. Do not keep searching for it.\n\n"
            +"Limit: these settings can only reduce the chance of "
            +"the host being killed. They cannot guarantee it. "
            +"The Alarm test result is the real proof.",13,SUB,1);
        body.setPadding(dp(4),dp(6),dp(4),dp(6));
        body.setLineSpacing(dp(4),1f);
        box.addView(body);
        page.addView(box);
        hostScroll=new ScrollView(this);
        hostScroll.setBackgroundColor(BLACK);
        hostScroll.setVerticalScrollBarEnabled(false);
        hostScroll.setVisibility(View.GONE);
        hostScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(hostScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // One-tap proof everything works. No notification is sent.
    void runSelfTest(){
        if(selfTestTv==null) return;
        selfTestTv.setText("Checking...");
        new Thread(new Runnable(){public void run(){
            final StringBuilder sb=new StringBuilder();
            boolean locSaved=pr.contains("lat")&&pr.contains("lon");
            sb.append(locSaved?"\u2713 Location saved: "+pr.getString("place","")
                                :"! Location not saved yet");
            sb.append("\n").append(locationOn()?"\u2713 Location is on"
                                :"\u00B7 Location off (saved place still works)");
            boolean net=false;
            try{
                if(!WeatherEngine.ledgerAllowAndCount(MainActivity.this,"openmeteo"))
                    throw new Exception("quota cap");
                String r=WeatherEngine.httpGet("https://api.open-meteo.com/v1/forecast?latitude="
                    +pr.getFloat("lat",23.81f)+"&longitude="+pr.getFloat("lon",90.41f)
                    +"&current=temperature_2m");
                net=r!=null&&r.contains("temperature_2m");
            }catch(Exception e){}
            sb.append("\n").append(net?"\u2713 Internet weather data answering"
                                       :"! Internet weather data not answering");
            sb.append("\n").append(rainbowStatusText().startsWith("Rainbow: working")
                ?"\u2713 "+rainbowStatusText():"\u00B7 "+rainbowStatusText());
            long bg=pr.getLong("lastBgCheckAt",0);
            if(bg>0){
                long mins=Math.max(0,(System.currentTimeMillis()-bg)/60000);
                sb.append("\n").append(mins<=20?"\u2713 Background check "+mins+" min ago"
                    :"! Background check "+mins+" min ago - check Huawei battery settings");
            }else sb.append("\n! Background check not run yet");
            boolean notif=true;
            try{
                android.app.NotificationManager nm=(android.app.NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
                notif=nm!=null&&nm.areNotificationsEnabled()
                    &&(Build.VERSION.SDK_INT<33||checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED);
            }catch(Exception e){ notif=false; }
            sb.append("\n").append(notif?"\u2713 Notifications allowed"
                                         :"! Notifications blocked - allow them in phone Settings");
            // All three channels, each checked for real:
            // local weather_alerts_sound, server alerts,
            // alwayson_hidden (must stay silent/minimum).
            int[] chSt=WeatherEngine.channelState(MainActivity.this);
            String chProb=WeatherEngine.channelProblem(chSt[3]==1,chSt[0],chSt[1]==1);
            if("sound_off".equals(chProb))
                sb.append("\n! Local channel: alert sound is OFF - turn sound on in Notification settings here");
            else if("importance_low".equals(chProb))
                sb.append("\n! Local channel: importance is low - set Instaweather notifications to high/alerting");
            else if("no_popup".equals(chProb))
                sb.append("\n! Local channel: alerts will sound but may not pop up - set notification importance to high");
            else if(chProb.length()==0)
                sb.append("\n\u2713 Local channel: Alert sound + popup on");
            try{ PushReceiver.ensureChannel(MainActivity.this); }catch(Exception e){}
            int[] svSt=WeatherEngine.channelStateFor(MainActivity.this,PushReceiver.CHANNEL);
            String svProb=WeatherEngine.channelProblem(svSt[3]==1,svSt[0],svSt[1]==1);
            if(svSt[0]<0)
                sb.append("\n! Server alerts channel missing");
            else if("sound_off".equals(svProb))
                sb.append("\n! Server alerts channel: sound is OFF - turn sound on in Notification settings");
            else if("importance_low".equals(svProb))
                sb.append("\n! Server alerts channel: importance is low - set it to high/alerting");
            else if("no_popup".equals(svProb))
                sb.append("\n! Server alerts channel: will sound but may not pop up - set importance to high");
            else if(svProb.length()==0)
                sb.append("\n\u2713 Server alerts channel: sound + popup on");
            try{ AlwaysOnService.ensureChannel(MainActivity.this); }catch(Exception e){}
            int[] aoSt=WeatherEngine.channelStateFor(MainActivity.this,AlwaysOnService.CHANNEL);
            if(aoSt[0]<0)
                sb.append("\n! Always-on panel channel missing");
            else if(aoSt[0]==0)
                sb.append("\n! Always-on channel OFF - panel note cannot protect it; turn notifications ON");
            else if(aoSt[0]>android.app.NotificationManager.IMPORTANCE_MIN)
                sb.append("\n\u2713 Always-on panel channel: visible in panel");
            else
                sb.append("\n! Always-on channel is minimum - panel note may be hidden");
            if(chSt[2]==1)
                sb.append("\n! Do Not Disturb is on - alerts may stay silent");
            boolean exact=false;
            try{ exact=Scheduler.canExact(MainActivity.this); }catch(Exception e){}
            sb.append("\n").append(exact?"\u2713 Exact alarm allowed (3-min checks on time)"
                                         :"! Exact alarm blocked - allow Alarms & reminders for Instaweather");
            boolean battOk=false;
            try{
                PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
                battOk=pm!=null&&(Build.VERSION.SDK_INT<23
                    ||pm.isIgnoringBatteryOptimizations(getPackageName()));
            }catch(Exception e){}
            sb.append("\n").append(battOk?"\u2713 Battery unrestricted"
                                         :"! Battery optimized - set Instaweather battery to Unrestricted");
            int aqiNow=pr.getInt("lastAqi",-1);
            String aqiAge=aqiNow>=0?aqiAgeText(pr.getLong("lastAqiAt",0)):"";
            sb.append("\n").append(aqiNow>=0?"\u00B7 AQI "+aqiNow
                +(aqiAge.length()>0?" ("+aqiAge+")":"")
                :"\u00B7 AQI not checked yet");
            long laAt=pr.getLong("lastAlertAt",0);
            String laTx=pr.getString("lastAlertText","");
            if(laAt>0&&laTx.length()>0)
                sb.append("\n\u00B7 Last alert ").append(new SimpleDateFormat("dd MMM, hh:mm a",Locale.ENGLISH).format(new java.util.Date(laAt))).append(": ").append(laTx.replace("\n"," "));
                String laDiag=PendingAlerts.lastAlertDiagText(MainActivity.this);
                if(laDiag.length()>0) sb.append("\n\u00B7 Last alert times: ").append(laDiag);
            else sb.append("\n\u00B7 Last alert: none yet");
            // ON only when the loop heartbeat is fresh (<7 min);
            // a stale flag says starting/stale, never ON.
            boolean ao=AlwaysOnService.isReallyOn(MainActivity.this);
            boolean aoShould=AlwaysOnService.shouldBeOn(MainActivity.this);
            boolean sd=ServerWatch.isServerDown(MainActivity.this);
            long aoBeat=pr.getLong("alwaysOnHeartbeatAt",0);
            String aoBeatTxt=aoBeat>0
                ?" (heartbeat "+Math.max(0,(System.currentTimeMillis()-aoBeat)/60000)+" min ago)":"";
            sb.append("\n").append(sd
                ?"! Server down known - backup check on phone"+(ao?" (Always-on ON, local alerts running)":" (Always-on manual only)")+aoBeatTxt
                :"\u2713 Server watch: no down state"+(ao?" (Always-on ON"+aoBeatTxt+")"
                    :aoShould?" (Always-on starting/stale"+aoBeatTxt+")":""));
            sb.append(bgTestResultText(pr));
            sb.append(alarmTestResultText(pr));
            String aoErr=pr.getString("alwaysOnErr","");
            if(aoErr.length()>0)
                sb.append("\n! Always-on start error: ").append(aoErr);
            String le=pr.getString("lastError","");
            long leAt=pr.getLong("lastErrorAt",0);
            if(le.length()>0&&leAt>0)
                sb.append("\n! Last error ").append(new SimpleDateFormat("dd MMM, hh:mm a",Locale.ENGLISH).format(new java.util.Date(leAt))).append(": ").append(le);
            else sb.append("\n\u2713 No error recorded");
            final String out=sb.toString();
            runOnUiThread(new Runnable(){public void run(){
                if(selfTestTv!=null) selfTestTv.setText(out);
                refreshBgInfo();
            }});
        }}).start();
    }
    void toggleSearch(){
        boolean opening=searchScroll.getVisibility()!=View.VISIBLE;
        if(opening) refreshRouteLines();
        showPanel(searchScroll);
        if(opening&&searchInput!=null){
            searchInput.requestFocus();
            searchInput.postDelayed(new Runnable(){public void run(){
                try{
                    android.view.inputmethod.InputMethodManager imm=
                        (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
                    if(imm!=null) imm.showSoftInput(searchInput,
                        android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }catch(Exception e){}
            }},180);
        }
    }
    ScrollView panelShell(LinearLayout panel,int widthDp){ return panelShell(panel,widthDp,Gravity.RIGHT); }
    ScrollView panelShell(LinearLayout panel,int widthDp,int side){
        ScrollView sv=new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(cardBg());
        panel.setPadding(dp(12),dp(7),dp(12),dp(8));
        sv.addView(panel);
        sv.setVisibility(View.GONE);
        float screenDp=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        int w=Math.min(widthDp,Math.max(110,(int)screenDp-28));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(
            dp(w),ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity=Gravity.TOP|side;
        lp.setMargins(dp(14),statusBarH()+dp(56),dp(14),dp(20));
        frame.addView(sv,lp);
        return sv;
    }
    void buildMenu(){
        menuScrim=new View(this);
        menuScrim.setBackgroundColor(Color.argb(90,0,0,0));
        menuScrim.setVisibility(View.GONE);
        menuScrim.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){closePanels();}});
        frame.addView(menuScrim,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));

        // 4-dot menu: small compact panel, Settings on top, Salat bottom.
        // Settings opens its own separate page (below), everything serial.
        menuPanel=new LinearLayout(this);
        menuPanel.addView(menuRow("Settings",new View.OnClickListener(){
            public void onClick(View v){ openSettings(); }}));
        menuPanel.addView(menuDivider());
        menuPanel.addView(menuRow("Radar",new View.OnClickListener(){
            public void onClick(View v){ openRadar(); }}));
        menuPanel.addView(menuDivider());
        menuPanel.addView(menuRow("Salat",new View.OnClickListener(){
            public void onClick(View v){ openSalat(); }}));
        menuScroll=panelShell(menuPanel,140,Gravity.RIGHT); // text-size pill
        buildSettingsPage();
        buildRadarPage();

        // 4-dot menu: only Salat.
        LinearLayout salatPanel=new LinearLayout(this);
        salatBody=new LinearLayout(this);
        salatBody.setOrientation(LinearLayout.VERTICAL);
        salatBody.setPadding(0,0,0,0);
        salatBody.addView(tv("Loading...",13,MUTED,1));
        salatPanel.addView(salatBody);
        salatScroll=panelShell(salatPanel,192,Gravity.RIGHT);
        // Bottom inset 8->5dp offsets the 26dp moon row (old text line
        // was ~23dp with padding): panel height does not grow.
        salatPanel.setPadding(dp(12),dp(7),dp(12),dp(5));

    }
    // Separate Settings page: pure black, small premium rows, serial.
    // Update, Rainbow key/status, Self-test, Last alert, background check.
    void buildSettingsPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep();}});
        head.addView(back);
        head.addView(tv("Settings",22,Color.WHITE,3));
        page.addView(head);
        page.addView(sectionHeader("APP"));
        LinearLayout cardBox=card();
        final TextView[] updLabel=new TextView[1];
        // Settings outside: only Test, Safe, Update (Asif, 22 Dec
        // 2026). Self-test and every other test/phone-setting route
        // live inside Test, including future tests.
        cardBox.addView(menuRow("Test",new View.OnClickListener(){
            public void onClick(View v){ openTest(); }}));
        cardBox.addView(menuDivider());
        cardBox.addView(menuRow("Safe",new View.OnClickListener(){
            public void onClick(View v){ openSafe(); }}));
        page.addView(cardBox);
        page.addView(sectionHeader("UPDATE"));
        LinearLayout updBox=card();
        updBox.addView(menuRow("Update",new View.OnClickListener(){public void onClick(View v){
            updLabel[0].setText("Checking...");
            new Thread(new Runnable(){public void run(){
                final String r=UpdateManager.check(MainActivity.this,true);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUpdateBtn();
                    if("new".equals(r)){ updLabel[0].setText("Update available"); closePanels();
                        statusTv.setText("Update available. Tap the Update banner at the top."); }
                    else if("latest".equals(r)){ updLabel[0].setText("Update");
                        showPopup("Up to date (version "+UpdateManager.installedName(MainActivity.this)+")"); }
                    else if("skip".equals(r)){ updLabel[0].setText("Update");
                        showPopup("Update check just ran. Try again in a minute."); }
                    else { updLabel[0].setText("Update"); showPopup("Update check failed. Check internet."); }
                }});
            }}).start();
        }}));
        updLabel[0]=menuRowLabel;
        page.addView(updBox);
        TextView ver=tv("Instaweather "+UpdateManager.installedName(this),11,SUB,1);
        ver.setGravity(Gravity.CENTER);
        ver.setPadding(0,dp(10),0,0);
        page.addView(ver);
        settingsScroll=new ScrollView(this);
        settingsScroll.setBackgroundColor(BLACK);
        settingsScroll.setVerticalScrollBarEnabled(false);
        settingsScroll.setVisibility(View.GONE);
        settingsScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(settingsScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
        buildTestPage();
        buildSelfTestPage();
        buildHostPage();
        buildChannelPage();
        buildPendingPage();
        buildListenerPage();
        buildSoundPage();
        buildSafePage();
        refreshBgInfo();
    }
    // Test page: separate page like Safe. Self-test option sits
    // here with Background test and phone-setting routes; future
    // tests also go here, never outside (Asif, 22 Dec 2026).
    // v3.69 screen test systems toggle ON/OFF: click option
    // rakha, OFF thakle system hudai run kore waste hobe na.
    // Default ON (ager behaviour). Label live update hoy.
    LinearLayout toggleRow(final String label,final String prefKey){
        SharedPreferences pr=getSharedPreferences(
            WeatherEngine.PREFS,MODE_PRIVATE);
        boolean on=pr.getBoolean(prefKey,!"emergMinVolume".equals(prefKey));
        final LinearLayout r=new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(4),0,dp(4),0);
        r.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(42)));
        final TextView t=tv(label+": "+(on?"ON":"OFF"),15,
            Color.WHITE,2);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        r.addView(t);
        final TextView sw=tv(on?"\u25CF ON":"\u25CB OFF",14,
            on?Color.WHITE:SUB,2);
        r.addView(sw);
        r.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                SharedPreferences pr2=getSharedPreferences(
                    WeatherEngine.PREFS,MODE_PRIVATE);
                boolean now=!pr2.getBoolean(prefKey,!"emergMinVolume".equals(prefKey));
                pr2.edit().putBoolean(prefKey,now).apply();
                t.setText(label+": "+(now?"ON":"OFF"));
                sw.setText(now?"\u25CF ON":"\u25CB OFF");
                sw.setTextColor(now?Color.WHITE:SUB);
                if(now&&"sysScreenOffSound".equals(prefKey))
                    PendingAlerts.releaseHeldAsync(MainActivity.this);
                showPopup(label+" "+(now?"ON":"OFF")
                    +(now?"":" - hudai run hobe na"));
            }});
        return r;
    }
    void buildTestPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Test",22,Color.WHITE,3));
        page.addView(head);
        page.addView(sectionHeader("ALERT SYSTEMS"));
        LinearLayout actionBox=card();
        actionBox.addView(toggleRow("Screen-on system","sysScreenOn"));
        actionBox.addView(menuDivider());
        actionBox.addView(toggleRow("Screen-off check","sysScreenOff"));
        actionBox.addView(menuDivider());
        actionBox.addView(toggleRow("Prefetch system","sysPrefetch"));
        actionBox.addView(menuDivider());
        actionBox.addView(toggleRow("Screen-off sound","sysScreenOffSound"));
        actionBox.addView(menuDivider());
        // v3.74: manual Always-on system ALERT SYSTEMS group-e
        // (Asif 22 Dec 21:45, eksathe premium serial). Automatic
        // panel kokhonoi launch hobe na; manual option functional.
        actionBox.addView(menuRow("Always-on: OFF - tap to turn ON (60 min)",
            new View.OnClickListener(){public void onClick(View v){
                if(AlwaysOnService.shouldBeOn(MainActivity.this)){
                    AlwaysOnService.stopManual(MainActivity.this);
                    showPopup("Always-on OFF");
                } else {
                    AlwaysOnService.startManual(MainActivity.this);
                    showPopup("Always-on ON (manual), auto-off "
                        +clockText(AlwaysOnService.deadlineOf(
                            MainActivity.this)));
                }
                refreshAlwaysOnBtn();
            }}));
        alwaysOnLabel=menuRowLabel;
        page.addView(actionBox);
        page.addView(sectionHeader("EMERGENCY"));
        LinearLayout emergBox=card();
        // v3.81 Emergency test ON/OFF + delayed (30 sec).
        emergBox.addView(menuRow("Emergency test: OFF - tap to turn ON",
            new View.OnClickListener(){public void onClick(View v){
                if(EmergencyTest.isOn(MainActivity.this)){
                    EmergencyTest.stop(MainActivity.this);
                    showPopup("Emergency test OFF - sabhabik");
                } else {
                    EmergencyTest.startNow(MainActivity.this);
                    showPopup("Emergency test ON - OFF korlei sabhabik");
                }
                refreshEmergTest();
            }}));
        emergTestLabel=menuRowLabel;
        emergBox.addView(menuDivider());
        emergBox.addView(menuRow("Emergency test delayed (30 sec)",
            new View.OnClickListener(){public void onClick(View v){
                long due=EmergencyTest.scheduleDelayed(
                    MainActivity.this);
                if(due>0) showPopup("Delayed emergency test set. "
                    +"Remove app + lock screen, 30 second-e asbe.");
                else showPopup("Could not start delayed test.");
                refreshEmergTest();
            }}));
        emergBox.addView(menuDivider());
        emergTestStatusTv=tv(EmergencyTest.statusLine(this),12,SUB,1);
        emergTestStatusTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        emergTestStatusTv.setLineSpacing(dp(4),1f);
        emergBox.addView(emergTestStatusTv);
        emergBox.addView(menuDivider());
        emergBox.addView(toggleRow("Emergency min volume","emergMinVolume"));
        emergBox.addView(menuDivider());
        emergBox.addView(menuRow("DND access settings",new View.OnClickListener(){
            public void onClick(View v){
                try{ startActivity(new Intent(
                    android.provider.Settings
                    .ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); }
                catch(Exception e){ showPopup("DND settings khula gelo na"); }
            }}));
        page.addView(emergBox);
        page.addView(sectionHeader("TESTS"));
        LinearLayout testsBox=card();
        testsBox.addView(menuRow("Self-test",new View.OnClickListener(){
            public void onClick(View v){ openSelfTest(); }}));
        testsBox.addView(menuDivider());
        // Background test: real Always-on emergency path for
        // 3 minutes, heartbeat-log proof, verdict notification.
        // Separate tests (v3.49): remove-only and screen-off
        // only, one variable at a time. Combined remove+lock
        // masked which one killed the service.
        testsBox.addView(menuRow("Background test (remove)",new View.OnClickListener(){
            public void onClick(View v){
                long at=Scheduler.scheduleBackgroundTest(MainActivity.this,BgTest.MODE_REMOVE);
                if(at>0) showPopup("Background test started. Remove the app from recents, keep the screen on. Result in 3 minutes.");
                else if(at==-2) showPopup("Another test is running. Wait for its result.");
                else showPopup("Could not start the test. Allow exact alarms below.");
                refreshBgInfo();
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Screen off test",new View.OnClickListener(){
            public void onClick(View v){
                long at=Scheduler.scheduleBackgroundTest(MainActivity.this,BgTest.MODE_SCREEN);
                if(at>0) showPopup("Screen off test started. Lock the screen, do not remove the app. Result in 3 minutes.");
                else if(at==-2) showPopup("Another test is running. Wait for its result.");
                else showPopup("Could not start the test. Allow exact alarms below.");
                refreshBgInfo();
            }}));
        testsBox.addView(menuDivider());
        // Decisive alarm test: one exact alarm only, no
        // service. Remove app + lock screen; result in
        // 2 minutes, or FAIL recorded on next app open.
        testsBox.addView(menuRow("Alarm test",new View.OnClickListener(){
            public void onClick(View v){
                long at=AlarmTest.start(MainActivity.this);
                if(at>0) showPopup("Alarm test on. Remove app, lock screen.");
                else if(at==-2) showPopup("Always-on is running. Test later.");
                else showPopup("Could not start. Allow exact alarms below.");
                refreshBgInfo();
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Panel Always-on test",new View.OnClickListener(){
            public void onClick(View v){ openChannelTest(); }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Pending alert test",new View.OnClickListener(){
            public void onClick(View v){ openPendingTest(); }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Listener probe test",new View.OnClickListener(){
            public void onClick(View v){ openListenerTest(); }}));
        testsBox.addView(menuDivider());
        // v3.89 Server push delayed test 2/10/30 min + cancel
        testsBox.addView(menuRow("Server push test ALL (2+10+30 min)",
            new View.OnClickListener(){public void onClick(View v){
                PushTest.scheduleSequenceAsync(MainActivity.this,
                    new Runnable(){public void run(){
                        runOnUiThread(new Runnable(){public void run(){
                            refreshPushTest();
                            showPopup(PushTest.statusLine(MainActivity.this));
                        }});}});
                showPopup("Scheduling 2+10+30 min push tests...");
            }}));
        testsBox.addView(menuDivider());
        for(final int dm:new int[]{2,10,30}){
            testsBox.addView(menuRow("Server push test ("+dm+" min)",
                new View.OnClickListener(){public void onClick(View v){
                    PushTest.scheduleAsync(MainActivity.this,dm,
                        new Runnable(){public void run(){
                            runOnUiThread(new Runnable(){public void run(){
                                refreshPushTest();
                                showPopup(PushTest.statusLine(MainActivity.this));
                            }});}});
                    showPopup("Scheduling "+dm+" min push test...");
                }}));
            testsBox.addView(menuDivider());
        }
        testsBox.addView(menuRow("Cancel all server push tests",
            new View.OnClickListener(){public void onClick(View v){
                PushTest.cancelAsync(MainActivity.this,
                    new Runnable(){public void run(){
                        runOnUiThread(new Runnable(){public void run(){
                            refreshPushTest();
                            showPopup("Push test cancelled.");
                        }});}});
            }}));
        testsBox.addView(menuDivider());
        pushTestStatusTv=tv(PushTest.statusLine(this),12,SUB,1);
        pushTestStatusTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        pushTestStatusTv.setLineSpacing(dp(4),1f);
        pushTestStatusTv.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ refreshPushTest(); }});
        testsBox.addView(pushTestStatusTv);
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Sound test",new View.OnClickListener(){
            public void onClick(View v){ openSound(); }}));
        testsBox.addView(menuDivider());
        // v3.87 simulate server down/up: state machine only,
        // no fake emergency, no sound. Down = BACKUP (app
        // primary + BMD poll), up = RECOVERING -> journal
        // sync -> ack -> NORMAL. Auto-expires in 30 min.
        testsBox.addView(menuRow("Simulate server down (state only)",
            new View.OnClickListener(){public void onClick(View v){
                Outage.simulateDown(MainActivity.this);
                showPopup("Simulated BACKUP. "
                    +Outage.statusLine(MainActivity.this));
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Simulate server up (recover)",
            new View.OnClickListener(){public void onClick(View v){
                Outage.simulateUp(MainActivity.this);
                showPopup("Recovering: journal sync, then NORMAL. "
                    +Outage.statusLine(MainActivity.this));
            }}));
        testsBox.addView(menuDivider());
        final TextView outageTv=tv(Outage.statusLine(this),12,SUB,1);
        outageTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        outageTv.setLineSpacing(dp(4),1f);
        outageTv.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                outageTv.setText(Outage.statusLine(
                    MainActivity.this));
            }});
        testsBox.addView(outageTv);
        testsBox.addView(menuDivider());
        page.addView(testsBox);
        page.addView(sectionHeader("PHONE SETTINGS"));
        LinearLayout phoneBox=card();
        phoneBox.addView(menuRow("Host background settings",new View.OnClickListener(){
            public void onClick(View v){ openHost(); }}));
        phoneBox.addView(menuDivider());
        phoneBox.addView(menuRow("Notification settings",new View.OnClickListener(){
            public void onClick(View v){ openNotifSettings(); }}));
        phoneBox.addView(menuDivider());
        phoneBox.addView(menuRow("Exact alarm settings",new View.OnClickListener(){
            public void onClick(View v){ openExactAlarmSettings(); }}));
        phoneBox.addView(menuDivider());
        phoneBox.addView(menuRow("Battery settings",new View.OnClickListener(){
            public void onClick(View v){ openBatterySettings(); }}));
        page.addView(phoneBox);
        testScroll=new ScrollView(this);
        testScroll.setBackgroundColor(BLACK);
        testScroll.setVerticalScrollBarEnabled(false);
        testScroll.setVisibility(View.GONE);
        testScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(testScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // Sound test page: real Play/Pause/Stop buttons, honest
    // Drip exposure status, picker to choose/store sound.
    void buildSoundPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Sound test",22,Color.WHITE,3));
        page.addView(head);
        LinearLayout box=card();
        soundStatusTv=tv("Checking...",12,SUB,1);
        soundStatusTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        soundStatusTv.setLineSpacing(dp(3),1f);
        box.addView(soundStatusTv);
        page.addView(box);
        Button play=btn("Play");
        play.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(!DirectSound.resumeIfOwner("manual-sound")){
                    DirectSound.playAsync(MainActivity.this,2,"manual-sound");
                    showPopup("Playing");
                } else showPopup("Playing");
                refreshSoundStatus();
            }});
        page.addView(play);
        Button pause=btn("Pause");
        pause.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                showPopup(DirectSound.pauseIfOwner("manual-sound")?"Paused":"Nothing playing");
                refreshSoundStatus();
            }});
        page.addView(pause);
        Button stop=btn("Stop");
        stop.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                DirectSound.stopIfOwner("manual-sound");
                showPopup("Stopped");
                refreshSoundStatus();
            }});
        page.addView(stop);
        Button chooseSystem=btn("Choose system sound");
        chooseSystem.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                try{
                    Intent i=new Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER);
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,
                        android.media.RingtoneManager.TYPE_NOTIFICATION);
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE,
                        "Choose alert sound");
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT,true);
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,false);
                    startActivityForResult(i,7101);
                }catch(Exception e){ showPopup("System picker not available"); }
            }});
        page.addView(chooseSystem);
        Button chooseFile=btn("Choose sound file");
        chooseFile.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                try{
                    Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("audio/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(i,7102);
                }catch(Exception e){ showPopup("File picker not available"); }
            }});
        page.addView(chooseFile);
        Button clear=btn("Clear chosen sound");
        clear.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                DirectSound.setChosenUri(MainActivity.this,null,"");
                showPopup("Chosen sound cleared");
                refreshSoundStatus();
            }});
        page.addView(clear);
        // App main volume bar (premium 3D). Drag = user's
        // own action sets notification+alarm together;
        // phone volume buttons sync back into the bar.
        LinearLayout volBox=card();
        volumeLabelTv=tv("App volume: --%",15,Color.WHITE,3);
        volBox.addView(volumeLabelTv);
        volumeBar=new PremiumViews.VolumeBarView(this);
        volumeBar.setListener(new PremiumViews.VolumeBarView.Listener(){
            public void onVolumeDrag(float frac){
                int pct=Math.round(frac*100);
                DirectSound.setAppVolumePct(MainActivity.this,pct);
                lastVolumePct=DirectSound.appVolumePct(MainActivity.this);
                if(volumeLabelTv!=null)
                    volumeLabelTv.setText("App volume: "+lastVolumePct+"%");
            }});
        volBox.addView(volumeBar,new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(64)));
        volBox.addView(tv("Bar set = app main volume. Phone volume buttons sync here. App never raises volume by itself.",11,SUB,1));
        page.addView(volBox);
        // Emergency sound: separate choice inside Sound test.
        // Empty = normal chosen sound fallback.
        LinearLayout emergHead=card();
        emergHead.addView(tv("Emergency sound",16,Color.WHITE,3));
        emergHead.addView(tv("Separate sound for emergency loop. Clear = normal chosen sound will play.",11,SUB,1));
        page.addView(emergHead);
        Button playEmerg=btn("Play emergency");
        playEmerg.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                DirectSound.playAsync(MainActivity.this,3,"manual-sound");
                showPopup("Emergency playing - Stop to end");
                refreshSoundStatus();
            }});
        page.addView(playEmerg);
        Button chooseEmergSystem=btn("Choose emergency system sound");
        chooseEmergSystem.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                try{
                    Intent i=new Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER);
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,
                        android.media.RingtoneManager.TYPE_NOTIFICATION);
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE,
                        "Choose emergency sound");
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT,true);
                    i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,false);
                    startActivityForResult(i,7103);
                }catch(Exception e){ showPopup("System picker not available"); }
            }});
        page.addView(chooseEmergSystem);
        Button chooseEmergFile=btn("Choose emergency sound file");
        chooseEmergFile.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                try{
                    Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("audio/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(i,7104);
                }catch(Exception e){ showPopup("File picker not available"); }
            }});
        page.addView(chooseEmergFile);
        Button clearEmerg=btn("Clear emergency sound");
        clearEmerg.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                DirectSound.setEmergencyUri(MainActivity.this,null,"");
                showPopup("Emergency sound cleared - normal sound will play");
                refreshSoundStatus();
            }});
        page.addView(clearEmerg);
        soundScroll=new ScrollView(this);
        soundScroll.setBackgroundColor(BLACK);
        soundScroll.setVerticalScrollBarEnabled(false);
        soundScroll.setVisibility(View.GONE);
        soundScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(soundScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK||data==null) return;
        try{
            if(req==7101){
                android.net.Uri u=data.getParcelableExtra(
                    android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                if(u!=null){
                    String title=u.toString();
                    try{
                        android.media.Ringtone r=android.media.RingtoneManager.getRingtone(this,u);
                        if(r!=null) title=r.getTitle(this);
                    }catch(Exception ignored){}
                    DirectSound.setChosenUri(this,u,title);
                    showPopup("Sound saved: "+title);
                }
            }else if(req==7103){
                android.net.Uri u=data.getParcelableExtra(
                    android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                if(u!=null){
                    String title=u.toString();
                    try{
                        android.media.Ringtone r=android.media.RingtoneManager.getRingtone(this,u);
                        if(r!=null) title=r.getTitle(this);
                    }catch(Exception ignored){}
                    DirectSound.setEmergencyUri(this,u,title);
                    showPopup("Emergency sound saved: "+title);
                }
            }else if(req==7104){
                android.net.Uri u=data.getData();
                if(u!=null){
                    try{ getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                    catch(Exception ignored){}
                    String title=u.getLastPathSegment();
                    DirectSound.setEmergencyUri(this,u,title==null?"emergency file":title);
                    showPopup("Emergency sound file saved");
                }
            }else if(req==7102){
                android.net.Uri u=data.getData();
                if(u!=null){
                    try{ getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                    catch(Exception ignored){}
                    String title=u.getLastPathSegment();
                    DirectSound.setChosenUri(this,u,title==null?"chosen file":title);
                    showPopup("Sound file saved");
                }
            }
        }catch(Exception e){ showPopup("Could not save sound"); }
        refreshSoundStatus();
    }
    // Self-test result page, opened from inside Test.
    void buildSelfTestPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Self-test",22,Color.WHITE,3));
        page.addView(head);
        LinearLayout resultBox=card();
        selfTestTv=tv("Checking...",12,SUB,1);
        selfTestTv.setPadding(dp(4),dp(6),dp(4),dp(6));
        selfTestTv.setLineSpacing(dp(3),1f);
        resultBox.addView(selfTestTv);
        resultBox.addView(menuDivider());
        bgInfoTv=tv("",12,SUB,1);
        bgInfoTv.setPadding(dp(4),dp(6),dp(4),dp(2));
        bgInfoTv.setLineSpacing(dp(3),1f);
        resultBox.addView(bgInfoTv);
        lastAlertTv=tv("",12,SUB,1);
        lastAlertTv.setPadding(dp(4),0,dp(4),dp(6));
        lastAlertTv.setLineSpacing(dp(3),1f);
        resultBox.addView(lastAlertTv);
        page.addView(resultBox);
        selfTestScroll=new ScrollView(this);
        selfTestScroll.setBackgroundColor(BLACK);
        selfTestScroll.setVerticalScrollBarEnabled(false);
        selfTestScroll.setVisibility(View.GONE);
        selfTestScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(selfTestScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // Direct routes to the phone settings that decide whether
    // alerts really sound/pop up (audit: no button existed).
    void openNotifSettings(){
        try{
            Intent i;
            if(Build.VERSION.SDK_INT>=26){
                i=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());
            }else{
                i=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.parse("package:"+getPackageName()));
            }
            startActivity(i);
        }catch(Exception e){ showPopup("Open phone Settings > Apps > Instaweather > Notifications"); }
    }
    void openExactAlarmSettings(){
        try{
            if(Build.VERSION.SDK_INT>=31){
                Intent i=new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
                i.setData(Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }else showPopup("Exact alarms are already allowed on this Android version");
        }catch(Exception e){ showPopup("Open phone Settings > Apps > Instaweather > Alarms & reminders"); }
    }
    void openBatterySettings(){
        try{
            Intent i=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:"+getPackageName()));
            startActivity(i);
        }catch(Exception e){
            try{ startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch(Exception e2){ showPopup("Open phone Settings > Battery > Instaweather > Unrestricted"); }
        }
    }
    void openSafe(){
        showPanel(safeScroll);
        if(rainbowStatusTv!=null) rainbowStatusTv.setText(rainbowStatusText());
        if(weatherApiStatusTv!=null) weatherApiStatusTv.setText(apiKeyStatusText("WeatherAPI","weatherApiKey","weatherApiStatus"));
        if(openWeatherStatusTv!=null) openWeatherStatusTv.setText(apiKeyStatusText("OpenWeather","openWeatherKey","openWeatherStatus"));
        if(barikoiStatusTv!=null) barikoiStatusTv.setText(apiKeyStatusText("Barikoi","barikoiKey","barikoiStatus"));
        if(xweatherStatusTv!=null) xweatherStatusTv.setText(xweatherStatusText());
        if(googleStatusTv!=null) googleStatusTv.setText(googleStatusText());
        if(pushStatusTv!=null) pushStatusTv.setText(pushStatusText());
        if(appSecretStatusTv!=null) appSecretStatusTv.setText(appSecretStatusText());
    }
    // Safe page: separate page, API key options live here only.
    void buildSafePage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep(); }});
        head.addView(back);
        head.addView(tv("Safe",22,Color.WHITE,3));
        page.addView(head);
        page.addView(sectionHeader("WEATHER API KEYS"));
        LinearLayout cardBox=card();
        final TextView rb=tv(rainbowStatusText(),12,SUB,1);
        rainbowStatusTv=rb;
        cardBox.addView(menuRow("Rainbow API key",new View.OnClickListener(){
            public void onClick(View v){ showRainbowKeyDialog(rb); }}));
        rb.setPadding(dp(4),0,0,dp(8));
        cardBox.addView(rb);
        cardBox.addView(menuDivider());
        final TextView wa=tv(apiKeyStatusText("WeatherAPI","weatherApiKey","weatherApiStatus"),12,SUB,1);
        weatherApiStatusTv=wa;
        cardBox.addView(menuRow("WeatherAPI key",new View.OnClickListener(){
            public void onClick(View v){ showApiKeyDialog(wa,"WeatherAPI","weatherApiKey","weatherApiStatus"); }}));
        wa.setPadding(dp(4),0,0,dp(8));
        cardBox.addView(wa);
        cardBox.addView(menuDivider());
        final TextView ow=tv(apiKeyStatusText("OpenWeather","openWeatherKey","openWeatherStatus"),12,SUB,1);
        openWeatherStatusTv=ow;
        cardBox.addView(menuRow("OpenWeather key",new View.OnClickListener(){
            public void onClick(View v){ showApiKeyDialog(ow,"OpenWeather","openWeatherKey","openWeatherStatus"); }}));
        ow.setPadding(dp(4),0,0,dp(8));
        cardBox.addView(ow);
        cardBox.addView(menuDivider());
        final TextView xw=tv(xweatherStatusText(),12,SUB,1);
        xweatherStatusTv=xw;
        cardBox.addView(menuRow("Xweather Client ID",new View.OnClickListener(){
            public void onClick(View v){ showXweatherDialog(xw,false); }}));
        cardBox.addView(menuRow("Xweather Client Secret",new View.OnClickListener(){
            public void onClick(View v){ showXweatherDialog(xw,true); }}));
        xw.setPadding(dp(4),0,0,dp(8));
        cardBox.addView(xw);
        page.addView(cardBox);
        page.addView(sectionHeader("PLACE & GOOGLE"));
        LinearLayout placeBox=card();
        final TextView bk=tv(apiKeyStatusText("Barikoi","barikoiKey","barikoiStatus"),12,SUB,1);
        barikoiStatusTv=bk;
        placeBox.addView(menuRow("Barikoi key",new View.OnClickListener(){
            public void onClick(View v){ showBarikoiKeyDialog(bk); }}));
        bk.setPadding(dp(4),0,0,dp(8));
        placeBox.addView(bk);
        placeBox.addView(menuDivider());
        final TextView gg=tv(googleStatusText(),12,SUB,1);
        googleStatusTv=gg;
        placeBox.addView(menuRow("Google Demo Key",new View.OnClickListener(){
            public void onClick(View v){ showGoogleKeyDialog(gg); }}));
        gg.setPadding(dp(4),0,0,dp(8));
        placeBox.addView(gg);
        page.addView(placeBox);
        page.addView(sectionHeader("SERVER"));
        LinearLayout serverBox=card();
        final TextView pu=tv(pushStatusText(),12,SUB,1);
        pushStatusTv=pu;
        serverBox.addView(menuRow("Server push token",new View.OnClickListener(){
            public void onClick(View v){ showPushDialog(pu); }}));
        pu.setPadding(dp(4),0,0,dp(8));
        serverBox.addView(pu);
        serverBox.addView(menuDivider());
        final TextView as=tv(appSecretStatusText(),12,SUB,1);
        appSecretStatusTv=as;
        serverBox.addView(menuRow("Server secret (APP_SECRET)",new View.OnClickListener(){
            public void onClick(View v){ showAppSecretDialog(as); }}));
        as.setPadding(dp(4),0,0,dp(8));
        serverBox.addView(as);
        page.addView(serverBox);
        safeScroll=new ScrollView(this);
        safeScroll.setBackgroundColor(BLACK);
        safeScroll.setVerticalScrollBarEnabled(false);
        safeScroll.setVisibility(View.GONE);
        safeScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(safeScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // Rainbow API key entry. The key is stored only in this phone's
    // encrypted SecretStore ("rainbowKey", read by WeatherEngine).
    // It is never put in the source code or uploaded anywhere.
    // Settings line showing whether Rainbow really answered last time,
    // not just that a key is saved.
    // v4.13 M13: a Safe status is last-known, never implied
    // current. Show when it was checked; legacy values with no
    // timestamp say so plainly.
    String statusAge(String statusPref){
        long at=pr.getLong(statusPref+"At",0);
        if(at<=0) return " \u00B7 last known, time unknown";
        long min=Math.max(0,(System.currentTimeMillis()-at)/60000);
        if(min<60) return " \u00B7 checked "+min+" min ago";
        long hr=min/60;
        if(hr<24) return " \u00B7 checked "+hr+(hr==1?" hour ago":" hours ago");
        long d=hr/24;
        return " \u00B7 checked "+d+(d==1?" day ago":" days ago");
    }
    String aqiAgeText(long aqiAt){
        if(aqiAt<=0) return "last known";
        long min=Math.max(0,(System.currentTimeMillis()-aqiAt)/60000);
        if(min<=60) return "";
        long hr=min/60;
        if(hr<24) return hr+(hr==1?" hour ago":" hours ago");
        long d=hr/24;
        return d+(d==1?" day ago":" days ago");
    }
    String rainbowStatusText(){
        if(SecretStore.get(pr,"rainbowKey").length()==0) return "Rainbow: key needed";
        String st=pr.getString("rainbowStatus","");
        if("ok".equals(st)) return "Rainbow: working"+statusAge("rainbowStatus");
        if("401".equals(st)) return "Rainbow: key not accepted"+statusAge("rainbowStatus");
        if("404".equals(st)||"nodata".equals(st)) return "Rainbow: no data here"+statusAge("rainbowStatus");
        if("429".equals(st)) return "Rainbow: monthly limit used"+statusAge("rainbowStatus");
        if("cap".equals(st)) return "Rainbow: app monthly share used, Open-Meteo fallback"+statusAge("rainbowStatus");
        if(st!=null&&st.length()>0) return "Rainbow: not answering"+statusAge("rainbowStatus");
        return "Rainbow: on, not checked yet";
    }
    // Optional Fog/Cloudy vote keys (WeatherAPI / OpenWeather classic
    // free). Stored encrypted (Keystore) on this phone only,
    // read by WeatherEngine; no key = that vote silently stays off.
    String apiKeyStatusText(String label,String pref,String statusPref){
        if(SecretStore.get(pr,pref).length()==0) return label+": off (optional key)";
        String st=pr.getString(statusPref,"");
        if("ok".equals(st)) return label+": working"+statusAge(statusPref);
        if("401".equals(st)||"403".equals(st)) return label+": key not accepted"+statusAge(statusPref);
        if("429".equals(st)) return label+": limit used"+statusAge(statusPref);
        if("cap".equals(st)) return label+": app monthly cap reached, other sources used"+statusAge(statusPref);
        if(st!=null&&st.length()>0) return label+": not answering"+statusAge(statusPref);
        return label+": on, not checked yet";
    }

    // Copy/Remove row inside Safe key dialogs (v3.38): lets the
    // saved key be copied for pasting into Cloudflare secrets
    // himself, without ever showing it on screen or in chat.
    View keyDialogView(EditText input,final String pref,
            final String label,final Runnable removeAction,
            final android.app.AlertDialog[] holder){
        final String saved=SecretStore.get(pr,pref);
        if(saved.length()==0) return input;
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(input);
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(16),0,dp(16),dp(4));
        Button copy=new Button(this);
        copy.setText("COPY");
        copy.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                android.content.ClipboardManager cm=
                    (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
                if(cm!=null) cm.setPrimaryClip(
                    android.content.ClipData.newPlainText(label,saved));
                showPopup(label+" copied");
            }});
        row.addView(copy,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        Button rem=new Button(this);
        rem.setText("REMOVE");
        rem.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(removeAction!=null) removeAction.run();
                if(holder!=null&&holder[0]!=null) holder[0].dismiss();
            }});
        row.addView(rem,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        box.addView(row);
        return box;
    }
    void showApiKeyDialog(final TextView status,final String label,
            final String pref,final String statusPref){
        final EditText input=new EditText(this);
        input.setHint(SecretStore.get(pr,pref).length()>0
            ?"Saved - paste a new key to replace":"Paste your "+label+" API key");
        input.setHintTextColor(SUB);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            |android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle(label+" API key");
        b.setMessage("Optional. Helps Fog/Cloudy accuracy. It stays on this phone only and is never uploaded.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,pref,label,
            new Runnable(){public void run(){ SecretStore.remove(pr,pref); pr.edit().remove(statusPref).remove("extraVoteAt").remove("extraVoteCache").apply(); status.setText(apiKeyStatusText(label,pref,statusPref)); showPopup(label+" key removed"); }},holder));
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                SecretStore.put(pr,pref,key); pr.edit()
                    .remove(statusPref).remove("extraVoteAt").remove("extraVoteCache").apply();
                status.setText(label+": checking...");
                showPopup(label+" key saved");
                closePanels();
                runCheck();
                new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new Runnable(){public void run(){
                        status.setText(apiKeyStatusText(label,pref,statusPref));
                    }},12000);
            }});
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
    }

    // Xweather (lightning) credentials: Client ID + Client Secret,
    // stored encrypted (Keystore) on this phone only
    // ("xweatherClientId" / "xweatherClientSecret"), never uploaded.
    // Lightning is server-only since v3.36: the app does not poll
    // with this pair (WeatherEngine.LIGHTNING_POLLING=false). Saving the
    // second of the pair tests both once against the lightning
    // endpoint (limit=1) so the Safe line shows working / not
    // accepted right away. No strikes nearby still means working.
    String xweatherStatusText(){
        boolean hasId=SecretStore.get(pr,"xweatherClientId").length()>0;
        boolean hasSecret=SecretStore.get(pr,"xweatherClientSecret").length()>0;
        if(!hasId&&!hasSecret) return "Xweather: off (lightning by server)";
        if(!hasId) return "Xweather: Client ID needed";
        if(!hasSecret) return "Xweather: Client Secret needed";
        String st=pr.getString("xweatherStatus","");
        if(pr.getInt("lightningPollMonth",0)
                ==WeatherEngine.lightningMonthKey(System.currentTimeMillis())
                &&pr.getInt("lightningPollCount",0)>=WeatherEngine.LIGHTNING_MONTH_CAP)
            return "Xweather: saved (local lightning reserve cap reached)";
        if("ok".equals(st)) return "Xweather: working (local lightning reserve)"+statusAge("xweatherStatus");
        if("401".equals(st)) return "Xweather: ID/secret not accepted"+statusAge("xweatherStatus");
        if("429".equals(st)) return "Xweather: limit used"+statusAge("xweatherStatus");
        if("cap".equals(st)) return "Xweather: app monthly reserve used, server lightning still on"+statusAge("xweatherStatus");
        if(st!=null&&st.length()>0) return "Xweather: not answering"+statusAge("xweatherStatus");
        return "Xweather: on, not checked yet";
    }
    void showXweatherDialog(final TextView status,final boolean secret){
        final String pref=secret?"xweatherClientSecret":"xweatherClientId";
        final String label=secret?"Xweather Client Secret":"Xweather Client ID";
        final EditText input=new EditText(this);
        input.setHint(SecretStore.get(pr,pref).length()>0
            ?"Saved - paste a new one to replace":"Paste your "+label);
        input.setHintTextColor(SUB);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            |android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle(label);
        b.setMessage("Lightning alerts come from the server now; the app does not poll. It stays on this phone only and is never uploaded.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,pref,label,
            new Runnable(){public void run(){ SecretStore.remove(pr,pref); pr.edit().remove("xweatherStatus").remove("lightningLastPollAt").remove("alert_lightning").remove("alertsev_lightning").apply(); status.setText(xweatherStatusText()); showPopup(label+" removed"); }},holder));
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Looks too short"); return; }
                SecretStore.put(pr,pref,key); pr.edit().remove("xweatherStatus")
                        .remove("lightningLastPollAt").remove("alert_lightning")
                        .remove("alertsev_lightning").apply();
                showPopup(label+" saved");
                if(SecretStore.get(pr,"xweatherClientId").length()>0
                        &&SecretStore.get(pr,"xweatherClientSecret").length()>0){
                    status.setText("Xweather: checking...");
                    new Thread(new Runnable(){public void run(){
                        xweatherCheck();
                        runOnUiThread(new Runnable(){public void run(){
                            status.setText(xweatherStatusText());
                        }});
                    }}).start();
                }else{
                    status.setText(xweatherStatusText());
                }
            }});
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
    }
    // One lightning query (limit=1) purely to verify the saved pair.
    void xweatherCheck(){
        String id=SecretStore.get(pr,"xweatherClientId");
        String secret=SecretStore.get(pr,"xweatherClientSecret");
        if(id.length()==0||secret.length()==0) return;
        // Key-check costs the same 10 accesses as a poll: count it
        // in the shared monthly ledger BEFORE fetching, and skip
        // the check entirely when the app reserve is spent (the
        // saved pair stays saved; server lightning is unaffected).
        if(!WeatherEngine.ledgerAllowAndCount(this,"xweather")){
            pr.edit().putString("xweatherStatus","cap").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            return;
        }
        try{
            double lat=pr.getFloat("lat",23.8103f), lon=pr.getFloat("lon",90.4125f);
            String url="https://data.api.xweather.com/lightning/closest?p="
                +lat+","+lon+"&radius=25km&limit=1&format=json"
                +"&client_id="+URLEncoder.encode(id,"UTF-8")
                +"&client_secret="+URLEncoder.encode(secret,"UTF-8");
            JSONObject root=new JSONObject(WeatherEngine.httpGet(url));
            if(root.optBoolean("success",false)){
                pr.edit().putString("xweatherStatus","ok").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
                return;
            }
            JSONObject err=root.optJSONObject("error");
            String code=err!=null?err.optString("code",""):"";
            // warn_no_data = pair accepted, just no strikes nearby.
            if(code.contains("warn_no_data")){
                pr.edit().putString("xweatherStatus","ok").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            }else if(code.contains("invalid")||code.contains("unauthorized")
                    ||code.contains("auth")){
                pr.edit().putString("xweatherStatus","401").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            }else if(code.contains("maxhits")||code.contains("limit")){
                pr.edit().putString("xweatherStatus","429").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            }else{
                pr.edit().putString("xweatherStatus","err").putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
            }
        }catch(Exception e){
            String m=e.getMessage()==null?"":e.getMessage();
            String st=(m.contains("401")||m.contains("403"))?"401"
                :(m.contains("429")?"429":"err");
            pr.edit().putString("xweatherStatus",st).putLong("xweatherStatusAt",System.currentTimeMillis()).apply();
        }
    }


    // Server push token (v3.34 test): direct FCM registration via
    // Google services on the phone, no extra app/library. Token
    // stays in private prefs; tap copies it for the Cloudflare
    // DEVICE_TOKEN secret. Never send the token to chat/GitHub.
    String clockText(long ms){
        String today=new SimpleDateFormat("yyyyMMdd",Locale.ENGLISH)
            .format(new Date());
        String day=new SimpleDateFormat("yyyyMMdd",Locale.ENGLISH)
            .format(new Date(ms));
        String hm=new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
            .format(new Date(ms));
        return today.equals(day)?hm
            :new SimpleDateFormat("dd MMM, ",Locale.ENGLISH)
                .format(new Date(ms))+hm;
    }
    // Last Background test result as two separate lines (screen
    // off / app removed), shown in Self-test and Safe so the two
    // are never mixed into one unclear line.
    String bgTestResultText(SharedPreferences p){
        String scr=p.getString("bgTestScreen","");
        String rem=p.getString("bgTestRemoved","");
        if(scr.length()==0||rem.length()==0) return "";
        long at=p.getLong("bgTestFiredAt",0);
        String when=at>0?" ("+new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
            .format(new Date(at))+")":"";
        String verdict=p.getString("bgTestVerdict","");
        String detail=p.getString("bgTestDetail","");
        return "\nBackground test result"+when
            +(verdict.length()>0?": "+verdict:"")
            +"\n"+scr+"\n"+rem
            +(detail.length()>0?"\n"+detail:"");
    }
    String alarmTestResultText(SharedPreferences p){
        String verdict=p.getString("alarmTestVerdict","");
        if(verdict.length()==0) return "";
        long at=p.getLong("alarmTestVerdictAt",0);
        String when=at>0?" ("+new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
            .format(new Date(at))+")":"";
        return "\nAlarm test result"+when+": "+verdict
            +"\n"+p.getString("alarmTestScreen","")
            +"\n"+p.getString("alarmTestRemoved","")
            +"\n"+p.getString("alarmTestDetail","");
    }
    String pushStatusText(){
        // ON only with a fresh loop heartbeat (<7 min); stale
        // flag / should-be-on but not beating = starting/stale.
        long aoBeat=pr.getLong("alwaysOnHeartbeatAt",0);
        String aoBeatTxt=aoBeat>0
            ? ", heartbeat "+Math.max(0,(System.currentTimeMillis()-aoBeat)/60000)+" min ago":"";
        long aoUntil2=AlwaysOnService.deadlineOf(this);
        String aoOff=aoUntil2>System.currentTimeMillis()
            ? ", auto-off "+clockText(aoUntil2):"";
        String ao=AlwaysOnService.isReallyOn(this)
            ? "\nAlways-on: ON ("+AlwaysOnService.liveReason(this)+", local alerts running"+aoBeatTxt+aoOff+")"
            : AlwaysOnService.shouldBeOn(this)
                || pr.getBoolean("alwaysOn",false)
            ? "\nAlways-on: starting/stale"+aoBeatTxt
            : "\nAlways-on: off (normal)";
        ao+="\n"+EmergencyCoordinator.statusLine(this);
        ao+="\n"+Outage.statusLine(this);
        ao+=bgTestResultText(pr);
        ao+=alarmTestResultText(pr);
        if(pr.getString("fcmToken","").length()>0){
            long last=pr.getLong("fcmLastPushAt",0);
            long syncOk=pr.getLong("syncLastOkAt",0);
            long wake=pr.getLong("fcmLastLocAt",0);
            String sync=syncOk>0 ? ", place synced to server at "+clockText(syncOk)
                                 : ", place not synced yet";
            String wakeTxt=wake>0 ? ", last silent wake "+clockText(wake) : "";
            return (last>0 ? "Server push: token ready, last push received "
                    +clockText(last)+sync+wakeTxt
                          : "Server push: token ready"+sync+wakeTxt)+ao;
        }
        String err=pr.getString("fcmError","");
        if(err.length()>0) return "Server push: not registered ("+err+"), tap to retry"+ao;
        return "Server push: registering, tap to check"+ao;
    }
    String appSecretStatusText(){
        return SecretStore.get(pr,"appSecret").length()>=16
            ? "Server secret: set on this phone (same APP_SECRET must be in both Cloudflare workers)"
            : "Server secret: not set (server sync will not work)";
    }
    void showAppSecretDialog(final TextView status){
        final EditText input=new EditText(this);
        input.setHint(SecretStore.get(pr,"appSecret").length()>0
            ?"Saved - paste a new secret to replace":"Paste your server secret");
        input.setHintTextColor(SUB);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            |android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle("Server secret");
        b.setMessage("The same APP_SECRET secret must be set in both Cloudflare workers (instaweather-push and instaweather-watchdog) and pasted here. Without it server sync will not work. Never send the secret in chat.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,"appSecret","Server secret",
            new Runnable(){public void run(){ SecretStore.remove(pr,"appSecret"); status.setText(appSecretStatusText()); showPopup("Server secret removed"); PushReceiver.syncAsync(MainActivity.this,true,false); }},holder));
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String key=input.getText().toString().trim();
                if(key.length()<16){ showPopup("Secret too short - use at least 16 characters"); return; }
                SecretStore.put(pr,"appSecret",key);
                status.setText(appSecretStatusText());
                showPopup("Server secret saved - syncing");
                PushReceiver.syncAsync(MainActivity.this,true,false);
            }});
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
    }
    void showPushDialog(final TextView status){
        final String token=pr.getString("fcmToken","");
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle("Server push token");
        if(token.length()>0){
            b.setMessage("Token ready. Copy it and paste it into the "
                +"Cloudflare DEVICE_TOKEN secret yourself. "
                +"Do not send it to anyone in chat.");
            b.setPositiveButton("Copy token",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    android.content.ClipboardManager cm=
                        (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                    if(cm!=null) cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("fcmToken",token));
                    showPopup("Token copied");
                }});
            b.setNeutralButton("Register again",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    pr.edit().remove("fcmToken").remove("fcmError").apply();
                    PushReceiver.register(MainActivity.this);
                    status.setText(pushStatusText());
                    showPopup("Registering again");
                }});
        }else{
            b.setMessage("No token yet. Register asks Google services "
                +"on this phone for one. If it keeps failing, server "
                +"push cannot reach this phone.");
            b.setPositiveButton("Register",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    pr.edit().remove("fcmError").apply();
                    PushReceiver.register(MainActivity.this);
                    status.setText(pushStatusText());
                    showPopup("Registering");
                    new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(new Runnable(){public void run(){
                            status.setText(pushStatusText());
                        }},6000);
                }});
        }
        b.setNegativeButton("Close",null);
        b.show();
    }

    // Google Demo Key entry: free Maps Demo Key (100 calls/day per
    // API, no billing). Adds a Google Weather Fog/Cloudy vote and
    // Google Places place search; both fall back to the existing
    // sources when the key is missing, rejected or out of daily
    // quota. Stored only in this phone's encrypted SecretStore ("googleDemoKey"), never uploaded. Saving tests it once
    // against Google Weather so the Safe line shows the truth.
    String googleStatusText(){
        if(SecretStore.get(pr,"googleDemoKey").length()==0)
            return "Google: off (optional Demo Key)";
        String st=pr.getString("googleStatus","");
        if("cap".equals(st)) return "Google: app quota cap reached, other sources used"+statusAge("googleStatus");
        if("ok".equals(st)) return "Google: working (Weather "
            +WeatherEngine.googleCallsToday(pr,"googleWeatherCalls")
            +"/"+WeatherEngine.GOOGLE_DAY_CAP+" today)"+statusAge("googleStatus");
        if("400".equals(st)||"401".equals(st)||"403".equals(st))
            return "Google: key not accepted"+statusAge("googleStatus");
        if("429".equals(st)) return "Google: daily demo limit used"+statusAge("googleStatus");
        if(st!=null&&st.length()>0) return "Google: not answering"+statusAge("googleStatus");
        return "Google: on, not checked yet";
    }
    void showGoogleKeyDialog(final TextView status){
        final EditText input=new EditText(this);
        input.setHint(SecretStore.get(pr,"googleDemoKey").length()>0
            ?"Saved - paste a new key to replace":"Paste your Google Demo Key");
        input.setHintTextColor(SUB);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            |android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle("Google Demo Key");
        b.setMessage("Free key from developers.google.com/maps/demo-key. "
            +"Adds Google Weather and Google place search. "
            +"It stays on this phone only and is never uploaded.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,"googleDemoKey","Google Demo Key",
            new Runnable(){public void run(){ SecretStore.remove(pr,"googleDemoKey"); pr.edit().remove("googleStatus").remove("googleVoteAt").remove("googleVoteCache").remove("extraVoteAt").remove("extraVoteCache").remove("searchCache").apply(); status.setText(googleStatusText()); showPopup("Google Demo Key removed"); }},holder));
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                SecretStore.put(pr,"googleDemoKey",key); pr.edit()
                    .remove("googleStatus").remove("googleVoteAt")
                    .remove("googleVoteCache").remove("extraVoteAt")
                    .remove("extraVoteCache").remove("searchCache").apply();
                status.setText("Google: checking...");
                showPopup("Google Demo Key saved");
                new Thread(new Runnable(){public void run(){
                    double lat=pr.getFloat("lat",23.8103f), lon=pr.getFloat("lon",90.4125f);
                    WeatherEngine.googleSkyFetch(MainActivity.this,pr,lat,lon,new double[]{-1,-1,0},true);
                    runOnUiThread(new Runnable(){public void run(){
                        status.setText(googleStatusText());
                    }});
                }}).start();
            }});
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
    }

    // Barikoi key entry: Bangladesh place search. Stored only in this
    // phone's encrypted SecretStore ("barikoiKey"), never uploaded.
    // Saving tests the key once (1 autocomplete call) so the Safe line
    // shows working / key not accepted right away.
    void showBarikoiKeyDialog(final TextView status){
        final EditText input=new EditText(this);
        input.setHint(SecretStore.get(pr,"barikoiKey").length()>0
            ?"Saved - paste a new key to replace":"Paste your Barikoi API key");
        input.setHintTextColor(SUB);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            |android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle("Barikoi API key");
        b.setMessage("Makes Bangladesh place search accurate, like Google Maps. It stays on this phone only and is never uploaded.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,"barikoiKey","Barikoi key",
            new Runnable(){public void run(){ SecretStore.remove(pr,"barikoiKey"); pr.edit().remove("barikoiStatus").remove("searchCache").apply(); status.setText(apiKeyStatusText("Barikoi","barikoiKey","barikoiStatus")); showPopup("Barikoi key removed"); }},holder));
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                final String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                SecretStore.put(pr,"barikoiKey",key); pr.edit()
                    .remove("barikoiStatus").remove("searchCache").apply();
                status.setText("Barikoi: checking...");
                showPopup("Barikoi key saved");
                new Thread(new Runnable(){public void run(){
                    barikoiFetch("dhaka",key);
                    runOnUiThread(new Runnable(){public void run(){
                        status.setText(apiKeyStatusText("Barikoi","barikoiKey","barikoiStatus"));
                    }});
                }}).start();
            }});
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
    }
    void showRainbowKeyDialog(final TextView status){
        final EditText input=new EditText(this);
        input.setHint(SecretStore.get(pr,"rainbowKey").length()>0
            ?"Saved - paste a new key to replace":"Paste your Rainbow API key");
        input.setHintTextColor(SUB);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            |android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));
        android.app.AlertDialog.Builder b=new android.app.AlertDialog.Builder(this);
        b.setTitle("Rainbow API key");
        b.setMessage("Paste your key. It stays on this phone only and is never uploaded.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,"rainbowKey","Rainbow key",
            new Runnable(){public void run(){ SecretStore.remove(pr,"rainbowKey"); pr.edit().remove("rainbowCacheAt").remove("rainbowCache").remove("rainbowStatus").remove("rainbowStatusAt").apply(); status.setText(rainbowStatusText()); showPopup("Rainbow key removed"); }},holder));
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                SecretStore.put(pr,"rainbowKey",key); pr.edit()
                    .remove("rainbowCacheAt").remove("rainbowCache")
                    .remove("rainbowStatus").remove("rainbowStatusAt").apply();
                status.setText("Rainbow: checking...");
                showPopup("Rainbow key saved");
                closePanels();
                runCheck();
                new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new Runnable(){public void run(){
                        status.setText(rainbowStatusText());
                    }},12000);
            }});
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
    }
    // Prayer times for the saved location, refreshed daily (cache key =
    // date + place). Aladhan Karachi method, Hanafi Asr (Bangladesh
    // standard), with the same small safety margins as the Habibur
    // Rahman local timetable (Dhuhr +3, Asr/Maghrib +1).
    // Each waqt shows start + safe end: Fajr ends at sunrise, Dhuhr
    // safe end is the Shafi Asr time, Asr ends at Maghrib, Maghrib
    // ends at Isha, Isha ends at next Fajr.
    JSONObject salatFetch(String date,double lat,double lon,int school,String tune){
        try{
            String url="https://api.aladhan.com/v1/timings/"+date
                +"?latitude="+lat+"&longitude="+lon+"&method=1&school="+school
                +(tune!=null?"&tune="+tune:"");
            return new JSONObject(WeatherEngine.httpGetRetry(url))
                .getJSONObject("data").getJSONObject("timings");
        }catch(Exception e){ return null; }
    }
    String hm(JSONObject t,String k){
        if(t==null) return "";
        String v=t.optString(k,"");
        return v.length()>5?v.substring(0,5):v;
    }
    int salatGen=0;
    void loadSalat(){
        final int gen=++salatGen;
        final double lat=pr.getFloat("lat",23.8103f), lon=pr.getFloat("lon",90.4125f);
        final String place=pr.getString("place","Dhaka");
        final String today=new SimpleDateFormat("dd-MM-yyyy",Locale.ENGLISH).format(new Date());
        final String tomorrow=new SimpleDateFormat("dd-MM-yyyy",Locale.ENGLISH)
            .format(new Date(System.currentTimeMillis()+86400000L));
        final String cacheKey="v2|"+today+"|"+String.format(Locale.US,"%.3f,%.3f",lat,lon);
        String cached=pr.getString("salatCache","");
        if(cached.startsWith(cacheKey+"\n")){
            showSalat(place,cached.substring(cacheKey.length()+1),null);
            return;
        }
        salatBody.removeAllViews();
        salatBody.addView(tv("Loading...",13,MUTED,1));
        new Thread(new Runnable(){public void run(){
            final JSONObject[] box=new JSONObject[3];
            Thread[] th=new Thread[3];
            th[0]=new Thread(new Runnable(){public void run(){
                box[0]=salatFetch(today,lat,lon,1,"0,0,0,3,1,1,1,0,0"); }}); // Hanafi
            th[1]=new Thread(new Runnable(){public void run(){
                box[1]=salatFetch(today,lat,lon,0,null); }}); // Shafi Asr = Dhuhr safe end
            th[2]=new Thread(new Runnable(){public void run(){
                box[2]=salatFetch(tomorrow,lat,lon,1,null); }}); // next Fajr = Isha end
            for(Thread t:th) t.start();
            long joinDeadline=System.currentTimeMillis()+20000;
            for(Thread t:th){
                long wait=joinDeadline-System.currentTimeMillis();
                if(wait<=0) break;
                try{ t.join(wait); }catch(Exception e){}
            }
            String out=null;
            boolean completeOut=false;
            JSONObject h=box[0];
            if(h!=null&&hm(h,"Fajr").length()==5){
                String shafiAsr=hm(box[1],"Asr");
                String nextFajr=hm(box[2],"Fajr");
                // Partial failure (Shafi or tomorrow missing) must NOT be
                // cached all day with substituted times: show it once,
                // retry on next open. Cache only a complete result.
                boolean complete=shafiAsr.length()==5&&nextFajr.length()==5
                    &&hm(h,"Sunrise").length()==5&&hm(h,"Dhuhr").length()==5
                    &&hm(h,"Asr").length()==5&&hm(h,"Maghrib").length()==5
                    &&hm(h,"Isha").length()==5;
                if(shafiAsr.length()!=5) shafiAsr=hm(h,"Asr");
                if(nextFajr.length()!=5) nextFajr=hm(h,"Fajr");
                out="Fajr "+hm(h,"Fajr")+" "+hm(h,"Sunrise")
                  +"\nDhuhr "+hm(h,"Dhuhr")+" "+shafiAsr
                  +"\nAsr "+hm(h,"Asr")+" "+hm(h,"Maghrib")
                  +"\nMaghrib "+hm(h,"Maghrib")+" "+hm(h,"Isha")
                  +"\nIsha "+hm(h,"Isha")+" "+nextFajr;
                completeOut=complete;
                if(complete) pr.edit().putString("salatCache",cacheKey+"\n"+out)
                    .putString("salatCacheLast",cacheKey+"\n"+out).apply();
            }
            final String fout=out;
            final boolean fcomplete=completeOut;
            runOnUiThread(new Runnable(){public void run(){
                if(gen!=salatGen) return; // newer load wins
                if(fout!=null) showSalat(place,fout,fcomplete?null
                    :"Partial \u00B7 "+place+" \u00B7 "+today);
                else{
                    // Total fetch failure: last complete day for THIS
                    // place is better than nothing, clearly told.
                    String last=pr.getString("salatCacheLast","");
                    // Match coords only: the saved key carries ITS
                    // date, so including today made this fallback
                    // unreachable on any later day (v4.13 M2).
                    String coordKey="|"+String.format(Locale.US,
                        "%.3f,%.3f",lat,lon);
                    String lastKey=last.contains("\n")
                        ?last.substring(0,last.indexOf('\n')):"";
                    if(lastKey.endsWith(coordKey)){
                        String[] kp=lastKey.split("\\|");
                        String savedDate=kp.length>=2?kp[1]:"";
                        showSalat(place,
                            last.substring(last.indexOf('\n')+1),
                            "Offline \u00B7 "+place+" \u00B7 "+savedDate);
                        showPopup("Offline: Salat times for "+place
                            +", saved "+savedDate);
                    }else{
                        salatBody.removeAllViews();
                        salatBody.addView(tv("Could not load. Check internet.",13,MUTED,1));
                    }
                }
            }});
        }}).start();
    }
    void showSalat(String place,String data,String note){
        salatBody.removeAllViews();
        if(note!=null&&note.length()>0){
            TextView nt=tv(note,11,MUTED,1);
            nt.setSingleLine(true);
            nt.setEllipsize(TextUtils.TruncateAt.END);
            nt.setPadding(dp(1),0,dp(1),dp(3));
            salatBody.addView(nt);
        }
        String nowHm=new SimpleDateFormat("HH:mm",Locale.ENGLISH).format(new Date());
        String[] lines=data.split("\n");
        int nextIdx=-1;
        for(int i=0;i<lines.length;i++){
            String[] parts=lines[i].split(" ");
            if(parts.length>=2&&parts[1].compareTo(nowHm)>0){ nextIdx=i; break; }
        }
        for(int i=0;i<lines.length;i++){
            String[] parts=lines[i].split(" ");
            if(parts.length<2) continue;
            boolean next=i==nextIdx;
            LinearLayout row=new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(1),dp(1),dp(1),dp(1));
            // small waqt icon: sunrise / sun / sun / sunset / moon
            PremiumViews.IconView iv=new PremiumViews.IconView(this);
            if(i==0) iv.setSunrise();
            else if(i==3) iv.setSunset();
            else if(i==4) iv.set(0,0);
            else iv.set(0,1);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(16),dp(16)));
            row.addView(iv);
            TextView name=tv((next?"\u25CF ":"")+parts[0],13,next?Color.WHITE:MUTED,next?3:1);
            name.setPadding(dp(7),0,0,0);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            row.addView(name);
            LinearLayout times=new LinearLayout(this);
            times.setOrientation(LinearLayout.VERTICAL);
            times.setGravity(Gravity.RIGHT);
            TextView st=tv(fmtHm(parts[1]),13,next?Color.WHITE:MUTED,next?3:1);
            st.setGravity(Gravity.RIGHT); times.addView(st);
            if(parts.length>=3){
                TextView en=tv("ends "+fmtHm(parts[2]),12,MUTED,2);
                en.setGravity(Gravity.RIGHT); times.addView(en);
            }
            row.addView(times);
            salatBody.addView(row);
            if(i<lines.length-1) salatBody.addView(menuDivider());
        }
        // One quiet line: living moon + phase by calculation, no API.
        // Same row height as before, text one line at the same 12sp,
        // panel does not grow (see bottom inset in buildMenu).
        salatBody.addView(menuDivider());
        long nowMs=System.currentTimeMillis();
        if(moonView!=null) moonView.stopBreathing();
        LinearLayout moonRow=new LinearLayout(this);
        moonRow.setOrientation(LinearLayout.HORIZONTAL);
        moonRow.setGravity(Gravity.CENTER_VERTICAL);
        moonView=new PremiumViews.MoonView(this);
        moonView.setPhase(WeatherEngine.moonIllumFraction(nowMs),
                          WeatherEngine.moonWaxing(nowMs));
        moonView.setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));
        moonRow.addView(moonView);
        TextView moon=tv(WeatherEngine.moonName(nowMs)
            +" \u00B7 "+WeatherEngine.moonPercent(nowMs)+"%",12,MUTED,1);
        moon.setSingleLine(true);
        moon.setEllipsize(TextUtils.TruncateAt.END);
        // Longest name ("Waning Crescent \u00B7 100%") must stay one line
        // in the 192dp panel: shrink a little only if it ever needs to.
        moon.setAutoSizeTextTypeUniformWithConfiguration(
            10,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams moonLp=new LinearLayout.LayoutParams(
            0,ViewGroup.LayoutParams.WRAP_CONTENT,1);
        moonLp.setMargins(dp(7),0,0,0);
        moon.setLayoutParams(moonLp);
        moonRow.addView(moon);
        salatBody.addView(moonRow);
        if(salatScroll!=null&&salatScroll.getVisibility()==View.VISIBLE)
            moonView.startBreathing();
    }

    // ---------- RainViewer radar page ----------
    // Free, no key. Basemap tiles desaturated to keep the pure
    // black-white look; radar colour is the rain itself (real data).
    // Past ~2 hours animate in a loop (up to 13 frames, 10 min apart),
    // pausing longer on the latest frame. Zoom 5/6/7. Tiles are cached
    // in memory (LRU) and on disk (OSM 30 days, radar frames 3 hours);
    // the frame list is fetched fresh on every open and every frame is
    // labelled with its own time, so old rain is never shown as now.
    static final long TILE_TTL_OSM=30L*24*3600*1000;
    static final long TILE_TTL_RADAR=3L*3600*1000;
    static final long TILE_DISK_CAP=32L*1024*1024;
    static final int TILE_MEM_CAP=24*1024*1024;
    static final java.util.LinkedHashMap<String,Bitmap> TILE_MEM=
        new java.util.LinkedHashMap<String,Bitmap>(64,0.75f,true);
    static final java.util.HashMap<String,Long> TILE_MEM_AT=
        new java.util.HashMap<String,Long>();
    static int tileMemBytes=0;

    class RadarView extends View{
        Bitmap[][] base=new Bitmap[3][3], rain=new Bitmap[3][3];
        Bitmap[][] rainPrev=null; float fade=1f; // crossfade while playing
        double cxFrac=0.5, cyFrac=0.5; // saved place inside centre tile
        String frameLabel=""; int frameIdx=-1, frameCount=0;
        float viewScale=1f, viewOx=0f, viewOy=0f; // pan only; pinch zoom OFF (v4.22)
        double tapGx=-1, tapGy=-1; // tapped point, tile-grid coords
        double nearKm=-1, nearBearing=0; boolean approaching=false;
        double latForRings=23.56; int zoomForRings=7;
        double centreLat=23.56, centreLon=90.53; // v4.23 BD outline/labels projection
        float lastTx=0,lastTy=0,downTx=0,downTy=0; long downAt=0; boolean touchMoved=false;
        RadarView(Context c){ super(c); } // pinch zoom OFF: Zoom 5/6/7 buttons only
        void clampPan(){
            float mx=(viewScale-1f)*getWidth()/2f, my=(viewScale-1f)*getHeight()/2f;
            viewOx=Math.max(-mx,Math.min(mx,viewOx));
            viewOy=Math.max(-my,Math.min(my,viewOy));
        }
        public boolean onTouchEvent(MotionEvent e){
            if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_DOWN){
                lastTx=downTx=e.getX(); lastTy=downTy=e.getY();
                downAt=System.currentTimeMillis(); touchMoved=false;
            }else if(act==MotionEvent.ACTION_MOVE&&e.getPointerCount()==1){
                float dx=e.getX()-lastTx, dy=e.getY()-lastTy;
                if(Math.abs(e.getX()-downTx)>dp(8)||Math.abs(e.getY()-downTy)>dp(8))
                    touchMoved=true;
                if(touchMoved){ viewOx+=dx; viewOy+=dy; clampPan(); invalidate(); }
                lastTx=e.getX(); lastTy=e.getY();
            }else if(act==MotionEvent.ACTION_UP){
                if(!touchMoved&&System.currentTimeMillis()-downAt<350){
                    float mx=(e.getX()-getWidth()/2f-viewOx)/viewScale+getWidth()/2f;
                    float my=(e.getY()-getHeight()/2f-viewOy)/viewScale+getHeight()/2f
                        -(getHeight()-getWidth())/2f;
                    onRadarTap(mx/(getWidth()/3f),my/(getHeight()/3f));
                }
            }
            return true;
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight();
            cv.drawColor(0xFF2A323A); // v4.31 lighter slate backdrop (Gemini pic)
            float tile=w/3f;
            Paint bp=new Paint(Paint.FILTER_BITMAP_FLAG);
            // v4.30 slate basemap matched to Gemini pic: OSM
            // tiles desaturated, then darkened (not inverted)
            // to slate-grey land; the blue-minus-red term pulls
            // water (blue>red) down to dark blue sea while land
            // stays neutral grey, no blue/green tint. Small tile
            // labels end faint like the pic.
            ColorMatrix cm=new ColorMatrix();
            cm.setSaturation(0.35f);
            ColorMatrix slate=new ColorMatrix(new float[]{
                0.85f,0,-0.80f,0,58, 0.35f,0.18f,-0.48f,0,60,
                0.05f,0.05f,0.08f,0,36, 0,0,0,1,0});
            cm.postConcat(slate);
            bp.setColorFilter(new ColorMatrixColorFilter(cm));
            // Rain colours brighter/more saturated than raw tiles.
            Paint rp=new Paint(Paint.FILTER_BITMAP_FLAG);
            ColorMatrix rm=new ColorMatrix();
            rm.setSaturation(1.5f);
            ColorMatrix bright=new ColorMatrix(new float[]{
                1.18f,0,0,0,6, 0,1.18f,0,0,6, 0,0,1.18f,0,6, 0,0,0,1,0});
            rm.postConcat(bright);
            rp.setColorFilter(new ColorMatrixColorFilter(rm));
            RectF dst=new RectF();
            cv.save();
            cv.translate(w/2f+viewOx,h/2f+viewOy+(h-w)/2f);
            cv.scale(viewScale,viewScale);
            cv.translate(-w/2f,-h/2f);
            for(int y=0;y<3;y++)for(int x=0;x<3;x++){
                dst.set(x*tile,y*tile,(x+1)*tile,(y+1)*tile);
                if(base!=null&&base[y][x]!=null) cv.drawBitmap(base[y][x],null,dst,bp);
            }
            // v4.31 no grid lines (Gemini pic has none).
            // Very faint white distance rings (25/50/100 km), so
            // rain colours never clash with them.
            {
                float px0=(float)((1+cxFrac)*tile), py0=(float)((1+cyFrac)*tile);
                double kmpp=WeatherEngine.kmPerPixel(latForRings,zoomForRings);
                float factor=(tile/256f);
                Paint ringP=new Paint(Paint.ANTI_ALIAS_FLAG);
                ringP.setStyle(Paint.Style.STROKE); ringP.setStrokeWidth(hairline());
                ringP.setColor(Color.argb(22,255,255,255)); // v4.31 rings very faint
                Paint gl=new Paint(Paint.ANTI_ALIAS_FLAG);
                gl.setColor(Color.argb(205,255,255,255)); gl.setTextSize(dp(10));
                gl.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                gl.setShadowLayer(dp(2),0,0,Color.BLACK);
                int[] ringKm={25,50,100};
                for(int rk:ringKm){
                    float r=(float)(rk/kmpp*factor);
                    if(r>dp(14)&&r<w){
                        cv.drawCircle(px0,py0,r,ringP);
                        // km labels at split angles so they never
                        // collide with the marker or place labels.
                        if(rk==100) cv.drawText("100 km",px0+r*0.25f,py0-r*0.97f,gl); // north, clear of border
                        if(rk==50) cv.drawText("50 km",px0-r-dp(36),py0+dp(4),gl);
                    }
                }
            }
            // Crossfade only while playing; a paused/scrubbed frame
            // is drawn at fade=1, i.e. the true frame colours.
            if(rainPrev!=null&&fade<1f){
                rp.setAlpha((int)(255*(1f-fade)));
                for(int y=0;y<3;y++)for(int x=0;x<3;x++){
                    dst.set(x*tile,y*tile,(x+1)*tile,(y+1)*tile);
                    if(rainPrev[y][x]!=null) cv.drawBitmap(rainPrev[y][x],null,dst,rp);
                }
            }
            rp.setAlpha((int)(255*Math.min(1f,Math.max(0f,fade))));
            for(int y=0;y<3;y++)for(int x=0;x<3;x++){
                dst.set(x*tile,y*tile,(x+1)*tile,(y+1)*tile);
                if(rain!=null&&rain[y][x]!=null) cv.drawBitmap(rain[y][x],null,dst,rp);
            }
            rp.setAlpha(255);
            float px=(float)((1+cxFrac)*tile), py=(float)((1+cyFrac)*tile);
            // v4.29 detailed real BD border (Natural Earth
            // ne_10m, lightly simplified, jagged shape kept);
            // v4.30 thin white BD border like Gemini pic,
            // accurate shape (east/south-east correct), no fill
            // + large bold white overlay labels with
            // per-label offsets so nothing overlaps the marker.
            // Embedded outline (lon,lat pairs), south-east coast
            // and hill-tracts border given extra points.
            {
                double[][] bd={{92.576,21.978},{92.593,21.887},{92.576,21.734},{92.59,21.496},
{92.639,21.319},{92.634,21.282},{92.571,21.247},{92.525,21.361},
{92.4,21.371},{92.355,21.452},{92.323,21.462},{92.285,21.419},
{92.236,21.417},{92.178,21.3},{92.175,21.176},{92.224,21.093},
{92.265,21.061},{92.261,20.94},{92.333,20.768},{92.319,20.742},
{92.21,20.931},{92.193,20.996},{92.053,21.155},{92.045,21.3},
{91.953,21.442},{91.983,21.489},{92.018,21.493},{91.99,21.562},
{92.036,21.64},{92.029,21.705},{92.001,21.65},{91.984,21.65},
{91.984,21.705},{91.963,21.69},{91.95,21.716},{91.953,21.738},
{91.99,21.76},{91.96,21.764},{91.99,21.795},{91.899,21.789},
{91.95,21.884},{91.916,21.862},{91.855,22.109},{91.854,22.144},
{91.867,22.137},{91.853,22.149},{91.84,22.117},{91.813,22.18},
{91.84,22.247},{91.809,22.306},{91.874,22.336},{91.908,22.425},
{91.888,22.425},{91.877,22.363},{91.791,22.302},{91.826,22.248},
{91.787,22.238},{91.744,22.411},{91.676,22.535},{91.548,22.7},
{91.462,22.762},{91.49,22.905},{91.462,22.833},{91.417,22.8},
{91.415,22.754},{91.346,22.775},{91.367,22.762},{91.36,22.743},
{91.291,22.738},{91.333,22.72},{91.317,22.697},{91.245,22.698},
{91.243,22.72},{91.182,22.726},{91.199,22.699},{91.169,22.685},
{91.253,22.661},{91.264,22.641},{91.242,22.575},{91.203,22.543},
{91.127,22.527},{91.089,22.544},{91.018,22.683},{91.004,22.679},
{91.038,22.589},{90.985,22.574},{90.942,22.586},{90.876,22.683},
{90.836,22.685},{90.795,22.741},{90.717,22.941},{90.629,23.064},
{90.64,23.189},{90.667,23.268},{90.651,23.3},{90.661,23.322},
{90.628,23.322},{90.611,23.342},{90.6,23.45},{90.633,23.487},
{90.715,23.498},{90.716,23.535},{90.706,23.555},{90.678,23.555},
{90.702,23.528},{90.695,23.508},{90.667,23.518},{90.608,23.491},
{90.592,23.562},{90.633,23.597},{90.612,23.606},{90.559,23.59},
{90.547,23.564},{90.476,23.583},{90.498,23.557},{90.577,23.539},
{90.579,23.45},{90.552,23.385},{90.249,23.455},{90.389,23.372},
{90.428,23.326},{90.569,23.295},{90.611,23.231},{90.615,23.195},
{90.594,23.22},{90.599,23.117},{90.572,23.082},{90.554,23.079},
{90.559,23.111},{90.523,23.08},{90.454,23.072},{90.449,23.056},
{90.51,22.918},{90.54,22.897},{90.52,22.88},{90.476,22.884},
{90.436,22.801},{90.408,22.795},{90.42,22.768},{90.373,22.761},
{90.435,22.733},{90.462,22.749},{90.493,22.71},{90.513,22.611},
{90.459,22.579},{90.442,22.494},{90.473,22.576},{90.524,22.583},
{90.56,22.562},{90.607,22.466},{90.586,22.473},{90.586,22.451},
{90.618,22.377},{90.613,22.315},{90.558,22.203},{90.501,22.177},
{90.45,22.081},{90.408,22.086},{90.387,22.103},{90.422,22.199},
{90.411,22.284},{90.394,22.288},{90.391,22.209},{90.413,22.178},
{90.332,22.038},{90.273,21.857},{90.185,21.801},{90.093,21.83},
{90.126,21.932},{90.067,21.853},{90.024,21.862},{90.034,21.944},
{90.086,22.0},{90.106,22.054},{90.164,22.113},{90.216,22.123},
{90.239,22.172},{90.236,22.199},{90.206,22.133},{90.148,22.111},
{90.038,21.987},{89.996,22.0},{90.035,22.06},{90.043,22.131},
{90.078,22.164},{90.053,22.155},{89.983,22.045},{89.983,21.987},
{89.968,21.975},{89.934,21.998},{89.877,22.275},{90.01,22.49},
{89.947,22.44},{89.92,22.392},{89.873,22.419},{89.88,22.342},
{89.839,22.268},{89.871,22.092},{89.846,22.071},{89.797,22.076},
{89.848,22.034},{89.846,21.972},{89.887,21.9},{89.88,21.884},
{89.786,21.829},{89.766,21.847},{89.709,21.83},{89.661,21.849},
{89.647,21.925},{89.619,21.87},{89.701,21.785},{89.668,21.751},
{89.595,21.76},{89.606,21.719},{89.587,21.701},{89.537,21.754},
{89.527,21.813},{89.564,21.884},{89.571,22.031},{89.606,22.113},
{89.567,22.203},{89.606,22.257},{89.626,22.336},{89.549,22.205},
{89.579,22.113},{89.551,21.994},{89.533,21.985},{89.537,22.089},
{89.492,22.188},{89.493,22.274},{89.476,22.295},{89.476,22.103},
{89.494,22.137},{89.518,22.081},{89.509,22.041},{89.489,22.031},
{89.522,21.962},{89.513,21.909},{89.465,21.859},{89.466,21.781},
{89.406,21.717},{89.37,21.743},{89.366,21.829},{89.387,21.901},
{89.352,21.972},{89.356,21.893},{89.301,21.809},{89.284,21.822},
{89.295,21.758},{89.274,21.699},{89.298,21.678},{89.249,21.646},
{89.21,21.654},{89.221,21.709},{89.188,21.812},{89.155,21.787},
{89.105,21.816},{89.078,21.914},{89.091,22.0},{89.057,22.065},
{89.076,22.175},{89.009,22.286},{89.024,22.295},{89.002,22.334},
{88.989,22.397},{89.003,22.428},{88.971,22.528},{88.928,22.548},
{88.956,22.585},{88.908,22.741},{88.937,22.782},{88.945,22.848},
{88.893,22.88},{88.839,22.976},{88.851,23.075},{88.96,23.203},
{88.823,23.238},{88.776,23.222},{88.697,23.252},{88.686,23.293},
{88.77,23.489},{88.757,23.499},{88.719,23.468},{88.609,23.589},
{88.571,23.592},{88.566,23.629},{88.542,23.639},{88.578,23.855},
{88.653,23.87},{88.714,23.925},{88.702,23.995},{88.725,24.038},
{88.674,24.083},{88.678,24.154},{88.746,24.214},{88.738,24.287},
{88.66,24.338},{88.635,24.294},{88.475,24.315},{88.401,24.369},
{88.11,24.501},{88.086,24.537},{88.082,24.6},{88.057,24.634},
{88.022,24.646},{88.053,24.755},{88.077,24.761},{88.088,24.796},
{88.141,24.845},{88.115,24.916},{88.202,24.945},{88.243,24.881},
{88.323,24.875},{88.426,25.051},{88.441,25.19},{88.559,25.171},
{88.634,25.192},{88.784,25.161},{88.817,25.197},{88.924,25.168},
{88.91,25.189},{88.928,25.193},{88.929,25.229},{88.985,25.285},
{88.975,25.303},{88.903,25.303},{88.842,25.333},{88.8,25.396},
{88.815,25.459},{88.772,25.502},{88.742,25.513},{88.743,25.495},
{88.666,25.463},{88.53,25.5},{88.424,25.592},{88.419,25.654},
{88.26,25.789},{88.227,25.804},{88.128,25.775},{88.088,25.831},
{88.074,25.908},{88.151,26.031},{88.14,26.085},{88.164,26.14},
{88.219,26.18},{88.326,26.216},{88.337,26.282},{88.432,26.362},
{88.498,26.353},{88.461,26.454},{88.354,26.485},{88.336,26.448},
{88.315,26.465},{88.385,26.624},{88.411,26.545},{88.656,26.415},
{88.652,26.392},{88.712,26.328},{88.646,26.276},{88.663,26.264},
{88.748,26.293},{88.784,26.28},{88.825,26.227},{88.876,26.277},
{88.975,26.224},{89.019,26.234},{89.04,26.247},{89.004,26.276},
{89.008,26.297},{88.982,26.292},{88.966,26.328},{88.912,26.349},
{88.891,26.386},{88.941,26.439},{89.044,26.381},{89.055,26.347},
{89.103,26.327},{89.095,26.31},{89.069,26.314},{89.069,26.287},
{89.119,26.147},{89.213,26.099},{89.238,26.058},{89.335,25.999},
{89.391,26.015},{89.411,25.993},{89.486,25.999},{89.542,25.96},
{89.559,26.022},{89.611,26.072},{89.567,26.087},{89.604,26.121},
{89.563,26.143},{89.587,26.169},{89.614,26.164},{89.613,26.219},
{89.653,26.223},{89.656,26.161},{89.718,26.146},{89.756,26.032},
{89.789,25.988},{89.814,25.996},{89.829,25.979},{89.792,25.949},
{89.834,25.932},{89.783,25.814},{89.834,25.635},{89.795,25.374},
{89.819,25.285},{89.908,25.297},{90.13,25.212},{90.365,25.15},
{90.623,25.171},{90.708,25.153},{90.754,25.168},{90.822,25.142},
{91.236,25.202},{91.432,25.138},{91.566,25.16},{91.596,25.129},
{91.639,25.124},{91.677,25.153},{91.711,25.145},{91.73,25.167},
{92.034,25.182},{92.116,25.139},{92.173,25.132},{92.234,25.085},
{92.304,25.074},{92.484,24.928},{92.495,24.895},{92.478,24.864},
{92.381,24.837},{92.29,24.891},{92.223,24.891},{92.234,24.778},
{92.164,24.559},{92.111,24.514},{92.108,24.406},{92.063,24.371},
{91.95,24.375},{91.972,24.316},{91.922,24.345},{91.9,24.338},
{91.906,24.261},{91.877,24.158},{91.844,24.155},{91.814,24.183},
{91.807,24.221},{91.733,24.234},{91.733,24.164},{91.704,24.143},
{91.666,24.156},{91.629,24.215},{91.606,24.119},{91.582,24.096},
{91.518,24.085},{91.363,24.1},{91.339,23.995},{91.274,23.988},
{91.216,23.908},{91.228,23.845},{91.205,23.772},{91.132,23.721},
{91.175,23.67},{91.14,23.654},{91.141,23.612},{91.195,23.495},
{91.227,23.469},{91.258,23.374},{91.287,23.356},{91.266,23.329},
{91.314,23.101},{91.371,23.063},{91.356,23.224},{91.372,23.262},
{91.394,23.263},{91.464,23.184},{91.524,22.995},{91.577,22.969},
{91.586,22.944},{91.617,22.978},{91.707,22.995},{91.796,23.089},
{91.744,23.272},{91.818,23.401},{91.905,23.447},{91.941,23.495},
{91.916,23.65},{91.923,23.723},{92.019,23.64},{92.06,23.659},
{92.108,23.718},{92.151,23.732},{92.194,23.648},{92.222,23.708},
{92.259,23.706},{92.253,23.609},{92.301,23.432},{92.349,23.354},
{92.357,23.279},{92.328,23.171},{92.36,22.927},{92.426,22.871},
{92.442,22.763},{92.496,22.696},{92.501,22.561},{92.577,22.169},
{92.576,22.143},{92.537,22.129}};
                double kmppB=WeatherEngine.kmPerPixel(latForRings,zoomForRings);
                float fB=tile/256f;
                Path bdPath=new Path();
                for(int i=0;i<bd.length;i++){
                    float bx=px+(float)((bd[i][0]-centreLon)*111.32
                        *Math.cos(Math.toRadians(centreLat))/kmppB*fB);
                    float by=py-(float)((bd[i][1]-centreLat)*110.57/kmppB*fB);
                    if(i==0) bdPath.moveTo(bx,by); else bdPath.lineTo(bx,by);
                }
                bdPath.close();
                Paint bdLine=new Paint(Paint.ANTI_ALIAS_FLAG);
                bdLine.setStyle(Paint.Style.STROKE);
                bdLine.setStrokeWidth(dp(1));
                bdLine.setStrokeJoin(Paint.Join.ROUND);
                bdLine.setColor(Color.argb(225,255,255,255));
                bdLine.setShadowLayer(dp(1),0,0,Color.argb(160,0,0,0));
                cv.drawPath(bdPath,bdLine);
                // Large clear place labels (tile labels are small).
                // Munshiganj + Dhaka first (never hidden), pic
                // style: labels centred above their dot, Dhaka
                // above Munshiganj, Munshiganj below marker.
                String[] names={"Munshiganj","Dhaka","Chattogram","Khulna",
                    "Rajshahi","Sylhet","Barisal","Rangpur","Cumilla","Mymensingh"};
                double[][] pts={{23.54,90.53},{23.81,90.41},{22.36,91.78},
                    {22.82,89.55},{24.37,88.60},{24.90,91.87},{22.70,90.37},
                    {25.74,89.24},{23.46,91.18},{24.75,90.41}};
                Paint lp=new Paint(Paint.ANTI_ALIAS_FLAG);
                lp.setColor(Color.WHITE); lp.setTextSize(dp(12));
                lp.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                lp.setShadowLayer(dp(2),0,0,Color.BLACK);
                Paint ldot=new Paint(Paint.ANTI_ALIAS_FLAG);
                ldot.setColor(Color.argb(220,255,255,255));
                // v4.31 rect-based label placement: candidate
                // positions per label, first non-overlapping rect
                // wins (checked at phone card size, zooms 5/6/7),
                // so Khulna/Munshiganj can never overlap.
                float[][] rects=new float[names.length+3][4]; int dn=0;
                float r50=(float)(50/kmppB*fB), r100=(float)(100/kmppB*fB);
                rects[dn++]=new float[]{px-r50-dp(38),py-dp(8),px-r50,py+dp(6)};
                rects[dn++]=new float[]{px+r100*0.25f-dp(2),py-r100*0.97f-dp(12),
                    px+r100*0.25f+dp(40),py-r100*0.97f+dp(2)};
                rects[dn++]=new float[]{px-dp(12),py-dp(12),px+dp(12),py+dp(12)};
                for(int i=0;i<names.length;i++){
                    float lx=px+(float)((pts[i][1]-centreLon)*111.32
                        *Math.cos(Math.toRadians(centreLat))/kmppB*fB);
                    float ly=py-(float)((pts[i][0]-centreLat)*110.57/kmppB*fB);
                    if(lx<dp(6)||lx>w-dp(6)||ly<dp(34)||ly>w-dp(10)) continue;
                    float tw=lp.measureText(names[i]);
                    // candidates {tx,ty} pic style first
                    float[][] cand;
                    if(i==0) cand=new float[][]{{lx+dp(14),ly+dp(18)},
                        {lx-tw/2f+dp(10),ly+dp(30)},{lx+dp(14),ly-dp(2)}};
                    else if(i==1) cand=new float[][]{{lx-tw/2f,ly-dp(6)},
                        {lx-tw-dp(8),ly+dp(4)},{lx+dp(8),ly+dp(4)}};
                    else cand=new float[][]{{lx-tw/2f,ly-dp(6)},
                        {lx-tw/2f,ly+dp(16)},{lx+dp(6),ly+dp(4)},
                        {lx-tw-dp(6),ly+dp(4)},{lx-tw/2f,ly+dp(30)},
                        {lx-tw-dp(6),ly+dp(18)},{lx+dp(6),ly+dp(18)}};
                    float bx=0,by=0; boolean placed=false;
                    for(float[] c:cand){
                        float tx=Math.max(dp(4),Math.min(w-tw-dp(4),c[0]));
                        float ty=c[1];
                        if(ty<dp(14)||ty>w-dp(4)) continue;
                        boolean hit=false;
                        for(int j=0;j<dn;j++)
                            if(tx-dp(3)<rects[j][2]&&tx+tw+dp(3)>rects[j][0]
                                &&ty-dp(13)<rects[j][3]&&ty+dp(3)>rects[j][1]) hit=true;
                        if(!hit){ bx=tx; by=ty; placed=true; break; }
                    }
                    if(!placed&&i>=2) continue;
                    if(!placed){ bx=Math.max(dp(4),Math.min(w-tw-dp(4),cand[0][0])); by=cand[0][1]; }
                    rects[dn++]=new float[]{bx,by-dp(12),bx+tw,by+dp(2)};
                    cv.drawCircle(lx,ly,dp(2),ldot);
                    cv.drawText(names[i],bx,by,lp);
                }
                if(zoomForRings<=6){
                    Paint cp=new Paint(Paint.ANTI_ALIAS_FLAG);
                    cp.setColor(Color.argb(220,255,255,255));
                    cp.setTextSize(dp(13));
                    cp.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                    cp.setLetterSpacing(0.35f);
                    cp.setShadowLayer(dp(3),0,0,Color.BLACK);
                    float cx2=px+(float)((90.35-centreLon)*111.32
                        *Math.cos(Math.toRadians(centreLat))/kmppB*fB);
                    float cy2=py-(float)((24.15-centreLat)*110.57/kmppB*fB);
                    String bdName="BANGLADESH";
                    float tw2=cp.measureText(bdName);
                    if(cx2-tw2/2>0&&cx2+tw2/2<w&&cy2>dp(40)&&cy2<w-dp(14))
                        cv.drawText(bdName,cx2-tw2/2,cy2,cp);
                }
            }
            // Direction arrow: rain approaching from its bearing.
            if(approaching&&nearKm>0){
                double br=Math.toRadians(nearBearing);
                float dist=Math.min(dp(120),Math.max(dp(46),
                    (float)(nearKm/WeatherEngine.kmPerPixel(latForRings,zoomForRings)*(tile/256f))));
                float sx=px+(float)(Math.sin(br)*dist), sy=py-(float)(Math.cos(br)*dist);
                float ex=px+(float)(Math.sin(br)*dp(26)), ey=py-(float)(Math.cos(br)*dp(26));
                Paint ar=new Paint(Paint.ANTI_ALIAS_FLAG);
                ar.setColor(Color.argb(225,255,255,255)); ar.setStrokeWidth(dp(2));
                ar.setStrokeCap(Paint.Cap.ROUND);
                cv.drawLine(sx,sy,ex,ey,ar);
                double ang=Math.atan2(ey-sy,ex-sx);
                for(int sgn=-1;sgn<=1;sgn+=2){
                    double ha=ang+sgn*2.6;
                    cv.drawLine(ex,ey,ex+(float)(Math.cos(ha)*dp(10)),
                        ey+(float)(Math.sin(ha)*dp(10)),ar);
                }
            }
            if(tapGx>=0){
                Paint tm=new Paint(Paint.ANTI_ALIAS_FLAG);
                tm.setStyle(Paint.Style.STROKE); tm.setStrokeWidth(dp(2));
                tm.setColor(Color.argb(230,255,255,255));
                cv.drawCircle((float)(tapGx*tile),(float)(tapGy*tile),dp(8),tm);
            }
            // Pulse ring around the saved place (page visible only).
            float phase=(System.currentTimeMillis()%1800)/1800f;
            Paint pulse=new Paint(Paint.ANTI_ALIAS_FLAG);
            pulse.setStyle(Paint.Style.STROKE); pulse.setStrokeWidth(dp(2));
            pulse.setColor(Color.argb((int)(150*(1f-phase)),255,255,255));
            cv.drawCircle(px,py,dp(9)+dp(16)*phase,pulse);
            if(radarScroll!=null&&radarScroll.getVisibility()==View.VISIBLE&&resumed)
                postInvalidateDelayed(60);
            Paint ring=new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(dp(2));
            ring.setColor(Color.WHITE);
            cv.drawCircle(px,py,dp(9),ring);
            Paint dot=new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(Color.WHITE);
            cv.drawCircle(px,py,dp(3),dot);
            cv.restore();
            // Frame time pill, bottom-left (clear of the map's key
            // northern area): exact frame time, never looks like now.
            if(frameLabel.length()>0){
                Paint tp=new Paint(Paint.ANTI_ALIAS_FLAG);
                tp.setColor(Color.WHITE); tp.setTextSize(dp(13));
                tp.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
                tp.setShadowLayer(dp(2),0,0,Color.BLACK);
                float tw=tp.measureText(frameLabel);
                RectF pill=new RectF(dp(10),h-dp(52),dp(10)+tw+dp(22),h-dp(22));
                Paint pp=new Paint(Paint.ANTI_ALIAS_FLAG);
                pp.setColor(Color.argb(220,0,0,0));
                cv.drawRoundRect(pill,dp(13),dp(13),pp);
                pp.setStyle(Paint.Style.STROKE); pp.setStrokeWidth(hairline());
                pp.setColor(Color.argb(80,255,255,255));
                cv.drawRoundRect(pill,dp(13),dp(13),pp);
                cv.drawText(frameLabel,dp(21),h-dp(32),tp);
            }
            // Animation progress segments along the bottom edge.
            if(frameCount>1&&frameIdx>=0){
                float pad=dp(12), gap=dp(3);
                float segW=(w-2*pad-gap*(frameCount-1))/frameCount;
                float y0=h-dp(12);
                Paint sp=new Paint(Paint.ANTI_ALIAS_FLAG);
                for(int i=0;i<frameCount;i++){
                    sp.setColor(i==frameIdx?Color.WHITE:Color.argb(70,255,255,255));
                    float x0=pad+i*(segW+gap);
                    cv.drawRoundRect(new RectF(x0,y0,x0+segW,y0+dp(3)),dp(2),dp(2),sp);
                }
            }
        }
    }
    void onRadarTap(double gx,double gy){
        if(radarView==null||gx<0||gx>=3||gy<0||gy>=3) return;
        radarView.tapGx=gx; radarView.tapGy=gy; radarView.invalidate();
        if(radarStatusTv==null) return;
        String when=radarView.frameLabel.length()>0?" \u00B7 "+radarView.frameLabel:"";
        if(radarSatellite){
            radarStatusTv.setText("Satellite cloud layer at tapped point"+when);
            return;
        }
        boolean rain=false;
        try{
            Bitmap[][] fr=radarFrames!=null&&radarFrameIdx<radarFrames.size()
                ?radarFrames.get(radarFrameIdx):null;
            int tx=(int)gx, ty=(int)gy;
            Bitmap b=fr!=null?fr[ty][tx]:null;
            if(b!=null){
                int bx=(int)((gx-tx)*b.getWidth()), by=(int)((gy-ty)*b.getHeight());
                for(int dy=-3;dy<=3&&!rain;dy++)for(int dx=-3;dx<=3;dx++){
                    int xx=bx+dx, yy=by+dy;
                    if(xx>=0&&yy>=0&&xx<b.getWidth()&&yy<b.getHeight()
                            &&WeatherEngine.isRainPixel(b.getPixel(xx,yy))) rain=true;
                }
            }
        }catch(Exception ignored){}
        radarStatusTv.setText((rain?"Rain detected at tapped point"
            :"Rain not detected on radar at tapped point")+when);
    }
    void refreshRadarPills(){
        for(int i=0;i<3;i++){
            if(radarZoomPills[i]==null) continue;
            boolean sel=(5+i)==radarZoom;
            radarZoomPills[i].setBackground(pillBg(sel));
            radarZoomPills[i].setTextColor(sel?Color.WHITE:SUB);
        }
    }
    void buildRadarPage(){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(18),statusBarH()+dp(10),dp(18),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep();}});
        head.addView(back);
        head.addView(tv("Radar",22,Color.WHITE,3));
        page.addView(head);
        // Remember last view (zoom/speed/satellite); auto setup
        // may still adjust zoom/play on open until user overrides.
        radarZoom=Math.max(5,Math.min(7,pr.getInt("radarZoom",7))); // v4.23 default 7, BD readable
        radarSpeedIdx=Math.max(0,Math.min(2,pr.getInt("radarSpeedIdx",1)));
        radarSatellite=pr.getBoolean("radarSatellite",false);
        LinearLayout zoomRow=new LinearLayout(this);
        radarZoomRow=zoomRow;
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams zlp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        zlp.setMargins(0,dp(10),0,0);
        zoomRow.setLayoutParams(zlp);
        for(int i=0;i<3;i++){
            final int z=5+i;
            TextView pill=modePill("Zoom "+z); pill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); pill.setTextSize(13);
            pill.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    if(z==radarZoom) return;
                    radarZoom=z; radarManualZoom=true;
                    pr.edit().putInt("radarZoom",z).apply();
                    refreshRadarPills(); loadRadar();
                }});
            radarZoomPills[i]=pill;
            zoomRow.addView(pill);
        }
        page.addView(zoomRow);
        refreshRadarPills();
        radarView=new RadarView(this);
        float screenDp=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        int side=dp((int)screenDp-36);
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(side,side);
        rlp.setMargins(0,dp(10),0,dp(8));
        radarView.setLayoutParams(rlp);
        radarView.setBackground(cardBg());
        radarView.setClipToOutline(true);
        page.addView(radarView);
        // Rain legend, shown only when rain is near.
        radarLegendRow=new LinearLayout(this);
        radarLegendRow.setOrientation(LinearLayout.HORIZONTAL);
        radarLegendRow.setGravity(Gravity.CENTER);
        String[] legTxt={"\u25CF Light","\u25CF Moderate","\u25CF Heavy"};
        int[] legCol={0xFF4CAF50,0xFFFFEB3B,0xFFF44336};
        for(int i=0;i<3;i++){
            TextView lt=tv(legTxt[i],13,legCol[i],3);
            lt.setShadowLayer(dp(2),0,0,Color.BLACK);
            lt.setPadding(dp(8),dp(2),dp(8),dp(2));
            radarLegendRow.addView(lt);
        }
        radarLegendRow.setVisibility(View.GONE);
        page.addView(radarLegendRow);
        // Recenter / Satellite / Fullscreen.
        LinearLayout row2=new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        TextView recenterPill=modePill("Recenter"); recenterPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); recenterPill.setTextSize(13);
        recenterPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(radarView!=null){ radarView.viewScale=1f;
                    radarView.viewOx=0; radarView.viewOy=0;
                    radarView.tapGx=-1; radarView.invalidate(); }
            }});
        row2.addView(recenterPill);
        radarSatPill=modePill("Satellite"); radarSatPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); radarSatPill.setTextSize(13);
        radarSatPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                radarSatellite=!radarSatellite;
                pr.edit().putBoolean("radarSatellite",radarSatellite).apply();
                refreshRadarSatPill(); loadRadar();
            }});
        row2.addView(radarSatPill);
        radarFullPill=modePill("Fullscreen"); radarFullPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); radarFullPill.setTextSize(13);
        radarFullPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                radarFullscreen=!radarFullscreen;
                int side2=dp((int)(getResources().getDisplayMetrics().widthPixels
                    /getResources().getDisplayMetrics().density)-36);
                int hgt=radarFullscreen
                    ?(int)(getResources().getDisplayMetrics().heightPixels*0.74f)
                    :side2;
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(side2,hgt);
                lp.setMargins(0,dp(10),0,dp(8));
                radarView.setLayoutParams(lp);
                if(radarZoomRow!=null)
                    radarZoomRow.setVisibility(radarFullscreen?View.GONE:View.VISIBLE);
                radarFullPill.setBackground(pillBg(radarFullscreen));
                radarFullPill.setTextColor(radarFullscreen?Color.WHITE:SUB);
            }});
        row2.addView(radarFullPill);
        page.addView(row2);
        refreshRadarSatPill();
        // Timeline scrub (last ~2h) + play/pause + speed.
        radarSeek=new SeekBar(this);
        radarSeek.setMax(0); radarSeek.setProgress(0);
        radarSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar sb,int prog,boolean fromUser){
                if(!fromUser||radarSeekSync) return;
                radarUserPaused=true; radarManualPlay=true; stopRadarAnim(); refreshRadarPlayPill();
                showRadarFrame(prog);
            }
            public void onStartTrackingTouch(SeekBar sb){}
            public void onStopTrackingTouch(SeekBar sb){}
        });
        page.addView(radarSeek);
        LinearLayout ctlRow=new LinearLayout(this);
        ctlRow.setOrientation(LinearLayout.HORIZONTAL);
        radarPlayPill=modePill("Pause"); radarPlayPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); radarPlayPill.setTextSize(13);
        radarPlayPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                radarManualPlay=true;
                if(radarPlaying){ radarUserPaused=true; stopRadarAnim(); }
                else { radarUserPaused=false; startRadarAnim(); }
                refreshRadarPlayPill();
            }});
        ctlRow.addView(radarPlayPill);
        String[] spd={"0.5x","1x","2x"};
        for(int i=0;i<3;i++){
            final int si=i;
            TextView sp=modePill(spd[i]); sp.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); sp.setTextSize(13);
            sp.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    radarSpeedIdx=si; radarManualPlay=true;
                    pr.edit().putInt("radarSpeedIdx",si).apply();
                    refreshRadarSpeedPills();
                    if(radarPlaying) startRadarAnim();
                }});
            radarSpeedPills[i]=sp;
            ctlRow.addView(sp);
        }
        page.addView(ctlRow);
        refreshRadarSpeedPills();
        radarStatusTv=tv("Loading radar...",14,Color.WHITE,3);
        radarStatusTv.setShadowLayer(dp(2),0,0,Color.BLACK);
        page.addView(radarStatusTv);
        TextView attr=tv("\u00A9 OpenStreetMap \u00B7 RainViewer",11,Color.WHITE,2);
        attr.setPadding(0,dp(2),0,0);
        page.addView(attr);
        radarScroll=new ScrollView(this);
        radarScroll.setBackgroundColor(BLACK);
        radarScroll.setVerticalScrollBarEnabled(false);
        radarScroll.setVisibility(View.GONE);
        radarScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(radarScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    // ---- tile cache: memory LRU + disk with TTL ----
    java.io.File tileDiskFile(String url,String kind){
        try{
            byte[] d=java.security.MessageDigest.getInstance("SHA-256")
                .digest(url.getBytes("UTF-8"));
            StringBuilder sb=new StringBuilder(kind).append('_');
            for(byte b:d) sb.append(String.format(Locale.ENGLISH,"%02x",b));
            java.io.File dir=new java.io.File(getCacheDir(),"radar_tiles");
            if(!dir.exists()) dir.mkdirs();
            return new java.io.File(dir,sb.append(".png").toString());
        }catch(Exception e){ return null; }
    }
    void tileMemPut(String url,Bitmap bmp){
        if(bmp==null) return;
        synchronized(TILE_MEM){
            Bitmap old=TILE_MEM.remove(url);
            if(old!=null) tileMemBytes-=old.getByteCount();
            TILE_MEM.put(url,bmp);
            TILE_MEM_AT.put(url,System.currentTimeMillis());
            tileMemBytes+=bmp.getByteCount();
            while(tileMemBytes>TILE_MEM_CAP&&TILE_MEM.size()>1){
                java.util.Iterator<java.util.Map.Entry<String,Bitmap>> it=
                    TILE_MEM.entrySet().iterator();
                java.util.Map.Entry<String,Bitmap> eldest=it.next();
                tileMemBytes-=eldest.getValue().getByteCount();
                TILE_MEM_AT.remove(eldest.getKey());
                it.remove();
            }
        }
    }
    Bitmap fetchTile(String url,long ttlMs,String kind,boolean staleFallback){
        synchronized(TILE_MEM){
            Bitmap hit=TILE_MEM.get(url);
            Long at=TILE_MEM_AT.get(url);
            if(hit!=null&&!hit.isRecycled()&&at!=null
                    &&WeatherEngine.cacheFresh(at,System.currentTimeMillis(),ttlMs))
                return hit;
        }
        java.io.File f=tileDiskFile(url,kind);
        if(f!=null&&f.exists()
           &&WeatherEngine.cacheFresh(f.lastModified(),System.currentTimeMillis(),ttlMs)){
            Bitmap b=BitmapFactory.decodeFile(f.getAbsolutePath());
            if(b!=null){ tileMemPut(url,b); return b; }
            f.delete(); // corrupt cache entry
        }
        byte[] bytes=null;
        java.net.HttpURLConnection con=null;
        try{
            con=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
            con.setConnectTimeout(6000); con.setReadTimeout(6000);
            con.setRequestProperty("User-Agent","Instaweather/3.41 (personal weather app)");
            if(con.getResponseCode()==200){
                java.io.InputStream in=con.getInputStream();
                java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
                byte[] buf=new byte[8192]; int n;
                long dl=System.currentTimeMillis()+15000;
                while((n=in.read(buf))>0){
                    out.write(buf,0,n);
                    if(out.size()>2*1024*1024
                            ||System.currentTimeMillis()>dl){ out.reset(); break; }
                }
                in.close();
                if(out.size()>0) bytes=out.toByteArray();
            }
        }catch(Exception e){ bytes=null; }
        finally{ if(con!=null) con.disconnect(); }
        if(bytes!=null&&bytes.length>0){
            Bitmap b=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
            if(b!=null){
                if(f!=null){
                    try{
                        java.io.File tmp=new java.io.File(f.getAbsolutePath()+".tmp");
                        java.io.FileOutputStream fos=new java.io.FileOutputStream(tmp);
                        fos.write(bytes); fos.close();
                        if(!tmp.renameTo(f)) tmp.delete();
                    }catch(Exception e){}
                }
                tileMemPut(url,b);
                return b;
            }
        }
        // Network failed: an old basemap tile is still a true map, so
        // it may be shown. Old rain is never substituted this way.
        if(staleFallback&&f!=null&&f.exists()){
            Bitmap b=BitmapFactory.decodeFile(f.getAbsolutePath());
            if(b!=null){ tileMemPut(url,b); return b; }
        }
        return null;
    }
    void pruneTileDisk(){
        try{
            java.io.File dir=new java.io.File(getCacheDir(),"radar_tiles");
            java.io.File[] files=dir.listFiles();
            if(files==null) return;
            long now=System.currentTimeMillis(), total=0;
            java.util.List<java.io.File> keep=new java.util.ArrayList<>();
            for(java.io.File f:files){
                String name=f.getName();
                long ttl=name.startsWith("osm_")?TILE_TTL_OSM:TILE_TTL_RADAR;
                if(name.endsWith(".tmp")||!WeatherEngine.cacheFresh(f.lastModified(),now,ttl)){
                    f.delete();
                }else{ keep.add(f); total+=f.length(); }
            }
            java.util.Collections.sort(keep,new java.util.Comparator<java.io.File>(){
                public int compare(java.io.File a,java.io.File b){
                    return Long.compare(a.lastModified(),b.lastModified()); }});
            for(java.io.File f:keep){
                if(total<=TILE_DISK_CAP) break;
                total-=f.length(); f.delete();
            }
        }catch(Exception e){}
    }
    Bitmap[] fetchTilesParallel(final String[] urls,final long ttlMs,
                                final String kind,final boolean staleFallback){
        final Bitmap[] out=new Bitmap[urls.length];
        java.util.concurrent.ExecutorService pool=
            java.util.concurrent.Executors.newFixedThreadPool(6);
        java.util.List<java.util.concurrent.Future<?>> futs=
            new java.util.ArrayList<>();
        for(int i=0;i<urls.length;i++){
            final int idx=i;
            futs.add(pool.submit(new Runnable(){public void run(){
                out[idx]=fetchTile(urls[idx],ttlMs,kind,staleFallback); }}));
        }
        for(java.util.concurrent.Future<?> fu:futs){
            try{ fu.get(20,java.util.concurrent.TimeUnit.SECONDS); }
            catch(Exception e){ fu.cancel(true); }
        }
        pool.shutdown();
        return out;
    }
    // ---- animation ----
    void refreshRadarSatPill(){
        if(radarSatPill==null) return;
        radarSatPill.setBackground(pillBg(radarSatellite));
        radarSatPill.setTextColor(radarSatellite?Color.WHITE:SUB);
    }
    void refreshRadarPlayPill(){
        if(radarPlayPill!=null) radarPlayPill.setText(radarPlaying?"Pause":"Play");
    }
    void refreshRadarSpeedPills(){
        for(int i=0;i<3;i++){
            if(radarSpeedPills[i]==null) continue;
            boolean sel=i==radarSpeedIdx;
            radarSpeedPills[i].setBackground(pillBg(sel));
            radarSpeedPills[i].setTextColor(sel?Color.WHITE:SUB);
        }
    }
    void stopRadarAnim(){
        radarPlaying=false;
        if(radarStep!=null) radarHandler.removeCallbacks(radarStep);
        if(radarFadeAnim!=null){ radarFadeAnim.cancel(); radarFadeAnim=null; }
        if(radarView!=null){ radarView.fade=1f; radarView.rainPrev=null; radarView.invalidate(); }
        refreshRadarPlayPill();
    }
    String radarTimeLabel(long tMs,boolean latest){
        if(tMs<=0) return latest?"Latest":"";
        return new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date(tMs))
            +(latest?" \u00B7 Latest":"");
    }
    void showRadarFrame(int idx){
        if(radarView==null||radarFrames==null||idx<0||idx>=radarFrames.size()) return;
        if(radarFrames.get(idx)==null) return; // preload not done yet
        boolean animate=radarPlaying&&idx!=radarFrameIdx&&radarView.rain!=null;
        if(animate){
            radarView.rainPrev=radarView.rain; radarView.fade=0f;
            if(radarFadeAnim!=null) radarFadeAnim.cancel();
            radarFadeAnim=ValueAnimator.ofFloat(0f,1f);
            radarFadeAnim.setDuration((long)(280/radarSpeed()));
            radarFadeAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener(){
                public void onAnimationUpdate(ValueAnimator a){
                    if(radarView==null) return;
                    radarView.fade=(Float)a.getAnimatedValue();
                    if(radarView.fade>=1f) radarView.rainPrev=null;
                    radarView.invalidate();
                }});
            radarFadeAnim.start();
        }else{
            if(radarFadeAnim!=null){ radarFadeAnim.cancel(); radarFadeAnim=null; }
            radarView.fade=1f; radarView.rainPrev=null;
        }
        radarFrameIdx=idx;
        radarView.rain=radarFrames.get(idx);
        if(radarSeek!=null){
            radarSeekSync=true;
            radarSeek.setMax(Math.max(0,radarFrames.size()-1));
            radarSeek.setProgress(idx);
            radarSeekSync=false;
        }
        radarView.frameIdx=idx;
        radarView.frameCount=radarFrames.size();
        long t=radarFrameTimes!=null&&idx<radarFrameTimes.length?radarFrameTimes[idx]:0;
        radarView.frameLabel=radarTimeLabel(t,idx==radarFrames.size()-1);
        radarView.invalidate();
    }
    void startRadarAnim(){
        stopRadarAnim();
        if(radarUserPaused) return;
        if(radarFrames==null||radarFrames.size()<2) return;
        if(radarScroll==null||radarScroll.getVisibility()!=View.VISIBLE||!resumed) return;
        radarPlaying=true;
        if(radarStep==null){
            radarStep=new Runnable(){public void run(){
                if(!radarPlaying||radarFrames==null||radarFrames.size()<2) return;
                if(radarScroll==null||radarScroll.getVisibility()!=View.VISIBLE||!resumed){
                    radarPlaying=false; return;
                }
                int next=radarFrameIdx+1;
                if(next>=radarFrames.size()) next=0;
                showRadarFrame(next);
                long delay=(long)(((next==radarFrames.size()-1)?1700:480)/radarSpeed());
                radarHandler.postDelayed(radarStep,delay);
            }};
        }
        refreshRadarPlayPill();
        // Latest frame is on screen first; hold it, then play from oldest.
        radarHandler.postDelayed(radarStep,(long)(1700/radarSpeed()));
    }
    void openRadar(){
        // Auto setup on open; manual override resets each open.
        radarUserPaused=false; radarManualZoom=false;
        radarManualPlay=false; radarAutoZoomDone=false;
        showPanel(radarScroll);
        if(radarScroll!=null&&radarScroll.getVisibility()==View.VISIBLE) loadRadar();
        if(radarRefresh==null){
            radarRefresh=new Runnable(){public void run(){
                if(radarScroll!=null&&radarScroll.getVisibility()==View.VISIBLE&&resumed
                        &&radarFrameTimes!=null&&radarFrameTimes.length>0){
                    long latest=radarFrameTimes[radarFrameTimes.length-1];
                    // New RainViewer frame about every 10 min.
                    if(latest>0&&System.currentTimeMillis()-latest>11*60000L)
                        loadRadar();
                }
                radarHandler.postDelayed(radarRefresh,60000);
            }};
            radarHandler.postDelayed(radarRefresh,60000);
        }
    }
    int frameTileCount(Bitmap[][] frame){
        int n=0;
        if(frame==null) return 0;
        for(int ty=0;ty<3;ty++)for(int tx=0;tx<3;tx++)
            if(frame[ty][tx]!=null) n++;
        return n;
    }
    int countRainPx(Bitmap[][] frame){
        int count=0;
        if(frame==null) return 0;
        for(int ty=0;ty<3;ty++)for(int tx=0;tx<3;tx++){
            Bitmap rb=frame[ty][tx]; if(rb==null) continue;
            int bw=rb.getWidth(), bh=rb.getHeight();
            int[] px=new int[bw*bh];
            rb.getPixels(px,0,bw,0,0,bw,bh);
            for(int i=0;i<px.length;i+=4)
                if(WeatherEngine.isRainPixel(px[i])) count++;
        }
        return count;
    }
    // Nearest detected rain (km, bearing) in one frame, or null.
    double[] nearestRainInFrame(Bitmap[][] frame,double lat,int z,double fx,double fy){
        if(frame==null) return null;
        int step=2, gw=768/step, gh=768/step;
        boolean[] grid=new boolean[gw*gh];
        for(int ty=0;ty<3;ty++)for(int tx=0;tx<3;tx++){
            Bitmap rb=frame[ty][tx];
            if(rb==null) continue;
            int bw=rb.getWidth(), bh=rb.getHeight();
            int[] px=new int[bw*bh];
            rb.getPixels(px,0,bw,0,0,bw,bh);
            for(int py=0;py<bh;py+=step)for(int pxx=0;pxx<bw;pxx+=step){
                if(!WeatherEngine.isRainPixel(px[py*bw+pxx])) continue;
                int gx=(tx*256+pxx*256/bw)/step;
                int gy=(ty*256+py*256/bh)/step;
                if(gx<gw&&gy<gh) grid[gy*gw+gx]=true;
            }
        }
        return WeatherEngine.nearestRain(grid,gw,gh,
            (1+fx)*256/step,(1+fy)*256/step,
            WeatherEngine.kmPerPixel(lat,z)*step);
    }
    void loadRadar(){
        final int gen=++radarGen;
        stopRadarAnim();
        if(radarStatusTv!=null) radarStatusTv.setText("Loading radar...");
        final double lat=pr.getFloat("lat",23.8103f), lon=pr.getFloat("lon",90.4125f);
        final String place=pr.getString("place","");
        final int z=radarZoom;
        final boolean satMode=radarSatellite;
        new Thread(new Runnable(){public void run(){
            try{
                if(!WeatherEngine.ledgerAllowAndCount(
                        MainActivity.this,"rainviewer"))
                    throw new Exception("RainViewer monthly cap reached");
                JSONObject root=new JSONObject(WeatherEngine.httpGet(
                    "https://api.rainviewer.com/public/weather-maps.json"));
                String host=root.optString("host","https://tilecache.rainviewer.com");
                JSONArray past;
                if(satMode){
                    JSONObject satObj=root.optJSONObject("satellite");
                    past=satObj==null?null:satObj.optJSONArray("infrared");
                    if(past==null) throw new Exception("no satellite frames");
                }else past=root.getJSONObject("radar").getJSONArray("past");
                if(past.length()==0) throw new Exception("no frames");
                int count=Math.min(13,past.length());
                final String[] paths=new String[count];
                final long[] times=new long[count];
                for(int i=0;i<count;i++){
                    JSONObject fr=past.getJSONObject(past.length()-count+i);
                    paths[i]=fr.getString("path");
                    times[i]=fr.optLong("time",0)*1000L;
                }
                double xf=WeatherEngine.tileXFrac(lon,z);
                double yf=WeatherEngine.tileYFrac(lat,z);
                int cx=(int)Math.floor(xf), cy=(int)Math.floor(yf);
                final double fx=xf-cx, fy=yf-cy;
                // Basemap + latest frame first, so the newest rain and
                // the nearest-rain answer appear without waiting for
                // the whole 2-hour preload.
                String[] baseUrls=new String[9], latestUrls=new String[9];
                int k=0;
                for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++,k++){
                    baseUrls[k]="https://tile.openstreetmap.org/"
                        +z+"/"+(cx+dx)+"/"+(cy+dy)+".png";
                    latestUrls[k]=host+paths[count-1]+"/256/"+z+"/"
                        +(cx+dx)+"/"+(cy+dy)+(satMode?"/0/0_0.png":"/2/1_1.png");
                }
                Bitmap[] baseFlat=fetchTilesParallel(baseUrls,TILE_TTL_OSM,"osm",true);
                Bitmap[] latestFlat=fetchTilesParallel(latestUrls,TILE_TTL_RADAR,
                    satMode?"sat":"rv",false);
                final Bitmap[][] base=new Bitmap[3][3];
                final Bitmap[][] latest=new Bitmap[3][3];
                int latestMissing=0;
                for(int i=0;i<9;i++){
                    base[i/3][i%3]=baseFlat[i];
                    latest[i/3][i%3]=latestFlat[i];
                    if(latestFlat[i]==null) latestMissing++;
                }
                boolean satelliteLayer=satMode;
                if(latestMissing==9&&!satMode){
                    // v3.84 radar layer fallback: RainViewer satellite
                    // infrared frames from the same free index. Real
                    // cloud data, labelled satellite, never called rain.
                    try{
                        JSONArray sat=root.optJSONObject("satellite")==null?null
                            :root.optJSONObject("satellite").optJSONArray("infrared");
                        if(sat!=null&&sat.length()>0){
                            String sp=sat.optJSONObject(sat.length()-1).optString("path","");
                            if(sp.length()>0){
                                String[] satUrls=new String[9]; int sk=0;
                                for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++,sk++)
                                    satUrls[sk]=host+sp+"/256/"+z+"/"+(cx+dx)+"/"+(cy+dy)+"/0/0_0.png";
                                Bitmap[] satFlat=fetchTilesParallel(satUrls,TILE_TTL_RADAR,"sat",false);
                                int got=0;
                                for(int i=0;i<9;i++){ latest[i/3][i%3]=satFlat[i]; if(satFlat[i]!=null)got++; }
                                if(got>0){ satelliteLayer=true; latestMissing=9-got; }
                            }
                        }
                    }catch(Exception ignored){}
                    if(!satelliteLayer) throw new Exception("rain tiles failed");
                }
                // Nearest detected rain from the latest frame.
                double[] near=satelliteLayer?null
                    :nearestRainInFrame(latest,lat,z,fx,fy);
                final double nearKm=(near==null?-1:near[0]);
                final double nearBearing=(near==null?0:near[1]);
                String nearText;
                if(satMode) nearText="Satellite cloud layer";
                else if(satelliteLayer) nearText="Rain radar unavailable";
                else if(near==null||near[0]>300)
                    nearText="Rain not detected on radar near you";
                else if(near[0]<3) nearText="Rain detected at your location";
                else nearText="Nearest rain detected ~"+Math.round(near[0])+" km "
                    +WeatherEngine.directionName(near[1]);
                String when=times[count-1]>0?new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
                    .format(new Date(times[count-1])):"";
                StringBuilder sb=new StringBuilder(nearText);
                if(when.length()>0) sb.append(" \u00B7 ").append(when);
                if(place.length()>0) sb.append(" \u00B7 ").append(place);
                if(satelliteLayer&&!satMode) sb.append(" \u00B7 satellite cloud layer");
                else if(latestMissing>0) sb.append(" \u00B7 partial data");
                final String st=sb.toString();
                final java.util.List<Bitmap[][]> frames=
                    new java.util.ArrayList<>();
                for(int i=0;i<count;i++) frames.add(null);
                frames.set(count-1,latest);
                runOnUiThread(new Runnable(){public void run(){
                    if(gen!=radarGen||radarView==null) return;
                    radarFrames=frames; radarFrameTimes=times;
                    radarView.base=base;
                    radarView.cxFrac=fx; radarView.cyFrac=fy;
                    radarView.nearKm=nearKm; radarView.nearBearing=nearBearing;
                    radarView.latForRings=lat; radarView.zoomForRings=z;
                    radarView.centreLat=lat; radarView.centreLon=lon;
                    if(radarLegendRow!=null)
                        radarLegendRow.setVisibility(
                            !satMode&&nearKm>=0&&nearKm<=100?View.VISIBLE:View.GONE);
                    showRadarFrame(count-1);
                    if(radarStatusTv!=null) radarStatusTv.setText(st);
                    // Auto zoom by nearest-rain distance, once per
                    // open, never against a manual zoom.
                    if(!satMode&&!radarManualZoom&&!radarAutoZoomDone){
                        radarAutoZoomDone=true;
                        int target=(nearKm<0||nearKm>300)?7:(nearKm>=100?6:7); // v4.23 favour 7; widen only for far rain 100-300km
                        if(target!=radarZoom){
                            radarZoom=target; refreshRadarPills(); loadRadar();
                        }
                    }
                }});
                // Preload the older frames, then start the loop.
                if(count>1){
                    String[] urls=new String[(count-1)*9];
                    int u=0;
                    for(int i=0;i<count-1;i++)
                        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++,u++)
                            urls[u]=host+paths[i]+"/256/"+z+"/"
                                +(cx+dx)+"/"+(cy+dy)+(satMode?"/0/0_0.png":"/2/1_1.png");
                    Bitmap[] flat=fetchTilesParallel(urls,TILE_TTL_RADAR,
                        satMode?"sat":"rv",false);
                    for(int i=0;i<count-1;i++){
                        Bitmap[][] fr=new Bitmap[3][3];
                        int got=0;
                        for(int j=0;j<9;j++){
                            fr[j/3][j%3]=flat[i*9+j];
                            if(fr[j/3][j%3]!=null) got++;
                        }
                        if(got>0) frames.set(i,fr); // all-missing frame dropped
                    }
                    // Compact: drop failed frames, keep time order.
                    final java.util.List<Bitmap[][]> kept=new java.util.ArrayList<>();
                    java.util.List<Long> keptTimes=new java.util.ArrayList<>();
                    for(int i=0;i<count;i++){
                        if(frames.get(i)!=null){
                            kept.add(frames.get(i)); keptTimes.add(times[i]);
                        }
                    }
                    final long[] keptT=new long[keptTimes.size()];
                    for(int i=0;i<keptT.length;i++) keptT[i]=keptTimes.get(i);
                    // Radar trend: rain area oldest vs latest,
                    // ONLY same-layer full frames. Satellite
                    // fallback (cloud, not rain) or any partial
                    // frame (missing tiles = false no-rain)
                    // must never label growing/shrinking.
                    String trendLabel="";
                    try{
                        // v4.24: trend only when rain is actually
                        // detected near (<=300 km); "rain area
                        // growing" beside "not detected" confused.
                        if(kept.size()>=2&&!satelliteLayer
                                &&latestMissing==0
                                &&nearKm>=0&&nearKm<=300){
                            Bitmap[][] oldF=kept.get(0);
                            Bitmap[][] newF=kept.get(kept.size()-1);
                            int oldPx=countRainPx(oldF);
                            int newPx=countRainPx(newF);
                            trendLabel=WeatherEngine.rainTrendLabel(
                                WeatherEngine.rainTrendGuarded(
                                    oldPx,newPx,
                                    frameTileCount(oldF),
                                    frameTileCount(newF),
                                    !satelliteLayer));
                        }
                    }catch(Exception ignored){}
                    // Approximate ETA from nearest-rain closing
                    // speed oldest->latest. Estimate only, labelled.
                    String etaLabel="";
                    try{
                        if(!satelliteLayer&&kept.size()>=2
                                &&nearKm>=3&&nearKm<=300){
                            double[] oldNear=nearestRainInFrame(
                                kept.get(0),lat,z,fx,fy);
                            long dtMs=keptT[keptT.length-1]-keptT[0];
                            if(oldNear!=null&&dtMs>=30*60000L
                                    &&oldNear[0]>nearKm+2){
                                double closing=(oldNear[0]-nearKm)
                                    /(dtMs/3600000.0);
                                if(closing>5&&closing<80){
                                    double etaMin=nearKm/closing*60;
                                    if(etaMin<=180){
                                        long lo=Math.max(5,Math.round(etaMin*0.7));
                                        long hi=Math.max(lo+5,Math.round(etaMin*1.3));
                                        etaLabel="approx. rain ETA "+lo+"-"+hi
                                            +" min (estimate)";
                                    }
                                }
                            }
                        }
                    }catch(Exception ignored){}
                    final boolean approachingFinal=etaLabel.length()>0;
                    final String trendFinal=trendLabel.length()>0
                        &&etaLabel.length()>0?trendLabel+" \u00B7 "+etaLabel
                        :trendLabel+etaLabel;
                    runOnUiThread(new Runnable(){public void run(){
                        if(gen!=radarGen||radarView==null) return;
                        radarFrames=kept; radarFrameTimes=keptT;
                        showRadarFrame(kept.size()-1);
                        if(trendFinal.length()>0&&radarStatusTv!=null)
                            radarStatusTv.setText(radarStatusTv.getText()
                                +" \u00B7 "+trendFinal);
                        radarView.approaching=approachingFinal;
                        // Auto play only when rain is near; manual
                        // Play/Pause/speed/scrub always wins.
                        if(radarManualPlay){
                            if(!radarUserPaused) startRadarAnim();
                        }else if(!satMode&&nearKm>=0&&nearKm<=100){
                            radarSpeedIdx=1; refreshRadarSpeedPills();
                            radarUserPaused=false; startRadarAnim();
                        }else{
                            radarUserPaused=true; stopRadarAnim();
                            showRadarFrame(kept.size()-1);
                        }
                    }});
                }
                pruneTileDisk();
            }catch(Exception e){
                runOnUiThread(new Runnable(){public void run(){
                    if(gen!=radarGen) return;
                    stopRadarAnim();
                    if(radarView!=null&&radarView.frameLabel.contains("Latest")){
                        radarView.frameLabel=radarView.frameLabel
                            .replace(" \u00B7 Latest","");
                        radarView.invalidate();
                    }
                    if(radarStatusTv!=null)
                        radarStatusTv.setText("Radar not answering. Check internet.");
                }});
            }
        }}).start();
    }
    String fmtHm(String hm){
        try{
            return new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
                .format(new SimpleDateFormat("HH:mm",Locale.ENGLISH).parse(hm));
        }catch(Exception e){ return hm; }
    }
    GradientDrawable pillBg(boolean selected){
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            selected?new int[]{Color.argb(92,255,255,255),Color.argb(58,255,255,255)}
                    :new int[]{Color.argb(40,255,255,255),Color.argb(20,255,255,255)});
        g.setCornerRadius(dp(18));
        g.setStroke(hairline(),Color.argb(selected?110:55,255,255,255));
        return g;
    }
    TextView modePill(String text){
        TextView t=tv(text,12,Color.WHITE,2);
        t.setGravity(Gravity.CENTER); t.setSingleLine(true);
        t.setPadding(dp(4),dp(8),dp(4),dp(8));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            0,ViewGroup.LayoutParams.WRAP_CONTENT,1);
        lp.setMargins(dp(3),0,dp(3),0); t.setLayoutParams(lp);
        return t;
    }
    void buildSearch(){
        // Separate full page. ONE full-width Apple-glass search bar:
        // Search place | Route | Departure pills inside it, input and
        // blue location icon (no text) inside it too. Balanced gaps.
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setPadding(dp(12),statusBarH()+dp(10),dp(12),dp(28));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",28,Color.WHITE,1);
        back.setPadding(dp(2),0,dp(12),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){backOneStep();}});
        head.addView(back);
        head.addView(tv("Search / Route",19,Color.WHITE,3));
        page.addView(head);
        LinearLayout bar=new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(glassBg());
        bar.setPadding(dp(8),dp(10),dp(8),dp(10));
        LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0,dp(10),0,0); bar.setLayoutParams(blp);
        page.addView(bar);
        LinearLayout pills=new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        modeSearchTv=modePill("Search place");
        modeRouteTv=modePill("Route");
        departPill=modePill("Departure");
        modeSearchTv.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){setSearchMode(false);}});
        modeRouteTv.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){setSearchMode(true);}});
        departPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){pickDeparture();}});
        departPill.setOnLongClickListener(new View.OnLongClickListener(){
            public boolean onLongClick(View v){
                pr.edit().remove("routeDepartAt").remove("departAlertFor").apply();
                refreshRouteLines(); showPopup("Departure time cleared"); return true;
            }});
        pills.addView(modeSearchTv); pills.addView(modeRouteTv); pills.addView(departPill);
        bar.addView(pills);
        LinearLayout inputRow=new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams irlp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        irlp.setMargins(dp(3),dp(10),dp(3),0); inputRow.setLayoutParams(irlp);
        searchInput=new EditText(this);
        searchInput.setHint("Search place");
        searchInput.setHintTextColor(SUB);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(15);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setPadding(dp(8),dp(8),dp(4),dp(8));
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener(){
            public boolean onEditorAction(TextView v,int actionId,KeyEvent event){
                searchPlace(false); return true;
            }});
        searchInput.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence c,int a,int b,int d){}
            public void onTextChanged(CharSequence c,int a,int b,int d){}
            public void afterTextChanged(Editable e){
                if(liveRunnable!=null) searchHandler.removeCallbacks(liveRunnable);
                final String q=e.toString().trim();
                if(q.length()<3){ ++searchGen; searchResults.removeAllViews(); refreshRecent(); return; }
                liveRunnable=new Runnable(){public void run(){ searchPlace(true); }};
                searchHandler.postDelayed(liveRunnable,250);
            }});
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(
            0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        inputRow.addView(searchInput);
        PremiumViews.TopIconView pinBtn=new PremiumViews.TopIconView(
            this,PremiumViews.TopIconView.PIN);
        pinBtn.setTint(0xFF2F7CFF); // blue location icon, no text
        pinBtn.setContentDescription("Current location");
        pinBtn.setPadding(dp(7),dp(7),dp(7),dp(7));
        pinBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(42),dp(42)));
        pinBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){closePanels();updateLocation();}});
        inputRow.addView(pinBtn);
        bar.addView(inputRow);
        routeInfoTv=tv("",12,MUTED,1);
        routeInfoTv.setPadding(dp(6),dp(10),dp(6),0); routeInfoTv.setSingleLine(true);
        routeInfoTv.setEllipsize(TextUtils.TruncateAt.END);
        page.addView(routeInfoTv);
        searchResults=new LinearLayout(this);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        page.addView(searchResults);
        recentBox=new LinearLayout(this);
        recentBox.setOrientation(LinearLayout.VERTICAL);
        page.addView(recentBox);
        setSearchMode(true);
        refreshRouteLines();
        refreshRecent();
        searchScroll=new ScrollView(this);
        searchScroll.setBackgroundColor(BLACK);
        searchScroll.setVerticalScrollBarEnabled(false);
        searchScroll.setVisibility(View.GONE);
        searchScroll.addView(page,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(searchScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    void saveRecent(String place,double la,double lo){
        try{
            JSONArray old=new JSONArray(pr.getString("recentPlaces","[]"));
            JSONArray out=new JSONArray();
            JSONObject n=new JSONObject(); n.put("name",place); n.put("lat",la); n.put("lon",lo);
            out.put(n);
            for(int i=0;i<old.length()&&out.length()<6;i++){
                JSONObject o=old.optJSONObject(i);
                if(o!=null&&!place.equals(o.optString("name",""))) out.put(o);
            }
            pr.edit().putString("recentPlaces",out.toString()).apply();
        }catch(Exception e){}
    }
    void refreshRecent(){
        if(recentBox==null) return;
        recentBox.removeAllViews();
        try{
            JSONArray arr=new JSONArray(pr.getString("recentPlaces","[]"));
            if(arr.length()==0) return;
            TextView h=tv("Recent",12,SUB,3);
            h.setPadding(dp(6),dp(14),0,dp(4)); recentBox.addView(h);
            for(int i=0;i<arr.length();i++){
                final JSONObject o=arr.optJSONObject(i); if(o==null) continue;
                final String name=o.optString("name","");
                final double la=o.optDouble("lat",999), lo=o.optDouble("lon",999);
                if(name.length()==0||la<-90||la>90||lo<-180||lo>180
                        ||(la==0&&lo==0)) continue;
                LinearLayout row=new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(glassBg());
                row.setPadding(dp(14),dp(10),dp(6),dp(10));
                LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0,dp(4),0,0); row.setLayoutParams(rlp);
                TextView nm=tv(name,14,Color.WHITE,1);
                nm.setSingleLine(true); nm.setEllipsize(TextUtils.TruncateAt.END);
                nm.setLayoutParams(new LinearLayout.LayoutParams(
                    0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
                nm.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){selectPlace(name,la,lo);}});
                row.addView(nm);
                TextView del=tv("\u00D7",17,SUB,1); // small delete icon at the side
                del.setGravity(Gravity.CENTER);
                del.setLayoutParams(new LinearLayout.LayoutParams(dp(34),dp(34)));
                del.setContentDescription("Delete "+name);
                del.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){
                        try{
                            JSONArray cur=new JSONArray(pr.getString("recentPlaces","[]"));
                            JSONArray out=new JSONArray();
                            for(int j=0;j<cur.length();j++){
                                JSONObject x=cur.optJSONObject(j);
                                if(x!=null&&!name.equals(x.optString("name",""))) out.put(x);
                            }
                            pr.edit().putString("recentPlaces",out.toString()).apply();
                        }catch(Exception e){}
                        refreshRecent();
                    }});
                row.addView(del);
                recentBox.addView(row);
            }
        }catch(Exception e){}
    }
    void selectPlace(final String place,final double la,final double lo){
        if(place==null||place.length()==0||la<-90||la>90||lo<-180||lo>180
                ||(la==0&&lo==0)){
            showPopup("Place not found. Try again."); return;
        }
        saveRecent(place,la,lo);
        if(routeMode){
            WeatherEngine.saveRoute(MainActivity.this,la,lo,place);
            closePanels();
            statusTv.setText("Route set to "+place+". Checking route weather...");
            new Thread(new Runnable(){public void run(){
                WeatherEngine.check(MainActivity.this);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUi();
                    statusTv.setText("Route to "+place+" is on. Emergency updates will come first.");
                }});
            }}).start();
            return;
        }
        WeatherEngine.saveManualPlace(MainActivity.this,la,lo,place);
        closePanels();
        statusTv.setText("Place set: "+place+". Loading weather...");
        new Thread(new Runnable(){public void run(){
            WeatherEngine.check(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){
                refreshUi();
                statusTv.setText("Showing weather for "+place+". Pull down to go back to your own place.");
            }});
        }}).start();
    }
    void refreshRouteLines(){
        if(WeatherEngine.routeExpired(pr,System.currentTimeMillis()))
            WeatherEngine.clearRoute(pr);
        if(routeInfoTv!=null){
            String rn=pr.getString("routeName","");
            routeInfoTv.setText(rn.length()>0
                ?"Route: "+pr.getString("place","")+" \u2192 "+rn:"");
            routeInfoTv.setVisibility(rn.length()>0?View.VISIBLE:View.GONE);
        }
        if(departPill!=null){
            long dep=pr.getLong("routeDepartAt",0);
            if(dep>System.currentTimeMillis())
                departPill.setText(new SimpleDateFormat("hh:mm a",Locale.ENGLISH).format(new Date(dep)));
            else departPill.setText("Departure");
        }
    }
    // Departure time: emergency alert before leaving if the route
    // forecast at departure is dangerous. No routine notification.
    void pickDeparture(){
        if(pr.getString("routeName","").length()==0){
            showPopup("Set a route first"); return;
        }
        Calendar c=Calendar.getInstance();
        long cur=pr.getLong("routeDepartAt",0);
        if(cur>System.currentTimeMillis()) c.setTimeInMillis(cur);
        new android.app.TimePickerDialog(this,
            new android.app.TimePickerDialog.OnTimeSetListener(){
                public void onTimeSet(android.widget.TimePicker view,int hour,int minute){
                    Calendar d=Calendar.getInstance();
                    d.set(Calendar.HOUR_OF_DAY,hour);
                    d.set(Calendar.MINUTE,minute);
                    d.set(Calendar.SECOND,0); d.set(Calendar.MILLISECOND,0);
                    if(d.getTimeInMillis()<=System.currentTimeMillis())
                        d.add(Calendar.DAY_OF_YEAR,1);
                    pr.edit().putLong("routeDepartAt",d.getTimeInMillis())
                        .remove("departAlertFor").apply();
                    Outage.journalAdd(MainActivity.this,"route","",0,"",
                        "departure set");
                    PushReceiver.syncAsync(MainActivity.this,true,false);
                    refreshRouteLines();
                    showPopup("Departure set: "+new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
                        .format(d.getTime()));
                    new Thread(new Runnable(){public void run(){
                        WeatherEngine.check(MainActivity.this);
                        runOnUiThread(new Runnable(){public void run(){refreshUi();}});
                    }}).start();
                }},
            c.get(Calendar.HOUR_OF_DAY),c.get(Calendar.MINUTE),false).show();
    }
    void setSearchMode(boolean route){
        routeMode=route;
        if(modeRouteTv!=null){ modeRouteTv.setBackground(pillBg(route));
            modeRouteTv.setTextColor(route?Color.WHITE:SUB); }
        if(modeSearchTv!=null){ modeSearchTv.setBackground(pillBg(!route));
            modeSearchTv.setTextColor(route?SUB:Color.WHITE); }
        if(departPill!=null) departPill.setBackground(pillBg(false));
        if(searchInput!=null) searchInput.setHint(route?"Route destination":"Search place");
    }
    // ---- Place search ----
    // Barikoi Autocomplete first for Bangladesh when a key is saved in
    // Safe: accurate specific places, instant while typing. The free
    // plan is 3000 calls/month, so results are cached per query on the
    // phone and a monthly counter stops Barikoi before the limit.
    // Without a key, or when Barikoi finds nothing, Open-Meteo
    // geocoding answers (Bangladesh first, then global, in parallel).
    // Nominatim live autocomplete was removed: its public policy
    // forbids client autocomplete.
    JSONArray searchCacheGet(String mode,String q){
        synchronized(searchLock){
            try{
                JSONObject all=new JSONObject(pr.getString("searchCache","{}"));
                JSONObject e=all.optJSONObject(mode+":"+q.toLowerCase(Locale.ENGLISH));
                if(e==null) return null;
                JSONArray r=e.optJSONArray("r"); if(r==null) return null;
                long age=System.currentTimeMillis()-e.optLong("t",0);
                long ttl=r.length()>0?30L*24*3600*1000:24L*3600*1000;
                return age>=0&&age<ttl?r:null;
            }catch(Exception ex){ return null; }
        }
    }
    void searchCachePut(String mode,String q,JSONArray results){
        synchronized(searchLock){
            try{
                JSONObject all=new JSONObject(pr.getString("searchCache","{}"));
                JSONObject e=new JSONObject();
                e.put("t",System.currentTimeMillis()); e.put("r",results);
                all.put(mode+":"+q.toLowerCase(Locale.ENGLISH),e);
                while(all.length()>80){
                    String oldest=null; long ot=Long.MAX_VALUE;
                    java.util.Iterator<String> it=all.keys();
                    while(it.hasNext()){ String k=it.next();
                        long t=all.optJSONObject(k)==null?0:all.optJSONObject(k).optLong("t",0);
                        if(t<ot){ ot=t; oldest=k; } }
                    if(oldest==null) break;
                    all.remove(oldest);
                }
                pr.edit().putString("searchCache",all.toString()).apply();
            }catch(Exception ex){}
        }
    }
    double parseCoord(JSONObject o,String k){
        double v=o.optDouble(k,999);
        if(v!=999) return v;
        try{ return Double.parseDouble(o.optString(k,"").trim()); }
        catch(Exception e){ return 999; }
    }
    // Returns results (possibly empty), or null on error / limit guard.
    JSONArray barikoiFetch(String q,String key){
        if(key==null||key.length()<8) return null;
        String month=new SimpleDateFormat("yyyy-MM",Locale.ENGLISH).format(new Date());
        synchronized(searchLock){
            String c=pr.getString("barikoiCalls","");
            int n=0;
            if(c.startsWith(month+":")){
                try{ n=Integer.parseInt(c.substring(8)); }catch(Exception e){}
            }
            if(n>=2900) return null; // stay under the 3000/month free plan
            pr.edit().putString("barikoiCalls",month+":"+(n+1)).commit();
        }
        try{
            String url="https://barikoi.xyz/v2/api/search/autocomplete?api_key="
                +URLEncoder.encode(key,"UTF-8")+"&q="+URLEncoder.encode(q,"UTF-8");
            JSONObject root=new JSONObject(WeatherEngine.httpGet(url));
            int st=root.optInt("status",200);
            if(st>=400) throw new Exception("HTTP "+st);
            JSONArray places=root.optJSONArray("places");
            JSONArray out=new JSONArray();
            if(places!=null) for(int i=0;i<places.length()&&out.length()<8;i++){
                JSONObject o=places.optJSONObject(i); if(o==null) continue;
                String addr=o.optString("address","").trim();
                double la=parseCoord(o,"latitude"), lo=parseCoord(o,"longitude");
                if(addr.length()==0||la<-90||la>90||lo<-180||lo>180||(la==0&&lo==0)) continue;
                String city=o.optString("city","").trim();
                String first=addr.split(",")[0].trim();
                String place=first+(city.length()>0&&!first.equalsIgnoreCase(city)
                    ?", "+city:"");
                JSONObject r=new JSONObject();
                r.put("display_name",addr); r.put("place_name",place);
                r.put("lat",la); r.put("lon",lo);
                out.put(r);
            }
            pr.edit().putString("barikoiStatus","ok").putLong("barikoiStatusAt",System.currentTimeMillis()).apply();
            return out;
        }catch(Exception e){
            String m=e.getMessage()==null?"":e.getMessage();
            String st=(m.contains("401")||m.contains("403"))?"401"
                :(m.contains("429")?"429":"err");
            pr.edit().putString("barikoiStatus",st).putLong("barikoiStatusAt",System.currentTimeMillis()).apply();
            return null;
        }
    }
    // Google Places Autocomplete (New) with the Demo Key. Predictions
    // carry no coordinates, so results keep place_id and the tap
    // fetches Place Details for lat/lon. Daily guard 45/API plus
    // shared monthly ledger cap; null on error/limit so
    // Barikoi/Open-Meteo take over.
    JSONArray googleFetch(String q,String key){
        if(key==null||key.length()<8) return null;
        if(!WeatherEngine.googleAllowAndCount(this,pr,"googlePlacesCalls")){
            pr.edit().putString("googleStatus","cap").putLong("googleStatusAt",System.currentTimeMillis()).apply();
            return null; // capped: Barikoi/Open-Meteo search takes over
        }
        try{
            if(googleSession==null)
                googleSession=java.util.UUID.randomUUID().toString();
            JSONObject body=new JSONObject();
            body.put("input",q);
            body.put("sessionToken",googleSession);
            body.put("regionCode","bd");
            body.put("languageCode","en");
            JSONObject bias=new JSONObject();
            JSONObject circle=new JSONObject();
            JSONObject center=new JSONObject();
            center.put("latitude",(double)pr.getFloat("lat",23.8103f));
            center.put("longitude",(double)pr.getFloat("lon",90.4125f));
            circle.put("center",center); circle.put("radius",50000.0);
            bias.put("circle",circle);
            body.put("locationBias",bias);
            String resp=WeatherEngine.httpGooglePlaces(
                "https://places.googleapis.com/v1/places:autocomplete",
                body.toString(),key,
                "suggestions.placePrediction.placeId,"
                +"suggestions.placePrediction.text,"
                +"suggestions.placePrediction.structuredFormat");
            JSONArray sugg=new JSONObject(resp).optJSONArray("suggestions");
            JSONArray out=new JSONArray();
            if(sugg!=null) for(int i=0;i<sugg.length()&&out.length()<8;i++){
                JSONObject s=sugg.optJSONObject(i); if(s==null) continue;
                JSONObject pp=s.optJSONObject("placePrediction");
                if(pp==null) continue;
                String pid=pp.optString("placeId","");
                JSONObject text=pp.optJSONObject("text");
                String disp=text!=null?text.optString("text","").trim():"";
                if(pid.length()==0||disp.length()==0) continue;
                String place=disp.split(",")[0].trim();
                JSONObject sf=pp.optJSONObject("structuredFormat");
                if(sf!=null){
                    JSONObject mt=sf.optJSONObject("mainText");
                    if(mt!=null&&mt.optString("text","").trim().length()>0)
                        place=mt.optString("text","").trim();
                    JSONObject st2=sf.optJSONObject("secondaryText");
                    String sec=st2!=null?st2.optString("text","").trim():"";
                    if(sec.length()>0){
                        String city=sec.split(",")[0].trim();
                        if(city.length()>0&&!place.equalsIgnoreCase(city))
                            place=place+", "+city;
                    }
                }
                JSONObject r=new JSONObject();
                r.put("display_name",disp); r.put("place_name",place);
                r.put("place_id",pid); r.put("lat",999); r.put("lon",999);
                out.put(r);
            }
            if(!"ok".equals(pr.getString("googleStatus","")))
                pr.edit().putString("googleStatus","ok").putLong("googleStatusAt",System.currentTimeMillis()).apply();
            return out;
        }catch(Exception e){
            String m=e.getMessage()==null?"":e.getMessage();
            if(m.contains("400")||m.contains("401")||m.contains("403"))
                pr.edit().putString("googleStatus","403").putLong("googleStatusAt",System.currentTimeMillis()).apply();
            else if(m.contains("429"))
                pr.edit().putString("googleStatus","429").putLong("googleStatusAt",System.currentTimeMillis()).apply();
            return null;
        }
    }
    // Tap on a Google prediction: one Place Details call for the
    // coordinates, then the normal selectPlace flow. Failure keeps
    // the current place and says so; nothing silently changes.
    void googleSelect(final String place,final String placeId){
        final String key=SecretStore.get(pr,"googleDemoKey");
        showPopup("Loading place...");
        new Thread(new Runnable(){public void run(){
            double la=999, lo=999; String name=place;
            try{
                if(key.length()>=8
                        &&WeatherEngine.googleAllowAndCount(MainActivity.this,pr,"googlePlacesCalls")){
                    String url="https://places.googleapis.com/v1/places/"
                        +URLEncoder.encode(placeId,"UTF-8")
                        +(googleSession!=null?"?sessionToken="
                            +URLEncoder.encode(googleSession,"UTF-8"):"");
                    JSONObject root=new JSONObject(WeatherEngine.httpGooglePlaces(
                        url,null,key,"id,displayName,formattedAddress,location"));
                    JSONObject loc=root.optJSONObject("location");
                    if(loc!=null){
                        la=loc.optDouble("latitude",999);
                        lo=loc.optDouble("longitude",999);
                    }
                    JSONObject dn=root.optJSONObject("displayName");
                    if(dn!=null&&dn.optString("text","").trim().length()>0)
                        name=dn.optString("text","").trim();
                }
            }catch(Exception e){}
            googleSession=null; // session ends at selection
            final double fla=la, flo=lo; final String fname=name;
            runOnUiThread(new Runnable(){public void run(){
                if(fla>=-90&&fla<=90&&flo>=-180&&flo<=180&&!(fla==0&&flo==0))
                    selectPlace(fname,fla,flo);
                else showPopup("Google place failed. Check internet and try again");
            }});
        }}).start();
    }
    // Null on network/parse error, empty array when truly no match.
    JSONArray openMeteoFetch(String url){
        try{
            // Each geocoding search is an Open-Meteo call (the
            // BD + global pair counts as two).
            if(!WeatherEngine.ledgerAllowAndCount(this,"openmeteo"))
                return null;
            JSONObject root=new JSONObject(WeatherEngine.httpGet(url));
            JSONArray arr=root.optJSONArray("results");
            JSONArray out=new JSONArray();
            if(arr!=null) for(int i=0;i<arr.length();i++){
                JSONObject o=arr.optJSONObject(i); if(o==null) continue;
                String name=o.optString("name","");
                double la=o.optDouble("latitude",999), lo=o.optDouble("longitude",999);
                if(name.length()==0||la<-90||la>90||lo<-180||lo>180) continue;
                String admin=o.optString("admin2",o.optString("admin1",""));
                String country=o.optString("country","");
                String disp=name+(admin.length()>0?", "+admin:"")
                    +(country.length()>0?", "+country:"");
                String place=name+(admin.length()>0?", "+admin
                    :(country.length()>0?", "+country:""));
                JSONObject r=new JSONObject();
                r.put("display_name",disp); r.put("place_name",place);
                r.put("lat",la); r.put("lon",lo);
                out.put(r);
            }
            return out;
        }catch(Exception e){ return null; }
    }
    boolean openMeteoPartial=false;
    JSONArray openMeteoSearch(final String q){
        String enc;
        try{ enc=URLEncoder.encode(q,"UTF-8"); }catch(Exception e){ return null; }
        final String[] urls={
            "https://geocoding-api.open-meteo.com/v1/search?name="+enc+"&count=8&language=en&countryCode=BD",
            "https://geocoding-api.open-meteo.com/v1/search?name="+enc+"&count=8&language=en"};
        final JSONArray[] parts=new JSONArray[2];
        Thread[] ts=new Thread[2];
        for(int i=0;i<2;i++){
            final int idx=i;
            ts[i]=new Thread(new Runnable(){public void run(){
                parts[idx]=openMeteoFetch(urls[idx]); }});
            ts[i].start();
        }
        long deadline=System.currentTimeMillis()+5000;
        for(int i=0;i<2;i++){
            long wait=deadline-System.currentTimeMillis();
            if(wait>0){ try{ ts[i].join(wait); }catch(Exception e){} }
        }
        openMeteoPartial=(parts[0]==null||parts[1]==null);
        if(parts[0]==null&&parts[1]==null) return null;
        JSONArray out=new JSONArray();
        java.util.HashSet<String> seen=new java.util.HashSet<>();
        for(int i=0;i<2;i++){
            if(parts[i]==null) continue;
            for(int j=0;j<parts[i].length()&&out.length()<8;j++){
                JSONObject o=parts[i].optJSONObject(j); if(o==null) continue;
                String k=o.optString("place_name","").toLowerCase(Locale.ENGLISH)
                    +"|"+Math.round(o.optDouble("lat",0)*100)
                    +"|"+Math.round(o.optDouble("lon",0)*100);
                if(seen.add(k)) out.put(o);
            }
        }
        return out;
    }
    void showSearchResults(JSONArray results,boolean live){
        searchResults.removeAllViews();
        if(results==null||results.length()==0){
            if(!live) searchResults.addView(tv(
                "No place found. Check the name and internet.",14,MUTED,1));
            return;
        }
        for(int i=0;i<results.length();i++){
            final JSONObject o=results.optJSONObject(i); if(o==null) continue;
            final String display=o.optString("display_name","");
            final double la=o.optDouble("lat",999), lo=o.optDouble("lon",999);
            final String pid=o.optString("place_id","");
            if(display.length()==0) continue;
            if(pid.length()==0&&(la<-90||la>90||lo<-180||lo>180||(la==0&&lo==0))) continue;
            String pn=o.optString("place_name","");
            if(pn.length()==0){
                String[] pp=display.split(",");
                pn=pp.length>=2?pp[0].trim()+", "+pp[1].trim():display;
            }
            final String place=pn;
            Button b=btn(display);
            b.setTextSize(13);
            b.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);
            b.setPadding(dp(14),dp(6),dp(14),dp(6));
            b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
            b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
                if(pid.length()>0) googleSelect(place,pid);
                else selectPlace(place,la,lo);
            }});
            searchResults.addView(b);
        }
    }
    void searchPlace(final boolean live){
        final String q=searchInput.getText().toString().trim();
        if(q.length()==0){ if(!live) showPopup("Type a place name first"); return; }
        final String key=SecretStore.get(pr,"barikoiKey");
        final String gkey=SecretStore.get(pr,"googleDemoKey");
        final boolean useGoogle=gkey.length()>=8&&q.length()>=3
            &&!"403".equals(pr.getString("googleStatus",""))
            &&!"429".equals(pr.getString("googleStatus",""));
        final boolean useBarikoi=key.length()>=8&&q.length()>=3
            &&!"401".equals(pr.getString("barikoiStatus",""));
        final String mode=useGoogle?"g":(useBarikoi?"b":"o");
        JSONArray cached=searchCacheGet(mode,q);
        if(cached!=null){ ++searchGen; showSearchResults(cached,live); return; }
        final int gen=++searchGen;
        searchResults.removeAllViews();
        if(!live) searchResults.addView(tv("Searching...",14,MUTED,1));
        new Thread(new Runnable(){public void run(){
            JSONArray results=null;
            boolean barikoiAnswered=false, googleAnswered=false;
            if(useGoogle){
                results=googleFetch(q,gkey);
                if(results!=null&&results.length()>0) googleAnswered=true;
                else if(results!=null){
                    // True no-match: cache empty (24h TTL in cacheGet)
                    // so typing pauses do not burn Places quota.
                    searchCachePut("g",q,results);
                    results=null;
                }
            }
            if(results==null&&useBarikoi){
                results=barikoiFetch(q,key);
                if(results!=null&&results.length()>0) barikoiAnswered=true;
                else results=null;
            }
            if(results==null){
                results=openMeteoSearch(q);
                if(results!=null&&!openMeteoPartial){
                    searchCachePut("o",q,results);
                    // Barikoi truly found nothing: remember under its mode
                    // too, so foreign queries do not burn free calls.
                    if(useBarikoi&&"ok".equals(pr.getString("barikoiStatus","")))
                        searchCachePut("b",q,results);
                }
            }else if(googleAnswered){
                searchCachePut("g",q,results);
            }else if(barikoiAnswered){
                searchCachePut("b",q,results);
            }
            final JSONArray fres=results;
            runOnUiThread(new Runnable(){public void run(){
                if(gen!=searchGen) return; // newer search wins
                showSearchResults(fres,live);
            }});
        }}).start();
    }
    void openAppInfo(){
        try{
            Intent i=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:"+getPackageName()));
            startActivity(i);
        }catch(Exception e){}
    }
    void requestPerms(){
        List<String> need=new ArrayList<>();
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if(Build.VERSION.SDK_INT>=33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!need.isEmpty()) requestPermissions(need.toArray(new String[0]),101);
    }
    public void onRequestPermissionsResult(int code,String[] perms,int[] results){
        super.onRequestPermissionsResult(code,perms,results);
        if(code!=101) return;
        boolean locGranted=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
            ||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;
        if(locGranted&&pendingLocAfterPerm){
            pendingLocAfterPerm=false;
            updateLocation();
        }else if(!locGranted&&pendingLocAfterPerm){
            pendingLocAfterPerm=false;
            showPopup("Location permission is off. Turn it on in Settings");
        }
    }

    // ---------- detail cards ----------
    LinearLayout detailCard(String title,String big,String sub,boolean compact){
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBg());
        c.setPadding(dp(compact?9:14),dp(12),dp(compact?9:14),dp(12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            0,ViewGroup.LayoutParams.WRAP_CONTENT,1);
        lp.setMargins(dp(3),dp(3),dp(3),dp(3));
        c.setLayoutParams(lp);
        TextView lab=label(title);
        if(compact){ lab.setTextSize(10); lab.setLetterSpacing(0.01f); }
        lab.setSingleLine(true); lab.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(lab);
        int size=compact?(big.length()>=7?16:big.length()==6?18:big.length()>=4?20:22):26;
        TextView b=tv(big,size,Color.WHITE,3);
        b.setPadding(0,dp(4),0,dp(2));
        b.setSingleLine(true); b.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(b);
        if(sub!=null&&sub.length()>0){
            TextView s=tv(sub,compact?11:13,compact?SUB:MUTED,1);
            if(compact){ s.setSingleLine(true); s.setEllipsize(TextUtils.TruncateAt.END); }
            c.addView(s);
        }
        return c;
    }
    LinearLayout rowOf(View a,View b){
        LinearLayout r=new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.addView(a); if(b!=null) r.addView(b);
        return r;
    }

    void refreshUi(){
        refreshUpdateBtn();
        if(rainbowStatusTv!=null) rainbowStatusTv.setText(rainbowStatusText());
        String uiStr=pr.getString("uiData","");
        int dn=1;
        try{ if(uiStr.length()>0) dn=currentIsDay(new JSONObject(uiStr)); }catch(Exception e){}
        int hash=(uiStr+"|"+pr.getBoolean("offline",false)
            +"|age"+(uiFetchedAt()>0?(System.currentTimeMillis()-uiFetchedAt())/60000L:0)
            +"|"+pr.getString("place","")+"|dn"+dn
            +"|h"+(System.currentTimeMillis()/3600000L)).hashCode();
        if(hash==lastUiHash&&content.getChildCount()>0) return;
        lastUiHash=hash;
        content.removeAllViews();
        ringView=null; heroIcon=null;
        JSONObject ui=null;
        try{ String s=pr.getString("uiData",null); if(s!=null) ui=new JSONObject(s); }
        catch(Exception e){}
        String place=pr.getString("place","Dhaka");
        if(place.matches(".*[\\u0980-\\u09FF].*")) place="Dhaka";
        if(ui==null){
            addAddress(place);
            boolean noLoc=!pr.contains("lat");
            TextView t=tv(noLoc?"Turn Location ON, then pull down to refresh."
                :"Loading weather. Check your internet if this stays.",15,MUTED,1);
            t.setGravity(Gravity.CENTER); t.setPadding(dp(20),dp(30),dp(20),dp(30));
            content.addView(t);
            animateIn();
            return;
        }
        int code=ui.optInt("code",1), isDay=currentIsDay(ui);
        double temp=ui.optDouble("temp",0), feels=ui.optDouble("feels",temp);
        JSONArray daily=ui.optJSONArray("daily");
        int ti=todayIndex(daily);
        JSONObject today=ti>=0?daily.optJSONObject(ti):null;

        // Address pure white above the ring (v19). No card behind the graph.
        String uiPlace=ui.optString("place",place);
        if(uiPlace.matches(".*[\u0980-\u09FF].*")) uiPlace=place;
        addAddress(uiPlace);
        long fetchedAtMs=ui.optLong("fetchedAt",0);
        String staleLabel=fetchedAtMs>0?WeatherEngine.staleAgeLabel(
            System.currentTimeMillis()-fetchedAtMs):null;
        if(pr.getBoolean("offline",false)||staleLabel!=null){
            String pillText=pr.getBoolean("offline",false)
                ?(staleLabel!=null?"Offline \u00B7 "+staleLabel:"Offline")
                :staleLabel;
            TextView off=tv(pillText,12,MUTED,2);
            off.setGravity(Gravity.CENTER);
            off.setPadding(dp(12),dp(3),dp(12),dp(3));
            GradientDrawable og=new GradientDrawable();
            og.setColor(0xFF161616); og.setCornerRadius(dp(12));
            og.setStroke(hairline(),Color.argb(70,255,255,255));
            off.setBackground(og);
            LinearLayout.LayoutParams olp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.gravity=Gravity.CENTER_HORIZONTAL; olp.setMargins(0,dp(2),0,dp(4));
            off.setLayoutParams(olp);
            content.addView(off);
        }
        content.addView(ringSection(ui,code,isDay,temp));

        // 24-hour forecast
        JSONArray hourly=ui.optJSONArray("hourly");
        if(hourly!=null&&hourly.length()>0) content.addView(hourlyCard(hourly,daily));

        // Multi-day forecast
        if(daily!=null&&daily.length()>0) content.addView(dailyCard(daily,isDay));

        // AQI / UV / Wind / Humidity row
        double uv=ui.optDouble("uv",-1);
        if(uv<0&&today!=null) uv=today.optDouble("uvMax",-1);
        int aqi=ui.optInt("aqi",-1);
        String aqiAge=aqi>=0?aqiAgeText(ui.optLong("aqiAt",0)):"";
        float screenDp2=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        View cAqi=detailCard("AQI",aqi>=0?String.valueOf(aqi):"--",aqi>=0?aqiShort(aqi)+(aqiAge.length()>0?" \u00B7 "+aqiAge:""):"No data",true);
        View cUv=detailCard("UV",uv>=0?String.valueOf(Math.round(uv)):"--",uv>=0?uvLevel(uv):"No data",true);
        View cWind=detailCard("Wind",Math.round(ui.optDouble("wind",0))+" km/h",
            windDir(ui.optDouble("windDir",0)),true);
        View cHum=detailCard("Humidity",Math.round(ui.optDouble("humidity",0))+"%",
            "Relative",true);
        if(screenDp2<340){
            LinearLayout r1=new LinearLayout(this); r1.setOrientation(LinearLayout.HORIZONTAL);
            r1.addView(cAqi); r1.addView(cUv); content.addView(r1);
            LinearLayout r2=new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL);
            r2.addView(cWind); r2.addView(cHum); content.addView(r2);
        }else{
            LinearLayout top4=new LinearLayout(this);
            top4.setOrientation(LinearLayout.HORIZONTAL);
            top4.addView(cAqi); top4.addView(cUv); top4.addView(cWind); top4.addView(cHum);
            content.addView(top4);
        }

        // Pressure wide card with gauge (v19), then Visibility/Rain, Dew/Gusts.
        // Real data only, no suggestion text.
        double vis=ui.optDouble("visibility",-1);
        double pressure=ui.optDouble("pressure",0);
        double rainToday=today!=null?today.optDouble("rainSum",0):0;
        content.addView(pressureCard(pressure));
        content.addView(rowOf(
            detailCard("Visibility",vis>=0?String.format(Locale.ENGLISH,"%.1f km",vis/1000.0):"--","",false),
            detailCard("Precipitation",String.format(Locale.ENGLISH,"%.1f mm",rainToday),
                shortCond(code)+" \u00B7 Next 2h "+ui.optInt("rainProb",0)+"%",false)));
        content.addView(rowOf(
            detailCard("Dew Point",ui.has("dew")?Math.round(ui.optDouble("dew",0))+"\u00B0":"--","",false),
            detailCard("Wind Gusts",Math.round(ui.optDouble("gust",0))+" km/h",
                "Current gusts",false)));

        // Sunrise / sunset arc
        if(today!=null) content.addView(sunCard(daily,isDay));

        animateIn();
        if(ringView!=null){ if(!ringSwept){ ringSwept=true; ringView.sweepIn(); } ringView.startRotation(); }
        startFloat();
    }
    void animateIn(){
        if(!firstBuild) return;
        firstBuild=false;
        for(int i=0;i<content.getChildCount();i++){
            View v=content.getChildAt(i);
            v.setAlpha(0f); v.setTranslationY(dp(22));
            v.animate().alpha(1f).translationY(0)
                .setStartDelay(i*55L).setDuration(430)
                .setInterpolator(new DecelerateInterpolator()).start();
        }
    }
    View pressureCard(double pressure){
        LinearLayout c=card();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left=new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        left.addView(label("Pressure"));
        TextView big=tv(pressure>0?Math.round(pressure)+" hPa":"--",26,Color.WHITE,3);
        big.setPadding(0,dp(4),0,0);
        left.addView(big);
        c.addView(left);
        LinearLayout right=new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        PremiumViews.GaugeView gauge=new PremiumViews.GaugeView(this);
        gauge.setPressure(pressure); // arc = position in 980-1040 hPa
        gauge.setLayoutParams(new LinearLayout.LayoutParams(dp(76),dp(42)));
        right.addView(gauge);
        LinearLayout scale=new LinearLayout(this);
        scale.setOrientation(LinearLayout.HORIZONTAL);
        TextView sLo=tv("980",10,SUB,1);
        sLo.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView sHi=tv("1040",10,SUB,1); sHi.setGravity(Gravity.RIGHT);
        sHi.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        scale.addView(sLo); scale.addView(sHi);
        right.addView(scale);
        c.addView(right);
        return c;
    }
    void addAddress(String place){
        LinearLayout placeRow=new LinearLayout(this);
        placeRow.setOrientation(LinearLayout.HORIZONTAL);
        placeRow.setGravity(Gravity.CENTER);
        placeRow.setPadding(dp(8),dp(30),dp(8),dp(6));
        PremiumViews.TopIconView pin=new PremiumViews.TopIconView(this,PremiumViews.TopIconView.PIN);
        LinearLayout.LayoutParams pinLp=new LinearLayout.LayoutParams(dp(20),dp(20));
        pinLp.setMargins(0,0,dp(6),0); // normal white pin 20dp, 6dp gap to text
        pin.setLayoutParams(pinLp);
        placeRow.addView(pin);
        int ps=place.length()>26?17:place.length()>19?19:21;
        TextView placeTv=tv(place,ps,Color.WHITE,3); // pure white, clear
        placeTv.setSingleLine(true);
        placeTv.setEllipsize(TextUtils.TruncateAt.END);
        placeTv.setGravity(Gravity.CENTER_VERTICAL);
        float sd=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        placeTv.setMaxWidth(dp((int)sd-64));
        placeTv.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        placeRow.addView(placeTv);
        content.addView(placeRow);
    }
    View ringSection(JSONObject ui,int code,int isDay,double temp){
        // No card behind the graph: pure AMOLED black (v19).
        LinearLayout sec=new LinearLayout(this);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setBackgroundColor(BLACK);
        sec.setPadding(dp(6),dp(8),dp(6),dp(10));
        float screenDp=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        int ringDp=(int)Math.max(196,Math.min(244,screenDp*0.60f));
        FrameLayout ringBox=new FrameLayout(this);
        ringBox.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(ringDp+8)));
        ringView=new PremiumViews.MinuteRingView(this);
        JSONArray buckets=ui.optJSONArray("rainBuckets");
        double[] vals=new double[4];
        if(buckets!=null) for(int i=0;i<Math.min(4,buckets.length());i++)
            vals[i]=buckets.optDouble(i,0);
        ringView.setBuckets(vals);
        // Emergency = storm, heavy rain code, gust >=40, or sudden temp
        // jump next hour. Only changed graph ticks turn premium red.
        boolean emerg=ui.optBoolean("emergency",false)||code>=95||code==65||code==82||ui.optDouble("gust",0)>=40;
        JSONArray hr=ui.optJSONArray("hourly");
        if(hr!=null&&hr.length()>1){
            JSONObject h0=hr.optJSONObject(0), h1=hr.optJSONObject(1);
            if(h0!=null&&h1!=null){
                if(h1.optInt("code",0)>=95) emerg=true;
                if(Math.abs(h1.optDouble("temp",temp)-h0.optDouble("temp",temp))>=3) emerg=true;
            }
        }
        emergBase=emerg;
        emerg=emerg||EmergencyTest.graphEmergency(this);
        ringView.setEmergency(emerg);
        FrameLayout.LayoutParams rlp=new FrameLayout.LayoutParams(dp(ringDp),dp(ringDp));
        rlp.gravity=Gravity.CENTER;
        ringBox.addView(ringView,rlp);

        LinearLayout center=new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout iconTemp=new LinearLayout(this);
        iconTemp.setOrientation(LinearLayout.HORIZONTAL);
        iconTemp.setGravity(Gravity.CENTER_VERTICAL);
        heroIcon=new PremiumViews.IconView(this);
        heroIcon.set(code,isDay);
        heroIcon.setLayoutParams(new LinearLayout.LayoutParams(dp(56),dp(56))); // ring icon 56dp
        iconTemp.addView(heroIcon);
        TextView bigTemp=tv(Math.round(temp)+"\u00B0",46,Color.WHITE,2);
        bigTemp.setPadding(dp(6),0,0,0);
        iconTemp.addView(bigTemp);
        center.addView(iconTemp);
        TextView detail=tv("H "+Math.round(ui.optDouble("tmax",temp))+"\u00B0  L "
            +Math.round(ui.optDouble("tmin",temp))+"\u00B0   "+shortCond(code),15,0xFFE8E8E8,1);
        detail.setGravity(Gravity.CENTER);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        detail.setMaxWidth(dp(ringDp-24));
        center.addView(detail);
        FrameLayout.LayoutParams clp=new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity=Gravity.CENTER;
        ringBox.addView(center,clp);
        sec.addView(ringBox);

        // Situation pill (CLEAR / RAIN / STORM / FOG / SNOW) + monochrome legend
        LinearLayout legend=new LinearLayout(this);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setGravity(Gravity.CENTER);
        legend.setPadding(0,dp(6),0,dp(2));
        double maxBucket=0; for(double v:vals) maxBucket=Math.max(maxBucket,v);
        // Live status pill: real current condition (Cloudy stays Cloudy
        // even when no rain is coming).
        emergPillNormal=code>=95?"STORM":shortCond(code).toUpperCase(Locale.ENGLISH);
        String situation=emerg?"EMERGENCY":emergPillNormal;
        TextView pill=tv(situation,12,emerg?0xFFFF453A:Color.WHITE,3);
        emergPillTv=pill;
        pill.setLetterSpacing(0.08f);
        GradientDrawable pg=new GradientDrawable();
        pg.setColor(BLACK); pg.setCornerRadius(dp(999));
        pg.setStroke(hairline(),emerg?0xFFFF453A:Color.argb(200,255,255,255));
        pill.setBackground(pg);
        pill.setPadding(dp(12),dp(5),dp(12),dp(5));
        legend.addView(pill);
        // Legend bars only: brighter = heavier rain next 60 min.
        String[] cols={"#3A3A3A","#8A8A8A","#C4C4C4","#E8E8E8","#FFFFFF"};
        boolean firstBar=true;
        for(String col:cols){
            View p=new View(this);
            p.setBackground(solid(col,5));
            LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(dp(20),dp(9));
            plp.setMargins(dp(firstBar?12:5),0,0,0); firstBar=false;
            p.setLayoutParams(plp);
            legend.addView(p);
        }
        sec.addView(legend);
        return sec;
    }
    LinearLayout forecastCol(String top,String bottom,boolean boldBottom){
        LinearLayout col=new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView t=tv(top,12,MUTED,1);
        t.setGravity(Gravity.CENTER); t.setSingleLine(true);
        col.addView(t);
        return col;
    }
    View hourlyCard(JSONArray hourly,JSONArray daily){
        LinearLayout c=card();
        TextView title=tv("24-hour forecast",20,Color.WHITE,3);
        c.addView(title);
        HorizontalScrollView hs=new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout strip=new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(0,dp(10),0,dp(2));
        // sunrise + sunset inside the next-24h window, inserted in time order
        long nowMs=System.currentTimeMillis();
        java.util.List<long[]> sunEvents=new java.util.ArrayList<>(); // {ms, 1=set 0=rise}
        java.util.List<String> sunIsos=new java.util.ArrayList<>();
        if(daily!=null) for(int i=0;i<Math.min(3,daily.length());i++){
            JSONObject d=daily.optJSONObject(i); if(d==null) continue;
            long rise=parseIso(d.optString("sunrise",""));
            long set=parseIso(d.optString("sunset",""));
            if(rise>nowMs-3600*1000L&&rise<nowMs+24*3600*1000L){
                sunEvents.add(new long[]{rise,0}); sunIsos.add(d.optString("sunrise",""));
            }
            if(set>nowMs-3600*1000L&&set<nowMs+24*3600*1000L){
                sunEvents.add(new long[]{set,1}); sunIsos.add(d.optString("sunset",""));
            }
        }
        // sort events by time (insertion order may interleave across days)
        for(int a=0;a<sunEvents.size();a++) for(int b=a+1;b<sunEvents.size();b++)
            if(sunEvents.get(b)[0]<sunEvents.get(a)[0]){
                long[] t=sunEvents.get(a); sunEvents.set(a,sunEvents.get(b)); sunEvents.set(b,t);
                String ti=sunIsos.get(a); sunIsos.set(a,sunIsos.get(b)); sunIsos.set(b,ti);
            }
        int sunIdx=0;
        for(int i=0;i<hourly.length();i++){
            JSONObject o=hourly.optJSONObject(i); if(o==null) continue;
            long hourMs=parseIso(o.optString("time",""));
            while(sunIdx<sunEvents.size()&&hourMs>sunEvents.get(sunIdx)[0]){
                strip.addView(sunEventCol(sunIsos.get(sunIdx),sunEvents.get(sunIdx)[1]==1));
                sunIdx++;
            }
            LinearLayout col=forecastCol(fmtTime(o.optString("time","")),null,false);
            col.setLayoutParams(new LinearLayout.LayoutParams(dp(60),ViewGroup.LayoutParams.WRAP_CONTENT));
            PremiumViews.IconView iv=new PremiumViews.IconView(this);
            // Current hour: real day/night now. Other hours: middle of the
            // hour vs sunrise/sunset (17:00 column, sunset 17:15 = moon).
            long probe=(hourMs<=nowMs&&nowMs<hourMs+3600*1000L)
                ?nowMs:hourMs+30*60*1000L;
            iv.set(o.optInt("code",1),isDayAt(probe,daily,o.optInt("isDay",1)));
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(28),dp(28))); // hourly icon 28dp
            col.addView(iv);
            TextView tt=tv(Math.round(o.optDouble("temp",0))+"\u00B0",16,Color.WHITE,3);
            tt.setGravity(Gravity.CENTER);
            col.addView(tt);
            strip.addView(col);
        }
        while(sunIdx<sunEvents.size()){
            strip.addView(sunEventCol(sunIsos.get(sunIdx),sunEvents.get(sunIdx)[1]==1));
            sunIdx++;
        }
        hs.addView(strip);
        c.addView(hs);
        return c;
    }
    View sunEventCol(String iso,boolean isSunset){
        LinearLayout col=forecastCol(fmtTime(iso),null,false);
        col.setLayoutParams(new LinearLayout.LayoutParams(dp(60),ViewGroup.LayoutParams.WRAP_CONTENT));
        PremiumViews.IconView iv=new PremiumViews.IconView(this);
        if(isSunset) iv.setSunset(); else iv.setSunrise();
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(28),dp(28))); // sun event icon 28dp
        col.addView(iv);
        TextView tt=tv(isSunset?"Sunset":"Sunrise",15,Color.WHITE,3);
        tt.setGravity(Gravity.CENTER);
        col.addView(tt);
        return col;
    }
    View dailyCard(JSONArray daily,int todayIsDay){
        LinearLayout c=card();
        c.addView(tv("Multi-day forecast",20,Color.WHITE,3));
        HorizontalScrollView hs=new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout strip=new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(0,dp(10),0,dp(2));
        // exactly 5 columns visible (v7), rest scroll
        float screenDp=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        int colW=Math.max(dp(56),dp((int)((screenDp-28-32)/5)));
        double wMin=Double.MAX_VALUE,wMax=-Double.MAX_VALUE;
        for(int i=0;i<daily.length();i++){
            JSONObject o=daily.optJSONObject(i); if(o==null) continue;
            wMin=Math.min(wMin,o.optDouble("min",0));
            wMax=Math.max(wMax,o.optDouble("max",0));
        }
        for(int i=0;i<daily.length();i++){
            JSONObject o=daily.optJSONObject(i); if(o==null) continue;
            LinearLayout col=new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(colW,ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView day=tv(dayLabel(o.optString("date",""),i),i==1?12:15,Color.WHITE,3);
            day.setGravity(Gravity.CENTER); day.setSingleLine(true);
            day.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(day);
            TextView date=tv(dateLabel(o.optString("date","")),12,MUTED,1);
            date.setGravity(Gravity.CENTER);
            col.addView(date);
            PremiumViews.IconView iv=new PremiumViews.IconView(this);
            // Today follows the real day/night now; future days are daytime.
            iv.set(o.optInt("code",1),
                new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH)
                    .format(new Date()).equals(o.optString("date",""))
                    ?todayIsDay:1);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(28),dp(28))); // daily icon 28dp
            col.addView(iv);
            String dc=shortCond(o.optInt("code",1));
            if(dc.equals("Partly Cloudy"))dc="Partly";
            if(dc.equals("Mostly Clear"))dc="Clear";
            if(dc.equals("Thunderstorm"))dc="Storm";
            if(dc.equals("Freezing Rain"))dc="Frz. Rain";
            TextView cond=tv(dc,12,MUTED,1);
            cond.setGravity(Gravity.CENTER); cond.setSingleLine(true);
            cond.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(cond);
            PremiumViews.RangeBarView bar=new PremiumViews.RangeBarView(this);
            bar.set(o.optDouble("min",0),o.optDouble("max",0),wMin,wMax);
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(dp(44),dp(7));
            blp.setMargins(0,dp(5),0,dp(4));
            bar.setLayoutParams(blp);
            col.addView(bar);
            LinearLayout loHi=new LinearLayout(this);
            loHi.setOrientation(LinearLayout.HORIZONTAL);
            loHi.setGravity(Gravity.CENTER);
            TextView lo=tv(Math.round(o.optDouble("min",0))+"\u00B0",13,SUB,1);
            loHi.addView(lo);
            TextView hi=tv("  "+Math.round(o.optDouble("max",0))+"\u00B0",14,Color.WHITE,3);
            loHi.addView(hi);
            col.addView(loHi);
            strip.addView(col);
        }
        hs.addView(strip);
        c.addView(hs);
        return c;
    }
    int todayIndex(JSONArray daily){
        if(daily==null) return -1;
        String today=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH)
            .format(new Date());
        for(int i=0;i<daily.length();i++){
            JSONObject o=daily.optJSONObject(i);
            if(o!=null&&today.equals(o.optString("date",""))) return i;
        }
        return -1; // stale cached daily: no entry is really today
    }
    View sunCard(JSONArray daily,int isDay){
        // Next sun event, truthfully: before sunrise -> today's sunrise;
        // daytime -> today's sunset; after sunset -> TOMORROW's sunrise
        // (never today's past sunrise). Arc = progress through the
        // current day (sun) or night (moon) period.
        int ti=todayIndex(daily);
        JSONObject today=ti>=0?daily.optJSONObject(ti):null;
        JSONObject tomorrow=ti>=0&&daily.length()>ti+1?daily.optJSONObject(ti+1):null;
        if(today==null) return new View(this);
        String riseIso=today.optString("sunrise",""), setIso=today.optString("sunset","");
        long rise=parseIso(riseIso), set=parseIso(setIso), now=System.currentTimeMillis();
        String title, bigIso; float frac; boolean day;
        if(now<rise){
            title="Sunrise"; bigIso=riseIso; day=false;
            long prevSet=set-24*3600*1000L;
            frac=rise>prevSet?(float)(now-prevSet)/(float)(rise-prevSet):0f;
        }else if(now<set){
            title="Sunset"; bigIso=setIso; day=true;
            frac=set>rise?(float)(now-rise)/(float)(set-rise):0f;
        }else{
            title="Sunrise"; day=false;
            String tRiseIso=tomorrow!=null?tomorrow.optString("sunrise",""):"";
            long tRise=parseIso(tRiseIso);
            bigIso=tRiseIso.length()>0?tRiseIso:riseIso;
            frac=tRise>set?(float)(now-set)/(float)(tRise-set):0f;
        }
        LinearLayout c=card();
        c.addView(label(title));
        TextView big=tv(fmtTime(bigIso),30,Color.WHITE,0);
        big.setPadding(0,dp(4),0,dp(2));
        c.addView(big);
        PremiumViews.SunArcView arc=new PremiumViews.SunArcView(this);
        arc.set(frac,day);
        arc.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(96)));
        c.addView(arc);
        LinearLayout times=new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        TextView a=tv("Sunrise "+fmtTime(riseIso),13,MUTED,1);
        a.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        times.addView(a);
        TextView b=tv("Sunset "+fmtTime(setIso),13,MUTED,1);
        b.setGravity(Gravity.RIGHT);
        b.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        times.addView(b);
        c.addView(times);
        return c;
    }
    void runCheck(){
        statusTv.setText("Checking...");
        new Thread(new Runnable(){public void run(){
            final String r=WeatherEngine.check(MainActivity.this);
            Scheduler.schedule(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){
                refreshUi();
                if("alert".equals(r)){ statusTv.setText("Sudden change detected. Alert sent."); showPopup("Sudden change - alert sent"); }
                else if("ok".equals(r)){ statusTv.setText("Check done. No sudden change, so no notification was sent."); showPopup("No sudden change"); }
                else if("noloc".equals(r)){ statusTv.setText("Location not set yet."); showPopup("Please turn your location on"); }
                else { statusTv.setText("Internet problem. Showing the last data."); showPopup("Offline - showing last data"); }
            }});
        }}).start();
    }
    void updateLocation(){ updateLocation(null); }
    void updateLocation(final Runnable onDone){
        if(locating){ if(onDone!=null) onDone.run(); return; }
        boolean fine=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
        boolean coarse=checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;
        if(!fine&&!coarse){
            pendingLocAfterPerm=true;
            requestPerms();
            showPopup("Please allow location permission");
            if(onDone!=null) onDone.run();
            return;
        }
        final LocationManager lm=(LocationManager)getSystemService(LOCATION_SERVICE);
        boolean gps=false,net=false;
        try{gps=fine&&lm.isProviderEnabled(LocationManager.GPS_PROVIDER);}catch(Exception e){}
        try{net=lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);}catch(Exception e){}
        if(!gps&&!net){
            showPopup("Please turn your location on");
            statusTv.setText("");
            if(onDone!=null) onDone.run();
            return;
        }
        locating=true;
        statusTv.setText("Finding your location...");
        final Location[] best=new Location[1];
        final boolean[] done=new boolean[1];
        final Handler handler=new Handler(Looper.getMainLooper());
        String[] provs={LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER};
        for(String prov:provs){
            try{
                if(LocationManager.GPS_PROVIDER.equals(prov)&&!fine) continue;
                Location l=lm.getLastKnownLocation(prov);
                if(l!=null && System.currentTimeMillis()-l.getTime()>=0
                   && System.currentTimeMillis()-l.getTime()<5*60*1000
                   && l.hasAccuracy() && l.getAccuracy()<=500
                   && (best[0]==null||l.getAccuracy()<best[0].getAccuracy())) best[0]=l;
            }catch(Exception e){}
        }
        final LocationListener[] lisBox=new LocationListener[1];
        final Runnable finish=new Runnable(){public void run(){
            if(done[0]) return; done[0]=true; locating=false;
            try{lm.removeUpdates(lisBox[0]);}catch(Exception e){}
            if(listener==lisBox[0]) listener=null;
            final Location loc=best[0];
            if(loc==null||!loc.hasAccuracy()||loc.getAccuracy()>1000){
                statusTv.setText("");
                showPopup("Location not found. Try outside.");
                if(onDone!=null) onDone.run();
                return;
            }
            new Thread(new Runnable(){public void run(){
                WeatherEngine.saveLocation(MainActivity.this,loc);
                WeatherEngine.check(MainActivity.this);
                runOnUiThread(new Runnable(){public void run(){
                    lastUiHash=0; refreshUi();
                    if(onDone!=null) onDone.run();
                }});
                WeatherEngine.updatePlaceName(MainActivity.this,loc.getLatitude(),loc.getLongitude());
                runOnUiThread(new Runnable(){public void run(){
                    lastUiHash=0; refreshUi();
                    statusTv.setText("Main location set: "+pr.getString("place",""));
                }});
            }}).start();
        }};
        lisBox[0]=new LocationListener(){
            public void onLocationChanged(Location loc){
                if(loc==null||!loc.hasAccuracy()) return;
                // Fresh fix beats a stale accurate one.
                if(best[0]==null||loc.getAccuracy()<best[0].getAccuracy()
                   ||(System.currentTimeMillis()-best[0].getTime()>2*60*1000&&loc.getAccuracy()<=500))
                    best[0]=loc;
                if(loc.getAccuracy()<=500){ handler.removeCallbacks(finish); finish.run(); }
            }
            public void onStatusChanged(String p,int st,Bundle e){}
            public void onProviderEnabled(String p){}
            public void onProviderDisabled(String p){
                // One provider off must not cancel the other.
                boolean other=false;
                try{
                    other=(lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                            &&!LocationManager.GPS_PROVIDER.equals(p))
                        ||(lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                            &&!LocationManager.NETWORK_PROVIDER.equals(p));
                }catch(Exception e){}
                if(best[0]==null&&!other){
                    handler.removeCallbacks(finish); finish.run();
                }
            }
        };
        listener=lisBox[0];
        boolean any=false;
        if(net){ try{ lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER,1000,0,lisBox[0],Looper.getMainLooper()); any=true; }catch(Exception e){} }
        if(gps){ try{ lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000,0,lisBox[0],Looper.getMainLooper()); any=true; }catch(Exception e){} }
        if(!any&&best[0]==null){
            locating=false;
            try{lm.removeUpdates(lisBox[0]);}catch(Exception e){}
            statusTv.setText("");
            showPopup("Location not found. Try again.");
            if(onDone!=null) onDone.run();
            return;
        }
        if(best[0]!=null&&best[0].getAccuracy()<=200) finish.run();
        else handler.postDelayed(finish,3500);
    }
}
