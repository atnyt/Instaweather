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
    private static boolean paused;
    private static int generation;
    private static AudioManager audioMgr;
    private static AudioFocusRequest focusReq;
    private static android.os.ParcelFileDescriptor openPfd;
    private static Context appCtx;
    private static String playingSource="";
    // v3.72 emergency wake lock: sev3 loop screen-off-e
    // majhpothe thambe na. Manual partial lock prepare/
    // vibration/timer dhake, MediaPlayer setWakeMode playing
    // obosthay CPU jagay. Sob stop path-e release.
    private static PowerManager.WakeLock emergWakeLock;
    private static int raisedFromVol=-1;
    private static int raisedToVol=-1;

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
    // v3.69 volume niyom: player volume follows the system
    // notification (sev1/2) / alarm (sev3) stream volume.
    // Container mapped usage to a fixed loud path ignoring
    // the stream level (eto sound, kome bare na). Scale
    // explicitly: fraction = streamVol / streamMax.
    static float volumeFraction(int vol,int max){
        if(max<=0) return 1.0f;
        if(vol<=0) return 0.0f;
        if(vol>=max) return 1.0f;
        return vol/(float)max;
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
            appCtx=app;
            if(player!=null&&(player.isPlaying()||paused)){
                // Paused sev3 also protected from sev2 (review).
                if(!shouldInterrupt(playingSev,sev)){
                    result="already-playing-sev"+playingSev;
                    record(app,playingSev,result,
                        audioMgr!=null?audioMgr.getStreamVolume(
                            directStream(playingSev)):-1,t0,
                        playingSource);
                    return true;
                }
                stopLocked();
            } else if(player!=null) stopLocked();
            if(sev>=3){
                // Wake lock sound shurur agei, 75s timeout.
                try{
                    PowerManager pm=(PowerManager)app
                        .getSystemService(Context.POWER_SERVICE);
                    if(pm!=null){
                        emergWakeLock=pm.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK,
                            "abohawa:emergency-sound");
                        emergWakeLock.setReferenceCounted(false);
                        emergWakeLock.acquire(75000);
                    }
                }catch(Exception ignored){ emergWakeLock=null; }
                // Emergency min volume: alarm volume 0/kom
                // thakle loop-er somoy 40% floor, pore ferot.
                try{
                    if(audioMgr!=null
                            &&EmergencyCoordinator
                                .minVolumeEnabled(app)){
                        int mx=audioMgr.getStreamMaxVolume(
                            AudioManager.STREAM_ALARM);
                        int target=EmergencyCoordinator
                            .minVolumeTarget(vol,mx,true);
                        if(target>vol){
                            raisedFromVol=vol; raisedToVol=target;
                            audioMgr.setStreamVolume(
                                AudioManager.STREAM_ALARM,target,0);
                            vol=target;
                        }
                    }
                }catch(Exception ignored){}
            }
            AudioAttributes aa=new AudioAttributes.Builder()
                .setUsage(directUsage(sev))
                .setContentType(
                    AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            if(audioMgr!=null&&Build.VERSION.SDK_INT>=26){
                focusReq=new AudioFocusRequest.Builder(
                    sev>=3?AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                    :AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(aa).build();
                audioMgr.requestAudioFocus(focusReq);
            }
            // v3.69 candidate chain: chosen -> exact Drip ->
            // system default -> bundled ONLY if every system
            // candidate fails prepare. Each candidate is fully
            // prepared before accepting, so a URI that sets but
            // cannot play no longer silently becomes bundled,
            // and diagnostics record why candidates failed.
            Uri chosen=chosenUri(app);
            Uri drip=dripUri(app);
            Uri def=defaultToneUri(app);
            Uri[] candUris={chosen,drip,def};
            String[] candNames={"chosen","system-drip","system-default"};
            MediaPlayer mp=null; String candErr="";
            for(int ci=0;ci<candUris.length&&mp==null;ci++){
                if(candUris[ci]==null) continue;
                boolean dup=false;
                for(int cj=0;cj<ci;cj++)
                    if(candUris[ci].equals(candUris[cj])) dup=true;
                if(dup) continue;
                MediaPlayer trial=new MediaPlayer();
                try{
                    trial.setAudioAttributes(aa);
                    if(sev>=3) try{ trial.setWakeMode(app,
                        PowerManager.PARTIAL_WAKE_LOCK); }
                        catch(Exception ignored){}
                    try{ trial.setDataSource(app,candUris[ci]); }
                    catch(Exception e1){
                        // Container content URIs sometimes need
                        // an open file descriptor instead.
                        android.os.ParcelFileDescriptor pfd=app
                            .getContentResolver()
                            .openFileDescriptor(candUris[ci],"r");
                        if(pfd==null) throw e1;
                        openPfd=pfd; // closed in stopLocked
                        trial.reset(); trial.setAudioAttributes(aa);
                    if(sev>=3) try{ trial.setWakeMode(app,
                        PowerManager.PARTIAL_WAKE_LOCK); }
                        catch(Exception ignored){}
                        trial.setDataSource(pfd.getFileDescriptor());
                    }
                    trial.prepare();
                    mp=trial; source=candNames[ci];
                }catch(Exception e2){
                    candErr+=candNames[ci]+":"+
                        e2.getClass().getSimpleName()+" ";
                    try{ trial.release(); }catch(Exception ignored){}
                    if(openPfd!=null){ try{ openPfd.close(); }
                        catch(Exception ignored){} openPfd=null; }
                }
            }
            try{ app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putString("directCandidateError",candErr.trim())
                .putString("directChosenTitle",app
                    .getSharedPreferences(WeatherEngine.PREFS,
                    Context.MODE_PRIVATE)
                    .getString("chosenSoundTitle",""))
                .apply(); }catch(Exception ignored){}
            if(mp==null){
                mp=new MediaPlayer(); mp.setAudioAttributes(aa);
                if(sev>=3) try{ mp.setWakeMode(app,
                    PowerManager.PARTIAL_WAKE_LOCK); }
                    catch(Exception ignored){}
                mp.setDataSource(toneFile(app).getAbsolutePath());
                mp.prepare(); source="bundled";
            }
            mp.setLooping(sev>=3);
            int maxVol=audioMgr!=null?audioMgr
                .getStreamMaxVolume(directStream(sev)):-1;
            float vfrac=volumeFraction(vol,maxVol);
            mp.setVolume(vfrac,vfrac);
            try{ app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putInt("directVolumePct",Math.round(vfrac*100))
                .putInt("directVolumeMax",maxVol).apply(); }
            catch(Exception ignored){}
            final MediaPlayer mpRef=mp;
            mp.setOnCompletionListener(new MediaPlayer
                .OnCompletionListener(){
                public void onCompletion(MediaPlayer m){
                    synchronized(DirectSound.class){
                        if(player==mpRef) stopLocked();
                    }
                }});
            try{ mp.start(); }
            catch(Exception startErr){
                // Prepared but start failed: try bundled once.
                try{ mp.release(); }catch(Exception ignored){}
                if("bundled".equals(source)) throw startErr;
                mp=new MediaPlayer(); mp.setAudioAttributes(aa);
                if(sev>=3) try{ mp.setWakeMode(app,
                    PowerManager.PARTIAL_WAKE_LOCK); }
                    catch(Exception ignored){}
                mp.setDataSource(toneFile(app).getAbsolutePath());
                mp.setLooping(sev>=3); mp.setVolume(vfrac,vfrac);
                mp.prepare(); mp.start(); source="bundled";
            }
            player=mp; playingSev=sev; paused=false;
            playingSource=source;
            final int gen=++generation;
            final MediaPlayer mine=mp;
            if(sev>=3){
                // Sev3 loop capped at 60s, then release.
                // Generation+identity guard: an old timer can
                // never kill a later/paused player (review).
                new Handler(Looper.getMainLooper()).postDelayed(
                    new Runnable(){ public void run(){
                        synchronized(DirectSound.class){
                            if(gen==generation&&player==mine
                                    &&playingSev>=3&&!paused)
                                stopLocked();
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
    // v3.68 honest exposure check: Drip is claimed ONLY when
    // a notification ringtone titled Drip is actually visible
    // to this app inside the container. Default is labelled
    // system-default, never Drip. User-chosen URI wins.
    static Uri chosenUri(Context app){
        try{
            String u=app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).getString("chosenSoundUri","");
            return u!=null&&u.length()>0?Uri.parse(u):null;
        }catch(Exception e){ return null; }
    }
    public static void setChosenUri(Context app,Uri u,String title){
        app.getSharedPreferences(WeatherEngine.PREFS,
            Context.MODE_PRIVATE).edit()
            .putString("chosenSoundUri",u==null?"":u.toString())
            .putString("chosenSoundTitle",title==null?"":title).apply();
    }
    static Uri dripUri(Context app){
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
        return null;
    }
    static Uri defaultToneUri(Context app){
        try{
            Uri u=RingtoneManager.getActualDefaultRingtoneUri(app,
                RingtoneManager.TYPE_NOTIFICATION);
            if(u!=null) return u;
        }catch(Exception ignored){}
        try{ return RingtoneManager.getDefaultUri(
            RingtoneManager.TYPE_NOTIFICATION); }
        catch(Exception ignored){ return null; }
    }
    static Uri systemToneUri(Context app){
        Uri d=dripUri(app);
        return d!=null?d:defaultToneUri(app);
    }
    // What the container actually exposes, for the Sound page.
    public static String exposureLine(Context ctx){
        try{
            Context app=ctx.getApplicationContext();
            int count=0; String titles="";
            try{
                RingtoneManager rm=new RingtoneManager(app);
                rm.setType(RingtoneManager.TYPE_NOTIFICATION);
                android.database.Cursor c=rm.getCursor();
                if(c!=null){
                    while(c.moveToNext()&&count<40){
                        String t=c.getString(
                            RingtoneManager.TITLE_COLUMN_INDEX);
                        if(t!=null){ count++;
                            if(titles.length()<220)
                                titles+=(titles.length()>0?", ":"")+t; }
                    }
                    c.close();
                }
            }catch(Exception ignored){}
            Uri drip=dripUri(app);
            SharedPreferences pr=app.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            String chosen=pr.getString("chosenSoundTitle","");
            StringBuilder sb=new StringBuilder();
            sb.append(drip!=null
                ?"Drip: FOUND in container (exact system Drip will play)"
                :"Drip: NOT exposed to this app in the container");
            sb.append("\nNotification sounds visible: ").append(count);
            if(titles.length()>0) sb.append("\n").append(titles);
            if(chosen!=null&&chosen.length()>0)
                sb.append("\nChosen sound: ").append(chosen);
            else if(drip==null)
                sb.append("\nNo chosen sound. Use Choose sound below and pick your Drip file/system sound; it will be stored and used for alerts.");
            sb.append("\n").append(statusLine(app));
            sb.append("\nPlayer: ").append(playerState());
            return sb.toString();
        }catch(Exception e){ return "Sound check failed"; }
    }
    public static synchronized String playerState(){
        if(player==null) return "stopped";
        try{ if(player.isPlaying()) return "playing sev"+playingSev; }
        catch(Exception ignored){}
        return paused?"paused sev"+playingSev:"stopped";
    }
    public static synchronized boolean pause(){
        try{
            if(player!=null&&player.isPlaying()){
                player.pause(); paused=true; return true;
            }
        }catch(Exception ignored){}
        return false;
    }
    public static synchronized boolean resume(){
        try{
            if(player!=null&&paused){
                // Re-read system volume: follows current level.
                if(appCtx!=null){
                    AudioManager am=(AudioManager)appCtx
                        .getSystemService(Context.AUDIO_SERVICE);
                    if(am!=null){
                        int v=am.getStreamVolume(
                            directStream(playingSev));
                        int mx=am.getStreamMaxVolume(
                            directStream(playingSev));
                        float f=volumeFraction(v,mx);
                        player.setVolume(f,f);
                    }
                }
                player.start(); paused=false; return true;
            }
        }catch(Exception ignored){}
        return false;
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
                .remove("directVolume").remove("directMs")
                .remove("directVolumePct").remove("directVolumeMax")
                .remove("directCandidateError")
                .remove("directChosenTitle").apply();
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
        player=null; playingSev=0; paused=false; generation++;
        playingSource="";
        if(openPfd!=null){ try{ openPfd.close(); }
            catch(Exception ignored){} openPfd=null; }
        try{
            if(audioMgr!=null&&focusReq!=null
               &&Build.VERSION.SDK_INT>=26)
                audioMgr.abandonAudioFocusRequest(focusReq);
        }catch(Exception ignored){}
        focusReq=null;
        try{ if(emergWakeLock!=null&&emergWakeLock.isHeld())
            emergWakeLock.release(); }catch(Exception ignored){}
        emergWakeLock=null;
        // Min-volume ferot: user majhe volume bodle thakle
        // tar notun level-e hat na.
        try{
            if(raisedFromVol>=0&&audioMgr!=null
                    &&audioMgr.getStreamVolume(
                        AudioManager.STREAM_ALARM)==raisedToVol)
                audioMgr.setStreamVolume(
                    AudioManager.STREAM_ALARM,raisedFromVol,0);
        }catch(Exception ignored){}
        raisedFromVol=-1; raisedToVol=-1;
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
                +"/"+pr.getInt("directVolumeMax",-1)
                +" ("+pr.getInt("directVolumePct",-1)+"%)"
                +" in "+pr.getLong("directMs",0)+"ms at "
                +f.format(new java.util.Date(at))
                +" chosen="+pr.getString("directChosenTitle","")
                +" candErr="+pr.getString("directCandidateError","");
        }catch(Exception e){ return "Direct sound: unknown"; }
    }
}
