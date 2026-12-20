package com.asif.abohawa;
import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity{
    TextView placeTv,tempTv,condTv,detailTv,hourlyTv,statusTv;
    Button updateBtn;
    LinearLayout root;
    SharedPreferences pr;
    LocationListener listener;

    int dp(int v){return (int)(v*getResources().getDisplayMetrics().density);}
    GradientDrawable glass(){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.argb(52,255,255,255));
        g.setCornerRadius(dp(24));
        g.setStroke(dp(1),Color.argb(90,255,255,255));
        return g;
    }
    GradientDrawable solid(String color,int radius){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.parseColor(color)); g.setCornerRadius(dp(radius));
        return g;
    }
    TextView tv(String text,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(text); t.setTextSize(size); t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(3),1.0f);
        return t;
    }
    Button btn(String text,String color){
        Button b=new Button(this);
        b.setText(text); b.setTextSize(16); b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(solid(color,18)); b.setAllCaps(false);
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(56));
        lp.setMargins(0,dp(6),0,dp(6)); b.setLayoutParams(lp);
        return b;
    }
    LinearLayout card(){
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glass());
        c.setPadding(dp(18),dp(16),dp(18),dp(16));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0,dp(8),0,dp(8)); c.setLayoutParams(lp);
        return c;
    }
    void applySky(){
        int code=pr.getInt("uiCode",1);
        int isDay=pr.getInt("uiIsDay",1);
        int top,bottom;
        if(isDay==0){ top=Color.parseColor("#0B1D3A"); bottom=Color.parseColor("#274B73"); }
        else if(code==95||code==96||code==99){ top=Color.parseColor("#263238"); bottom=Color.parseColor("#546E7A"); }
        else if((code>=51&&code<=67)||(code>=80&&code<=82)){ top=Color.parseColor("#33566B"); bottom=Color.parseColor("#6FA8C9"); }
        else if(code==45||code==48){ top=Color.parseColor("#607D8B"); bottom=Color.parseColor("#B0BEC5"); }
        else if(code==3){ top=Color.parseColor("#5B7C99"); bottom=Color.parseColor("#A9C6DE"); }
        else { top=Color.parseColor("#0B6FA4"); bottom=Color.parseColor("#7EC8E3"); }
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,bottom});
        root.setBackground(g);
    }

    protected void onCreate(Bundle saved){
        super.onCreate(saved);
        pr=getSharedPreferences(WeatherEngine.PREFS,MODE_PRIVATE);
        WeatherEngine.ensureChannel(this);
        requestPerms();
        Scheduler.schedule(this);

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20),dp(30),dp(20),dp(30));
        scroll.addView(root,new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));

        placeTv=tv("📍 ঢাকা",20,Color.WHITE,true);
        placeTv.setGravity(Gravity.CENTER);
        root.addView(placeTv);

        tempTv=tv("—°",96,Color.WHITE,false);
        tempTv.setGravity(Gravity.CENTER);
        root.addView(tempTv);

        condTv=tv("তথ্য লোড হচ্ছে...",20,Color.WHITE,true);
        condTv.setGravity(Gravity.CENTER);
        root.addView(condTv);

        LinearLayout detailCard=card();
        detailTv=tv("",16,Color.WHITE,false);
        detailCard.addView(detailTv);
        root.addView(detailCard);

        LinearLayout hourlyCard=card();
        hourlyCard.addView(tv("আগামী কয়েক ঘণ্টা",17,Color.WHITE,true));
        hourlyTv=tv("—",15,Color.WHITE,false);
        hourlyCard.addView(hourlyTv);
        root.addView(hourlyCard);

        statusTv=tv("",14,Color.WHITE,false);
        statusTv.setGravity(Gravity.CENTER);
        root.addView(statusTv);

        updateBtn=btn("🔄  নতুন আপডেট আছে — আপডেট করো","#7B1FA2");
        updateBtn.setVisibility(View.GONE);
        updateBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            UpdateManager.downloadAndInstall(MainActivity.this,new UpdateManager.Status(){
                public void show(final String msg){ runOnUiThread(new Runnable(){public void run(){statusTv.setText(msg);}}); }
            });
        }});
        root.addView(updateBtn);

        Button locBtn=btn("📍  লোকেশন আপডেট করো","#0B4F6C");
        locBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){updateLocation();}});
        root.addView(locBtn);

        Button checkBtn=btn("🔄  এখনই আবহাওয়া চেক করো","#1B8A5A");
        checkBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){runCheck();}});
        root.addView(checkBtn);

        Button testBtn=btn("🔔  টেস্ট নোটিফিকেশন (সাউন্ডসহ)","#E07B00");
        testBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            WeatherEngine.notifyAlert(MainActivity.this,"⚠️ টেস্ট অ্যালার্ট","এটা টেস্ট। হঠাৎ আবহাওয়া বদলালে ঠিক এভাবেই সাউন্ডসহ পপআপ আসবে।",9001);
            statusTv.setText("টেস্ট নোটিফিকেশন পাঠানো হয়েছে। সাউন্ড আর পপআপ দেখো।");
        }});
        root.addView(testBtn);

        LinearLayout setup=card();
        setup.addView(tv("⚙️ Huawei সেটআপ — একবার করলেই হবে",18,Color.WHITE,true));
        setup.addView(tv(
            "ফোন যেন অ্যাপটা বন্ধ করে না দেয়, সেজন্য:\n\n"
            +"1. নোটিফিকেশন Allow করো, Gentle notifications বন্ধ রাখো।\n"
            +"2. App launch → Manage automatically বন্ধ, তারপর Auto-launch, Secondary launch, Run in background — তিনটাই ON।\n"
            +"3. Battery → Unrestricted রাখো।\n"
            +"4. Exact alarm অনুমতি দাও, যাতে ঠিক সময়ে চেক হয়।\n"
            +"5. লোকেশন একবার ON করে আপডেট করো, তারপর OFF রাখলেও চলবে। অন্য জায়গায় গিয়ে লোকেশন ON করলে নতুন জায়গা নিজে থেকেই সেট হবে।\n"
            +"6. Recent apps থেকে অ্যাপটা swipe করে বন্ধ কোরো না।",
            15,Color.WHITE,false));
        root.addView(setup);

        Button notifBtn=btn("নোটিফিকেশন সেটিংস খোলো","#37474F");
        notifBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                Intent i=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());
                startActivity(i);
            }catch(Exception e){openAppInfo();}
        }});
        root.addView(notifBtn);

        Button launchBtn=btn("App launch সেটিংস খোলো (Huawei)","#37474F");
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
                    statusTv.setText("এখানে Instaweather খুঁজে Manage automatically বন্ধ করে তিনটা ON করো।");
                    return;
                }catch(Exception e){}
            }
            statusTv.setText("সরাসরি খোলা গেল না। Settings → Battery → App launch থেকে করো।");
            openAppInfo();
        }});
        root.addView(launchBtn);

        Button battBtn=btn("Battery Unrestricted করো","#37474F");
        battBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                Intent i=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception e){openAppInfo();}
        }});
        root.addView(battBtn);

        Button exactBtn=btn("⏰ Exact alarm অনুমতি দাও","#5B5BD6");
        exactBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            try{
                if(Build.VERSION.SDK_INT>=31){
                    Intent i=new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName()));
                    startActivity(i);
                }else statusTv.setText("তোমার ফোনে আলাদা exact alarm অনুমতি লাগবে না।");
            }catch(Exception e){statusTv.setText("Settings থেকে Alarms & reminders অনুমতি দাও।");}
        }});
        root.addView(exactBtn);

        Button updCheckBtn=btn("আপডেট চেক করো (এখনকার version "+UpdateManager.installedName(this)+")","#37474F");
        updCheckBtn.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            statusTv.setText("আপডেট চেক হচ্ছে...");
            new Thread(new Runnable(){public void run(){
                final String r=UpdateManager.check(MainActivity.this,true);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUpdateBtn();
                    if("new".equals(r)) statusTv.setText("নতুন আপডেট আছে। উপরের বেগুনি বাটনে চাপ দাও।");
                    else if("latest".equals(r)) statusTv.setText("তোমার অ্যাপই সবচেয়ে নতুন version।");
                    else statusTv.setText("আপডেট চেক হয়নি। ইন্টারনেট দেখে আবার চেষ্টা করো।");
                }});
            }}).start();
        }});
        root.addView(updCheckBtn);

        TextView note=tv("\nকখন অ্যালার্ট আসবে: হঠাৎ বৃষ্টি শুরু/থামা, বজ্রঝড়, তাপমাত্রা ৩°C বা বেশি বদল, জোরে বাতাস, ঘন কুয়াশা, বাতাস খুব খারাপ (AQI)। এছাড়া কোনো নোটিফিকেশন আসবে না। সব অ্যালার্ট সাউন্ডসহ পপআপ, রাতেও।",14,Color.WHITE,false);
        root.addView(note);

        setContentView(scroll);
        refreshUi();
        if(!pr.contains("locAccuracy"))
            statusTv.setText("আগের লোকেশনটা ভুল হতে পারে। Location ON করে \u201cলোকেশন আপডেট করো\u201d বাটনে চাপ দাও।");
        new Thread(new Runnable(){public void run(){
            WeatherEngine.maybeAutoUpdateLocation(MainActivity.this);
            WeatherEngine.check(MainActivity.this);
            UpdateManager.check(MainActivity.this,false);
            runOnUiThread(new Runnable(){public void run(){refreshUi();}});
        }}).start();
    }

    void refreshUpdateBtn(){
        if(updateBtn==null) return;
        if(UpdateManager.hasPending(this)){
            updateBtn.setText("🔄  নতুন আপডেট আছে (version "+pr.getString("pendingName","")+") — আপডেট করো");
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
    void refreshUi(){
        applySky();
        refreshUpdateBtn();
        placeTv.setText("📍 "+pr.getString("place","ঢাকা"));
        tempTv.setText(pr.getString("uiTemp","—")+"°");
        condTv.setText(pr.getString("uiCond","তথ্য এখনো আসেনি"));
        StringBuilder sb=new StringBuilder();
        sb.append("অনুভূত তাপমাত্রা: ").append(pr.getString("uiFeels","—")).append("°C");
        sb.append("\nআগামী ২ ঘণ্টায় বৃষ্টির সম্ভাবনা: ").append(pr.getString("uiRain","—")).append("%");
        sb.append("\nআজকের তাপমাত্রা: ").append(pr.getString("uiMin","—")).append("°C – ").append(pr.getString("uiMax","—")).append("°C");
        sb.append("\nবাতাস: ঘণ্টায় ").append(pr.getString("uiWind","—")).append(" কিমি");
        sb.append("\nবাতাসের মান AQI: ").append(pr.getString("uiAqi","—"));
        sb.append("\nশেষ আপডেট: ").append(pr.getString("uiUpdated","—"));
        detailTv.setText(sb.toString());
        hourlyTv.setText(pr.getString("uiHourly","—"));
    }
    void runCheck(){
        statusTv.setText("চেক হচ্ছে...");
        new Thread(new Runnable(){public void run(){
            final String r=WeatherEngine.check(MainActivity.this);
            Scheduler.schedule(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){
                refreshUi();
                if("alert".equals(r)) statusTv.setText("হঠাৎ বদল ধরা পড়েছে, অ্যালার্ট পাঠানো হয়েছে।");
                else if("ok".equals(r)) statusTv.setText("চেক শেষ। হঠাৎ কোনো বদল নেই, তাই নোটিফিকেশন পাঠানো হয়নি।");
                else statusTv.setText("ইন্টারনেটে সমস্যা। আগের তথ্যই দেখানো হচ্ছে।");
            }});
        }}).start();
    }
    // Fresh fix only: collect GPS+network fixes up to 20s, take best accuracy.
    // Never save default/stale Dhaka and claim success. On failure keep old location.
    void updateLocation(){
        requestPerms();
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED
           && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            statusTv.setText("আগে লোকেশন অনুমতি দাও।"); return;
        }
        final LocationManager lm=(LocationManager)getSystemService(LOCATION_SERVICE);
        boolean gps=false,net=false;
        try{gps=lm.isProviderEnabled(LocationManager.GPS_PROVIDER);}catch(Exception e){}
        try{net=lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);}catch(Exception e){}
        if(!gps&&!net){
            statusTv.setText("লোকেশন OFF আছে। ফোনের Location ON করে আবার এই বাটনে চাপ দাও।"); return;
        }
        statusTv.setText("লোকেশন খোঁজা হচ্ছে... একটু অপেক্ষা করো (সর্বোচ্চ ২০ সেকেন্ড)।");
        final Location[] best=new Location[1];
        final boolean[] done=new boolean[1];
        final Handler handler=new Handler(Looper.getMainLooper());
        // Seed only with a very recent, accurate last-known fix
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
                statusTv.setText("লোকেশন পাওয়া যায়নি। Location ON আছে কিনা দেখো, জানালার কাছে বা বাইরে গিয়ে আবার চেষ্টা করো। আগের লোকেশনই রাখা হয়েছে।");
                return;
            }
            statusTv.setText("লোকেশন পাওয়া গেছে, জায়গার নাম খোঁজা হচ্ছে...");
            new Thread(new Runnable(){public void run(){
                WeatherEngine.saveLocation(MainActivity.this,loc);
                WeatherEngine.check(MainActivity.this);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUi();
                    statusTv.setText("মূল লোকেশন সেট হয়েছে: "+pr.getString("place","")+"। এখন লোকেশন OFF রাখলেও এই জায়গার আপডেট আসবে।");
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
        }catch(Exception e){ statusTv.setText("লোকেশন পাওয়া যায়নি। আবার চেষ্টা করো।"); return; }
        handler.postDelayed(finish,20000);
    }
}
