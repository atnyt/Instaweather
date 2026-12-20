package com.asif.abohawa;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

// Custom-drawn premium views for the v2.0 AMOLED design. No external libs.
// Pure black background everywhere; cards are near-black #0A0A0C.
public class PremiumViews {
    public static final int CARD_BG = 0xFF0A0A0C;

    // ---------- shared 3D drawing helpers ----------
    static Paint paint(){ return new Paint(Paint.ANTI_ALIAS_FLAG); }

    // Volumetric sphere: radial gradient with highlight offset to top-left.
    static void sphere(Canvas cv, Paint p, float cx, float cy, float r,
                       int hi, int mid, int edge){
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx-r*0.38f, cy-r*0.42f, r*1.55f,
            new int[]{hi, mid, edge}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }
    static void specular(Canvas cv, Paint p, float cx, float cy, float r){
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy, r,
            new int[]{Color.argb(170,255,255,255), Color.argb(0,255,255,255)},
            null, Shader.TileMode.CLAMP));
        cv.save(); cv.scale(1f, 0.62f, cx, cy);
        cv.drawCircle(cx, cy, r, p);
        cv.restore(); p.setShader(null);
    }

    // Full-3D cloud: layered shaded spheres + soft base + drop shadow.
    static void cloud3D(Canvas cv, Paint p, float cx, float cy, float r, boolean dark){
        int hi   = dark ? 0xFFF4F7FA : 0xFFFFFFFF;
        int mid  = dark ? 0xFFC3CFDB : 0xFFE4EBF3;
        int edge = dark ? 0xFF7E93A9 : 0xFFA9BCD2;
        // soft shadow under cloud
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy+r*0.72f, r*1.15f,
            new int[]{Color.argb(90,0,0,0), Color.argb(0,0,0,0)}, null, Shader.TileMode.CLAMP));
        cv.save(); cv.scale(1f, 0.34f, cx, cy+r*0.72f);
        cv.drawCircle(cx, cy+r*0.72f, r*1.15f, p);
        cv.restore(); p.setShader(null);
        // back puffs
        sphere(cv,p,cx-r*0.62f,cy+r*0.10f,r*0.52f,hi,mid,edge);
        sphere(cv,p,cx+r*0.64f,cy+r*0.12f,r*0.50f,hi,mid,edge);
        sphere(cv,p,cx-r*0.28f,cy-r*0.34f,r*0.62f,hi,mid,edge);
        sphere(cv,p,cx+r*0.34f,cy-r*0.26f,r*0.56f,hi,mid,edge);
        // base body with vertical shading (bright top, shaded bottom)
        p.setShader(new LinearGradient(0,cy-r*0.25f,0,cy+r*0.68f,
            new int[]{mid, edge}, null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(new RectF(cx-r*1.08f,cy-r*0.05f,cx+r*1.10f,cy+r*0.66f),
            r*0.36f, r*0.36f, p);
        p.setShader(null);
        // big front puff (the lively face of the cloud)
        sphere(cv,p,cx+r*0.10f,cy+r*0.16f,r*0.66f,hi,mid,edge);
        sphere(cv,p,cx-r*0.58f,cy+r*0.30f,r*0.44f,hi,mid,edge);
        // glossy highlights
        specular(cv,p,cx-r*0.30f,cy-r*0.52f,r*0.34f);
        specular(cv,p,cx+r*0.02f,cy-r*0.06f,r*0.30f);
    }

    // Glossy sun: glow, tapered rays, shaded sphere, specular.
    static void sun3D(Canvas cv, Paint p, float cx, float cy, float r, boolean rays){
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx,cy,r*2.6f,
            new int[]{Color.argb(110,255,190,60), Color.argb(0,255,190,60)},
            null, Shader.TileMode.CLAMP));
        cv.drawCircle(cx,cy,r*2.6f,p); p.setShader(null);
        if(rays){
            p.setColor(0xFFFFB300); p.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<12;i++){
                double a=i*Math.PI/6 + 0.26;
                float len=(i%2==0)?r*0.42f:r*0.28f;
                p.setStrokeWidth(r*0.13f);
                p.setAlpha(i%2==0?235:170);
                cv.drawLine(cx+(float)Math.cos(a)*r*1.18f, cy+(float)Math.sin(a)*r*1.18f,
                            cx+(float)Math.cos(a)*(r*1.18f+len), cy+(float)Math.sin(a)*(r*1.18f+len), p);
            }
            p.setAlpha(255);
        }
        sphere(cv,p,cx,cy,r,0xFFFFF6C9,0xFFFFC93C,0xFFFF8F00);
        specular(cv,p,cx-r*0.34f,cy-r*0.40f,r*0.42f);
    }

    static void moon3D(Canvas cv, Paint p, float cx, float cy, float r){
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx,cy,r*2.4f,
            new int[]{Color.argb(70,200,220,255), Color.argb(0,200,220,255)},
            null, Shader.TileMode.CLAMP));
        cv.drawCircle(cx,cy,r*2.4f,p); p.setShader(null);
        sphere(cv,p,cx,cy,r,0xFFFFFFFF,0xFFE8EDF5,0xFFB9C6D8);
        // craters
        p.setColor(Color.argb(55,140,160,190));
        cv.drawCircle(cx-r*0.25f,cy+r*0.28f,r*0.16f,p);
        cv.drawCircle(cx+r*0.05f,cy+r*0.52f,r*0.11f,p);
        cv.drawCircle(cx-r*0.48f,cy-r*0.05f,r*0.10f,p);
        // crescent shadow (card colour, so it reads as a crescent on the card)
        p.setColor(CARD_BG);
        cv.drawCircle(cx+r*0.52f,cy-r*0.34f,r*0.88f,p);
        specular(cv,p,cx-r*0.45f,cy-r*0.45f,r*0.30f);
    }

    static void drop(Canvas cv, Paint p, float cx, float cy, float r){
        Path path=new Path();
        path.moveTo(cx,cy-r*1.5f);
        path.cubicTo(cx+r*0.95f,cy-r*0.15f,cx+r*0.85f,cy+r*0.75f,cx,cy+r*0.95f);
        path.cubicTo(cx-r*0.85f,cy+r*0.75f,cx-r*0.95f,cy-r*0.15f,cx,cy-r*1.5f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx-r*0.3f,cy-r*0.3f,r*1.9f,
            new int[]{0xFFBDEBFF,0xFF3FA9F5,0xFF1565D8}, new float[]{0f,0.55f,1f},
            Shader.TileMode.CLAMP));
        cv.drawPath(path,p); p.setShader(null);
        specular(cv,p,cx-r*0.28f,cy+r*0.05f,r*0.34f);
    }

    static void bolt(Canvas cv, Paint p, float cx, float cy, float r){
        Path b=new Path();
        b.moveTo(cx+r*0.28f,cy-r*1.15f);
        b.lineTo(cx-r*0.55f,cy+r*0.35f);
        b.lineTo(cx-r*0.05f,cy+r*0.35f);
        b.lineTo(cx-r*0.30f,cy+r*1.35f);
        b.lineTo(cx+r*0.62f,cy-r*0.05f);
        b.lineTo(cx+r*0.10f,cy-r*0.05f);
        b.close();
        p.setStyle(Paint.Style.FILL);
        p.setShadowLayer(r*0.35f,0,0,Color.argb(200,255,190,0));
        p.setShader(new LinearGradient(0,cy-r*1.15f,0,cy+r*1.35f,
            new int[]{0xFFFFF59D,0xFFFFC400,0xFFFF8F00},null,Shader.TileMode.CLAMP));
        cv.drawPath(b,p);
        p.setShader(null); p.clearShadowLayer();
    }

    // ---------- 3D weather icon (hero + hourly + daily) ----------
    public static class IconView extends View {
        int code=1, isDay=1;
        boolean sunset=false;
        final Paint p=paint();
        public IconView(Context c){ super(c); }
        public void set(int code,int isDay){ this.code=code; this.isDay=isDay; this.sunset=false; invalidate(); }
        public void setSunset(){ this.sunset=true; invalidate(); }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float cx=w/2f, cy=h/2f, u=Math.min(w,h);
            if(sunset){
                // Golden sphere sinking, with the small marker triangle below (v7).
                sun3D(cv,p,cx,cy-u*0.10f,u*0.30f,false);
                p.setStyle(Paint.Style.FILL); p.setColor(0xFFFFA000);
                Path tri=new Path();
                tri.moveTo(cx-u*0.10f,cy+u*0.26f);
                tri.lineTo(cx+u*0.10f,cy+u*0.26f);
                tri.lineTo(cx,cy+u*0.44f); tri.close();
                cv.drawPath(tri,p);
                return;
            }
            boolean rain=(code>=51&&code<=67)||(code>=80&&code<=82);
            boolean snow=(code>=71&&code<=77)||code==85||code==86;
            if(code==0){
                if(isDay==1) sun3D(cv,p,cx,cy,u*0.30f,true);
                else moon3D(cv,p,cx,cy,u*0.32f);
            }else if(code==1){
                if(isDay==1) sun3D(cv,p,cx-u*0.10f,cy-u*0.16f,u*0.27f,true);
                else moon3D(cv,p,cx-u*0.10f,cy-u*0.16f,u*0.28f);
                cloud3D(cv,p,cx+u*0.06f,cy+u*0.24f,u*0.30f,false);
            }else if(code==2){
                if(isDay==1) sun3D(cv,p,cx-u*0.20f,cy-u*0.22f,u*0.24f,true);
                else moon3D(cv,p,cx-u*0.20f,cy-u*0.22f,u*0.25f);
                cloud3D(cv,p,cx+u*0.05f,cy+u*0.16f,u*0.36f,false);
            }else if(code==3){
                cloud3D(cv,p,cx-u*0.04f,cy-u*0.16f,u*0.34f,true);
                cloud3D(cv,p,cx+u*0.03f,cy+u*0.14f,u*0.40f,false);
            }else if(code==45||code==48){
                cloud3D(cv,p,cx,cy-u*0.20f,u*0.36f,false);
                p.setStrokeCap(Paint.Cap.ROUND);
                for(int i=0;i<3;i++){
                    float y=cy+u*(0.16f+i*0.16f);
                    float half=u*(0.40f-i*0.07f);
                    p.setShader(new LinearGradient(cx-half,0,cx+half,0,
                        new int[]{Color.argb(0,207,216,220),0xFFCFD8DC,Color.argb(0,207,216,220)},
                        null,Shader.TileMode.CLAMP));
                    p.setStrokeWidth(u*0.07f);
                    cv.drawLine(cx-half,y,cx+half,y,p);
                }
                p.setShader(null);
            }else if(code>=95){
                cloud3D(cv,p,cx,cy-u*0.22f,u*0.38f,true);
                bolt(cv,p,cx,cy+u*0.22f,u*0.24f);
                drop(cv,p,cx-u*0.34f,cy+u*0.30f,u*0.09f);
                drop(cv,p,cx+u*0.36f,cy+u*0.30f,u*0.09f);
            }else if(snow){
                cloud3D(cv,p,cx,cy-u*0.22f,u*0.38f,false);
                p.setColor(0xFFDFF3FF); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(u*0.045f);
                for(int i=-1;i<=1;i++){
                    float fx=cx+i*u*0.30f, fy=cy+u*0.30f, fr=u*0.11f;
                    for(int k=0;k<3;k++){
                        double a=k*Math.PI/3;
                        cv.drawLine(fx-(float)Math.cos(a)*fr,fy-(float)Math.sin(a)*fr,
                                    fx+(float)Math.cos(a)*fr,fy+(float)Math.sin(a)*fr,p);
                    }
                }
            }else if(rain){
                boolean heavy=(code==65||code==82||code==63||code==81);
                boolean drizzle=(code>=51&&code<=57);
                cloud3D(cv,p,cx,cy-u*0.22f,u*0.38f,heavy);
                int n=drizzle?3:(heavy?4:3);
                float dr=drizzle?u*0.07f:u*0.10f;
                for(int i=0;i<n;i++){
                    float x=cx+(i-(n-1)/2f)*u*0.28f;
                    drop(cv,p,x,cy+u*0.30f,dr);
                }
            }else{
                cloud3D(cv,p,cx,cy,u*0.40f,false);
            }
        }
    }

    // ---------- MinuteCast ring: 60 ticks, next 60 minutes ----------
    // Tick colour = precipitation intensity interpolated from the four
    // 15-minute buckets. No rain = dim grey-green (AccuWeather style).
    public static class MinuteRingView extends View {
        double[] buckets=new double[4];
        float progress=1f;
        ValueAnimator anim;
        final Paint p=paint();
        public MinuteRingView(Context c){ super(c); }
        public void setBuckets(double[] b){
            buckets=new double[4];
            if(b!=null) for(int i=0;i<Math.min(4,b.length);i++) buckets[i]=b[i];
            invalidate();
        }
        public void sweepIn(){
            cancelAnim();
            progress=0f;
            anim=ValueAnimator.ofFloat(0f,1f);
            anim.setDuration(950);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener(){
                public void onAnimationUpdate(ValueAnimator a){
                    progress=(Float)a.getAnimatedValue(); invalidate();
                }
            });
            anim.start();
        }
        public void cancelAnim(){ if(anim!=null){ anim.cancel(); anim=null; } progress=1f; }
        double intensityAt(int minute){ // mm per 15 min, interpolated between bucket centres
            double pos=(minute+0.5)/15.0-0.5; // bucket index space, centres at 0,1,2,3
            if(pos<=0) return buckets[0];
            if(pos>=3) return buckets[3];
            int i=(int)Math.floor(pos); double f=pos-i;
            return buckets[i]*(1-f)+buckets[i+1]*f;
        }
        static int tickColor(double mm15){
            if(mm15<0.05) return 0xFF33523F; // dim grey-green: no rain
            if(mm15<0.30) return 0xFF2EE66B; // green: light
            if(mm15<1.00) return 0xFFFFD60A; // yellow: moderate
            if(mm15<2.50) return 0xFFFF8A00; // orange: heavy
            return 0xFFFF3B30;               // red: very heavy
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float cx=w/2f, cy=h/2f;
            float rOut=Math.min(w,h)/2f-4f;
            float tickLen=rOut*0.14f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(2.5f, rOut*0.028f));
            int shown=(int)Math.ceil(progress*60);
            for(int i=0;i<60;i++){
                double a=Math.toRadians(-90+i*6.0); // NOW at top, clockwise
                float cos=(float)Math.cos(a), sin=(float)Math.sin(a);
                double mm=intensityAt(i);
                int col=tickColor(mm);
                float len=tickLen*(mm>=0.05?1.15f:1.0f);
                if(i==0){ col=0xFF2EE66B; len=tickLen*1.3f; } // NOW marker
                p.setColor(col);
                p.setAlpha(i<shown?255:28);
                cv.drawLine(cx+cos*(rOut-len), cy+sin*(rOut-len),
                            cx+cos*rOut, cy+sin*rOut, p);
            }
            p.setAlpha(255);
        }
    }

    // ---------- clean top-bar icons (no circle / blur behind) ----------
    public static class TopIconView extends View {
        public static final int MENU=0, SEARCH=1, DOTS=2, PIN=3;
        int type;
        final Paint p=paint();
        public TopIconView(Context c,int type){ super(c); this.type=type; }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float cx=w/2f, cy=h/2f, u=Math.min(w,h);
            p.setColor(Color.WHITE);
            if(type==MENU){
                // three lines, middle one ending in a small arrowhead (v7)
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(u*0.09f);
                float x0=cx-u*0.30f, x1=cx+u*0.16f;
                cv.drawLine(x0,cy-u*0.24f,x1,cy-u*0.24f,p);
                cv.drawLine(x0,cy+u*0.24f,x1,cy+u*0.24f,p);
                cv.drawLine(x0,cy,cx+u*0.30f,cy,p);
                Path ah=new Path();
                ah.moveTo(cx+u*0.16f,cy-u*0.15f);
                ah.lineTo(cx+u*0.34f,cy);
                ah.lineTo(cx+u*0.16f,cy+u*0.15f);
                p.setStyle(Paint.Style.FILL); cv.drawPath(ah,p);
            }else if(type==SEARCH){
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(u*0.09f);
                cv.drawCircle(cx-u*0.07f,cy-u*0.07f,u*0.26f,p);
                cv.drawLine(cx+u*0.12f,cy+u*0.12f,cx+u*0.34f,cy+u*0.34f,p);
            }else if(type==DOTS){
                p.setStyle(Paint.Style.FILL);
                float d=u*0.20f, dr=u*0.115f;
                cv.drawCircle(cx-d,cy-d,dr,p); cv.drawCircle(cx+d,cy-d,dr,p);
                cv.drawCircle(cx-d,cy+d,dr,p); cv.drawCircle(cx+d,cy+d,dr,p);
            }else if(type==PIN){
                p.setStyle(Paint.Style.FILL);
                Path pin=new Path();
                float r=u*0.30f, top=cy-u*0.38f;
                pin.moveTo(cx,cy+u*0.44f);
                pin.cubicTo(cx-r*1.15f,cy+u*0.05f,cx-r,top,cx,top);
                pin.cubicTo(cx+r,top,cx+r*1.15f,cy+u*0.05f,cx,cy+u*0.44f);
                pin.close();
                cv.drawPath(pin,p);
                p.setColor(Color.BLACK);
                cv.drawCircle(cx,top+r*0.95f,r*0.42f,p);
            }
        }
    }

    // ---------- sunrise / sunset arc ----------
    public static class SunArcView extends View {
        float frac=0.5f; boolean day=true;
        final Paint p=paint();
        public SunArcView(Context c){ super(c); }
        public void set(float f,boolean d){ frac=Math.max(0,Math.min(1,f)); day=d; invalidate(); }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0) return;
            float pad=w*0.08f, base=h*0.82f, top=h*0.16f;
            Path path=new Path();
            path.moveTo(pad,base);
            path.quadTo(w/2f,top-(base-top)*0.55f,w-pad,base);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3f); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(Color.argb(70,255,255,255)); cv.drawPath(path,p);
            PathMeasure pm=new PathMeasure(path,false);
            Path seg=new Path(); pm.getSegment(0,pm.getLength()*frac,seg,true);
            p.setColor(0xFFFFC93C); cv.drawPath(seg,p);
            float[] pos=new float[2]; pm.getPosTan(pm.getLength()*frac,pos,null);
            if(day) sun3D(cv,p,pos[0],pos[1],Math.min(w,h)*0.09f,false);
            else moon3D(cv,p,pos[0],pos[1],Math.min(w,h)*0.09f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f);
            p.setColor(Color.argb(60,255,255,255));
            cv.drawLine(pad*0.4f,base,w-pad*0.4f,base,p);
        }
    }
}
