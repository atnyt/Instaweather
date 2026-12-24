package com.asif.abohawa;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

// v4.49 calendar design matches Instaweather monochrome (Radar/Tomorrow).
// v4.47 Bangladesh calendar inside Instaweather, separate screen.
// Pure black premium. Month / Week / Day, govt holidays, Bangla
// date, events + reminders, local backup/restore. No Salat/weather
// here, no Google sync, no Meet.
public class CalendarActivity extends Activity{
    static final int BLACK=0xFF000000, CARD=0xFF111315, BORDER=0xFF2A2E33,
        WHITE=0xFFFFFFFF, SOFT=0xFFE6ECF2, MUTED=0xFF9AA3AD, SUB=0xFF6E767F,
        RED=0xFFE6ECF2, GOLD=0xFFC9D2DC, SILVER=0xFFC9D2DC,
        ACTIVE=0xFF16191D; // v4.49 monochrome: no red/gold accents
    int mode=0; // 0 month 1 week 2 day
    Calendar cursor=Calendar.getInstance();   // month/week anchor
    Calendar selected=Calendar.getInstance();
    LinearLayout body; TextView titleTv;
    TextView[] segPills=new TextView[3];

    int dp(float v){ return Math.round(v*getResources().getDisplayMetrics().density); }
    GradientDrawable bg(int fill,int stroke,float r){
        GradientDrawable g=new GradientDrawable();
        g.setColor(fill); g.setCornerRadius(dp(r));
        if(stroke!=0) g.setStroke(Math.max(1,dp(0.7f)),stroke);
        return g;
    }
    TextView tv(String s,float size,int color,int bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(color);
        if(bold==3) t.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        else if(bold==2) t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return t;
    }
    LinearLayout row(){ LinearLayout l=new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout col(){ LinearLayout l=new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL); return l; }
    TextView pill(String s,boolean active,View.OnClickListener cl){
        TextView t=tv(s,13,active?WHITE:MUTED,2);
        t.setGravity(Gravity.CENTER); t.setPadding(dp(6),dp(9),dp(6),dp(9));
        t.setBackground(bg(active?0xFF16191D:CARD,active?0xFFC9D2DC:BORDER,24));
        if(cl!=null) t.setOnClickListener(cl);
        return t;
    }
    void addWeighted(LinearLayout parent,View v,float w,int leftDp){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,w);
        if(leftDp>0) lp.leftMargin=dp(leftDp);
        parent.addView(v,lp);
    }

    protected void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);
        BdCalendar.ensureChannel(this);
        BdCalendar.rescheduleAll(this);
        LinearLayout root=col(); root.setBackgroundColor(BLACK);
        root.setPadding(dp(16),dp(34),dp(16),dp(20));
        LinearLayout head=row();
        TextView back=tv("\u2039",30,WHITE,1); back.setPadding(0,0,dp(12),dp(4));
        back.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ finish(); }});
        head.addView(back);
        head.addView(tv("Calendar",22,WHITE,3));
        View sp=new View(this);
        head.addView(sp,new LinearLayout.LayoutParams(0,1,1));
        TextView search=pill("Search",false,new View.OnClickListener(){
            public void onClick(View v){ searchDialog(); }});
        search.setPadding(dp(14),dp(7),dp(14),dp(7)); head.addView(search);
        TextView add=pill("+ Add",true,new View.OnClickListener(){
            public void onClick(View v){ editDialog(null); }});
        add.setPadding(dp(14),dp(7),dp(14),dp(7));
        LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.leftMargin=dp(8); head.addView(add,alp);
        root.addView(head);
        TextView sub=tv("Bangladesh  ·  "+BdCalendar.banglaLabel(Calendar.getInstance()),
            12,MUTED,1);
        sub.setPadding(dp(34),dp(2),0,dp(12)); root.addView(sub);
        LinearLayout seg=row();
        String[] names={"Month","Week","Day"};
        for(int i=0;i<3;i++){
            final int m=i;
            segPills[i]=pill(names[i],mode==i,new View.OnClickListener(){
                public void onClick(View v){ mode=m; render(); }});
            addWeighted(seg,segPills[i],1,i>0?8:0);
        }
        root.addView(seg);
        LinearLayout nav=row(); nav.setPadding(0,dp(14),0,dp(8));
        TextView prev=pill("\u2039",false,new View.OnClickListener(){
            public void onClick(View v){ step(-1); }});
        prev.setPadding(dp(16),dp(6),dp(16),dp(6)); nav.addView(prev);
        titleTv=tv("",16,WHITE,3); titleTv.setGravity(Gravity.CENTER);
        nav.addView(titleTv,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        TextView today=pill("Today",false,new View.OnClickListener(){
            public void onClick(View v){
                cursor=Calendar.getInstance(); selected=Calendar.getInstance();
                render(); }});
        today.setPadding(dp(12),dp(6),dp(12),dp(6)); nav.addView(today);
        TextView next=pill("\u203a",false,new View.OnClickListener(){
            public void onClick(View v){ step(1); }});
        next.setPadding(dp(16),dp(6),dp(16),dp(6));
        LinearLayout.LayoutParams nlp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin=dp(8); nav.addView(next,nlp);
        root.addView(nav);
        ScrollView sv=new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        body=col(); sv.addView(body);
        root.addView(sv,new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        TextView foot=tv("* Moon-sighting dates may change by government notice.  "
            +"Weekend: Friday–Saturday.",10,SUB,1);
        foot.setPadding(0,dp(10),0,0); root.addView(foot);
        LinearLayout sync=row(); sync.setPadding(0,dp(8),0,0);
        addWeighted(sync,pill("Backup copy",false,new View.OnClickListener(){
            public void onClick(View v){ backup(); }}),1,0);
        addWeighted(sync,pill("Restore",false,new View.OnClickListener(){
            public void onClick(View v){ restoreDialog(); }}),1,8);
        root.addView(sync);
        setContentView(root);
        render();
        // v4.48 own server sync on open (change also syncs);
        // re-render if the server set/holidays were newer.
        BdCalendar.syncAsync(this,new Runnable(){ public void run(){
            runOnUiThread(new Runnable(){ public void run(){
                if(!isFinishing()) render(); }}); }});
    }
    void step(int dir){
        if(mode==0) cursor.add(Calendar.MONTH,dir);
        else if(mode==1) cursor.add(Calendar.DAY_OF_YEAR,7*dir);
        else { selected.add(Calendar.DAY_OF_YEAR,dir);
               cursor=(Calendar)selected.clone(); }
        render();
    }
    void render(){
        for(int i=0;i<3;i++){
            boolean a=mode==i;
            segPills[i].setTextColor(a?WHITE:MUTED);
            segPills[i].setBackground(bg(a?0xFF16191D:CARD,a?0xFFC9D2DC:BORDER,24));
        }
        body.removeAllViews();
        if(mode==0) renderMonth();
        else if(mode==1) renderWeek();
        else renderDay();
    }
    boolean isToday(Calendar c){ return BdCalendar.sameDay(c,Calendar.getInstance()); }
    boolean isWeekend(Calendar c){
        int d=c.get(Calendar.DAY_OF_WEEK);
        return d==Calendar.FRIDAY||d==Calendar.SATURDAY;
    }
    void renderMonth(){
        titleTv.setText(new SimpleDateFormat("MMMM yyyy",Locale.ENGLISH)
            .format(cursor.getTime()));
        LinearLayout wd=row();
        String[] days={"Sun","Mon","Tue","Wed","Thu","Fri","Sat"};
        for(int i=0;i<7;i++){
            TextView t=tv(days[i],11,(i>=5)?SOFT:MUTED,2);
            t.setGravity(Gravity.CENTER); t.setPadding(0,dp(4),0,dp(6));
            addWeighted(wd,t,1,0);
        }
        LinearLayout gridCard=col(); gridCard.setBackground(bg(CARD,BORDER,22));
        gridCard.setPadding(dp(10),dp(10),dp(10),dp(10));
        gridCard.addView(wd);
        Calendar first=(Calendar)cursor.clone();
        first.set(Calendar.DAY_OF_MONTH,1);
        int lead=first.get(Calendar.DAY_OF_WEEK)-1;
        int dim=cursor.getActualMaximum(Calendar.DAY_OF_MONTH);
        int cells=((lead+dim+6)/7)*7;
        for(int r=0;r<cells/7;r++){
            LinearLayout rw=row();
            for(int colI=0;colI<7;colI++){
                int idx=r*7+colI, dnum=idx-lead+1;
                LinearLayout cell=col(); cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0,dp(7),0,dp(7));
                if(dnum>=1&&dnum<=dim){
                    final Calendar day=(Calendar)cursor.clone();
                    day.set(Calendar.DAY_OF_MONTH,dnum);
                    boolean sel=BdCalendar.sameDay(day,selected);
                    boolean tod=isToday(day);
                    String hol=BdCalendar.holiday(this,day);
                    int dateColor=(hol!=null?WHITE:(isWeekend(day)?MUTED:SOFT));
                    TextView dn=tv(""+dnum,15,dateColor,tod||sel?3:2);
                    dn.setGravity(Gravity.CENTER);
                    if(sel||tod){
                        dn.setBackground(bg(ACTIVE,sel?SILVER:BORDER,14));
                        dn.setWidth(dp(30)); dn.setHeight(dp(30));
                    }
                    cell.addView(dn);
                    int[] bd=BdCalendar.banglaDate(day);
                    TextView bt=tv(""+bd[0],9,sel?SILVER:SUB,1);
                    bt.setGravity(Gravity.CENTER); cell.addView(bt);
                    String dots=(hol!=null?"\u25cf":"")
                        +(!BdCalendar.eventsOn(this,day).isEmpty()?" \u25cf":"");
                    TextView dt=tv(dots.length()>0?dots:" ",7,
                        hol!=null?SILVER:WHITE,1);
                    dt.setGravity(Gravity.CENTER); cell.addView(dt);
                    cell.setOnClickListener(new View.OnClickListener(){
                        public void onClick(View v){
                            selected=(Calendar)day.clone(); render(); }});
                }
                addWeighted(rw,cell,1,0);
            }
            gridCard.addView(rw);
        }
        body.addView(gridCard);
        body.addView(dayDetail(selected,true));
    }
    void renderWeek(){
        Calendar start=(Calendar)cursor.clone();
        start.add(Calendar.DAY_OF_YEAR,-(start.get(Calendar.DAY_OF_WEEK)-1));
        Calendar end=(Calendar)start.clone(); end.add(Calendar.DAY_OF_YEAR,6);
        titleTv.setText(new SimpleDateFormat("d MMM",Locale.ENGLISH).format(start.getTime())
            +" – "+new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH).format(end.getTime()));
        for(int i=0;i<7;i++){
            final Calendar day=(Calendar)start.clone();
            day.add(Calendar.DAY_OF_YEAR,i);
            LinearLayout card=col(); card.setBackground(bg(CARD,BORDER,22));
            card.setPadding(dp(14),dp(10),dp(14),dp(10));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin=dp(8); card.setLayoutParams(lp);
            String hol=BdCalendar.holiday(this,day);
            TextView t=tv(new SimpleDateFormat("EEEE d MMMM",Locale.ENGLISH)
                .format(day.getTime())+"  ·  "+BdCalendar.banglaLabel(day),
                14,isToday(day)?WHITE:SOFT,3);
            card.addView(t);
            if(hol!=null) card.addView(tv(hol,12,SOFT,2));
            List<JSONObject> evs=BdCalendar.eventsOn(this,day);
            if(evs.isEmpty()&&hol==null) card.addView(tv("No events",12,SUB,1));
            for(JSONObject e:evs) card.addView(eventRow(e));
            card.setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    selected=(Calendar)day.clone(); mode=2; render(); }});
            body.addView(card);
        }
    }
    void renderDay(){
        titleTv.setText(new SimpleDateFormat("EEEE",Locale.ENGLISH)
            .format(selected.getTime()));
        body.addView(dayDetail(selected,false));
    }
    LinearLayout dayDetail(Calendar day,boolean compact){
        LinearLayout box=col();
        LinearLayout card=col(); card.setBackground(bg(CARD,BORDER,22));
        card.setPadding(dp(16),dp(14),dp(16),dp(14));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin=dp(12); card.setLayoutParams(lp);
        card.addView(tv(new SimpleDateFormat("d MMMM yyyy",Locale.ENGLISH)
            .format(day.getTime()),18,WHITE,3));
        card.addView(tv(BdCalendar.banglaLabel(day)+"  ·  "
            +new SimpleDateFormat("EEEE",Locale.ENGLISH).format(day.getTime())
            +(isWeekend(day)?"  ·  Weekend":""),12,MUTED,1));
        String hol=BdCalendar.holiday(this,day);
        if(hol!=null){
            TextView ht=tv(hol,14,SOFT,2); ht.setPadding(0,dp(8),0,0);
            card.addView(ht);
        }
        List<JSONObject> evs=BdCalendar.eventsOn(this,day);
        if(evs.isEmpty()){
            TextView nt=tv("No events. Tap + Add to create one.",12,SUB,1);
            nt.setPadding(0,dp(10),0,0); card.addView(nt);
        }
        for(JSONObject e:evs) card.addView(eventRow(e));
        box.addView(card);
        return box;
    }
    View eventRow(final JSONObject e){
        LinearLayout r=row(); r.setPadding(0,dp(9),0,dp(2));
        int mins=e.optInt("startMin");
        String time=String.format(Locale.ENGLISH,"%d:%02d %s",
            ((mins/60+11)%12)+1,mins%60,mins/60<12?"AM":"PM");
        TextView tt=tv(time,12,SILVER,2); tt.setWidth(dp(76)); r.addView(tt);
        LinearLayout c=col();
        c.addView(tv(e.optString("title","Event"),14,SOFT,2));
        String meta="";
        int rem=e.optInt("reminderMin",-1);
        if(rem>=0) meta+="Reminder "+(rem==0?"at time":rem<60?rem+" min before"
            :rem<1440?(rem/60)+" hr before":"1 day before");
        int rep=e.optInt("repeat",0);
        if(rep>0) meta+=(meta.length()>0?"  ·  ":"")+"Repeats "
            +new String[]{"","daily","weekly","monthly","yearly"}[rep];
        if(e.optString("note","").length()>0)
            meta+=(meta.length()>0?"  ·  ":"")+e.optString("note");
        if(meta.length()>0) c.addView(tv(meta,11,SUB,1));
        r.addView(c,new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT,1));
        r.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){ editDialog(e); }});
        return r;
    }
    void editDialog(final JSONObject existing){
        final Calendar day=Calendar.getInstance();
        final int[] startMin={9*60};
        if(existing!=null){
            day.setTimeInMillis(existing.optLong("date"));
            startMin[0]=existing.optInt("startMin",540);
        } else day.setTimeInMillis(selected.getTimeInMillis());
        LinearLayout form=col(); form.setPadding(dp(20),dp(8),dp(20),0);
        form.setBackgroundColor(BLACK);
        final EditText title=new EditText(this);
        title.setHint("Event title"); title.setTextColor(WHITE);
        title.setHintTextColor(SUB);
        if(existing!=null) title.setText(existing.optString("title"));
        form.addView(title);
        final TextView dateBtn=pill("",false,null);
        final TextView timeBtn=pill("",false,null);
        Runnable refreshBtns=new Runnable(){public void run(){
            dateBtn.setText(new SimpleDateFormat("EEE d MMM yyyy",Locale.ENGLISH)
                .format(day.getTime())+"  ·  "+BdCalendar.banglaLabel(day));
            int m=startMin[0];
            timeBtn.setText(String.format(Locale.ENGLISH,"%d:%02d %s",
                ((m/60+11)%12)+1,m%60,m/60<12?"AM":"PM"));
        }};
        dateBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                new DatePickerDialog(CalendarActivity.this,
                    new DatePickerDialog.OnDateSetListener(){
                        public void onDateSet(DatePicker p,int y,int mo,int d){
                            day.set(y,mo,d); refreshBtns.run(); }},
                    day.get(Calendar.YEAR),day.get(Calendar.MONTH),
                    day.get(Calendar.DAY_OF_MONTH)).show(); }});
        timeBtn.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                new TimePickerDialog(CalendarActivity.this,
                    new TimePickerDialog.OnTimeSetListener(){
                        public void onTimeSet(TimePicker p,int h,int mi){
                            startMin[0]=h*60+mi; refreshBtns.run(); }},
                    startMin[0]/60,startMin[0]%60,false).show(); }});
        LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin=dp(10); dateBtn.setLayoutParams(blp); form.addView(dateBtn);
        LinearLayout.LayoutParams blp2=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        blp2.topMargin=dp(8); timeBtn.setLayoutParams(blp2); form.addView(timeBtn);
        refreshBtns.run();
        final Spinner remSp=new Spinner(this);
        remSp.setAdapter(new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_dropdown_item,
            new String[]{"No reminder","At time","10 min before","30 min before",
                "1 hour before","1 day before"}));
        final int[] remVals={-1,0,10,30,60,1440};
        if(existing!=null) for(int i=0;i<remVals.length;i++)
            if(remVals[i]==existing.optInt("reminderMin",-1)) remSp.setSelection(i);
        else remSp.setSelection(2);
        form.addView(remSp);
        final Spinner repSp=new Spinner(this);
        repSp.setAdapter(new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_dropdown_item,
            new String[]{"Does not repeat","Daily","Weekly","Monthly","Yearly"}));
        if(existing!=null) repSp.setSelection(existing.optInt("repeat",0));
        form.addView(repSp);
        final EditText note=new EditText(this);
        note.setHint("Note (optional)"); note.setTextColor(WHITE);
        note.setHintTextColor(SUB);
        if(existing!=null) note.setText(existing.optString("note"));
        form.addView(note);
        AlertDialog.Builder b=new AlertDialog.Builder(this,
            android.R.style.Theme_DeviceDefault_Dialog_Alert);
        b.setTitle(existing==null?"New event":"Edit event");
        b.setView(form);
        b.setPositiveButton("Save",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String t=title.getText().toString().trim();
                if(t.length()==0){ toast("Title needed"); return; }
                try{
                    JSONArray a=BdCalendar.events(CalendarActivity.this);
                    JSONObject e=existing;
                    if(e==null){ e=new JSONObject();
                        e.put("id",System.currentTimeMillis()); a.put(e); }
                    Calendar sd=BdCalendar.strip(day);
                    e.put("title",t); e.put("date",sd.getTimeInMillis());
                    e.put("startMin",startMin[0]);
                    e.put("reminderMin",remVals[remSp.getSelectedItemPosition()]);
                    e.put("repeat",repSp.getSelectedItemPosition());
                    e.put("note",note.getText().toString().trim());
                    BdCalendar.saveEvents(CalendarActivity.this,a);
                    selected=(Calendar)day.clone();
                    cursor=(Calendar)day.clone();
                    toast("Saved"); render();
                }catch(Exception ex){ toast("Save failed"); }
            }});
        if(existing!=null) b.setNeutralButton("Delete",
            new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    JSONArray a=BdCalendar.events(CalendarActivity.this);
                    JSONArray out=new JSONArray();
                    for(int i=0;i<a.length();i++){
                        JSONObject e=a.optJSONObject(i);
                        if(e!=null&&e.optLong("id")!=existing.optLong("id"))
                            out.put(e);
                    }
                    BdCalendar.saveEvents(CalendarActivity.this,out);
                    toast("Deleted"); render();
                }});
        b.setNegativeButton("Cancel",null);
        b.show();
    }
    void searchDialog(){
        final EditText q=new EditText(this);
        q.setHint("Search events"); q.setTextColor(WHITE); q.setHintTextColor(SUB);
        new AlertDialog.Builder(this,android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Search").setView(q)
            .setPositiveButton("Search",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    String s=q.getText().toString().trim().toLowerCase(Locale.ENGLISH);
                    JSONArray a=BdCalendar.events(CalendarActivity.this);
                    final List<JSONObject> hits=new ArrayList<>();
                    for(int i=0;i<a.length();i++){
                        JSONObject e=a.optJSONObject(i);
                        if(e!=null&&e.optString("title").toLowerCase(Locale.ENGLISH)
                            .contains(s)) hits.add(e);
                    }
                    if(hits.isEmpty()){ toast("No matching event"); return; }
                    String[] labels=new String[hits.size()];
                    for(int i=0;i<hits.size();i++)
                        labels[i]=hits.get(i).optString("title")+"  ·  "
                            +new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH)
                            .format(new Date(hits.get(i).optLong("date")));
                    new AlertDialog.Builder(CalendarActivity.this,
                        android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Results").setItems(labels,
                            new DialogInterface.OnClickListener(){
                                public void onClick(DialogInterface dd,int which){
                                    selected.setTimeInMillis(
                                        hits.get(which).optLong("date"));
                                    cursor=(Calendar)selected.clone();
                                    mode=2; render(); }})
                        .show();
                }})
            .setNegativeButton("Cancel",null).show();
    }
    void backup(){
        ClipboardManager cm=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(cm!=null){
            cm.setPrimaryClip(ClipData.newPlainText("Instaweather calendar",
                BdCalendar.events(this).toString()));
            toast("Calendar backup copied");
        }
    }
    void restoreDialog(){
        final EditText q=new EditText(this);
        q.setHint("Paste calendar backup"); q.setTextColor(WHITE);
        q.setHintTextColor(SUB); q.setMinLines(3);
        new AlertDialog.Builder(this,android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Restore calendar").setView(q)
            .setPositiveButton("Restore",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    try{
                        JSONArray a=new JSONArray(q.getText().toString().trim());
                        BdCalendar.saveEvents(CalendarActivity.this,a);
                        toast("Restored "+a.length()+" events"); render();
                    }catch(Exception e){ toast("Backup text is not valid"); }
                }})
            .setNegativeButton("Cancel",null).show();
    }
    void toast(String s){ Toast.makeText(this,s,Toast.LENGTH_SHORT).show(); }
}
