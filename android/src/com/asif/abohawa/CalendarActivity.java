package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

// v4.81 master pass 1-19. v4.80 pinned Day/Week headers, inner timeline scroll only,
// Week 7-day grid, Month moon footnote below agenda,
// regional bar softer. v4.79 Calendar remaining: flat #0A0A0A timeline + Now +
// auto-scroll, Month Dec 2026 + <Today> bar, consistent
// squircle, Save tick dim empty, no duplicate Day plus,
// Year weekend holiday coral, Year subtitle, Search x/upcoming.
// v4.78 Calendar 10/10 pass: gazette holidays (22 Oct 2026
// Durga Puja extended, Hill Districts only tag, 20 May both),
// * moon footnote, Year fixed-height + weekday header, coral
// #E05B5B + dot, Search badges + Day jump, Important subtitle
// state, >=48dp touch, flat neutral dialogs/sheets.
// v4.70 Calendar cross/tick bold a bit less + main page
// glass: cross/tick thinner stroke, same 15.84dp box,
// cross = tick; main cards light glass, condition pill
// glass, text clear, top circle unchanged. Else exact.
// v4.69 Calendar event cross/tick 12% smaller: glyph
// box 18dp -> exact 15.84dp, cross = tick same size.
// Everything else exact.
// v4.68 Calendar icon size/search page: event page
// cross/tick glyph box exact 18dp visual, same size as
// homepage/calendar plus visual box (cross = tick = plus);
// Search click opens a separate full Search page (back +
// title, like Settings/Test page), opening smooth like
// homepage plus tap. Everything else exact.
// v4.67 Calendar normal icons/search/test: plus and cross
// normal (not bold), no blur/circle behind cross/tick,
// homepage 4-dot/plus same-to-same, Calendar test 10 sec,
// Search opens with the same smooth animation as homepage
// plus tap (alpha + slide, 220ms decelerate, keyboard 180ms).
// v4.66 Calendar menu/settings/icons: four-dot menu same
// size/system as homepage menu (140dp, 42dp rows, chevron),
// extra options in Calendar Settings, tests in Settings>Test,
// bold rounded tick like reference, cross/plus/right bolder
// same icon size (right = cross size), toggles clearer.
// v4.65 Calendar 16 dot clipped fix: overlay dot height
// was WRAP_CONTENT, so FrameLayout clamped it to the space
// left inside the circle and the 5dp dot drew half-clipped.
// Exact dot-row height now; full pure round dot below the
// exact 4dp gap, clipToPadding off on the overflow path.
// v4.64 Calendar 16 disappeared fix: the v4.63 in-flow dot
// (9dp top spacer + number + Bangla + 4dp gap + 5dp dot) made
// the centre block taller than the circle, so Android squeezed
// the date number away (16 missing, tiny red speck). Now the
// centre block is number+Bangla only, exactly like neighbours,
// and the 5dp red dot is an overlay positioned from the Bangla
// date's measured bottom + exact 4dp gap, centred -- it can
// never squeeze, push or touch the number/Bangla. Everything
// else exact.
// v4.60 Calendar today-holiday cell: today+govt holiday shows
// only the date number (previous 23sp size, exact centre, no
// Bangla date under it) with the red dot below, slightly bigger
// (7->8.5sp), so the dot never climbs onto the Bangla date.
// Other holidays (e.g. 16 Dec) keep Bangla date + dot below,
// unchanged.
// v4.59 Calendar 25 centre: number+Bangla date exact centre
// inside the circle (dots overlay, never push the block up),
// Bangla date slightly smaller (11->10sp).
// v4.58 Calendar fixes: compact menu below four-dot, outside
// tap dismisses, no footnote, today number centred in circle,
// Week header one line (four-dot always present), selected box
// centred, Bangla-script date under Today, tick normal white
// like cross (no blur), tap elsewhere stops editing everywhere.
// v4.57 Calendar menu glass premium: four-dot small glass menu
// (reference style, top-right), search there, plus = new event,
// glass on every calendar surface, premium tick, clear toggles
// (knob left/right, on = soft silver, never blazing).
// v4.56 Calendar pure circle fix: square cell measured from
// actual column width, glass paint reset every draw (stable).
// v4.55 Calendar glass + pure circle: today circle drawn as an
// exact equal-diameter glass circle (never stretched by the cell),
// light glass on the Year/Month/Week/Day tabs and agenda card,
// plus/4-dot unchanged (no glass), Next holiday date/name grey,
// government holidays only (never Fri/Sat weekend).
// v4.53 Calendar holiday colours + agenda: govt holidays red in
// grid; today+holiday = dark premium grey pure full circle, white
// number; agenda header Next holiday (normal label, name below),
// no Today pill/plus there; no "No events scheduled" line --
// schedule details only when a schedule exists.
// v4.52 Calendar homepage icons: plus left, 4-dot right, no circle
// buttons (same TopIconView as homepage), pure round circle, bold
// white font. Other red places (agenda banner, Important) stay.
// v4.50 flagship Calendar: Year/Month/
// Week/Day, agenda timeline, grouped event sheet, search +
// overflow sheets. All v4.47-v4.49 logic intact: 2026-2027 govt
// holidays, computed Bangla date, events/repeat/reminders,
// server sync, holiday notifications, backup/restore.
// No Weather/Salat here, no Google sync, no Meet, no bloat rows.
public class CalendarActivity extends Activity{
    static final int BLACK=0xFF000000, CARD=0xFF0A0A0A, SHEET=0xFF161616,
        PILL=0xFF1A1A1A, SEL=0xFF141414, BORDER=0xFF262626,
        BORDER2=0xFF1F1F1F, WHITE=0xFFEDEDED, SECOND=0xFF9A9A9A,
        WEEKEND=0xFF8E8E8E, WEEKEND_SUB=0xFF6E6E6E, DIM=0xFF6E6E6E,
        CORAL=0xFFE05B5B, TODAY_HOL=0xFF3D3D3D;
    int mode=1; // 0 year 1 month 2 week 3 day
    Calendar cursor=Calendar.getInstance();
    Calendar selected=Calendar.getInstance();
    // Month/year step anchor day (cursor): Jan 31 -> Feb 28
    // -> Mar 31 (not Mar 28). Re-anchored whenever the cursor
    // was moved by anything other than the previous step.
    int anchorDay=0; long anchorExpectedMillis=0;
    LinearLayout body; ScrollView bodyScroll;
    LinearLayout pinned; ScrollView timelineScroll; // v4.80 pinned header
    TextView titleTv, subTv, todayPill;
    TextView[] segPills=new TextView[4];
    View navRow; View titlesView;
    boolean suppressAutoScrollOnce=false; int restoreTimelineY=0;
    String lastTimelineKey="";
    String lastRenderDay="";

    int dp(float v){ return Math.round(v*getResources().getDisplayMetrics().density); }
    // v4.57 glass everywhere in Calendar: every surface gets the
    // same light top-light glass gradient + hairline rim
    GradientDrawable bg(int fill,int stroke,float r){
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{fill,fill}); // v4.79 flat matte, no washed gradient
        g.setCornerRadius(dp(r));
        g.setStroke(Math.max(1,dp(1)),
            stroke!=0?stroke:Color.argb(40,255,255,255));
        return g;
    }
    GradientDrawable bgW(int fill,int stroke,float r,float w){
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{fill,fill}); // v4.79 flat matte
        g.setCornerRadius(dp(r));
        if(stroke!=0) g.setStroke(Math.max(1,dp(w)),stroke);
        return g;
    }
    // v4.88 selected holiday/off day (and today+holiday):
    // brushed dark titanium ash gloss blur background,
    // layered white paper border (was red), outside corners
    // stay black, red dot below preserved
    // Approved spec: brushed dark titanium ash gloss with a
    // LAYERED white paper border (outer paper edge + inner
    // hairline), outside corners stay black, red dot preserved.
    android.graphics.drawable.Drawable titaniumHolidayBg(){
        GradientDrawable paper=new GradientDrawable();
        paper.setColor(0xFFF2F2F2); paper.setCornerRadius(dp(13));
        GradientDrawable hair=new GradientDrawable();
        hair.setColor(0xFF8A8A8A); hair.setCornerRadius(dp(11));
        GradientDrawable titanium=new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{0xFF5C5C5C,0xFF383838,0xFF2B2B2B,0xFF454545});
        titanium.setCornerRadius(dp(10));
        // Ash gloss sheen across the top-left, fading out.
        GradientDrawable gloss=new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{Color.argb(52,255,255,255),
                Color.argb(14,255,255,255),Color.argb(0,255,255,255)});
        gloss.setCornerRadius(dp(10));
        android.graphics.drawable.LayerDrawable layers=
            new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                    paper,hair,titanium,gloss});
        int p1=Math.max(1,dp(1.5f)), p2=p1+Math.max(1,dp(1));
        layers.setLayerInset(1,p1,p1,p1,p1);
        layers.setLayerInset(2,p2,p2,p2,p2);
        layers.setLayerInset(3,p2,p2,p2,p2);
        return layers;
    }
    // v4.79 exact flat timeline/card: #0A0A0A fill, 1dp #222222
    GradientDrawable flatBg(float r){
        GradientDrawable g=new GradientDrawable();
        g.setColor(CARD); g.setCornerRadius(dp(r));
        g.setStroke(Math.max(1,dp(1)),0xFF222222); return g;
    }
    GradientDrawable oval(int fill,int stroke,float w){
        GradientDrawable g=new GradientDrawable();
        g.setShape(GradientDrawable.OVAL); g.setColor(fill);
        if(stroke!=0) g.setStroke(Math.max(1,dp(w)),stroke);
        return g;
    }
    // light glass surface: soft top-light gradient + hairline rim,
    // same family as the Instaweather search glass, kept readable
    GradientDrawable glassBg(float r,int top,int bottom,int stroke){
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,bottom});
        g.setCornerRadius(dp(r));
        g.setStroke(Math.max(1,dp(1)),stroke);
        return g;
    }
    // pure round glass circle: diameter = min(bounds) exactly, so
    // the cell can never stretch it into an oval
    class GlassCircle extends android.graphics.drawable.Drawable{
        final int top,bottom,stroke; final float strokeW;
        final boolean highlight;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        GlassCircle(int top,int bottom,int stroke,float strokeW){
            this(top,bottom,stroke,strokeW,true);
        }
        GlassCircle(int top,int bottom,int stroke,float strokeW,
                boolean highlight){
            this.top=top; this.bottom=bottom;
            this.stroke=stroke; this.strokeW=strokeW;
            this.highlight=highlight;
        }
        public void draw(Canvas c){
            // v4.56 stable glass: reset paint every draw -- the
            // stroke/highlight alpha must never leak into the
            // next redraw and fade the glass away
            paint.reset(); paint.setAntiAlias(true);
            paint.setAlpha(255);
            Rect b=getBounds();
            float d=Math.min(b.width(),b.height());
            float cx=b.exactCenterX(), cy=b.exactCenterY(), r=d/2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(cx,cy-r,cx,cy+r,
                top,bottom,Shader.TileMode.CLAMP));
            c.drawCircle(cx,cy,r-strokeW/2f,paint);
            paint.setShader(null);
            // v4.61 Calendar remove extra oval: today circle has
            // no specular highlight oval; everything else exact.
            if(highlight){
                paint.setColor(Color.argb(64,255,255,255));
                c.drawOval(new RectF(cx-r*0.58f,cy-r*0.84f,
                    cx+r*0.30f,cy-r*0.38f),paint);
            }
            if(stroke!=0){
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(strokeW); paint.setColor(stroke);
                c.drawCircle(cx,cy,r-strokeW/2f,paint);
            }
        }
        public void setAlpha(int a){ paint.setAlpha(a); }
        public void setColorFilter(ColorFilter f){ paint.setColorFilter(f); }
        public int getOpacity(){ return PixelFormat.TRANSLUCENT; }
    }
    View topIcon(int type,String desc,View.OnClickListener click){
        // exact homepage icon: 48dp touch, 18dp visual, no circle behind
        PremiumViews.TopIconView v=new PremiumViews.TopIconView(this,type);
        v.setContentDescription(desc);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        v.setPadding(dp(15),dp(15),dp(15),dp(15));
        android.util.TypedValue rip=new android.util.TypedValue();
        if(getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,rip,true))
            v.setBackgroundResource(rip.resourceId);
        v.setOnClickListener(click);
        return v;
    }
    TextView tv(String s,float size,int color,int bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(color);
        t.setFontFeatureSettings("tnum");
        if(bold==3) t.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        else if(bold==2) t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return t;
    }
    LinearLayout row(){ LinearLayout l=new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout col(){ LinearLayout l=new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL); return l; }
    void addW(LinearLayout p,View v,float w,int left){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,w);
        if(left>0) lp.leftMargin=dp(left); p.addView(v,lp);
    }
    void topMargin(View v,int m){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin=dp(m); v.setLayoutParams(lp);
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
    static class MultiTouchDelegate extends TouchDelegate{
        final java.util.ArrayList<View> views=
            new java.util.ArrayList<>();
        final View host; int targetPx=0;
        View targeted=null; int targetedOx=0, targetedOy=0;
        MultiTouchDelegate(View host,int targetPx){
            super(new Rect(),host);
            this.host=host; this.targetPx=targetPx; }
        void put(View v,int targetPx){
            this.targetPx=targetPx;
            if(!views.contains(v)) views.add(v); }
        void remove(View v){ views.remove(v); }
        // Expanded rect of v in host coords, or null if v is
        // gone/detached. Also returns v's origin via origin[].
        Rect rectFor(View v,int[] origin){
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
            return new Rect(left,top,left+rw,top+rh);
        }
        public boolean onTouchEvent(MotionEvent e){
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_DOWN){
                targeted=null;
                int[] origin=new int[2];
                // Overlapping expanded rects: nearest centre
                // wins, never first-in-list (adjacent rows).
                double best=Double.MAX_VALUE;
                for(int k=0;k<views.size();k++){
                    View cand=views.get(k);
                    Rect r=rectFor(cand,origin);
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
    TextView circleBtn(String s,View.OnClickListener cl){
        TextView t=tv(s,17,WHITE,2); t.setGravity(Gravity.CENTER);
        t.setContentDescription("\u2039".equals(s)?"Previous"
            :"\u203a".equals(s)?"Next":s);
        t.setBackground(bg(SHEET,BORDER,20));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48))); // v4.78 >=48dp touch
        if(cl!=null) t.setOnClickListener(cl);
        return t;
    }
    // v4.58 tap elsewhere stops editing: any tap outside the
    // focused field clears focus and hides the keyboard, on
    // this page and in every sheet/dialog (all fields/pages)
    void stopEditingOutside(MotionEvent e,View focus){
        if(e.getAction()!=MotionEvent.ACTION_DOWN) return;
        if(!(focus instanceof EditText)) return;
        int[] loc=new int[2]; focus.getLocationOnScreen(loc);
        float x=e.getRawX(), y=e.getRawY();
        if(x>=loc[0]&&x<loc[0]+focus.getWidth()
                &&y>=loc[1]&&y<loc[1]+focus.getHeight()) return;
        focus.clearFocus();
        android.view.inputmethod.InputMethodManager imm=
            (android.view.inputmethod.InputMethodManager)
            getSystemService(INPUT_METHOD_SERVICE);
        if(imm!=null) imm.hideSoftInputFromWindow(
            focus.getWindowToken(),0);
    }
    public boolean dispatchTouchEvent(MotionEvent e){
        stopEditingOutside(e,getCurrentFocus());
        return super.dispatchTouchEvent(e);
    }
    class FocusDialog extends Dialog{
        FocusDialog(){ super(CalendarActivity.this,
            android.R.style.Theme_Translucent_NoTitleBar); }
        public boolean dispatchTouchEvent(MotionEvent e){
            stopEditingOutside(e,getCurrentFocus());
            return super.dispatchTouchEvent(e);
        }
    }
    boolean isToday(Calendar c){ return BdCalendar.sameDay(c,Calendar.getInstance()); }
    boolean isWeekend(Calendar c){ int d=c.get(Calendar.DAY_OF_WEEK);
        return d==Calendar.FRIDAY||d==Calendar.SATURDAY; }
    String fmt(Calendar c,String p){
        return new SimpleDateFormat(p,Locale.ENGLISH).format(c.getTime()); }
    // Compact Week-lane time: "9a\u201310a", "9:30\u201310:45a"
    // (suffix once when both ends share it). A Week column is
    // ~37dp, so the full "9:00 AM \u2013 10:00 AM" could only
    // ellipsise; Day view keeps the full label unchanged.
    String shortTime(int mins,boolean suffix){
        int m=Math.max(0,Math.min(1440,mins))%1440;
        int h=((m/60+11)%12)+1;
        String s=m%60==0?""+h
            :String.format(Locale.ENGLISH,"%d:%02d",h,m%60);
        return suffix?s+(m/60<12?"a":"p"):s;
    }
    String compactRange(int s,int en){
        boolean same=(Math.min(s,1439)/60<12)
            ==(Math.min(en,1440)%1440/60<12);
        return shortTime(s,!same)+"\u2013"+shortTime(en,true);
    }
    String timeLabel(int mins){
        int m=Math.max(0,Math.min(1440,mins))%1440; // 1440=12:00 AM
        return String.format(Locale.ENGLISH,"%d:%02d %s",
            ((m/60+11)%12)+1,m%60,m/60<12?"AM":"PM"); }
    boolean regional(String hol,Calendar day){
        return hol!=null&&BdCalendar.isRegional(day,hol);
    }
    String holName(String hol){ return BdCalendar.displayHoliday(hol); }
    int dayColor(Calendar day,String hol){
        // Regional muting is Year-only (approved); Month/Week/
        // agenda/Day keep full coral like any govt holiday.
        if(hol!=null) return CORAL; // v4.53 grid: govt holiday red
        if(isWeekend(day)) return WEEKEND;
        return WHITE;
    }

    protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        // v4.94: font/density/uiMode recreate keeps place
        out.putInt("calMode",mode);
        out.putLong("calCursor",cursor.getTimeInMillis());
        out.putLong("calSelected",selected.getTimeInMillis());
        // font/locale recreation keeps anchor + scroll too
        out.putInt("calAnchorDay",anchorDay);
        out.putLong("calAnchorExp",anchorExpectedMillis);
        out.putInt("calBodyY",bodyScroll!=null?bodyScroll.getScrollY():0);
        out.putInt("calTimelineY",timelineScroll!=null
            ?timelineScroll.getScrollY():0);
    }
    public void onConfigurationChanged(
            android.content.res.Configuration cfg){
        super.onConfigurationChanged(cfg);
        // v4.94 rotation/resize: grid/timeline/circle sizes are
        // width-baked at render; re-render preserving scroll,
        // suppressing the now-jump, refreshing touch delegates.
        final int bodyY=bodyScroll!=null?bodyScroll.getScrollY():0;
        restoreTimelineY=timelineScroll!=null
            ?timelineScroll.getScrollY():0;
        suppressAutoScrollOnce=true;
        render();
        if(bodyScroll!=null) bodyScroll.post(new Runnable(){
            public void run(){ bodyScroll.scrollTo(0,bodyY); }});
        // Delegates live on the nearest fitting ancestor and
        // compute rects live; re-applying refreshes the host
        // choice after resize. Never null a host delegate:
        // it may serve several expanded views.
        if(titlesView!=null) expandTouch(titlesView);
        for(TextView pill:segPills) if(pill!=null) expandTouch(pill);
        if(todayPill!=null) expandTouch(todayPill);
    }
    final android.os.Handler midnightHandler=
        new android.os.Handler(android.os.Looper.getMainLooper());
    Runnable midnightRunnable=null;
    protected void onResume(){
        super.onResume();
        // v4.94 today/now fresh only when the day rolled over
        Calendar n=Calendar.getInstance();
        String today=n.get(Calendar.YEAR)+"-"+n.get(Calendar.DAY_OF_YEAR);
        if(!today.equals(lastRenderDay)) render();
        // Midnight rollover while the calendar stays open:
        // today circle / Now line flip at 00:00, not on reopen.
        if(midnightRunnable!=null)
            midnightHandler.removeCallbacks(midnightRunnable);
        Calendar mid=Calendar.getInstance();
        mid.add(Calendar.DAY_OF_YEAR,1);
        mid.set(Calendar.HOUR_OF_DAY,0); mid.set(Calendar.MINUTE,0);
        mid.set(Calendar.SECOND,2); mid.set(Calendar.MILLISECOND,0);
        midnightRunnable=new Runnable(){ public void run(){
            render();
            if(!isFinishing()) onResumeScheduleOnly();
        }};
        midnightHandler.postDelayed(midnightRunnable,Math.max(1000L,
            mid.getTimeInMillis()-System.currentTimeMillis()));
    }
    void onResumeScheduleOnly(){
        // re-arm for the next midnight without a full onResume
        Calendar mid=Calendar.getInstance();
        mid.add(Calendar.DAY_OF_YEAR,1);
        mid.set(Calendar.HOUR_OF_DAY,0); mid.set(Calendar.MINUTE,0);
        mid.set(Calendar.SECOND,2); mid.set(Calendar.MILLISECOND,0);
        midnightHandler.postDelayed(midnightRunnable,Math.max(1000L,
            mid.getTimeInMillis()-System.currentTimeMillis()));
    }
    protected void onPause(){
        super.onPause();
        if(midnightRunnable!=null)
            midnightHandler.removeCallbacks(midnightRunnable);
    }
    protected void onCreate(Bundle b){
        super.onCreate(b);
        if(b!=null){
            mode=b.getInt("calMode",1);
            long cm=b.getLong("calCursor",0), sm=b.getLong("calSelected",0);
            if(cm>0) cursor.setTimeInMillis(cm);
            if(sm>0) selected.setTimeInMillis(sm);
            anchorDay=b.getInt("calAnchorDay",0);
            anchorExpectedMillis=b.getLong("calAnchorExp",0);
            restoreTimelineY=b.getInt("calTimelineY",0);
            if(restoreTimelineY>0) suppressAutoScrollOnce=true;
        }
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);
        BdCalendar.ensureChannel(this);
        BdCalendar.rescheduleAll(this);
        LinearLayout root=col(); root.setBackgroundColor(BLACK);
        applyTopInset(root,16,14);
        LinearLayout head=row();
        // exact reference: plus circle where 3-line menu was (left),
        // month title, 4-dot settings circle at right. No 3-line menu.
        head.addView(topIcon(PremiumViews.TopIconView.PLUS,"Add event",
            new View.OnClickListener(){
            public void onClick(View v){ editSheet(null,selected,-1); }}));
        LinearLayout titles=col(); titlesView=titles;
        titles.setPadding(dp(2),0,0,0);
        titleTv=tv("",30,WHITE,3);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleTv);
        subTv=tv("",11,SECOND,1);
        subTv.setMaxLines(1); // autosize pattern, not singleLine
        subTv.setEllipsize(null);
        // no truncation: shrink 11->9sp to fit the full subtitle
        subTv.setAutoSizeTextTypeUniformWithConfiguration(9,11,1,
            android.util.TypedValue.COMPLEX_UNIT_SP);
        titles.addView(subTv);
        titles.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                cursor=Calendar.getInstance(); selected=Calendar.getInstance();
                render(); }});
        head.addView(titles,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        expandTouch(titles);
        head.addView(topIcon(PremiumViews.TopIconView.DOTS,"Menu",
            new View.OnClickListener(){
            public void onClick(View v){ overflowSheet(); }}));
        root.addView(head);
        // unified segmented track Year|Month|Week|Day
        LinearLayout seg=row(); seg.setBackground(glassBg(28,0xFF232323,0xFF101010,Color.argb(56,255,255,255)));
        seg.setPadding(dp(4),dp(4),dp(4),dp(4));
        LinearLayout.LayoutParams segLp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.topMargin=dp(14); seg.setLayoutParams(segLp);
        String[] names={"Year","Month","Week","Day"};
        for(int i=0;i<4;i++){
            final int m=i;
            segPills[i]=tv(names[i],15,SECOND,3);
            segPills[i].setGravity(Gravity.CENTER);
            segPills[i].setPadding(0,dp(10),0,dp(10));
            segPills[i].setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    // Day<->Week keep the same selected day: Week
                    // entered from Day shows the week containing
                    // Day's day; Day entered from Week shows the
                    // selected day of that week (cursor if the
                    // selection lies outside it, e.g. after Month
                    // stepping). Other switches keep the viewed
                    // period (cursor) and never jump.
                    if(m==2&&mode==3)
                        cursor=(Calendar)selected.clone();
                    else if(m==3&&mode==2){
                        Calendar ws=(Calendar)cursor.clone();
                        ws.add(Calendar.DAY_OF_YEAR,
                            -(ws.get(Calendar.DAY_OF_WEEK)-1));
                        Calendar we=(Calendar)ws.clone();
                        we.add(Calendar.DAY_OF_YEAR,6);
                        if(BdCalendar.strip(selected)
                                .before(BdCalendar.strip(ws))
                            ||BdCalendar.strip(selected)
                                .after(BdCalendar.strip(we)))
                            selected=(Calendar)cursor.clone();
                    }
                    mode=m;
                    render(); }});
            addW(seg,segPills[i],1,i>0?4:0); expandTouch(segPills[i]);
        }
        root.addView(seg);
        LinearLayout nav=row(); nav.setPadding(0,dp(12),0,dp(6));
        navRow=nav;
        nav.addView(circleBtn("\u2039",new View.OnClickListener(){
            public void onClick(View v){ step(-1); }}));
        TextView navTitle=tv("",16,WHITE,3); navTitle.setGravity(Gravity.CENTER);
        nav.addView(navTitle,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        todayPill=tv("Today",12,SECOND,2); todayPill.setGravity(Gravity.CENTER);
        todayPill.setPadding(dp(12),dp(8),dp(12),dp(8));
        todayPill.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                cursor=Calendar.getInstance(); selected=Calendar.getInstance();
                render(); }});
        nav.addView(todayPill); expandTouch(todayPill);
        View sp2=new View(this); sp2.setLayoutParams(
            new LinearLayout.LayoutParams(dp(8),1)); nav.addView(sp2);
        nav.addView(circleBtn("\u203a",new View.OnClickListener(){
            public void onClick(View v){ step(1); }}));
        root.addView(nav);
        // v4.80 pinned Day/Week header: lives OUTSIDE bodyScroll,
        // so timeline auto-scroll can never hide it
        pinned=col(); pinned.setVisibility(View.GONE);
        root.addView(pinned);
        ScrollView sv=new ScrollView(this); bodyScroll=sv;
        sv.setVerticalScrollBarEnabled(false);
        body=col(); sv.addView(body);
        root.addView(sv,new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        setContentView(root);
        render();
        if(BdCalendar.eventsQuarantined(this))
            snack("Calendar data was corrupt and quarantined");
        BdCalendar.syncAsync(this,new Runnable(){ public void run(){
            runOnUiThread(new Runnable(){ public void run(){
                if(!isFinishing()) render(); }}); }});
    }
    // Top padding from the real status-bar inset, not a fixed
    // 34dp guess (cutout / taller status bars clipped titles).
    // Base keeps the approved visual gap on a normal bar.
    void applyTopInset(final View root,final int sideDp,
            final int bottomDp){
        root.setPadding(dp(sideDp),dp(34),dp(sideDp),dp(bottomDp));
        root.setOnApplyWindowInsetsListener(
            new View.OnApplyWindowInsetsListener(){
            public android.view.WindowInsets onApplyWindowInsets(
                    View v,android.view.WindowInsets in){
                int top=in.getSystemWindowInsetTop();
                int bottom=in.getSystemWindowInsetBottom();
                v.setPadding(dp(sideDp),
                    top>0?top+dp(10):dp(34),dp(sideDp),
                    bottom>0?bottom+dp(8):dp(bottomDp));
                return in;
            }});
        root.requestApplyInsets();
    }
    void step(int dir){
        if(mode==0||mode==1){
            // Month/year navigation moves the viewed period
            // (cursor) only; the selected day stays put.
            // Anchor clamp on the cursor: Jan 31 -> Feb 28 ->
            // Mar 31 (anchor re-taken if cursor moved elsewhere).
            if(cursor.getTimeInMillis()!=anchorExpectedMillis)
                anchorDay=cursor.get(Calendar.DAY_OF_MONTH);
            Calendar ns=(Calendar)cursor.clone();
            ns.set(Calendar.DAY_OF_MONTH,1);
            ns.add(mode==0?Calendar.YEAR:Calendar.MONTH,dir);
            ns.set(Calendar.DAY_OF_MONTH,Math.min(anchorDay,
                ns.getActualMaximum(Calendar.DAY_OF_MONTH)));
            cursor=ns;
            anchorExpectedMillis=cursor.getTimeInMillis();
        } else if(mode==2){
            cursor.add(Calendar.DAY_OF_YEAR,7*dir);
            Calendar ws=(Calendar)cursor.clone();
            ws.add(Calendar.DAY_OF_YEAR,-(ws.get(Calendar.DAY_OF_WEEK)-1));
            ws.add(Calendar.DAY_OF_YEAR,
                selected.get(Calendar.DAY_OF_WEEK)-1);
            selected=ws; cursor=(Calendar)selected.clone();
        } else { selected.add(Calendar.DAY_OF_YEAR,dir);
            cursor=(Calendar)selected.clone(); }
        render();
    }
    boolean onTodayView(){
        Calendar now=Calendar.getInstance();
        if(mode==0) return cursor.get(Calendar.YEAR)==now.get(Calendar.YEAR);
        if(mode==1) return cursor.get(Calendar.YEAR)==now.get(Calendar.YEAR)
            &&cursor.get(Calendar.MONTH)==now.get(Calendar.MONTH);
        if(mode==2){ // v4.81 week contains today (not just selected)
            Calendar st=(Calendar)cursor.clone();
            st.add(Calendar.DAY_OF_YEAR,-(st.get(Calendar.DAY_OF_WEEK)-1));
            for(int i=0;i<7;i++){ Calendar d=(Calendar)st.clone();
                d.add(Calendar.DAY_OF_YEAR,i); if(isToday(d)) return true; }
            return false; }
        return isToday(selected);
    }
    // "Poush \u2013 Magh 1433" / "12\u201318 Poush 1433" /
    // "28 Poush \u2013 4 Magh 1433"; both years only when the
    // Bangla year actually changes across the range.
    String banglaRange(Calendar a,Calendar b,boolean withDays){
        int[] ba=BdCalendar.banglaDate(a), bb=BdCalendar.banglaDate(b);
        String ma=BdCalendar.BANGA_MONTHS[ba[1]];
        String mb=BdCalendar.BANGA_MONTHS[bb[1]];
        if(ba[1]==bb[1]&&ba[2]==bb[2])
            return withDays?ba[0]+"\u2013"+bb[0]+" "+mb+" "+bb[2]
                :mb+" "+bb[2];
        if(ba[2]==bb[2])
            return withDays?ba[0]+" "+ma+" \u2013 "+bb[0]+" "+mb+" "+bb[2]
                :ma+" \u2013 "+mb+" "+bb[2];
        return withDays?ba[0]+" "+ma+" "+ba[2]+" \u2013 "
                +bb[0]+" "+mb+" "+bb[2]
            :ma+" "+ba[2]+" \u2013 "+mb+" "+bb[2];
    }
    void render(){
        Calendar rn=Calendar.getInstance();
        lastRenderDay=rn.get(Calendar.YEAR)+"-"+rn.get(Calendar.DAY_OF_YEAR);
        if(mode!=2) titleTv.setTextSize(30);
        for(int i=0;i<4;i++){
            boolean a=mode==i;
            segPills[i].setTextColor(a?WHITE:SECOND);
            segPills[i].setBackground(a?glassBg(24,0xFF3D3D3D,0xFF242424,Color.argb(72,255,255,255)):null);
        }
        boolean away=!onTodayView();
        todayPill.setTextColor(away?WHITE:DIM);
        todayPill.setBackground(bg(SHEET,away?WHITE:BORDER2,18));
        // Subtitle: short v4.90 format, e.g.
        // "Bangladesh \u00B7 Poush \u2013 Magh 1433" (Bangla year
        // once at the end unless it changes across the range).
        // Contextual to the viewed period in every tab, Year
        // included; autosized in onCreate, never ellipsised.
        if(mode==1){
            Calendar f=(Calendar)cursor.clone(); f.set(Calendar.DAY_OF_MONTH,1);
            Calendar l=(Calendar)cursor.clone();
            l.set(Calendar.DAY_OF_MONTH,l.getActualMaximum(Calendar.DAY_OF_MONTH));
            subTv.setText("Bangladesh \u00B7 "+banglaRange(f,l,false));
        } else if(mode==0){
            Calendar jan=(Calendar)cursor.clone();
            jan.set(Calendar.MONTH,0); jan.set(Calendar.DAY_OF_MONTH,1);
            Calendar dec=(Calendar)cursor.clone();
            dec.set(Calendar.MONTH,11); dec.set(Calendar.DAY_OF_MONTH,31);
            subTv.setText("Bangladesh \u00B7 "+banglaRange(jan,dec,false));
        } else if(mode==2){
            Calendar ws=(Calendar)cursor.clone();
            ws.add(Calendar.DAY_OF_YEAR,-(ws.get(Calendar.DAY_OF_WEEK)-1));
            Calendar we=(Calendar)ws.clone(); we.add(Calendar.DAY_OF_YEAR,6);
            subTv.setText("Bangladesh \u00B7 "+banglaRange(ws,we,true));
        } else subTv.setText("Bangladesh \u00B7 "
            +BdCalendar.banglaLabel(selected));
        navRow.setVisibility(View.VISIBLE); // v4.79 <Today> bar all views incl Month
        // Same mode+period re-render (sync, day tap in Week,
        // config) must not auto-scroll jump: keep timeline Y.
        String tlKey=mode+"|"+cursor.get(Calendar.YEAR)+"-"
            +cursor.get(Calendar.DAY_OF_YEAR)+"|"
            +selected.get(Calendar.YEAR)+"-"
            +selected.get(Calendar.DAY_OF_YEAR);
        if(timelineScroll!=null&&tlKey.equals(lastTimelineKey)){
            restoreTimelineY=timelineScroll.getScrollY();
            suppressAutoScrollOnce=true;
        }
        lastTimelineKey=tlKey;
        body.removeAllViews();
        pinned.removeAllViews(); pinned.setVisibility(View.GONE);
        timelineScroll=null; bodyScroll.scrollTo(0,0); // v4.80 outer never scrolled by timeline
        if(mode==0) renderYear();
        else if(mode==1) renderMonth();
        else if(mode==2) renderWeek();
        else renderDay();
    }
    // Swipe container: day cells are clickable, so a plain
    // OnTouchListener on the grid never saw the gesture (the
    // child consumed it) and month/week swipe was dead. This
    // layout intercepts only a clear horizontal drag; taps and
    // long-presses still reach the cells unchanged.
    class SwipeLayout extends LinearLayout{
        Runnable swipeLeft,swipeRight;
        float downX,downY; boolean swiping=false;
        SwipeLayout(int orientation){
            super(CalendarActivity.this);
            setOrientation(orientation);
        }
        public boolean onInterceptTouchEvent(MotionEvent e){
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_DOWN){
                downX=e.getX(); downY=e.getY(); swiping=false;
            }else if(act==MotionEvent.ACTION_MOVE&&!swiping){
                float dx=e.getX()-downX, dy=e.getY()-downY;
                if(Math.abs(dx)>dp(24)
                        &&Math.abs(dx)>Math.abs(dy)*1.6f){
                    swiping=true;
                    if(getParent()!=null) getParent()
                        .requestDisallowInterceptTouchEvent(true);
                    return true;
                }
            }
            return swiping;
        }
        public boolean onTouchEvent(MotionEvent e){
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_UP&&swiping){
                float dx=e.getX()-downX;
                swiping=false;
                if(dx<-dp(48)&&swipeLeft!=null) swipeLeft.run();
                else if(dx>dp(48)&&swipeRight!=null) swipeRight.run();
                return true;
            }
            if(act==MotionEvent.ACTION_CANCEL) swiping=false;
            return swiping||super.onTouchEvent(e);
        }
    }
    void swipe(View v,final Runnable left,final Runnable right){
        if(v instanceof SwipeLayout){
            ((SwipeLayout)v).swipeLeft=left;
            ((SwipeLayout)v).swipeRight=right;
            return;
        }
        final float[] x0={0};
        v.setOnTouchListener(new View.OnTouchListener(){
            public boolean onTouch(View vv,MotionEvent e){
                if(e.getAction()==MotionEvent.ACTION_DOWN) x0[0]=e.getX();
                else if(e.getAction()==MotionEvent.ACTION_UP){
                    float dx=e.getX()-x0[0];
                    if(dx<-dp(48)&&left!=null){ left.run(); return true; }
                    if(dx>dp(48)&&right!=null){ right.run(); return true; }
                }
                return false;
            }});
    }

    // ---------- Year ----------
    boolean holidayListMissing(int year){
        if(year<=2027) return false;
        String prefix=year+"-";
        for(String k:BdCalendar.allHolidays(this).keySet())
            if(k.startsWith(prefix)) return false;
        return true;
    }
    void renderYear(){
        titleTv.setText(""+cursor.get(Calendar.YEAR));
        Calendar now=Calendar.getInstance();
        if(holidayListMissing(cursor.get(Calendar.YEAR))){
            TextView warn=tv("Holiday list for "
                +cursor.get(Calendar.YEAR)
                +" is not published yet \u2014 holidays may be missing.",
                11,SECOND,1);
            warn.setPadding(dp(2),dp(2),dp(2),dp(8));
            body.addView(warn);
        }
        for(int r=0;r<4;r++){
            LinearLayout rw=row();
            if(r>0){ LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin=dp(10); rw.setLayoutParams(lp); }
            for(int c=0;c<3;c++){
                final int month=r*3+c;
                LinearLayout card=col();
                boolean curMonth=now.get(Calendar.YEAR)==cursor.get(Calendar.YEAR)
                    &&now.get(Calendar.MONTH)==month;
                card.setBackground(bg(CARD,curMonth?WHITE:BORDER2,16));
                card.setPadding(dp(10),dp(10),dp(10),dp(10));
                Calendar mc=Calendar.getInstance();
                mc.set(cursor.get(Calendar.YEAR),month,1,0,0,0);
                TextView mn=tv(fmt(mc,"MMMM"),13,curMonth?WHITE:SECOND,3);
                card.addView(mn);
                // v4.78 Year mini weekday header, Fri/Sat muted (BD weekend)
                LinearLayout wh=row();
                String[] wdl={"S","M","T","W","T","F","S"};
                for(int wi=0;wi<7;wi++){
                    TextView wt=tv(wdl[wi],7,wi>=5?0xFF6E6E6E:0xFF949494,2);
                    wt.setGravity(Gravity.CENTER); addW(wh,wt,1,0);
                }
                card.addView(wh);
                int lead=mc.get(Calendar.DAY_OF_WEEK)-1;
                int dim=mc.getActualMaximum(Calendar.DAY_OF_MONTH);
                int cells=42; // v4.78 fixed 6 rows: all 12 cards exact same height
                for(int wr=0;wr<6;wr++){
                    LinearLayout wrow=row();
                    for(int wc=0;wc<7;wc++){
                        int dnum=wr*7+wc-lead+1;
                        LinearLayout cell=col();
                        cell.setGravity(Gravity.CENTER_HORIZONTAL);
                        if(dnum>=1&&dnum<=dim){
                            Calendar day=(Calendar)mc.clone();
                            day.set(Calendar.DAY_OF_MONTH,dnum);
                            String hol=BdCalendar.holiday(this,day);
                            boolean hasEv=!BdCalendar.eventsOn(this,day).isEmpty();
                            boolean regional=regional(hol,day);
                            boolean isTod=isToday(day);
                            TextView dn=tv(""+dnum,8,isTod?BLACK:(regional?0xFF9A7B7B:(hol!=null?CORAL:dayColor(day,hol))),3); // v4.85 regional clearly muted, not #E05B5B // v4.84 holiday full #E05B5B no Fri/Sat dim, regional muted distinct, weekend holiday crisp
                            dn.setGravity(Gravity.CENTER); dn.setAlpha(1f); // v4.84 zero opacity dimming on holidays
                            dn.setIncludeFontPadding(false);
                            dn.setMinHeight(dp(11));
                            if(isTod){ // Year today mark (was missing)
                                dn.setBackground(oval(WHITE,0,0));
                                dn.setMinWidth(dp(13));
                                dn.setContentDescription("Today "+dnum);
                            }
                            cell.addView(dn);
                            // holiday AND event dots together
                            LinearLayout ydots=row();
                            ydots.setGravity(Gravity.CENTER);
                            if(hol!=null){
                                View hd=new View(this);
                                GradientDrawable rd=new GradientDrawable();
                                rd.setShape(GradientDrawable.OVAL);
                                if(regional){ // hollow ring, muted
                                    rd.setColor(Color.TRANSPARENT);
                                    rd.setStroke(Math.max(1,dp(1)),0xFF9A7B7B);
                                } else rd.setColor(CORAL);
                                hd.setBackground(rd);
                                ydots.addView(hd,new LinearLayout.LayoutParams(dp(5),dp(5)));
                            }
                            if(hasEv){
                                if(hol!=null){
                                    View gap=new View(this);
                                    gap.setLayoutParams(new LinearLayout.LayoutParams(dp(2),dp(5)));
                                    ydots.addView(gap);
                                }
                                View ed=new View(this);
                                GradientDrawable edg=new GradientDrawable();
                                edg.setShape(GradientDrawable.OVAL);
                                edg.setColor(WHITE); ed.setBackground(edg);
                                ydots.addView(ed,new LinearLayout.LayoutParams(dp(4),dp(4)));
                            }
                            cell.addView(ydots,new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,dp(5)));
                        } else { TextView sp=tv(" ",8,DIM,1);
                            sp.setIncludeFontPadding(false);
                            sp.setMinHeight(dp(16)); cell.addView(sp); }
                        addW(wrow,cell,1,0);
                    }
                    card.addView(wrow);
                }
                card.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){
                        cursor.set(Calendar.MONTH,month);
                        cursor.set(Calendar.DAY_OF_MONTH,1);
                        selected=(Calendar)cursor.clone();
                        if(now.get(Calendar.YEAR)==cursor.get(Calendar.YEAR)
                                &&now.get(Calendar.MONTH)==month)
                            selected=Calendar.getInstance();
                        cursor=(Calendar)selected.clone();
                        mode=1; render(); }});
                addW(rw,card,1,c>0?10:0);
            }
            body.addView(rw);
        }
    }

    // ---------- Month ----------
    void renderMonth(){
        titleTv.setText(fmt(cursor,"MMM yyyy")); // v4.79 Dec 2026
        LinearLayout gridCard=new SwipeLayout(LinearLayout.VERTICAL);
        gridCard.setPadding(0,dp(6),0,dp(4));
        // v4.63 holiday dot may sit in the row gap below its cell
        gridCard.setClipChildren(false); gridCard.setClipToPadding(false);
        LinearLayout wd=row();
        TextView wkH=tv("",10,DIM,1);
        wkH.setLayoutParams(new LinearLayout.LayoutParams(dp(20),
            ViewGroup.LayoutParams.WRAP_CONTENT)); wd.addView(wkH);
        String[] days={"S","M","T","W","T","F","S"};
        for(int i=0;i<7;i++){
            TextView t=tv(days[i],14,i>=5?WEEKEND:WHITE,3);
            t.setGravity(Gravity.CENTER); t.setPadding(0,dp(4),0,dp(8));
            addW(wd,t,1,0);
        }
        gridCard.addView(wd);
        Calendar first=(Calendar)cursor.clone();
        first.set(Calendar.DAY_OF_MONTH,1);
        int lead=first.get(Calendar.DAY_OF_WEEK)-1;
        int dim=cursor.getActualMaximum(Calendar.DAY_OF_MONTH);
        int cells=((lead+dim+6)/7)*7;
        // v4.56 exact square: circle side = actual column width
        // (screen - root padding 32 - week gutter 20, over 7),
        // capped at 50dp, same value for width AND height, so
        // the cell can never clamp one side and stretch the other
        float widthDp=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density;
        // No 40dp floor: at 320dp wide a column is ~38dp and a
        // forced 40dp circle overflowed/clipped its neighbours.
        int circleDp=Math.max(32,Math.min(50,
            (int)Math.floor((widthDp-32-20)/7f)));
        float fontScale=getResources().getConfiguration().fontScale;
        float numSp=circleDp<42?19f:23f;
        if(fontScale>1.15f) numSp*=1.15f/fontScale; // no clip
        for(int r=0;r<cells/7;r++){
            LinearLayout rw=row(); rw.setClipChildren(false); rw.setClipToPadding(false);
            Calendar wkCal=(Calendar)first.clone();
            wkCal.add(Calendar.DAY_OF_YEAR,r*7-lead);
            TextView wk=tv(""+wkCal.get(Calendar.WEEK_OF_YEAR),10,DIM,1);
            wk.setGravity(Gravity.CENTER);
            wk.setLayoutParams(new LinearLayout.LayoutParams(dp(20),
                ViewGroup.LayoutParams.WRAP_CONTENT));
            rw.addView(wk);
            for(int colI=0;colI<7;colI++){
                int dnum=r*7+colI-lead+1;
                boolean inMonth=dnum>=1&&dnum<=dim;
                final Calendar day=(Calendar)cursor.clone();
                day.set(Calendar.DAY_OF_MONTH,1);
                day.add(Calendar.DAY_OF_YEAR,dnum-1);
                boolean sel=BdCalendar.sameDay(day,selected);
                boolean tod=isToday(day);
                String hol=BdCalendar.holiday(this,day);
                LinearLayout cell=col(); cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0,dp(3),0,dp(3));
                // v4.59 number+Bangla exact centre: FrameLayout so
                // the dots overlay at the bottom and can never push
                // the number block above the circle centre
                FrameLayout inner=new FrameLayout(this);
                inner.setPadding(0,0,0,0);
                LinearLayout centre=col();
                centre.setGravity(Gravity.CENTER);
                // v4.55 pure full circle: GlassCircle diameter is
                // exactly min(width,height) -- never stretched.
                // today+holiday: dark premium grey glass, white number;
                // today alone: white glass, black number.
                // v4.88 ALL selected holiday/off days (click 16, 25,
                // any holiday) and today+holiday get the titanium
                // effect, not only today+holiday
                boolean todayHolCell=hol!=null&&(sel||tod); // adjacent-month today keeps its mark too
                if(todayHolCell) inner.setBackground(titaniumHolidayBg());
                else if(sel){
                    // v4.79 consistent squircle outline Month=Week: coral
                    // border holiday, white otherwise, Bangla visible
                    GradientDrawable sq=new GradientDrawable();
                    sq.setColor(0xFF141414); sq.setCornerRadius(dp(13));
                    sq.setStroke(Math.max(1,dp(1.5f)),hol!=null?CORAL:0xFFF2F2F2);
                    inner.setBackground(sq);
                }
                else if(tod) inner.setBackground(new GlassCircle(WHITE,0xFFD8D8D8,
                        Color.argb(90,255,255,255),Math.max(1,dp(1)),false));
                // v4.88 selected/today holiday number normal white, normal 23sp size
                int numColor=todayHolCell?WHITE:(sel?(hol!=null
                    ?CORAL:WHITE):(tod?BLACK
                    :(!inMonth?0xFF555555:dayColor(day,hol))));
                // v4.64 holiday dot overlay: centre block stays
                // number+Bangla only (aligned with neighbours,
                // never squeezed); dot overlays below it.
                boolean todayHol=false; // v4.78 Bangla date stays visible today+holiday
                boolean holDotFlow=(inMonth||tod)&&hol!=null&&!todayHol;
                if(holDotFlow){
                    inner.setClipChildren(false);
                    inner.setClipToPadding(false);
                    cell.setClipChildren(false);
                    cell.setClipToPadding(false);
                }
                TextView dn=tv(""+day.get(Calendar.DAY_OF_MONTH),numSp,numColor,3);
                cell.setContentDescription(fmt(day,"EEEE d MMMM yyyy")
                    +(tod?", today":"")+(hol!=null?", "+holName(hol):""));
                dn.setGravity(Gravity.CENTER); dn.setIncludeFontPadding(false);
                centre.addView(dn);
                int[] bd=BdCalendar.banglaDate(day);
                // v4.88 Bangla small normal white; centre block Gravity.CENTER
                // keeps number+Bangla exact middle of the box
                int subColor=todayHolCell?WHITE:(sel?0xFFD9D9D9:(tod?0xFF444444
                    :(!inMonth?0xFF444444
                    :(isWeekend(day)?WEEKEND_SUB:SECOND))));
                TextView bt=tv(""+bd[0],10,subColor,3);
                bt.setGravity(Gravity.CENTER); bt.setIncludeFontPadding(false);
                // v4.60 today+holiday: no Bangla date, only the
                // number centred at its previous size; red dot
                // below slightly bigger. Other days unchanged.
                centre.addView(bt);
                LinearLayout dots=row(); dots.setGravity(Gravity.CENTER);
                dots.setClipChildren(false);
                if(todayHol) dots.addView(tv("\u25cf",8.5f,CORAL,1));
                else if((inMonth||tod)&&hol!=null){
                    // exact 5dp round dot, centred, below Bangla
                    View hd=new View(this);
                    GradientDrawable hg=new GradientDrawable();
                    hg.setShape(GradientDrawable.OVAL);
                    hg.setColor(CORAL); // regional coral in Month (muting is Year-only)
                    hd.setBackground(hg);
                    hd.setLayoutParams(new LinearLayout.LayoutParams(dp(5),dp(5)));
                    dots.addView(hd);
                }
                int evn=(inMonth||tod)?BdCalendar.eventsOn(this,day).size():0;
                int evDotColor=tod?(todayHolCell?WHITE:BLACK):WHITE;
                for(int k=0;k<Math.min(3,evn);k++){
                    TextView d=tv("\u25cf",6,evDotColor,1);
                    d.setPadding(dp(1),0,0,0); dots.addView(d);
                }
                if(evn>3) dots.addView(tv("+",8,evDotColor,3));
                FrameLayout.LayoutParams clp=new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.CENTER);
                inner.addView(centre,clp);
                if(holDotFlow){
                    // overlay dot: top = measured Bangla bottom
                    // + exact 4dp clear gap, centred. Hidden until
                    // positioned, so it never flashes misplaced.
                    // v4.65 exact height: WRAP_CONTENT here was
                    // clamped to the circle's remaining space,
                    // clipping the dot in half on the phone
                    final FrameLayout.LayoutParams olp=new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(evn>0?9:5),
                        Gravity.TOP|Gravity.CENTER_HORIZONTAL);
                    olp.topMargin=dp(circleDp/2+24);
                    dots.setVisibility(View.INVISIBLE);
                    inner.addView(dots,olp);
                    final LinearLayout fCentre=centre;
                    final TextView fBt=bt;
                    final LinearLayout fDots=dots;
                    centre.addOnLayoutChangeListener(
                        new View.OnLayoutChangeListener(){
                        public void onLayoutChange(View v,int l,int t,int r,int b,
                                int ol,int ot,int orr,int ob){
                            int want=fCentre.getTop()+fBt.getBottom()+dp(4);
                            if(olp.topMargin!=want){
                                olp.topMargin=want;
                                fDots.setLayoutParams(olp);
                            }
                            fDots.setVisibility(View.VISIBLE);
                        }});
                }
                else if(dots.getChildCount()>0){
                    FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
                    dlp.bottomMargin=dp(2);
                    inner.addView(dots,dlp);
                }
                cell.addView(inner,new LinearLayout.LayoutParams(dp(circleDp),dp(circleDp)));
                cell.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){
                        selected=(Calendar)day.clone();
                        cursor=(Calendar)day.clone(); render(); }});
                cell.setOnLongClickListener(new View.OnLongClickListener(){
                    public boolean onLongClick(View v){
                        // Never flip/rebuild the grid behind the
                        // sheet (adjacent-month long-press keeps
                        // the viewed month); selection updates on
                        // the sheet's own save/dismiss render.
                        selected=(Calendar)day.clone();
                        editSheet(null,day,-1); return true; }});
                addW(rw,cell,1,0);
            }
            gridCard.addView(rw);
        }
        swipe(gridCard,new Runnable(){public void run(){ step(1); }},
            new Runnable(){public void run(){ step(-1); }});
        body.addView(gridCard);
        // v4.85 agenda = viewed month's day (Dec 2027 -> Sat 25 Dec 2027),
        // never pinned today from another month
        Calendar agendaDay=(Calendar)selected.clone();
        if(agendaDay.get(Calendar.YEAR)!=cursor.get(Calendar.YEAR)
                ||agendaDay.get(Calendar.MONTH)!=cursor.get(Calendar.MONTH)){
            agendaDay=(Calendar)cursor.clone();
            agendaDay.set(Calendar.DAY_OF_MONTH,Math.min(
                selected.get(Calendar.DAY_OF_MONTH),
                cursor.getActualMaximum(Calendar.DAY_OF_MONTH)));
        }
        body.addView(agendaCard(agendaDay));
        // v4.89 extra footnote removed (user order)
    }

    // next upcoming govt holiday strictly after day (built-in + server)
    Object[] nextHoliday(Calendar day){
        TreeMap<String,String> all=BdCalendar.allHolidays(this);
        String todayKey=String.format(Locale.ENGLISH,"%04d-%02d-%02d",
            day.get(Calendar.YEAR),day.get(Calendar.MONTH)+1,
            day.get(Calendar.DAY_OF_MONTH));
        for(Map.Entry<String,String> e:all.entrySet()){
            if(e.getKey().compareTo(todayKey)>0){
                try{
                    Calendar c=Calendar.getInstance();
                    c.setTime(new SimpleDateFormat("yyyy-MM-dd",Locale.ENGLISH)
                        .parse(e.getKey()));
                    // v4.90: Fri/Sat weekend govt holidays do
                    // NOT count as next holiday; regional
                    // (hill districts) excluded too
                    if(isWeekend(c)) continue;
                    if(BdCalendar.isRegional(c,e.getValue())) continue;
                    return new Object[]{c,e.getValue()};
                }catch(Exception ignored){}
            }
        }
        return null;
    }

    LinearLayout agendaCard(final Calendar day){
        LinearLayout card=col(); card.setBackground(glassBg(24,0xFF0A0A0A,0xFF0A0A0A,Color.argb(44,255,255,255)));
        card.setPadding(dp(16),dp(14),dp(16),dp(14));
        topMargin(card,12);
        LinearLayout head=row();
        LinearLayout titles=col();
        titles.addView(tv(isToday(day)?"Today":fmt(day,"d MMMM yyyy"),20,WHITE,3));
        titles.addView(tv(BdCalendar.banglaLabel(day)+"  ·  "+fmt(day,"EEEE"), // v4.78 one consistent English Bangla format
            12,SECOND,1));
        head.addView(titles,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        String hol=BdCalendar.holiday(this,day);
        // v4.53: no Today pill / plus in agenda header; Next holiday
        // sits there instead -- normal label above, holiday below.
        Object[] nh=nextHoliday(day);
        if(nh!=null){
            final Calendar hc=(Calendar)nh[0];
            LinearLayout nhBox=col(); nhBox.setGravity(Gravity.END);
            nhBox.setPadding(dp(10),0,0,0);
            nhBox.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            TextView nhL=tv("Next holiday",12,SECOND,1);
            nhL.setGravity(Gravity.END); nhBox.addView(nhL);
            TextView nhN=tv(fmt(hc,"d MMM")+"  \u00b7  "
                +holName((String)nh[1]),13,SECOND,2);
            nhN.setGravity(Gravity.END); nhN.setSingleLine(true);
            nhN.setEllipsize(TextUtils.TruncateAt.END);
            nhBox.addView(nhN);
            nhBox.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    selected=(Calendar)hc.clone();
                    cursor=(Calendar)hc.clone(); mode=1; render(); }});
            head.addView(nhBox);
            expandTouch(nhBox); // invisible hit expansion, visual unchanged
        }
        card.addView(head);
        if(holidayListMissing(day.get(Calendar.YEAR))){
            TextView warn=tv("Holiday list for "+day.get(Calendar.YEAR)
                +" is not published yet \u2014 holidays may be missing.",
                11,SECOND,1);
            warn.setPadding(0,dp(8),0,0); card.addView(warn);
        }
        if(hol!=null){
            LinearLayout banner=row();
            banner.setBackground(bg(SHEET,BORDER2,14));
            banner.setPadding(dp(12),dp(10),dp(12),dp(10));
            topMargin(banner,12);
            View bar=new View(this);
            boolean regB=regional(hol,day);
            int holCol=CORAL; // regional coral in agenda (muting is Year-only)
            bar.setBackgroundColor(CORAL);
            bar.setLayoutParams(new LinearLayout.LayoutParams(dp(3),dp(34)));
            banner.addView(bar);
            LinearLayout htBox=col(); htBox.setPadding(dp(12),0,dp(8),0);
            htBox.addView(tv(holName(hol),14,holCol,3));
            if(BdCalendar.moonDependent(hol))
                htBox.addView(tv("* Moon-dependent \u2014 date may shift",
                    11,SECOND,1));
            banner.addView(htBox,new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT,1));
            TextView ph=tv(regB?"Hill Districts only":"Public Holiday",10,holCol,2);
            ph.setPadding(dp(8),dp(4),dp(8),dp(4));
            ph.setBackground(bg(BLACK,holCol,12));
            banner.addView(ph);
            card.addView(banner);
            // v4.80 moon footnote whenever * shown, moved below agenda card (renderMonth)
        }
        // v4.53: schedule details only when a schedule exists;
        // no "No events scheduled" line, no next-holiday strip here.
        List<JSONObject> evs=BdCalendar.eventsOn(this,day);
        for(int i=0;i<evs.size();i++)
            card.addView(timelineRow(evs.get(i),day,i==evs.size()-1));
        return card;
    }

    View timelineRow(final JSONObject e,Calendar day,boolean last){
        LinearLayout r=row(); r.setGravity(Gravity.TOP);
        r.setPadding(0,dp(14),0,dp(6));
        boolean allDay=e.optBoolean("allDay")||e.optBoolean("importantDay");
        boolean important=e.optBoolean("important")||e.optBoolean("importantDay");
        LinearLayout times=col(); times.setGravity(Gravity.END);
        times.setLayoutParams(new LinearLayout.LayoutParams(dp(64),
            ViewGroup.LayoutParams.WRAP_CONTENT));
        if(allDay){
            TextView ad=tv("All day",11,WHITE,2);
            ad.setPadding(dp(8),dp(4),dp(8),dp(4));
            ad.setBackground(bg(PILL,BORDER,12)); times.addView(ad);
        } else {
            int s=e.optInt("startMin",540);
            int en=e.optInt("endMin",s+60);
            TextView st=tv(timeLabel(s),12,WHITE,3);
            st.setGravity(Gravity.END); times.addView(st);
            TextView et=tv(timeLabel(en),11,DIM,1);
            et.setGravity(Gravity.END); times.addView(et);
        }
        r.addView(times);
        // vertical time-dot timeline
        LinearLayout rail=col(); rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setLayoutParams(new LinearLayout.LayoutParams(dp(28),
            ViewGroup.LayoutParams.MATCH_PARENT));
        TextView node=tv(important?"\u25cf":"\u25cb",important?11:12,
            important?CORAL:WHITE,1);
        node.setGravity(Gravity.CENTER); rail.addView(node);
        if(!last){
            View line=new View(this); line.setBackgroundColor(BORDER);
            LinearLayout.LayoutParams llp=new LinearLayout.LayoutParams(dp(1),0,1);
            llp.topMargin=dp(4); line.setLayoutParams(llp); rail.addView(line);
        }
        r.addView(rail);
        LinearLayout c=col();
        TextView title=tv(e.optString("title","Event"),15,WHITE,2);
        title.setEllipsize(TextUtils.TruncateAt.END); title.setMaxLines(2);
        c.addView(title);
        String meta="";
        if(e.optString("location","").length()>0)
            meta+=e.optString("location");
        if(e.optBoolean("importantDay")&&e.optInt("birthYear",0)>0){
            int yrs=day.get(Calendar.YEAR)-e.optInt("birthYear");
            if(yrs>0) meta+=(meta.length()>0?"  ·  ":"")+ordinal(yrs)+" year";
        }
        if(e.optString("note","").length()>0)
            meta+=(meta.length()>0?"  ·  ":"")+e.optString("note");
        if(meta.length()>0){
            TextView mt=tv(meta,12,SECOND,1);
            mt.setEllipsize(TextUtils.TruncateAt.END); mt.setMaxLines(2);
            c.addView(mt);
        }
        r.addView(c,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        String icons="";
        if(e.optInt("repeat",0)>0) icons+="\u21bb ";
        if(e.optInt("reminderMin",-1)>=0) icons+=important?"\u25cf":"\u25cb";
        if(icons.length()>0)
            r.addView(tv(icons,12,important?CORAL:DIM,1));
        final Calendar rowDay=day;
        r.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ editSheet(e,rowDay,-1); }});
        r.setOnLongClickListener(new View.OnLongClickListener(){
            public boolean onLongClick(View v){ eventActions(e); return true; }});
        return r;
    }
    String ordinal(int n){
        if(n%100>=11&&n%100<=13) return n+"th";
        switch(n%10){ case 1:return n+"st"; case 2:return n+"nd";
            case 3:return n+"rd"; default:return n+"th"; }
    }
    void eventActions(final JSONObject e){
        bottomSheet("Event",new String[]{"Edit","Duplicate","Delete"},
            new SheetPick(){ public void pick(int i){
                if(i==0) editSheet(e,selected,-1);
                else if(i==1){
                    try{
                        JSONArray a=BdCalendar.events(CalendarActivity.this);
                        JSONObject copy=new JSONObject(e.toString());
                        copy.put("id",BdCalendar.newEventId(a));
                        copy.remove("alarmCode");
                        copy.remove("createdAt");
                        copy.remove("modifiedAt");
                        a.put(copy);
                        BdCalendar.saveEvents(CalendarActivity.this,a);
                        snack("Duplicated"); render();
                    }catch(Exception ex){ snack("Duplicate failed"); }
                } else confirmSheet("Delete this event?",
                    "This cannot be undone.","Delete",new Runnable(){
                        public void run(){ deleteEvent(e); }});
            }});
    }
    void deleteEvent(JSONObject e){
        BdCalendar.cancelReminder(this,e);
        JSONArray a=BdCalendar.events(this); JSONArray out=new JSONArray();
        for(int i=0;i<a.length();i++){
            JSONObject x=a.optJSONObject(i);
            if(x!=null&&x.optLong("id")!=e.optLong("id")) out.put(x);
        }
        BdCalendar.saveEvents(this,out); snack("Deleted"); render();
    }

    // ---------- Week / Day ----------
    void renderWeek(){
        Calendar start=(Calendar)cursor.clone();
        start.add(Calendar.DAY_OF_YEAR,-(start.get(Calendar.DAY_OF_WEEK)-1));
        Calendar end=(Calendar)start.clone(); end.add(Calendar.DAY_OF_YEAR,6);
        titleTv.setTextSize(21);
        titleTv.setText(start.get(Calendar.MONTH)==end.get(Calendar.MONTH)
            ?fmt(start,"d")+"–"+fmt(end,"d MMM yyyy")
            :fmt(start,"d MMM")+" – "+fmt(end,"d MMM yyyy"));
        LinearLayout strip=new SwipeLayout(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setBackground(flatBg(20)); // v4.79 flat
        strip.setPadding(dp(8),dp(10),dp(8),dp(8));
        String[] days={"Sun","Mon","Tue","Wed","Thu","Fri","Sat"};
        for(int i=0;i<7;i++){
            final Calendar day=(Calendar)start.clone();
            day.add(Calendar.DAY_OF_YEAR,i);
            boolean sel=BdCalendar.sameDay(day,selected);
            String hol=BdCalendar.holiday(this,day);
            LinearLayout cell=col(); cell.setGravity(Gravity.CENTER);
            cell.setPadding(0,dp(5),0,dp(5));
            boolean holCell=(sel||isToday(day))&&hol!=null; // v4.88 selected/today holiday titanium
            if(holCell) cell.setBackground(titaniumHolidayBg());
            else if(sel) cell.setBackground(bgW(SEL,0xFFF2F2F2,13,1.5f)); // v4.79 consistent squircle
            else if(isToday(day)) cell.setBackground(bgW(0xFF141414,DIM,13,1)); // today highlight
            // v4.58 every line full-width centred: selected box
            // can never sit shifted or clipped over the next day
            TextView[] wl={tv(days[i],10,holCell?WHITE:(i>=5?WEEKEND:SECOND),2),
                tv(""+day.get(Calendar.DAY_OF_MONTH),15,holCell?WHITE:dayColor(day,hol),3),
                null};
            int[] bd=BdCalendar.banglaDate(day);
            wl[2]=tv(""+bd[0],9,holCell?WHITE:(isWeekend(day)?WEEKEND_SUB:SECOND),1);
            for(TextView t:wl){ t.setGravity(Gravity.CENTER);
                t.setIncludeFontPadding(false);
                cell.addView(t,new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)); }
            // holiday AND event dots together
            int evn=BdCalendar.eventsOn(this,day).size();
            LinearLayout wdots=row(); wdots.setGravity(Gravity.CENTER);
            if(hol!=null){
                View hd=new View(this);
                GradientDrawable hg=new GradientDrawable();
                hg.setShape(GradientDrawable.OVAL);
                hg.setColor(CORAL); // regional coral in Week
                hd.setBackground(hg);
                wdots.addView(hd,new LinearLayout.LayoutParams(dp(5),dp(5)));
            }
            if(evn>0){
                if(hol!=null){
                    View gap=new View(this);
                    gap.setLayoutParams(new LinearLayout.LayoutParams(dp(2),dp(5)));
                    wdots.addView(gap);
                }
                View ed=new View(this);
                GradientDrawable eg=new GradientDrawable();
                eg.setShape(GradientDrawable.OVAL); eg.setColor(WHITE);
                ed.setBackground(eg);
                wdots.addView(ed,new LinearLayout.LayoutParams(dp(4),dp(4)));
            }
            cell.addView(wdots,new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,dp(8)));
            cell.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    // cursor follows within the same week, so
                    // Day and Week always agree on the day
                    selected=(Calendar)day.clone();
                    cursor=(Calendar)day.clone(); render(); }});
            if(i>0){ View sep=new View(this); // v4.79 column separator
                sep.setBackgroundColor(0xFF222222);
                LinearLayout.LayoutParams spl=new LinearLayout.LayoutParams(
                    Math.max(1,dp(1)),ViewGroup.LayoutParams.MATCH_PARENT);
                spl.leftMargin=dp(2); spl.rightMargin=dp(2);
                strip.addView(sep,spl); }
            addW(strip,cell,1,0);
        }
        swipe(strip,new Runnable(){public void run(){ step(1); }},
            new Runnable(){public void run(){ step(-1); }});
        pinned.setVisibility(View.VISIBLE); pinned.addView(strip); // v4.80 pinned Week strip
        // v4.79 all-day holiday row for this week
        for(int i=0;i<7;i++){
            Calendar wd2=(Calendar)start.clone(); wd2.add(Calendar.DAY_OF_YEAR,i);
            String wh=BdCalendar.holiday(this,wd2);
            if(wh!=null){
                LinearLayout hr=row(); hr.setBackground(flatBg(14));
                hr.setPadding(dp(12),dp(8),dp(12),dp(8)); topMargin(hr,8);
                int whCol=CORAL; // regional coral in Week
                hr.addView(tv("\u25cf ",11,whCol,1));
                hr.addView(tv(holName(wh)+"  ·  "+fmt(wd2,"EEE d MMM"),13,whCol,2));
                pinned.addView(hr); // v4.80 pinned all-day holiday row
            }
        }
        boolean selInWeek=!BdCalendar.strip(selected).before(BdCalendar.strip(start))
            &&!BdCalendar.strip(selected).after(BdCalendar.strip(end));
        if(selInWeek) pinned.addView(allDayPills(selected));
        addTimeline(hourGrid(selected,start)); // v4.80 inner scroll only, Week grid
    }
    void renderDay(){
        titleTv.setText(fmt(selected,"EEEE"));
        LinearLayout head=row();
        head.setPadding(0,dp(4),0,dp(10));
        TextView big=tv(""+selected.get(Calendar.DAY_OF_MONTH),44,WHITE,3);
        head.addView(big);
        LinearLayout c=col(); c.setPadding(dp(14),0,0,0);
        c.addView(tv(fmt(selected,"MMMM yyyy"),17,WHITE,3));
        c.addView(tv(BdCalendar.banglaLabel(selected)+"  ·  "
            +fmt(selected,"EEEE"),12,SECOND,1));
        head.addView(c,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        pinned.setVisibility(View.VISIBLE); pinned.addView(head); // v4.80 pinned Day header, duplicate Day plus removed
        String hol=BdCalendar.holiday(this,selected);
        if(hol!=null){
            LinearLayout banner=row();
            banner.setBackground(bg(SHEET,BORDER2,14));
            banner.setPadding(dp(12),dp(10),dp(12),dp(10));
            View bar=new View(this);
            boolean regD=regional(hol,selected);
            int holColD=CORAL; // regional coral in Day (muting is Year-only)
            bar.setBackgroundColor(CORAL);
            bar.setLayoutParams(new LinearLayout.LayoutParams(dp(3),dp(34)));
            banner.addView(bar);
            LinearLayout htBoxD=col(); htBoxD.setPadding(dp(12),0,dp(8),0);
            htBoxD.addView(tv(holName(hol),14,holColD,3));
            if(BdCalendar.moonDependent(hol))
                htBoxD.addView(tv("* Moon-dependent \u2014 date may shift",
                    11,SECOND,1));
            banner.addView(htBoxD,new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT,1));
            TextView ph=tv(regD?"Hill Districts only":"Public Holiday",10,holColD,2);
            ph.setPadding(dp(8),dp(4),dp(8),dp(4));
            ph.setBackground(bg(BLACK,holColD,12)); banner.addView(ph);
            pinned.addView(banner); // v4.80 pinned holiday banner
        }
        pinned.addView(allDayPills(selected));
        addTimeline(hourGrid(selected,null)); // v4.80 inner scroll only
    }
    // v4.80 timeline in its OWN inner ScrollView filling the
    // space below the pinned header; outer bodyScroll content
    // is exactly viewport-height, so it never scrolls and the
    // pinned header/strip/banner always stay visible
    void addTimeline(View grid){
        ScrollView ts=new ScrollView(this); timelineScroll=ts;
        ts.setVerticalScrollBarEnabled(false);
        ts.setFillViewport(false);
        LinearLayout wrap=col(); wrap.addView(grid); ts.addView(wrap);
        body.addView(ts,new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(420)));
        ts.post(new Runnable(){ public void run(){
            int h=bodyScroll.getHeight();
            if(h>dp(120)){
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,h);
                ts.setLayoutParams(lp);
            }
            bodyScroll.scrollTo(0,0);
            if(suppressAutoScrollOnce){
                suppressAutoScrollOnce=false;
                ts.scrollTo(0,restoreTimelineY);
            } else autoScrollNow();
        }});
    }
    // v4.80 auto-scroll ONLY inner timeline to ~1h before now
    void autoScrollNow(){
        if(timelineScroll==null) return;
        final ScrollView ts=timelineScroll;
        ts.post(new Runnable(){ public void run(){
            Calendar now=Calendar.getInstance();
            // v4.81 only today/current week jumps to now; else 8 AM
            int mins=onTodayView()
                ?now.get(Calendar.HOUR_OF_DAY)*60+now.get(Calendar.MINUTE)
                :9*60;
            int y=dp(6+Math.max(0,mins-60)*56/60f); // v4.86 8 AM label fully visible, not clipped at timeline top
            ts.scrollTo(0,Math.max(0,y));
        }});
    }
    View allDayPills(final Calendar day){
        LinearLayout box=col();
        List<JSONObject> evs=BdCalendar.eventsOn(this,day);
        boolean any=false;
        for(final JSONObject e:evs){
            if(!(e.optBoolean("allDay")||e.optBoolean("importantDay"))) continue;
            any=true;
            LinearLayout pillRow=row();
            pillRow.setBackground(bg(SHEET,BORDER2,14));
            pillRow.setPadding(dp(12),dp(8),dp(12),dp(8));
            topMargin(pillRow,8);
            boolean imp=e.optBoolean("important")||e.optBoolean("importantDay");
            pillRow.addView(tv(imp?"\u25cf ":"\u25cb ",11,imp?CORAL:WHITE,1));
            TextView t=tv("All day  ·  "+e.optString("title","Event"),13,WHITE,2);
            t.setEllipsize(TextUtils.TruncateAt.END); t.setSingleLine(true);
            pillRow.addView(t,new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT,1));
            pillRow.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ editSheet(e,day,-1); }});
            box.addView(pillRow);
        }
        if(!any) box.setVisibility(View.GONE);
        return box;
    }
    // Visual end of a timed block: real end, but at least the
    // 48dp minimum touch height (48dp at 56dp/hour = 52 min).
    static int visualEndMin(JSONObject e){
        int s=Math.max(0,Math.min(1439,e.optInt("startMin",540)));
        int en=Math.max(s+30,Math.min(1440,e.optInt("endMin",s+60)));
        return Math.max(en,s+52);
    }
    View hourGrid(final Calendar day,final Calendar weekStart){ // v4.80 weekStart!=null = Week grid
        final int hourH=56, labelW=58;
        FrameLayout grid=new FrameLayout(this);
        grid.setBackground(flatBg(20)); // v4.79 flat #0A0A0A/#222222 timeline
        grid.setClipChildren(false); grid.setClipToPadding(false); // v4.84 Now dot never clipped
        LinearLayout.LayoutParams glp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(hourH*24+16));
        glp.topMargin=dp(12); grid.setLayoutParams(glp);
        for(int h=0;h<24;h++){
            final int hour=h;
            TextView lab=tv(timeLabel(h*60),10,DIM,1);
            lab.setGravity(Gravity.END);
            FrameLayout.LayoutParams ll=new FrameLayout.LayoutParams(
                dp(labelW-8),dp(16));
            ll.leftMargin=dp(4); ll.topMargin=dp(8+h*hourH-6);
            grid.addView(lab,ll);
            View line=new View(this); line.setBackgroundColor(BORDER2);
            FrameLayout.LayoutParams fl=new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,Math.max(1,dp(1)));
            fl.leftMargin=dp(labelW); fl.rightMargin=dp(12);
            fl.topMargin=dp(8+h*hourH);
            grid.addView(line,fl);
            // Week: one slot per day column, so a tap creates
            // the event on the tapped column's date.
            int cols=weekStart!=null?7:1;
            int availSlots=getResources().getDisplayMetrics().widthPixels
                -dp(32)-dp(labelW)-dp(12);
            for(int colI=0;colI<cols;colI++){
                final Calendar slotDay;
                if(weekStart!=null){
                    slotDay=(Calendar)weekStart.clone();
                    slotDay.add(Calendar.DAY_OF_YEAR,colI);
                } else slotDay=day;
                View slot=new View(this);
                FrameLayout.LayoutParams sl=new FrameLayout.LayoutParams(
                    cols==1?ViewGroup.LayoutParams.MATCH_PARENT
                        :(colI==6?availSlots-6*(availSlots/7):availSlots/7),
                    dp(hourH));
                sl.leftMargin=dp(labelW)+(cols==1?0:colI*(availSlots/7));
                sl.topMargin=dp(8+h*hourH);
                slot.setLayoutParams(sl);
                slot.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){
                        editSheet(null,slotDay,hour*60); }});
                grid.addView(slot);
            }
        }
        // v4.80 Week 7-day vertical column separators + today
        // column highlight inside timeline (behind events)
        if(weekStart!=null){
            int screenW2=getResources().getDisplayMetrics().widthPixels;
            int avail2=screenW2-dp(32)-dp(labelW)-dp(12);
            for(int i=0;i<7;i++){
                Calendar wd=(Calendar)weekStart.clone();
                wd.add(Calendar.DAY_OF_YEAR,i);
                if(isToday(wd)){
                    View hl=new View(this);
                    hl.setBackgroundColor(0xFF141414); // v4.81 subtle today band
                    FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(
                        avail2/7,dp(hourH*24));
                    hp.leftMargin=dp(labelW)+i*avail2/7;
                    hp.topMargin=dp(8); grid.addView(hl,hp);
                }
                if(i>0){
                    View sep=new View(this);
                    sep.setBackgroundColor(0xFF222222);
                    FrameLayout.LayoutParams sp=new FrameLayout.LayoutParams(
                        Math.max(1,dp(1)),dp(hourH*24));
                    sp.leftMargin=dp(labelW)+i*avail2/7;
                    sp.topMargin=dp(8); grid.addView(sep,sp);
                }
            }
        }
        // timed events, overlapping side-by-side lanes
        List<JSONObject> timed=new ArrayList<>();
        List<Calendar> timedDay=new ArrayList<>();
        if(weekStart!=null){ // v4.81 Week: every day in its column
            for(int di=0;di<7;di++){ Calendar wd=(Calendar)weekStart.clone();
                wd.add(Calendar.DAY_OF_YEAR,di);
                for(JSONObject e:BdCalendar.eventsOn(this,wd))
                    if(!(e.optBoolean("allDay")||e.optBoolean("importantDay"))){
                        timed.add(e); timedDay.add(wd); } }
        } else for(JSONObject e:BdCalendar.eventsOn(this,day))
            if(!(e.optBoolean("allDay")||e.optBoolean("importantDay"))){
                timed.add(e); timedDay.add(day); }
        int screenW=getResources().getDisplayMetrics().widthPixels;
        int avail=screenW-dp(32)-dp(labelW)-dp(12);
        // v4.92 overlap lanes: sort by day/start, cluster events
        // whose VISUAL blocks overlap (min height 48dp), and give
        // each cluster member its own sub-lane inside its day
        // column (Week) / the day width (Day). Before, Week used
        // lane=day only, so overlapping events stacked full-width
        // and the later one hid + stole taps from the earlier.
        java.util.ArrayList<Integer> order=new java.util.ArrayList<>();
        for(int i=0;i<timed.size();i++) order.add(i);
        Collections.sort(order,new Comparator<Integer>(){
            public int compare(Integer x,Integer y){
                long dx=BdCalendar.strip(timedDay.get(x)).getTimeInMillis();
                long dy=BdCalendar.strip(timedDay.get(y)).getTimeInMillis();
                if(dx!=dy) return Long.compare(dx,dy);
                int sx=timed.get(x).optInt("startMin",540);
                int sy=timed.get(y).optInt("startMin",540);
                if(sx!=sy) return sx-sy;
                int ex=timed.get(x).optInt("endMin",sx+60);
                int ey=timed.get(y).optInt("endMin",sy+60);
                if(ex!=ey) return ey-ex;
                return Long.compare(timed.get(x).optLong("id"),
                    timed.get(y).optLong("id"));
            }});
        int[] subLane=new int[timed.size()];
        int[] subCount=new int[timed.size()];
        int[] dayCol=new int[timed.size()];
        for(int oi=0;oi<order.size();){
            int first=order.get(oi);
            long dayMs=BdCalendar.strip(timedDay.get(first)).getTimeInMillis();
            dayCol[first]=weekStart!=null?Math.max(0,Math.min(6,
                (int)(BdCalendar.civilDays(timedDay.get(first))
                    -BdCalendar.civilDays(weekStart)))):0; // DST-safe
            // cluster = chain of visually overlapping events, same day
            int clusterEnd=visualEndMin(timed.get(first));
            int oj=oi+1;
            while(oj<order.size()){
                int idx=order.get(oj);
                if(BdCalendar.strip(timedDay.get(idx)).getTimeInMillis()!=dayMs)
                    break;
                int st=Math.max(0,Math.min(1439,
                    timed.get(idx).optInt("startMin",540)));
                if(st>=clusterEnd) break;
                clusterEnd=Math.max(clusterEnd,visualEndMin(timed.get(idx)));
                oj++;
            }
            int[] laneEnds=new int[Math.max(1,oj-oi)];
            Arrays.fill(laneEnds,-1);
            int lanesUsed=0;
            for(int k=oi;k<oj;k++){
                int idx=order.get(k);
                dayCol[idx]=dayCol[first];
                int st=Math.max(0,Math.min(1439,
                    timed.get(idx).optInt("startMin",540)));
                int lane=0;
                while(lane<laneEnds.length&&laneEnds[lane]>st) lane++;
                subLane[idx]=lane;
                lanesUsed=Math.max(lanesUsed,lane+1);
                laneEnds[lane]=visualEndMin(timed.get(idx));
            }
            for(int k=oi;k<oj;k++) subCount[order.get(k)]=lanesUsed;
            oi=oj;
        }
        for(int i=0;i<timed.size();i++){
            final JSONObject e=timed.get(i);
            int s=Math.max(0,Math.min(1439,e.optInt("startMin",540)));
            int en=Math.max(s+30,Math.min(1440,e.optInt("endMin",s+60)));
            boolean imp=e.optBoolean("important");
            int colW=weekStart!=null?avail/7:avail;
            int w=Math.max(dp(14),colW/Math.max(1,subCount[i])-dp(2));
            boolean narrow=w<dp(72); // padding only
            // v4.90 text sizes restored: title 13sp, time 11sp,
            // time always shown (incl. overlapping Week lanes);
            // shrink only when a lane is truly tiny (<28dp).
            boolean tiny=w<dp(28);
            LinearLayout block=col();
            block.setBackground(bg(PILL,imp?CORAL:BORDER,12));
            block.setPadding(narrow?dp(3):dp(10),dp(6),
                narrow?dp(2):dp(8),dp(6));
            int blockH=Math.max(dp(48),dp((en-s)*hourH/60f));
            // 23:xx block must end inside the grid, not spill
            // past the last hour line / card bottom.
            int gridBottom=dp(8+24*hourH);
            int blockTop=dp(8+s*hourH/60f);
            if(blockTop+blockH>gridBottom)
                blockH=Math.max(dp(24),gridBottom-blockTop);
            TextView t=tv((imp?"\u25cf ":"")+e.optString("title","Event"),
                tiny?10:13,imp?CORAL:WHITE,2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            // 1 title line in a short block so the time line
            // below is never clipped out of the 48dp minimum
            t.setMaxLines(blockH>=dp(64)?2:1);
            t.setIncludeFontPadding(false);
            block.addView(t);
            TextView tm=tv(weekStart!=null?compactRange(s,en)
                :timeLabel(s)+" \u2013 "+timeLabel(en),
                tiny?8:11,SECOND,1);
            // Shrink to fit the lane, never ellipsise the time
            tm.setMaxLines(1);
            tm.setEllipsize(null);
            tm.setAutoSizeTextTypeUniformWithConfiguration(
                6,tiny?8:11,1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
            tm.setIncludeFontPadding(false);
            block.addView(tm);
            int laneW=colW/Math.max(1,subCount[i]);
            int leftPx=dp(labelW)+dayCol[i]*colW+subLane[i]*laneW;
            // Overlap lane never spills into the next day column.
            w=Math.min(w,dp(labelW)+(dayCol[i]+1)*colW-leftPx);
            w=Math.max(dp(8),w);
            FrameLayout.LayoutParams bl=new FrameLayout.LayoutParams(w,
                blockH); // >=48dp touch height kept (except 23:xx end)
            bl.leftMargin=leftPx;
            bl.topMargin=blockTop;
            block.setLayoutParams(bl);
            block.setContentDescription(e.optString("title","Event")
                +" "+timeLabel(s));
            final Calendar evDay=timedDay.get(i);
            block.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ editSheet(e,evDay,-1); }});
            block.setOnLongClickListener(new View.OnLongClickListener(){
                public boolean onLongClick(View v){ eventActions(e); return true; }});
            grid.addView(block);
        }
        if(onTodayView()){ // v4.81 Now only current week/day
            Calendar now=Calendar.getInstance();
            int mins=now.get(Calendar.HOUR_OF_DAY)*60+now.get(Calendar.MINUTE);
            // Week: Now line/dot ONLY in today's column, never
            // drawn across all seven days.
            int todayCol=-1;
            if(weekStart!=null) for(int i=0;i<7;i++){
                Calendar wd=(Calendar)weekStart.clone();
                wd.add(Calendar.DAY_OF_YEAR,i);
                if(isToday(wd)){ todayCol=i; break; }
            }
            int colW2=avail/7;
            View line=new View(this); line.setBackgroundColor(CORAL); // v4.79 Now line
            FrameLayout.LayoutParams fl=new FrameLayout.LayoutParams(
                todayCol>=0?colW2:ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1,dp(1.5f)));
            fl.leftMargin=dp(labelW)+(todayCol>=0?todayCol*colW2:0);
            if(todayCol<0) fl.rightMargin=dp(12);
            fl.topMargin=dp(8+mins*hourH/60f);
            grid.addView(line,fl);
            View dot=new View(this); // v4.84 Now dot unclipped oval, right of hour labels
            GradientDrawable nd=new GradientDrawable();
            nd.setShape(GradientDrawable.OVAL); nd.setColor(CORAL);
            dot.setBackground(nd);
            FrameLayout.LayoutParams dl=new FrameLayout.LayoutParams(dp(8),dp(8));
            dl.leftMargin=dp(labelW)+(todayCol>=0?todayCol*colW2:0)-dp(4);
            dl.topMargin=dp(8+mins*hourH/60f)-dp(4);
            grid.addView(dot,dl);
        }
        return grid;
    }

    // ---------- sheets ----------
    interface SheetPick{ void pick(int i); }
    Dialog sheetDialog(View content,boolean full){
        Dialog d=new FocusDialog();
        d.setCanceledOnTouchOutside(true);
        if(!full){
            // v4.94 landscape: sheet taller than viewport
            // scrolls instead of clipping its top away.
            ScrollView ssv=new ScrollView(this);
            ssv.setVerticalScrollBarEnabled(false);
            ssv.addView(content);
            content=ssv;
        }
        d.setContentView(content);
        if(!full) wireDragHandle(content,d);
        Window w=d.getWindow();
        if(w!=null){
            w.setSoftInputMode(android.view.WindowManager
                .LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                Color.TRANSPARENT));
            if(full) w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
            else{
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.BOTTOM);
            }
        }
        return d;
    }
    // Drag handle is functional: drag the sheet down past
    // 80dp to dismiss, otherwise it springs back. (It was
    // decorative before, which read as a broken control.)
    void wireDragHandle(View root,final Dialog d){
        View handle=null;
        java.util.ArrayDeque<View> stack=new java.util.ArrayDeque<>();
        stack.push(root);
        while(!stack.isEmpty()){
            View v=stack.pop();
            if("dragHandle".equals(v.getTag())){ handle=v; break; }
            if(v instanceof ViewGroup){
                ViewGroup g=(ViewGroup)v;
                for(int i=0;i<g.getChildCount();i++) stack.push(g.getChildAt(i));
            }
        }
        if(handle==null) return;
        final View sheet=root instanceof ScrollView
            ?((ScrollView)root).getChildAt(0):root;
        if(sheet==null) return;
        expandTouch(handle); // invisible 48dp grab, visual unchanged
        handle.setOnTouchListener(new View.OnTouchListener(){
            float downY=0;
            public boolean onTouch(View v,MotionEvent e){
                int act=e.getActionMasked();
                if(act==MotionEvent.ACTION_DOWN){
                    downY=e.getRawY();
                    if(v.getParent()!=null) v.getParent()
                        .requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if(act==MotionEvent.ACTION_MOVE){
                    float dy=Math.max(0,e.getRawY()-downY);
                    sheet.setTranslationY(dy);
                    return true;
                }
                if(act==MotionEvent.ACTION_UP
                        ||act==MotionEvent.ACTION_CANCEL){
                    float dy=sheet.getTranslationY();
                    if(dy>dp(80)&&act==MotionEvent.ACTION_UP){
                        sheet.setTranslationY(0); d.dismiss();
                    }else sheet.animate().translationY(0)
                        .setDuration(180).start();
                    return true;
                }
                return false;
            }});
    }
    LinearLayout sheetBox(String title){
        LinearLayout box=col();
        GradientDrawable g=new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF0A0A0A,0xFF0A0A0A});
        g.setCornerRadii(new float[]{dp(24),dp(24),dp(24),dp(24),0,0,0,0});
        g.setStroke(Math.max(1,dp(1)),Color.argb(56,255,255,255));
        box.setBackground(g);
        box.setPadding(dp(20),dp(12),dp(20),dp(24));
        View handle=new View(this); // v4.81 drag handle 36x4 #3A3A3A
        GradientDrawable hg=new GradientDrawable();
        hg.setColor(0xFF3A3A3A); hg.setCornerRadius(dp(2));
        handle.setBackground(hg);
        handle.setTag("dragHandle");
        handle.setContentDescription("Drag down to close");
        LinearLayout.LayoutParams hlp=new LinearLayout.LayoutParams(dp(36),dp(4));
        hlp.gravity=Gravity.CENTER_HORIZONTAL; hlp.bottomMargin=dp(12);
        box.addView(handle,hlp);
        if(title!=null){
            TextView t=tv(title,16,WHITE,3); t.setPadding(0,0,0,dp(12));
            box.addView(t);
        }
        return box;
    }
    void bottomSheet(String title,String[] options,final SheetPick pick){
        bottomSheetSel(title,options,-1,pick); }
    void bottomSheetSel(String title,String[] options,int selectedIdx,final SheetPick pick){
        LinearLayout box=sheetBox(title);
        final Dialog d=sheetDialog(box,false);
        for(int i=0;i<options.length;i++){
            final int idx=i;
            TextView o=tv(options[i]+(i==selectedIdx?"   \u2713":""),15,
                i==selectedIdx?0xFFF2F2F2:0xFFBDBDBD,i==selectedIdx?3:2); // v4.81 selected check
            o.setPadding(dp(4),dp(14),dp(4),dp(14));
            o.setGravity(Gravity.CENTER_VERTICAL);
            o.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ d.dismiss(); pick.pick(idx); }});
            box.addView(o);
            if(i<options.length-1){
                View div=new View(this); div.setBackgroundColor(BORDER2);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,Math.max(1,dp(1))));
                box.addView(div);
            }
        }
        d.show();
    }
    void confirmSheet(String title,String bodyText,String action,
            final Runnable run){
        LinearLayout box=sheetBox(title);
        box.addView(tv(bodyText,13,SECOND,1));
        LinearLayout r=row(); topMargin(r,18);
        TextView cancel=tv("Cancel",14,SECOND,2); cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0,dp(12),0,dp(12));
        cancel.setBackground(bg(SHEET,BORDER,16));
        TextView act=tv(action,14,CORAL,3); act.setGravity(Gravity.CENTER);
        act.setPadding(0,dp(12),0,dp(12));
        act.setBackground(bg(SHEET,CORAL,16));
        final Dialog d=sheetDialog(box,false);
        cancel.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ d.dismiss(); }});
        act.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ d.dismiss(); run.run(); }});
        addW(r,cancel,1,0); addW(r,act,1,10);
        box.addView(r); d.show();
    }
    TextView snackView=null;
    final android.os.Handler snackHandler=
        new android.os.Handler(android.os.Looper.getMainLooper());
    Runnable snackHide=null;
    void snack(String s){
        try{
            ViewGroup decor=(ViewGroup)getWindow().getDecorView();
            if(snackView==null||snackView.getParent()!=decor){
                snackView=tv("",13,WHITE,2);
                snackView.setGravity(Gravity.CENTER);
                snackView.setPadding(dp(16),dp(10),dp(16),dp(10));
                snackView.setBackground(bg(SHEET,BORDER,16));
                FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
                lp.bottomMargin=dp(36); lp.leftMargin=dp(24);
                lp.rightMargin=dp(24);
                decor.addView(snackView,lp);
            }
            snackView.setText(s);
            snackView.setVisibility(View.VISIBLE);
            snackView.setAlpha(0f);
            snackView.animate().alpha(1f).setDuration(160).start();
            if(snackHide!=null) snackHandler.removeCallbacks(snackHide);
            snackHide=new Runnable(){ public void run(){
                if(snackView!=null) snackView.animate().alpha(0f)
                    .setDuration(200).withEndAction(new Runnable(){
                        public void run(){
                            if(snackView!=null)
                                snackView.setVisibility(View.GONE);
                        }}).start();
            }};
            snackHandler.postDelayed(snackHide,2400);
        }catch(Exception e){
            Toast.makeText(this,s,Toast.LENGTH_SHORT).show();
        }
    }
    // v4.57 clear premium toggle: knob left = off (dark track,
    // grey knob), knob right = on (soft silver track, white knob,
    // normal glow -- never blazing white)
    class ToggleView extends View{
        final boolean[] state; final Runnable changed;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        ToggleView(boolean[] state,Runnable changed){
            super(CalendarActivity.this);
            this.state=state; this.changed=changed;
            setLayoutParams(new LinearLayout.LayoutParams(dp(54),dp(48))); // v4.78 >=48dp touch
            setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    ToggleView.this.state[0]=!ToggleView.this.state[0];
                    setContentDescription(ToggleView.this.state[0]?"On":"Off");
                    invalidate();
                    if(ToggleView.this.changed!=null)
                        ToggleView.this.changed.run(); }});
        }
        protected void onDraw(Canvas c){
            float w=getWidth(), h=dp(32), r=h/2f; float ty=(getHeight()-h)/2f; c.save(); c.translate(0,ty);
            paint.reset(); paint.setAntiAlias(true);
            // v4.66 clearer toggle: off = dark track, visible rim,
            // grey knob left; on = bright silver track, white knob
            // right with dark rim. State readable at a glance,
            // normal premium glow, never blazing.
            paint.setShader(null); // v4.81 flat matte toggle
            paint.setColor(state[0]?0xFFEDEDED:0xFF1A1A1A);
            c.drawRoundRect(new RectF(0,0,w,h),r,r,paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1,dp(1)));
            paint.setColor(state[0]?0xFFEDEDED:0xFF2E2E2E);
            c.drawRoundRect(new RectF(0.5f,0.5f,w-0.5f,h-0.5f),r,r,paint);
            float kr=r-dp(3), kx=state[0]?w-r:r;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(state[0]?0xFF0A0A0A:0xFF8A8A8A); // v4.81 matte thumb
            c.drawCircle(kx,r,kr,paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1,dp(1)));
            paint.setColor(state[0]?Color.argb(90,0,0,0)
                :Color.argb(70,255,255,255));
            c.drawCircle(kx,r,kr-0.5f,paint);
            c.restore();
        }
    }
    View toggle(final boolean[] state,final Runnable changed){
        return new ToggleView(state,changed);
    }
    LinearLayout formRow(String label,View right){
        LinearLayout r=row(); r.setPadding(dp(16),dp(13),dp(16),dp(13));
        r.addView(tv(label,14,WHITE,2),new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        if(right!=null) r.addView(right);
        return r;
    }
    void divider(LinearLayout card){
        View div=new View(this); div.setBackgroundColor(BORDER2);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,Math.max(1,dp(1)));
        lp.leftMargin=dp(16); div.setLayoutParams(lp); card.addView(div);
    }
    EditText input(String hint,String value,boolean multi){
        EditText e=new EditText(this);
        e.setHint(hint); e.setText(value==null?"":value);
        e.setTextColor(WHITE); e.setHintTextColor(DIM);
        e.setTextSize(15); e.setBackground(null);
        e.setPadding(dp(16),dp(13),dp(16),dp(13));
        if(multi){ e.setMinLines(2); e.setGravity(Gravity.TOP); }
        else e.setSingleLine(true);
        return e;
    }

    // ---------- search ----------
    // v4.68 Search is a separate full page (back + title,
    // same page system as Settings/Test), not a sheet.
    void searchSheet(){
        LinearLayout box=col(); box.setBackgroundColor(BLACK);
        applyTopInset(box,16,16);
        final Dialog[] dlg=new Dialog[1];
        LinearLayout head=row();
        head.addView(circleBtn("\u2039",new View.OnClickListener(){
            public void onClick(View v){
                if(dlg[0]!=null) dlg[0].dismiss(); }}));
        TextView ht=tv("Search",17,WHITE,3);
        ht.setGravity(Gravity.CENTER);
        head.addView(ht,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        View sp=new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        head.addView(sp);
        box.addView(head);
        final EditText q=input("Search events and holidays","",false);
        // glass search bar, same system as Instaweather search page
        GradientDrawable glass=flatBg(22); // v4.79 flat AMOLED search bar
        q.setBackground(glass);
        LinearLayout qrow=row();
        qrow.addView(q,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView clear=tv("\u00d7",20,SECOND,2); clear.setGravity(Gravity.CENTER);
        clear.setPadding(dp(12),dp(8),dp(4),dp(8));
        clear.setMinWidth(dp(48)); clear.setMinHeight(dp(48)); // v4.78 touch
        clear.setVisibility(View.GONE); // v4.79 hidden x when empty
        qrow.addView(clear); topMargin(qrow,14); box.addView(qrow);
        final int[] filter={0}; // 0 all 1 events 2 holidays
        LinearLayout chips=row(); topMargin(chips,12);
        final TextView[] chipViews=new TextView[3];
        String[] chipNames={"All","Events","Holidays"};
        final LinearLayout results=col();
        final Runnable[] runSearch=new Runnable[1];
        for(int i=0;i<3;i++){
            final int idx=i;
            chipViews[i]=tv(chipNames[i],12,SECOND,2);
            chipViews[i].setGravity(Gravity.CENTER);
            chipViews[i].setPadding(0,dp(8),0,dp(8));
            chipViews[i].setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    filter[0]=idx; runSearch[0].run(); }});
            addW(chips,chipViews[i],1,i>0?8:0); expandTouch(chipViews[i]);
        }
        box.addView(chips);
        ScrollView sv=new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(results);
        LinearLayout.LayoutParams svLp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,0,1);
        svLp.topMargin=dp(10); sv.setLayoutParams(svLp);
        box.addView(sv);
        final Dialog d=sheetDialog(box,true); dlg[0]=d;
        clear.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ q.setText(""); }});
        runSearch[0]=new Runnable(){ public void run(){
            for(int i=0;i<3;i++){
                boolean a=filter[0]==i;
                chipViews[i].setTextColor(a?WHITE:SECOND);
                chipViews[i].setBackground(bg(a?PILL:SHEET,a?WHITE:BORDER,16));
            }
            results.removeAllViews();
            String s=q.getText().toString().trim().toLowerCase(Locale.ENGLISH);
            clear.setVisibility(s.length()>0?View.VISIBLE:View.GONE);
            // v4.79 upcoming-first when empty; past findable on query
            final java.util.List<Object[]> rows=new java.util.ArrayList<>();
            final long today0=BdCalendar.strip(Calendar.getInstance()).getTimeInMillis();
            // events
            if(filter[0]!=2){
                JSONArray a=BdCalendar.events(CalendarActivity.this);
                for(int i=0;i<a.length();i++){
                    final JSONObject e=a.optJSONObject(i); if(e==null) continue;
                    if(s.length()>0
                            &&!e.optString("title").toLowerCase(Locale.ENGLISH).contains(s)
                            &&!e.optString("location").toLowerCase(Locale.ENGLISH).contains(s)
                            &&!e.optString("note").toLowerCase(Locale.ENGLISH).contains(s))
                        continue;
                    // repeating: show/sort/jump to next occurrence
                    final Calendar day=Calendar.getInstance();
                    long occ=BdCalendar.nextStart(e,today0-1);
                    // v4.97 civil fallback: no tz day shift
                    if(occ>0) day.setTimeInMillis(occ);
                    else day.setTimeInMillis(BdCalendar.civilCalendar(
                        BdCalendar.eventDateKey(e)).getTimeInMillis());
                    rows.add(new Object[]{day.getTimeInMillis(),searchRow(e.optString("title","Event"),
                        day,false,"Event",new View.OnClickListener(){
                            public void onClick(View v){
                                d.dismiss(); selected=(Calendar)day.clone();
                                cursor=(Calendar)day.clone(); mode=3; render(); }})}); // v4.78 search tap = exact date Day view
                }
            }
            // holidays 2026-2027
            if(filter[0]!=1){
                TreeMap<String,String> all=BdCalendar.allHolidays(CalendarActivity.this);
                for(Map.Entry<String,String> en:all.entrySet()){
                    if(s.length()>0&&!holName(en.getValue())
                            .toLowerCase(Locale.ENGLISH).contains(s)) continue;
                    final Calendar day=Calendar.getInstance();
                    try{ day.setTime(new SimpleDateFormat("yyyy-MM-dd",
                        Locale.ENGLISH).parse(en.getKey())); }
                    catch(Exception ex){ continue; }
                    rows.add(new Object[]{day.getTimeInMillis(),searchRow(holName(en.getValue()),
                        day,true,BdCalendar.holidayType(en.getKey(),en.getValue()),new View.OnClickListener(){
                            public void onClick(View v){
                                d.dismiss(); selected=(Calendar)day.clone();
                                cursor=(Calendar)day.clone(); mode=3; render(); }})}); // v4.78 search tap = exact date Day view
                }
            }
            java.util.Collections.sort(rows,new java.util.Comparator<Object[]>(){
                public int compare(Object[] a,Object[] b){
                    return Long.compare((Long)a[0],(Long)b[0]); }});
            for(Object[] r:rows){
                if(s.length()==0&&(Long)r[0]<today0) continue;
                results.addView((View)r[1]);
            }
            if(results.getChildCount()==0)
                results.addView(tv("No matches",13,SECOND,1));
        }};
        final android.os.Handler searchDebounce=
            new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable[] pendingSearch=new Runnable[1];
        q.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence c,int a,int b,int n){}
            public void onTextChanged(CharSequence c,int a,int b,int n){
                // Debounce: rebuilding every result row per
                // keystroke janked; 180ms after typing stops.
                if(pendingSearch[0]!=null)
                    searchDebounce.removeCallbacks(pendingSearch[0]);
                pendingSearch[0]=new Runnable(){ public void run(){
                    runSearch[0].run(); }};
                searchDebounce.postDelayed(pendingSearch[0],180);
            }
            public void afterTextChanged(Editable e){}
        });
        runSearch[0].run();
        // v4.68 separate Search page opens smooth exactly
        // like homepage plus tap (showPanel): fade in +
        // slide from -10dp, 220ms decelerate -- not
        // fast/laggy. Keyboard after 180ms, same as
        // homepage search.
        box.setAlpha(0f); box.setTranslationY(-dp(10));
        d.show();
        box.animate().cancel();
        box.animate().alpha(1f).translationY(0).setDuration(220)
            .setInterpolator(
                new android.view.animation.DecelerateInterpolator())
            .start();
        q.requestFocus();
        q.postDelayed(new Runnable(){ public void run(){
            try{
                android.view.inputmethod.InputMethodManager imm=
                    (android.view.inputmethod.InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
                if(imm!=null) imm.showSoftInput(q,
                    android.view.inputmethod.InputMethodManager
                        .SHOW_IMPLICIT);
            }catch(Exception e){}
        }},180);
    }
    View searchRow(String title,Calendar day,boolean holiday,
            String badge,View.OnClickListener cl){
        LinearLayout r=row(); r.setPadding(dp(4),dp(11),dp(4),dp(11));
        View bar=new View(this);
        bar.setBackgroundColor(holiday?CORAL:WHITE); // Regional badge keeps its label; bar coral like Month/agenda/Day/Week
        bar.setLayoutParams(new LinearLayout.LayoutParams(dp(3),dp(36)));
        r.addView(bar);
        LinearLayout c=col(); c.setPadding(dp(12),0,0,0);
        TextView t=tv(title,14,WHITE,2);
        t.setEllipsize(TextUtils.TruncateAt.END); t.setSingleLine(true);
        c.addView(t);
        c.addView(tv(fmt(day,"d MMM yyyy")+"  ·  "+BdCalendar.banglaLabel(day),
            11,SECOND,1));
        r.addView(c,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        // v4.78 compact muted type badge, right-aligned
        TextView bd=tv(badge,10,0xFF949494,2);
        bd.setPadding(dp(8),dp(3),dp(8),dp(3));
        bd.setBackground(bg(0xFF0A0A0A,BORDER,10));
        r.addView(bd);
        r.setOnClickListener(cl);
        return r;
    }

    // ---------- overflow ----------
    // v4.66 menu row exact homepage system: 42dp row, 15sp
    // medium label, chevron, hairline divider between rows.
    LinearLayout menuRowHome(String text,View.OnClickListener click){
        LinearLayout r=row(); r.setPadding(dp(4),0,dp(4),0);
        r.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(42)));
        TextView t=tv(text,15,WHITE,2);
        r.addView(t,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        // v4.81 leading icon, no chevron
        r.setOnClickListener(click);
        android.util.TypedValue ripple=new android.util.TypedValue();
        if(getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground,ripple,true))
            r.setBackgroundResource(ripple.resourceId);
        expandTouch(r); // 42dp visual row, 48dp hit, visual unchanged
        return r;
    }
    View menuDividerHome(){
        View d=new View(this);
        d.setBackgroundColor(Color.argb(28,255,255,255));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,Math.max(1,dp(1)/2));
        lp.leftMargin=dp(4); d.setLayoutParams(lp);
        return d;
    }
    void overflowSheet(){
        // v4.66 same size/system as homepage four-dot menu:
        // 140dp wide, panel padding 12/7/12/8, card gradient
        // 171717>0D0D0D radius 20 hairline, top-right below the
        // bar, outside tap dismisses. Only Settings + Search
        // here; extra options live in Calendar Settings.
        LinearLayout box=col();
        GradientDrawable g=flatBg(20); // v4.79 flat AMOLED menu
        box.setBackground(g);
        box.setPadding(dp(12),dp(7),dp(12),dp(8));
        final Dialog d=new FocusDialog();
        d.setCanceledOnTouchOutside(true);
        d.setContentView(box);
        Window mw=d.getWindow();
        if(mw!=null){
            mw.setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(
                    Color.TRANSPARENT));
            mw.setLayout(dp(140),ViewGroup.LayoutParams.WRAP_CONTENT);
            mw.setGravity(Gravity.TOP|Gravity.END);
            WindowManager.LayoutParams lp=mw.getAttributes();
            lp.x=dp(14); lp.y=dp(124); // v4.86 menu offset +18dp below dots like homepage, trigger dots fully visible
            lp.dimAmount=0.18f; // v4.85 subtle dim only, calendar visible behind (was inside // comment)
            mw.setAttributes(lp);
            mw.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        box.addView(menuRowHome("\u2315  Search",new View.OnClickListener(){
            public void onClick(View v){ d.dismiss(); searchSheet(); }}));
        box.addView(menuDividerHome());
        box.addView(menuRowHome("\u2699  Settings",new View.OnClickListener(){
            public void onClick(View v){ d.dismiss(); settingsSheet(); }}));
        d.show();
    }
    // Calendar Settings page: extra options live here.
    LinearLayout settingsRow(String title,View right,
            View.OnClickListener click){
        LinearLayout r=row(); r.setPadding(dp(16),0,dp(16),0);
        r.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,dp(62)));
        LinearLayout tc=col(); String[] tp=title.split("\n",2);
        tc.addView(tv(tp[0],14,WHITE,2));
        if(tp.length>1) tc.addView(tv(tp[1],11,0xFF949494,1)); // v4.81 subtitle
        r.addView(tc,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        if(right!=null) r.addView(right);
        if(click!=null) r.setOnClickListener(click);
        return r;
    }
    Dialog pageSheet(String title,LinearLayout bodyBox){
        LinearLayout root=col(); root.setBackgroundColor(BLACK);
        applyTopInset(root,16,16);
        LinearLayout head=row();
        final Dialog[] dlg=new Dialog[1];
        TextView back=circleBtn("\u2039",new View.OnClickListener(){
            public void onClick(View v){ if(dlg[0]!=null) dlg[0].dismiss(); }});
        head.addView(back);
        TextView ht=tv(title,17,WHITE,3); ht.setGravity(Gravity.CENTER);
        head.addView(ht,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        View sp=new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        head.addView(sp);
        root.addView(head);
        ScrollView sv=new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(bodyBox);
        LinearLayout.LayoutParams svLp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,0,1);
        svLp.topMargin=dp(14); sv.setLayoutParams(svLp);
        root.addView(sv);
        dlg[0]=sheetDialog(root,true);
        return dlg[0];
    }
    void settingsSheet(){
        LinearLayout card=col(); card.setBackground(bg(CARD,BORDER2,18));
        final Dialog[] dlg=new Dialog[1];
        card.addView(settingsRow("Sync now\nUpdate holidays & events",tv("\u203a",18,SECOND,1),
            new View.OnClickListener(){
            public void onClick(View v){ snack("Syncing");
                BdCalendar.syncAsyncResult(CalendarActivity.this,
                    new BdCalendar.SyncDone(){
                    public void done(final boolean ok){
                        runOnUiThread(new Runnable(){
                        public void run(){ if(!isFinishing()){
                            snack(ok?"Sync done":"Sync failed");
                            if(ok) render(); } }}); }});
            }}));
        divider(card);
        card.addView(settingsRow("Backup\nCopy events backup",tv("\u203a",18,SECOND,1),
            new View.OnClickListener(){
            public void onClick(View v){ backup(); }}));
        divider(card);
        card.addView(settingsRow("Restore\nImport events from backup",tv("\u203a",18,SECOND,1),
            new View.OnClickListener(){
            public void onClick(View v){ restoreSheet(); }}));
        divider(card);
        final boolean[] holNotify={getSharedPreferences(BdCalendar.PREFS,
            MODE_PRIVATE).getBoolean("holidayNotify",true)};
        card.addView(settingsRow("Holiday notifications\nAlert on public holidays",
            toggle(holNotify,new Runnable(){ public void run(){
            getSharedPreferences(BdCalendar.PREFS,MODE_PRIVATE).edit()
                .putBoolean("holidayNotify",holNotify[0]).apply(); }}),null));
        divider(card);
        card.addView(settingsRow("Test alarm\nVerify reminder alert sound (10 sec)",tv("\u203a",18,SECOND,1),
            new View.OnClickListener(){
            public void onClick(View v){ testSheet(); }}));
        LinearLayout wrap=col(); wrap.addView(card); // v4.89 footer removed
        dlg[0]=pageSheet("Settings",wrap);
        dlg[0].show();
    }
    // Settings > Test page: test options live here only.
    void testSheet(){
        LinearLayout card=col(); card.setBackground(bg(CARD,BORDER2,18));
        card.addView(settingsRow("Test normal reminder (10 sec)",
            tv("\u203a",18,SECOND,1),new View.OnClickListener(){
                public void onClick(View v){
                    BdCalendar.testReminder(CalendarActivity.this,false);
                    snack("Test reminder in 10 seconds"); }}));
        divider(card);
        card.addView(settingsRow("Test Important alarm (10 sec)",
            tv("\u203a",18,SECOND,1),new View.OnClickListener(){
                public void onClick(View v){
                    BdCalendar.testReminder(CalendarActivity.this,true);
                    snack("Test Important alarm in 10 seconds"); }}));
        pageSheet("Test",card).show();
    }
    void backup(){
        // Quarantined store reads as empty/partial: a backup
        // now would overwrite a good backup with nothing.
        if(BdCalendar.eventsQuarantined(this)){
            snack("Calendar data is quarantined - backup refused");
            return;
        }
        try{
            android.content.ClipboardManager cm=
                (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(cm==null) throw new Exception("no clipboard");
            JSONObject env=new JSONObject();
            env.put("app","Instaweather Calendar");
            env.put("version",1);
            env.put("exportedAt",System.currentTimeMillis());
            env.put("events",BdCalendar.events(this));
            env.put("tombstones",BdCalendar.tombstones(this)); // v4.92
            cm.setPrimaryClip(ClipData.newPlainText(
                "Instaweather calendar",env.toString()));
            snack("Calendar backup copied");
        }catch(Exception e){ snack("Backup failed"); }
    }
    // Strict restore schema: envelope (or legacy raw array),
    // typed/ranged fields; duplicate/missing ids reassigned,
    // alarm codes dropped for fresh local assignment.
    JSONArray restoreTombstones=null; // v4.92 from backup envelope
    JSONArray validateRestore(String text) throws Exception{
        String t=text==null?"":text.trim();
        JSONArray a;
        if(t.startsWith("{")){
            JSONObject env=new JSONObject(t);
            if(env.has("app")&&!"Instaweather Calendar".equals(
                    env.optString("app"))) throw new Exception("bad app");
            if(env.has("version")&&env.optInt("version",-1)!=1)
                throw new Exception("bad version");
            a=env.optJSONArray("events");
            if(a==null) throw new Exception("no events");
            restoreTombstones=env.optJSONArray("tombstones");
        } else { a=new JSONArray(t); restoreTombstones=null; }
        if(a.length()>5000) throw new Exception("too many");
        JSONArray out=new JSONArray();
        java.util.HashSet<Long> ids=new java.util.HashSet<>();
        for(int i=0;i<a.length();i++){
            JSONObject e=a.optJSONObject(i);
            if(e==null) throw new Exception("bad event");
            if(!(e.opt("title") instanceof String)) throw new Exception("title");
            String title=e.optString("title").trim();
            if(title.length()==0||title.length()>300)
                throw new Exception("title");
            if(!(e.opt("date") instanceof Number)) throw new Exception("date");
            long date=e.optLong("date");
            if(date<=0||date>4102444800000L) throw new Exception("date");
            String[] numFields={"startMin","endMin","reminderMin",
                "repeat","birthYear","modifiedAt","createdAt"};
            for(String f:numFields)
                if(e.has(f)&&!(e.opt(f) instanceof Number))
                    throw new Exception(f);
            int startMin=e.optInt("startMin",540);
            int endMin=e.optInt("endMin",600);
            int reminder=e.optInt("reminderMin",-1);
            int repeat=e.optInt("repeat",0);
            int birthYear=e.optInt("birthYear",0);
            if(startMin<0||startMin>1439||endMin<0||endMin>1440
                    ||(!(e.optBoolean("allDay")||e.optBoolean("importantDay"))&&endMin<=startMin)
                    ||reminder<-1||reminder>10080
                    ||repeat<0||repeat>4
                    ||(birthYear!=0&&(birthYear<1900||birthYear>2100)))
                throw new Exception("range");
            String[] boolFields={"allDay","important","importantDay"};
            for(String f:boolFields)
                if(e.has(f)&&!(e.opt(f) instanceof Boolean))
                    throw new Exception(f);
            String[] tzFields={"dateKey","tz"};
            for(String f:tzFields)
                if(e.has(f)&&!(e.opt(f) instanceof String))
                    throw new Exception(f);
            String[] strFields={"location","note"};
            for(String f:strFields){
                if(e.has(f)&&!(e.opt(f) instanceof String))
                    throw new Exception(f);
                if(e.optString(f).length()>2000) throw new Exception(f);
            }
            JSONObject n=new JSONObject(e.toString());
            n.remove("alarmCode");
            n.put("title",title);
            boolean impDay=e.optBoolean("importantDay");
            boolean allDay=e.optBoolean("allDay")||impDay;
            n.put("allDay",allDay);
            n.put("important",e.optBoolean("important")||impDay);
            n.put("importantDay",impDay);
            n.put("startMin",allDay?540:startMin);
            n.put("endMin",allDay?600:endMin);
            n.put("reminderMin",reminder);
            n.put("repeat",repeat);
            n.put("birthYear",birthYear);
            if(!n.has("location")) n.put("location","");
            if(!n.has("note")) n.put("note","");
            // v4.97 legacy backup gains dateKey/tz (Dhaka);
            // invalid values repaired, never trusted.
            if(!BdCalendar.validDateKey(n.optString("dateKey","")))
                n.remove("dateKey");
            if(!BdCalendar.validTz(n.optString("tz","")))
                n.remove("tz");
            BdCalendar.migrateEvent(n);
            long id=(e.opt("id") instanceof Number)?e.optLong("id"):0;
            if(id<=0||ids.contains(id)) id=BdCalendar.newEventId(out);
            // newEventId checks out-so-far; also avoid future raw ids
            while(ids.contains(id)) id++;
            n.put("id",id); ids.add(id);
            out.put(n);
        }
        return out;
    }
    void restoreSheet(){
        LinearLayout box=sheetBox("Restore calendar");
        final EditText q=input("Paste calendar backup","",true);
        q.setMinLines(3); q.setBackground(bg(PILL,BORDER,16));
        box.addView(q);
        LinearLayout r=row(); topMargin(r,16);
        TextView cancel=tv("Cancel",14,SECOND,2); cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0,dp(12),0,dp(12));
        cancel.setBackground(bg(SHEET,BORDER,16));
        TextView act=tv("Restore",14,WHITE,3); act.setGravity(Gravity.CENTER);
        act.setPadding(0,dp(12),0,dp(12));
        act.setBackground(bg(PILL,WHITE,16));
        final Dialog d=sheetDialog(box,false);
        cancel.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ d.dismiss(); }});
        act.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                final JSONArray a;
                try{ a=validateRestore(q.getText().toString()); }
                catch(Exception e){ snack("Backup text is not valid"); return; }
                final int current=BdCalendar.events(
                    CalendarActivity.this).length();
                confirmSheet("Restore calendar?",
                    "Replace "+current+" current events with "
                        +a.length()+" restored events?",
                    "Restore",new Runnable(){ public void run(){
                        JSONArray old=BdCalendar.events(
                            CalendarActivity.this);
                        for(int i=0;i<old.length();i++){
                            JSONObject oe=old.optJSONObject(i);
                            if(oe!=null) BdCalendar.cancelReminder(
                                CalendarActivity.this,oe);
                        }
                        // v4.92 explicit restore wins over a
                        // tombstone; backup tombstones merge in so
                        // events deleted before the backup stay gone
                        long restoreNow=System.currentTimeMillis();
                        for(int i=0;i<a.length();i++){
                            JSONObject re=a.optJSONObject(i);
                            if(re!=null) try{ re.put("modifiedAt",restoreNow); }
                                catch(Exception ignored){}
                        }
                        BdCalendar.saveEvents(CalendarActivity.this,a);
                        if(restoreTombstones!=null){
                            java.util.HashMap<Long,Long> tm=
                                BdCalendar.tombstoneMap(
                                    BdCalendar.tombstones(CalendarActivity.this));
                            java.util.HashSet<Long> alive=new java.util.HashSet<>();
                            for(int i=0;i<a.length();i++){
                                JSONObject re=a.optJSONObject(i);
                                if(re!=null) alive.add(re.optLong("id"));
                            }
                            for(java.util.Map.Entry<Long,Long> en:
                                    BdCalendar.tombstoneMap(restoreTombstones).entrySet())
                                if(!alive.contains(en.getKey())
                                        &&(!tm.containsKey(en.getKey())
                                            ||en.getValue()>tm.get(en.getKey())))
                                    tm.put(en.getKey(),en.getValue());
                            getSharedPreferences(BdCalendar.PREFS,MODE_PRIVATE)
                                .edit().putString("eventTombstones",
                                    BdCalendar.tombstoneArray(tm).toString())
                                .commit();
                            BdCalendar.syncAsync(CalendarActivity.this,null);
                        }
                        BdCalendar.clearQuarantine(CalendarActivity.this);
                        d.dismiss();
                        snack("Restored "+a.length()+" events");
                        render();
                    }});
            }});
        addW(r,cancel,1,0); addW(r,act,1,10);
        box.addView(r); d.show();
    }

    // v4.69 cross/tick glyph box exact 15.84dp visual
    // (18dp - 12%), cross = tick same size. v4.67 cross
    // normal, tick as
    // reference, no circle/blur behind either -- plain
    // glyph on black like homepage plus/4-dot. Touch 40dp.
    class GlyphView extends View{
        final boolean tick; int color=WHITE;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        GlyphView(boolean tick){ super(CalendarActivity.this);
            this.tick=tick; }
        protected void onDraw(Canvas c){
            float w=getWidth(), h=getHeight();
            float box=15.84f*getResources().getDisplayMetrics().density; // exact 15.84dp = 18dp -12%
            float x0=(w-box)/2f, y0=(h-box)/2f;
            paint.reset(); paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(box*(tick?0.17f:0.11f)); // v4.70 bold a bit less
            paint.setColor(color); Path p=new Path();
            if(tick){
                p.moveTo(x0+box*0.06f,y0+box*0.54f);
                p.lineTo(x0+box*0.38f,y0+box*0.86f);
                p.lineTo(x0+box*0.94f,y0+box*0.14f);
            }else{
                p.moveTo(x0+box*0.14f,y0+box*0.14f);
                p.lineTo(x0+box*0.86f,y0+box*0.86f);
                p.moveTo(x0+box*0.86f,y0+box*0.14f);
                p.lineTo(x0+box*0.14f,y0+box*0.86f);
            }
            c.drawPath(p,paint);
        }
    }
    View circleGlyph(boolean tick,String desc){
        FrameLayout f=new FrameLayout(this);
        // v4.67 no back blur/circle: plain glyph, only the
        // homepage-style borderless ripple on tap
        android.util.TypedValue rip=new android.util.TypedValue();
        if(getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,rip,true))
            f.setBackgroundResource(rip.resourceId);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));
        f.setContentDescription(desc);
        f.addView(new GlyphView(tick),new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT));
        return f;
    }

    // ---------- New / Edit event sheet ----------
    void editSheet(final JSONObject existing,Calendar day0,int startMin0){
        final Calendar day=Calendar.getInstance();
        final int[] startMin={startMin0>=0?startMin0:9*60};
        final int[] endMin={startMin[0]+60};
        final int[] reminder={10};
        final int[] repeat={0};
        final boolean[] allDay={false};
        final boolean[] important={false};
        final boolean[] impDay={false};
        if(existing!=null){
            // v4.97 civil date: edit shows the stored day in
            // any phone timezone, never shifted.
            day.setTimeInMillis(BdCalendar.civilCalendar(
                BdCalendar.eventDateKey(existing)).getTimeInMillis());
            startMin[0]=existing.optInt("startMin",540);
            endMin[0]=existing.optInt("endMin",startMin[0]+60);
            reminder[0]=Math.max(-1,Math.min(43200,
                existing.optInt("reminderMin",-1)));
            // repeat>4 (corrupt/future data) crashed repLabels[]
            repeat[0]=Math.max(0,Math.min(4,existing.optInt("repeat",0)));
            allDay[0]=existing.optBoolean("allDay");
            important[0]=existing.optBoolean("important");
            impDay[0]=existing.optBoolean("importantDay");
        } else day.setTimeInMillis(day0.getTimeInMillis());
        final String origTitle=existing!=null?existing.optString("title"):"";
        final String origLocation=existing!=null
            ?existing.optString("location"):"";
        final String origNote=existing!=null?existing.optString("note"):"";
        final String origBirth=existing!=null
            &&existing.optInt("birthYear",0)>0
            ?""+existing.optInt("birthYear"):"";
        final long origDayMillis=BdCalendar.strip(day).getTimeInMillis();
        final int origStart=(allDay[0]||impDay[0])?540:startMin[0];
        final int origEnd=(allDay[0]||impDay[0])?600:endMin[0];
        final int origReminder=reminder[0];
        final int origRepeat=repeat[0];
        final boolean origAllDay=allDay[0]||impDay[0];
        final boolean origImportant=important[0]||impDay[0];
        final boolean origImpDay=impDay[0];

        LinearLayout root=col(); root.setBackgroundColor(BLACK);
        applyTopInset(root,16,16);
        LinearLayout head=row();
        final Dialog[] dlg=new Dialog[1];
        final EditText title=input("Title",origTitle,false);
        final EditText location=input("Location (optional)",
            existing!=null?existing.optString("location"):"",false);
        final EditText note=input("Note (optional)",
            existing!=null?existing.optString("note"):"",true);
        final EditText birthYear=input("Start / birth year (optional)",
            existing!=null&&existing.optInt("birthYear",0)>0
                ?""+existing.optInt("birthYear"):"",false);
        birthYear.setInputType(InputType.TYPE_CLASS_NUMBER);
        final Runnable[] refresh=new Runnable[1];
        View close=circleGlyph(false,"Close");
        head.addView(close);
        final TextView ht=tv(existing==null?"New event":"Edit event",17,WHITE,3);
        ht.setGravity(Gravity.CENTER);
        head.addView(ht,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        final View save=circleGlyph(true,"Save");
        head.addView(save);
        root.addView(head);
        // Event | Important day segmented
        LinearLayout seg=row(); seg.setBackground(bg(CARD,BORDER,22));
        seg.setPadding(dp(4),dp(4),dp(4),dp(4));
        topMargin(seg,14);
        final TextView segEv=tv("Event",13,WHITE,2);
        segEv.setGravity(Gravity.CENTER); segEv.setPadding(0,dp(8),0,dp(8));
        final TextView segImp=tv("Important day",13,SECOND,2);
        segImp.setGravity(Gravity.CENTER); segImp.setPadding(0,dp(8),0,dp(8));
        addW(seg,segEv,1,0); addW(seg,segImp,1,4);
        expandTouch(segEv); expandTouch(segImp);
        root.addView(seg);

        ScrollView sv=new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout form=col(); sv.addView(form);
        LinearLayout.LayoutParams svLp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,0,1);
        svLp.topMargin=dp(14); sv.setLayoutParams(svLp);
        root.addView(sv);

        // Card 1 core
        LinearLayout card1=col(); card1.setBackground(bg(CARD,BORDER2,18));
        card1.addView(title); divider(card1);
        final LinearLayout locWrap=col(); locWrap.addView(location);
        card1.addView(locWrap);
        final LinearLayout allDayWrap=col(); divider(allDayWrap);
        final View allDayToggle=toggle(allDay,new Runnable(){
            public void run(){ refresh[0].run(); }});
        LinearLayout adRow=formRow("All day",allDayToggle);
        allDayWrap.addView(adRow); card1.addView(allDayWrap);
        final LinearLayout startWrap=col(); divider(startWrap);
        final TextView startVal=tv("",13,SECOND,2);
        LinearLayout startRow=formRow("Start",startVal);
        final TextView startLabel=(TextView)startRow.getChildAt(0);
        startWrap.addView(startRow); card1.addView(startWrap);
        final LinearLayout endWrap=col(); divider(endWrap);
        final TextView endVal=tv("",13,SECOND,2);
        LinearLayout endRow=formRow("End",endVal);
        endWrap.addView(endRow); card1.addView(endWrap);
        final LinearLayout birthWrap=col(); divider(birthWrap);
        birthWrap.addView(birthYear); card1.addView(birthWrap);
        form.addView(card1);

        // Card 2 alerts & schedule
        LinearLayout card2=col(); card2.setBackground(bg(CARD,BORDER2,18));
        topMargin(card2,12);
        final TextView remVal=tv("",13,SECOND,2);
        LinearLayout remRow=formRow("Reminders",remVal);
        card2.addView(remRow); divider(card2);
        LinearLayout impRow=row(); impRow.setPadding(dp(16),dp(13),dp(16),dp(13));
        LinearLayout impTitles=col();
        impTitles.addView(tv("Important",14,WHITE,2));
        final TextView impSub=tv("High-priority alarm / sound",11,
            important[0]?CORAL:0xFF949494,1); // v4.78 muted OFF, coral ON
        impTitles.addView(impSub);
        impRow.addView(impTitles,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        final View impToggle=toggle(important,new Runnable(){
            public void run(){ refresh[0].run(); }});
        impRow.addView(impToggle);
        card2.addView(impRow); divider(card2);
        final TextView repVal=tv("",13,SECOND,2);
        LinearLayout repRow=formRow("Repeat",repVal);
        card2.addView(repRow);
        form.addView(card2);

        // Card 3 note
        LinearLayout card3=col(); card3.setBackground(bg(CARD,BORDER2,18));
        topMargin(card3,12);
        card3.addView(note);
        form.addView(card3);
        if(existing!=null){
            TextView delBtn=tv("Delete event",14,CORAL,3);
            delBtn.setGravity(Gravity.CENTER);
            delBtn.setPadding(0,dp(14),0,dp(14));
            delBtn.setBackground(bg(CARD,CORAL,16));
            delBtn.setContentDescription("Delete this event");
            topMargin(delBtn,12);
            delBtn.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    confirmSheet("Delete this event?",
                        "This cannot be undone.","Delete",new Runnable(){
                        public void run(){
                            if(dlg[0]!=null) dlg[0].dismiss();
                            deleteEvent(existing); }});
                }});
            form.addView(delBtn);
        }

        final String[] remLabels={"None","At time","10 min before",
            "30 min before","1 hour before","1 day before"};
        final int[] remVals={-1,0,10,30,60,1440};
        final String[] repLabels={"None","Daily","Weekly","Monthly","Yearly"};
        refresh[0]=new Runnable(){ public void run(){
            if(impDay[0]){ allDay[0]=true; important[0]=true; }
            allDayToggle.invalidate(); impToggle.invalidate();
            impSub.setTextColor(important[0]?CORAL:0xFF949494);
            ht.setText(existing==null?(impDay[0]?"New important day":"New event"):"Edit event"); // v4.81
            startLabel.setText(impDay[0]?"Date":"Start");
            segEv.setTextColor(impDay[0]?SECOND:WHITE);
            segEv.setBackground(impDay[0]?null:bg(PILL,WHITE,18));
            segImp.setTextColor(impDay[0]?WHITE:SECOND);
            segImp.setBackground(impDay[0]?bg(PILL,WHITE,18):null);
            locWrap.setVisibility(impDay[0]?View.GONE:View.VISIBLE);
            allDayWrap.setVisibility(impDay[0]?View.GONE:View.VISIBLE);
            endWrap.setVisibility(impDay[0]||allDay[0]?View.GONE:View.VISIBLE);
            birthWrap.setVisibility(impDay[0]?View.VISIBLE:View.GONE);
            startVal.setText(fmt(day,"EEE d MMM yyyy")+"  ·  "
                +BdCalendar.banglaLabel(day)
                +(impDay[0]||allDay[0]?"":"  ·  "+timeLabel(startMin[0])));
            endVal.setText(fmt(day,"EEE d MMM")+"  ·  "+timeLabel(endMin[0]));
            String rl=null;
            for(int i=0;i<remVals.length;i++)
                if(remVals[i]==reminder[0]) rl=remLabels[i];
            if(rl==null){ // custom reminder: never show "None"
                int rm=reminder[0];
                rl=rm<0?"None":rm==0?"At time"
                    :rm<60?rm+" min before"
                    :rm%1440==0?(rm/1440)+(rm==1440?" day before":" days before")
                    :rm%60==0?(rm/60)+(rm==60?" hour before":" hours before")
                    :rm+" min before";
            }
            remVal.setText(rl+"  \u203a");
            remRow.setContentDescription("Reminders, "+rl);
            repRow.setContentDescription("Repeat, "
                +repLabels[Math.max(0,Math.min(4,repeat[0]))]);
            startRow.setContentDescription("Start, "+startVal.getText());
            endRow.setContentDescription("End, "+endVal.getText());
            repVal.setText(repLabels[Math.max(0,Math.min(4,repeat[0]))]+"  \u203a");
            // v4.79 Save tick dim/disabled while title empty
            boolean hasTitle=title.getText().toString().trim().length()>0;
            GlyphView gv=(GlyphView)((FrameLayout)save).getChildAt(0);
            gv.color=hasTitle?0xFFF2F2F2:0xFF555555; gv.invalidate();
            save.setEnabled(hasTitle); save.setClickable(hasTitle);
        }};
        title.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence c,int a,int b,int n){}
            public void onTextChanged(CharSequence c,int a,int b,int n){
                refresh[0].run(); }
            public void afterTextChanged(Editable e){}
        });
        // Switching Event<->Important day must not overwrite the
        // user's repeat/reminder: save on entry, restore on exit.
        // Defaults (yearly + 1 day before) only for a brand-new
        // important day the user has not configured yet.
        final int[] savedRepeat={-1}, savedReminder={0};
        final boolean[] savedAllDay={false}, savedImportant={false};
        final boolean[] hasSaved={false}, impConfigured={existing!=null};
        segEv.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(!impDay[0]) return;
                impDay[0]=false;
                if(hasSaved[0]){
                    repeat[0]=savedRepeat[0];
                    reminder[0]=savedReminder[0];
                    allDay[0]=savedAllDay[0];
                    important[0]=savedImportant[0];
                    hasSaved[0]=false;
                }
                refresh[0].run(); }});
        segImp.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(impDay[0]) return;
                savedRepeat[0]=repeat[0]; savedReminder[0]=reminder[0];
                savedAllDay[0]=allDay[0]; savedImportant[0]=important[0];
                hasSaved[0]=true;
                impDay[0]=true; allDay[0]=true; important[0]=true;
                if(!impConfigured[0]){
                    repeat[0]=4; reminder[0]=1440;
                    impConfigured[0]=true;
                }
                refresh[0].run(); }});
        startRow.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                datePicker(day,new Runnable(){ public void run(){
                    if(impDay[0]||allDay[0]){ refresh[0].run(); return; }
                    timePicker(startMin[0],false,new SheetPick(){
                        public void pick(int mins){
                            startMin[0]=mins;
                            if(endMin[0]<=startMin[0])
                                endMin[0]=Math.min(1440,startMin[0]+60);
                            refresh[0].run(); }});
                }}); }});
        endRow.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                timePicker(endMin[0],true,new SheetPick(){
                    public void pick(int mins){
                        endMin[0]=mins;
                        if(endMin[0]<=startMin[0])
                            endMin[0]=Math.min(1440,startMin[0]+60);
                        refresh[0].run(); }}); }});
        remRow.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                int selIdx=-1;
                for(int i=0;i<remVals.length;i++)
                    if(remVals[i]==reminder[0]) selIdx=i;
                bottomSheetSel("Reminders",remLabels,selIdx,new SheetPick(){
                    public void pick(int i){
                        reminder[0]=remVals[i]; refresh[0].run(); }}); }});
        repRow.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                bottomSheetSel("Repeat",repLabels,
                    Math.max(0,Math.min(4,repeat[0])),new SheetPick(){
                    public void pick(int i){
                        repeat[0]=i; refresh[0].run(); }}); }});
        final Runnable attemptClose=new Runnable(){ public void run(){
                boolean dirty=
                    !title.getText().toString().trim().equals(origTitle.trim())
                    ||!location.getText().toString().trim()
                        .equals(origLocation.trim())
                    ||!note.getText().toString().trim().equals(origNote.trim())
                    ||!birthYear.getText().toString().trim().equals(origBirth)
                    ||BdCalendar.strip(day).getTimeInMillis()!=origDayMillis
                    ||((allDay[0]||impDay[0])?540:startMin[0])!=origStart
                    ||((allDay[0]||impDay[0])?600:endMin[0])!=origEnd
                    ||reminder[0]!=origReminder
                    ||repeat[0]!=origRepeat
                    ||(allDay[0]||impDay[0])!=origAllDay
                    ||(important[0]||impDay[0])!=origImportant
                    ||impDay[0]!=origImpDay;
                if(dirty) confirmSheet("Discard changes?",
                    "Unsaved changes will be lost.","Discard",new Runnable(){
                        public void run(){ if(dlg[0]!=null) dlg[0].dismiss(); }});
                else if(dlg[0]!=null) dlg[0].dismiss();
        }};
        close.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ attemptClose.run(); }});
        save.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                String t=title.getText().toString().trim();
                if(t.length()==0){ snack("Title needed"); return; }
                // Same limits as restore validation, so a
                // saved event can always be backed up and
                // restored, and sync never rejects our own set.
                if(t.length()>300){
                    snack("Title too long (max 300)"); return; }
                if(location.getText().toString().trim().length()>2000){
                    snack("Location too long (max 2000)"); return; }
                if(note.getText().toString().trim().length()>2000){
                    snack("Note too long (max 2000)"); return; }
                String byText=birthYear.getText().toString().trim();
                int byVal=0;
                if(byText.length()>0){
                    try{ byVal=Integer.parseInt(byText); }
                    catch(Exception ex){
                        snack("Birth year must be 1900-2100");
                        return; }
                    if(byVal<1900||byVal>2100){
                        snack("Birth year must be 1900-2100");
                        return; }
                }
                boolean allDaySave=allDay[0]||impDay[0];
                if(!allDaySave&&(startMin[0]<0||startMin[0]>1439
                        ||endMin[0]<0||endMin[0]>1440
                        ||endMin[0]<=startMin[0])){
                    snack("End time must be after start time");
                    return; }
                try{
                    JSONArray a=BdCalendar.events(CalendarActivity.this);
                    // put by id: existing is a detached copy, so
                    // mutate the stored object with the same id
                    JSONObject e=null;
                    if(existing!=null){
                        long eid=existing.optLong("id");
                        for(int i=0;i<a.length();i++){
                            JSONObject x=a.optJSONObject(i);
                            if(x!=null&&x.optLong("id")==eid){ e=x; break; }
                        }
                        if(e==null){ e=new JSONObject();
                            e.put("id",eid>0?eid
                                :BdCalendar.newEventId(a)); a.put(e); }
                    } else { e=new JSONObject();
                        e.put("id",BdCalendar.newEventId(a)); a.put(e); }
                    // v4.97 civil storage: dateKey is the day,
                    // tz anchors the wall time (kept on edit;
                    // new events use the phone zone). `date`
                    // stays midnight in that tz for old builds.
                    String saveKey=BdCalendar.civilKey(day);
                    String saveTz=existing!=null
                        ?BdCalendar.eventTz(existing)
                        :java.util.TimeZone.getDefault().getID();
                    e.put("title",t);
                    e.put("dateKey",saveKey); e.put("tz",saveTz);
                    e.put("date",BdCalendar.zonedMillis(saveKey,0,saveTz));
                    e.put("startMin",(impDay[0]||allDay[0])?540:startMin[0]);
                    e.put("endMin",(impDay[0]||allDay[0])?600:endMin[0]);
                    e.put("allDay",allDay[0]||impDay[0]);
                    e.put("important",important[0]||impDay[0]);
                    e.put("importantDay",impDay[0]);
                    e.put("location",location.getText().toString().trim());
                    e.put("birthYear",byVal);
                    e.put("reminderMin",reminder[0]);
                    e.put("repeat",repeat[0]);
                    e.put("note",note.getText().toString().trim());
                    BdCalendar.saveEvents(CalendarActivity.this,a);
                    selected=(Calendar)day.clone();
                    cursor=(Calendar)day.clone();
                    if(dlg[0]!=null) dlg[0].dismiss();
                    snack("Saved"); render();
                }catch(Exception ex){ snack("Save failed"); }
            }});
        refresh[0].run();
        dlg[0]=sheetDialog(root,true);
        // Back / outside tap must go through the same dirty
        // check as the X -- they silently discarded edits.
        dlg[0].setCancelable(false);
        dlg[0].setCanceledOnTouchOutside(false);
        dlg[0].setOnKeyListener(new DialogInterface.OnKeyListener(){
            public boolean onKey(DialogInterface di,int code,
                    android.view.KeyEvent ev){
                if(code==android.view.KeyEvent.KEYCODE_BACK
                        &&ev.getAction()==android.view.KeyEvent.ACTION_UP){
                    attemptClose.run(); return true;
                }
                return false;
            }});
        dlg[0].show();
    }

    // custom dark date picker: mini month grid sheet
    void datePicker(final Calendar day,final Runnable done){
        final Calendar view=(Calendar)day.clone();
        final int anchorDom=day.get(Calendar.DAY_OF_MONTH);
        LinearLayout box=sheetBox("Start date"); // v4.81 contextual title
        final LinearLayout holder=col(); box.addView(holder);
        final Dialog d=sheetDialog(box,false);
        final Runnable[] draw=new Runnable[1];
        draw[0]=new Runnable(){ public void run(){
            holder.removeAllViews();
            LinearLayout nav=row();
            nav.addView(circleBtn("\u2039",new View.OnClickListener(){
                public void onClick(View v){
                    view.set(Calendar.DAY_OF_MONTH,1);
                    view.add(Calendar.MONTH,-1);
                    view.set(Calendar.DAY_OF_MONTH,Math.min(anchorDom,
                        view.getActualMaximum(Calendar.DAY_OF_MONTH)));
                    draw[0].run(); }}));
            TextView t=tv(fmt(view,"MMMM yyyy"),16,WHITE,3);
            t.setGravity(Gravity.CENTER);
            nav.addView(t,new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT,1));
            nav.addView(circleBtn("\u203a",new View.OnClickListener(){
                public void onClick(View v){
                    view.set(Calendar.DAY_OF_MONTH,1);
                    view.add(Calendar.MONTH,1);
                    view.set(Calendar.DAY_OF_MONTH,Math.min(anchorDom,
                        view.getActualMaximum(Calendar.DAY_OF_MONTH)));
                    draw[0].run(); }}));
            holder.addView(nav);
            LinearLayout wd=row(); topMargin(wd,10);
            String[] days={"Sun","Mon","Tue","Wed","Thu","Fri","Sat"};
            for(int i=0;i<7;i++){
                TextView w=tv(days[i],10,i>=5?WEEKEND:SECOND,2);
                w.setGravity(Gravity.CENTER); addW(wd,w,1,0);
            }
            holder.addView(wd);
            Calendar first=(Calendar)view.clone();
            first.set(Calendar.DAY_OF_MONTH,1);
            int lead=first.get(Calendar.DAY_OF_WEEK)-1;
            int dim=view.getActualMaximum(Calendar.DAY_OF_MONTH);
            int cells=((lead+dim+6)/7)*7;
            for(int r=0;r<cells/7;r++){
                LinearLayout rw=row();
                for(int c=0;c<7;c++){
                    int dnum=r*7+c-lead+1;
                    LinearLayout cell=col();
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(0,dp(7),0,dp(7));
                    if(dnum>=1&&dnum<=dim){
                        final Calendar dd=(Calendar)view.clone();
                        dd.set(Calendar.DAY_OF_MONTH,dnum);
                        boolean sel=BdCalendar.sameDay(dd,day);
                        String hol=BdCalendar.holiday(CalendarActivity.this,dd);
                        boolean holCell=sel&&hol!=null; // v4.88 selected holiday titanium
                        TextView dn=tv(""+dnum,14,holCell?WHITE:dayColor(dd,hol),sel?3:2);
                        dn.setGravity(Gravity.CENTER);
                        dn.setMinWidth(dp(36)); dn.setMinHeight(dp(36));
                        dn.setPadding(0,dp(8),0,0);
                        if(holCell) dn.setBackground(titaniumHolidayBg());
                        else if(sel) dn.setBackground(bgW(SEL,0xFFF2F2F2,13,1.5f)); // v4.81 squircle rule
                        cell.addView(dn);
                        cell.setOnClickListener(new View.OnClickListener(){
                            public void onClick(View v){
                                day.set(dd.get(Calendar.YEAR),
                                    dd.get(Calendar.MONTH),
                                    dd.get(Calendar.DAY_OF_MONTH));
                                d.dismiss(); done.run(); }});
                    }
                    addW(rw,cell,1,0);
                }
                holder.addView(rw);
            }
        }};
        draw[0].run();
        d.show();
    }
    // custom dark time picker: hour / minute / AM-PM lists
    // endOfDay: 12:00 AM means midnight END (1440), not noon
    // and not 0 -- editing an event ending 12:00 AM used to
    // corrupt it to 12:00 PM (1440/60>=12 read as PM).
    void timePicker(int mins,final boolean endOfDay,final SheetPick pick){
        int norm=((mins%1440)+1440)%1440;
        final int[] h={(norm/60)%12==0?12:(norm/60)%12};
        final int[] mi={norm%60};
        final boolean[] pm={norm/60>=12};
        LinearLayout box=sheetBox("Time");
        LinearLayout cols=row();
        final TextView preview=tv("",20,WHITE,3);
        preview.setGravity(Gravity.CENTER);
        final TextView[] hourViews=new TextView[13];
        final TextView[] minViews=new TextView[60];
        final TextView[] apViews=new TextView[2];
        // repaint ALL highlights on every pick, not just preview
        final Runnable paint=new Runnable(){ public void run(){
            preview.setText(String.format(Locale.ENGLISH,"%d:%02d %s",
                h[0],mi[0],pm[0]?"PM":"AM"));
            for(int i=1;i<=12;i++) if(hourViews[i]!=null){
                boolean sel=i==h[0];
                hourViews[i].setTextColor(sel?0xFFF2F2F2:0xFF6E6E6E);
                hourViews[i].setTypeface(sel
                    ?Typeface.create("sans-serif",Typeface.BOLD)
                    :Typeface.create("sans-serif-medium",Typeface.NORMAL));
                hourViews[i].setBackground(sel
                    ?bg(0xFF1E1E1E,0xFF1E1E1E,12):null);
            }
            for(int i=0;i<60;i++) if(minViews[i]!=null){
                boolean sel=i==mi[0];
                minViews[i].setTextColor(sel?0xFFF2F2F2:0xFF6E6E6E);
                minViews[i].setTypeface(sel
                    ?Typeface.create("sans-serif",Typeface.BOLD)
                    :Typeface.create("sans-serif-medium",Typeface.NORMAL));
                minViews[i].setBackground(sel
                    ?bg(0xFF1E1E1E,0xFF1E1E1E,12):null);
            }
            for(int i=0;i<2;i++) if(apViews[i]!=null){
                boolean sel=(i==1)==pm[0];
                apViews[i].setTextColor(sel?0xFFF2F2F2:0xFF6E6E6E);
                apViews[i].setTypeface(sel
                    ?Typeface.create("sans-serif",Typeface.BOLD)
                    :Typeface.create("sans-serif-medium",Typeface.NORMAL));
                apViews[i].setBackground(sel
                    ?bg(0xFF1E1E1E,0xFF1E1E1E,12):null);
            }
        }};
        box.addView(preview);
        ScrollView hs=new ScrollView(this); hs.setVerticalScrollBarEnabled(false);
        LinearLayout hcol=col(); hs.addView(hcol);
        for(int i=1;i<=12;i++){
            final int hh=i;
            TextView o=tv(""+i,16,0xFF6E6E6E,2); o.setGravity(Gravity.CENTER);
            o.setPadding(0,dp(11),0,dp(11)); // v4.90 visual row height
            expandTouch(o); // invisible 48dp hit, row stays visual
            hourViews[i]=o;
            o.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ h[0]=hh; paint.run(); }});
            hcol.addView(o);
        }
        ScrollView ms=new ScrollView(this); ms.setVerticalScrollBarEnabled(false);
        LinearLayout mcol=col(); ms.addView(mcol);
        for(int i=0;i<60;i++){ // v4.81 1-minute precision
            final int mm=i;
            TextView o=tv(String.format(Locale.ENGLISH,"%02d",i),16,0xFF6E6E6E,2);
            o.setGravity(Gravity.CENTER); o.setPadding(0,dp(11),0,dp(11));
            expandTouch(o); // invisible 48dp hit, row stays visual
            minViews[i]=o;
            o.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){ mi[0]=mm; paint.run(); }});
            mcol.addView(o);
        }
        LinearLayout apcol=col();
        final TextView am=tv("AM",16,0xFF6E6E6E,2); am.setGravity(Gravity.CENTER);
        am.setPadding(0,dp(11),0,dp(11)); expandTouch(am); apViews[0]=am;
        final TextView pmv=tv("PM",16,0xFF6E6E6E,2); pmv.setGravity(Gravity.CENTER);
        pmv.setPadding(0,dp(11),0,dp(11)); expandTouch(pmv); apViews[1]=pmv;
        am.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ pm[0]=false; paint.run(); }});
        pmv.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ pm[0]=true; paint.run(); }});
        apcol.addView(am); apcol.addView(pmv);
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,dp(220),1);
        cols.addView(hs,clp);
        cols.addView(ms,new LinearLayout.LayoutParams(0,dp(220),1));
        cols.addView(apcol,new LinearLayout.LayoutParams(0,dp(220),1));
        topMargin(cols,10); box.addView(cols);
        TextView doneBtn=tv("Done",15,WHITE,3); doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setPadding(0,dp(13),0,dp(13));
        doneBtn.setBackground(bg(PILL,WHITE,16));
        topMargin(doneBtn,14); box.addView(doneBtn);
        final Dialog d=sheetDialog(box,false);
        doneBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                int hour24=(h[0]%12)+(pm[0]?12:0);
                int picked=hour24*60+mi[0];
                if(endOfDay&&picked==0) picked=1440;
                d.dismiss(); pick.pick(picked); }});
        paint.run(); d.show();
        // v4.81 auto-scroll columns to selected time on open
        // Scroll by the rows' real tops (visual row height,
        // not the old forced 48dp), selected row near centre
        hs.post(new Runnable(){ public void run(){
            if(hourViews[h[0]]!=null) hs.scrollTo(0,Math.max(0,
                hourViews[h[0]].getTop()-dp(96))); }});
        ms.post(new Runnable(){ public void run(){
            if(minViews[mi[0]]!=null) ms.scrollTo(0,Math.max(0,
                minViews[mi[0]].getTop()-dp(96))); }});
    }
}
