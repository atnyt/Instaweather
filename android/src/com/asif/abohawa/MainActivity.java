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
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import org.json.*;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.*;

// Instaweather v2.0 - pure AMOLED black UI (approved v7 design).
public class MainActivity extends Activity{
    static final int BLACK=0xFF000000;
    static final int CARD=0xFF0A0A0C;
    static final int LABEL=0xFFA7C5EE;   // light blue labels (v7)
    static final int MUTED=0xFFB9C6D6;
    static final int SUB=0xFF9AA7B8;

    SharedPreferences pr;
    LinearLayout root, content;
    TextView statusTv;
    Button updateBtn;
    LocationListener listener;
    boolean setupOpen=false;
    FrameLayout frame;
    LinearLayout menuPanel;
    View menuScrim;
    ScrollView menuScroll, searchScroll;
    LinearLayout searchResults;
    EditText searchInput;
    PremiumViews.MinuteRingView ringView;
    PremiumViews.IconView heroIcon;
    ObjectAnimator floatAnim;
    boolean firstBuild=true, ringSwept=false, resumed=false;

    int dp(int v){ return (int)(v*getResources().getDisplayMetrics().density+0.5f); }
    int hairline(){ return Math.max(1,Math.round(getResources().getDisplayMetrics().density*0.8f)); }
    GradientDrawable cardBg(){
        GradientDrawable g=new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(24));
        g.setStroke(hairline(),Color.argb(31,255,255,255)); // rgba white 0.12
        return g;
    }
    GradientDrawable solid(String color,int radius){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.parseColor(color)); g.setCornerRadius(dp(radius));
        return g;
    }
    GradientDrawable darkBtnBg(){
        GradientDrawable g=new GradientDrawable();
        g.setColor(0xFF141418); g.setCornerRadius(dp(16));
        g.setStroke(hairline(),Color.argb(38,255,255,255));
        return g;
    }
    // weight: 0 light, 1 normal, 2 medium, 3 bold
    TextView tv(String text,int size,int color,int weight){
        TextView t=new TextView(this);
        t.setText(text); t.setTextSize(size); t.setTextColor(color);
        String fam=weight==0?"sans-serif-light":weight==2?"sans-serif-medium":"sans-serif";
        t.setTypeface(Typeface.create(fam,weight==3?Typeface.BOLD:Typeface.NORMAL));
        t.setLineSpacing(dp(2),1.0f);
        t.setShadowLayer(3,0,1,Color.argb(70,0,0,0));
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
    String dayLabel(String date,int i){
        if(i==0) return "Today";
        if(i==1) return "Tomorrow";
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

    protected void onCreate(Bundle saved){
        super.onCreate(saved);
        pr=getSharedPreferences(WeatherEngine.PREFS,MODE_PRIVATE);
        WeatherEngine.ensureChannel(this);
        requestPerms();
        Scheduler.schedule(this);

        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BLACK));
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);
        frame=new FrameLayout(this);
        frame.setBackgroundColor(BLACK);

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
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
        setContentView(frame);
        buildMenu();
        buildSearch();

        refreshUi();
        if(!pr.contains("locAccuracy"))
            statusTv.setText("Your saved location may be wrong. Turn Location ON and tap \"Update Location\".");
        new Thread(new Runnable(){public void run(){
            WeatherEngine.maybeAutoUpdateLocation(MainActivity.this);
            WeatherEngine.check(MainActivity.this);
            UpdateManager.check(MainActivity.this,true);
            runOnUiThread(new Runnable(){public void run(){refreshUi();}});
        }}).start();
    }
    protected void onResume(){
        super.onResume(); resumed=true; startFloat();
    }
    protected void onPause(){
        super.onPause(); resumed=false;
        if(floatAnim!=null){ floatAnim.cancel(); floatAnim=null; }
        if(ringView!=null) ringView.cancelAnim();
        for(int i=0;i<content.getChildCount();i++) content.getChildAt(i).animate().cancel();
    }
    void startFloat(){
        if(!resumed||heroIcon==null) return;
        if(floatAnim!=null) floatAnim.cancel();
        floatAnim=ObjectAnimator.ofFloat(heroIcon,"translationY",-dp(4),dp(4));
        floatAnim.setDuration(2400);
        floatAnim.setRepeatCount(ValueAnimator.INFINITE);
        floatAnim.setRepeatMode(ValueAnimator.REVERSE);
        floatAnim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        floatAnim.start();
    }

    // Top bar: clean white icons, no circle/blur behind (v7).
    View topIcon(int type,String desc,View.OnClickListener click){
        PremiumViews.TopIconView v=new PremiumViews.TopIconView(this,type);
        v.setContentDescription(desc);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));
        v.setPadding(dp(11),dp(11),dp(11),dp(11));
        v.setOnClickListener(click);
        return v;
    }
    void buildTopBar(){
        LinearLayout bar=new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(48)));
        bar.addView(topIcon(PremiumViews.TopIconView.MENU,"Menu",
            new View.OnClickListener(){public void onClick(View v){toggleMenu();}}));
        View spacer=new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0,1,1));
        bar.addView(spacer);
        bar.addView(topIcon(PremiumViews.TopIconView.SEARCH,"Search place",
            new View.OnClickListener(){public void onClick(View v){toggleSearch();}}));
        bar.addView(topIcon(PremiumViews.TopIconView.DOTS,"Options",
            new View.OnClickListener(){public void onClick(View v){toggleMenu();}}));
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
        g.setColor(0xFF101018); g.setCornerRadius(dp(18));
        g.setStroke(hairline(),0xFF7B1FA2);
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
                    public void run(){statusTv.setText(msg);}}); }
            });
        }});
        root.addView(updateBtn);
    }
    void refreshUpdateBtn(){
        if(updateBtn==null) return;
        if(UpdateManager.hasPending(this)){
            updateBtn.setText("Update available v"+pr.getString("pendingName","")+" - Tap to update");
            updateBtn.setVisibility(View.VISIBLE);
        }else updateBtn.setVisibility(View.GONE);
    }

    // ---------- panels (4-dot / menu / search) ----------
    void closePanels(){
        if(menuScroll!=null) menuScroll.setVisibility(View.GONE);
        if(searchScroll!=null) searchScroll.setVisibility(View.GONE);
        if(menuScrim!=null) menuScrim.setVisibility(View.GONE);
    }
    void showPanel(ScrollView panel){
        boolean show=panel.getVisibility()!=View.VISIBLE;
        closePanels();
        if(show){
            panel.setVisibility(View.VISIBLE);
            menuScrim.setVisibility(View.VISIBLE);
            panel.setAlpha(0f); panel.setTranslationY(-dp(10));
            panel.animate().alpha(1f).translationY(0).setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
        }
    }
    void toggleMenu(){ showPanel(menuScroll); }
    void toggleSearch(){ showPanel(searchScroll); }
    ScrollView panelShell(LinearLayout panel,int widthDp){
        ScrollView sv=new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(cardBg());
        panel.setPadding(dp(16),dp(14),dp(16),dp(16));
        sv.addView(panel);
        sv.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(
            dp(widthDp),ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity=Gravity.TOP|Gravity.RIGHT;
        lp.setMargins(dp(14),statusBarH()+dp(56),dp(14),dp(20));
        frame.addView(sv,lp);
        return sv;
    }
    void buildMenu(){
        menuScrim=new View(this);
        menuScrim.setBackgroundColor(Color.argb(170,0,0,0));
        menuScrim.setVisibility(View.GONE);
        menuScrim.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){closePanels();}});
        frame.addView(menuScrim,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));

        menuPanel=new LinearLayout(this);
        menuPanel.addView(tv("Instaweather",20,Color.WHITE,3));
        menuPanel.addView(tv("Version "+UpdateManager.installedName(this),13,SUB,1));
        menuScroll=panelShell(menuPanel,304);

        Button locBtn=btn("Update Location");
        locBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){closePanels();updateLocation();}});
        menuPanel.addView(locBtn);

        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button checkBtn=btn("Check Now");
        checkBtn.setLayoutParams(new LinearLayout.LayoutParams(0,dp(52),1));
        checkBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){closePanels();runCheck();}});
        row.addView(checkBtn);
        View gap=new View(this); gap.setLayoutParams(new LinearLayout.LayoutParams(dp(10),1));
        row.addView(gap);
        Button testBtn=btn("Test Alert");
        testBtn.setLayoutParams(new LinearLayout.LayoutParams(0,dp(52),1));
        testBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            WeatherEngine.notifyAlert(MainActivity.this,"Test Alert",
                "This is a test. Sudden weather changes will arrive exactly like this, with sound and popup.",9001);
            statusTv.setText("Test notification sent. Check the sound and popup.");
        }});
        row.addView(testBtn);
        menuPanel.addView(row);

        final LinearLayout setupBody=new LinearLayout(this);
        setupBody.setOrientation(LinearLayout.VERTICAL);
        setupBody.setVisibility(View.GONE);
        Button setupToggle=btn("Huawei Setup (one time)");
        setupToggle.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            setupOpen=!setupOpen;
            setupBody.setVisibility(setupOpen?View.VISIBLE:View.GONE);
        }});
        menuPanel.addView(setupToggle);

        LinearLayout setup=card();
        setup.addView(tv("So the phone never kills this app:\n\n"
            +"1. Allow notifications. Keep Gentle notifications OFF.\n"
            +"2. App launch: turn Manage automatically OFF, then Auto-launch, Secondary launch and Run in background all ON.\n"
            +"3. Battery: Unrestricted.\n"
            +"4. Allow Exact alarm so checks happen on time.\n"
            +"5. Turn Location ON once and update it. After that Location can stay OFF. When you go somewhere new with Location ON, the place updates by itself.\n"
            +"6. Do not swipe the app away from Recent apps.",
            15,Color.WHITE,1));
        setupBody.addView(setup);

        Button notifBtn=btn("Notification Settings");
        notifBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                Intent i=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());
                startActivity(i);
            }catch(Exception e){openAppInfo();}
        }});
        setupBody.addView(notifBtn);

        Button launchBtn=btn("App Launch Settings (Huawei)");
        launchBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            String[][] comps={
                {"com.huawei.systemmanager","com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager","com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"},
                {"com.huawei.systemmanager","com.huawei.systemmanager.optimize.process.ProtectActivity"}
            };
            for(String[] c:comps){
                try{
                    Intent i=new Intent();
                    i.setComponent(new ComponentName(c[0],c[1]));
                    startActivity(i);
                    statusTv.setText("Find Instaweather here. Manage automatically OFF, all three ON.");
                    return;
                }catch(Exception e){}
            }
            statusTv.setText("Could not open directly. Go to Settings > Battery > App launch.");
            openAppInfo();
        }});
        setupBody.addView(launchBtn);

        Button battBtn=btn("Battery Unrestricted");
        battBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                Intent i=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception e){openAppInfo();}
        }});
        setupBody.addView(battBtn);

        Button exactBtn=btn("Exact Alarm Permission");
        exactBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                if(Build.VERSION.SDK_INT>=31){
                    Intent i=new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:"+getPackageName()));
                    startActivity(i);
                }else statusTv.setText("No separate exact alarm permission needed on this phone.");
            }catch(Exception e){statusTv.setText("Allow Alarms & reminders in Settings.");}
        }});
        setupBody.addView(exactBtn);

        final Button updCheckBtn=btn("Check for Updates (version "+UpdateManager.installedName(this)+")");
        updCheckBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            statusTv.setText("Checking for updates...");
            updCheckBtn.setText("Checking...");
            new Thread(new Runnable(){public void run(){
                final String r=UpdateManager.check(MainActivity.this,true);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUpdateBtn();
                    if("new".equals(r)){ statusTv.setText("Update available. Tap the Update banner at the top."); updCheckBtn.setText("Update available - see top banner"); }
                    else if("latest".equals(r)){ statusTv.setText("You already have the newest version ("+UpdateManager.installedName(MainActivity.this)+")."); updCheckBtn.setText("Up to date (version "+UpdateManager.installedName(MainActivity.this)+")"); }
                    else { statusTv.setText("Update check failed: "+UpdateManager.lastError+". Check internet and try again."); updCheckBtn.setText("Check failed - tap to try again"); }
                }});
            }}).start();
        }});
        menuPanel.addView(updCheckBtn);
        menuPanel.addView(setupBody);

        TextView note=tv("Alerts only when weather suddenly changes: rain starting or stopping, thunderstorm, temperature jump of 3°C or more, strong wind, dense fog, unhealthy air. No other notifications. Every alert has sound and popup, even at night.",13,SUB,1);
        note.setPadding(0,dp(8),0,0);
        menuPanel.addView(note);
    }
    void buildSearch(){
        LinearLayout panel=new LinearLayout(this);
        panel.addView(tv("Search Place",18,Color.WHITE,3));
        searchInput=new EditText(this);
        searchInput.setHint("Place name, e.g. Munshiganj");
        searchInput.setHintTextColor(SUB);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(16);
        searchInput.setSingleLine(true);
        GradientDrawable ig=new GradientDrawable();
        ig.setColor(0xFF141418); ig.setCornerRadius(dp(14));
        ig.setStroke(hairline(),Color.argb(38,255,255,255));
        searchInput.setBackground(ig);
        searchInput.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0,dp(10),0,dp(4));
        searchInput.setLayoutParams(ilp);
        panel.addView(searchInput);
        Button go=btn("Search");
        go.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){searchPlace();}});
        panel.addView(go);
        Button mine=btn("Use My Current Location");
        mine.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){closePanels();updateLocation();}});
        panel.addView(mine);
        searchResults=new LinearLayout(this);
        searchResults.setOrientation(LinearLayout.VERTICAL);
        panel.addView(searchResults);
        searchScroll=panelShell(panel,320);
    }
    void searchPlace(){
        final String q=searchInput.getText().toString().trim();
        if(q.length()==0){ statusTv.setText("Type a place name first."); return; }
        searchResults.removeAllViews();
        searchResults.addView(tv("Searching...",14,MUTED,1));
        new Thread(new Runnable(){public void run(){
            final JSONArray results=new JSONArray();
            String err=null;
            try{
                String url="https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6"
                    +"&accept-language=en&q="+URLEncoder.encode(q,"UTF-8");
                JSONArray arr=new JSONArray(WeatherEngine.httpGet(url));
                for(int i=0;i<arr.length();i++) results.put(arr.getJSONObject(i));
            }catch(Exception e){ err=e.getMessage(); }
            final String ferr=err;
            runOnUiThread(new Runnable(){public void run(){
                searchResults.removeAllViews();
                if(ferr!=null||results.length()==0){
                    searchResults.addView(tv("No place found. Check the name and internet.",14,MUTED,1));
                    return;
                }
                for(int i=0;i<results.length();i++){
                    final JSONObject o=results.optJSONObject(i); if(o==null) continue;
                    final String display=o.optString("display_name","");
                    final double la=o.optDouble("lat",0), lo=o.optDouble("lon",0);
                    Button b=btn(display);
                    b.setTextSize(13);
                    b.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);
                    b.setPadding(dp(14),dp(6),dp(14),dp(6));
                    b.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
                    b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
                        String[] parts=display.split(",");
                        String place=parts.length>=2?parts[0].trim()+", "+parts[1].trim():display;
                        WeatherEngine.saveManualPlace(MainActivity.this,la,lo,place);
                        closePanels();
                        statusTv.setText("Place set: "+place+". Loading weather...");
                        new Thread(new Runnable(){public void run(){
                            WeatherEngine.check(MainActivity.this);
                            runOnUiThread(new Runnable(){public void run(){
                                refreshUi();
                                statusTv.setText("Showing weather for "+place+". Tap Update Location to go back to your own place.");
                            }});
                        }}).start();
                    }});
                    searchResults.addView(b);
                }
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
        if(compact){ lab.setTextSize(11); lab.setLetterSpacing(0.02f); }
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
        content.removeAllViews();
        ringView=null; heroIcon=null;
        JSONObject ui=null;
        try{ String s=pr.getString("uiData",null); if(s!=null) ui=new JSONObject(s); }
        catch(Exception e){}
        String place=pr.getString("place","Dhaka");
        if(place.matches(".*[\\u0980-\\u09FF].*")) place="Dhaka";
        if(ui==null){
            addHeader(place,"--°/--°","Loading weather...","Feels like --°");
            TextView t=tv("Loading weather. Check your internet if this stays.",15,MUTED,1);
            t.setGravity(Gravity.CENTER); t.setPadding(dp(20),dp(30),dp(20),dp(30));
            content.addView(t);
            animateIn();
            return;
        }
        int code=ui.optInt("code",1), isDay=ui.optInt("isDay",1);
        double temp=ui.optDouble("temp",0), feels=ui.optDouble("feels",temp);
        JSONArray daily=ui.optJSONArray("daily");
        JSONObject today=(daily!=null&&daily.length()>0)?daily.optJSONObject(0):null;

        // Header (v7): pin + place, high/low + condition, feels like. No hero temp.
        addHeader(ui.optString("place",place),
            Math.round(ui.optDouble("tmax",temp))+"°/"+Math.round(ui.optDouble("tmin",temp))+"°",
            shortCond(code),
            "Feels like "+Math.round(feels)+"°");

        // MinuteCast ring card
        content.addView(minuteCastCard(ui,code,isDay,temp,feels));

        // 24-hour forecast
        JSONArray hourly=ui.optJSONArray("hourly");
        if(hourly!=null&&hourly.length()>0) content.addView(hourlyCard(hourly,daily));

        // Multi-day forecast
        if(daily!=null&&daily.length()>0) content.addView(dailyCard(daily));

        // AQI / UV / Wind / Humidity row
        double uv=ui.optDouble("uv",-1);
        if(uv<0&&today!=null) uv=today.optDouble("uvMax",-1);
        int aqi=ui.optInt("aqi",-1);
        LinearLayout top4=new LinearLayout(this);
        top4.setOrientation(LinearLayout.HORIZONTAL);
        top4.addView(detailCard("AQI",aqi>=0?String.valueOf(aqi):"--",aqiShort(aqi),true));
        top4.addView(detailCard("UV",uv>=0?String.valueOf(Math.round(uv)):"--",
            uv>=0?uvLevel(uv):"",true));
        top4.addView(detailCard("Wind",Math.round(ui.optDouble("wind",0))+" km/h",
            windDir(ui.optDouble("windDir",0)),true));
        top4.addView(detailCard("Humidity",Math.round(ui.optDouble("humidity",0))+"%",
            ui.has("dew")?"Dew "+Math.round(ui.optDouble("dew",0))+"°":"",true));
        content.addView(top4);

        // Below: Feels Like, Pressure, Visibility, Rain Today, Dew Point, Gusts
        double vis=ui.optDouble("visibility",-1);
        double pressure=ui.optDouble("pressure",0);
        double rainToday=today!=null?today.optDouble("rainSum",0):0;
        content.addView(rowOf(
            detailCard("Feels Like",Math.round(feels)+"°",
                feels>temp+1?"Humidity is making it feel warmer.":
                feels<temp-1?"Wind is making it feel cooler.":
                "Similar to the actual temperature.",false),
            detailCard("Pressure",pressure>0?Math.round(pressure)+" hPa":"--",
                pressure>=1015?"High pressure. Settled weather likely.":
                pressure>0&&pressure<=1005?"Low pressure. Unsettled weather possible.":
                "Normal pressure.",false)));
        content.addView(rowOf(
            detailCard("Visibility",vis>=0?String.format(Locale.ENGLISH,"%.1f km",vis/1000.0):"--",
                vis>=0?(vis<2000?"Poor visibility. Drive carefully.":
                        vis<8000?"Moderate visibility.":"Clear view."):"",false),
            detailCard("Rain Today",String.format(Locale.ENGLISH,"%.1f mm",rainToday),
                "Chance of rain in next 2 hours: "+ui.optInt("rainProb",0)+"%.",false)));
        content.addView(rowOf(
            detailCard("Dew Point",ui.has("dew")?Math.round(ui.optDouble("dew",0))+"°":"--",
                ui.has("dew")?(ui.optDouble("dew",0)>=20?"Humid, sticky air.":
                        ui.optDouble("dew",0)>=16?"Comfortable air.":"Dry, pleasant air."):"",false),
            detailCard("Wind Gusts",Math.round(ui.optDouble("gust",0))+" km/h",
                windDir(ui.optDouble("windDir",0))+" wind right now.",false)));

        // Sunrise / sunset arc
        if(today!=null) content.addView(sunCard(today,isDay));

        TextView upd=tv("Updated "+ui.optString("updated",""),12,SUB,1);
        upd.setGravity(Gravity.CENTER);
        upd.setPadding(0,dp(10),0,0);
        content.addView(upd);

        animateIn();
        if(ringView!=null&&!ringSwept){ ringSwept=true; ringView.sweepIn(); }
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
    void addHeader(String place,String hiLo,String cond,String feelsLine){
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding(dp(8),dp(10),dp(8),dp(8));
        LinearLayout placeRow=new LinearLayout(this);
        placeRow.setOrientation(LinearLayout.HORIZONTAL);
        placeRow.setGravity(Gravity.CENTER);
        PremiumViews.TopIconView pin=new PremiumViews.TopIconView(this,PremiumViews.TopIconView.PIN);
        pin.setLayoutParams(new LinearLayout.LayoutParams(dp(24),dp(24)));
        pin.setPadding(dp(2),dp(2),dp(2),dp(2));
        placeRow.addView(pin);
        int ps=place.length()>26?19:place.length()>19?22:26;
        TextView placeTv=tv(place,ps,Color.WHITE,3);
        placeTv.setSingleLine(true);
        placeTv.setEllipsize(TextUtils.TruncateAt.END);
        placeRow.addView(placeTv);
        head.addView(placeRow);
        TextView line=tv(hiLo+"   "+cond,20,Color.WHITE,1);
        line.setGravity(Gravity.CENTER);
        line.setPadding(0,dp(4),0,0);
        line.setSingleLine(true); line.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(line);
        TextView fl=tv(feelsLine,16,MUTED,0);
        fl.setGravity(Gravity.CENTER);
        fl.setPadding(0,dp(2),0,0);
        head.addView(fl);
        content.addView(head);
    }
    View minuteCastCard(JSONObject ui,int code,int isDay,double temp,double feels){
        LinearLayout c=card();
        c.setPadding(dp(14),dp(14),dp(14),dp(14));
        TextView lab=tv("MINUTECAST   NEXT 60 MIN",13,LABEL,3);
        lab.setLetterSpacing(0.10f);
        lab.setGravity(Gravity.CENTER);
        c.addView(lab);
        TextView now=tv("NOW",13,Color.WHITE,3);
        now.setLetterSpacing(0.08f);
        now.setGravity(Gravity.CENTER);
        now.setPadding(0,dp(4),0,0);
        c.addView(now);

        FrameLayout ringBox=new FrameLayout(this);
        ringBox.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(228)));
        ringView=new PremiumViews.MinuteRingView(this);
        JSONArray buckets=ui.optJSONArray("rainBuckets");
        double[] vals=new double[4];
        if(buckets!=null) for(int i=0;i<Math.min(4,buckets.length());i++)
            vals[i]=buckets.optDouble(i,0);
        ringView.setBuckets(vals);
        FrameLayout.LayoutParams rlp=new FrameLayout.LayoutParams(dp(220),dp(220));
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
        heroIcon.setLayoutParams(new LinearLayout.LayoutParams(dp(112),dp(100)));
        iconTemp.addView(heroIcon);
        TextView bigTemp=tv(Math.round(temp)+"°",54,Color.WHITE,2);
        bigTemp.setPadding(dp(2),0,0,0);
        iconTemp.addView(bigTemp);
        center.addView(iconTemp);
        TextView rf=tv("RealFeel "+Math.round(feels)+"°",17,MUTED,0);
        rf.setGravity(Gravity.CENTER);
        center.addView(rf);
        FrameLayout.LayoutParams clp=new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity=Gravity.CENTER;
        ringBox.addView(center,clp);
        c.addView(ringBox);

        // RAIN legend: green / yellow / orange / red pills (v7)
        LinearLayout legend=new LinearLayout(this);
        legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setGravity(Gravity.CENTER);
        legend.setPadding(0,dp(4),0,dp(2));
        TextView rainLab=tv("RAIN",13,LABEL,3);
        rainLab.setLetterSpacing(0.08f);
        legend.addView(rainLab);
        String[] cols={"#2EE66B","#FFD60A","#FF8A00","#FF3B30"};
        for(String col:cols){
            View pill=new View(this);
            pill.setBackground(solid(col,5));
            LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(dp(30),dp(9));
            plp.setMargins(dp(8),0,0,0);
            pill.setLayoutParams(plp);
            legend.addView(pill);
        }
        c.addView(legend);
        return c;
    }
    LinearLayout forecastCol(String top,String bottom,boolean boldBottom){
        LinearLayout col=new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView t=tv(top,12,Color.WHITE,1);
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
        // sunset inside the next-24h window, inserted in time order
        long sunsetMs=0; String sunsetIso="";
        long nowMs=System.currentTimeMillis();
        if(daily!=null) for(int i=0;i<Math.min(2,daily.length());i++){
            JSONObject d=daily.optJSONObject(i); if(d==null) continue;
            long s=parseIso(d.optString("sunset",""));
            if(s>nowMs-3600*1000L&&s<nowMs+24*3600*1000L){ sunsetMs=s; sunsetIso=d.optString("sunset",""); break; }
        }
        boolean sunsetPlaced=sunsetMs==0;
        for(int i=0;i<hourly.length();i++){
            JSONObject o=hourly.optJSONObject(i); if(o==null) continue;
            long hourMs=parseIso(o.optString("time",""));
            if(!sunsetPlaced&&hourMs>sunsetMs){
                strip.addView(sunsetCol(sunsetIso));
                sunsetPlaced=true;
            }
            LinearLayout col=forecastCol(fmtTime(o.optString("time","")),null,false);
            col.setLayoutParams(new LinearLayout.LayoutParams(dp(68),ViewGroup.LayoutParams.WRAP_CONTENT));
            PremiumViews.IconView iv=new PremiumViews.IconView(this);
            iv.set(o.optInt("code",1),o.optInt("isDay",1));
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(54),dp(54)));
            col.addView(iv);
            int prob=o.optInt("prob",0);
            if(prob>=20){
                TextView pt=tv(prob+"%",11,0xFF7FD4FF,3);
                pt.setGravity(Gravity.CENTER);
                col.addView(pt);
            }
            TextView tt=tv(Math.round(o.optDouble("temp",0))+"°",16,Color.WHITE,3);
            tt.setGravity(Gravity.CENTER);
            col.addView(tt);
            strip.addView(col);
        }
        if(!sunsetPlaced) strip.addView(sunsetCol(sunsetIso));
        hs.addView(strip);
        c.addView(hs);
        return c;
    }
    View sunsetCol(String iso){
        LinearLayout col=forecastCol(fmtTime(iso),null,false);
        col.setLayoutParams(new LinearLayout.LayoutParams(dp(68),ViewGroup.LayoutParams.WRAP_CONTENT));
        PremiumViews.IconView iv=new PremiumViews.IconView(this);
        iv.setSunset();
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(54),dp(54)));
        col.addView(iv);
        TextView tt=tv("Sunset",15,Color.WHITE,3);
        tt.setGravity(Gravity.CENTER);
        col.addView(tt);
        return col;
    }
    View dailyCard(JSONArray daily){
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
            iv.set(o.optInt("code",1),1);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(50),dp(50)));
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
            TextView hi=tv(Math.round(o.optDouble("max",0))+"°",17,Color.WHITE,3);
            hi.setGravity(Gravity.CENTER);
            col.addView(hi);
            strip.addView(col);
        }
        hs.addView(strip);
        c.addView(hs);
        return c;
    }
    View sunCard(JSONObject today,int isDay){
        LinearLayout c=card();
        c.addView(label(isDay==1?"Sunset":"Sunrise"));
        String sunIso=today.optString("sunrise",""), setIso=today.optString("sunset","");
        TextView big=tv(isDay==1?fmtTime(setIso):fmtTime(sunIso),30,Color.WHITE,0);
        big.setPadding(0,dp(4),0,dp(2));
        c.addView(big);
        float frac=0.5f;
        long rise=parseIso(sunIso), set=parseIso(setIso);
        if(set>rise) frac=(float)(System.currentTimeMillis()-rise)/(float)(set-rise);
        PremiumViews.SunArcView arc=new PremiumViews.SunArcView(this);
        arc.set(frac,isDay==1);
        arc.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(96)));
        c.addView(arc);
        LinearLayout times=new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        TextView a=tv("Sunrise "+fmtTime(sunIso),13,MUTED,1);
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
                if("alert".equals(r)) statusTv.setText("Sudden change detected. Alert sent.");
                else if("ok".equals(r)) statusTv.setText("Check done. No sudden change, so no notification was sent.");
                else statusTv.setText("Internet problem. Showing the last data.");
            }});
        }}).start();
    }
    void updateLocation(){
        requestPerms();
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED
           && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            statusTv.setText("Allow location permission first."); return;
        }
        final LocationManager lm=(LocationManager)getSystemService(LOCATION_SERVICE);
        boolean gps=false,net=false;
        try{gps=lm.isProviderEnabled(LocationManager.GPS_PROVIDER);}catch(Exception e){}
        try{net=lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);}catch(Exception e){}
        if(!gps&&!net){
            statusTv.setText("Location is OFF. Turn Location ON and tap this button again."); return;
        }
        statusTv.setText("Finding your location... please wait (up to 20 seconds).");
        final Location[] best=new Location[1];
        final boolean[] done=new boolean[1];
        final Handler handler=new Handler(Looper.getMainLooper());
        try{
            String[] provs={LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER};
            for(String prov:provs){
                Location l=lm.getLastKnownLocation(prov);
                if(l!=null && System.currentTimeMillis()-l.getTime()<2*60*1000
                   && l.hasAccuracy() && l.getAccuracy()<=200
                   && (best[0]==null||l.getAccuracy()<best[0].getAccuracy())) best[0]=l;
            }
        }catch(Exception e){}
        final Runnable finish=new Runnable(){public void run(){
            if(done[0]) return; done[0]=true;
            try{lm.removeUpdates(listener);}catch(Exception e){}
            final Location loc=best[0];
            if(loc==null||!loc.hasAccuracy()||loc.getAccuracy()>1000){
                statusTv.setText("Location not found. Check Location is ON, go near a window or outside, and try again. Your previous location was kept.");
                return;
            }
            statusTv.setText("Location found. Looking up the place name...");
            new Thread(new Runnable(){public void run(){
                WeatherEngine.saveLocation(MainActivity.this,loc);
                WeatherEngine.check(MainActivity.this);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUi();
                    statusTv.setText("Main location set: "+pr.getString("place","")+". Location can stay OFF now, updates will still come for this place.");
                }});
            }}).start();
        }};
        listener=new LocationListener(){
            public void onLocationChanged(Location loc){
                if(loc==null||!loc.hasAccuracy()) return;
                if(best[0]==null||loc.getAccuracy()<best[0].getAccuracy()) best[0]=loc;
                if(loc.getAccuracy()<=75){ handler.removeCallbacks(finish); finish.run(); }
            }
            public void onStatusChanged(String p,int s,Bundle e){}
            public void onProviderEnabled(String p){}
            public void onProviderDisabled(String p){}
        };
        try{
            if(net) lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER,0,0,listener,Looper.getMainLooper());
            if(gps) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,0,0,listener,Looper.getMainLooper());
        }catch(Exception e){ statusTv.setText("Location not found. Try again."); return; }
        handler.postDelayed(finish,20000);
    }
}
