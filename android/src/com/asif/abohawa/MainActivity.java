package com.asif.abohawa;
import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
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
    @Override public boolean onKeyDown(int keyCode,KeyEvent e){
        if(keyCode==KeyEvent.KEYCODE_VOLUME_UP
                ||keyCode==KeyEvent.KEYCODE_VOLUME_DOWN){
            if(DirectSound.stopSev3Loop()) return true;
        }
        return super.onKeyDown(keyCode,e);
    }
    static final int BLACK=0xFF000000;
    static final int CARD=0xFF111111;
    static final int LABEL=0xFFCFCFCF;   // monochrome labels (v19)
    static final int MUTED=0xFFBDBDBD;
    static final int SUB=0xFF9A9A9A;
    // v4.74 Home flagship neutral system (zero blue tint)
    static final int HOME_PRI=0xFFEDEDED;
    static final int HOME_SEC=0xFF949494;
    static final int HOME_DIM=0xFF6E6E6E;
    static final int HOME_CORAL=0xFFE05B5B;

    SharedPreferences pr;
    LinearLayout root, content;
    TextView statusTv, rainbowStatusTv, weatherApiStatusTv, openWeatherStatusTv, waqiStatusTv, barikoiStatusTv, xweatherStatusTv, googleStatusTv, pushStatusTv, appSecretStatusTv;
    Button updateBtn;
    LocationListener listener;
    boolean setupOpen=false;
    FrameLayout frame;
    LinearLayout menuPanel;
    TextView bgInfoTv;
    View menuScrim;
    ScrollView menuScroll, searchScroll, salatScroll, settingsScroll, testScroll, selfTestScroll, safeScroll, radarScroll, hostScroll, channelScroll, pendingScroll, listenerScroll, soundScroll, dayScroll;
    LinearLayout dayBody;
    // Back navigation stack: one step at a time to homepage
    // (subpage -> Test -> Settings -> menu -> home), never
    // one click straight home from a deep page.
    final java.util.ArrayDeque<ScrollView> panelStack=new java.util.ArrayDeque<>();
    TextView channelStatusTv, pendingStatusTv, listenerStatusTv, soundStatusTv, volumeLabelTv;
    PremiumViews.VolumeBarView volumeBar;
    final Handler volumeSyncHandler=new Handler(Looper.getMainLooper());
    Runnable volumeSync=null; int lastVolumePct=-1;
    RadarView radarView; TextView radarStatusTv; int radarGen=0;
    View calIconView; // v4.71 homepage calendar icon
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
    boolean radarSatelliteLayer=false; // actual layer shown (incl. fallback)
    LinearLayout radarLegendRow, radarZoomRow, radarTickRow;
    int radarTickCount=-1;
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
    volatile boolean autoRefreshing=false;
    Handler locFinishHandler=null; Runnable locFinish=null;
    int searchGen=0; final Object searchLock=new Object(); int lastUiHash=0;
    boolean routeMode=true; String googleSession=null; TextView modeRouteTv, modeSearchTv, departPill;
    LinearLayout recentBox; final Handler searchHandler=new Handler(Looper.getMainLooper());
    Runnable liveRunnable;
    static final java.util.Map<String,Typeface> TF_CACHE=new java.util.HashMap<>();
    TextView popupTv; final Handler popupHandler=new Handler(Looper.getMainLooper());
    int syntheticSeq=0; String retentionTimeline="";
    final java.util.Map<Integer,String> retentionBySeq=
        new java.util.HashMap<>(); TextView retentionTv;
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
    float dpf(float v){ return v*getResources().getDisplayMetrics().density; }
    int hairline(){ return Math.max(1,Math.round(getResources().getDisplayMetrics().density*0.8f)); }
    GradientDrawable cardBg(){
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF171717,0xFF0D0D0D});
        g.setCornerRadius(dp(20));
        g.setStroke(hairline(),Color.argb(36,255,255,255)); // hairline white
        return g;
    }
    // v4.74 Home flagship: flat neutral graphite card
    // #0A0A0A, whisper border #242424, no glossy gradient,
    // no bluish tint (v4.70 glass gradient removed).
    GradientDrawable glassCardBg(){
        GradientDrawable g=new GradientDrawable();
        g.setColor(0xFF0A0A0A);
        g.setCornerRadius(dp(20));
        g.setStroke(Math.max(1,dp(1)),0xFF242424);
        return g;
    }
    // v4.74 condition pill: flat inner surface #121212,
    // neutral border #262626 (single condition label).
    GradientDrawable pillGlassBg(boolean emerg){
        GradientDrawable g=new GradientDrawable();
        g.setColor(0xFF121212);
        g.setCornerRadius(dp(999));
        g.setStroke(Math.max(1,dp(1)),emerg?0xFFFF453A:0xFF262626);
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
        t.setFontFeatureSettings("tnum"); // v4.74 tabular numerals
        t.setLineSpacing(dp(2),1.0f);
        return t;
    }
    // Invisible hit expansion to a full 48dp target without
    // changing the locked visual size/position. The delegate
    // sits on the nearest ancestor that can actually contain a
    // 48dp rect around the view (the immediate parent often
    // cannot: e.g. a seg/chip row is only as tall as the pill,
    // so clamping to the parent made 48dp unreachable). The
    // rect is computed from live positions on ACTION_DOWN, so
    // scroll/ancestor shifts can never stale it; real child
    // bounds still win over an expanded rect (children are
    // dispatched before the host's delegate), so expansion only
    // captures otherwise-dead space. No cap: the rect reaches
    // 48dp whenever some ancestor inside the same scroll
    // container has room, shifting back inside that ancestor
    // at edges while still containing the view centre.
    static class MultiTouchDelegate extends android.view.TouchDelegate{
        final java.util.ArrayList<View> views=
            new java.util.ArrayList<>();
        final View host; int targetPx=0;
        View targeted=null; int targetedOx=0, targetedOy=0;
        MultiTouchDelegate(View host,int targetPx){
            super(new android.graphics.Rect(),host);
            this.host=host; this.targetPx=targetPx; }
        void put(View v,int targetPx){
            this.targetPx=targetPx;
            if(!views.contains(v)) views.add(v); }
        void remove(View v){ views.remove(v); }
        // Expanded rect of v in host coords, or null if v is
        // gone/detached. Also returns v's origin via origin[].
        android.graphics.Rect rectFor(View v,int[] origin){
            if(v.getVisibility()!=View.VISIBLE
                    ||v.getParent()==null||v.getWidth()==0
                    ||v.getHeight()==0) return null;
            int[] hl=new int[2], vl=new int[2];
            host.getLocationOnScreen(hl);
            v.getLocationOnScreen(vl);
            int ox=vl[0]-hl[0], oy=vl[1]-hl[1];
            origin[0]=ox; origin[1]=oy;
            int rw=Math.max(v.getWidth(),targetPx);
            int rh=Math.max(v.getHeight(),targetPx);
            int left=ox-(rw-v.getWidth())/2;
            int top=oy-(rh-v.getHeight())/2;
            // Shift back inside the host at edges, but only
            // while the rect still contains the view centre
            // (a scrolled-out view must never capture touches
            // at the host edge).
            if(left<0) left=0;
            if(top<0) top=0;
            if(left+rw>host.getWidth()) left=host.getWidth()-rw;
            if(top+rh>host.getHeight()) top=host.getHeight()-rh;
            int cx=ox+v.getWidth()/2, cy=oy+v.getHeight()/2;
            if(cx<left||cx>=left+rw) left=ox-(rw-v.getWidth())/2;
            if(cy<top||cy>=top+rh) top=oy-(rh-v.getHeight())/2;
            return new android.graphics.Rect(left,top,left+rw,top+rh);
        }
        public boolean onTouchEvent(MotionEvent e){
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_DOWN){
                targeted=null;
                int[] origin=new int[2];
                double best=Double.MAX_VALUE; // nearest centre wins
                for(int k=0;k<views.size();k++){
                    View cand=views.get(k);
                    android.graphics.Rect r=rectFor(cand,origin);
                    if(r!=null&&r.contains((int)e.getX(),
                            (int)e.getY())){
                        double dx=e.getX()-(origin[0]+cand.getWidth()/2.0);
                        double dy=e.getY()-(origin[1]+cand.getHeight()/2.0);
                        double dist=dx*dx+dy*dy;
                        if(dist<best){ best=dist; targeted=cand;
                            targetedOx=origin[0];
                            targetedOy=origin[1]; }
                    }
                }
                if(targeted==null) return false;
            }
            if(targeted==null) return false;
            MotionEvent c=MotionEvent.obtain(e);
            c.setLocation(e.getX()-targetedOx,
                e.getY()-targetedOy);
            boolean hit=targeted.dispatchTouchEvent(c);
            c.recycle();
            if(act==MotionEvent.ACTION_UP
                    ||act==MotionEvent.ACTION_CANCEL) targeted=null;
            return hit;
        }
    }
    final java.util.Set<View> touchExpanded=
        java.util.Collections.newSetFromMap(
            new java.util.WeakHashMap<View,Boolean>());
    // Weak value too: a strong host ref would keep the whole
    // detached tree (host -> ... -> view key) alive forever.
    final java.util.WeakHashMap<View,
        java.lang.ref.WeakReference<View>> touchHost=
        new java.util.WeakHashMap<>();
    void expandTouch(final View v){
        // Retry on every layout: a pre-layout or GONE view has
        // no size yet, and the old one-shot post() silently
        // gave up. The listener is registered once per view.
        if(touchExpanded.add(v)){
            v.addOnLayoutChangeListener(
                new View.OnLayoutChangeListener(){
                public void onLayoutChange(View vv,int l,int t,
                        int r,int b,int ol,int ot,int orr,int ob){
                    applyExpandTouch(vv); }});
        }
        v.post(new Runnable(){ public void run(){
            applyExpandTouch(v); }});
    }
    void applyExpandTouch(View v){
        if(v.getWidth()==0||v.getHeight()==0
                ||!(v.getParent() instanceof View)) return;
        int target=dp(48);
        // Ancestor chain inside the same scroll container:
        // crossing a ScrollView would make host coords depend
        // on scroll position, so stop at its content root.
        java.util.ArrayList<View> chain=
            new java.util.ArrayList<>();
        View anc=(View)v.getParent();
        while(anc!=null){
            if(anc instanceof ScrollView
                    ||anc instanceof HorizontalScrollView) break;
            chain.add(anc);
            anc=anc.getParent() instanceof View
                ?(View)anc.getParent():null;
        }
        if(chain.isEmpty()) return;
        // v's bounds in each ancestor's coords, accumulated.
        View host=null; View fallback=null;
        int offX=v.getLeft(), offY=v.getTop();
        for(View a:chain){
            android.view.TouchDelegate cur=a.getTouchDelegate();
            boolean usable=cur==null
                ||cur instanceof MultiTouchDelegate;
            if(usable) fallback=a;
            int rw=Math.max(v.getWidth(),target);
            int rh=Math.max(v.getHeight(),target);
            int left=offX-(rw-v.getWidth())/2;
            int top=offY-(rh-v.getHeight())/2;
            if(left<0) left=0;
            if(top<0) top=0;
            if(left+rw>a.getWidth()) left=a.getWidth()-rw;
            if(top+rh>a.getHeight()) top=a.getHeight()-rh;
            int cx=offX+v.getWidth()/2, cy=offY+v.getHeight()/2;
            boolean fits=usable&&a.getWidth()>=rw
                &&a.getHeight()>=rh
                &&cx>=left&&cx<left+rw&&cy>=top&&cy<top+rh;
            if(fits){ host=a; break; }
            offX+=a.getLeft(); offY+=a.getTop();
        }
        if(host==null) host=fallback;
        if(host==null) return;
        java.lang.ref.WeakReference<View> prevRef=
            touchHost.get(v);
        View prev=prevRef!=null?prevRef.get():null;
        if(prev!=null&&prev!=host
                &&prev.getTouchDelegate()
                    instanceof MultiTouchDelegate)
            ((MultiTouchDelegate)prev.getTouchDelegate())
                .remove(v);
        android.view.TouchDelegate cur=host.getTouchDelegate();
        if(cur instanceof MultiTouchDelegate)
            ((MultiTouchDelegate)cur).put(v,target);
        else if(cur==null){
            MultiTouchDelegate m=
                new MultiTouchDelegate(host,target);
            m.put(v,target); host.setTouchDelegate(m);
        } else return; // foreign delegate appeared; leave it
        touchHost.put(v,
            new java.lang.ref.WeakReference<View>(host));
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
        expandTouch(r); // 42dp visual row, 48dp hit, visual unchanged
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
    // v4.90 big status text behind a tap row: default hidden,
    // tap expands, tap again collapses. Text itself unchanged.
    LinearLayout detailToggle(String title,final TextView body,
            final Runnable refresh){
        body.setVisibility(View.GONE); // v4.90 default hidden
        LinearLayout r=menuRow(title,new View.OnClickListener(){
            public void onClick(View v){
                boolean open=body.getVisibility()!=View.VISIBLE;
                body.setVisibility(open?View.VISIBLE:View.GONE);
                if(open&&refresh!=null) refresh.run();
                if(v instanceof LinearLayout
                        &&((LinearLayout)v).getChildCount()>1){
                    View ch=((LinearLayout)v).getChildAt(1);
                    if(ch instanceof TextView)
                        ((TextView)ch).setText(open?"\u2304":"\u203A");
                }
            }});
        return r;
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
            return new SimpleDateFormat("dd/MM",Locale.ENGLISH).format(in.parse(date)); // v4.75 Bangladesh DD/MM
        }catch(Exception e){ return ""; }
    }
    // Single shared condition naming (WeatherEngine table).
    String shortCond(int code){
        return WeatherEngine.conditionName(code,true);
    }
    // Safe hour parse from an ISO time; -1 on any bad input
    // (a malformed cached time must never crash rendering).
    static int hourOf(String tm){
        try{
            if(tm==null||tm.length()<13) return -1;
            int hh=Integer.parseInt(tm.substring(11,13));
            return hh>=0&&hh<=23?hh:-1;
        }catch(Exception e){ return -1; }
    }
    // v4.40: summary from actual daytime hours (7 AM-3 PM), so a
    // sunny day never summarises as solid Cloudy.
    int[] daySummaryCode(java.util.List<JSONObject> hours,int fallback){
        // v4.89 home/detail same condition: daily Fog (45/48) stays Fog
        // in detail summary, never recounted as Cloudy.
        if(fallback==45||fallback==48) return new int[]{fallback,0};
        int clear=0,partly=0,cloudy=0,precip=0,n=0,precipCode=fallback;
        for(JSONObject h:hours){
            String tm=h.optString("time","");
            int hh=hourOf(tm);
            if(hh<7||hh>15) continue;
            int c=h.optInt("code",1); n++;
            if(c<=1)clear++; else if(c==2)partly++; else if(c==3||c==45||c==48)cloudy++;
            else { precip++; if(c>precipCode||precip==1)precipCode=c; }
        }
        if(n==0) return new int[]{fallback,0};
        if(precip>=3) return new int[]{precipCode,0};
        if(clear>=partly&&clear>=cloudy&&clear*2>=n) return new int[]{1,1}; // Mostly sunny
        if(cloudy>clear+partly) return new int[]{3,0};
        if(partly>=clear) return new int[]{2,0};
        return new int[]{clear>=cloudy?1:2,clear>=cloudy?1:0};
    }
    int minuteOfDay(String iso){
        try{ return Integer.parseInt(iso.substring(11,13))*60
            +Integer.parseInt(iso.substring(14,16)); }
        catch(Exception e){ return -1; }
    }
    String windDir(double deg){
        String[] d={"N","NE","E","SE","S","SW","W","NW"};
        return d[(int)Math.round(((deg%360)+360)%360/45.0)%8];
    }
    String uvLevel(double uv){
        if(uv<3)return "Low"; if(uv<6)return "Moderate"; if(uv<8)return "High";
        if(uv<11)return "Very high"; return "Extreme";
    }
    String aqiShort(int aqi){
        if(aqi<0)return "No data"; if(aqi<=50)return "Good"; if(aqi<=100)return "Moderate";
        if(aqi<=150)return "Sensitive"; if(aqi<=200)return "Unhealthy";
        if(aqi<=300)return "Very Unhealthy"; return "Hazardous";
    }
    // v4.74 Home human micro-cues (real values only)
    // v4.75 short Beaufort for compact cards: zero ellipsis.
    String beaufortShort(double kmh){
        if(kmh<1)return "Calm"; if(kmh<=11)return "Light";
        if(kmh<=19)return "Gentle"; if(kmh<=28)return "Moderate";
        if(kmh<=38)return "Fresh"; if(kmh<=49)return "Strong";
        if(kmh<=61)return "Near gale"; if(kmh<=74)return "Gale";
        if(kmh<=88)return "Strong gale"; if(kmh<=102)return "Storm";
        if(kmh<=117)return "Violent storm"; return "Hurricane";
    }
    String humidityCue(double h){
        if(h>=80)return "High \u00B7 Dewy"; if(h>=61)return "Humid";
        if(h>=40)return "Comfortable"; return "Dry";
    }
    String visibilityCue(double km){
        if(km>=30)return "Clear"; if(km>=10)return "Moderate";
        if(km>=2)return "Hazy"; return "Poor / Fog";
    }
    String dewCue(double d){
        if(d<13)return "Comfortable"; if(d<=15)return "Slightly humid";
        if(d<=18)return "Sticky"; return "Muggy";
    }
    String pressureCue(double hpa){
        if(hpa<=0)return "No data";
        if(hpa<1000)return "Low"; if(hpa>1025)return "High";
        return "Normal range";
    }
    // v4.74 smooth right-edge fade over a horizontal strip,
    // matching flat card #0A0A0A (no hard clipped column).
    View fadeRight(HorizontalScrollView hs){ return fadeRight(hs,36); }
    View fadeRight(HorizontalScrollView hs,int fadeDp){
        FrameLayout wrap=new FrameLayout(this);
        wrap.addView(hs,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        View fade=new View(this);
        // v4.75 fade starts earlier (wider, 4-stop) on 24h strip
        GradientDrawable fg=new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.argb(0,10,10,10),Color.argb(90,10,10,10),
                Color.argb(190,10,10,10),0xFF0A0A0A});
        fade.setBackground(fg); fade.setClickable(false);
        FrameLayout.LayoutParams flp=new FrameLayout.LayoutParams(dp(fadeDp),
            ViewGroup.LayoutParams.MATCH_PARENT);
        flp.gravity=Gravity.RIGHT;
        wrap.addView(fade,flp);
        // Fade only while more content is actually to the
        // right; at the end (or no overflow) it hid real data.
        final View fadeV=fade;
        final Runnable updFade=new Runnable(){ public void run(){
            fadeV.setVisibility(hs.canScrollHorizontally(1)
                ?View.VISIBLE:View.GONE); }};
        hs.setOnScrollChangeListener(new View.OnScrollChangeListener(){
            public void onScrollChange(View v,int x,int y,int ox,int oy){
                updFade.run(); }});
        hs.post(updFade);
        hs.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){
            public void onLayoutChange(View v,int l,int t,int r,int b,
                    int ol,int ot,int orr,int ob){ updFade.run(); }});
        return wrap;
    }
    // v4.74 Home metric card: equal height, value/unit split
    // (unit ~60% scale, #949494), aligned baselines.
    LinearLayout homeDetailCard(String title,String big,String sub,boolean compact){
        return homeDetailCard(title,big,sub,compact,-1);
    }
    LinearLayout homeDetailCard(String title,String big,String sub,boolean compact,int aqi){
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glassCardBg());
        c.setPadding(dp(compact?9:14),dp(12),dp(compact?9:14),dp(12));
        c.setMinimumHeight(dp(98));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            0,ViewGroup.LayoutParams.WRAP_CONTENT,1);
        lp.setMargins(dp(3),dp(3),dp(3),dp(3));
        c.setLayoutParams(lp);
        TextView lab=tv(title.toUpperCase(Locale.ENGLISH),compact?10:12,HOME_SEC,3);
        lab.setLetterSpacing(compact?0.01f:0.12f);
        lab.setSingleLine(true); lab.setEllipsize(TextUtils.TruncateAt.END);
        lab.setMinHeight(dp(16));
        lab.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        c.addView(lab);
        String val=big,unit="";
        String[] units={" km/h"," hPa"," mm"," km","%","\u00B0"};
        for(String u:units) if(big.endsWith(u)&&big.length()>u.length()){
            val=big.substring(0,big.length()-u.length()); unit=u.trim(); break; }
        LinearLayout vrow=new LinearLayout(this);
        vrow.setOrientation(LinearLayout.HORIZONTAL);
        vrow.setGravity(Gravity.BOTTOM);
        vrow.setMinimumHeight(dp(32));
        vrow.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        int size=compact?22:26;
        TextView b=tv(val,size,HOME_PRI,2);
        b.setSingleLine(true); b.setEllipsize(TextUtils.TruncateAt.END);
        vrow.addView(b);
        if(unit.length()>0){
            TextView un=tv(unit,Math.round(size*0.6f),HOME_SEC,2);
            un.setPadding(dp("%".equals(unit)||"\u00B0".equals(unit)?0:3),0,0,dp(3)); un.setSingleLine(true); // v4.75 tight %
            vrow.addView(un);
        }
        c.addView(vrow);
        if(aqi>=0){
            // v4.74 AQI 6-segment EPA hairline bar; coral
            // #E05B5B active segment ONLY at AQI >= 151.
            LinearLayout bar=new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,dp(9)));
            bar.setPadding(0,dp(3),0,dp(2));
            int seg=aqi<=50?0:aqi<=100?1:aqi<=150?2:aqi<=200?3:aqi<=300?4:5;
            for(int i=0;i<6;i++){
                View sv=new View(this);
                int col=i!=seg?0xFF222222:(aqi>=151?HOME_CORAL:HOME_PRI);
                GradientDrawable sg=new GradientDrawable();
                sg.setColor(col); sg.setCornerRadius(dp(2));
                sv.setBackground(sg);
                LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(0,dp(4),1); // v4.75 AQI bar +1dp
                if(i>0)slp.setMargins(dp(2),0,0,0);
                sv.setLayoutParams(slp); bar.addView(sv);
            }
            c.addView(bar);
        }
        TextView s=tv(sub!=null?sub:"",compact?11:13,HOME_SEC,2);
        // Autosize pattern (as moon text): maxLines+no ellipsize.
        // setSingleLine(true) can suppress the shrink and hard-
        // clip instead. Full label always fits (e.g.
        // "NE \u00B7 Violent storm", "NE \u00B7 Gale"); compact
        // floor 7sp so the longest Beaufort label fits a
        // narrow card instead of borderline-clipping at 8sp.
        s.setMaxLines(1);
        s.setEllipsize(null);
        s.setAutoSizeTextTypeUniformWithConfiguration(
            compact?7:9,compact?11:13,1,
            android.util.TypedValue.COMPLEX_UNIT_SP);
        s.setMinHeight(dp(18));
        s.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        c.addView(s);
        return c;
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
        // Step 3: pre-create the quiet info channel at
        // startup so it exists (and is user-visible in
        // settings) before the first sev1 info post.
        WeatherEngine.ensureQuietChannel(this);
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
        buildDayPanel();

        refreshUi();
        if(saved!=null){
            radarZoom=Math.max(5,Math.min(7,
                saved.getInt("radarZoomState",radarZoom)));
            radarSpeedIdx=Math.max(0,Math.min(2,
                saved.getInt("radarSpeedState",radarSpeedIdx)));
            radarFullscreen=saved.getBoolean("radarFullState",false);
            radarSatellite=saved.getBoolean("radarSatState",radarSatellite);
            final int sy=saved.getInt("mainScrollY",0);
            if(sy>0&&mainScroll!=null) mainScroll.post(new Runnable(){
                public void run(){ mainScroll.scrollTo(0,sy); }});
            String vp=saved.getString("visiblePanel","");
            if("radar".equals(vp)) openRadar();
            else if("salat".equals(vp)) openSalat();
            else if("search".equals(vp)&&searchScroll!=null)
                showPanel(searchScroll);
        }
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
        }catch(Exception e){ netCb=null; }
        try{
            if(locReceiver==null){
                locReceiver=new BroadcastReceiver(){
                    public void onReceive(Context c,Intent i){
                        netHandler.postDelayed(new Runnable(){public void run(){
                            // Location just turned on: update place + data.
                            // (Never clear autoRefreshing here: a
                            // running auto-refresh owns that flag.)
                            new Thread(new Runnable(){public void run(){
                                try{WeatherEngine.check(MainActivity.this);}catch(Exception e){}
                                runOnUiThread(new Runnable(){public void run(){refreshUi();}});
                            }}).start();
                        }},2000);
                    }
                };
                registerReceiver(locReceiver,new IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION));
            }
        }catch(Exception e){ locReceiver=null; }
    }
    void unregisterAutoRefresh(){
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
            if(cm!=null&&netCb!=null) cm.unregisterNetworkCallback(netCb);
        }catch(Exception e){}
        netCb=null;
        try{ if(locReceiver!=null) unregisterReceiver(locReceiver); }catch(Exception e){}
        locReceiver=null;
    }
    // Foreground rollover: at midnight / sunrise / sunset the
    // day label, day-night icon, sun card and Salat highlight
    // must flip without waiting for a network refresh.
    final Handler rolloverHandler=new Handler(Looper.getMainLooper());
    Runnable rolloverRunnable=null;
    void scheduleRollover(){
        if(rolloverRunnable!=null)
            rolloverHandler.removeCallbacks(rolloverRunnable);
        long now=System.currentTimeMillis();
        Calendar mid=Calendar.getInstance();
        mid.add(Calendar.DAY_OF_YEAR,1);
        mid.set(Calendar.HOUR_OF_DAY,0); mid.set(Calendar.MINUTE,0);
        mid.set(Calendar.SECOND,2); mid.set(Calendar.MILLISECOND,0);
        long next=mid.getTimeInMillis();
        try{
            String u=pr.getString("uiData","");
            if(u.length()>0){
                JSONArray daily=new JSONObject(u).optJSONArray("daily");
                if(daily!=null) for(int i=0;i<daily.length();i++){
                    JSONObject d=daily.optJSONObject(i); if(d==null) continue;
                    long rise=parseIso(d.optString("sunrise",""));
                    long set=parseIso(d.optString("sunset",""));
                    if(rise>now&&rise<next) next=rise+1000;
                    if(set>now&&set<next) next=set+1000;
                }
            }
        }catch(Exception ignored){}
        rolloverRunnable=new Runnable(){ public void run(){
            lastUiHash=0; refreshUi();
            if(salatScroll!=null
                    &&salatScroll.getVisibility()==View.VISIBLE)
                loadSalat();
            if(resumed) scheduleRollover();
        }};
        rolloverHandler.postDelayed(rolloverRunnable,
            Math.max(1000L,next-now));
    }
    void stopRollover(){
        if(rolloverRunnable!=null)
            rolloverHandler.removeCallbacks(rolloverRunnable);
        rolloverRunnable=null;
    }
    // Recreation (font scale / locale) keeps scroll + radar state.
    protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        out.putInt("mainScrollY",mainScroll!=null?mainScroll.getScrollY():0);
        out.putInt("radarZoomState",radarZoom);
        out.putInt("radarSpeedState",radarSpeedIdx);
        out.putBoolean("radarFullState",radarFullscreen);
        out.putBoolean("radarSatState",radarSatellite);
        ScrollView vis=visiblePanel();
        out.putString("visiblePanel",vis==null?""
            :vis==radarScroll?"radar":vis==searchScroll?"search"
            :vis==dayScroll?"day":vis==salatScroll?"salat":"panel");
    }
    protected void onResume(){
        super.onResume(); try{BgTest.recoverIfExpired(this); AlarmTest.recoverIfExpired(this);}catch(Exception e){} resumed=true; if(calIconView!=null) calIconView.invalidate(); registerAutoRefresh(); startFloat(); if(ringView!=null) ringView.startRotation();
        // Returning from the installer: the update may now be installed.
        // Hide the banner at once if so, then recheck in the background.
        UpdateManager.clearStalePending(this);
        refreshUpdateBtn();
        refreshUi(); // day/night icon may have flipped while away
        scheduleRollover();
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
        if(radarScroll!=null&&radarScroll.getVisibility()==View.VISIBLE){ startRadarAnim();
            if(radarRefresh!=null){ radarHandler.removeCallbacks(radarRefresh);
                radarHandler.postDelayed(radarRefresh,60000); } }
        if(soundScroll!=null&&soundScroll.getVisibility()==View.VISIBLE)
            startVolumeSync();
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
        radarGen++; // in-flight radar load must not touch a dead UI
        if(radarRefresh!=null) radarHandler.removeCallbacks(radarRefresh);
        radarRefresh=null;
        stopVolumeSync();
        if(popupHide!=null) popupHandler.removeCallbacks(popupHide);
        if(liveRunnable!=null) searchHandler.removeCallbacks(liveRunnable);
        netHandler.removeCallbacksAndMessages(null);
        if(locFinishHandler!=null&&locFinish!=null)
            locFinishHandler.removeCallbacks(locFinish);
        locating=false;
        stopRadarAnim();
        if(moonView!=null) moonView.stopBreathing();
        super.onDestroy();
    }
    protected void onPause(){
        super.onPause(); unregisterAutoRefresh(); resumed=false;
        stopRollover();
        stopVolumeSync(); // v4.94 no 500ms loop in background
        if(radarRefresh!=null)
            radarHandler.removeCallbacks(radarRefresh);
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
    // v4.94 phase4 rotation/resize: configChanges stops
    // recreation, so width-baked sizes must recompute here.
    void resizeRadar(){
        if(radarView==null) return;
        int side2=dp((int)(getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density)-24);
        int hgt=(int)(getResources().getDisplayMetrics().heightPixels
            *(radarFullscreen?0.74f:0.58f));
        LinearLayout.LayoutParams lp=
            new LinearLayout.LayoutParams(side2,hgt);
        lp.setMargins(0,dp(8),0,dp(6));
        radarView.setLayoutParams(lp);
    }
    void resizePanel(ScrollView sv,int widthDp){
        if(sv==null) return;
        float screenDp=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        int w=Math.min(widthDp,Math.max(110,(int)screenDp-28));
        ViewGroup.LayoutParams lp=sv.getLayoutParams();
        if(lp!=null){ lp.width=dp(w); sv.setLayoutParams(lp); }
    }
    public void onConfigurationChanged(
            android.content.res.Configuration cfg){
        super.onConfigurationChanged(cfg);
        final int sy=mainScroll!=null?mainScroll.getScrollY():0;
        lastUiHash=0; refreshUi();
        resizeRadar();
        resizePanel(menuScroll,140);
        resizePanel(salatScroll,192);
        if(mainScroll!=null) mainScroll.post(new Runnable(){
            public void run(){ mainScroll.scrollTo(0,sy); }});
    }
    // Pull down anywhere from the top: refresh + location update, only on pull.
    // Nothing visible before the pull (no icon, no text).
    public boolean dispatchTouchEvent(MotionEvent e){
        // v4.89: ANY open panel (incl. day detail) blocks homepage
        // pull-refresh, so fast fling up in Tomorrow never triggers
        // refresh/location popup inside the panel.
        boolean panelOpen=visiblePanel()!=null;
        if(panelOpen||mainScroll==null) return super.dispatchTouchEvent(e);
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                pullDownX=e.getX(); pullDownY=e.getY(); pulling=false; pullOffset=0;
                pullPointerId=e.getPointerId(0);
                if(root!=null) root.animate().cancel();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                // Second finger mid-pull: abort cleanly instead
                // of jumping / refreshing on a two-finger gesture.
                if(pulling){
                    pulling=false; pullOffset=0; pullPointerId=-1;
                    if(root!=null) root.animate().translationY(0).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
                    if(pullSpinner!=null){ pullSpinner.setVisibility(View.GONE); pullSpinner.setAlpha(0f); }
                    return true;
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if(e.getPointerId(e.getActionIndex())==pullPointerId){
                    pulling=false; pullOffset=0; pullPointerId=-1;
                    if(root!=null) root.animate().translationY(0).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
                    if(pullSpinner!=null){ pullSpinner.setVisibility(View.GONE); pullSpinner.setAlpha(0f); }
                    return true;
                }
                break;
            case MotionEvent.ACTION_MOVE:{
                int pi=pullPointerId>=0?e.findPointerIndex(pullPointerId):0;
                if(pi<0){ // tracked finger gone: never jump to finger 0
                    if(pulling) return true;
                    break;
                }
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
        if(locOff&&visiblePanel()==null) showPopup("Please turn your location on"); // v4.89 homepage only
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
            searchScroll,dayScroll};
        for(ScrollView p:all)
            if(p!=null&&p.getVisibility()==View.VISIBLE) return p;
        return null;
    }
    void hidePanels(){
        stopRadarAnim();
        stopVolumeSync();
        if(moonView!=null) moonView.stopBreathing();
        ScrollView[] all={menuScroll,settingsScroll,testScroll,
            selfTestScroll,safeScroll,hostScroll,channelScroll,
            pendingScroll,listenerScroll,soundScroll,salatScroll,radarScroll,
            searchScroll,dayScroll};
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
        else if(prev==soundScroll){ refreshSoundStatus(); startVolumeSync(); }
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
        boolean muted=!ge&&EmergencyCoordinator.isWindowOpen(MainActivity.this)
            &&EmergencyCoordinator.isDismissed(this);
        if(ringView!=null) ringView.setEmergency(ge);
        // EMERGENCY pill instant update, refresh chara.
        if(emergPillTv!=null){
            emergPillTv.setText(ge?"EMERGENCY":muted?"MUTED":emergPillNormal);
            emergPillTv.setTextColor(ge?0xFFFF453A:muted?0xFF949494:Color.WHITE);
            emergPillTv.setBackground(pillGlassBg(ge));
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
    // Step 1 phone proof only: same notification path as a
    // real alert, but control id + test body + nonNormal keep
    // it out of pending, dedupe and normal-weather replace.
    void syntheticWeatherTest(String hazard,int id,
            String body,long expiryMs){
        syntheticWeatherTest("Weather suddenly changed",
            hazard,id,body,expiryMs);
    }
    void syntheticWeatherTest(String title,String hazard,
            final int id,String body,long expiryMs){
        try{
            NotificationManager nm=(NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
            if(nm!=null&&Build.VERSION.SDK_INT>=23){
                for(android.service.notification.StatusBarNotification sbn:
                        nm.getActiveNotifications()){
                    String tag=sbn.getTag();
                    if(tag!=null&&tag.startsWith(
                            "control:synthetic-weather:")){
                        WeatherEngine.invalidateRetentionSlot(
                            tag,sbn.getId());
                        nm.cancel(tag,sbn.getId());
                    }
                }
            }
        }catch(Throwable ignored){}
        final long now=System.currentTimeMillis();
        final int seq=++syntheticSeq;
        final String controlId="control:synthetic-weather:"
            +hazard+":"+now;
        final String expectedTitle=title.equals("BMD warning")
            ?title:WeatherEngine.titleForHazard(hazard,title);
        WeatherEngine.AlertMeta meta=new WeatherEngine.AlertMeta(
            hazard,now,now+expiryMs,true)
            .explicit(hazard,now+expiryMs);
        retentionTimeline="#"+seq+" "+expectedTitle
            +" id="+id+" tag=..."+now+" cb=waiting";
        WeatherEngine.notifyAlertSevMeta(this,title,
            body,id,2,controlId,
            new Runnable(){public void run(){
                retentionTimeline="#"+seq+" "+expectedTitle
                    +" id="+id+" tag=..."+now
                    +" cb=delivered@"
                    +(System.currentTimeMillis()-now)+"ms";
                android.util.Log.i("InstaweatherRetention",
                    retentionTimeline);
            }},
            new Runnable(){public void run(){
                retentionTimeline="#"+seq+" "+expectedTitle
                    +" id="+id+" tag=..."+now
                    +" cb=failed@"
                    +(System.currentTimeMillis()-now)+"ms";
                android.util.Log.i("InstaweatherRetention",
                    retentionTimeline);
            }},now,meta);
        showPopup(expiryMs<=0
            ?"Expired synthetic test skipped. No notification posted."
            :"Synthetic test #"+seq+" sent. Wait for retention result.");
        if(expiryMs>0){
            Handler h=new Handler(Looper.getMainLooper());
            h.postDelayed(new Runnable(){public void run(){
                retentionCheck(seq,controlId,id,expectedTitle,"500ms");
            }},500);
            h.postDelayed(new Runnable(){public void run(){
                retentionCheck(seq,controlId,id,expectedTitle,"2s");
            }},2000);
            h.postDelayed(new Runnable(){public void run(){
                retentionCheck(seq,controlId,id,expectedTitle,"10s");
            }},10000);
        }
    }
    // Step 2 phone proof: post -> silent update in place ->
    // cancel removes the tray alert. Same eventId throughout.
    void syntheticStep2Test(String action){
        final int id=720010;
        final long now=System.currentTimeMillis();
        // Each alert press is a NEW episode: reusing one
        // fixed eventId meant the cancel tombstone (6h
        // floor for non-local ids) silently blocked every
        // later test alert. Update/cancel act on the
        // stored current episode.
        SharedPreferences pr=getSharedPreferences(
            WeatherEngine.PREFS,MODE_PRIVATE);
        String stored=pr.getString("step2TestEventId",
            "control:synthetic-weather:step2");
        if("cancel".equals(action)){
            boolean known=WeatherEngine.cancelEventTray(
                this,stored,null,now+3600*1000L);
            showPopup(known
                ?"Step 2 cancel sent. Tray alert removed."
                :"Step 2 cancel sent. No active test alert.");
            return;
        }
        boolean update="update".equals(action);
        // Update with no live episode (never posted, or
        // already cancelled) would be tombstone-blocked
        // and post nothing: send a fresh alert instead.
        if(update&&WeatherEngine.activeEvent(this,stored)
                ==null) update=false;
        final String eventId;
        if(update){
            eventId=stored;
        }else{
            // Clear any previous test episode first so
            // test alerts never stack in the tray.
            WeatherEngine.cancelEventTray(
                this,stored,null,now+3600*1000L);
            int seq=pr.getInt("step2TestSeq",0)+1;
            eventId="control:synthetic-weather:step2:"
                +now+"-"+seq;
            pr.edit().putString("step2TestEventId",eventId)
                .putInt("step2TestSeq",seq).apply();
        }
        final String controlId=eventId;
        // Update arrives under a NEW tag/id like a real
        // server send; it must reuse the recorded slot.
        String postTag=controlId; int postId=id;
        if(update){
            org.json.JSONObject active=
                WeatherEngine.activeEvent(this,eventId);
            if(active!=null
                    &&active.optString("tag","").length()>0
                    &&active.optInt("nid",0)!=0){
                postTag=active.optString("tag","");
                postId=active.optInt("nid",0);
            }else{ postTag=controlId+"-u"; postId=id+1; }
        }
        WeatherEngine.AlertMeta meta=new WeatherEngine.AlertMeta(
            "fog_now",now,now+2*3600*1000L,true)
            .explicit("fog_now",now+2*3600*1000L)
            .event(eventId,update?"update-silent":"",
                "fog");
        WeatherEngine.notifyAlertSevMeta(this,
            "Weather suddenly changed",
            update?"Test alert updated. Dense fog clearing in Munshiganj."
                :"Test alert. Dense fog in Munshiganj now 19\u00b0C, Fog.",
            postId,2,postTag,null,null,now,meta);
        showPopup(update
            ?"Step 2 update sent. Same tray alert, new text, no sound."
            :"Step 2 test alert sent.");
    }
    void retentionCheck(int seq,String controlId,int id,
            String expectedTitle,String when){
        String result;
        try{
            NotificationManager nm=(NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
            boolean present=false; int total=0;
            StringBuilder others=new StringBuilder();
            if(nm!=null&&Build.VERSION.SDK_INT>=23){
                android.service.notification.StatusBarNotification[]
                    act=nm.getActiveNotifications();
                if(act!=null){
                    total=act.length;
                    for(android.service.notification
                            .StatusBarNotification sbn:act){
                        if(sbn==null) continue;
                        if(controlId.equals(sbn.getTag())
                                &&sbn.getId()==id) present=true;
                        else if(others.length()<180
                                &&sbn.getNotification()!=null
                                &&sbn.getNotification().extras!=null){
                            CharSequence t=sbn.getNotification()
                                .extras.getCharSequence(
                                    Notification.EXTRA_TITLE);
                            others.append(" [").append(sbn.getId())
                                .append(" ").append(t).append("]");
                        }
                    }
                }
            }
            result=when+"="+(present?"PRESENT":"GONE")
                +" enabled="+(nm!=null
                    &&(Build.VERSION.SDK_INT<24
                    ||nm.areNotificationsEnabled()))
                +" total="+total+others;
        }catch(Throwable t){
            result=when+"=ERROR "+t.getClass().getSimpleName();
        }
        String base=retentionBySeq.get(seq);
        if(base==null) base=retentionTimeline;
        try{
            String del=getSharedPreferences(WeatherEngine.PREFS,
                MODE_PRIVATE).getString("retentionDeletes","");
            for(String rec:del.split(";")){
                String[] f=rec.split("\\|");
                if(f.length==5&&controlId.equals(f[0])
                        &&base.indexOf("deleted@")<0){
                    base+=" | deleted@"
                        +(Long.parseLong(f[3])
                        -Long.parseLong(f[4]))+"ms";
                    break;
                }
            }
        }catch(Exception ignored){}
        try{
            String rs=getSharedPreferences(WeatherEngine.PREFS,
                MODE_PRIVATE).getString("retentionReasons","");
            for(String rec:rs.split(";")){
                String[] f=rec.split("\\|");
                if(f.length==5&&controlId.equals(f[0])
                        &&base.indexOf("reason=")<0){
                    base+=" | reason="+f[2]
                        +" removed@"+f[3]+"ms";
                    break;
                }
            }
            String oc=getSharedPreferences(WeatherEngine.PREFS,
                MODE_PRIVATE).getString(
                "retentionOwnCancel","");
            String[] of=oc.split("\\|");
            if(of.length==3&&controlId.equals(of[0])
                    &&base.indexOf("ownCancel")<0)
                base+=" | ownCancel=true";
        }catch(Exception ignored){}
        base+=" | "+result;
        retentionBySeq.put(seq,base);
        retentionTimeline=base;
        android.util.Log.i("InstaweatherRetention",base);
        String wd=getSharedPreferences(WeatherEngine.PREFS,
            MODE_PRIVATE).getString("retentionWdStatus","");
        if(retentionTv!=null) retentionTv.setText(
            base+(wd.length()>0?"\n"+wd:""));
    }
    // Isolated icon-display proof only. Real alerts still use
    // WeatherEngine.notifyAlertSevMeta unchanged.
    void syntheticFogIconTest(){
        long now=System.currentTimeMillis();
        long expiresAt=now+2*3600*1000L;
        int id=720011;
        String controlId="control:synthetic-weather:fog_now:"
            +"big-picture:"+now;
        String body="Test alert. Dense fog in Munshiganj now "
            +"19\u00b0C, Fog.";
        String action="Visibility low. Drive slowly.";
        String dispBody=body+"\n"+action;
        Bitmap bmp=BitmapFactory.decodeResource(getResources(),
            R.drawable.ic_notif_dense_fog);
        String bmpInfo=bmp==null?"bitmap=null"
            :"bitmap="+bmp.getWidth()+"x"+bmp.getHeight();
        android.util.Log.i("InstaweatherIconTest",
            "bigpicture "+bmpInfo);
        try{
            WeatherEngine.ensureDirectChannels(this);
            Intent i=new Intent(this,MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                |Intent.FLAG_ACTIVITY_CLEAR_TOP
                |Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.setData(Uri.parse("abohawa://alert/"
                +Uri.encode(controlId)));
            PendingIntent pi=PendingIntent.getActivity(this,id,i,
                PendingIntent.FLAG_UPDATE_CURRENT
                |PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b=new Notification.Builder(this,
                WeatherEngine.DIRECT_CHANNEL);
            b.setSmallIcon(R.drawable.ic_launcher)
             .setContentTitle("Dense fog")
             .setContentText(dispBody)
             .setContentIntent(pi)
             .setAutoCancel(true)
             .setPriority(Notification.PRIORITY_HIGH)
             .setCategory(Notification.CATEGORY_ALARM)
             .setVisibility(Notification.VISIBILITY_PUBLIC)
             .setWhen(now)
             .setShowWhen(true)
             .setTimeoutAfter(expiresAt-now);
            if(bmp!=null){
                Bitmap small=bmp;
                if(bmp.getWidth()>128||bmp.getHeight()>128)
                    small=Bitmap.createScaledBitmap(
                        bmp,128,128,true);
                b.setLargeIcon(small);
                Notification.BigPictureStyle style=
                    new Notification.BigPictureStyle()
                        .bigPicture(bmp)
                        .bigLargeIcon(small)
                        .setBigContentTitle("Dense fog")
                        .setSummaryText(dispBody);
                if(Build.VERSION.SDK_INT>=31)
                    style.showBigPictureWhenCollapsed(true);
                b.setStyle(style);
            }
            b.getExtras().putString("hazard","fog_now");
            b.getExtras().putLong("createdAt",now);
            b.getExtras().putLong("expiresAt",expiresAt);
            b.getExtras().putBoolean("nonNormal",true);
            b.getExtras().putInt("sev",2);
            NotificationManager nm=(NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
            if(nm==null) throw new IllegalStateException(
                "NotificationManager unavailable");
            WeatherEngine.applyUniqueGroup(b,controlId+":"+id);
            PushReceiver.recordOwnNotif(this,controlId,id);
            nm.notify(controlId,id,b.build());
            showPopup("BigPicture fog test sent. "
                +bmpInfo+". Pull down notifications.");
        }catch(Throwable t){
            android.util.Log.e("InstaweatherIconTest",
                "post failed "+bmpInfo,t);
            showPopup("Icon test failed. "+bmpInfo+". "
                +t.getClass().getSimpleName());
        }
    }

    void retentionVariantTest(final String mode){
        final long clickAt=System.currentTimeMillis();
        final int seq=++syntheticSeq;
        final int id="nosound".equals(mode)?720021
            :"ongoing".equals(mode)?720022
            :"delayed".equals(mode)?720023:720024;
        final String controlId="control:synthetic-weather:"
            +"retention:"+mode+":"+clickAt;
        Runnable post=new Runnable(){public void run(){
            long now=System.currentTimeMillis();
            retentionTimeline="#"+seq+" Retention "+mode
                +" id="+id+" tag=..."+clickAt
                +" cb=posted@"+(now-clickAt)+"ms";
            retentionBySeq.put(seq,retentionTimeline);
            try{
                WeatherEngine.ensureDirectChannels(
                    MainActivity.this);
                String channel=WeatherEngine.DIRECT_CHANNEL;
                if("default".equals(mode)
                        &&Build.VERSION.SDK_INT>=26){
                    channel="instaweather_retention_default_test";
                    NotificationManager nm0=(NotificationManager)
                        getSystemService(NOTIFICATION_SERVICE);
                    if(nm0!=null&&nm0.getNotificationChannel(
                            channel)==null){
                        android.app.NotificationChannel ch=
                            new android.app.NotificationChannel(
                            channel,"Retention Default Test",
                            NotificationManager.IMPORTANCE_DEFAULT);
                        ch.setSound(null,null);
                        nm0.createNotificationChannel(ch);
                    }
                }
                Intent i=new Intent(MainActivity.this,
                    MainActivity.class);
                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    |Intent.FLAG_ACTIVITY_CLEAR_TOP
                    |Intent.FLAG_ACTIVITY_SINGLE_TOP);
                i.setData(Uri.parse("abohawa://alert/"
                    +Uri.encode(controlId)));
                PendingIntent pi=PendingIntent.getActivity(
                    MainActivity.this,id,i,
                    PendingIntent.FLAG_UPDATE_CURRENT
                    |PendingIntent.FLAG_IMMUTABLE);
                Notification.Builder b=
                    new Notification.Builder(
                    MainActivity.this,channel);
                b.setSmallIcon(R.drawable.ic_launcher)
                 .setContentTitle("Dense fog")
                 .setContentText("Test alert. Dense fog retention "+mode+".")
                 .setStyle(new Notification.BigTextStyle()
                    .bigText("Test alert. Dense fog retention "+mode+"."))
                 .setContentIntent(pi)
                 .setAutoCancel(true)
                 .setPriority("default".equals(mode)
                    ?Notification.PRIORITY_DEFAULT
                    :Notification.PRIORITY_HIGH)
                 .setCategory(Notification.CATEGORY_ALARM)
                 .setVisibility(Notification.VISIBILITY_PUBLIC)
                 .setShowWhen(true);
                if("ongoing".equals(mode)) b.setOngoing(true);
                WeatherEngine.AlertMeta meta=
                    new WeatherEngine.AlertMeta("fog_now",now,
                    now+2*3600*1000L,true)
                    .explicit("fog_now",now+2*3600*1000L);
                WeatherEngine.applyUniqueGroup(b,controlId+":"+id);
                WeatherEngine.applyAlertPresentation(
                    MainActivity.this,b,meta,2,
                    "Test alert. Dense fog retention "+mode+".",
                    now,"Dense fog",
                    "Test alert. Dense fog retention "+mode
                    +".\nVisibility low. Drive slowly.");
                b.getExtras().putInt("sev",2);
                WeatherEngine.applySyntheticDeleteProbe(
                    MainActivity.this,b,controlId,id,
                    "Dense fog",now);
                NotificationManager nm=(NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
                PushReceiver.recordOwnNotif(
                    MainActivity.this,controlId,id);
                if(nm!=null) nm.notify(controlId,id,b.build());
            }catch(Throwable t){
                retentionTimeline+=" | ERROR "
                    +t.getClass().getSimpleName();
            }
            showPopup(retentionTimeline);
            Handler h=new Handler(Looper.getMainLooper());
            h.postDelayed(new Runnable(){public void run(){
                retentionCheck(seq,controlId,id,
                    "Dense fog","500ms");
            }},500);
            h.postDelayed(new Runnable(){public void run(){
                retentionCheck(seq,controlId,id,
                    "Dense fog","2s");
            }},2000);
            h.postDelayed(new Runnable(){public void run(){
                retentionCheck(seq,controlId,id,
                    "Dense fog","10s");
            }},10000);
        }};
        if("delayed".equals(mode)){
            showPopup("Retention delayed test in 1 second.");
            new Handler(Looper.getMainLooper())
                .postDelayed(post,1000);
        }else post.run();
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
        page.setPadding(dp(12),statusBarH()+dp(8),dp(12),dp(20));
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=tv("\u2039",30,Color.WHITE,1);
        back.setPadding(0,0,dp(14),dp(4));
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        try{ String sh=ShadowProof.summary(this);
            if(sh!=null&&sh.length()>0) sb.append(sh);
        }catch(Throwable ignored){}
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
            +"Wait 6 minutes total. "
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
        actionBox.addView(menuRow("Start Always-on (6 min test)",new View.OnClickListener(){
            public void onClick(View v){
                ApiTest.start(MainActivity.this);
                AlwaysOnService.startTest(MainActivity.this,
                    System.currentTimeMillis()+6*60*1000L);
                showPopup("Test started. Remove the app and lock now. Scheduled alert sound should come at 3 minutes. Wait 6 minutes, do not touch.");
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
            if(laAt>0&&laTx.length()>0){
                sb.append("\n\u00B7 Last alert ").append(new SimpleDateFormat("dd MMM, hh:mm a",Locale.ENGLISH).format(new java.util.Date(laAt))).append(": ").append(laTx.replace("\n"," "));
                String laDiag=PendingAlerts.lastAlertDiagText(MainActivity.this);
                if(laDiag.length()>0) sb.append("\n\u00B7 Last alert times: ").append(laDiag);
            }else sb.append("\n\u00B7 Last alert: none yet");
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
        // v4.71 Calendar removed from 4-dot menu: homepage
        // calendar icon on Multi-day card opens Calendar.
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        emergBox.addView(detailToggle("Emergency details",
            emergTestStatusTv,new Runnable(){public void run(){
                emergTestStatusTv.setText(
                    EmergencyTest.statusLine(MainActivity.this)); }}));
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
        testsBox.addView(menuRow("Synthetic fog test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("fog_now",720001,
                    "Test alert. Dense fog in Munshiganj now 19\u00b0C, Fog. Be careful on the road.",
                    2*3600*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic bad air test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("bad_air",720002,
                    "Test alert. Air is very unhealthy. AQI 213.",
                    3*3600*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic lightning test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("lightning",720003,
                    "Test alert. Lightning nearby.",
                    20*60*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic temperature rising test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("temp_rising",720004,
                    "Test alert. Temperature suddenly risen.",
                    90*60*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic New Moon test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("new_moon",720005,
                    "Test alert. New Moon tonight.",
                    6*3600*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic expiry test (1 min)",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("fog_now",720006,
                    "Test alert. Dense fog expiry check. "
                    +"This notification will expire in 1 minute.",
                    60*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic expired test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("fog_now",720007,
                    "Test alert. Dense fog already expired.",
                    -1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic BMD warning test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("BMD warning","bmd_warning",720008,
                    "Test alert. Dense fog warning for Munshiganj.",
                    2*3600*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic extreme heat test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticWeatherTest("extreme_heat",720009,
                    "Test alert. Extreme heat in Munshiganj now 41\u00b0C.",
                    3*3600*1000L);
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic Step 2 alert test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticStep2Test("alert");
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic Step 2 update test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticStep2Test("update");
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Synthetic Step 2 cancel test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticStep2Test("cancel");
            }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("BigPicture fog test",new View.OnClickListener(){
            public void onClick(View v){
                syntheticFogIconTest();
            }}));
        retentionTv=tv("Retention result will show here",13,MUTED,0);
        retentionTv.setPadding(dp(16),dp(10),dp(16),dp(10));
        testsBox.addView(retentionTv);
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Retention no-sound test",new View.OnClickListener(){
            public void onClick(View v){ retentionVariantTest("nosound"); }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Retention ongoing test",new View.OnClickListener(){
            public void onClick(View v){ retentionVariantTest("ongoing"); }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Retention delayed test",new View.OnClickListener(){
            public void onClick(View v){ retentionVariantTest("delayed"); }}));
        testsBox.addView(menuDivider());
        testsBox.addView(menuRow("Retention default channel test",new View.OnClickListener(){
            public void onClick(View v){ retentionVariantTest("default"); }}));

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
        testsBox.addView(detailToggle("Server push details",
            pushTestStatusTv,new Runnable(){public void run(){
                refreshPushTest(); }}));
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
        testsBox.addView(detailToggle("Outage details",outageTv,
            new Runnable(){public void run(){
                outageTv.setText(Outage.statusLine(
                    MainActivity.this)); }}));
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

    // True (and waiting popup shown) when the manual sound
    // is deferred behind another alert: playerState()
    // reports "(deferred sevX waiting)" and the deferred
    // slot belongs to manual-sound.
    boolean manualPlayWaitingPopup(){
        String ps=DirectSound.playerState();
        if(ps!=null&&ps.contains("(deferred")
                &&DirectSound.deferredTokenFor("manual-sound")>0){
            showPopup("Waiting - another sound is playing");
            refreshSoundStatus();
            return true;
        }
        return false;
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
                    // Deferred behind a playing alert: the
                    // popup must say waiting, not Playing.
                    // playAsync decides on its executor, so
                    // re-check shortly after the tap too.
                    if(!manualPlayWaitingPopup())
                        showPopup("Playing");
                    Runnable recheck=new Runnable(){
                        public void run(){
                            manualPlayWaitingPopup(); }};
                    popupHandler.postDelayed(recheck,350);
                    popupHandler.postDelayed(recheck,1500);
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        final TextView wq=tv(apiKeyStatusText("WAQI","waqiKey","waqiStatus"),12,SUB,1);
        waqiStatusTv=wq;
        cardBox.addView(menuRow("WAQI token",new View.OnClickListener(){
            public void onClick(View v){ showApiKeyDialog(wq,"WAQI","waqiKey","waqiStatus"); }}));
        wq.setPadding(dp(4),0,0,dp(8));
        cardBox.addView(wq);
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
        serverBox.addView(detailToggle("Server details",pu,
            new Runnable(){public void run(){
                pu.setText(pushStatusText()); }}));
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
        String secErr=SecretStore.statusError(pr,pref);
        if(SecretStore.get(pr,pref).length()==0)
            return label+": off (optional key)"
                +(secErr.length()>0?" - secure save failed ("+secErr+"), key not saved":"");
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
        b.setMessage("WAQI".equals(label)?"Optional. Ground-station AQI shadow test. It stays on this phone only and is never uploaded.":"Optional. Helps Fog/Cloudy accuracy. It stays on this phone only and is never uploaded.");
        final android.app.AlertDialog[] holder=new android.app.AlertDialog[1];
        b.setView(keyDialogView(input,pref,label,
            new Runnable(){public void run(){ SecretStore.remove(pr,pref); pr.edit().remove(statusPref).remove("extraVoteAt").remove("extraVoteCache").apply(); status.setText(apiKeyStatusText(label,pref,statusPref)); showPopup(label+" key removed"); }},holder));
        b.setPositiveButton("Save",null); // overridden below: invalid input keeps dialog + text
        final Runnable saveAction=new Runnable(){public void run(){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                if(!SecretStore.put(pr,pref,key)){
                    status.setText(apiKeyStatusText(label,pref,statusPref));
                    showPopup(label+" key NOT saved - secure storage failed, previous key kept");
                    return;
                }
                pr.edit()
                    .remove(statusPref).remove("extraVoteAt").remove("extraVoteCache").apply();
                status.setText(label+": checking...");
                showPopup(label+" key saved");
                closePanels();
                runCheck();
                new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new Runnable(){public void run(){
                        status.setText(apiKeyStatusText(label,pref,statusPref));
                    }},12000);
            holder[0].dismiss();
        }};
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
        holder[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ saveAction.run(); }});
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
        b.setPositiveButton("Save",null); // overridden below: invalid input keeps dialog + text
        final Runnable saveAction=new Runnable(){public void run(){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Looks too short"); return; }
                if(!SecretStore.put(pr,pref,key)){
                    status.setText(xweatherStatusText());
                    showPopup(label+" NOT saved - secure storage failed, previous value kept");
                    return;
                }
                pr.edit().remove("xweatherStatus")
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
            holder[0].dismiss();
        }};
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
        holder[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ saveAction.run(); }});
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
        String secErr=SecretStore.statusError(pr,"appSecret");
        String base=SecretStore.get(pr,"appSecret").length()>=16
            ? "Server secret: set on this phone (same APP_SECRET must be in both Cloudflare workers)"
            : "Server secret: not set (server sync will not work)";
        return secErr.length()>0
            ? base+" - secure save failed ("+secErr+"), previous value kept"
            : base;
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
        b.setPositiveButton("Save",null); // overridden below: invalid input keeps dialog + text
        final Runnable saveAction=new Runnable(){public void run(){
                String key=input.getText().toString().trim();
                if(key.length()<16){ showPopup("Secret too short - use at least 16 characters"); return; }
                if(!SecretStore.put(pr,"appSecret",key)){
                    status.setText(appSecretStatusText());
                    showPopup("Server secret NOT saved - secure storage failed, previous secret kept");
                    return;
                }
                status.setText(appSecretStatusText());
                showPopup("Server secret saved - syncing");
                PushReceiver.syncAsync(MainActivity.this,true,false);
            holder[0].dismiss();
        }};
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
        holder[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ saveAction.run(); }});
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
        if("cap".equals(st)&&statusFresh("googleStatus",3600*1000L)) return "Google: app quota cap reached, other sources used"+statusAge("googleStatus");
        if("ok".equals(st)) return "Google: working (Weather "
            +WeatherEngine.googleCallsToday(pr,"googleWeatherCalls")
            +"/"+WeatherEngine.GOOGLE_DAY_CAP+" today)"+statusAge("googleStatus");
        if("400".equals(st)||"401".equals(st)||"403".equals(st))
            return "Google: key not accepted"+statusAge("googleStatus");
        if("429".equals(st)&&statusFresh("googleStatus",6*3600*1000L)) return "Google: daily demo limit used"+statusAge("googleStatus");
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
        b.setPositiveButton("Save",null); // overridden below: invalid input keeps dialog + text
        final Runnable saveAction=new Runnable(){public void run(){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                if(!SecretStore.put(pr,"googleDemoKey",key)){
                    status.setText(googleStatusText());
                    showPopup("Google Demo Key NOT saved - secure storage failed, previous key kept");
                    return;
                }
                pr.edit()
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
            holder[0].dismiss();
        }};
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
        holder[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ saveAction.run(); }});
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
        b.setPositiveButton("Save",null); // overridden below: invalid input keeps dialog + text
        final Runnable saveAction=new Runnable(){public void run(){
                final String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                if(!SecretStore.put(pr,"barikoiKey",key)){
                    status.setText(apiKeyStatusText("Barikoi","barikoiKey","barikoiStatus"));
                    showPopup("Barikoi key NOT saved - secure storage failed, previous key kept");
                    return;
                }
                pr.edit()
                    .remove("barikoiStatus").remove("searchCache").apply();
                status.setText("Barikoi: checking...");
                showPopup("Barikoi key saved");
                new Thread(new Runnable(){public void run(){
                    barikoiFetch("dhaka",key);
                    runOnUiThread(new Runnable(){public void run(){
                        status.setText(apiKeyStatusText("Barikoi","barikoiKey","barikoiStatus"));
                    }});
                }}).start();
            holder[0].dismiss();
        }};
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
        holder[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ saveAction.run(); }});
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
        b.setPositiveButton("Save",null); // overridden below: invalid input keeps dialog + text
        final Runnable saveAction=new Runnable(){public void run(){
                String key=input.getText().toString().trim();
                if(key.length()<8){ showPopup("Key looks too short"); return; }
                if(!SecretStore.put(pr,"rainbowKey",key)){
                    status.setText(rainbowStatusText());
                    showPopup("Rainbow key NOT saved - secure storage failed, previous key kept");
                    return;
                }
                pr.edit()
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
            holder[0].dismiss();
        }};
        b.setNegativeButton("Cancel",null);
        holder[0]=b.show();
        holder[0].getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ saveAction.run(); }});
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
    volatile int salatGen=0;
    void loadSalat(){
        final int gen=++salatGen;
        final double lat=pr.getFloat("lat",23.8103f), lon=pr.getFloat("lon",90.4125f);
        final String place=pr.getString("place","");
        final String today=new SimpleDateFormat("dd-MM-yyyy",Locale.ENGLISH).format(new Date());
        Calendar tomCal=Calendar.getInstance();
        tomCal.add(Calendar.DAY_OF_YEAR,1); // DST-safe tomorrow
        final String tomorrow=new SimpleDateFormat("dd-MM-yyyy",Locale.ENGLISH)
            .format(tomCal.getTime());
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
                // Substituted end times are marked ~ (approximate),
                // never shown as exact. Missing main times: no
                // fabricated row at all (offline fallback instead).
                boolean mainOk=hm(h,"Sunrise").length()==5
                    &&hm(h,"Dhuhr").length()==5&&hm(h,"Asr").length()==5
                    &&hm(h,"Maghrib").length()==5&&hm(h,"Isha").length()==5;
                if(!mainOk){ out=null; completeOut=false; }
                else{
                String dhuhrEnd=shafiAsr.length()==5?shafiAsr:"~"+hm(h,"Asr");
                String ishaEnd=nextFajr.length()==5?nextFajr:"~"+hm(h,"Fajr");
                out="Fajr "+hm(h,"Fajr")+" "+hm(h,"Sunrise")
                  +"\nDhuhr "+hm(h,"Dhuhr")+" "+dhuhrEnd
                  +"\nAsr "+hm(h,"Asr")+" "+hm(h,"Maghrib")
                  +"\nMaghrib "+hm(h,"Maghrib")+" "+hm(h,"Isha")
                  +"\nIsha "+hm(h,"Isha")+" "+ishaEnd;
                }
                completeOut=complete;
                // Cache write is gen-guarded too, not only the
                // UI update: a stale load (old place/date)
                // finishing late must not evict the newer
                // load's single-slot cache.
                if(complete&&gen==salatGen)
                    pr.edit().putString("salatCache",cacheKey+"\n"+out)
                    .putString("salatCacheLast",cacheKey+"\n"+out).apply();
            }
            final String fout=out;
            final boolean fcomplete=completeOut;
            runOnUiThread(new Runnable(){public void run(){
                if(gen!=salatGen) return; // newer load wins
                if(fout!=null) showSalat(place,fout,fcomplete?null
                    :"Partial \u00B7 ~ end time approximate");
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
        // After Isha every start has passed: highlight the
        // current waqt (Isha) instead of nothing.
        if(nextIdx<0&&lines.length>0) nextIdx=lines.length-1;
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
                boolean approx=parts[2].startsWith("~");
                String endHm=approx?parts[2].substring(1):parts[2];
                TextView en=tv("ends "+(approx?"~":"")+fmtHm(endHm),12,MUTED,2);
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
        // v4.90 moon text shrink, never ellipsis: maxLines (not
        // singleLine) lets autosize work. Longest name
        // "Waning Crescent \u00B7 100%" at 10sp is ~111dp, fits the
        // 117dp left in the 192dp panel (192-24-44-7).
        moon.setMaxLines(1);
        moon.setEllipsize(null);
        moon.setGravity(Gravity.CENTER_VERTICAL);
        moon.setAutoSizeTextTypeUniformWithConfiguration(
            10,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams moonLp=new LinearLayout.LayoutParams(
            0,dp(20),1); // v4.90 fixed height for autosize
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
        boolean frameLive=false;
        float viewScale=1f, viewOx=0f, viewOy=0f; // pan only; pinch zoom OFF (v4.22)
        double tapGx=-1, tapGy=-1; // tapped point, tile-grid coords
        double nearKm=-1, nearBearing=0; boolean approaching=false;
        double latForRings=23.56; int zoomForRings=7;
        double centreLat=23.56, centreLon=90.53; // v4.23 BD outline/labels projection
        float lastTx=0,lastTy=0,downTx=0,downTy=0; long downAt=0; boolean touchMoved=false;
        boolean mapIntent=false, scrollIntent=false; int activePointerId=-1;
        // Preallocated draw objects: onDraw runs per animation
        // frame; allocating Paints/Paths/arrays and sorting a
        // fresh candidate list per label per frame was jank.
        // Same values/order/pixels, only allocation removed.
        final Paint bp=new Paint(Paint.FILTER_BITMAP_FLAG);
        final Paint rp=new Paint(Paint.FILTER_BITMAP_FLAG);
        final Paint ringP=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint gl=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint veil=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bdFill=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint riverP=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bdLine=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint lp=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint halo=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint ldot=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint ar=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint tm=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint glowP=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint pinP=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint tp=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint pp=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint liveP=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint lp2=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint gradP=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint lt=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint sp=new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF dst=new RectF(), pillRect=new RectF(),
            legendRect=new RectF(), segRect=new RectF();
        final Path bdPath=new Path(), veilPath=new Path(),
            riverPath=new Path();
        final float[] bdX=new float[BdBorder.PTS.length/2];
        final float[] bdY=new float[BdBorder.PTS.length/2];
        final float[][] labelRects=new float[12][4];
        final float[][] candBuf=new float[512][2];
        float sortSx=0, sortSy=0;
        final java.util.Comparator<float[]> candCmp=
            new java.util.Comparator<float[]>(){
            public int compare(float[] a,float[] b){
                float da=(a[0]-sortSx)*(a[0]-sortSx)
                    +(a[1]-sortSy)*(a[1]-sortSy);
                float db=(b[0]-sortSx)*(b[0]-sortSx)
                    +(b[1]-sortSy)*(b[1]-sortSy);
                return Float.compare(da,db); }};
        final Typeface mediumTf=Typeface.create(
            "sans-serif-medium",Typeface.NORMAL);
        LinearGradient legendGrad=null; int legendGradW=0;
        final String[] LABEL_NAMES={"Dhaka","Munshiganj",
            "Rangpur","Rajshahi","Mymensingh","Sylhet","Khulna",
            "Barishal","Chattogram"};
        final double[][] LABEL_PTS={{23.81,90.41},{23.54,90.53},
            {25.74,89.24},{24.37,88.60},{24.75,90.42},{24.90,91.87},
            {22.82,89.55},{22.70,90.36},{22.36,91.78}};
        final int[] RING_KM={25,50,100};
        final double[][][] RIVERS={
            {{25.85,89.65},{25.45,89.72},{25.12,89.78},{24.75,89.72},
             {24.45,89.70},{24.10,89.78},{23.82,89.78}},
            {{24.40,88.35},{24.37,88.60},{24.20,88.95},{24.05,89.30},
             {23.90,89.55},{23.75,89.78},{23.55,90.05},{23.40,90.35},
             {23.23,90.67}},
            {{24.35,91.05},{24.05,90.98},{23.80,90.85},{23.55,90.78},
             {23.23,90.67},{22.95,90.80},{22.70,90.95},{22.45,91.05}}};
        RadarView(Context c){ super(c);
            bp.setColorFilter(new ColorMatrixColorFilter(
                new ColorMatrix(new float[]{
                0.107f,0.017f,-0.073f,0,25, -0.163f,0.017f,0.197f,0,38,
                -0.533f,0.017f,0.567f,0,57, 0,0,0,1,0})));
        } // pinch zoom OFF: Zoom 5/6/7 buttons only
        void clampPan(){
            // Real pan at viewScale=1 (pinch zoom stays OFF;
            // Zoom 5/6/7 buttons only). The 3x3 tile block is
            // max(w,h) square, so it overflows one axis and
            // exactly fits the other; the old (viewScale-1)
            // bound was therefore always 0 and drag/Recenter
            // were no-ops. Pan is a pure translate of the whole
            // map layer (tiles, rain, rings, border, labels,
            // pin and tap marker are all inside the same
            // save/restore in onDraw, so they move together),
            // bounded to 25% of the viewport per axis: enough
            // to inspect any edge, never enough to lose the
            // map. Offset 0 is pixel-identical to the locked
            // design; Recenter resets to it.
            float mx=getWidth()*0.25f, my=getHeight()*0.25f;
            viewOx=Math.max(-mx,Math.min(mx,viewOx));
            viewOy=Math.max(-my,Math.min(my,viewOy));
        }
        protected void onSizeChanged(int w,int h,int ow,int oh){
            super.onSizeChanged(w,h,ow,oh);
            clampPan(); // fullscreen/rotation: re-bound the pan
        }
        public boolean onTouchEvent(MotionEvent e){
            // v4.90 restored: a drag that starts on the radar
            // map pans the map on BOTH axes, so parent intercept
            // is disallowed from ACTION_DOWN for that gesture.
            // The page still scrolls from any drag starting
            // outside the radar map.
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_DOWN){
                lastTx=downTx=e.getX(); lastTy=downTy=e.getY();
                downAt=System.currentTimeMillis(); touchMoved=false;
                mapIntent=true; scrollIntent=false;
                activePointerId=e.getPointerId(0);
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
            }else if(act==MotionEvent.ACTION_POINTER_DOWN){
                // Second finger = map intent; re-anchor so the
                // pan does not jump to the new pointer.
                mapIntent=true; touchMoved=true;
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
                int pi=e.getActionIndex();
                activePointerId=e.getPointerId(pi);
                lastTx=downTx=e.getX(pi); lastTy=downTy=e.getY(pi);
            }else if(act==MotionEvent.ACTION_POINTER_UP){
                // Re-anchor to the remaining pointer: without
                // this the next MOVE jumps by the finger gap.
                int upId=e.getPointerId(e.getActionIndex());
                touchMoved=true;
                for(int i=0;i<e.getPointerCount();i++){
                    if(e.getPointerId(i)!=upId){
                        activePointerId=e.getPointerId(i);
                        lastTx=downTx=e.getX(i); lastTy=downTy=e.getY(i);
                        break;
                    }
                }
            }else if(act==MotionEvent.ACTION_MOVE){
                int pi=activePointerId>=0?e.findPointerIndex(activePointerId):0;
                if(pi<0) pi=0;
                float x=e.getX(pi), y=e.getY(pi);
                float dx=x-lastTx, dy=y-lastTy;
                float totalDx=x-downTx, totalDy=y-downTy;
                if(Math.abs(totalDx)>dp(8)||Math.abs(totalDy)>dp(8))
                    touchMoved=true;
                if(mapIntent&&touchMoved){ viewOx+=dx; viewOy+=dy; clampPan(); invalidate(); }
                lastTx=x; lastTy=y;
            }else if(act==MotionEvent.ACTION_CANCEL){
                mapIntent=false; scrollIntent=false; activePointerId=-1;
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
            }else if(act==MotionEvent.ACTION_UP){
                if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
                activePointerId=-1;
                if(!touchMoved&&System.currentTimeMillis()-downAt<350){
                    float tile=Math.max(getWidth(),getHeight())/3f;
                    float ox=(getWidth()-3*tile)/2f, oy=(getHeight()-3*tile)/2f;
                    float mx=(e.getX()-getWidth()/2f-viewOx)/viewScale+getWidth()/2f;
                    float my=(e.getY()-getHeight()/2f-viewOy)/viewScale+getHeight()/2f;
                    onRadarTap((mx-ox)/tile,(my-oy)/tile);
                }
            }
            return true;
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight();
            cv.drawColor(0xFF181C22); // v4.33 surrounding charcoal
            float tile=Math.max(w,h)/3f;
            float ox=(w-3*tile)/2f, oy=(h-3*tile)/2f;
            // v4.32 spec colours via ColorMatrix on OSM raster
            // (native Canvas engine; MapLibre would need a new
            // native dependency and break the manual build).
            // Matrix maps land to dark slate-grey #1C2026 and
            // blue-dominant water to midnight navy #0E1A2B,
            // killing green/brown tint; roads/labels stay faint.
            // v4.33 brighter matrix (was too dark, rivers lost):
            // land -> slate #262D38, water/rivers -> blue
            // #2B4C6F direction, sea darkened by outside veil
            // toward #0D2036. No green/brown land tint.
            // (matrix set once in constructor)
            // Rain: translucent Universal Blue as served, so the
            // legend matches the rendered colours exactly.
            cv.save();
            cv.translate(w/2f+viewOx,h/2f+viewOy);
            cv.scale(viewScale,viewScale);
            cv.translate(-w/2f,-h/2f);
            for(int y=0;y<3;y++)for(int x=0;x<3;x++){
                dst.set(ox+x*tile,oy+y*tile,ox+(x+1)*tile,oy+(y+1)*tile);
                if(base!=null&&base[y][x]!=null) cv.drawBitmap(base[y][x],null,dst,bp);
            }
            // v4.31 no grid lines (Gemini pic has none).
            // Very faint white distance rings (25/50/100 km), so
            // rain colours never clash with them.
            float px0=ox+(float)((1+cxFrac)*tile), py0=oy+(float)((1+cyFrac)*tile);
            {
                double kmpp=WeatherEngine.kmPerPixel(latForRings,zoomForRings);
                float factor=(tile/256f);
                ringP.setStyle(Paint.Style.STROKE); ringP.setStrokeWidth(dpf(0.8f));
                ringP.setColor(Color.argb(64,255,255,255)); // v4.32 ring 25% opacity
                gl.setColor(Color.argb(115,230,236,242)); gl.setTextSize(dp(9));
                gl.setTypeface(mediumTf);
                gl.setShadowLayer(dp(1),0,0,Color.BLACK);
                for(int rk:RING_KM){
                    float r=(float)(rk/kmpp*factor);
                    if(r>dp(14)&&r<w){
                        cv.drawCircle(px0,py0,r,ringP);
                        // km labels at split angles so they never
                        // collide with the marker or place labels.
                        if(zoomForRings==7&&rk==100) cv.drawText("100 km",px0-r*0.71f-dp(34),py0-r*0.71f,gl); // NW, clear of Mymensingh
                        if(zoomForRings==7&&rk==50) cv.drawText("50 km",px0-r-dp(32),py0+dp(3),gl);
                    }
                }
            }
            // v4.32 geoBoundaries ADM0 border path + mask:
            // translucent slate fill inside Bangladesh, dark
            // veil outside, drawn under the rain overlay.
            double kmppB=WeatherEngine.kmPerPixel(latForRings,zoomForRings);
            float fB=tile/256f;
            bdPath.reset();
            boolean pen=false;
            for(int i=0;i<BdBorder.PTS.length;i+=2){
                float lon=BdBorder.PTS[i], lat=BdBorder.PTS[i+1];
                if(Float.isNaN(lon)){ pen=false; bdX[i/2]=Float.NaN; continue; }
                float bx=px0+(float)((lon-centreLon)*111.32
                    *Math.cos(Math.toRadians(centreLat))/kmppB*fB);
                float by=py0-(float)((lat-centreLat)*110.57/kmppB*fB);
                bdX[i/2]=bx; bdY[i/2]=by;
                if(!pen){ bdPath.moveTo(bx,by); pen=true; }
                else bdPath.lineTo(bx,by);
            }
            bdPath.close();
            veil.setColor(Color.argb(64,0,0,0)); // v4.33 outside veil 0.25, none inside
            veilPath.reset();
            veilPath.setFillType(Path.FillType.EVEN_ODD);
            veilPath.addRect(ox,oy,ox+3*tile,oy+3*tile,Path.Direction.CW);
            veilPath.addPath(bdPath);
            cv.drawPath(veilPath,veil);
            bdFill.setColor(Color.argb(84,43,51,64)); // v4.34 brighter slate #2B3340 fill vs surrounding #181C22
            cv.drawPath(bdPath,bdFill);
            // v4.34 major rivers steel-blue #355C85 above fill,
            // below rain: Padma, Jamuna, Meghna polylines
            // (tile rivers were hidden under the dark matrix).
            {
                riverP.setStyle(Paint.Style.STROKE);
                riverP.setStrokeWidth(dpf(1.3f));
                riverP.setStrokeJoin(Paint.Join.ROUND);
                riverP.setStrokeCap(Paint.Cap.ROUND);
                riverP.setColor(0xFF355C85);
                for(double[][] river:RIVERS){
                    Path rp2=riverPath; rp2.reset(); boolean pen2=false;
                    for(double[] pt:river){
                        float rx=px0+(float)((pt[1]-centreLon)*111.32
                            *Math.cos(Math.toRadians(centreLat))/kmppB*fB);
                        float ry=py0-(float)((pt[0]-centreLat)*110.57/kmppB*fB);
                        if(!pen2){ rp2.moveTo(rx,ry); pen2=true; }
                        else rp2.lineTo(rx,ry);
                    }
                    cv.drawPath(rp2,riverP);
                }
            }
            // Crossfade only while playing; a paused/scrubbed frame
            // is drawn at fade=1, i.e. the true frame colours.
            if(rainPrev!=null&&fade<1f){
                rp.setAlpha((int)(205*(1f-fade)));
                for(int y=0;y<3;y++)for(int x=0;x<3;x++){
                    dst.set(ox+x*tile,oy+y*tile,ox+(x+1)*tile,oy+(y+1)*tile);
                    if(rainPrev[y][x]!=null) cv.drawBitmap(rainPrev[y][x],null,dst,rp);
                }
            }
            rp.setAlpha((int)(205*Math.min(1f,Math.max(0f,fade))));
            for(int y=0;y<3;y++)for(int x=0;x<3;x++){
                dst.set(ox+x*tile,oy+y*tile,ox+(x+1)*tile,oy+(y+1)*tile);
                if(rain!=null&&rain[y][x]!=null) cv.drawBitmap(rain[y][x],null,dst,rp);
            }
            rp.setAlpha(255);
            float px=px0, py=py0;
            // v4.32 crisp border #E6ECF2, 1.35dp, round join/cap.
            {
                bdLine.setStyle(Paint.Style.STROKE);
                bdLine.setStrokeWidth(dpf(1.2f));
                bdLine.setStrokeJoin(Paint.Join.ROUND);
                bdLine.setStrokeCap(Paint.Cap.ROUND);
                bdLine.setColor(0xFFC9D2DC); // v4.41 muted silver-grey border
                cv.drawPath(bdPath,bdLine);
                // Only 9 labels (8 divisions + Munshiganj, no Cumilla).
                // Zoom 5/6: divisions, Munshiganj text hidden (pin stays). Zoom 7: all 9. Spec directions first,
                // then fallbacks; a candidate is rejected if its
                // rect touches another label, the pin, km labels,
                // or any border segment (zero collision).
                // Dhaka/Munshiganj placed first (priority)
                String[] names=LABEL_NAMES;
                double[][] pts=LABEL_PTS;
                lp.setColor(0xFFE6ECF2);
                lp.setTextSize(dpf(zoomForRings==7?12f:zoomForRings==6?9.5f:11f)); // v4.45 Zoom 6 smaller readable font
                lp.setTypeface(mediumTf);
                halo.setTextSize(lp.getTextSize());
                halo.setTypeface(mediumTf);
                halo.setStyle(Paint.Style.STROKE);
                halo.setStrokeWidth(dpf(2.5f));
                halo.setStrokeJoin(Paint.Join.ROUND);
                halo.setColor(Color.argb(235,8,12,18));
                ldot.setStyle(Paint.Style.FILL);
                ldot.setColor(0xFFE6ECF2);
                float[][] rects=labelRects; int dn=0;
                rects[dn][0]=px-dp(7); rects[dn][1]=py-dp(7);
                rects[dn][2]=px+dp(7); rects[dn][3]=py+dp(7); dn++;
                if(zoomForRings==7){
                    float r50=(float)(50/kmppB*fB), r100=(float)(100/kmppB*fB);
                    rects[dn][0]=px-r50-dp(34); rects[dn][1]=py-dp(7);
                    rects[dn][2]=px-r50; rects[dn][3]=py+dp(5); dn++;
                    rects[dn][0]=px-r100*0.71f-dp(36);
                    rects[dn][1]=py-r100*0.71f-dp(10);
                    rects[dn][2]=px-r100*0.71f;
                    rects[dn][3]=py-r100*0.71f+dp(2); dn++;
                }
                for(int i=0;i<names.length;i++){
                    if(zoomForRings!=7&&i==1) continue; // v4.43 Munshiganj text only z7, pin stays
                    float lx=px+(float)((pts[i][1]-centreLon)*111.32
                        *Math.cos(Math.toRadians(centreLat))/kmppB*fB);
                    float ly=py-(float)((pts[i][0]-centreLat)*110.57/kmppB*fB);
                    // Visible window in map coords follows the
                    // pan, so panning can reveal an edge label;
                    // at offset 0 this is the locked check.
                    if(lx<-viewOx+dp(4)||lx>-viewOx+w-dp(4)
                        ||ly<-viewOy+dp(30)||ly>-viewOy+h-dp(24)) continue;
                    float tw=lp.measureText(names[i]);
                    float th=dpf(zoomForRings==7?12f:zoomForRings==6?9.5f:11f);
                    // spec direction first per city
                    float[][] cand;
                    switch(i){
                        case 0: cand=new float[][]{{lx-tw/2f,ly-dp(6)},
                            {lx-tw/2f,ly-dp(16)},{lx+dp(6),ly-dp(6)}}; break;
                        case 1: cand=new float[][]{{lx-tw/2f-dp(6),ly+dp(18)},
                            {lx-tw/2f-dp(10),ly+dp(28)},{lx+dp(8),ly+dp(16)}}; break;
                        case 2: cand=new float[][]{{lx-tw/2f,ly+dp(15)},
                            {lx-tw/2f+dp(6),ly+dp(15)},{lx+dp(5),ly+dp(13)}}; break;
                        case 3: cand=new float[][]{{lx+dp(5),ly+dp(4)},
                            {lx+dp(5),ly+dp(15)},{lx+dp(8),ly-dp(6)}}; break;
                        case 4: cand=new float[][]{{lx-tw/2f,ly-dp(7)},
                            {lx-tw/2f-dp(10),ly-dp(7)},{lx-tw/2f,ly+dp(16)}}; break;
                        case 5: cand=new float[][]{{lx-tw-dp(2),ly+dp(15)},
                            {lx-tw/2f-dp(6),ly+dp(16)},{lx-tw-dp(5),ly+dp(4)}}; break;
                        case 6: cand=new float[][]{{lx-tw/2f-dp(6),ly-dp(6)},
                            {lx-tw-dp(5),ly-dp(4)},{lx-tw/2f-dp(6),ly-dp(16)}}; break;
                        case 7: cand=new float[][]{{lx+dp(5),ly-dp(6)},
                            {lx-tw/2f+dp(8),ly-dp(7)},{lx+dp(5),ly+dp(15)}}; break;
                        default: cand=new float[][]{{lx+dp(8),ly+dp(16)},
                            {lx-tw/2f,ly+dp(30)},{lx+dp(8),ly+dp(4)},
                            {lx-tw-dp(8),ly+dp(26)}}; break;
                    }
                    // v4.43 Zoom 6 fixed anchored offsets, no scattering.
                    if(zoomForRings==6){
                        switch(i){
                            case 0: cand=new float[][]{{lx-tw-dp(5),ly-dp(6)}}; break;
                            case 2: cand=new float[][]{{lx-tw/2f,ly-dp(7)}}; break;
                            case 3: cand=new float[][]{{lx-tw/2f,ly-dp(7)}}; break; // v4.45 Rajshahi above dot, clear of Mymensingh
                            case 4: cand=new float[][]{{lx-tw/2f,ly-dp(7)}}; break; // v4.46 Mymensingh centred above dot, clear of Dhaka/Sylhet
                            case 5: cand=new float[][]{{lx+dp(5),ly+dp(4)}}; break; // v4.44 Sylhet right of dot
                            case 6: cand=new float[][]{{lx-tw-dp(5),ly+dp(12)}}; break;
                            case 7: cand=new float[][]{{lx+dp(5),ly+dp(15)}}; break;
                            default: cand=new float[][]{{lx+dp(8),ly+dp(4)}}; break;
                        }
                    }
                    // v4.34 label padding: Khulna/Chattogram
                    // right 4dp, Rangpur left 4dp from border.
                    float padX=(i==6||i==8)?dp(4):(i==2?-dp(4):0);
                    if(padX!=0) for(float[] c:cand) c[0]+=padX;
                    float bx=0,by=0; boolean placed=false;
                    // spec candidates first, then a search grid
                    // around the dot for a zero-collision spot
                    // (pooled buffer, sorted in place: no per-frame
                    // list/array allocation)
                    int candN=0;
                    for(float[] c:cand){
                        candBuf[candN][0]=c[0]; candBuf[candN][1]=c[1];
                        candN++;
                    }
                    if(zoomForRings!=6) for(int gy=-6;gy<=12;gy++)for(int gx=-14;gx<=9;gx++){
                        candBuf[candN][0]=lx-tw/2f+gx*dp(6);
                        candBuf[candN][1]=ly+gy*dp(6); candN++;
                    }
                    final float sx0=cand[0][0], sy0=cand[0][1];
                    sortSx=sx0; sortSy=sy0;
                    java.util.Arrays.sort(candBuf,0,candN,candCmp);
                    for(int ci=0;ci<candN;ci++){
                        float[] c=candBuf[ci];
                        // v4.42: Munshiganj always below its dot
                        // (south of Dhaka, like Zoom 7); Dhaka
                        // always above its dot. The collision
                        // search must never push either across.
                        if(i==1&&c[1]<ly+dp(14)) continue;
                        if(i==0&&c[1]>ly-dp(4)) continue;
                        if(Math.hypot(c[0]-sx0,c[1]-sy0)>dp(58)) continue;
                        float tx=c[0], ty=c[1];
                        if(tx<-viewOx+dp(3)||tx+tw>-viewOx+w-dp(3)||ty-th<-viewOy+dp(26)||ty>-viewOy+h-dp(20)) continue;
                        boolean hit=false;
                        for(int j=0;j<dn&&!hit;j++){
                            if(i==1&&j==0) continue; // own pin
                            if(tx-dp(2)<rects[j][2]&&tx+tw+dp(2)>rects[j][0]
                                &&ty-th-dp(1)<rects[j][3]&&ty+dp(2)>rects[j][1]) hit=true;
                        }
                        // border segment vs label rect (expanded 1dp)
                        float rx0=tx-dp(1),ry0=ty-th-dp(1),rx1=tx+tw+dp(1),ry1=ty+dp(1);
                        for(int j=0;j+1<bdX.length&&!hit;j++){
                            float ax=bdX[j],ay=bdY[j],cx2=bdX[j+1],cy2=bdY[j+1];
                            if(Float.isNaN(ax)||Float.isNaN(cx2)) continue;
                            if(Math.max(ax,cx2)<rx0||Math.min(ax,cx2)>rx1
                                ||Math.max(ay,cy2)<ry0||Math.min(ay,cy2)>ry1) continue;
                            // segment bbox overlaps rect: sample midpoint too
                            float mx2=(ax+cx2)/2f,my2=(ay+cy2)/2f;
                            if((ax>=rx0&&ax<=rx1&&ay>=ry0&&ay<=ry1)
                                ||(cx2>=rx0&&cx2<=rx1&&cy2>=ry0&&cy2<=ry1)
                                ||(mx2>=rx0&&mx2<=rx1&&my2>=ry0&&my2<=ry1)) hit=true;
                        }
                        if(!hit){ bx=tx; by=ty; placed=true; break; }
                    }
                    if(!placed){
                        // Zoom 5: hide low-priority Mymensingh/
                        // Barishal rather than collide; the six
                        // divisions always stay (halo fallback).
                        if(zoomForRings==5&&(i==4||i==7)) continue;
                        bx=Math.max(-viewOx+dp(3),Math.min(-viewOx+w-tw-dp(3),cand[0][0]));
                        by=cand[0][1];
                    }
                    rects[dn][0]=bx; rects[dn][1]=by-th;
                    rects[dn][2]=bx+tw; rects[dn][3]=by+dp(2); dn++;
                    cv.drawCircle(lx,ly,dpf(1.75f),ldot);
                    cv.drawText(names[i],bx,by,halo);
                    cv.drawText(names[i],bx,by,lp);
                }
            }
            // Direction arrow: rain approaching from its bearing.
            if(approaching&&nearKm>0){
                double br=Math.toRadians(nearBearing);
                float dist=Math.min(dp(120),Math.max(dp(46),
                    (float)(nearKm/WeatherEngine.kmPerPixel(latForRings,zoomForRings)*(tile/256f))));
                float sx=px+(float)(Math.sin(br)*dist), sy=py-(float)(Math.cos(br)*dist);
                float ex=px+(float)(Math.sin(br)*dp(26)), ey=py-(float)(Math.cos(br)*dp(26));
                ar.setStyle(Paint.Style.STROKE);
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
                tm.setStyle(Paint.Style.STROKE); tm.setStrokeWidth(dp(2));
                tm.setColor(Color.argb(230,255,255,255));
                cv.drawCircle(ox+(float)(tapGx*tile),oy+(float)(tapGy*tile),dp(8),tm);
            }
            // v4.41 single small soft-glowing white dot pin.
            glowP.setStyle(Paint.Style.FILL);
            glowP.setColor(Color.argb(55,255,255,255));
            cv.drawCircle(px,py,dp(7),glowP);
            pinP.setStyle(Paint.Style.FILL);
            pinP.setColor(0xFFF2F5F8);
            cv.drawCircle(px,py,dp(3),pinP);
            cv.restore();
            // v4.32 frosted time pill top-centre, green live dot.
            if(frameLabel.length()>0){
                tp.setColor(0xFFE6ECF2); tp.setTextSize(dpf(12.5f));
                tp.setTypeface(mediumTf);
                float tw=tp.measureText(frameLabel);
                float pw=tw+dp(34), ph=dp(28);
                RectF pill=pillRect;
                pill.set((w-pw)/2f,dp(10),(w+pw)/2f,dp(10)+ph);
                pp.setStyle(Paint.Style.FILL);
                pp.setColor(Color.argb(191,12,16,22));
                cv.drawRoundRect(pill,ph/2f,ph/2f,pp);
                pp.setStyle(Paint.Style.STROKE); pp.setStrokeWidth(hairline());
                pp.setColor(Color.argb(46,255,255,255));
                cv.drawRoundRect(pill,ph/2f,ph/2f,pp);
                liveP.setStyle(Paint.Style.FILL);
                liveP.setColor(frameLive?0xFF34C759:0xFF8A8A8A);
                cv.drawCircle(pill.left+dp(14),pill.centerY(),dpf(3.5f),liveP);
                cv.drawText(frameLabel,pill.left+dp(23),pill.centerY()+dpf(4.5f),tp);
            }
            // v4.32 frosted Light-Heavy legend bottom-right,
            // Universal Blue gradient matching rendered rain.
            if(!radarSatellite&&!radarSatelliteLayer){
                float lw=dp(118), lh=dp(34);
                RectF lg=legendRect;
                lg.set(w-lw-dp(10),h-lh-dp(18),w-dp(10),h-dp(18));
                lp2.setStyle(Paint.Style.FILL); lp2.setShader(null);
                lp2.setColor(Color.argb(191,12,16,22));
                cv.drawRoundRect(lg,dp(10),dp(10),lp2);
                lp2.setStyle(Paint.Style.STROKE); lp2.setStrokeWidth(hairline());
                lp2.setColor(Color.argb(46,255,255,255));
                cv.drawRoundRect(lg,dp(10),dp(10),lp2);
                if(legendGrad==null||legendGradW!=w){
                    legendGradW=w;
                    legendGrad=new LinearGradient(lg.left+dp(8),0,lg.right-dp(8),0,
                        new int[]{0xFF8FD8FF,0xFF2E9BFF,0xFF0057FF,0xFF6A2FF7},
                        null,Shader.TileMode.CLAMP);
                }
                gradP.setStyle(Paint.Style.FILL);
                gradP.setShader(legendGrad);
                segRect.set(lg.left+dp(8),lg.top+dp(7),
                    lg.right-dp(8),lg.top+dp(14));
                cv.drawRoundRect(segRect,dp(3),dp(3),gradP);
                gradP.setShader(null);
                lt.setColor(Color.argb(210,230,236,242)); lt.setTextSize(dp(9));
                cv.drawText("Light",lg.left+dp(8),lg.bottom-dp(6),lt);
                float hw=lt.measureText("Heavy");
                cv.drawText("Heavy",lg.right-dp(8)-hw,lg.bottom-dp(6),lt);
            }
            // Animation progress segments along the bottom edge.
            if(frameCount>1&&frameIdx>=0){
                float pad=dp(12), gap=dp(3);
                float segW=(w-2*pad-gap*(frameCount-1))/frameCount;
                float y0=h-dp(12);
                sp.setStyle(Paint.Style.FILL);
                for(int i=0;i<frameCount;i++){
                    sp.setColor(i==frameIdx?Color.WHITE:Color.argb(70,255,255,255));
                    float x0=pad+i*(segW+gap);
                    segRect.set(x0,y0,x0+segW,y0+dp(3));
                    cv.drawRoundRect(segRect,dp(2),dp(2),sp);
                }
            }
        }
    }
    void onRadarTap(double gx,double gy){
        if(radarView==null||gx<0||gx>=3||gy<0||gy>=3) return;
        radarView.tapGx=gx; radarView.tapGy=gy; radarView.invalidate();
        if(radarStatusTv==null) return;
        String when=radarView.frameLabel.length()>0?" \u00B7 "+radarView.frameLabel:"";
        if(radarSatellite||radarSatelliteLayer){
            radarStatusTv.setText("Satellite imagery at tapped point");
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
                // v4.37: one stray clutter pixel at the tap point
                // is not rain; require a small cluster of rain
                // pixels around the tap (real light rain has many).
                int rainPx=0;
                for(int dy=-7;dy<=7;dy++)for(int dx=-7;dx<=7;dx++){
                    int xx=bx+dx, yy=by+dy;
                    if(xx>=0&&yy>=0&&xx<b.getWidth()&&yy<b.getHeight()
                            &&WeatherEngine.isRainPixel(b.getPixel(xx,yy))) rainPx++;
                }
                rain=rainPx>=8;
            }
        }catch(Exception ignored){}
        radarStatusTv.setText((rain?"Rain detected at tapped point"
            :"Rain not detected on radar at tapped point")+when);
    }
    void refreshRadarPills(){
        for(int i=0;i<3;i++){
            if(radarZoomPills[i]==null) continue;
            boolean sel=(5+i)==radarZoom;
            radarZoomPills[i].setBackground(radarPillBg(sel));
            radarZoomPills[i].setTextColor(sel?0xFFF2F5F8:SUB);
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
                    if(radarView!=null){ radarView.viewOx=0;
                        radarView.viewOy=0; } // new zoom centred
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
        int side=dp((int)screenDp-24);
        int mapH=(int)(getResources().getDisplayMetrics().heightPixels*0.58f);
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(side,mapH);
        rlp.setMargins(0,dp(8),0,dp(6));
        radarView.setLayoutParams(rlp);
        GradientDrawable mapCard=new GradientDrawable();
        mapCard.setColor(0xFF121417);
        mapCard.setCornerRadius(dp(22));
        mapCard.setStroke(hairline(),Color.argb(31,255,255,255));
        radarView.setBackground(mapCard);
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
        TextView recenterPill=modePill("Recenter"); recenterPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); recenterPill.setTextSize(13); recenterPill.setBackground(radarPillBg(false)); recenterPill.setTextColor(SUB);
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
        radarFullPill=modePill("Fullscreen"); radarFullPill.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD)); radarFullPill.setTextSize(13); radarFullPill.setBackground(radarPillBg(false)); radarFullPill.setTextColor(SUB); // v4.41 equal inactive action pills
        radarFullPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                radarFullscreen=!radarFullscreen;
                resizeRadar(); // v4.94 shared size helper
                refreshRadarFullPill();
            }});
        row2.addView(radarFullPill);
        page.addView(row2);
        refreshRadarSatPill();
        // Timeline scrub (last ~2h) + play/pause + speed.
        radarSeek=new SeekBar(this);
        radarSeek.setContentDescription("Radar time");
        radarSeek.setMax(0); radarSeek.setProgress(0);
        // v4.41 monochrome scrubber: silver-white, no teal.
        radarSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFC9D2DC));
        radarSeek.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFF2F5F8));
        radarSeek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF3A4048));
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
        LinearLayout tickRow=new LinearLayout(this);
        radarTickRow=tickRow;
        tickRow.setOrientation(LinearLayout.HORIZONTAL);
        tickRow.setPadding(dp(14),0,dp(14),dp(2));
        page.addView(tickRow);
        refreshRadarTicks(13);
        LinearLayout ctlRow=new LinearLayout(this);
        ctlRow.setGravity(Gravity.CENTER_VERTICAL);
        ctlRow.setOrientation(LinearLayout.HORIZONTAL);
        radarPlayPill=tv("",13,0xFFF2F5F8,3);
        radarPlayPill.setGravity(Gravity.CENTER);
        GradientDrawable playBg=new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL); playBg.setColor(0xFF16191D);
        playBg.setStroke(Math.max(1,dp(1)),0xFFC9D2DC);
        radarPlayPill.setBackground(playBg);
        radarPlayPill.setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));
        radarPlayPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                radarManualPlay=true;
                if(radarPlaying){ radarUserPaused=true; stopRadarAnim(); }
                else { radarUserPaused=false; startRadarAnim(); }
                refreshRadarPlayPill();
            }});
        ctlRow.addView(radarPlayPill);
        expandTouch(radarPlayPill); // 44dp visual, 48dp hit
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
        radarStatusTv=tv("Loading radar...",13,Color.WHITE,3);
        radarStatusTv.setShadowLayer(dp(2),0,0,Color.BLACK);
        page.addView(radarStatusTv);
        TextView attr=tv("\u00A9 OpenStreetMap \u00B7 RainViewer \u00B7 geoBoundaries \u00B7 EOX",10,SUB,2);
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
        tileMemPut(url,bmp,System.currentTimeMillis());
    }
    void tileMemPut(String url,Bitmap bmp,long atMs){
        if(bmp==null) return;
        synchronized(TILE_MEM){
            Bitmap old=TILE_MEM.remove(url);
            if(old!=null) tileMemBytes-=old.getByteCount();
            TILE_MEM.put(url,bmp);
            TILE_MEM_AT.put(url,atMs);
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
        Bitmap staleHit=null;
        synchronized(TILE_MEM){
            Bitmap hit=TILE_MEM.get(url);
            Long at=TILE_MEM_AT.get(url);
            if(hit!=null&&!hit.isRecycled()&&at!=null
                    &&WeatherEngine.cacheFresh(at,System.currentTimeMillis(),ttlMs))
                return hit;
            if(hit!=null&&!hit.isRecycled()) staleHit=hit;
        }
        java.io.File f=tileDiskFile(url,kind);
        if(f!=null&&f.exists()
           &&WeatherEngine.cacheFresh(f.lastModified(),System.currentTimeMillis(),ttlMs)){
            Bitmap b=BitmapFactory.decodeFile(f.getAbsolutePath());
            if(b!=null){ tileMemPut(url,b,f.lastModified()); return b; }
            f.delete(); // corrupt cache entry
        }
        byte[] bytes=null;
        java.net.HttpURLConnection con=null;
        try{
            con=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
            con.setConnectTimeout(6000); con.setReadTimeout(6000);
            con.setRequestProperty("User-Agent","Instaweather (personal weather app)");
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
                        java.io.File tmp=new java.io.File(f.getAbsolutePath()+".tmp"
                            +Thread.currentThread().getId()+"-"+System.nanoTime());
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
            // Keep the file's own age: a stale tile must not
            // become "fresh" in memory and block refetch.
            if(b!=null){ tileMemPut(url,b,f.lastModified()); return b; }
        }
        if(staleFallback&&staleHit!=null) return staleHit;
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
                if((name.contains(".tmp")&&now-f.lastModified()>3600000L)||(!name.contains(".tmp")&&!WeatherEngine.cacheFresh(f.lastModified(),now,ttl))){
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
        // Dedupe identical URLs (satellite frames / repeated
        // tiles): one fetch, no same-file cache write race.
        final java.util.Map<String,Integer> firstIdx=
            new java.util.HashMap<>();
        for(int i=0;i<urls.length;i++)
            if(!firstIdx.containsKey(urls[i])) firstIdx.put(urls[i],i);
        java.util.concurrent.ExecutorService pool=
            java.util.concurrent.Executors.newFixedThreadPool(6);
        java.util.List<java.util.concurrent.Future<?>> futs=
            new java.util.ArrayList<>();
        for(final java.util.Map.Entry<String,Integer> e:firstIdx.entrySet()){
            final int idx=e.getValue();
            futs.add(pool.submit(new Runnable(){public void run(){
                out[idx]=fetchTile(e.getKey(),ttlMs,kind,staleFallback); }}));
        }
        for(java.util.concurrent.Future<?> fu:futs){
            try{ fu.get(20,java.util.concurrent.TimeUnit.SECONDS); }
            catch(Exception e){ fu.cancel(true); }
        }
        pool.shutdown();
        for(int i=0;i<urls.length;i++)
            if(out[i]==null) out[i]=out[firstIdx.get(urls[i])];
        return out;
    }
    // ---- animation ----
    void refreshRadarFullPill(){
        if(radarFullPill==null) return;
        radarFullPill.setBackground(radarPillBg(radarFullscreen));
        radarFullPill.setTextColor(radarFullscreen?0xFFF2F5F8:SUB);
        if(radarZoomRow!=null)
            radarZoomRow.setVisibility(radarFullscreen?View.GONE:View.VISIBLE);
    }
    void refreshRadarSatPill(){
        if(radarSatPill==null) return;
        radarSatPill.setBackground(radarPillBg(radarSatellite));
        radarSatPill.setTextColor(radarSatellite?0xFFF2F5F8:SUB);
    }
    void refreshRadarPlayPill(){
        if(radarPlayPill==null) return;
        // v4.33 black vector Play triangle / Pause bars, no emoji.
        final boolean playing=radarPlaying;
        android.graphics.drawable.Drawable icon=
            new android.graphics.drawable.Drawable(){
            public void draw(Canvas cv){
                Paint ip=new Paint(Paint.ANTI_ALIAS_FLAG);
                ip.setColor(0xFFF2F5F8); // v4.41 soft-white icon
                Rect b=getBounds();
                float cx=b.centerX(), cy=b.centerY(), u=dp(1);
                if(playing){
                    cv.drawRect(cx-7*u,cy-8*u,cx-2*u,cy+8*u,ip);
                    cv.drawRect(cx+2*u,cy-8*u,cx+7*u,cy+8*u,ip);
                }else{
                    Path tri=new Path();
                    tri.moveTo(cx-5*u,cy-9*u);
                    tri.lineTo(cx-5*u,cy+9*u);
                    tri.lineTo(cx+9*u,cy);
                    tri.close();
                    cv.drawPath(tri,ip);
                }
            }
            public void setAlpha(int a){}
            public void setColorFilter(ColorFilter cf){}
            public int getOpacity(){ return PixelFormat.TRANSLUCENT; }
        };
        radarPlayPill.setText("");
        radarPlayPill.setContentDescription(playing?"Pause radar":"Play radar");
        radarPlayPill.setForeground(icon);
    }
    // Ticks = actual frame count (was fixed 13 even for a
    // single satellite frame or dropped frames).
    void refreshRadarTicks(int count){
        if(radarTickRow==null||count==radarTickCount) return;
        radarTickCount=count;
        radarTickRow.removeAllViews();
        for(int i=0;i<Math.max(1,count);i++){
            TextView tk=tv("|",8,SUB,1); tk.setGravity(Gravity.CENTER);
            tk.setLayoutParams(new LinearLayout.LayoutParams(
                0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            radarTickRow.addView(tk);
        }
    }
    void refreshRadarSpeedPills(){
        for(int i=0;i<3;i++){
            if(radarSpeedPills[i]==null) continue;
            boolean sel=i==radarSpeedIdx;
            radarSpeedPills[i].setBackground(radarPillBg(sel));
            radarSpeedPills[i].setTextColor(sel?0xFFF2F5F8:SUB);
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
        if(radarFrames.get(idx)==null){
            // Preload not done: keep seek on the frame shown.
            if(radarSeek!=null&&radarFrameIdx>=0
                    &&radarFrameIdx<radarFrames.size()){
                radarSeekSync=true;
                radarSeek.setProgress(radarFrameIdx);
                radarSeekSync=false;
            }
            return;
        }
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
        refreshRadarTicks(radarFrames.size());
        long t=radarFrameTimes!=null&&idx<radarFrameTimes.length?radarFrameTimes[idx]:0;
        radarView.frameLabel=radarSatelliteLayer?"Satellite"
            :radarTimeLabel(t,idx==radarFrames.size()-1);
        // Green live dot only for a fresh latest radar frame;
        // satellite / old / scrubbed frames get a grey dot.
        radarView.frameLive=!radarSatelliteLayer
            &&idx==radarFrames.size()-1&&t>0
            &&System.currentTimeMillis()-t<20*60000L;
        radarView.invalidate();
    }
    void startRadarAnim(){
        stopRadarAnim();
        if(radarUserPaused) return;
        if(radarFrames==null||radarFrames.size()<2) return;
        int ready=0;
        for(Bitmap[][] fr:radarFrames) if(fr!=null) ready++;
        if(ready<2) return; // preload pending: completion restarts
        if(radarScroll==null||radarScroll.getVisibility()!=View.VISIBLE||!resumed) return;
        radarPlaying=true;
        if(radarStep==null){
            radarStep=new Runnable(){public void run(){
                if(!radarPlaying||radarFrames==null||radarFrames.size()<2) return;
                if(radarScroll==null||radarScroll.getVisibility()!=View.VISIBLE||!resumed){
                    radarPlaying=false; return;
                }
                int next=radarFrameIdx;
                for(int k=1;k<=radarFrames.size();k++){
                    int cand=(radarFrameIdx+k)%radarFrames.size();
                    if(radarFrames.get(cand)!=null){ next=cand; break; }
                }
                if(next==radarFrameIdx){
                    radarPlaying=false; refreshRadarPlayPill(); return;
                }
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
        // Saved zoom/speed/satellite win on every open: auto
        // zoom/play must never override what the user chose.
        radarZoom=Math.max(5,Math.min(7,pr.getInt("radarZoom",radarZoom)));
        radarSpeedIdx=Math.max(0,Math.min(2,
            pr.getInt("radarSpeedIdx",radarSpeedIdx)));
        radarSatellite=pr.getBoolean("radarSatellite",radarSatellite);
        radarUserPaused=false;
        radarManualZoom=pr.contains("radarZoom");
        radarManualPlay=pr.contains("radarSpeedIdx");
        radarAutoZoomDone=false;
        refreshRadarPills(); refreshRadarSpeedPills();
        refreshRadarSatPill(); refreshRadarFullPill(); resizeRadar();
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
                if(resumed) radarHandler.postDelayed(radarRefresh,60000); // v4.94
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
        if(radarView!=null){ // stale tap marker / arrow from old data
            radarView.tapGx=-1; radarView.tapGy=-1;
            radarView.nearKm=-1; radarView.approaching=false;
            radarView.frameLive=false; radarView.invalidate();
        }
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
                // RainViewer Satellite IR is closed (empty list);
                // satellite mode uses free EOX Sentinel-2 imagery.
                JSONArray past=root.getJSONObject("radar").getJSONArray("past");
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
                    latestUrls[k]=satMode
                        ?"https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2020_3857/default/g/"
                            +z+"/"+(cy+dy)+"/"+(cx+dx)+".jpg"
                        :host+paths[count-1]+"/512/"+z+"/"
                            +(cx+dx)+"/"+(cy+dy)+"/2/1_0.png";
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
                    // Radar tiles failed: free EOX satellite
                    // imagery fallback, labelled satellite.
                    try{
                        String[] satUrls=new String[9]; int sk=0;
                        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++,sk++)
                            satUrls[sk]="https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2020_3857/default/g/"
                                +z+"/"+(cy+dy)+"/"+(cx+dx)+".jpg";
                        Bitmap[] satFlat=fetchTilesParallel(satUrls,TILE_TTL_OSM,"sat",true);
                        int got=0;
                        for(int i=0;i<9;i++){ latest[i/3][i%3]=satFlat[i]; if(satFlat[i]!=null)got++; }
                        if(got>0){ satelliteLayer=true; latestMissing=9-got; }
                    }catch(Exception ignored){}
                    if(!satelliteLayer) throw new Exception("rain tiles failed");
                }
                // Nearest detected rain from the latest frame.
                double[] near=satelliteLayer?null
                    :nearestRainInFrame(latest,lat,z,fx,fy);
                final double nearKm=(near==null?-1:near[0]);
                final double nearBearing=(near==null?0:near[1]);
                String nearText;
                if(satMode) nearText="Satellite imagery";
                else if(satelliteLayer) nearText="Rain radar unavailable";
                else if(near==null||near[0]>300)
                    nearText="Rain not detected on radar near you";
                else if(near[0]<3) nearText="Rain detected at your location";
                else nearText="Nearest rain detected ~"+Math.round(near[0])+" km "
                    +WeatherEngine.directionName(near[1]);
                String when=!satelliteLayer&&times[count-1]>0?new SimpleDateFormat("hh:mm a",Locale.ENGLISH)
                    .format(new Date(times[count-1])):"";
                StringBuilder sb=new StringBuilder(nearText);
                if(when.length()>0) sb.append(" \u00B7 ").append(when);
                if(place.length()>0) sb.append(" \u00B7 ").append(place);
                if(satelliteLayer&&!satMode) sb.append(" \u00B7 satellite imagery");
                else if(latestMissing>0) sb.append(" \u00B7 partial data");
                final String st=sb.toString();
                // Satellite imagery is one static layer: a
                // single frame, never 13 identical timeline
                // frames with different time labels. Same for
                // the satellite fallback (older rain frames
                // must not mix into a satellite timeline).
                final boolean satLayerFinal=satelliteLayer;
                final java.util.List<Bitmap[][]> frames=
                    new java.util.ArrayList<>();
                final long[] uiTimes;
                if(satelliteLayer){
                    frames.add(latest);
                    uiTimes=new long[]{times[count-1]};
                }else{
                    for(int i=0;i<count;i++) frames.add(null);
                    frames.set(count-1,latest);
                    uiTimes=times;
                }
                runOnUiThread(new Runnable(){public void run(){
                    if(gen!=radarGen||radarView==null) return;
                    radarFrames=frames; radarFrameTimes=uiTimes;
                    // Shadow open-app radar truth: cached frames
                    // only, no new fetch, user pixel fx/fy.
                    try{ int echoFrames=0, validFrames=0;
                        long obsMs=0;
                        for(int fi=frames.size()-1;
                                fi>=0&&validFrames<2;fi--){
                            Bitmap[][] fr=frames.get(fi);
                            if(fr==null||fi>=uiTimes.length) continue;
                            long frameAge=System.currentTimeMillis()
                                -uiTimes[fi];
                            if(frameAge<0||frameAge>15L*60*1000) continue;
                            Bitmap tile=fr[1][1];
                            if(tile==null) continue;
                            int px=(int)(fx*tile.getWidth());
                            int py=(int)(fy*tile.getHeight());
                            if(px<0||py<0||px>=tile.getWidth()
                                    ||py>=tile.getHeight()) continue;
                            validFrames++;
                            if(obsMs==0) obsMs=uiTimes[fi];
                            if(WeatherEngine.isRainPixel(
                                    tile.getPixel(px,py))) echoFrames++;
                        }
                        int echoFlag=validFrames>=2
                            ?(echoFrames>=2?1:(echoFrames==0?0:-1)):-1;
                        ShadowProof.radarSnap=new double[]{obsMs,
                            echoFlag,validFrames,lat,lon,
                            System.currentTimeMillis()};
                    }catch(Throwable ignored){}
                    radarSatelliteLayer=satLayerFinal;
                    radarView.base=base;
                    radarView.cxFrac=fx; radarView.cyFrac=fy;
                    radarView.nearKm=nearKm; radarView.nearBearing=nearBearing;
                    radarView.latForRings=lat; radarView.zoomForRings=z;
                    radarView.centreLat=lat; radarView.centreLon=lon;
                    if(radarLegendRow!=null)
                        radarLegendRow.setVisibility(View.GONE); // legend inside map
                    showRadarFrame(frames.size()-1);
                    if(radarStatusTv!=null) radarStatusTv.setText(st);
                    // Auto zoom by nearest-rain distance, once per
                    // open, never against a manual zoom.
                    if(!satLayerFinal&&!radarManualZoom&&!radarAutoZoomDone){
                        radarAutoZoomDone=true;
                        int target=(nearKm<0||nearKm>300)?7:(nearKm>=100?6:7); // v4.23 favour 7; widen only for far rain 100-300km
                        if(target!=radarZoom){
                            radarZoom=target; refreshRadarPills(); loadRadar();
                        }
                    }
                }});
                // Preload the older frames, then start the loop.
                if(count>1&&!satelliteLayer){
                    String[] urls=new String[(count-1)*9];
                    int u=0;
                    for(int i=0;i<count-1;i++)
                        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++,u++)
                            urls[u]=satMode
                                ?"https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2020_3857/default/g/"
                                    +z+"/"+(cy+dy)+"/"+(cx+dx)+".jpg"
                                :host+paths[i]+"/512/"+z+"/"
                                    +(cx+dx)+"/"+(cy+dy)+"/2/1_0.png";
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
    // v4.41 Radar monochrome pills: dark charcoal interior,
    // silver-white outline when active, hairline grey inactive.
    GradientDrawable radarPillBg(boolean selected){
        GradientDrawable g=new GradientDrawable();
        g.setColor(selected?0xFF16191D:0xFF111315);
        g.setCornerRadius(dp(18));
        g.setStroke(Math.max(1,dp(1)),
            selected?0xFFC9D2DC:0xFF3A4048);
        return g;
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
        expandTouch(t); // 48dp invisible hit; pill visual unchanged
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
        expandTouch(back); // hit area only; header layout unchanged
        back.setGravity(Gravity.CENTER_VERTICAL);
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
        pinBtn.setPadding(0,0,0,0);
        pinBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(28),dp(28))); // 28dp visual box, as before: glyph and input-row height unchanged
        expandTouch(pinBtn); // invisible 48dp hit via ancestor delegate; no layout shift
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
                row.setPadding(dp(14),dp(12),dp(10),dp(12));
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
                row.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){selectPlace(name,la,lo);}});
                TextView del=tv("\u00D7",17,SUB,1); // small delete icon at the side
                del.setGravity(Gravity.CENTER);
                del.setPadding(dp(8),dp(2),dp(4),dp(2));
                expandTouch(del); // hit area only; row layout unchanged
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
                final String r=WeatherEngine.check(MainActivity.this);
                runOnUiThread(new Runnable(){public void run(){
                    refreshUi();
                    statusTv.setText("error".equals(r)
                        ?"Route to "+place+" is set, but weather check failed. Check internet."
                        :"Route to "+place+" is on. Emergency updates will come first.");
                }});
            }}).start();
            return;
        }
        WeatherEngine.saveManualPlace(MainActivity.this,la,lo,place);
        closePanels();
        statusTv.setText("Place set: "+place+". Loading weather...");
        new Thread(new Runnable(){public void run(){
            final String r=WeatherEngine.check(MainActivity.this);
            runOnUiThread(new Runnable(){public void run(){
                refreshUi();
                statusTv.setText("error".equals(r)
                    ?"Place set: "+place+", but weather check failed. Check internet."
                    :"Showing weather for "+place+". Pull down to go back to your own place.");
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
        // Mode switch preserves the typed query and its
        // results: the same places are valid in either mode,
        // and tapping one acts in the now-selected mode.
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
    JSONArray openMeteoSearch(final String q,final boolean[] partialOut){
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
        if(partialOut!=null&&partialOut.length>0)
            partialOut[0]=(parts[0]==null||parts[1]==null);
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
    // Status still inside its cooldown window? A future
    // timestamp (clock moved) counts as expired, not fresh.
    boolean statusFresh(String statusPref,long windowMs){
        long at=pr.getLong(statusPref+"At",0);
        long now=System.currentTimeMillis();
        return at>0&&now>=at&&now-at<windowMs;
    }
    void searchPlace(final boolean live){
        final String q=searchInput.getText().toString().trim();
        if(q.length()==0){ if(!live) showPopup("Type a place name first"); return; }
        final String key=SecretStore.get(pr,"barikoiKey");
        final String gkey=SecretStore.get(pr,"googleDemoKey");
        // 429 = cooldown, not forever: Google daily demo
        // limit retries after 6h, Barikoi rate limit after
        // 1h; 401/403 stay off until the key is re-saved
        // (saving clears the status). googleStatusAt is the
        // cap clock, so an old "cap"/"429" cannot block search
        // for days.
        final boolean useGoogle=gkey.length()>=8&&q.length()>=3
            &&!"403".equals(pr.getString("googleStatus",""))
            &&!("429".equals(pr.getString("googleStatus",""))
                &&statusFresh("googleStatus",6*3600*1000L))
            &&!("cap".equals(pr.getString("googleStatus",""))
                &&statusFresh("googleStatus",3600*1000L));
        final boolean useBarikoi=key.length()>=8&&q.length()>=3
            &&!"401".equals(pr.getString("barikoiStatus",""))
            &&!("429".equals(pr.getString("barikoiStatus",""))
                &&statusFresh("barikoiStatus",3600*1000L));
        final String mode=useGoogle?"g":(useBarikoi?"b":"o");
        JSONArray cached=searchCacheGet(mode,q);
        if(cached!=null){ ++searchGen; showSearchResults(cached,live); return; }
        final int gen=++searchGen;
        searchResults.removeAllViews();
        if(!live) searchResults.addView(tv("Searching...",14,MUTED,1));
        new Thread(new Runnable(){public void run(){
            JSONArray results=null;
            boolean barikoiAnswered=false, googleAnswered=false;
            boolean googleEmpty=false;
            if(useGoogle){
                results=googleFetch(q,gkey);
                if(results!=null&&results.length()>0) googleAnswered=true;
                else if(results!=null){
                    // True no-match: fall through to Barikoi/
                    // Open-Meteo. Caching the empty Google
                    // result here would hide that fallback
                    // for 24h on every repeat of this query.
                    googleEmpty=true;
                    results=null;
                }
            }
            if(results==null&&useBarikoi){
                results=barikoiFetch(q,key);
                if(results!=null&&results.length()>0) barikoiAnswered=true;
                else results=null;
            }
            if(results==null){
                boolean[] partial=new boolean[1];
                results=openMeteoSearch(q,partial);
                if(results!=null&&!partial[0]){
                    searchCachePut("o",q,results);
                    // Barikoi truly found nothing: remember under its mode
                    // too, so foreign queries do not burn free calls.
                    if(useBarikoi&&"ok".equals(pr.getString("barikoiStatus","")))
                        searchCachePut("b",q,results);
                    if(googleEmpty) searchCachePut("g",q,results);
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
            +"|h"+(System.currentTimeMillis()/3600000L)
            +"|w"+(int)(getResources().getDisplayMetrics().widthPixels
                /getResources().getDisplayMetrics().density)).hashCode(); // v4.94 rotation
        if(hash==lastUiHash&&content.getChildCount()>0) return;
        lastUiHash=hash;
        content.removeAllViews();
        ringView=null; heroIcon=null;
        JSONObject ui=null;
        try{ String s=pr.getString("uiData",null); if(s!=null) ui=new JSONObject(s); }
        catch(Exception e){}
        String place=pr.getString("place","");
        if(place.length()==0) place="Current location";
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
        if(uiPlace.length()==0) uiPlace=place; // Bangla names kept as-is
        addAddress(uiPlace);
        // v4.77 freshness caption removed (user request);
        // auto-refresh logic unchanged.
        content.addView(ringSection(ui,code,isDay,temp));

        // 24-hour forecast
        JSONArray hourly=ui.optJSONArray("hourly");
        if(hourly!=null&&hourly.length()>0) content.addView(hourlyCard(hourly,daily));

        // Multi-day forecast
        if(daily!=null&&daily.length()>0) content.addView(dailyCard(daily,isDay,ui));

        // AQI / UV / Wind / Humidity row
        double uv=ui.has("uv")?ui.optDouble("uv",-1):-1;
        boolean uvIsPeak=false;
        if(uv<0&&today!=null&&today.has("uvMax")){
            uv=today.optDouble("uvMax",-1); uvIsPeak=uv>=0;
        } // daily peak is never shown as the current UV
        int aqi=ui.optInt("aqi",-1);
        String aqiAge=aqi>=0?aqiAgeText(ui.optLong("aqiAt",0)):"";
        float screenDp2=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        boolean hasWind=ui.has("wind");
        double windKmh=hasWind?ui.optDouble("wind",0):0;
        View cAqi=homeDetailCard("AQI",aqi>=0?String.valueOf(aqi):"--",aqi>=0?aqiShort(aqi)+(aqiAge.length()>0?" \u00B7 "+aqiAge:""):"No data",true,aqi);
        View cUv=homeDetailCard("UV",uv>=0?String.valueOf(Math.round(uv)):"--",
            uv>=0?(uvIsPeak?"Peak today \u00B7 ":"")+uvLevel(uv):"No data",true);
        View cWind=homeDetailCard("Wind",hasWind?Math.round(windKmh)+" km/h":"--",
            hasWind?(ui.has("windDir")?windDir(ui.optDouble("windDir",0))+" \u00B7 ":"")
                +beaufortShort(windKmh):"No data",true);
        View cHum=homeDetailCard("Humidity",
            ui.has("humidity")?Math.round(ui.optDouble("humidity",0))+"%":"--",
            ui.has("humidity")?humidityCue(ui.optDouble("humidity",0)):"No data",true);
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
        double vis=ui.has("visibility")?ui.optDouble("visibility",-1):-1;
        int visSource=ui.has("visSource")?ui.optInt("visSource",-1):-1;
        int fogState=ui.has("fogState")?ui.optInt("fogState",0):0;
        String visSub=vis>=0?visibilityCue(vis/1000.0):"No data";
        if(fogState==3) visSub="Dense fog";
        else if(fogState==2) visSub="Fog likely";
        if(vis>=0&&visSource==2) visSub+=" \u00B7 Station";
        else if(vis>=0&&visSource==1) visSub+=" \u00B7 Live";
        else if(vis>=0&&visSource==0) visSub+=" \u00B7 Model";
        double pressure=ui.has("pressure")?ui.optDouble("pressure",0):0;
        boolean hasRainToday=today!=null&&today.has("rainSum");
        double rainToday=hasRainToday?today.optDouble("rainSum",0):0;
        content.addView(pressureCard(pressure));
        boolean hasGust=ui.has("gust");
        double gustKmh=hasGust?ui.optDouble("gust",0):0;
        long gustDiff=Math.round(gustKmh)-Math.round(windKmh); // v4.76 delta from displayed rounded ints
        content.addView(rowOf(
            homeDetailCard("Visibility",vis>=0?String.format(Locale.ENGLISH,"%.1f km",vis/1000.0):"--",
                visSub,false),
            homeDetailCard("Precipitation",
                ui.has("rainProb")?ui.optInt("rainProb",0)+"%":"--",
                hasRainToday?"Next 2h \u00B7 "
                    +String.format(Locale.ENGLISH,"%.1f mm",rainToday)+" today"
                    :"No data",false)));
        content.addView(rowOf(
            homeDetailCard("Dew Point",ui.has("dew")?Math.round(ui.optDouble("dew",0))+"\u00B0":"--",
                ui.has("dew")?dewCue(ui.optDouble("dew",0)):"No data",false),
            homeDetailCard("Wind Gusts",hasGust?Math.round(gustKmh)+" km/h":"--",
                hasGust?((hasWind&&gustDiff>0?"+"+gustDiff+" vs wind":"Steady")
                +" \u00B7 "+beaufortShort(gustKmh)):"No data",false)));

        // Sunrise / sunset arc
        if(today!=null) content.addView(sunCard(daily,isDay));

        animateIn();
        if(ringView!=null){ if(!ringSwept){ ringSwept=true; ringView.sweepIn(); } if(resumed) ringView.startRotation(); }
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
        LinearLayout c=card(); c.setBackground(glassCardBg());
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left=new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView plab=tv("PRESSURE",12,HOME_SEC,3); plab.setLetterSpacing(0.12f);
        left.addView(plab);
        LinearLayout prow=new LinearLayout(this);
        prow.setOrientation(LinearLayout.HORIZONTAL); prow.setGravity(Gravity.BOTTOM);
        prow.setPadding(0,dp(4),0,0);
        prow.addView(tv(pressure>0?String.valueOf(Math.round(pressure)):"--",26,HOME_PRI,2));
        if(pressure>0){ TextView pu=tv("hPa",16,HOME_SEC,2);
            pu.setPadding(dp(4),0,0,dp(3)); prow.addView(pu); }
        left.addView(prow);
        // No real 3h history in payload: neutral cue, never fake trend.
        left.addView(tv(pressureCue(pressure),13,HOME_SEC,2));
        c.addView(left);
        LinearLayout right=new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        PremiumViews.GaugeView gauge=new PremiumViews.GaugeView(this);
        gauge.setPressure(pressure); // arc = position in 980-1040 hPa
        gauge.setLayoutParams(new LinearLayout.LayoutParams(dp(76),dp(42)));
        right.addView(gauge);
        LinearLayout scale=new LinearLayout(this);
        scale.setOrientation(LinearLayout.HORIZONTAL);
        TextView sLo=tv("980",11,0xFF888888,2);
        sLo.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView sHi=tv("1040",11,0xFF888888,2); sHi.setGravity(Gravity.RIGHT);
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
        placeRow.setPadding(dp(8),dp(30),dp(8),dp(10)); // v4.77 caption removed, clean gap
        PremiumViews.TopIconView pin=new PremiumViews.TopIconView(this,PremiumViews.TopIconView.PIN);
        LinearLayout.LayoutParams pinLp=new LinearLayout.LayoutParams(dp(20),dp(20));
        pinLp.setMargins(0,0,dp(6),0); // normal white pin 20dp, 6dp gap to text
        pin.setTint(HOME_PRI);
        pin.setLayoutParams(pinLp);
        placeRow.addView(pin);
        int ps=place.length()>26?17:place.length()>19?19:21;
        TextView placeTv=tv(place,ps,HOME_PRI,3); // v4.74 off-white, no halation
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
        boolean emerg=ui.optBoolean("emergency",false)||WeatherEngine.isThunder(code)||code==65||code==82||ui.optDouble("gust",0)>=40;
        JSONArray hr=ui.optJSONArray("hourly");
        if(hr!=null&&hr.length()>1){
            JSONObject h0=hr.optJSONObject(0), h1=hr.optJSONObject(1);
            if(h0!=null&&h1!=null){
                if(WeatherEngine.isThunder(h1.optInt("code",0))) emerg=true;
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
        heroIcon.setHeroNight(true); // balanced moon-cloud at night
        heroIcon.set(code,isDay);
        heroIcon.setLayoutParams(new LinearLayout.LayoutParams(dp(52),dp(52)));
        iconTemp.addView(heroIcon);
        TextView bigTemp=tv(ui.has("temp")?Math.round(temp)+"\u00B0":"--",46,HOME_PRI,2);
        bigTemp.setPadding(dp(6),0,0,0);
        iconTemp.addView(bigTemp);
        center.addView(iconTemp);
        // v4.74 condition named once (pill below); dial line
        // is Feels/H/L only, clear of inner ticks.
        // v4.76 compact H/L + autosize: full line always fits,
        // zero ellipsis, clear of inner ticks even negative.
        // H/L from TODAY's daily entry (cached ui may be from
        // yesterday; its tmax/tmin are then yesterday's).
        JSONArray hlDaily=ui.optJSONArray("daily");
        int hlTi=todayIndex(hlDaily);
        JSONObject hlToday=hlTi>=0?hlDaily.optJSONObject(hlTi):null;
        double hlMax=hlToday!=null&&hlToday.has("max")?hlToday.optDouble("max",temp):ui.optDouble("tmax",temp);
        double hlMin=hlToday!=null&&hlToday.has("min")?hlToday.optDouble("min",temp):ui.optDouble("tmin",temp);
        boolean hasHl=(hlToday!=null&&(hlToday.has("max")||hlToday.has("min")))
            ||ui.has("tmax")||ui.has("tmin");
        TextView detail=tv((ui.has("feels")?"Feels "
                +Math.round(ui.optDouble("feels",temp))+"\u00B0":"Feels --")
            +(hasHl?" \u00B7 H"+Math.round(hlMax)+"\u00B0 \u00B7 L"
                +Math.round(hlMin)+"\u00B0":""),
            13,HOME_SEC,2); // v4.83 exact 13sp subtitle
        detail.setGravity(Gravity.CENTER);
        detail.setMaxLines(1); // autosize pattern, not singleLine
        detail.setEllipsize(null);
        detail.setLetterSpacing(-0.02f);
        detail.setPadding(dp(6),0,dp(6),0); // v4.83 exact 6dp each side, degree full visible
        detail.setAutoSizeTextTypeUniformWithConfiguration(10,13,1,
            android.util.TypedValue.COMPLEX_UNIT_SP);
        detail.setMaxWidth(dp(ringDp-44)); // v4.82 wider safe margin inside ticks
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
        emergPillNormal=WeatherEngine.isThunder(code)?"STORM":shortCond(code).toUpperCase(Locale.ENGLISH);
        String situation=emerg?"EMERGENCY":emergPillNormal;
        TextView pill=tv(situation,12,emerg?0xFFFF453A:HOME_PRI,3);
        emergPillTv=pill;
        pill.setLetterSpacing(0.08f);
        pill.setBackground(pillGlassBg(emerg));
        pill.setPadding(dp(16),dp(10),dp(16),dp(10));
        pill.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            if(!EmergencyCoordinator.isWindowOpen(MainActivity.this)
                ||EmergencyCoordinator.isDismissed(MainActivity.this)) return;
            LinearLayout box=new LinearLayout(MainActivity.this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundColor(0xFF000000);
            box.setPadding(dp(24),dp(24),dp(24),dp(16));
            TextView t1=tv("Dismiss emergency?",20,0xFFFFFFFF,3);
            String src=EmergencyCoordinator.currentSource(MainActivity.this);
            if(src==null||src.equals("notify")||src.equals("local")
                ||src.equals("blocked-notif")) src="Active emergency alert";
            TextView t2=tv(src+"\nRed ring and sound will stop. Monitoring will continue.",15,0xFFCCCCCC,1);
            t2.setPadding(0,dp(12),0,dp(20));
            LinearLayout row=new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.END);
            final android.app.AlertDialog[] dlg=new android.app.AlertDialog[1];
            TextView no=tv("NO",15,0xFFFFFFFF,3); no.setPadding(dp(20),dp(12),dp(20),dp(12));
            TextView yes=tv("YES",15,0xFFFFFFFF,3); yes.setPadding(dp(20),dp(12),dp(8),dp(12));
            no.setOnClickListener(new View.OnClickListener(){public void onClick(View v){dlg[0].dismiss();}});
            yes.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
                EmergencyCoordinator.dismissCurrent(MainActivity.this);
                refreshEmergTest(); dlg[0].dismiss();}});
            row.addView(no); row.addView(yes);
            box.addView(t1); box.addView(t2); box.addView(row);
            dlg[0]=new android.app.AlertDialog.Builder(MainActivity.this)
                .setView(box).create();
            dlg[0].show();
            dlg[0].getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(0xFF000000));
        }});
        legend.addView(pill);
        // Pill legend shades = ring tick colours (below):
        // dim, grey, light grey, premium red heavy.
        // Active level taller + white outline, shade kept.
        // Legend = MinuteRingView.tickColor scale exactly:
        // <0.05 dim, <0.30 grey, <1.00 light, >=1.00 heavy red.
        int activeBar=maxBucket<0.05?0:maxBucket<0.30?1:maxBucket<1.00?2:3;
        String[] barCols={"#3A3A3A","#5A5A5A","#828282","#B03A2E"};
        String[] barDim={"#3A3A3A","#4A4A4A","#6A6A6A","#A5AAAF"};
        boolean firstBar=true;
        for(int bi=0;bi<4;bi++){
            View p=new View(this);
            GradientDrawable bgd=solid(bi==activeBar?barCols[bi]:barDim[bi],5);
            bgd.setStroke(Math.max(1,dp(1)),bi==activeBar?0xFFEDEDED:0xFF5A5A5A);
            p.setBackground(bgd);
            LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(dp(20),dp(bi==activeBar?11:9));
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
        TextView t=tv(top,12,HOME_SEC,2);
        t.setGravity(Gravity.CENTER); t.setSingleLine(true);
        col.addView(t);
        return col;
    }
    View hourlyCard(JSONArray hourly,JSONArray daily){
        LinearLayout c=card(); c.setBackground(glassCardBg());
        TextView title=tv("24-hour forecast",20,HOME_PRI,3);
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
            iv.setHomeNight(true); // v4.74 all night hours night icons
            // Current hour: real day/night now. Other hours: middle of the
            // hour vs sunrise/sunset (17:00 column, sunset 17:15 = moon).
            long probe=(hourMs<=nowMs&&nowMs<hourMs+3600*1000L)
                ?nowMs:hourMs+30*60*1000L;
            iv.set(o.optInt("code",1),isDayAt(probe,daily,o.optInt("isDay",1)));
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(28),dp(28))); // hourly icon 28dp
            col.addView(iv);
            TextView tt=tv(o.has("temp")?Math.round(o.optDouble("temp",0))+"\u00B0":"--",16,HOME_PRI,2);
            tt.setGravity(Gravity.CENTER);
            col.addView(tt);
            strip.addView(col);
        }
        while(sunIdx<sunEvents.size()){
            strip.addView(sunEventCol(sunIsos.get(sunIdx),sunEvents.get(sunIdx)[1]==1));
            sunIdx++;
        }
        hs.addView(strip);
        c.addView(fadeRight(hs,56)); // v4.75 earlier right fade
        return c;
    }
    View sunEventCol(String iso,boolean isSunset){
        LinearLayout col=forecastCol(fmtTime(iso),null,false);
        col.setLayoutParams(new LinearLayout.LayoutParams(dp(60),ViewGroup.LayoutParams.WRAP_CONTENT));
        PremiumViews.IconView iv=new PremiumViews.IconView(this);
        if(isSunset) iv.setSunset(); else iv.setSunrise();
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(28),dp(28))); // sun event icon 28dp
        col.addView(iv);
        TextView tt=tv(isSunset?"Sunset":"Sunrise",15,HOME_PRI,2);
        tt.setGravity(Gravity.CENTER);
        col.addView(tt);
        return col;
    }
    // v4.72 real 3D calendar base image (user image 2 as
    // transparent PNG drawable calendar_base, DEC/25/red dot
    // masked out of the asset) + ONLY live dynamic month/day
    // text centred on top. No flat custom vector drawing.
    // Month/date auto-update daily, red dot only govt
    // holiday, white dot if event today, none on normal day.
    // No page-flip animation.
    static Bitmap calBaseBmp=null;
    class CalendarIconView extends View{
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Runnable midnight=new Runnable(){public void run(){
            invalidate(); scheduleMidnight(); }};
        CalendarIconView(){ super(MainActivity.this);
            if(calBaseBmp==null) calBaseBmp=BitmapFactory.decodeResource(
                getResources(),R.drawable.calendar_base); }
        void scheduleMidnight(){
            removeCallbacks(midnight);
            Calendar n=Calendar.getInstance();
            n.add(Calendar.DAY_OF_YEAR,1);
            n.set(Calendar.HOUR_OF_DAY,0); n.set(Calendar.MINUTE,0);
            n.set(Calendar.SECOND,2); n.set(Calendar.MILLISECOND,0);
            postDelayed(midnight,Math.max(1000L,
                n.getTimeInMillis()-System.currentTimeMillis()));
        }
        protected void onAttachedToWindow(){ super.onAttachedToWindow();
            scheduleMidnight(); }
        protected void onDetachedFromWindow(){
            removeCallbacks(midnight); super.onDetachedFromWindow(); }
        protected void onDraw(Canvas cv){
            float w=getWidth(),h=getHeight(); if(w==0||h==0) return;
            Calendar today=Calendar.getInstance();
            String mon=new SimpleDateFormat("MMM",Locale.ENGLISH)
                .format(today.getTime()).toUpperCase(Locale.ENGLISH);
            String dom=String.valueOf(today.get(Calendar.DAY_OF_MONTH));
            boolean hol=BdCalendar.holiday(MainActivity.this,today)!=null;
            boolean ev=!BdCalendar.eventsOn(MainActivity.this,today).isEmpty();
            // real 3D base image, transparent background
            p.reset(); p.setAntiAlias(true); p.setFilterBitmap(true);
            if(calBaseBmp!=null) cv.drawBitmap(calBaseBmp,null,
                new RectF(0,0,w,h),p);
            // ONLY live dynamic month + day, clean centred
            p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
            p.setColor(0xFFF2F2F2); p.setTextSize(w*0.135f);
            Paint.FontMetrics fm=p.getFontMetrics();
            cv.drawText(mon,w*0.50f,h*0.335f-(fm.ascent+fm.descent)/2f,p);
            p.setColor(0xFF171717);
            p.setTextSize(w*(dom.length()>1?0.34f:0.36f));
            fm=p.getFontMetrics();
            cv.drawText(dom,w*0.50f,h*0.655f-(fm.ascent+fm.descent)/2f,p);
            // dot: red holiday only, white event, none normal
            if(hol||ev){
                float dx=w*0.859f,dy=h*0.217f,dr=w*0.032f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(hol?0xFFE53935:0xFFFFFFFF);
                cv.drawCircle(dx,dy,dr,p);
                p.setColor(Color.argb(170,255,255,255));
                cv.drawCircle(dx-dr*0.35f,dy-dr*0.35f,dr*0.32f,p);
            }
        }
    }
    View dailyCard(final JSONArray daily,int todayIsDay,final JSONObject ui){
        LinearLayout c=card(); c.setBackground(glassCardBg());
        // v4.72 header: title left, real 3D calendar icon
        // above Tue column with clean right/top margin so
        // rings never collide with card border or Tue.
        float screenDpH=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        int colWH=Math.max(dp(56),dp((int)((screenDpH-28-32)/5)));
        FrameLayout head=new FrameLayout(this);
        head.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(68)));
        LinearLayout titleBox=new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.addView(tv("Multi-day forecast",20,HOME_PRI,3));
        TextView tapHint=tv("Tap a day for full-day detail",12,HOME_SEC,2);
        tapHint.setPadding(0,dp(2),0,0); titleBox.addView(tapHint);
        head.addView(titleBox,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        CalendarIconView calIcon=new CalendarIconView();
        calIconView=calIcon;
        calIcon.setContentDescription("Calendar");
        android.util.TypedValue rip=new android.util.TypedValue();
        if(getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,rip,true))
            calIcon.setBackgroundResource(rip.resourceId);
        calIcon.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ closePanels();
                startActivity(new android.content.Intent(MainActivity.this,
                    CalendarActivity.class)); }});
        String fifth=daily.length()>4
            ?dayLabel(daily.optJSONObject(4)==null?""
                :daily.optJSONObject(4).optString("date",""),4):"Tue";
        Paint measure=new Paint();
        measure.setTextSize(15*getResources().getDisplayMetrics().scaledDensity);
        measure.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        int labelW=(int)measure.measureText(fifth);
        // v4.73 icon nudged up 5dp (asset unchanged, no
        // transparent top padding to trim: rings start at
        // asset top). Icon 60x64dp, right margin 4dp same,
        // top margin 2dp -> -3dp: card top padding 14dp
        // leaves ~11dp visible gap below card top border,
        // rings never touch it; breathing room above Tue
        // grows by 5dp. Clip off so raised rings not cut.
        head.setClipChildren(false);
        c.setClipChildren(false); c.setClipToPadding(false);
        int headW=dp((int)(screenDpH-60));
        FrameLayout.LayoutParams calLp=new FrameLayout.LayoutParams(dp(60),dp(64));
        calLp.gravity=Gravity.TOP|Gravity.LEFT;
        calLp.setMargins(Math.max(0,headW-dp(64)),-dp(3),0,0);
        head.addView(calIcon,calLp);
        c.addView(head);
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
            if(o.has("min")) wMin=Math.min(wMin,o.optDouble("min",0));
            if(o.has("max")) wMax=Math.max(wMax,o.optDouble("max",0));
        }
        if(wMin==Double.MAX_VALUE){ wMin=0; wMax=1; }
        for(int i=0;i<daily.length();i++){
            JSONObject o=daily.optJSONObject(i); if(o==null) continue;
            LinearLayout col=new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(colW,ViewGroup.LayoutParams.WRAP_CONTENT));
            // v4.74 fixed-height slots: Tomorrow never shifts
            // its column; every row shares one baseline.
            TextView day=tv(dayLabel(o.optString("date",""),i),15,HOME_PRI,2);
            day.setGravity(Gravity.CENTER);
            day.setMaxLines(1); day.setEllipsize(null); // autosize
            day.setAutoSizeTextTypeUniformWithConfiguration(10,15,1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
            day.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,dp(20)));
            col.addView(day);
            TextView date=tv(dateLabel(o.optString("date","")),12,HOME_SEC,2);
            date.setGravity(Gravity.CENTER); date.setSingleLine(true);
            date.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,dp(16)));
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
            if(dc.equals("Partly Cloudy"))dc="P. Cloudy";
            if(dc.equals("Mostly Clear"))dc="M. Clear";
            if(dc.equals("Thunderstorm"))dc="Storm";
            if(dc.equals("Freezing Rain"))dc="Frz. Rain";
            TextView cond=tv(dc,12,HOME_SEC,2);
            cond.setGravity(Gravity.CENTER); cond.setSingleLine(true);
            cond.setMaxLines(1); cond.setEllipsize(TextUtils.TruncateAt.END);
            cond.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,dp(16)));
            col.addView(cond);
            PremiumViews.RangeBarView bar=new PremiumViews.RangeBarView(this);
            bar.set(o.has("min")?o.optDouble("min",0):wMin,
                    o.has("max")?o.optDouble("max",0):wMax,wMin,wMax);
            if(!o.has("min")&&!o.has("max")) bar.setVisibility(View.INVISIBLE);
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(dp(44),dp(7));
            blp.setMargins(0,dp(5),0,dp(4));
            bar.setLayoutParams(blp);
            col.addView(bar);
            LinearLayout loHi=new LinearLayout(this);
            loHi.setOrientation(LinearLayout.HORIZONTAL);
            loHi.setGravity(Gravity.CENTER);
            TextView lo=tv(o.has("min")?Math.round(o.optDouble("min",0))+"\u00B0":"--",13,HOME_SEC,2);
            loHi.addView(lo);
            TextView hi=tv(o.has("max")?"  "+Math.round(o.optDouble("max",0))+"\u00B0":"  --",14,HOME_PRI,2);
            loHi.addView(hi);
            col.addView(loHi);
            final JSONObject dayObj=o; final int dayIdx=i;
            col.setClickable(true);
            android.util.TypedValue colRip=new android.util.TypedValue();
            if(getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackground,colRip,true))
                col.setBackgroundResource(colRip.resourceId); // v4.75 press ripple
            col.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
                openDayDetail(ui,daily,dayObj,dayIdx);
            }});
            strip.addView(col);
        }
        hs.addView(strip);
        c.addView(fadeRight(hs)); // v4.74 smooth right fade
        return c;
    }

    // ---- v4.38 daily detail: tap any day -> full day, Google-style
    // in pure black premium. Real stored hourlyAll data only.
    void buildDayPanel(){
        dayScroll=new ScrollView(this);
        dayScroll.setFillViewport(true);
        dayScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        dayScroll.setBackgroundColor(BLACK);
        dayScroll.setVerticalScrollBarEnabled(false);
        dayBody=new LinearLayout(this);
        dayBody.setOrientation(LinearLayout.VERTICAL);
        dayBody.setBackgroundColor(BLACK);
        dayBody.setPadding(dp(14),statusBarH()+dp(4),dp(14),dp(28));
        dayScroll.addView(dayBody,new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        dayScroll.setVisibility(View.GONE);
        frame.addView(dayScroll,new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
    }
    String fullDateLabel(String date){
        try{
            SimpleDateFormat in=new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH);
            return new SimpleDateFormat("EEEE, d MMMM",Locale.ENGLISH).format(in.parse(date));
        }catch(Exception e){ return date; }
    }
    void openDayDetail(JSONObject ui,JSONArray daily,JSONObject day,int dayIdx){
        if(dayScroll==null) buildDayPanel();
        dayBody.removeAllViews();
        String date=day.optString("date","");
        // header: back + day name
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0,dp(10),0,dp(4));
        TextView back=tv("<  "+dayLabel(date,dayIdx),20,Color.WHITE,3);
        back.setClickable(true); back.setPadding(0,dp(6),dp(16),dp(6));
        back.setGravity(Gravity.CENTER_VERTICAL);
        expandTouch(back); // hit area only; header layout unchanged
        back.setOnClickListener(new View.OnClickListener(){public void onClick(View v){ backOneStep(); }});
        head.addView(back);
        dayBody.addView(head);
        TextView sub=tv(fullDateLabel(date)+"  \u00B7  "+ui.optString("place",""),13,MUTED,1);
        dayBody.addView(sub);
        // hours of this date
        JSONArray all=ui.optJSONArray("hourlyAll");
        if(all==null) all=ui.optJSONArray("hourly");
        java.util.List<JSONObject> hours=new java.util.ArrayList<>();
        if(all!=null&&date.length()>=10) for(int i=0;i<all.length();i++){
            JSONObject h=all.optJSONObject(i);
            if(h!=null&&h.optString("time","").startsWith(date)) hours.add(h);
        } // empty date must never match every hour
        // summary card
        LinearLayout sum=card();
        LinearLayout sumRow=new LinearLayout(this);
        sumRow.setOrientation(LinearLayout.HORIZONTAL);
        sumRow.setGravity(Gravity.CENTER_VERTICAL);
        PremiumViews.IconView iv=new PremiumViews.IconView(this);
        int[] sumCode=daySummaryCode(hours,day.optInt("code",1));
        iv.set(sumCode[0],1);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(54),dp(54)));
        sumRow.addView(iv);
        LinearLayout sumTxt=new LinearLayout(this);
        sumTxt.setOrientation(LinearLayout.VERTICAL);
        sumTxt.setPadding(dp(12),0,0,0);
        sumTxt.addView(tv(sumCode[1]==1?"Mostly sunny":shortCond(sumCode[0]),22,Color.WHITE,3));
        sumTxt.addView(tv("H "+(day.has("max")?Math.round(day.optDouble("max",0))+"\u00B0":"--")
            +"   L "+(day.has("min")?Math.round(day.optDouble("min",0))+"\u00B0":"--"),
            15,MUTED,1));
        sumRow.addView(sumTxt);
        sum.addView(sumRow);
        StringBuilder sb=new StringBuilder();
        if(day.has("probMax")) sb.append("Rain chance up to ").append(day.optInt("probMax",0)).append("%");
        if(day.has("rainSum")){ if(sb.length()>0)sb.append("  \u00B7  ");
            sb.append(String.format(Locale.ENGLISH,"%.1f mm rain",day.optDouble("rainSum",0))); }
        if(sb.length()>0){ TextView rt=tv(sb.toString(),14,Color.WHITE,2);
            rt.setPadding(0,dp(10),0,0); sum.addView(rt); }
        dayBody.addView(sum);
        if(hours.isEmpty()){
            TextView none=tv("Hourly detail for this day is not stored yet. Pull down to refresh, then tap the day again.",14,MUTED,1);
            none.setPadding(dp(4),dp(16),dp(4),dp(16));
            dayBody.addView(none);
        }else{
            // hourly temp + rain graph, morning to night
            LinearLayout gc=card();
            gc.addView(tv("Hour by hour",18,Color.WHITE,3));
            TextView gl=tv("Temperature line \u00B7 rain chance bars",12,MUTED,1);
            gl.setPadding(0,dp(2),0,dp(6)); gc.addView(gl);
            DayGraphView graph=new DayGraphView(this,hours);
            graph.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,dp(170)));
            gc.addView(graph);
            dayBody.addView(gc);
            // v4.39: hours in 4 rows by time of day, side by side
            LinearLayout hc=card();
            hc.addView(tv("All hours",18,Color.WHITE,3));
            String[][] parts={{"Night","12 AM \u2013 6 AM","0","5"},
                {"Morning","6 AM \u2013 12 PM","6","11"},
                {"Afternoon","12 PM \u2013 6 PM","12","17"},
                {"Evening","6 PM \u2013 12 AM","18","23"}};
            for(String[] part:parts){
                int h0=Integer.parseInt(part[2]),h1=Integer.parseInt(part[3]);
                java.util.List<JSONObject> ph=new java.util.ArrayList<>();
                for(JSONObject h:hours){
                    String tm=h.optString("time","");
                    int hh=hourOf(tm);
                    if(hh>=h0&&hh<=h1) ph.add(h);
                }
                if(ph.isEmpty()) continue;
                LinearLayout prow=new LinearLayout(this);
                prow.setOrientation(LinearLayout.HORIZONTAL);
                prow.setGravity(Gravity.CENTER_VERTICAL);
                prow.setPadding(0,dp(12),0,dp(4));
                TextView pt=tv(part[0],15,Color.WHITE,3);
                pt.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
                prow.addView(pt);
                prow.addView(tv(part[1],11,MUTED,1));
                hc.addView(prow);
                LinearLayout cells=new LinearLayout(this);
                cells.setOrientation(LinearLayout.HORIZONTAL);
                for(JSONObject h:ph){
                    LinearLayout cell=new LinearLayout(this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(dp(1),dp(4),dp(1),dp(4));
                    cell.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
                    String tm=h.optString("time","");
                    int hh=Math.max(0,hourOf(tm));
                    String hl=hh==0?"12 AM":hh<12?hh+" AM":hh==12?"12 PM":(hh-12)+" PM";
                    TextView ct=tv(hl,10,MUTED,2); ct.setGravity(Gravity.CENTER); cell.addView(ct);
                    PremiumViews.IconView hiv=new PremiumViews.IconView(this);
                    // v4.40 sunset-aware: exact sunrise/sunset decide
                    // day/night; 6 PM after a 5:18 PM sunset is night.
                    int riseMin=minuteOfDay(day.optString("sunrise",""));
                    int setMin=minuteOfDay(day.optString("sunset",""));
                    int hourMin=hh*60+30; // mid-hour, same as hourly strip
                    int cellIsDay=(riseMin>=0&&setMin>riseMin)
                        ?((hourMin>=riseMin&&hourMin<setMin)?1:0)
                        :h.optInt("isDay",1);
                    int cellCode=h.optInt("code",1);
                    if(cellIsDay==0&&cellCode==3) cellCode=2; // moon + cloud, never bright cloud
                    hiv.set(cellCode,cellIsDay);
                    LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(dp(24),dp(24));
                    ilp.setMargins(0,dp(3),0,dp(2)); hiv.setLayoutParams(ilp);
                    cell.addView(hiv);
                    TextView ctemp=tv(h.has("temp")?Math.round(h.optDouble("temp",0))+"\u00B0":"--",14,Color.WHITE,3);
                    ctemp.setGravity(Gravity.CENTER); cell.addView(ctemp);
                    int prob=h.has("prob")?h.optInt("prob",0):-1;
                    String rain=prob>=0?prob+"%":"--";
                    // v4.40 hierarchy: 0/<10% muted grey, >=20% blue.
                    int rainColor=prob>=20?0xFF7FD4FF:(prob>=10?0xFF8FA8B8:0xFF8A8A8A);
                    TextView crain=tv(rain,10,rainColor,prob>=20?2:1); crain.setGravity(Gravity.CENTER); cell.addView(crain);
                    String wh="";
                    if(h.has("wind")) wh+=Math.round(h.optDouble("wind",0))+" km/h";
                    TextView cwind=tv(wh,10,0xFFC8C8C8,2); cwind.setGravity(Gravity.CENTER); cwind.setSingleLine(true); cell.addView(cwind);
                    String hum=h.has("hum")?Math.round(h.optDouble("hum",0))+"%":"";
                    TextView chum=tv(hum,10,0xFFC8C8C8,2); chum.setGravity(Gravity.CENTER); cell.addView(chum);
                    cells.addView(cell);
                }
                hc.addView(cells);
                View div=new View(this);
                div.setBackgroundColor(Color.argb(22,255,255,255));
                div.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,Math.max(1,dp(1)/2)));
                hc.addView(div);
            }
            dayBody.addView(hc);
        }
        // details: wind/gust, humidity range, UV, sunrise/sunset
        double humMin=999,humMax=-1,windMax=-1;
        for(JSONObject h:hours){
            if(h.has("hum")){ humMin=Math.min(humMin,h.optDouble("hum",0)); humMax=Math.max(humMax,h.optDouble("hum",0)); }
            if(h.has("wind")) windMax=Math.max(windMax,h.optDouble("wind",0));
        }
        dayBody.addView(rowOf(
            detailCard("Wind",windMax>=0?Math.round(windMax)+" km/h":"--",
                day.has("gustMax")?"Gusts up to "+Math.round(day.optDouble("gustMax",0))+" km/h":"",false),
            detailCard("Humidity",humMax>=0?Math.round(humMin)+"\u2013"+Math.round(humMax)+"%":"--","Through the day",false)));
        dayBody.addView(rowOf(
            detailCard("UV",day.has("uvMax")?String.valueOf(Math.round(day.optDouble("uvMax",0))):"--",
                day.has("uvMax")?uvLevel(day.optDouble("uvMax",0))+" at peak":"",false),
            detailCard("Rain",day.has("rainSum")?String.format(Locale.ENGLISH,"%.1f mm",day.optDouble("rainSum",0)):"--",
                day.has("probMax")?"Chance up to "+day.optInt("probMax",0)+"%":"",false)));
        LinearLayout sc=card();
        sc.addView(label("Sun"));
        LinearLayout sr=new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setPadding(0,dp(8),0,0);
        TextView rise=tv("Sunrise  "+fmtTime(day.optString("sunrise","")),16,Color.WHITE,2);
        rise.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        sr.addView(rise);
        TextView set=tv("Sunset  "+fmtTime(day.optString("sunset","")),16,Color.WHITE,2);
        set.setGravity(Gravity.RIGHT);
        set.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        sr.addView(set);
        sc.addView(sr);
        dayBody.addView(sc);
        dayScroll.scrollTo(0,0);
        showPanel(dayScroll);
    }
    class DayGraphView extends View{
        final java.util.List<JSONObject> hours;
        DayGraphView(android.content.Context c,java.util.List<JSONObject> h){ super(c); hours=h; }
        protected void onDraw(Canvas cv){
            super.onDraw(cv);
            int w=getWidth(),hgt=getHeight();
            if(w<=0||hours.isEmpty()) return;
            float padL=dpf(6),padR=dpf(6),padT=dpf(28),padB=dpf(24); // v4.89 label headroom
            double tMin=999,tMax=-999;
            for(JSONObject o:hours) if(o.has("temp")){
                tMin=Math.min(tMin,o.optDouble("temp",0)); tMax=Math.max(tMax,o.optDouble("temp",0)); }
            if(tMax<=tMin){ tMax=tMin+1; }
            tMin-=1; tMax+=1;
            Paint bar=new Paint(Paint.ANTI_ALIAS_FLAG); bar.setColor(0xFF2E6DA8);
            Paint line=new Paint(Paint.ANTI_ALIAS_FLAG); line.setColor(Color.WHITE);
            line.setStrokeWidth(dpf(2.2f)); line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND); line.setStrokeCap(Paint.Cap.ROUND);
            Paint dot=new Paint(Paint.ANTI_ALIAS_FLAG); dot.setColor(Color.WHITE);
            Paint txt=new Paint(Paint.ANTI_ALIAS_FLAG); txt.setColor(MUTED);
            txt.setTextSize(dpf(10)); txt.setTextAlign(Paint.Align.CENTER);
            Paint ttxt=new Paint(Paint.ANTI_ALIAS_FLAG); ttxt.setColor(Color.WHITE);
            ttxt.setTextSize(dpf(10.5f)); ttxt.setTextAlign(Paint.Align.CENTER);
            ttxt.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            float step=(w-padL-padR)/Math.max(1,hours.size());
            float base=hgt-padB;
            // v4.40 smooth cubic spline through the temperature points
            java.util.List<float[]> pts=new java.util.ArrayList<>();
            for(int i=0;i<hours.size();i++){
                JSONObject o=hours.get(i); if(!o.has("temp")) continue;
                pts.add(new float[]{padL+step*(i+0.5f),
                    (float)(padT+(tMax-o.optDouble("temp",0))/(tMax-tMin)*(base-padT))});
            }
            Path path=new Path();
            if(pts.size()>0){
                path.moveTo(pts.get(0)[0],pts.get(0)[1]);
                for(int i=0;i<pts.size()-1;i++){
                    float[] p0=pts.get(Math.max(0,i-1)),p1=pts.get(i),
                        p2=pts.get(i+1),p3=pts.get(Math.min(pts.size()-1,i+2));
                    float segLo=Math.min(p1[1],p2[1]);
                    float segHi=Math.max(p1[1],p2[1]);
                    float c1y=Math.max(segLo,Math.min(segHi,
                        p1[1]+(p2[1]-p0[1])/6f));
                    float c2y=Math.max(segLo,Math.min(segHi,
                        p2[1]-(p3[1]-p1[1])/6f));
                    path.cubicTo(p1[0]+(p2[0]-p0[0])/6f,c1y,
                        p2[0]-(p3[0]-p1[0])/6f,c2y,p2[0],p2[1]);
                }
            }
            for(int i=0;i<hours.size();i++){
                JSONObject o=hours.get(i);
                float x=padL+step*(i+0.5f);
                if(o.has("prob")){
                    float bh=(float)(o.optInt("prob",0)/100.0)*(base-padT);
                    if(bh>dpf(1)) cv.drawRoundRect(x-step*0.30f,base-bh,x+step*0.30f,base,dpf(3),dpf(3),bar);
                }
                String time=o.optString("time","");
                int hh=hourOf(time);
                if(hh>=0&&hh%3==0){
                    String lab=hh==0?"12 AM":hh<12?hh+" AM":hh==12?"12 PM":(hh-12)+" PM";
                    cv.drawText(lab,x,hgt-dpf(6),txt);
                    if(o.has("temp")){
                        float y=(float)(padT+(tMax-o.optDouble("temp",0))/(tMax-tMin)*(base-padT));
                        cv.drawText(Math.round(o.optDouble("temp",0))+"\u00B0",x,y-dpf(14),ttxt); // v4.89 label clear above line
                    }
                }
            }
            cv.drawPath(path,line);
            for(int i=0;i<hours.size();i++){
                JSONObject o=hours.get(i); if(!o.has("temp")) continue;
                float x=padL+step*(i+0.5f);
                float y=(float)(padT+(tMax-o.optDouble("temp",0))/(tMax-tMin)*(base-padT));
                cv.drawCircle(x,y,dpf(2.2f),dot);
            }
        }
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
        // v4.74 dynamic solar state: daytime SUNSET hero,
        // night NEXT SUNRISE hero with swapped endpoint
        // labels, SemiBold hero, real countdown.
        int ti=todayIndex(daily);
        JSONObject today=ti>=0?daily.optJSONObject(ti):null;
        JSONObject tomorrow=ti>=0&&daily.length()>ti+1?daily.optJSONObject(ti+1):null;
        JSONObject yesterday=ti>0?daily.optJSONObject(ti-1):null;
        if(today==null) return new View(this);
        String riseIso=today.optString("sunrise",""), setIso=today.optString("sunset","");
        long rise=parseIso(riseIso), set=parseIso(setIso), now=System.currentTimeMillis();
        // No-data guard: missing/bad sunrise/sunset must not
        // render a fake NEXT SUNRISE card with blank times.
        if(rise<=0||set<=rise) return new View(this);
        String title,bigIso,leftLabel,rightLabel; long bigMs; float frac; boolean day;
        if(now<rise){
            title="NEXT SUNRISE"; bigIso=riseIso; bigMs=rise; day=false;
            String prevSetIso=yesterday!=null?yesterday.optString("sunset",""):setIso;
            long prevSet=yesterday!=null?parseIso(prevSetIso):set-24*3600*1000L;
            frac=rise>prevSet?(float)(now-prevSet)/(float)(rise-prevSet):0f;
            leftLabel="Sunset "+fmtTime(prevSetIso);
            rightLabel="Sunrise "+fmtTime(riseIso);
        }else if(now<set){
            title="SUNSET"; bigIso=setIso; bigMs=set; day=true;
            frac=set>rise?(float)(now-rise)/(float)(set-rise):0f;
            leftLabel="Sunrise "+fmtTime(riseIso);
            rightLabel="Sunset "+fmtTime(setIso);
        }else{
            title="NEXT SUNRISE"; day=false;
            String tRiseIso=tomorrow!=null?tomorrow.optString("sunrise",""):"";
            long tRise=parseIso(tRiseIso);
            bigIso=tRiseIso.length()>0?tRiseIso:riseIso;
            bigMs=tRise>0?tRise:rise+24*3600*1000L;
            frac=bigMs>set?(float)(now-set)/(float)(bigMs-set):0f;
            leftLabel="Sunset "+fmtTime(setIso);
            rightLabel="Sunrise "+fmtTime(bigIso);
        }
        LinearLayout c=card(); c.setBackground(glassCardBg());
        LinearLayout.LayoutParams clp=(LinearLayout.LayoutParams)c.getLayoutParams();
        clp.setMargins(0,dp(6),0,dp(32)); // 32dp bottom breathing room
        c.setLayoutParams(clp);
        TextView lab=tv(title,12,HOME_SEC,3); lab.setLetterSpacing(0.12f);
        c.addView(lab);
        // v4.75 AM/PM at ~60% scale #949494, like km/h unit
        String bigTime=fmtTime(bigIso);
        String ampm="";
        if(bigTime.endsWith(" AM")||bigTime.endsWith(" PM")){
            ampm=bigTime.substring(bigTime.length()-2);
            bigTime=bigTime.substring(0,bigTime.length()-3);
        }
        LinearLayout bigRow=new LinearLayout(this);
        bigRow.setOrientation(LinearLayout.HORIZONTAL);
        bigRow.setGravity(Gravity.BOTTOM);
        bigRow.setPadding(0,dp(4),0,dp(2));
        bigRow.addView(tv(bigTime,30,HOME_PRI,2)); // SemiBold/Medium, never thin
        if(ampm.length()>0){ TextView ap=tv(ampm,18,HOME_SEC,2);
            ap.setPadding(dp(4),0,0,dp(4)); bigRow.addView(ap); }
        c.addView(bigRow);
        long diffMin=Math.max(0,(bigMs-now)/60000L);
        String count=diffMin>=60?"In "+(diffMin/60)+"h "+(diffMin%60)+"m"
            :"In "+diffMin+"m";
        c.addView(tv(count,13,HOME_SEC,2));
        PremiumViews.SunArcView arc=new PremiumViews.SunArcView(this);
        arc.set(Math.max(0f,Math.min(1f,frac)),day);
        arc.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(96)));
        c.addView(arc);
        LinearLayout times=new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        TextView a=tv(leftLabel,13,HOME_SEC,2);
        a.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        times.addView(a);
        TextView b=tv(rightLabel,13,HOME_SEC,2);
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
                else if("noloc".equals(r)){ statusTv.setText("Location not set yet."); if(visiblePanel()==null) showPopup("Please turn your location on"); }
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
            if(visiblePanel()==null) showPopup("Please turn your location on"); // v4.89 homepage only
            statusTv.setText("");
            if(onDone!=null) onDone.run();
            return;
        }
        locating=true;
        statusTv.setText("Finding your location...");
        final Location[] best=new Location[1];
        final boolean[] done=new boolean[1];
        final Handler handler=new Handler(Looper.getMainLooper());
        locFinishHandler=handler;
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
        locFinish=finish;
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
