package com.asif.abohawa;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

// Custom-drawn premium views for v2.1 (approved preview v19): Samsung pure black-white.
// Pure AMOLED #000000 everywhere, monochrome only, no colour anywhere.
public class PremiumViews {
    public static final int CARD_BG = 0xFF111111;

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
        int hi   = dark ? 0xFFF2F2F2 : 0xFFFFFFFF;
        int mid  = dark ? 0xFFCFCFCF : 0xFFE8E8E8;
        int edge = dark ? 0xFF8A8A8A : 0xFFA8A8A8;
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
            new int[]{mid, 0xFF545454}, null, Shader.TileMode.CLAMP));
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

    // Premium sun: NO glow/halo (it looked like a lit square beside the
    // degree), short thin rays only, shaded sphere, small specular.
    static void sun3D(Canvas cv, Paint p, float cx, float cy, float r, boolean rays){
        if(rays){
            p.setStyle(Paint.Style.STROKE);
            p.setColor(0xFFFFFFFF); p.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<8;i++){
                double a=i*Math.PI/4 + 0.39;
                float len=r*0.30f;
                p.setStrokeWidth(Math.max(1.2f,r*0.07f));
                p.setAlpha(215);
                cv.drawLine(cx+(float)Math.cos(a)*r*1.22f, cy+(float)Math.sin(a)*r*1.22f,
                            cx+(float)Math.cos(a)*(r*1.22f+len), cy+(float)Math.sin(a)*(r*1.22f+len), p);
            }
            p.setAlpha(255);
        }
        sphere(cv,p,cx,cy,r,0xFFFFFFFF,0xFFEDEDED,0xFFBDBDBD);
        specular(cv,p,cx-r*0.34f,cy-r*0.40f,r*0.30f);
    }

    static void moon3D(Canvas cv, Paint p, float cx, float cy, float r){
        p.setStyle(Paint.Style.FILL);
        // crescent: clip out the shadow circle, correct on black and on cards
        cv.save();
        Path cut=new Path();
        cut.addCircle(cx+r*0.52f,cy-r*0.34f,r*0.88f,Path.Direction.CW);
        cv.clipOutPath(cut);
        sphere(cv,p,cx,cy,r,0xFFFFFFFF,0xFFE8E8E8,0xFFB5B5B5);
        p.setColor(Color.argb(55,120,120,120));
        cv.drawCircle(cx-r*0.25f,cy+r*0.28f,r*0.16f,p);
        cv.drawCircle(cx+r*0.05f,cy+r*0.52f,r*0.11f,p);
        cv.drawCircle(cx-r*0.48f,cy-r*0.05f,r*0.10f,p);
        specular(cv,p,cx-r*0.45f,cy-r*0.45f,r*0.30f);
        cv.restore();
    }

    // v4.75 Home night palette: crescent soft luminous
    // silver-white #D2D2D2-#DEDEDE (never over-dimmed),
    // v4.76 night cloud soft silver-grey #808080-#ABABAB
    // highlights to #545454-#686868 underside.
    static void moonNight3D(Canvas cv, Paint p, float cx, float cy, float r){
        p.setStyle(Paint.Style.FILL);
        cv.save();
        Path cut=new Path();
        cut.addCircle(cx+r*0.52f,cy-r*0.34f,r*0.88f,Path.Direction.CW);
        cv.clipOutPath(cut);
        sphere(cv,p,cx,cy,r,0xFFDEDEDE,0xFFD2D2D2,0xFFB8B8B8);
        specular(cv,p,cx-r*0.45f,cy-r*0.45f,r*0.30f);
        cv.restore();
    }
    static void cloudNight3D(Canvas cv, Paint p, float cx, float cy, float r){
        int hi=0xFFABABAB, mid=0xFF808080, edge=0xFF686868; // v4.76 silver-grey volume, underside #545454-#686868
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy+r*0.72f, r*1.15f,
            new int[]{Color.argb(90,0,0,0), Color.argb(0,0,0,0)}, null, Shader.TileMode.CLAMP));
        cv.save(); cv.scale(1f, 0.34f, cx, cy+r*0.72f);
        cv.drawCircle(cx, cy+r*0.72f, r*1.15f, p);
        cv.restore(); p.setShader(null);
        sphere(cv,p,cx-r*0.62f,cy+r*0.10f,r*0.52f,hi,mid,edge);
        sphere(cv,p,cx+r*0.64f,cy+r*0.12f,r*0.50f,hi,mid,edge);
        sphere(cv,p,cx-r*0.28f,cy-r*0.34f,r*0.62f,hi,mid,edge);
        sphere(cv,p,cx+r*0.34f,cy-r*0.26f,r*0.56f,hi,mid,edge);
        p.setShader(new LinearGradient(0,cy-r*0.25f,0,cy+r*0.68f,
            new int[]{mid, edge}, null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(new RectF(cx-r*1.08f,cy-r*0.05f,cx+r*1.10f,cy+r*0.66f),
            r*0.36f, r*0.36f, p);
        p.setShader(null);
        sphere(cv,p,cx+r*0.10f,cy+r*0.16f,r*0.66f,hi,mid,edge);
        sphere(cv,p,cx-r*0.58f,cy+r*0.30f,r*0.44f,hi,mid,edge);
    }

    // ---------- real phase moon (Salat panel line) ----------
    // Compact living moon: the disk is rendered once into a cached
    // bitmap (per-pixel sphere shading, supersampled 2x), so the lit
    // area is exactly the illuminated fraction the text shows, the
    // terminator is the true ellipse, waxing lights the right side
    // and waning the left (northern hemisphere). Maria sit at their
    // real places and are clipped by the same shading, so a mare on
    // the dark side only shows as faint earthshine. The same face
    // always faces us: no rotation, ever. Only the soft white glow
    // breathes with the gallop cycle, drawn as a RadialGradient each frame - no
    // BlurMaskFilter, no shadow layer - and only this view redraws.
    public static class MoonView extends View{
        double illum=1; boolean waxing=true;
        float glow=0.5f;
        float gallop=0f;
        // v4.15: grass sway runs at 70% of gallop speed (30% slower),
        // accumulated continuously so the loop never jumps.
        float grassPhase=0f, lastGallop=-1f;
        ValueAnimator anim=null;
        Bitmap cache=null; int cacheSize=0;
        // v4.13 M11: reused draw objects + precomputed grass
        // params. Same values, same order, same pixels; only
        // per-frame allocation is removed.
        final Path grassPath=new Path();
        final Path clipPath=new Path();
        final Rect horseSrc=new Rect();
        final RectF horseDst=new RectF();
        float[][] grassParams=null;
        int glowA0=-1, glowA1=-1, glowSize=0;
        float glowCx=-1, glowCy=-1;
        RadialGradient glowShader=null;
        double cacheIllum=-1; boolean cacheWaxing=true;
        final Paint p=paint();
        public MoonView(Context c){ super(c); }
        public void setPhase(double illum,boolean waxing){
            this.illum=Math.max(0,Math.min(1,illum));
            this.waxing=waxing;
            invalidate();
        }
        public void startBreathing(){
            if(anim!=null) return;
            anim=ValueAnimator.ofFloat(0f,1f);
            anim.setDuration(900); // preview speed, 12 frames
            anim.setInterpolator(new android.view.animation.LinearInterpolator()); // nonstop, no pause
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener(){
                public void onAnimationUpdate(ValueAnimator a){
                    gallop=(Float)a.getAnimatedValue();
                    if(lastGallop>=0f){
                        float delta=gallop-lastGallop;
                        if(delta<0f) delta+=1f;
                        grassPhase=(grassPhase+delta*0.7f)%1f;
                    }
                    lastGallop=gallop;
                    glow=0.5f+0.5f*(float)Math.sin(gallop*Math.PI*0.64);
                    invalidate(0,0,getWidth(),getHeight()); // moon rect only
                }});
            anim.start();
        }
        public void stopBreathing(){
            if(anim!=null){ anim.cancel(); anim=null; }
            lastGallop=-1f;
            glow=0.5f;
        }
        protected void onDetachedFromWindow(){
            stopBreathing();
            super.onDetachedFromWindow();
        }
        // Maria {x,y,rx,ry} in disk radii, north up, as seen from the
        // northern hemisphere: Imbrium NW, Serenitatis NE,
        // Tranquillitatis E, Nubium SW. Tycho is the bright point S.
        static final float[][] MARIA={
            {-0.23f,-0.54f,0.30f,0.24f},
            { 0.27f,-0.47f,0.19f,0.17f},
            { 0.52f,-0.15f,0.25f,0.21f},
            {-0.27f, 0.36f,0.21f,0.19f}};
        static float smooth(float a,float b,float x){
            float t=Math.max(0,Math.min(1,(x-a)/(b-a)));
            return t*t*(3-2*t);
        }
        Bitmap renderDisk(int size){
            int ss=2, n=size*ss;
            int[] px=new int[n*n];
            double sx=WeatherEngine.moonSunX(illum,waxing);
            double sz=WeatherEngine.moonSunZ(illum);
            // Disk fills 82% of the view; the rest is room for glow.
            double r=n*0.41, cx=n/2.0, cy=n/2.0;
            for(int y=0;y<n;y++)for(int x=0;x<n;x++){
                double nx=(x+0.5-cx)/r, ny=(y+0.5-cy)/r;
                double d2=nx*nx+ny*ny;
                if(d2>=1){ px[y*n+x]=0; continue; }
                double nz=Math.sqrt(1-d2);
                // Albedo: bright highlands, darker maria, bright Tycho.
                double albedo=0.92;
                for(float[] mare:MARIA){
                    double ex=(nx-mare[0])/mare[2], ey=(ny-mare[1])/mare[3];
                    double dist=Math.sqrt(ex*ex+ey*ey);
                    albedo*=1-0.32*smooth(1.18f,0.30f,(float)dist);
                }
                double tx=nx+0.14, ty=ny-0.69;
                double td=Math.sqrt(tx*tx+ty*ty);
                albedo+=0.30*smooth(0.06f,0.015f,(float)td); // Tycho point
                albedo+=0.06*smooth(0.40f,0.05f,(float)td); // its rays
                if(albedo>1.15) albedo=1.15;
                double diffuse=nx*sx+nz*sz; // sun has no y tilt here
                double lit=smooth(-0.035f,0.035f,(float)diffuse);
                // Lit side: compressed diffuse (the real Moon is fairly
                // even) + limb darkening toward the edge.
                double shade=(0.63+0.34*Math.max(0,diffuse)) // v3.33: a little brighter, not much
                    *(0.78+0.22*nz);
                double bright=albedo*shade;
                // Dark side: faint earthshine, maria barely visible.
                double dark=(0.55+0.45*albedo)*0.075*(0.7+0.3*nz);
                double v=dark+(bright-dark)*lit;
                int g=(int)Math.round(Math.max(0,Math.min(1,v))*255);
                // Soft rim so the disk edge is not a hard pixel step.
                int a=(int)Math.round(255*smooth(1.0f,0.965f,(float)Math.sqrt(d2)));
                px[y*n+x]=Color.argb(a,g,g,g);
            }
            Bitmap big=Bitmap.createBitmap(px,n,n,Bitmap.Config.ARGB_8888);
            Bitmap small=Bitmap.createScaledBitmap(big,size,size,true);
            if(small!=big) big.recycle();
            return small;
        }

        // Pure-black galloping horse low in the moon disk, as in the
        // approved preview: no grass, no extra decoration. 12-frame
        // sprite cycle, only while the Salat panel is open
        // (start/stopBreathing), so it never runs in the background.
        static Bitmap horseSheetCache=null;
        Bitmap horseSheet=null;
        void drawHorse(Canvas cv,float cx,float cy,float r){
            if(horseSheet==null){
                synchronized(MoonView.class){
                    if(horseSheetCache==null){
                        byte[] raw=android.util.Base64.decode(
                            HorseSprite.b64(),android.util.Base64.DEFAULT);
                        horseSheetCache=BitmapFactory
                            .decodeByteArray(raw,0,raw.length);
                    }
                    horseSheet=horseSheetCache;
                }
                if(horseSheet==null) return;
            }
            // Realistic grass clusters, swaying left, slow.
            float ph=grassPhase*(float)(Math.PI*2);
            p.setShader(null);
            p.setColor(0xFF000000);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            float groundY=cy+r*0.62f;
            if(grassParams==null){
                float[] tufts={-0.58f,-0.30f,0.08f,0.42f};
                grassParams=new float[36][4];
                java.util.Random rnd=new java.util.Random(7);
                int n=0;
                for(int i=0;i<tufts.length;i++){
                    for(int k=0;k<9;k++){
                        // Raw values; per-frame math below is the
                        // exact original expression/order.
                        grassParams[n][0]=tufts[i];
                        grassParams[n][1]=rnd.nextFloat();
                        grassParams[n][2]=rnd.nextFloat();
                        grassParams[n][3]=rnd.nextFloat();
                        n++;
                    }
                }
            }
            p.setStrokeWidth(r*0.02f);
            for(int i=0;i<grassParams.length;i++){
                float gx=cx+grassParams[i][0]*r
                    +(grassParams[i][1]-0.5f)*r*0.18f;
                float gh=r*(0.16f+grassParams[i][2]*0.14f);
                float sway=-r*0.11f+(float)Math.sin(
                    ph+grassParams[i][3]*6.28f)*r*0.08f;
                grassPath.reset();
                grassPath.moveTo(gx,groundY);
                grassPath.quadTo(gx+sway*0.5f,groundY-gh*0.6f,
                    gx+sway,groundY-gh);
                cv.drawPath(grassPath,p);
            }
            // Real gallop frames: same horse, legs truly run.
            int frame=(int)(gallop*12)%12;
            int fw=horseSheet.getWidth()/12, fh=horseSheet.getHeight();
            float w=r*2.10f, h=w*fh/fw;
            horseSrc.set(frame*fw,0,(frame+1)*fw,fh);
            horseDst.set(cx-w/2f,cy+r*0.16f-h/2f,
                         cx+w/2f,cy+r*0.16f+h/2f);
            Rect src=horseSrc; RectF dst=horseDst;
            p.setStyle(Paint.Style.FILL);
            p.setFilterBitmap(true);
            p.setAlpha(255);
            cv.drawBitmap(horseSheet,src,dst,p);
            p.setStyle(Paint.Style.FILL);
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight();
            if(w==0||h==0) return;
            int size=Math.min(w,h);
            float cx=w/2f, cy=h/2f;
            // Breathing glow: strength follows how much moon is lit,
            // so a new moon barely glows and a full moon glows most.
            float strength=(0.25f+0.75f*(float)illum)*(0.55f+0.45f*glow);
            int a0=(int)(58*strength), a1=(int)(20*strength); // v3.33 slight lift
            p.setStyle(Paint.Style.FILL);
            if(glowShader==null||glowA0!=a0||glowA1!=a1
                    ||glowSize!=size||glowCx!=cx||glowCy!=cy){
                glowShader=new RadialGradient(cx,cy,size*0.5f,
                    new int[]{Color.argb(a0,255,255,255),
                              Color.argb(a1,255,255,255),
                              Color.argb(0,255,255,255)},
                    new float[]{0f,0.62f,1f},Shader.TileMode.CLAMP);
                glowA0=a0; glowA1=a1; glowSize=size;
                glowCx=cx; glowCy=cy;
            }
            p.setShader(glowShader);
            cv.drawCircle(cx,cy,size*0.5f,p);
            p.setShader(null);
            if(cache==null||cacheSize!=size
               ||Math.abs(cacheIllum-illum)>0.0005||cacheWaxing!=waxing){
                Bitmap fresh=renderDisk(size);
                if(cache!=null) cache.recycle();
                cache=fresh; cacheSize=size;
                cacheIllum=illum; cacheWaxing=waxing;
            }
            p.setFilterBitmap(true);
            cv.drawBitmap(cache,cx-size/2f,cy-size/2f,p);
            cv.save();
            clipPath.reset();
            clipPath.addCircle(cx,cy,size*0.41f,Path.Direction.CW);
            cv.clipPath(clipPath);
            drawHorse(cv,cx,cy,size*0.41f);
            cv.restore();
        }
    }

    static void drop(Canvas cv, Paint p, float cx, float cy, float r){
        Path path=new Path();
        path.moveTo(cx,cy-r*1.5f);
        path.cubicTo(cx+r*0.95f,cy-r*0.15f,cx+r*0.85f,cy+r*0.75f,cx,cy+r*0.95f);
        path.cubicTo(cx-r*0.85f,cy+r*0.75f,cx-r*0.95f,cy-r*0.15f,cx,cy-r*1.5f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx-r*0.3f,cy-r*0.3f,r*1.9f,
            new int[]{0xFFFFFFFF,0xFFD9D9D9,0xFF9E9E9E}, new float[]{0f,0.55f,1f},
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
        p.setShader(new LinearGradient(0,cy-r*1.15f,0,cy+r*1.35f,
            new int[]{0xFFFFFFFF,0xFFE8E8E8,0xFFBDBDBD},null,Shader.TileMode.CLAMP));
        cv.drawPath(b,p);
        p.setShader(null);
    }

    // ---------- 3D weather icon (hero + hourly + daily) ----------
    public static class IconView extends View {
        int code=1, isDay=1;
        boolean sunset=false, sunrise=false;
        boolean heroNight=false, homeNight=false;
        public void setHeroNight(boolean v){ heroNight=v; }
        public void setHomeNight(boolean v){ homeNight=v; }
        final Paint p=paint();
        public IconView(Context c){ super(c); }
        public void set(int code,int isDay){ this.code=code; this.isDay=isDay; this.sunset=false; this.sunrise=false; invalidate(); }
        public void setSunset(){ this.sunset=true; this.sunrise=false; invalidate(); }
        public void setSunrise(){ this.sunrise=true; this.sunset=false; invalidate(); }

        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            // Respect padding: 44dp touch target, only ~18dp visual glyph.
            float cx=w/2f, cy=h/2f;
            float u=Math.min(w-getPaddingLeft()-getPaddingRight(),h-getPaddingTop()-getPaddingBottom());
            if(u<=0) u=Math.min(w,h);
            if(sunset||sunrise){
                // Half sun on the horizon (not a plain ball): upper semicircle
                // with short rays above, horizon line, small arrow down (set)
                // or up (rise).
                float horizon=cy+u*0.16f, r=u*0.27f;
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(0xFFFFFFFF); p.setStrokeWidth(Math.max(1.2f,u*0.045f));
                for(int i=0;i<5;i++){
                    double a=Math.PI*(0.12+0.19*i); // upper half only
                    float x0=cx-(float)Math.cos(a)*r*1.25f, y0=horizon-(float)Math.sin(a)*r*1.25f;
                    float x1=cx-(float)Math.cos(a)*r*1.52f, y1=horizon-(float)Math.sin(a)*r*1.52f;
                    p.setAlpha(215); cv.drawLine(x0,y0,x1,y1,p);
                }
                p.setAlpha(255);
                cv.save();
                cv.clipRect(cx-u*0.5f,cy-u*0.5f,cx+u*0.5f,horizon);
                sphere(cv,p,cx,horizon,r,0xFFFFFFFF,0xFFEDEDED,0xFFBDBDBD);
                specular(cv,p,cx-r*0.34f,horizon-r*0.55f,r*0.28f);
                cv.restore();
                // horizon
                p.setStyle(Paint.Style.STROKE); p.setColor(0xFFFFFFFF);
                p.setStrokeWidth(Math.max(1.4f,u*0.05f));
                cv.drawLine(cx-u*0.42f,horizon,cx+u*0.42f,horizon,p);
                // arrow: down for sunset, up for sunrise
                float ay0=horizon+u*0.10f, ay1=horizon+u*0.34f;
                p.setStrokeWidth(Math.max(1.3f,u*0.045f));
                if(sunset){
                    cv.drawLine(cx,ay0,cx,ay1,p);
                    cv.drawLine(cx-u*0.09f,ay1-u*0.11f,cx,ay1,p);
                    cv.drawLine(cx+u*0.09f,ay1-u*0.11f,cx,ay1,p);
                }else{
                    cv.drawLine(cx,ay1,cx,ay0,p);
                    cv.drawLine(cx-u*0.09f,ay0+u*0.11f,cx,ay0,p);
                    cv.drawLine(cx+u*0.09f,ay0+u*0.11f,cx,ay0,p);
                }
                return;
            }
            // v4.74 Home night: cloudy/partly/clear always
            // moon/moon+cloud at night, never bright day cloud.
            int code=this.code;
            if((homeNight||heroNight)&&isDay==0&&code==3) code=2;
            boolean homeNightStyle=(homeNight||heroNight)&&isDay==0;
            boolean rain=(code>=51&&code<=67)||(code>=80&&code<=82);
            boolean snow=(code>=71&&code<=77)||code==85||code==86;
            if(code==0){
                if(isDay==1) sun3D(cv,p,cx,cy,u*0.27f,true);
                else if(homeNightStyle) moonNight3D(cv,p,cx,cy,u*0.29f); else moon3D(cv,p,cx,cy,u*0.29f);
            }else if(code==1){
                if(isDay==1) sun3D(cv,p,cx-u*0.10f,cy-u*0.16f,u*0.27f,true);
                else if(homeNightStyle) moonNight3D(cv,p,cx-u*0.10f,cy-u*0.16f,u*0.28f); else moon3D(cv,p,cx-u*0.10f,cy-u*0.16f,u*0.28f);
                if(homeNightStyle) cloudNight3D(cv,p,cx+u*0.06f,cy+u*0.24f,u*0.30f); else cloud3D(cv,p,cx+u*0.06f,cy+u*0.24f,u*0.30f,false);
            }else if(code==2){
                if(isDay==1) sun3D(cv,p,cx-u*0.20f,cy-u*0.22f,u*0.24f,true);
                else if(homeNightStyle) moonNight3D(cv,p,cx-u*0.20f,cy-u*0.22f,u*0.25f); else moon3D(cv,p,cx-u*0.20f,cy-u*0.22f,u*0.25f);
                if(homeNightStyle) cloudNight3D(cv,p,cx+u*0.05f,cy+u*0.16f,u*0.36f); else cloud3D(cv,p,cx+u*0.05f,cy+u*0.16f,u*0.36f,false);
            }else if(code==3){
                cloud3D(cv,p,cx-u*0.04f,cy-u*0.16f,u*0.34f,true);
                cloud3D(cv,p,cx+u*0.03f,cy+u*0.14f,u*0.40f,false);
            }else if(code==45||code==48){
                if(homeNightStyle) cloudNight3D(cv,p,cx,cy-u*0.20f,u*0.36f); else cloud3D(cv,p,cx,cy-u*0.20f,u*0.36f,false);
                p.setStrokeCap(Paint.Cap.ROUND);
                for(int i=0;i<3;i++){
                    float y=cy+u*(0.16f+i*0.16f);
                    float half=u*(0.40f-i*0.07f);
                    p.setShader(new LinearGradient(cx-half,0,cx+half,0,
                        new int[]{Color.argb(0,230,230,230),0xFFE6E6E6,Color.argb(0,230,230,230)},
                        null,Shader.TileMode.CLAMP));
                    p.setStrokeWidth(u*0.07f);
                    cv.drawLine(cx-half,y,cx+half,y,p);
                }
                p.setShader(null);
            }else if(code>=95){
                if(homeNightStyle) cloudNight3D(cv,p,cx,cy-u*0.22f,u*0.38f); else cloud3D(cv,p,cx,cy-u*0.22f,u*0.38f,true);
                bolt(cv,p,cx,cy+u*0.22f,u*0.24f);
                drop(cv,p,cx-u*0.34f,cy+u*0.30f,u*0.09f);
                drop(cv,p,cx+u*0.36f,cy+u*0.30f,u*0.09f);
            }else if(snow){
                if(homeNightStyle) cloudNight3D(cv,p,cx,cy-u*0.22f,u*0.38f); else cloud3D(cv,p,cx,cy-u*0.22f,u*0.38f,false);
                p.setColor(0xFFFFFFFF); p.setStrokeCap(Paint.Cap.ROUND);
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
                if(homeNightStyle) cloudNight3D(cv,p,cx,cy-u*0.22f,u*0.38f); else cloud3D(cv,p,cx,cy-u*0.22f,u*0.38f,heavy);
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
        boolean emergencyNow=false; // storm / heavy wind / sudden temp: changed ticks premium red
        float progress=1f;
        float sheenDeg=0f; // rotating 3D light layer (60s per turn)
        float ringDeg=0f; // whole graph rotates very slowly (180s per
        // turn), ticks + NOW Rain tick + drop + data rotate together,
        // exactly as approved in v3.1. Colours/alphas are the original
        // pre-v4.98 values; only the rotation was restored.
        static float lastRingDeg=0f; // survive refreshUi rebuilds: the
        // new ring resumes at the same angle instead of jumping to top
        boolean rotationWanted=false;
        final RectF ringOval=new RectF();
        final Path dropPath=new Path();
        static final Typeface RAIN_TF=
            Typeface.create("sans-serif-medium",Typeface.NORMAL);
        ValueAnimator anim, rotAnim;
        long lastRotDraw=0;
        final Paint p=paint();
        public MinuteRingView(Context c){ super(c);
            ringDeg=lastRingDeg; sheenDeg=(ringDeg*3f)%360f; }
        public void setEmergency(boolean e){ emergencyNow=e; invalidate(); }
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
        public void cancelAnim(){ if(anim!=null){ anim.cancel(); anim=null; } progress=1f; stopRotation(); }
        // Whole graph rotates very slowly: 180s per full turn, light
        // layer 60s per turn (sheen = 3x ring angle, continuous, no
        // jump back at 60s). Clockwise order of the minutes stays true
        // because every tick rotates by the same ringDeg.
        public void startRotation(){
            rotationWanted=true;
            if(rotAnim!=null) return;
            rotAnim=ValueAnimator.ofFloat(0f,360f);
            rotAnim.setDuration(180000);
            rotAnim.setRepeatCount(ValueAnimator.INFINITE);
            rotAnim.setInterpolator(new android.view.animation.LinearInterpolator());
            rotAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener(){
                public void onAnimationUpdate(ValueAnimator a){
                    ringDeg=(Float)a.getAnimatedValue();
                    sheenDeg=(ringDeg*3f)%360f;
                    lastRingDeg=ringDeg;
                    long now=System.currentTimeMillis();
                    if(now-lastRotDraw>=50){ lastRotDraw=now; invalidate(); } // ~20fps, no lag/battery drain
                }
            });
            rotAnim.start();
            // Resume at the preserved angle, not back at the top.
            rotAnim.setCurrentPlayTime((long)(ringDeg/360f*180000f));
        }
        public void stopRotation(){
            rotationWanted=false;
            if(rotAnim!=null){ rotAnim.cancel(); rotAnim=null; }
        }
        protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            if(rotationWanted) startRotation(); // reattach must not kill it
        }
        protected void onDetachedFromWindow(){
            if(anim!=null){ anim.cancel(); anim=null; }
            // Cancel the animator but keep rotationWanted + lastRingDeg,
            // so a reattach/rebuild resumes instead of staying stopped.
            if(rotAnim!=null){ rotAnim.cancel(); rotAnim=null; }
            super.onDetachedFromWindow();
        }
        double intensityAt(int minute){ // mm per 15 min, interpolated between bucket centres
            double pos=(minute+0.5)/15.0-0.5; // bucket index space, centres at 0,1,2,3
            if(pos<=0) return buckets[0];
            if(pos>=3) return buckets[3];
            int i=(int)Math.floor(pos); double f=pos-i;
            return buckets[i]*(1-f)+buckets[i+1]*f;
        }
        private static final java.util.HashMap<Integer,LinearGradient>
            CAPSULE_CACHE=new java.util.HashMap<>();
        static LinearGradient capsuleShader(int col, float tw){
            int key=col*31+(int)(tw*10);
            LinearGradient g=CAPSULE_CACHE.get(key);
            if(g==null){
                int r=(col>>16)&255, gg=(col>>8)&255, b=col&255;
                int dark=0xFF000000|((int)(r*0.55f)<<16)
                    |((int)(gg*0.55f)<<8)|(int)(b*0.55f);
                int shine=0xFF000000|(Math.min(255,(int)(r*1.28f))<<16)
                    |(Math.min(255,(int)(gg*1.28f))<<8)
                    |Math.min(255,(int)(b*1.28f));
                g=new LinearGradient(-tw/2f,0,tw/2f,0,
                    new int[]{col,shine,col,dark},
                    new float[]{0f,0.25f,0.55f,1f}, Shader.TileMode.CLAMP);
                CAPSULE_CACHE.put(key,g);
            }
            return g;
        }
        static int tickColor(double mm15){
            // Monochrome intensity scale (v19): brighter white = heavier rain.
            if(mm15<0.05) return 0xFF3A3A3A; // dim grey: no rain
            if(mm15<0.30) return 0xFF5A5A5A; // grey: light
            if(mm15<1.00) return 0xFF828282; // light grey: moderate
            // v4.90 restored: heavy rain (>=1.0mm/15min) ticks are
            // premium red even without an emergency.
            return 0xFFB03A2E;               // soft red: heavy
        }

        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float cx=w/2f, cy=h/2f;
            float rOut=Math.min(w,h)/2f-10f; // room for NOW dot
            float tickLen=rOut*0.16f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(3f, rOut*0.039f));
            int shown=(int)Math.ceil(progress*60);
            boolean anyRain=false;
            for(double v:buckets) if(v>=0.05) anyRain=true;
            // 3D light layer behind ticks: soft rotating sheen arc.
            float ringR=rOut-tickLen/2f;
            RectF oval=ringOval; oval.set(cx-ringR,cy-ringR,cx+ringR,cy+ringR);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(tickLen*1.5f);
            // v3.77 emergency ring red glow behind ticks.
            if(emergencyNow){
                p.setColor(0xFFFF453A); p.setAlpha(46);
                cv.drawArc(oval,0f,360f,false,p);
                p.setAlpha(80);
                cv.drawArc(oval,sheenDeg-90f,110f,false,p);
            }
            p.setColor(Color.WHITE); p.setAlpha(14);
            cv.drawArc(oval,sheenDeg-90f,110f,false,p);
            p.setAlpha(26);
            cv.drawArc(oval,sheenDeg-55f,45f,false,p);
            p.setStrokeWidth(Math.max(3f, rOut*0.055f));
            for(int i=0;i<60;i++){
                double a=Math.toRadians(-90+ringDeg+i*6.0); // NOW tick + data rotate together, clockwise order true
                float cos=(float)Math.cos(a), sin=(float)Math.sin(a);
                double mm=intensityAt(i);
                int col=tickColor(mm);
                // Emergency: ONLY the changed ticks turn premium red.
                // Heavy rain minutes, or (storm/wind/sudden temp now) the
                // rain minutes; if none, the current 15-min bucket.
                if(emergencyNow && (mm>=0.05 || (!anyRain && i<15))) // emergency widens red to all rain ticks
                    col=0xFFFF453A; // premium red emergency
                float len=tickLen*(mm>=0.05?1.15f:1.0f);
                // NOW marker = longer tick only; colour stays the TRUE rain
                // intensity (white would falsely mean heaviest rain).
                if(i==0){ len=tickLen*1.45f; }
                // 3D depth: soft dark shadow tick behind, white glow on bright ticks
                p.setColor(Color.BLACK); p.setAlpha(i<shown?160:0);
                cv.drawLine(cx+cos*(rOut-len)+1.5f, cy+sin*(rOut-len)+2f,
                            cx+cos*rOut+1.5f, cy+sin*rOut+2f, p);
                // Capsule tick: same size/colour, edges same colour
                // slightly darker, centre exact colour. No light.
                float tw=Math.max(3f, rOut*0.055f);
                cv.save();
                cv.translate(cx+cos*(rOut-len/2f), cy+sin*(rOut-len/2f));
                cv.rotate((float)Math.toDegrees(a)+90f);
                p.setStyle(Paint.Style.FILL);
                p.setShader(capsuleShader(col, tw));
                p.setAlpha(i<shown?255:28);
                float tot=len+rOut*0.039f;
                cv.drawRoundRect(-tw/2f, -tot/2f, tw/2f, tot/2f,
                        tw/2f, tw/2f, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                cv.restore();
            }
            // "Rain" INSIDE the NOW tick only: tick size/design unchanged,
            // text height fits within the tick width, written along the
            // tick length. No rain icon inside the tick.
            {
                double a0=Math.toRadians(-90+ringDeg);
                float cos0=(float)Math.cos(a0), sin0=(float)Math.sin(a0);
                float len0=tickLen*1.45f;
                float mx=cx+cos0*(rOut-len0/2f), my=cy+sin0*(rOut-len0/2f);
                float tw=Math.max(3f,rOut*0.034f); // tick stroke width
                cv.save(); cv.rotate(ringDeg,mx,my);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setAlpha(255);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTypeface(RAIN_TF);
                p.setTextSize(tw*0.98f); // fits inside tick width
                // Rotate so letters run along the tick (radial direction),
                // centred on the tick: nothing spills outside the tick.
                cv.save(); cv.rotate(90,mx,my);
                Paint.FontMetrics fm=p.getFontMetrics();
                cv.drawText("Rain",mx,my-(fm.ascent+fm.descent)/2f,p);
                cv.restore();
                cv.restore();
            }
            // NOW marker: the white dot at the tick base/tip is now a
            // white water-drop (panir fota) icon, same place, same size,
            // tip pointing outward along the tick.
            {
                double na=Math.toRadians(-90+ringDeg);
                float dx=cx+(float)Math.cos(na)*(rOut+6f);
                float dy=cy+(float)Math.sin(na)*(rOut+6f);
                float dr=Math.max(4.5f,rOut*0.032f); // bigger, like the old dot
                cv.save(); cv.rotate(ringDeg,dx,dy);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setAlpha(255);
                Path drop=dropPath; drop.reset();
                drop.moveTo(dx,dy-dr); // tip outward (up at ringDeg=0)
                drop.cubicTo(dx+dr*0.85f,dy-dr*0.1f,dx+dr*0.75f,dy+dr*0.75f,dx,dy+dr*0.85f);
                drop.cubicTo(dx-dr*0.75f,dy+dr*0.75f,dx-dr*0.85f,dy-dr*0.1f,dx,dy-dr);
                drop.close(); cv.drawPath(drop,p);
                cv.restore();
            }
            p.setAlpha(255);
        }
    }

    // ---------- clean top-bar icons (no circle / blur behind) ----------
    public static class TopIconView extends View {
        public static final int MENU=0, SEARCH=1, DOTS=2, PIN=3, PLUS=4;
        int type; int tint=Color.WHITE;
        final Paint p=paint();
        public TopIconView(Context c,int type){ super(c); this.type=type; }
        public void setTint(int c){ tint=c; invalidate(); }

        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            // Respect padding: 44dp touch target, only ~18dp visual glyph.
            float cx=w/2f, cy=h/2f;
            float u=Math.min(w-getPaddingLeft()-getPaddingRight(),h-getPaddingTop()-getPaddingBottom());
            if(u<=0) u=Math.min(w,h);
            p.setColor(tint);
            if(type==MENU){
                // three lines, middle one ending in a small arrowhead (v7)
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(u*0.083f); // ~1.5dp at 18dp visual
                float x0=cx-u*0.42f, x1=cx+u*0.42f;
                cv.drawLine(x0,cy-u*0.30f,x1,cy-u*0.30f,p);
                cv.drawLine(x0,cy+u*0.30f,x1,cy+u*0.30f,p);
                cv.drawLine(x0,cy,x1,cy,p);
            }else if(type==PLUS){
                // xoss premium plus: thin white lines, soft glow, tiny dot centre
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(u*0.10f); p.setColor(Color.argb(70,255,255,255));
                cv.drawLine(cx-u*0.36f,cy,cx+u*0.36f,cy,p);
                cv.drawLine(cx,cy-u*0.36f,cx,cy+u*0.36f,p);
                p.setStrokeWidth(u*0.065f); p.setColor(Color.WHITE);
                cv.drawLine(cx-u*0.36f,cy,cx+u*0.36f,cy,p);
                cv.drawLine(cx,cy-u*0.36f,cx,cy+u*0.36f,p);
            }else if(type==SEARCH){
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(u*0.075f);
                cv.drawCircle(cx-u*0.08f,cy-u*0.08f,u*0.30f,p);
                cv.drawLine(cx+u*0.14f,cy+u*0.14f,cx+u*0.38f,cy+u*0.38f,p); // short handle
            }else if(type==DOTS){
                p.setStyle(Paint.Style.FILL);
                float d=u*0.26f, dr=u*0.11f; // tiny premium dots
                cv.drawCircle(cx-d,cy-d,dr,p); cv.drawCircle(cx+d,cy-d,dr,p);
                cv.drawCircle(cx-d,cy+d,dr,p); cv.drawCircle(cx+d,cy+d,dr,p);
            }else if(type==PIN){
                p.setStyle(Paint.Style.FILL);
                Path pin=new Path();
                float r=u*0.32f, top=cy-u*0.42f;
                pin.moveTo(cx,cy+u*0.46f);
                pin.cubicTo(cx-r*1.15f,cy+u*0.05f,cx-r,top,cx,top);
                pin.cubicTo(cx+r,top,cx+r*1.15f,cy+u*0.05f,cx,cy+u*0.46f);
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
        final Path arcPath=new Path(), segPath=new Path();
        final float[] posTan=new float[2];
        public SunArcView(Context c){ super(c); }
        public void set(float f,boolean d){ frac=Math.max(0,Math.min(1,f)); day=d; invalidate(); }

        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0) return;
            float pad=w*0.08f, base=h*0.82f, top=h*0.16f;
            Path path=arcPath; path.reset();
            path.moveTo(pad,base);
            path.quadTo(w/2f,top-(base-top)*0.55f,w-pad,base);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3f); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(Color.argb(70,255,255,255)); cv.drawPath(path,p);
            PathMeasure pm=new PathMeasure(path,false);
            Path seg=segPath; seg.reset();
            pm.getSegment(0,pm.getLength()*frac,seg,true);
            p.setColor(0xFFFFFFFF); cv.drawPath(seg,p);
            float[] pos=posTan; pm.getPosTan(pm.getLength()*frac,pos,null);
            if(day) sun3D(cv,p,pos[0],pos[1],Math.min(w,h)*0.09f,false);
            else moon3D(cv,p,pos[0],pos[1],Math.min(w,h)*0.09f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f);
            p.setColor(Color.argb(60,255,255,255));
            cv.drawLine(pad*0.4f,base,w-pad*0.4f,base,p);
        }
    }

    // ---------- multi-day temperature range bar (monochrome) ----------
    public static class RangeBarView extends View {
        double lo, hi, wMin, wMax;
        final Paint p=paint();
        public RangeBarView(Context c){ super(c); }
        public void set(double lo,double hi,double wMin,double wMax){
            this.lo=lo; this.hi=hi; this.wMin=wMin; this.wMax=wMax; invalidate();
        }

        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float cy=h/2f, th=Math.max(3f,h*0.42f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF222222);
            cv.drawRoundRect(new RectF(0,cy-th/2,w,cy+th/2),th/2,th/2,p);
            double span=Math.max(1.0,wMax-wMin);
            float x0=(float)((lo-wMin)/span)*w, x1=(float)((hi-wMin)/span)*w;
            x0=Math.max(0,Math.min(w,x0));
            x1=Math.max(0,Math.min(w,x1));
            if(x1<x0){ float t=x0; x0=x1; x1=t; }
            if(x1-x0<th){ x1=Math.min(w,x0+th); x0=Math.max(0,x1-th); }
            p.setColor(0xFFEDEDED); // v4.75 solid range segment
            cv.drawRoundRect(new RectF(x0,cy-th/2,x1,cy+th/2),th/2,th/2,p);
        }
    }

    // ---------- pressure gauge arc (monochrome) ----------
    public static class GaugeView extends View {
        float frac=0.5f;
        final Paint p=paint();
        final RectF oval=new RectF();
        LinearGradient grad=null; int gradW=0;
        public GaugeView(Context c){ super(c); }
        public void setPressure(double hpa){
            frac=(float)Math.max(0,Math.min(1,(hpa-980.0)/60.0)); invalidate();
        }

        protected void onDraw(Canvas cv){
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float sw=Math.max(3f,w*0.055f);
            oval.set(sw,sw,w-sw,(h-sw)*2f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(sw);
            p.setColor(0xFF222222);
            cv.drawArc(oval,180,180,false,p);
            if(grad==null||gradW!=w){ gradW=w;
                grad=new LinearGradient(0,0,w,0,
                    new int[]{0xFF949494,0xFFEDEDED},null,
                    Shader.TileMode.CLAMP); }
            p.setShader(grad);
            cv.drawArc(oval,180,180*frac,false,p);
            p.setShader(null);
            // v4.74 crisp pin dot at exact current hPa position
            double ang=Math.toRadians(180+180*frac);
            float pinR=Math.max(3f,w*0.045f);
            float px=oval.centerX()+(float)Math.cos(ang)*oval.width()/2f;
            float py=oval.centerY()+(float)Math.sin(ang)*oval.height()/2f;
            px=Math.max(pinR,Math.min(w-pinR,px)); // pin never clipped
            py=Math.max(pinR,Math.min(h-pinR,py));
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFEDEDED);
            cv.drawCircle(px,py,pinR,p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f,w*0.014f)); p.setColor(0xFF0A0A0A);
            cv.drawCircle(px,py,pinR,p);
        }
    }

    // Pull-to-refresh: graph ring ticks rotating (same movement as the
    // old Earth icon: pull fraction turns it, spin while refreshing).
    public static class GlobeView extends View {
        final Paint p=paint();
        float angle=0f; boolean spinning=false;
        final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick=new Runnable(){public void run(){
            if(!spinning) return;
            angle=(angle+6f)%360f; invalidate();
            handler.postDelayed(this,16);
        }};
        public GlobeView(Context c){ super(c); }
        public void startSpin(){ if(!spinning){ spinning=true; handler.post(tick); } }
        public void stopSpin(){ spinning=false; handler.removeCallbacks(tick); }
        public void setPull(float frac){ angle=frac*360f; invalidate(); }
        protected void onDetachedFromWindow(){ stopSpin(); super.onDetachedFromWindow(); }
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0||h==0) return;
            float cx=w/2f, cy=h/2f, rOut=Math.min(w,h)*0.46f;
            float tickLen=rOut*0.30f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(2f,rOut*0.09f));
            for(int i=0;i<24;i++){
                double a=Math.toRadians(-90+angle+i*15.0);
                float cos=(float)Math.cos(a), sin=(float)Math.sin(a);
                // brightness sweeps around the ring like the graph sheen
                double rel=((i*15.0)%360)/360.0;
                int grey=(int)(70+185*Math.pow(1-rel,1.6));
                p.setColor(Color.rgb(grey,grey,grey)); p.setAlpha(255);
                float len=tickLen*(i==0?1.25f:1f);
                cv.drawLine(cx+cos*(rOut-len),cy+sin*(rOut-len),cx+cos*rOut,cy+sin*rOut,p);
            }
            // NOW dot on the leading tick, same as the graph
            double na=Math.toRadians(-90+angle);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
            cv.drawCircle(cx+(float)Math.cos(na)*(rOut+3f),cy+(float)Math.sin(na)*(rOut+3f),
                Math.max(2f,rOut*0.07f),p);
        }
    }

    // Premium 3D volume bar: glossy track, raised fill,
    // spherical thumb with highlight/shadow, tick marks.
    // Dragging is the user's own action; the view itself
    // never changes volume.
    public static class VolumeBarView extends View {
        public interface Listener{ void onVolumeDrag(float frac); }
        float frac=0.5f; Listener listener;
        final Paint p=paint();
        public VolumeBarView(Context c){ super(c); setClickable(true); }
        public void setListener(Listener l){ listener=l; }
        public void setFrac(float f){
            frac=Math.max(0f,Math.min(1f,f)); invalidate();
        }
        public float getFrac(){ return frac; }
        public boolean onTouchEvent(android.view.MotionEvent e){
            int w=getWidth(); if(w<=0) return false;
            float pad=w*0.045f;
            float f=(e.getX()-pad)/Math.max(1f,w-2*pad);
            f=Math.max(0f,Math.min(1f,f));
            if(e.getAction()==android.view.MotionEvent.ACTION_DOWN
                ||e.getAction()==android.view.MotionEvent.ACTION_MOVE){
                if(getParent()!=null)
                    getParent().requestDisallowInterceptTouchEvent(true);
                setFrac(f);
                if(listener!=null) listener.onVolumeDrag(f);
                return true;
            }
            if(e.getAction()==android.view.MotionEvent.ACTION_UP
                ||e.getAction()==android.view.MotionEvent.ACTION_CANCEL){
                if(getParent()!=null)
                    getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
            return super.onTouchEvent(e);
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0||h==0) return;
            float pad=w*0.045f, cy=h/2f, th=h*0.34f;
            float x0=pad,x1=w-pad,tx=x0+(x1-x0)*frac;
            // drop shadow
            p.setStyle(Paint.Style.FILL); p.setShader(null);
            p.setColor(0x66000000);
            cv.drawRoundRect(new RectF(x0,cy-th/2+th*0.22f,x1,cy+th/2+th*0.22f),th/2,th/2,p);
            // recessed track
            p.setShader(new LinearGradient(0,cy-th/2,0,cy+th/2,
                new int[]{0xFF171717,0xFF333333,0xFF101010},null,Shader.TileMode.CLAMP));
            cv.drawRoundRect(new RectF(x0,cy-th/2,x1,cy+th/2),th/2,th/2,p);
            // raised fill
            if(tx>x0+2){
                p.setShader(new LinearGradient(0,cy-th/2,0,cy+th/2,
                    new int[]{0xFFFFFFFF,0xFFBDBDBD,0xFF6E6E6E},null,Shader.TileMode.CLAMP));
                cv.drawRoundRect(new RectF(x0,cy-th/2,tx,cy+th/2),th/2,th/2,p);
                // gloss line
                p.setShader(null); p.setColor(0x88FFFFFF);
                cv.drawRoundRect(new RectF(x0+th*0.2f,cy-th*0.36f,
                    Math.max(x0+th*0.2f,tx-th*0.2f),cy-th*0.10f),th*0.13f,th*0.13f,p);
            }
            // ticks
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1.5f,h*0.03f));
            for(int i=0;i<=10;i++){
                float x=x0+(x1-x0)*i/10f;
                p.setColor(i/10f<=frac?0xFF2A2A2A:0xFF5A5A5A);
                cv.drawLine(x,cy-th*0.22f,x,cy+th*0.22f,p);
            }
            // spherical thumb
            float r=h*0.42f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x77000000);
            cv.drawCircle(tx,cy+r*0.16f,r,p);
            p.setShader(new RadialGradient(tx-r*0.35f,cy-r*0.4f,r*1.25f,
                new int[]{0xFFFFFFFF,0xFFD8D8D8,0xFF7A7A7A},
                new float[]{0f,0.55f,1f},Shader.TileMode.CLAMP));
            cv.drawCircle(tx,cy,r,p);
            p.setShader(null); p.setColor(0xCCFFFFFF);
            cv.drawCircle(tx-r*0.34f,cy-r*0.42f,r*0.20f,p);
        }
    }
}
