package com.asif.abohawa;
import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity{
    SharedPreferences pr;
    LinearLayout root, content;
    PremiumViews.SkyView sky;
    TextView statusTv;
    Button updateBtn;
    LocationListener listener;
    boolean setupOpen=false;
    FrameLayout frame;
    LinearLayout menuPanel;
    View menuScrim;

    int dp(int v){return (int)(v*getResources().getDisplayMetrics().density);}
    GradientDrawable glass(){
        GradientDrawable g=new GradientDrawable();
        // dark glass card: white text stays high-contrast on every sky
        g.setColor(Color.argb(118,5,22,40));
        g.setCornerRadius(dp(22));
        g.setStroke(dp(1),Color.argb(80,255,255,255));
        return g;
    }
    GradientDrawable solid(String color,int radius){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.parseColor(color)); g.setCornerRadius(dp(radius));
        return g;
    }
    GradientDrawable skyGradient(){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF173E5C,0xFF2C5A7E});
        return g;
    }
    TextView tv(String text,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(text); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        t.setLineSpacing(dp(2),1.0f);
        return t;
    }
    TextView label(String text){
        TextView t=tv(text.toUpperCase(Locale.ENGLISH),12,Color.argb(238,255,255,255),true);
        t.setLetterSpacing(0.08f);
        return t;
    }
    Button btn(String text,String color){
        Button b=new Button(this);
        b.setText(text); b.setTextSize(16); b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(solid(color,18)); b.setAllCaps(false);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(54));
        lp.setMargins(0,dp(6),0,dp(6)); b.setLayoutParams(lp);
        return b;
    }
    LinearLayout card(){
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glass());
        c.setPadding(dp(16),dp(14),dp(16),dp(14));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0,dp(7),0,dp(7)); c.setLayoutParams(lp);
        return c;
    }
    String fmtTime(String iso){
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.ENGLISH);
            SimpleDateFormat out=new SimpleDateFormat("h:mm a",Locale.ENGLISH);
            return out.format(in.parse(iso));
        }catch(Exception e){ return iso.length()>=16?iso.substring(11,16):iso; }
    }
    String hourLabel(String iso,boolean first){
        if(first) return "Now";
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.ENGLISH);
            SimpleDateFormat out=new SimpleDateFormat("ha",Locale.ENGLISH);
            return out.format(in.parse(iso)).toLowerCase(Locale.ENGLISH);
        }catch(Exception e){ return iso.substring(11,13); }
    }
    String dayLabel(String date,int i){
        if(i==0) return "Today";
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH);
            SimpleDateFormat out=new SimpleDateFormat("EEE",Locale.ENGLISH);
            return out.format(in.parse(date));
        }catch(Exception e){ return date; }
    }
    String windDir(double deg){
        String[] d={"N","NE","E","SE","S","SW","W","NW"};
        return d[(int)Math.round(((deg%360)+360)%360/45.0)%8];
    }
    String uvLevel(double uv){
        if(uv<3)return "Low"; if(uv<6)return "Moderate"; if(uv<8)return "High";
        if(uv<11)return "Very High"; return "Extreme";
    }
    String aqiLevel(int aqi){
        if(aqi<0)return "No data"; if(aqi<=50)return "Good"; if(aqi<=100)return "Moderate";
        if(aqi<=150)return "Unhealthy for sensitive groups"; if(aqi<=200)return "Unhealthy";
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

    protected void onCreate(Bundle saved){
        super.onCreate(saved);
        pr=getSharedPreferences(WeatherEngine.PREFS,MODE_PRIVATE);
        WeatherEngine.ensureChannel(this);
        requestPerms();
        Scheduler.schedule(this);

        getWindow().setBackgroundDrawable(skyGradient());
        getWindow().setStatusBarColor(0xFF12304A);
        getWindow().setNavigationBarColor(0xFF0B2547);
        frame=new FrameLayout(this);
        frame.setBackground(skyGradient());
        sky=new PremiumViews.SkyView(this);
        frame.addView(sky,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(skyGradient());
        root=new LinearLayout(this);
        root.setBackground(skyGradient());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18),dp(34),dp(18),dp(30));
        content=new LinearLayout(this);
        content.setBackgroundColor(0x00000000);
        content.setOrientation(LinearLayout.VERTICAL);
        buildTopBanner();
        root.addView(content);
        buildBottom();
        scroll.addView(root,new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(scroll,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(frame);
        buildMenu();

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

    void buildBottom(){
        statusTv=tv("",14,Color.WHITE,false);
        statusTv.setGravity(Gravity.CENTER);
        statusTv.setPadding(0,dp(8),0,dp(4));
        root.addView(statusTv);

        refreshUpdateBtn();
    }

    void buildTopBanner(){
        updateBtn=btn("Update available - Tap to update","#7B1FA2");
        updateBtn.setTextSize(17);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(58));
        lp.setMargins(0,dp(6),0,dp(12));
        updateBtn.setLayoutParams(lp);
        updateBtn.setVisibility(View.GONE);
        updateBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            UpdateManager.downloadAndInstall(MainActivity.this,new UpdateManager.Status(){
                public void show(final String msg){ runOnUiThread(new Runnable(){public void run(){statusTv.setText(msg);}}); }
            });
        }});
        root.addView(updateBtn);
    }
    void closeMenu(){ if(menuPanel!=null&&menuPanel.getTag() instanceof View){((View)menuPanel.getTag()).setVisibility(View.GONE);menuScrim.setVisibility(View.GONE);} }
    void buildMenu(){
        menuScrim=new View(this);
        menuScrim.setBackgroundColor(Color.argb(150,2,10,22));
        menuScrim.setVisibility(View.GONE);
        menuScrim.setOnClickListener(new View.OnClickListener(){public void onClick(View v){closeMenu();}});
        frame.addView(menuScrim,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView menuScroll=new ScrollView(this);
        menuPanel=new LinearLayout(this);
        menuPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable mg=new GradientDrawable();
        mg.setColor(Color.parseColor("#0A2438")); mg.setCornerRadius(dp(24));
        mg.setStroke(dp(1),Color.argb(90,255,255,255));
        menuPanel.setBackground(mg);
        menuPanel.setPadding(dp(16),dp(14),dp(16),dp(16));
        menuPanel.addView(tv("Instaweather",20,Color.WHITE,true));
        menuPanel.addView(tv("Version "+UpdateManager.installedName(this),13,Color.argb(220,255,255,255),false));
        menuScroll.addView(menuPanel);
        menuScroll.setVisibility(View.GONE);
        FrameLayout.LayoutParams mlp=new FrameLayout.LayoutParams(dp(300),ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.gravity=Gravity.TOP|Gravity.RIGHT;
        mlp.setMargins(dp(14),dp(78),dp(14),dp(20));
        frame.addView(menuScroll,mlp);
        // keep references in sync for show/hide
        menuPanel.setTag(menuScroll);

        PremiumViews.MenuDotsView dots=new PremiumViews.MenuDotsView(this);
        FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(dp(48),dp(48));
        dlp.gravity=Gravity.TOP|Gravity.RIGHT;
        dlp.setMargins(0,dp(26),dp(16),0);
        dots.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            boolean show=menuScroll.getVisibility()!=View.VISIBLE;
            menuScroll.setVisibility(show?View.VISIBLE:View.GONE);
            menuScrim.setVisibility(show?View.VISIBLE:View.GONE);
        }});
        frame.addView(dots,dlp);

        Button locBtn=btn("Update Location","#0B4F6C");
        locBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){closeMenu();updateLocation();}});
        menuPanel.addView(locBtn);

        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button checkBtn=btn("Check Now","#1B8A5A");
        checkBtn.setLayoutParams(new LinearLayout.LayoutParams(0,dp(54),1));
        checkBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){closeMenu();runCheck();}});
        row.addView(checkBtn);
        View gap=new View(this); gap.setLayoutParams(new LinearLayout.LayoutParams(dp(10),1)); row.addView(gap);
        Button testBtn=btn("Test Alert","#E07B00");
        testBtn.setLayoutParams(new LinearLayout.LayoutParams(0,dp(54),1));
        testBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            WeatherEngine.notifyAlert(MainActivity.this,"Test Alert","This is a test. Sudden weather changes will arrive exactly like this, with sound and popup.",9001);
            statusTv.setText("Test notification sent. Check the sound and popup.");
        }});
        row.addView(testBtn);
        menuPanel.addView(row);

        final LinearLayout setupBody=new LinearLayout(this);
        setupBody.setOrientation(LinearLayout.VERTICAL);
        setupBody.setVisibility(View.GONE);
        Button setupToggle=btn("Huawei Setup (one time)","#37474F");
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
            15,Color.WHITE,false));
        setupBody.addView(setup);

        Button notifBtn=btn("Notification Settings","#37474F");
        notifBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                Intent i=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());
                startActivity(i);
            }catch(Exception e){openAppInfo();}
        }});
        setupBody.addView(notifBtn);

        Button launchBtn=btn("App Launch Settings (Huawei)","#37474F");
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

        Button battBtn=btn("Battery Unrestricted","#37474F");
        battBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                Intent i=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception e){openAppInfo();}
        }});
        setupBody.addView(battBtn);

        Button exactBtn=btn("Exact Alarm Permission","#5B5BD6");
        exactBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                if(Build.VERSION.SDK_INT>=31){
                    Intent i=new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName()));
                    startActivity(i);
                }else statusTv.setText("No separate exact alarm permission needed on this phone.");
            }catch(Exception e){statusTv.setText("Allow Alarms & reminders in Settings.");}
        }});
        setupBody.addView(exactBtn);

        final Button updCheckBtn=btn("Check for Updates (version "+UpdateManager.installedName(this)+")","#37474F");
        updCheckBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            statusTv.setText("Checking for updates...");
            updCheckBtn.setText("Checking...");
            new Thread(new Runnable(){public void run(){
                final String r=UpdateManager.check(MainActivity.this,true);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUpdateBtn();
                    if("new".equals(r)){ statusTv.setText("Update available. Tap the purple Update banner at the top."); updCheckBtn.setText("Update available - see top banner"); }
                    else if("latest".equals(r)){ statusTv.setText("You already have the newest version ("+UpdateManager.installedName(MainActivity.this)+")."); updCheckBtn.setText("Up to date (version "+UpdateManager.installedName(MainActivity.this)+")"); }
                    else { statusTv.setText("Update check failed: "+UpdateManager.lastError+". Check internet and try again."); updCheckBtn.setText("Check failed - tap to try again"); }
                }});
            }}).start();
        }});
        menuPanel.addView(updCheckBtn);
        menuPanel.addView(setupBody);

        TextView note=tv("Alerts only when weather suddenly changes: rain starting or stopping, thunderstorm, temperature jump of 3°C or more, strong wind, dense fog, unhealthy air. No other notifications. Every alert has sound and popup, even at night.",13,Color.argb(240,255,255,255),false);
        menuPanel.addView(note);
    }

    void refreshUpdateBtn(){
        if(updateBtn==null) return;
        if(UpdateManager.hasPending(this)){
            updateBtn.setText("Update available v"+pr.getString("pendingName","")+" - Tap to update");
            updateBtn.setVisibility(View.VISIBLE);
        }else updateBtn.setVisibility(View.GONE);
    }
    void openAppInfo(){
        try{
            Intent i=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()));
            startActivity(i);
        }catch(Exception e){}
    }
    void requestPerms(){
        List<String> need=new ArrayList<>();
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!need.isEmpty()) requestPermissions(need.toArray(new String[0]),101);
    }

    LinearLayout detailCard(String title,String big,String sub){
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glass());
        c.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1);
        lp.setMargins(dp(4),dp(4),dp(4),dp(4));
        c.setLayoutParams(lp);
        c.addView(label(title));
        TextView b=tv(big,26,Color.WHITE,false);
        b.setPadding(0,dp(4),0,dp(2));
        c.addView(b);
        if(sub!=null&&sub.length()>0) c.addView(tv(sub,13,Color.argb(240,255,255,255),false));
        return c;
    }

    void refreshUi(){
        refreshUpdateBtn();
        content.removeAllViews();
        JSONObject ui=null;
        try{ String s=pr.getString("uiData",null); if(s!=null) ui=new JSONObject(s); }catch(Exception e){}
        String place=pr.getString("place","Dhaka");
        if(place.matches(".*[\\u0980-\\u09FF].*")) place="Dhaka";
        if(ui==null){
            sky.setCondition(pr.getInt("uiCode",1),pr.getInt("uiIsDay",1));
            TextView p=tv(place,30,Color.WHITE,false); p.setGravity(Gravity.CENTER); content.addView(p);
            TextView t=tv("--°",96,Color.WHITE,false); t.setGravity(Gravity.CENTER);
            t.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL)); content.addView(t);
            TextView c=tv("Loading weather...",19,Color.WHITE,true); c.setGravity(Gravity.CENTER); content.addView(c);
            return;
        }
        int code=ui.optInt("code",1), isDay=ui.optInt("isDay",1);
        sky.setCondition(code,isDay);

        // Hero
        TextView placeTv=tv(ui.optString("place",place),ui.optString("place",place).length()>18?24:30,Color.WHITE,false);
        placeTv.setGravity(Gravity.CENTER);
        placeTv.setPadding(dp(56),dp(6),dp(56),0);
        placeTv.setSingleLine(true);
        placeTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        placeTv.setShadowLayer(6,0,2,Color.argb(90,0,0,0));
        content.addView(placeTv);
        TextView tempTv=tv(Math.round(ui.optDouble("temp",0))+"°",112,Color.WHITE,false);
        tempTv.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));
        tempTv.setGravity(Gravity.CENTER);
        tempTv.setShadowLayer(8,0,3,Color.argb(80,0,0,0));
        tempTv.setPadding(0,0,0,0);
        content.addView(tempTv);
        TextView condTv=tv(ui.optString("cond",""),21,Color.WHITE,true);
        condTv.setGravity(Gravity.CENTER); content.addView(condTv);
        TextView hl=tv("H:"+Math.round(ui.optDouble("tmax",0))+"°   L:"+Math.round(ui.optDouble("tmin",0))+"°   Feels like "+Math.round(ui.optDouble("feels",0))+"°",16,Color.WHITE,false);
        hl.setGravity(Gravity.CENTER); content.addView(hl);
        TextView upd=tv("Updated "+ui.optString("updated",""),12,Color.argb(238,255,255,255),false);
        upd.setGravity(Gravity.CENTER); upd.setPadding(0,dp(3),0,dp(6)); content.addView(upd);

        // Next-hour rain timeline
        JSONArray buckets=ui.optJSONArray("rainBuckets");
        if(buckets!=null){
            double[] vals=new double[buckets.length()];
            double total=0; int firstRain=-1;
            for(int i=0;i<buckets.length();i++){vals[i]=buckets.optDouble(i,0);total+=vals[i];if(firstRain<0&&vals[i]>=0.1)firstRain=i;}
            LinearLayout rc=card();
            rc.addView(label("Precipitation - Next Hour"));
            String summary;
            if(total<0.1) summary="No rain expected in the next hour.";
            else if(firstRain==0) summary="Rain is falling or starting now.";
            else summary="Rain may start in about "+(firstRain*15)+" minutes.";
            TextView st=tv(summary,16,Color.WHITE,true); st.setPadding(0,dp(5),0,dp(4)); rc.addView(st);
            PremiumViews.RainGraphView g=new PremiumViews.RainGraphView(this);
            g.setValues(vals);
            g.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(84)));
            rc.addView(g);
            LinearLayout times=new LinearLayout(this); times.setOrientation(LinearLayout.HORIZONTAL);
            String[] tl={"Now","15m","30m","45m"};
            for(int i=0;i<Math.min(4,vals.length);i++){
                TextView tt=tv(tl[i],11,Color.argb(238,255,255,255),false);
                tt.setGravity(Gravity.CENTER);
                tt.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
                times.addView(tt);
            }
            rc.addView(times);
            content.addView(rc);
        }

        // Hourly strip 24h
        JSONArray hourly=ui.optJSONArray("hourly");
        if(hourly!=null&&hourly.length()>0){
            LinearLayout hc=card();
            hc.addView(label("Hourly Forecast"));
            HorizontalScrollView hs=new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout strip=new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setPadding(0,dp(8),0,dp(2));
            for(int i=0;i<hourly.length();i++){
                JSONObject o=hourly.optJSONObject(i); if(o==null)continue;
                LinearLayout col=new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                col.setPadding(dp(7),0,dp(7),0);
                TextView ht=tv(hourLabel(o.optString("time",""),i==0),13,Color.WHITE,i==0);
                ht.setGravity(Gravity.CENTER); col.addView(ht);
                PremiumViews.IconView iv=new PremiumViews.IconView(this);
                iv.set(o.optInt("code",1),o.optInt("isDay",1));
                iv.setLayoutParams(new LinearLayout.LayoutParams(dp(38),dp(38)));
                col.addView(iv);
                int prob=o.optInt("prob",0);
                TextView pt=tv(prob>0?prob+"%":" ",12,Color.parseColor("#9BE3FF"),true);
                pt.setGravity(Gravity.CENTER); col.addView(pt);
                TextView tt=tv(Math.round(o.optDouble("temp",0))+"°",16,Color.WHITE,true);
                tt.setGravity(Gravity.CENTER); col.addView(tt);
                strip.addView(col);
            }
            hs.addView(strip);
            hc.addView(hs);
            content.addView(hc);
        }

        // 7-day forecast with range bars
        JSONArray daily=ui.optJSONArray("daily");
        JSONObject today=null;
        if(daily!=null&&daily.length()>0){
            today=daily.optJSONObject(0);
            double wlo=Double.MAX_VALUE,whi=-Double.MAX_VALUE;
            for(int i=0;i<daily.length();i++){
                JSONObject o=daily.optJSONObject(i); if(o==null)continue;
                wlo=Math.min(wlo,o.optDouble("min",0)); whi=Math.max(whi,o.optDouble("max",0));
            }
            LinearLayout dc=card();
            dc.addView(label("7-Day Forecast"));
            for(int i=0;i<daily.length();i++){
                JSONObject o=daily.optJSONObject(i); if(o==null)continue;
                LinearLayout rowL=new LinearLayout(this);
                rowL.setOrientation(LinearLayout.HORIZONTAL);
                rowL.setGravity(Gravity.CENTER_VERTICAL);
                rowL.setPadding(0,dp(6),0,dp(6));
                TextView day=tv(dayLabel(o.optString("date",""),i),15,Color.WHITE,i==0);
                day.setLayoutParams(new LinearLayout.LayoutParams(dp(58),ViewGroup.LayoutParams.WRAP_CONTENT));
                rowL.addView(day);
                PremiumViews.IconView iv=new PremiumViews.IconView(this);
                iv.set(o.optInt("code",1),1);
                iv.setLayoutParams(new LinearLayout.LayoutParams(dp(30),dp(30)));
                rowL.addView(iv);
                int prob=o.optInt("probMax",0);
                TextView pt=tv(prob>0?prob+"%":"",11,Color.parseColor("#9BE3FF"),true);
                pt.setLayoutParams(new LinearLayout.LayoutParams(dp(38),ViewGroup.LayoutParams.WRAP_CONTENT));
                pt.setGravity(Gravity.CENTER); rowL.addView(pt);
                TextView lo=tv(Math.round(o.optDouble("min",0))+"°",15,Color.argb(238,255,255,255),false);
                lo.setLayoutParams(new LinearLayout.LayoutParams(dp(36),ViewGroup.LayoutParams.WRAP_CONTENT));
                lo.setGravity(Gravity.RIGHT); rowL.addView(lo);
                PremiumViews.TempRangeView bar=new PremiumViews.TempRangeView(this);
                bar.set(o.optDouble("min",0),o.optDouble("max",0),wlo,whi);
                LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,dp(10),1);
                blp.setMargins(dp(8),0,dp(8),0); bar.setLayoutParams(blp);
                rowL.addView(bar);
                TextView hi=tv(Math.round(o.optDouble("max",0))+"°",15,Color.WHITE,true);
                hi.setLayoutParams(new LinearLayout.LayoutParams(dp(36),ViewGroup.LayoutParams.WRAP_CONTENT));
                rowL.addView(hi);
                dc.addView(rowL);
                if(i<daily.length()-1){
                    View div=new View(this);
                    div.setBackgroundColor(Color.argb(45,255,255,255));
                    div.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,1));
                    dc.addView(div);
                }
            }
            content.addView(dc);
        }

        // Detail cards grid 2 columns
        double uv=ui.optDouble("uv",-1);
        if(uv<0&&today!=null) uv=today.optDouble("uvMax",-1);
        int aqi=ui.optInt("aqi",-1);
        LinearLayout grid=new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1=new LinearLayout(this); r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.addView(detailCard("Feels Like",Math.round(ui.optDouble("feels",0))+"°",
            ui.optDouble("feels",0)>ui.optDouble("temp",0)+1?"Humidity is making it feel warmer.":
            ui.optDouble("feels",0)<ui.optDouble("temp",0)-1?"Wind is making it feel cooler.":"Similar to the actual temperature."));
        r1.addView(detailCard("Humidity",Math.round(ui.optDouble("humidity",0))+"%",
            ui.has("dew")?"Dew point is "+Math.round(ui.optDouble("dew",0))+"° right now.":""));
        grid.addView(r1);
        LinearLayout r2=new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.addView(detailCard("Wind",Math.round(ui.optDouble("wind",0))+" km/h",
            windDir(ui.optDouble("windDir",0))+" wind. Gusts up to "+Math.round(ui.optDouble("gust",0))+" km/h."));
        r2.addView(detailCard("UV Index",uv>=0?String.valueOf(Math.round(uv)):"--",
            uv>=0?uvLevel(uv)+(uv>=6?". Use sun protection.":"."):""));
        grid.addView(r2);
        LinearLayout r3=new LinearLayout(this); r3.setOrientation(LinearLayout.HORIZONTAL);
        r3.addView(detailCard("Air Quality",aqi>=0?String.valueOf(aqi):"--",
            aqiLevel(aqi)+". "+aqiAdvice(aqi)));
        double rainToday=today!=null?today.optDouble("rainSum",0):0;
        r3.addView(detailCard("Rain Today",String.format(Locale.ENGLISH,"%.1f mm",rainToday),
            "Chance of rain in next 2 hours: "+ui.optInt("rainProb",0)+"%."));
        grid.addView(r3);
        LinearLayout r4=new LinearLayout(this); r4.setOrientation(LinearLayout.HORIZONTAL);
        double vis=ui.optDouble("visibility",-1);
        r4.addView(detailCard("Visibility",vis>=0?String.format(Locale.ENGLISH,"%.1f km",vis/1000.0):"--",
            vis>=0?(vis<2000?"Poor visibility. Drive carefully.":vis<8000?"Moderate visibility.":"Clear view."):""));
        r4.addView(detailCard("Pressure",Math.round(ui.optDouble("pressure",0))+" hPa",
            ui.optDouble("pressure",0)>=1015?"High pressure. Settled weather likely.":
            ui.optDouble("pressure",0)<=1005?"Low pressure. Unsettled weather possible.":"Normal pressure."));
        grid.addView(r4);
        content.addView(grid);

        // Sunrise / sunset arc
        if(today!=null){
            LinearLayout sc=card();
            sc.addView(label(isDay==1?"Sunset":"Sunrise"));
            String sunIso=today.optString("sunrise",""), setIso=today.optString("sunset","");
            TextView big=tv(isDay==1?fmtTime(setIso):fmtTime(sunIso),30,Color.WHITE,false);
            big.setPadding(0,dp(4),0,dp(2)); sc.addView(big);
            float frac=0.5f;
            try{
                SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm",Locale.ENGLISH);
                long rise=in.parse(sunIso).getTime(), set=in.parse(setIso).getTime(), nowMs=System.currentTimeMillis();
                if(set>rise) frac=(float)(nowMs-rise)/(float)(set-rise);
            }catch(Exception e){}
            PremiumViews.SunArcView arc=new PremiumViews.SunArcView(this);
            arc.set(frac,isDay==1);
            arc.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(96)));
            sc.addView(arc);
            LinearLayout times=new LinearLayout(this); times.setOrientation(LinearLayout.HORIZONTAL);
            TextView a=tv("Sunrise "+fmtTime(sunIso),13,Color.WHITE,false);
            a.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            times.addView(a);
            TextView b=tv("Sunset "+fmtTime(setIso),13,Color.WHITE,false);
            b.setGravity(Gravity.RIGHT);
            b.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            times.addView(b);
            sc.addView(times);
            content.addView(sc);
        }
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
