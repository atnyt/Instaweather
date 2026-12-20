package com.asif.abohawa;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Random;

// Custom-drawn premium views (Apple Weather / CARROT style), no external libs.
public class PremiumViews {

    // Animated sky: gradient by condition/day-night, sun/moon glow, stars, rain particles, clouds.
    public static class SkyView extends View {
        int code=1, isDay=1;
        float phase=0;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final float[] rx=new float[90], ry=new float[90], rs=new float[90];
        final float[] sx=new float[70], sy=new float[70], sr=new float[70];
        public SkyView(Context c){ super(c);
            Random r=new Random(42);
            for(int i=0;i<rx.length;i++){rx[i]=r.nextFloat();ry[i]=r.nextFloat();rs[i]=0.5f+r.nextFloat();}
            for(int i=0;i<sx.length;i++){sx[i]=r.nextFloat();sy[i]=r.nextFloat()*0.55f;sr[i]=1+r.nextFloat()*2.2f;}
        }
        public void setCondition(int code,int isDay){this.code=code;this.isDay=isDay;invalidate();}
        boolean raining(){return (code>=51&&code<=67)||(code>=80&&code<=82)||code>=95;}
        boolean snowing(){return (code>=71&&code<=77)||code==85||code==86;}
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0||h==0)return;
            int top,bottom;
            // Deep saturated sky in every condition - never pale, white text always readable.
            if(isDay==0){top=0xFF030B1E;bottom=0xFF0B2547;}
            else if(code>=95){top=0xFF0E1B26;bottom=0xFF22384A;}
            else if(raining()||snowing()){top=0xFF12304A;bottom=0xFF26506E;}
            else if(code==45||code==48){top=0xFF243A49;bottom=0xFF3D5A6E;}
            else if(code==3){top=0xFF173E5C;bottom=0xFF2C5A7E;}
            else if(code==2){top=0xFF0D4A7E;bottom=0xFF1B6CA6;}
            else {top=0xFF084A8A;bottom=0xFF1470B4;}
            p.setShader(new LinearGradient(0,0,0,h,top,bottom,Shader.TileMode.CLAMP));
            cv.drawRect(0,0,w,h,p); p.setShader(null);
            float cx=w*0.78f, cy=h*0.10f;
            if(isDay==1&&code<=2){
                for(int i=5;i>=1;i--){p.setColor(Color.argb(14,255,214,90));cv.drawCircle(cx,cy,w*0.09f*i,p);}
                p.setColor(0xFFFFD95E);cv.drawCircle(cx,cy,w*0.055f,p);
                p.setColor(0xFFFFECA8);cv.drawCircle(cx,cy,w*0.042f,p);
            }
            if(isDay==0){
                p.setColor(Color.WHITE);
                for(int i=0;i<sx.length;i++){
                    int a=(int)(120+100*Math.sin(phase*2+i));
                    p.setAlpha(Math.max(40,Math.min(255,a)));
                    cv.drawCircle(sx[i]*w,sy[i]*h,sr[i],p);
                }
                p.setAlpha(255);p.setColor(0xFFF4F1DE);cv.drawCircle(cx,cy,w*0.045f,p);
                p.setColor(top);cv.drawCircle(cx+w*0.022f,cy-w*0.012f,w*0.04f,p);
            }
            // subtle small clouds, top strip only, never over text cards
            p.setColor(Color.argb(code>=3?26:18,255,255,255));
            for(int i=0;i<3;i++){
                float base=((phase*0.006f+i*0.36f)%1.3f-0.15f)*w;
                float yy=h*(0.035f+i*0.028f), rr=w*(0.038f+i*0.008f);
                cv.drawCircle(base,yy,rr,p);
                cv.drawCircle(base+rr*0.9f,yy+rr*0.15f,rr*0.75f,p);
                cv.drawCircle(base-rr*0.9f,yy+rr*0.2f,rr*0.65f,p);
            }
            if(raining()){
                p.setColor(Color.argb(150,190,225,255));p.setStrokeWidth(2.4f);p.setStrokeCap(Paint.Cap.ROUND);
                for(int i=0;i<rx.length;i++){
                    float x=rx[i]*w, y=((ry[i]+phase*0.25f*rs[i])%1f)*h;
                    cv.drawLine(x,y,x-6,y+26*rs[i],p);
                }
                if(code>=95&&Math.sin(phase*1.7)>0.965){p.setColor(Color.argb(70,255,255,230));cv.drawRect(0,0,w,h,p);}
            }
            if(snowing()){
                p.setColor(Color.argb(220,255,255,255));
                for(int i=0;i<rx.length;i++){
                    float x=(rx[i]+0.02f*(float)Math.sin(phase+i))*w, y=((ry[i]+phase*0.05f*rs[i])%1f)*h;
                    cv.drawCircle(x,y,3.2f*rs[i],p);
                }
            }
            phase+=0.016f;
            postInvalidateDelayed(50);
        }
    }

    // Next-hour precipitation bars (15-min buckets), Apple style.
    public static class RainGraphView extends View {
        double[] vals=new double[0];
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        public RainGraphView(Context c){super(c);}
        public void setValues(double[] v){vals=v;invalidate();}
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0||vals.length==0)return;
            double max=0.5; for(double v:vals)max=Math.max(max,v);
            float pad=w*0.03f, bw=(w-2*pad)/vals.length;
            p.setColor(Color.argb(70,255,255,255));p.setStrokeWidth(2);
            cv.drawLine(pad,h-8,w-pad,h-8,p);
            for(int i=0;i<vals.length;i++){
                float bh=(float)(vals[i]/max)*(h-36);
                if(bh<4)bh=4;
                float x=pad+i*bw+bw*0.18f;
                p.setShader(new LinearGradient(0,h-8-bh,0,h-8,0xFF9BE3FF,0xFF2E9BFF,Shader.TileMode.CLAMP));
                RectF r=new RectF(x,h-8-bh,x+bw*0.64f,h-8);
                cv.drawRoundRect(r,bw*0.3f,bw*0.3f,p);
            }
            p.setShader(null);
        }
    }

    // Apple-style temperature range bar within week range.
    public static class TempRangeView extends View {
        double lo,hi,wlo,whi;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        public TempRangeView(Context c){super(c);}
        public void set(double lo,double hi,double wlo,double whi){this.lo=lo;this.hi=hi;this.wlo=wlo;this.whi=whi;invalidate();}
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0||whi<=wlo)return;
            float y=h/2f, r=h*0.22f;
            p.setColor(Color.argb(60,0,0,0));
            cv.drawRoundRect(new RectF(0,y-r,w,y+r),r,r,p);
            float x1=(float)((lo-wlo)/(whi-wlo))*w, x2=(float)((hi-wlo)/(whi-wlo))*w;
            if(x2-x1<r*2)x2=x1+r*2; if(x2>w)x2=w;
            p.setShader(new LinearGradient(x1,0,x2,0,new int[]{0xFF64D2FF,0xFF30D158,0xFFFFD60A,0xFFFF9F0A},null,Shader.TileMode.CLAMP));
            cv.drawRoundRect(new RectF(x1,y-r,x2,y+r),r,r,p);
            p.setShader(null);
        }
    }

    // Sunrise/sunset arc with sun position.
    public static class SunArcView extends View {
        float frac=0.5f; boolean day=true;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        public SunArcView(Context c){super(c);}
        public void set(float f,boolean d){frac=Math.max(0,Math.min(1,f));day=d;invalidate();}
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0)return;
            float pad=w*0.08f, base=h*0.82f, top=h*0.14f;
            Path path=new Path();
            path.moveTo(pad,base);
            path.quadTo(w/2f,top-(base-top)*0.55f,w-pad,base);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(4);
            p.setColor(Color.argb(90,255,255,255));cv.drawPath(path,p);
            // progress part
            PathMeasure pm=new PathMeasure(path,false);
            Path seg=new Path(); pm.getSegment(0,pm.getLength()*frac,seg,true);
            p.setColor(0xFFFFD60A);cv.drawPath(seg,p);
            float[] pos=new float[2]; pm.getPosTan(pm.getLength()*frac,pos,null);
            p.setStyle(Paint.Style.FILL);
            for(int i=3;i>=1;i--){p.setColor(Color.argb(35,255,214,90));cv.drawCircle(pos[0],pos[1],10*i,p);}
            p.setColor(day?0xFFFFD95E:0xFFB0BEC5);cv.drawCircle(pos[0],pos[1],11,p);
            p.setColor(Color.argb(120,255,255,255));p.setStrokeWidth(2);
            cv.drawLine(pad*0.4f,base,w-pad*0.4f,base,p);
        }
    }

    // Drawn weather icon (sun/cloud/rain/thunder/fog/snow/moon).
    public static class IconView extends View {
        int code=1,isDay=1;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        public IconView(Context c){super(c);}
        public void set(int code,int isDay){this.code=code;this.isDay=isDay;invalidate();}
        void cloud(Canvas cv,float cx,float cy,float r,int color){
            p.setColor(color);
            cv.drawCircle(cx-r*0.55f,cy+r*0.12f,r*0.52f,p);
            cv.drawCircle(cx,cy-r*0.12f,r*0.68f,p);
            cv.drawCircle(cx+r*0.58f,cy+r*0.14f,r*0.5f,p);
            cv.drawRoundRect(new RectF(cx-r*1.05f,cy+r*0.05f,cx+r*1.08f,cy+r*0.62f),r*0.3f,r*0.3f,p);
        }
        void sun(Canvas cv,float cx,float cy,float r){
            p.setColor(0xFFFFD60A);p.setStrokeWidth(r*0.16f);p.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<8;i++){double a=i*Math.PI/4;
                cv.drawLine(cx+(float)Math.cos(a)*r*1.15f,cy+(float)Math.sin(a)*r*1.15f,
                            cx+(float)Math.cos(a)*r*1.5f,cy+(float)Math.sin(a)*r*1.5f,p);}
            p.setColor(0xFFFFD95E);cv.drawCircle(cx,cy,r,p);
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0)return;
            float cx=w/2f,cy=h/2f,r=Math.min(w,h)*0.26f;
            if(code==0||code==1){
                if(isDay==1)sun(cv,cx,cy,r);
                else{p.setColor(0xFFF4F1DE);cv.drawCircle(cx,cy,r*1.05f,p);
                     p.setColor(0xFF33506E);cv.drawCircle(cx+r*0.45f,cy-r*0.3f,r*0.9f,p);}
                if(code==1)cloud(cv,cx+r*0.25f,cy+r*0.75f,r*0.62f,0xFFF2F6FA);
            }else if(code==2){
                if(isDay==1)sun(cv,cx-r*0.55f,cy-r*0.55f,r*0.72f);
                cloud(cv,cx+r*0.15f,cy+r*0.35f,r*0.95f,0xFFF2F6FA);
            }else if(code==3){cloud(cv,cx,cy-r*0.25f,r*0.9f,0xFFC7D3DE);cloud(cv,cx,cy+r*0.4f,r,0xFFF2F6FA);}
            else if(code==45||code==48){
                cloud(cv,cx,cy-r*0.45f,r*0.9f,0xFFE3EAF0);
                p.setColor(0xFFCFD8DC);p.setStrokeWidth(r*0.16f);p.setStrokeCap(Paint.Cap.ROUND);
                for(int i=0;i<3;i++){float y=cy+r*(0.55f+i*0.38f);cv.drawLine(cx-r*0.95f,y,cx+r*0.95f,y,p);}
            }else if(code>=95){
                cloud(cv,cx,cy-r*0.35f,r,0xFF9FB2C4);
                Path bolt=new Path();
                bolt.moveTo(cx+r*0.12f,cy+r*0.25f);bolt.lineTo(cx-r*0.42f,cy+r*1.05f);
                bolt.lineTo(cx-r*0.02f,cy+r*1.05f);bolt.lineTo(cx-r*0.18f,cy+r*1.55f);
                bolt.lineTo(cx+r*0.55f,cy+r*0.62f);bolt.lineTo(cx+r*0.12f,cy+r*0.62f);bolt.close();
                p.setColor(0xFFFFD60A);cv.drawPath(bolt,p);
            }else if((code>=71&&code<=77)||code==85||code==86){
                cloud(cv,cx,cy-r*0.4f,r,0xFFF2F6FA);
                p.setColor(0xFFBFE9FF);
                for(int i=-1;i<=1;i++)cv.drawCircle(cx+i*r*0.65f,cy+r*1.0f,r*0.17f,p);
            }else{
                cloud(cv,cx,cy-r*0.4f,r,0xFFDCE7F0);
                p.setColor(0xFF54B9FF);p.setStrokeWidth(r*0.16f);p.setStrokeCap(Paint.Cap.ROUND);
                int n=(code==65||code==82)?4:3;
                for(int i=0;i<n;i++){float x=cx+(i-(n-1)/2f)*r*0.55f;
                    cv.drawLine(x,cy+r*0.55f,x-r*0.18f,cy+r*1.25f,p);}
            }
        }
    }

    // 4-dot grid menu button (2x2 dots in a dark glass circle).
    public static class MenuDotsView extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        public MenuDotsView(Context c){super(c);}
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0)return;
            float cx=w/2f, cy=h/2f, r=Math.min(w,h)/2f-2;
            p.setColor(Color.argb(140,4,20,38)); cv.drawCircle(cx,cy,r,p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2);
            p.setColor(Color.argb(110,255,255,255)); cv.drawCircle(cx,cy,r-1,p);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
            float d=r*0.34f, dr=r*0.16f;
            cv.drawCircle(cx-d,cy-d,dr,p); cv.drawCircle(cx+d,cy-d,dr,p);
            cv.drawCircle(cx-d,cy+d,dr,p); cv.drawCircle(cx+d,cy+d,dr,p);
        }
    }
}
