package com.asif.abohawa;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;

// v3.67 exact system Drip/default notification sound via
// RingtoneManager URI (user's selected Drip, not synthesized),
// bundled natural Drip-like tone only as fallback.
// v3.66 natural Drip-like tone. v3.65 direct sound: host (DroiTong/EasyAbroad) banner/sound
// queue delayed notification sound 6-12s even though the guest
// posted in 37ms. The app now plays sound+vibration itself at
// post time on a silent HIGH channel, bypassing host queue.
// Failure (definite) falls back to the old sounding channel.
public class DirectSound {
    private static MediaPlayer player;
    private static int playingSev;
    private static AudioManager audioMgr;
    private static AudioFocusRequest focusReq;

    // Pure: sev3 alarm usage, sev1/2 notification usage.
    static int directUsage(int sev){
        return sev>=3?AudioAttributes.USAGE_ALARM
                     :AudioAttributes.USAGE_NOTIFICATION;
    }
    static int directStream(int sev){
        return sev>=3?AudioManager.STREAM_ALARM
                     :AudioManager.STREAM_NOTIFICATION;
    }
    // Pure: one player. Sev3 interrupts sev2; sev2 never
    // interrupts a playing sev3.
    static boolean shouldInterrupt(int playingSev,int newSev){
        if(playingSev<=0) return true;
        return newSev>=3&&playingSev<3;
    }
    static String usageName(int sev){
        return sev>=3?"alarm":"notification";
    }

    public static synchronized boolean play(Context ctx,int sev){
        long t0=System.currentTimeMillis();
        String result="fail";
        String source="bundled";
        int vol=-1;
        try{
            Context app=ctx.getApplicationContext();
            audioMgr=(AudioManager)app.getSystemService(
                Context.AUDIO_SERVICE);
            if(audioMgr!=null)
                vol=audioMgr.getStreamVolume(directStream(sev));
            if(player!=null&&player.isPlaying()){
                if(!shouldInterrupt(playingSev,sev)){
                    result="already-playing-sev"+playingSev;
                    record(app,sev,result,vol,t0,source);
                    return true; // sound already sounding
                }
                stopLocked();
            } else if(player!=null) stopLocked();
            AudioAttributes aa=new AudioAttributes.Builder()
                .setUsage(directUsage(sev))
                .setContentType(
                    AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            if(audioMgr!=null&&Build.VERSION.SDK_INT>=26){
                focusReq=new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(aa).build();
                audioMgr.requestAudioFocus(focusReq);
            }
            MediaPlayer mp=new MediaPlayer();
            mp.setAudioAttributes(aa);
            Uri sysUri=systemToneUri(app);
            if(sysUri!=null){
                try{ mp.setDataSource(app,sysUri); source="system-drip"; }
                catch(Exception e2){ mp.reset(); mp.setAudioAttributes(aa);
                    mp.setDataSource(toneFile(app).getAbsolutePath()); }
            } else mp.setDataSource(toneFile(app).getAbsolutePath());
            mp.setLooping(sev>=3);
            mp.setOnCompletionListener(new MediaPlayer
                .OnCompletionListener(){
                public void onCompletion(MediaPlayer m){
                    synchronized(DirectSound.class){ stopLocked(); }
                }});
            mp.prepare();
            mp.start();
            player=mp; playingSev=sev;
            if(sev>=3){
                // Sev3 loop capped at 60s, then release.
                new Handler(Looper.getMainLooper()).postDelayed(
                    new Runnable(){ public void run(){
                        synchronized(DirectSound.class){
                            if(playingSev>=3) stopLocked();
                        }}},60000);
            }
            vibrate(app,sev);
            result="playing";
            record(app,sev,result,vol,t0,source);
            return true;
        }catch(Exception e){
            result="fail:"+e.getClass().getSimpleName();
            try{ record(ctx.getApplicationContext(),sev,result,vol,t0,source); }
            catch(Exception ignored){}
            synchronized(DirectSound.class){ stopLocked(); }
            return false;
        }
    }
    // Exact system sound: prefer a notification ringtone titled
    // Drip (user's selected sound in video), else the actual
    // default notification URI. Null -> bundled fallback.
    static Uri systemToneUri(Context app){
        try{
            RingtoneManager rm=new RingtoneManager(app);
            rm.setType(RingtoneManager.TYPE_NOTIFICATION);
            android.database.Cursor c=rm.getCursor();
            if(c!=null){
                while(c.moveToNext()){
                    String title=c.getString(
                        RingtoneManager.TITLE_COLUMN_INDEX);
                    if(title!=null&&title.toLowerCase(
                            java.util.Locale.US).contains("drip")){
                        Uri u=rm.getRingtoneUri(c.getPosition());
                        c.close(); return u;
                    }
                }
                c.close();
            }
        }catch(Exception ignored){}
        try{
            Uri u=RingtoneManager.getActualDefaultRingtoneUri(app,
                RingtoneManager.TYPE_NOTIFICATION);
            if(u!=null) return u;
        }catch(Exception ignored){}
        try{ return RingtoneManager.getDefaultUri(
            RingtoneManager.TYPE_NOTIFICATION); }
        catch(Exception ignored){ return null; }
    }
    // Stop button / reset: stop player + vibration, clear status.
    public static synchronized void stopAndReset(Context ctx){
        stopLocked();
        try{
            Context app=ctx.getApplicationContext();
            Vibrator v=(Vibrator)app.getSystemService(
                Context.VIBRATOR_SERVICE);
            if(v!=null) v.cancel();
            app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .remove("directPlayAt").remove("directResult")
                .remove("directUsage").remove("directSource")
                .remove("directVolume").remove("directMs").apply();
        }catch(Exception ignored){}
    }
    // Bundled tone ships as base64 text resource (repo push is
    // UTF-8 only); decode once to cache, MediaPlayer plays it.
    static java.io.File toneFile(Context app) throws Exception{
        java.io.File f=new java.io.File(app.getCacheDir(),
            "alert_tone_drip_v366.wav");
        if(f.exists()&&f.length()>10000) return f;
        java.io.InputStream in=app.getResources()
            .openRawResource(R.raw.alert_tone);
        java.io.ByteArrayOutputStream bos=
            new java.io.ByteArrayOutputStream();
        byte[] buf=new byte[8192]; int n;
        while((n=in.read(buf))>0) bos.write(buf,0,n);
        in.close();
        byte[] wav=android.util.Base64.decode(
            bos.toString("UTF-8"),android.util.Base64.DEFAULT);
        java.io.FileOutputStream out=new java.io.FileOutputStream(f);
        out.write(wav); out.close();
        return f;
    }
    static void vibrate(Context app,int sev){
        try{
            Vibrator v=(Vibrator)app.getSystemService(
                Context.VIBRATOR_SERVICE);
            if(v==null) return;
            long[] pat=sev>=3?new long[]{0,400,150,400,150,400}
                             :new long[]{0,250,120,250};
            if(Build.VERSION.SDK_INT>=26){
                AudioAttributes aa=new AudioAttributes.Builder()
                    .setUsage(directUsage(sev))
                    .setContentType(
                        AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
                v.vibrate(VibrationEffect.createWaveform(pat,-1),aa);
            } else v.vibrate(pat,-1);
        }catch(Exception ignored){}
    }
    static synchronized void stopLocked(){
        try{ if(player!=null){ player.stop(); player.release(); } }
        catch(Exception ignored){}
        player=null; playingSev=0;
        try{
            if(audioMgr!=null&&focusReq!=null
               &&Build.VERSION.SDK_INT>=26)
                audioMgr.abandonAudioFocusRequest(focusReq);
        }catch(Exception ignored){}
        focusReq=null;
    }
    public static synchronized void stop(){
        stopLocked();
    }
    static void record(Context app,int sev,String result,int vol,
            long t0,String source){
        try{
            long now=System.currentTimeMillis();
            app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putLong("directPlayAt",now)
                .putString("directUsage",usageName(sev))
                .putString("directResult",result)
                .putInt("directVolume",vol)
                .putLong("directMs",now-t0)
                .putString("directSource",source)
                .apply();
        }catch(Exception ignored){}
    }
    public static String statusLine(Context ctx){
        try{
            SharedPreferences pr=ctx.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            long at=pr.getLong("directPlayAt",0);
            if(at<=0) return "Direct sound: not played yet";
            java.text.SimpleDateFormat f=
                new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.US);
            return "Direct sound: "+pr.getString("directResult","?")
                +" "+pr.getString("directSource","bundled")
                +" "+pr.getString("directUsage","?")
                +" vol "+pr.getInt("directVolume",-1)
                +" in "+pr.getLong("directMs",0)+"ms at "
                +f.format(new java.util.Date(at));
        }catch(Exception e){ return "Direct sound: unknown"; }
    }
}
