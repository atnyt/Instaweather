package com.asif.abohawa;
import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;

// Chosen sound is copied into app storage (size-capped) and
// the copy plays first, so a lost URI permission / removed
// file cannot silence alerts. Player volume is always 1.0:
// the AudioAttributes usage routes to the notification/alarm
// stream and the system stream volume alone sets loudness.
// The app never raises stream volume on its own; emergency
// min volume is OFF unless the user explicitly turned it ON.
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
    private static String playingOwner="";
    // Deep-audit lock fix: play() used to hold the class lock
    // through chosen-sound copy (up to 10 MB from a container
    // URI), candidate prepare and tone decode, so Stop/pause
    // blocked behind all of it. Now only state changes hold
    // the class lock; copy/prepare run outside it under a
    // pending token. Stop/pause during prepare act on the
    // pending entry at once, and a superseded/stopped
    // prepare is discarded instead of starting late.
    // COPY_LOCK serialises chosen-copy file work only.
    private static final Object COPY_LOCK=new Object();
    private static final Object TONE_LOCK=new Object();
    // Deferred sev1/2: a normal alert arriving while another
    // sound plays/prepares used to return "played" and stay
    // silent on the silent channel. Latest one is queued and
    // played when playback frees up (bounded wait).
    private static int deferredSev=0;
    private static String deferredOwner="";
    private static long deferredGen=0;
    // Explicit user pause (pause button / pauseIfOwner):
    // a same-owner sev3 duplicate must stay silent then.
    // A pause from any other cause is re-vibrated/unpaused
    // by the duplicate instead of staying silent.
    private static boolean userPaused=false;
    // Outcome of play() on the calling thread, so the
    // notify path can tell deferred (sound not yet heard:
    // do not claim dedupe/ack yet) from played/duplicate.
    private static final ThreadLocal<String> PLAY_OUTCOME=
        new ThreadLocal<String>();
    private static final ThreadLocal<Long> DEFERRED_TOKEN=
        new ThreadLocal<Long>();
    static String lastPlayOutcome(){
        String o=PLAY_OUTCOME.get(); return o==null?"":o;
    }
    static long lastDeferredToken(){
        Long t=DEFERRED_TOKEN.get(); return t==null?0:t.longValue();
    }
    // v5.01-A Emergency Stop instant (in-memory mirror of
    // the persisted emergStopAt): a sev1/2 play requested
    // at/before it must never buzz after Stop, while a
    // genuinely new alert after Stop still can.
    private static volatile long lastStopAt=0;
    static long stopAt(Context app){
        long mem=lastStopAt;
        try{
            if(app!=null){
                long stored=app.getSharedPreferences(
                    WeatherEngine.PREFS,Context.MODE_PRIVATE)
                    .getLong("emergStopAt",0);
                if(stored>mem) mem=stored;
            }
        }catch(Exception ignored){}
        return mem;
    }
    // queuedAt = when this play was REQUESTED (not when the
    // alert was created): a request made at/before an
    // Emergency Stop must never start after it, at ANY
    // severity (sev3 was exempt and could start post-Stop);
    // a genuinely new request after Stop still plays.
    static boolean suppressedByStopPure(int sev,long queuedAt,
            long stopAt){
        return stopAt>0&&queuedAt>0&&queuedAt<=stopAt;
    }
    static synchronized boolean isDeferred(String owner){
        if(owner==null||owner.length()==0) return false;
        if(deferredSev>0&&owner.equals(deferredOwner))
            return true;
        for(Object[] w:DEFERRED_WAITERS)
            if(owner.equals(w[0])) return true;
        return false;
    }
    // Token of the live deferral/waiter for an owner, 0 if
    // none. Lets a duplicate arrival attach to the SAME
    // deferral instead of claiming delivery before it plays.
    static synchronized long deferredTokenFor(String owner){
        if(owner==null||owner.length()==0) return 0;
        if(deferredSev>0&&owner.equals(deferredOwner))
            return deferredGen;
        for(Object[] w:DEFERRED_WAITERS)
            if(owner.equals(w[0]))
                return ((Long)w[1]).longValue();
        return 0;
    }
    // Deferred delivery callbacks by owner: onPlayed runs
    // only when the deferred sound actually starts;
    // onExpired runs when it never plays (expiry/failure),
    // so the caller can requeue instead of having acked a
    // sound nobody heard. Stop cancels both silently.
    private static final java.util.Map<String,Runnable[]>
        DEFERRED_CBS=new java.util.HashMap<String,Runnable[]>();
    // Token-keyed callbacks: a stale expiry for an old token
    // must never delete/fire a newer deferral's callback
    // for the same owner.
    private static final java.util.Map<Long,Runnable[]>
        DEFERRED_CBS_BY_TOKEN=
        new java.util.HashMap<Long,Runnable[]>();
    // v5.01-A deferred callback race/stale fix: every
    // deferral (and every deferred-dropped waiter) carries
    // a unique token. The outcome (1 played, 0 expired,
    // -1 cancelled by Stop) is recorded by token BEFORE
    // firing, so a registration that arrives after the
    // sound already played/expired replays the right
    // callback instead of hanging forever, and a stale
    // registration for an old token can never chain onto
    // a newer deferral of the same owner.
    private static long deferredTokenCounter=0;
    private static final java.util.Map<Long,Integer>
        DEFERRED_OUTCOMES=new java.util.HashMap<Long,Integer>();
    private static final java.util.Map<Long,String>
        DEFERRED_TOKEN_OWNER=new java.util.HashMap<Long,String>();
    // Deferred-dropped waiters: {owner, token, sev} in
    // arrival order. Their expiry fires when the blocking deferred
    // slot frees, so the caller retries then instead of
    // busy-looping or hanging until an unrelated flush.
    private static final java.util.List<Object[]>
        DEFERRED_WAITERS=new java.util.ArrayList<Object[]>();
    static void recordDeferredOutcomeLocked(long token,
            String owner,int outcome){
        if(token<=0) return;
        DEFERRED_OUTCOMES.put(token,outcome);
        DEFERRED_TOKEN_OWNER.put(token,owner==null?"":owner);
        while(DEFERRED_OUTCOMES.size()>64){
            Long oldest=null;
            for(Long k:DEFERRED_OUTCOMES.keySet())
                if(oldest==null||k<longValueOldest(oldest))
                    oldest=k;
            if(oldest==null) break;
            DEFERRED_OUTCOMES.remove(oldest);
            DEFERRED_TOKEN_OWNER.remove(oldest);
        }
    }
    private static long longValueOldest(Long v){
        return v==null?Long.MAX_VALUE:v.longValue();
    }
    static void registerDeferredCallback(
            String owner,Runnable onPlayed,Runnable onExpired){
        registerDeferredCallback(owner,0,onPlayed,onExpired);
    }
    static void registerDeferredCallback(final String owner,
            long token,Runnable onPlayed,Runnable onExpired){
        if(owner==null||owner.length()==0) return;
        Runnable replay=null;
        synchronized(DirectSound.class){
            Integer outcome=token>0
                ?DEFERRED_OUTCOMES.get(token):null;
            if(outcome!=null
                    &&owner.equals(DEFERRED_TOKEN_OWNER.get(token))){
                if(outcome.intValue()>0) replay=onPlayed;
                else if(outcome.intValue()==0) replay=onExpired;
                // cancelled by Stop: neither callback runs
                // (pending purge / calendar claim conversion
                // in the Stop path already settled it).
            }else{
                long useToken=token>0?token
                    :deferredTokenFor(owner);
                // Chain with any existing callback for THIS
                // token (dedupe claim from the notify path +
                // ack from its caller): never overwrite.
                final Runnable[] prev=useToken>0
                    ?DEFERRED_CBS_BY_TOKEN.get(
                        Long.valueOf(useToken))
                    :DEFERRED_CBS.get(owner);
                Runnable[] merged;
                if(prev==null){
                    merged=new Runnable[]{onPlayed,onExpired};
                }else{
                    final Runnable fp=onPlayed, fe=onExpired;
                    merged=new Runnable[]{
                        new Runnable(){public void run(){
                            if(prev[0]!=null) prev[0].run();
                            if(fp!=null) fp.run(); }},
                        new Runnable(){public void run(){
                            if(prev[1]!=null) prev[1].run();
                            if(fe!=null) fe.run(); }}};
                }
                if(useToken>0) DEFERRED_CBS_BY_TOKEN.put(
                    Long.valueOf(useToken),merged);
                else DEFERRED_CBS.put(owner,merged);
                return;
            }
        }
        if(replay!=null){
            final Runnable r=replay;
            Thread t=new Thread(new Runnable(){public void run(){
                try{ r.run(); }catch(Throwable ignored){} }});
            t.setDaemon(true); t.start();
        }
    }
    static void fireDeferredCallback(String owner,boolean played){
        fireDeferredCallback(owner,played,0);
    }
    static void fireDeferredCallback(String owner,boolean played,
            long token){
        Runnable[] cb;
        synchronized(DirectSound.class){
            recordDeferredOutcomeLocked(token,owner,played?1:0);
            // Token-keyed removal only: firing a stale token
            // leaves a newer deferral's callback intact.
            cb=token>0?DEFERRED_CBS_BY_TOKEN.remove(
                    Long.valueOf(token))
                :DEFERRED_CBS.remove(owner);
        }
        if(cb==null) return;
        Runnable r=played?cb[0]:cb[1];
        if(r!=null) try{ r.run(); }catch(Throwable ignored){}
    }
    // Slot freed (deferred played/expired): dropped waiters
    // expire now so their callers retry/defer properly.
    static void fireDeferredWaiters(){
        java.util.List<Object[]> waiters;
        synchronized(DirectSound.class){
            if(DEFERRED_WAITERS.isEmpty()) return;
            waiters=new java.util.ArrayList<Object[]>(
                DEFERRED_WAITERS);
            DEFERRED_WAITERS.clear();
        }
        for(Object[] w:waiters)
            fireDeferredCallback((String)w[0],false,
                ((Long)w[1]).longValue());
    }
    static synchronized void dropDeferredCallbacksLocked(){
        DEFERRED_CBS.clear();
        DEFERRED_CBS_BY_TOKEN.clear();
    }
    private static int pendingSev=0;
    private static String pendingOwner="";
    private static boolean pendingPaused=false;
    private static long pendingGen=0;
    // Pure: a preparing sev3 is never displaced by sev1/2;
    // anything else, the newest play wins.
    static boolean pendingBlocksPure(int pendingSev,int newSev){
        return pendingSev>=3&&newSev<3;
    }
    // v4.93 same-owner duplicate: the same alert owner
    // already playing/preparing/deferred at >= severity must
    // not queue a second buzz (a sev1/2 duplicate used to
    // defer behind itself and sound again after finishing;
    // a sev3 duplicate re-vibrated and unpaused a paused
    // loop). Severity escalation still goes through, and
    // the manual test owner is exempt so test taps behave
    // exactly as before.
    static boolean sameOwnerDuplicatePure(String owner,
            String otherOwner,int sev,int otherSev){
        return owner!=null&&owner.length()>0
            &&!"manual-sound".equals(owner)
            &&owner.equals(otherOwner)&&otherSev>=sev&&sev>0;
    }
    // Caller holds the class lock.
    static void cancelPendingLocked(){
        if(pendingSev==0) return;
        pendingGen++; pendingSev=0; pendingOwner="";
        pendingPaused=false;
        releaseWakeIfIdleLocked();
    }
    static void releaseWakeIfIdleLocked(){
        if(pendingSev>=3||playingSev>=3) return;
        try{ if(emergWakeLock!=null&&emergWakeLock.isHeld())
            emergWakeLock.release(); }catch(Exception ignored){}
        emergWakeLock=null;
    }
    static void acquireWakeLocked(Context app,boolean force){
        try{
            if(!force&&emergWakeLock!=null
                    &&emergWakeLock.isHeld()) return;
            if(emergWakeLock!=null&&emergWakeLock.isHeld())
                emergWakeLock.release();
            PowerManager pm=(PowerManager)app
                .getSystemService(Context.POWER_SERVICE);
            if(pm!=null){
                emergWakeLock=pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "abohawa:emergency-sound");
                emergWakeLock.setReferenceCounted(false);
                emergWakeLock.acquire(75000);
            } else emergWakeLock=null;
        }catch(Exception ignored){ emergWakeLock=null; }
    }
    // Caller holds the class lock. One deferred slot with
    // severity priority: a sev2 (e.g. calendar) is never
    // overwritten by a later sev1, and an equal-severity
    // first arrival is preserved. Only a strictly higher
    // severity replaces the queued sound. Returns true
    // when this arrival is the queued one.
    static boolean deferLocked(final Context app,int sev,String owner){
        String own=owner==null?"":owner;
        if(deferredSev>0&&sev<=deferredSev
                &&!own.equals(deferredOwner)){
            // v5.01-A dropped waiter: expiry fires when
            // the blocking slot frees (see fireDeferred-
            // Waiters), never a hang or a busy retry loop.
            long waiterToken=++deferredTokenCounter;
            DEFERRED_WAITERS.add(new Object[]{own,
                Long.valueOf(waiterToken),
                Integer.valueOf(sev)});
            while(DEFERRED_WAITERS.size()>8){
                Object[] old=DEFERRED_WAITERS.remove(0);
                final String oldOwner=(String)old[0];
                final long oldToken=((Long)old[1]).longValue();
                Thread ft=new Thread(new Runnable(){
                    public void run(){
                        fireDeferredCallback(oldOwner,false,
                            oldToken); }});
                ft.setDaemon(true); ft.start();
            }
            PLAY_OUTCOME.set("deferred-dropped");
            DEFERRED_TOKEN.set(Long.valueOf(waiterToken));
            return false;
        }
        // Replacing a different owner's deferred sound:
        // its expiry callback fires (requeue), never leaks
        // or acks a sound that will not play.
        if(deferredSev>0&&deferredOwner.length()>0
                &&!deferredOwner.equals(own)){
            final String replaced=deferredOwner;
            final long replacedToken=deferredGen;
            Thread ft=new Thread(new Runnable(){public void run(){
                fireDeferredCallback(replaced,false,
                    replacedToken);
                // Dropped waiters expire on replace too:
                // they were waiting on the old slot, and
                // leaving them queued behind the new slot
                // could hang them for its whole window.
                fireDeferredWaiters(); }});
            ft.setDaemon(true); ft.start();
        }
        deferredSev=sev;
        deferredOwner=own;
        final long deferredAt=System.currentTimeMillis();
        PLAY_OUTCOME.set("deferred");
        final long gen=++deferredTokenCounter;
        deferredGen=gen;
        DEFERRED_TOKEN.set(Long.valueOf(gen));
        final int fSev=sev; final String fOwner=deferredOwner;
        Thread t=new Thread(new Runnable(){public void run(){
            long deadline=System.currentTimeMillis()+180*1000L;
            while(System.currentTimeMillis()<deadline){
                try{ Thread.sleep(400); }
                catch(InterruptedException e){ return; }
                synchronized(DirectSound.class){
                    if(gen!=deferredGen) return; // superseded
                    boolean busy=pendingSev!=0
                        ||(player!=null&&(player.isPlaying()||paused));
                    if(busy) continue;
                    deferredSev=0; deferredOwner="";
                }
                boolean ok=play(app,fSev,fOwner,deferredAt);
                // Still deferred (busy raced back): keep the
                // callback for the new deferral. Played:
                // confirm. Failed: expiry path requeues.
                if(!isDeferred(fOwner)){
                    // A superseded/stopped prepare returns
                    // true without sounding: only a playing
                    // or duplicate owner counts as heard.
                    boolean heard=ok&&!"superseded".equals(
                        lastPlayOutcome());
                    fireDeferredCallback(fOwner,heard,gen);
                    fireDeferredWaiters();
                }
                return;
            }
            boolean expired=false;
            synchronized(DirectSound.class){
                if(gen==deferredGen){
                    deferredSev=0; deferredOwner="";
                    expired=true;
                    try{ record(app,fSev,"deferred-expired",-1,
                        System.currentTimeMillis(),""); }
                    catch(Exception ignored){}
                }
            }
            if(expired){
                fireDeferredCallback(fOwner,false,gen);
                fireDeferredWaiters();
            }
        }});
        t.setDaemon(true); t.start();
        return true;
    }
    // Cancel every deferred sound (Emergency Stop): no
    // sev1/2 buzz after the user stopped the emergency.
    // Outcomes are recorded cancelled so a late callback
    // registration replays neither played nor expired.
    static void cancelAllDeferredLocked(){
        if(deferredSev>0)
            recordDeferredOutcomeLocked(deferredGen,
                deferredOwner,-1);
        for(Object[] w:DEFERRED_WAITERS)
            recordDeferredOutcomeLocked(
                ((Long)w[1]).longValue(),(String)w[0],-1);
        DEFERRED_WAITERS.clear();
        deferredGen=++deferredTokenCounter;
        deferredSev=0; deferredOwner="";
        dropDeferredCallbacksLocked();
    }
    // Caller holds the class lock. Cancelling an owner
    // (cancel/all-clear/supersede) must purge BOTH the
    // deferred slot and any dropped-waiter entry for it:
    // a surviving waiter later fired onExpired, the
    // caller requeued, and the cancelled alert buzzed
    // again. Outcomes record cancelled (-1) and the
    // callbacks drop, so no requeue path survives.
    // Sev-capped stop: a covering copy at sevCap must
    // never silence a queued/deferred escalation above
    // it (same owner hash, higher sev).
    static boolean stopCappedPure(int soundSev,int sevCap){
        return soundSev<=sevCap;
    }
    static void cancelDeferredLocked(String owner){
        cancelDeferredLocked(owner,99);
    }
    static void cancelDeferredLocked(String owner,int sevCap){
        if(owner==null||owner.length()==0) return;
        boolean freed=false;
        if(owner.equals(deferredOwner)
                &&stopCappedPure(deferredSev,sevCap)){
            recordDeferredOutcomeLocked(deferredGen,owner,-1);
            DEFERRED_CBS_BY_TOKEN.remove(
                Long.valueOf(deferredGen));
            deferredGen=++deferredTokenCounter;
            deferredSev=0; deferredOwner="";
            freed=true;
        }
        java.util.Iterator<Object[]> wit=
            DEFERRED_WAITERS.iterator();
        while(wit.hasNext()){
            Object[] w=wit.next();
            int wSev=w.length>2&&w[2] instanceof Integer
                ?((Integer)w[2]).intValue():99;
            if(owner.equals(w[0])
                    &&stopCappedPure(wSev,sevCap)){
                long tok=((Long)w[1]).longValue();
                recordDeferredOutcomeLocked(tok,owner,-1);
                DEFERRED_CBS_BY_TOKEN.remove(
                    Long.valueOf(tok));
                wit.remove();
            }
        }
        // Owner-keyed callback drops only when no higher
        // deferred/waiter for this owner survives the cap.
        if(!isDeferred(owner)) DEFERRED_CBS.remove(owner);
        if(freed){
            Thread ft=new Thread(new Runnable(){public void run(){
                fireDeferredWaiters(); }});
            ft.setDaemon(true); ft.start();
        }
    }
    public static synchronized String currentOwner(){
        return player!=null?playingOwner:"";
    }
    private static final java.util.concurrent.ExecutorService SOUND_EXEC=
        java.util.concurrent.Executors.newSingleThreadExecutor();
    // v3.82 audit: sound copy/prepare kokhono main thread-e na.
    public static void playAsync(final Context ctx,final int sev,
            final String owner){
        final Context app=ctx.getApplicationContext();
        final long requestedAt=System.currentTimeMillis();
        Runnable r=new Runnable(){public void run(){
            // v5.01-A: queued in SOUND_EXEC before an
            // Emergency Stop must not buzz after it.
            if(suppressedByStopPure(sev,requestedAt,
                    stopAt(app))) return;
            play(app,sev,owner,requestedAt);}};
        if(sev>=3){
            // Emergency never waits in the single-thread queue
            // behind a sev1/2 copy/prepare.
            Thread t=new Thread(r); t.setDaemon(true); t.start();
        } else SOUND_EXEC.execute(r);
    }
    // Stop the sev3 loop whoever owns it: Stop/tap must always
    // be able to silence an emergency loop, even if the owner
    // id in the tapped notification is stale/mismatched.
    public static synchronized boolean stopSev3Loop(){
        boolean did=false;
        lastStopAt=System.currentTimeMillis();
        // Stop cancels ALL deferred sev1/2 (not only the
        // emergency owner's): nothing buzzes after Stop.
        cancelAllDeferredLocked();
        userPaused=false;
        // v5.01-A: an already-dequeued sev1/2 that is
        // still preparing (or already playing) is also
        // cancelled; only the sev3 loop was before.
        if(pendingSev!=0){ cancelPendingLocked(); did=true; }
        if(player!=null){ stopLocked(); did=true; }
        return did;
    }
    public static synchronized boolean stopIfOwner(String owner){
        return stopIfOwnerCapped(owner,99);
    }
    // Sev-capped variant: deferred/waiter/preparing/
    // playing sound above sevCap (queued escalation
    // under the same owner) is never silenced.
    public static synchronized boolean stopIfOwnerCapped(
            String owner,int sevCap){
        if(owner==null||owner.length()==0) return false;
        cancelDeferredLocked(owner,sevCap);
        boolean did=false;
        if(pendingSev!=0&&owner.equals(pendingOwner)
                &&stopCappedPure(pendingSev,sevCap)){
            cancelPendingLocked(); did=true;
        }
        if(player!=null&&owner.equals(playingOwner)
                &&stopCappedPure(playingSev,sevCap)){
            stopLocked(); did=true;
        }
        return did;
    }
    public static synchronized boolean pauseIfOwner(String owner){
        if(owner!=null&&pendingSev!=0
                &&owner.equals(pendingOwner)){
            pendingPaused=true; userPaused=true; return true;
        }
        boolean ok=owner!=null&&owner.equals(playingOwner)&&pause();
        if(ok) userPaused=true;
        return ok;
    }
    public static synchronized boolean resumeIfOwner(String owner){
        if(owner!=null&&pendingSev!=0
                &&owner.equals(pendingOwner)){
            pendingPaused=false; userPaused=false; return true;
        }
        boolean ok=owner!=null&&owner.equals(playingOwner)&&resume();
        if(ok) userPaused=false;
        return ok;
    }
    // Prompt raised-volume restore when nothing sev3 is
    // playing/preparing (loop ended, Stop, deadline, test
    // off, orphaned raise after process death). Restores
    // only a volume we raised and the user has not changed.
    public static synchronized void restoreRaisedIfIdle(Context ctx){
        try{
            if(ctx!=null&&appCtx==null)
                appCtx=ctx.getApplicationContext();
            if(player!=null&&(player.isPlaying()||paused)
                    &&playingSev>=3) return;
            if(pendingSev>=3) return;
            if(raisedFromVol>=0){
                if(audioMgr==null&&appCtx!=null)
                    audioMgr=(AudioManager)appCtx.getSystemService(
                        Context.AUDIO_SERVICE);
                // v5.01-A: no AudioManager = cannot restore,
                // so keep the orphan record for a later
                // attempt instead of clearing it unrestored.
                if(audioMgr==null) return;
                if(audioMgr.getStreamVolume(
                        AudioManager.STREAM_ALARM)==raisedToVol)
                    audioMgr.setStreamVolume(
                        AudioManager.STREAM_ALARM,raisedFromVol,0);
                raisedFromVol=-1; raisedToVol=-1;
                clearPersistedRaisedLocked(appCtx);
            }else if(appCtx!=null)
                restoreOrphanedRaisedLocked(appCtx);
        }catch(Exception ignored){}
    }
    // v3.72 emergency wake lock: sev3 loop screen-off-e
    // majhpothe thambe na. Manual partial lock prepare/
    // vibration/timer dhake, MediaPlayer setWakeMode playing
    // obosthay CPU jagay. Sob stop path-e release.
    private static PowerManager.WakeLock emergWakeLock;
    private static int raisedFromVol=-1;
    private static int raisedToVol=-1;
    // Chosen-copy cap: an alert sound, not a song library.
    // Anything bigger is refused as a copy (the chosen URI
    // itself still plays) so app storage cannot balloon.
    static final long CHOSEN_COPY_MAX_BYTES=10L*1024*1024;
    // Pure: copy accepted only when non-empty and within cap.
    static boolean chosenCopySizeOk(long size){
        return size>0&&size<=CHOSEN_COPY_MAX_BYTES;
    }
    // Pure: sev3 vibration repeats until stop/pause/deadline
    // cancels it; sev1/2 buzz once.
    static int vibrationRepeatIndex(int sev){
        return sev>=3?0:-1;
    }
    // Emergency min volume: default OFF. Only an explicit
    // stored user choice of ON enables the floor; this code
    // never writes/enables the pref itself. (Existing pref,
    // ON or OFF, is respected exactly as stored.)
    static boolean emergencyMinVolumeEnabled(Context app){
        try{
            return app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE)
                .getBoolean("emergMinVolume",false);
        }catch(Exception e){ return false; }
    }

    // Raised-volume persistence: raisedFrom/ToVol are
    // in-memory only, so process death during a sev3 loop
    // left the alarm stream raised forever. The raise is
    // committed to prefs BEFORE the stream is raised and
    // cleared on every stop; a later play start in a fresh
    // process restores an orphaned raise (only if the user
    // has not changed the volume meanwhile, same rule as
    // stopLocked). Caller holds the class lock.
    static void persistRaisedLocked(Context app,int from,int to){
        try{ app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
            .putInt("directRaisedFromVol",from)
            .putInt("directRaisedToVol",to).commit(); }
        catch(Exception ignored){}
    }
    static void clearPersistedRaisedLocked(Context app){
        if(app==null) return;
        try{ SharedPreferences pr=app.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            if(!pr.contains("directRaisedFromVol")
                    &&!pr.contains("directRaisedToVol")) return;
            pr.edit().remove("directRaisedFromVol")
                .remove("directRaisedToVol").commit(); }
        catch(Exception ignored){}
    }
    static void restoreOrphanedRaisedLocked(Context app){
        // This process raised it and a loop may be live:
        // stopLocked owns the restore, never this path.
        if(raisedFromVol>=0||player!=null||pendingSev!=0)
            return;
        try{
            SharedPreferences pr=app.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            int from=pr.getInt("directRaisedFromVol",-1);
            int to=pr.getInt("directRaisedToVol",-1);
            if(from<0||to<0) return;
            AudioManager am=(AudioManager)app.getSystemService(
                Context.AUDIO_SERVICE);
            // v5.01-A: keep the record when restore is
            // impossible right now; clear only after a
            // restore or a user volume change (mismatch).
            if(am==null) return;
            if(am.getStreamVolume(
                    AudioManager.STREAM_ALARM)==to)
                am.setStreamVolume(AudioManager.STREAM_ALARM,
                    from,0);
            clearPersistedRaisedLocked(app);
        }catch(Exception ignored){}
    }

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
    // Pure v3.80: phone mode naam, default system bojha jay.
    static String ringerModeName(int mode){
        if(mode==AudioManager.RINGER_MODE_SILENT)
            return "silent";
        if(mode==AudioManager.RINGER_MODE_VIBRATE)
            return "vibrate";
        if(mode==AudioManager.RINGER_MODE_NORMAL)
            return "normal";
        return "unknown";
    }
    static String usageName(int sev){
        return sev>=3?"alarm":"notification";
    }
    // Kept for API/self-check compatibility and diagnostics
    // (stream level as a fraction). It must NOT scale the
    // player: setVolume(vol/max) double-scales on top of the
    // stream volume, which is exactly the fixed/wrong-feel
    // loudness reported on the phone. Player stays 1.0 and
    // the usage stream volume governs, live.
    static float volumeFraction(int vol,int max){
        if(max<=0) return 1.0f;
        if(vol<=0) return 0.0f;
        if(vol>=max) return 1.0f;
        return vol/(float)max;
    }

    public static boolean play(Context ctx,int sev){
        return play(ctx,sev,"");
    }
    // NOT synchronized as a whole (see pending-token note at
    // the fields): claim under the class lock, copy/prepare
    // outside it, install under it. Owner is assigned ONLY
    // when a new player actually starts. A sev1/2 arriving
    // during a sev3 loop/preparation must not steal the sev3
    // owner, or tap/Stop for the emergency could no longer
    // stop its loop. Returning true for a superseded/stopped
    // prepare is deliberate: another sound owns playback (or
    // the user stopped it), so the caller must not fall back
    // to a sounding channel and double the sound. Only a
    // genuine prepare/start failure returns false.
    public static boolean play(Context ctx,int sev,String owner){
        return play(ctx,sev,owner,System.currentTimeMillis());
    }
    // requestedAt = when this play was requested/queued.
    // Stop-epoch is rechecked at claim AND at install for
    // every severity: a request queued before an Emergency
    // Stop never starts after it, however long prepare or
    // executor queueing took. Outcome "stopped" is terminal
    // (true: no sounding-channel fallback after Stop).
    public static boolean play(Context ctx,int sev,String owner,
            long requestedAt){
        long t0=System.currentTimeMillis();
        // Silent/vibrate mode: emergency vibrates only, no sound.
        if(sev>=3){
            AudioManager am0=(AudioManager)ctx.getSystemService(
                Context.AUDIO_SERVICE);
            if(am0!=null&&am0.getRingerMode()
                    !=AudioManager.RINGER_MODE_NORMAL){
                vibrate(ctx.getApplicationContext(),sev);
                return true;
            }
        }
        String source="bundled";
        int vol=-1;
        final Context app=ctx.getApplicationContext();
        final long token;
        synchronized(DirectSound.class){
            appCtx=app;
            restoreOrphanedRaisedLocked(app);
            PLAY_OUTCOME.set("playing");
            DEFERRED_TOKEN.set(Long.valueOf(0));
            if(suppressedByStopPure(sev,requestedAt,
                    stopAt(app))){
                PLAY_OUTCOME.set("stopped");
                record(app,sev,"suppressed-after-stop",-1,t0,
                    playingSource);
                return true;
            }
            // Same-owner duplicate sev3 while paused silent:
            // unpause + re-vibrate via the takeover below,
            // unless the user explicitly paused it.
            boolean pausedDupSev3=sev>=3&&paused&&playingSev>=3
                &&owner!=null&&owner.equals(playingOwner)
                &&!userPaused;
            // v4.93 same-owner duplicate gate (see pure helper).
            if(!pausedDupSev3&&(
                sameOwnerDuplicatePure(owner,playingOwner,sev,
                    player!=null&&(player.isPlaying()||paused)
                        ?playingSev:0)
                ||sameOwnerDuplicatePure(owner,pendingOwner,
                    sev,pendingSev)
                ||sameOwnerDuplicatePure(owner,deferredOwner,
                    sev,deferredSev))){
                PLAY_OUTCOME.set("duplicate");
                record(app,sev,"duplicate-owner-suppressed",
                    -1,t0,playingSource);
                return true;
            }
            audioMgr=(AudioManager)app.getSystemService(
                Context.AUDIO_SERVICE);
            if(audioMgr!=null)
                vol=audioMgr.getStreamVolume(directStream(sev));
            if(player!=null&&(player.isPlaying()||paused)){
                // New sev3 during old/paused sev3: take ownership,
                // unpause, re-arm the 60s cap. Returning success
                // while the old loop stays paused would be silent.
                if(sev>=3&&playingSev>=3){
                    // A newer sev3 already preparing owns the
                    // next start: this takeover must not
                    // cancel it (its caller would claim a
                    // delivery that never sounded). Report
                    // superseded so the caller retries after
                    // the preparing loop installs.
                    if(pendingSev>=3&&pendingOwner.length()>0
                            &&!pendingOwner.equals(
                                owner==null?"":owner)){
                        PLAY_OUTCOME.set("superseded");
                        record(app,sev,
                            "sev3-takeover-yielded-preparing",
                            vol,t0,playingSource);
                        return true;
                    }
                    cancelPendingLocked();
                    // v4.95 pending/playing sev3 wakelock:
                    // takeover (incl. unpausing a long-paused
                    // loop whose 75s lock expired) refreshes
                    // the lock, never runs screen-off bare.
                    acquireWakeLocked(app,true);
                    playingOwner=owner==null?"":owner;
                    if(paused){ player.start(); paused=false;
                        userPaused=false; }
                    armSev3Deadline(player);
                    vibrate(app,sev);
                    record(app,sev,"sev3-takeover",vol,t0,playingSource);
                    return true;
                }
                // Paused sev3 also protected from sev2 (review).
                if(!shouldInterrupt(playingSev,sev)){
                    if(sev<3){
                        deferLocked(app,sev,owner);
                        record(app,sev,"deferred-sev"+sev
                            +"-behind-sev"+playingSev,vol,t0,
                            playingSource);
                    }else record(app,playingSev,
                        "already-playing-sev"+playingSev,
                        audioMgr!=null?audioMgr.getStreamVolume(
                            directStream(playingSev)):-1,t0,
                        playingSource);
                    return true;
                }
                // Interrupt happens at install: the old sound
                // keeps playing during copy/prepare instead of
                // a silent gap, and survives a failed prepare
                // only until the failure path below.
            }
            if(pendingBlocksPure(pendingSev,sev)){
                if(sev<3){
                    deferLocked(app,sev,owner);
                    record(app,sev,"deferred-sev"+sev
                        +"-behind-preparing-sev"+pendingSev,vol,t0,
                        playingSource);
                }else record(app,pendingSev,
                    "already-preparing-sev"+pendingSev,vol,t0,
                    playingSource);
                return true;
            }
            if(sev<3&&pendingSev!=0&&pendingSev<3
                    &&!(owner!=null&&owner.equals(pendingOwner))){
                // A sev1/2 is already preparing: queue behind
                // it instead of superseding (which lost it).
                deferLocked(app,sev,owner);
                record(app,sev,"deferred-sev"+sev
                    +"-behind-preparing-sev"+pendingSev,vol,t0,
                    playingSource);
                return true;
            }
            token=++pendingGen;
            pendingSev=sev;
            pendingOwner=owner==null?"":owner;
            pendingPaused=false;
            // Wake lock before prepare so a screen-off sev3
            // prepare cannot be frozen mid-copy; 75s timeout,
            // refreshed at install.
            if(sev>=3) acquireWakeLocked(app,false);
        }
        MediaPlayer mp=null;
        android.os.ParcelFileDescriptor pfd=null;
        try{
            AudioAttributes aa=new AudioAttributes.Builder()
                .setUsage(directUsage(sev))
                .setContentType(
                    AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            // candidate chain: chosen-copy (app storage) ->
            // chosen URI -> exact Drip -> system default ->
            // bundled ONLY if every candidate fails prepare.
            // ensureChosenCopy (re)copies here too, so a sound
            // chosen before this feature, or whose async copy
            // has not finished, is copied on first play and
            // the copy is what plays. Each candidate is fully
            // prepared before accepting, and diagnostics
            // record why candidates failed.
            // Sev3: emergency sound first (copy -> URI),
            // then normal chosen as fallback. Sev1/2:
            // normal chosen only. Clear emergency = normal.
            Uri chosen=chosenUri(app);
            java.io.File copyFile=chosen!=null
                ?ensureChosenCopy(app,chosen,false):null;
            Uri emerg=sev>=3?emergencyUri(app):null;
            java.io.File emergCopy=emerg!=null
                ?ensureChosenCopy(app,emerg,true):null;
            // The user may have changed/cleared a slot while
            // copying: never play the stale choice or a copy
            // file that change just deleted.
            Uri chosenNow=chosenUri(app);
            if(chosen==null?chosenNow!=null
                    :!chosen.equals(chosenNow)){
                chosen=chosenNow; copyFile=null;
            }
            if(sev>=3){
                Uri emergNow=emergencyUri(app);
                if(emerg==null?emergNow!=null
                        :!emerg.equals(emergNow)){
                    emerg=emergNow; emergCopy=null;
                }
            }
            Uri drip=dripUri(app);
            Uri def=defaultToneUri(app);
            Uri[] candUris={null,emerg,null,chosen,drip,def};
            String[] candPaths={
                emergCopy!=null?emergCopy.getAbsolutePath():null,
                null,
                copyFile!=null?copyFile.getAbsolutePath():null,
                null,null,null};
            String[] candNames={"emergency-copy","emergency",
                "chosen-copy","chosen",
                "system-drip","system-default"};
            String candErr="";
            for(int ci=0;ci<candNames.length&&mp==null;ci++){
                if(candUris[ci]==null&&candPaths[ci]==null)
                    continue;
                boolean dup=false;
                if(candUris[ci]!=null)
                    for(int cj=0;cj<ci;cj++)
                        if(candUris[ci].equals(candUris[cj]))
                            dup=true;
                if(dup) continue;
                try{
                    Prepared prep=tryPrepare(app,aa,sev,
                        candUris[ci],candPaths[ci]);
                    mp=prep.mp; pfd=prep.pfd;
                    source=candNames[ci];
                }catch(Exception e2){
                    candErr+=candNames[ci]+":"+
                        e2.getClass().getSimpleName()+" ";
                    if(ci==0||ci==2){
                        // Copy exists but cannot play: drop it
                        // so the next play recopies from the
                        // URI instead of failing on it forever.
                        deleteChosenCopyFiles(app,ci==0);
                        recordCopyError(app,ci==0,
                            "copy-unplayable:"
                            +e2.getClass().getSimpleName());
                    }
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
            // Player volume 1.0, always. The usage above
            // routes to the notification (sev1/2) / alarm
            // (sev3) stream, and that stream's system volume
            // alone sets loudness: volume keys change it live
            // during playback and stream vol 0 is silent.
            // Scaling the player by vol/max on top of the
            // stream double-scales and felt fixed/wrong.
            mp.setVolume(1.0f,1.0f);
            final MediaPlayer mpRef=mp;
            mp.setOnCompletionListener(new MediaPlayer
                .OnCompletionListener(){
                public void onCompletion(MediaPlayer m){
                    synchronized(DirectSound.class){
                        if(player==mpRef) stopLocked();
                    }
                }});
            synchronized(DirectSound.class){
                if(suppressedByStopPure(sev,requestedAt,
                        stopAt(app))){
                    // Stop landed during prepare (and this
                    // request predates it): never start.
                    PLAY_OUTCOME.set("stopped");
                    if(token==pendingGen){
                        pendingSev=0; pendingOwner="";
                        pendingPaused=false;
                        releaseWakeIfIdleLocked();
                    }
                    try{ mp.release(); }catch(Exception ignored){}
                    if(pfd!=null) try{ pfd.close(); }
                        catch(Exception ignored){}
                    return true;
                }
                if(token!=pendingGen){
                    PLAY_OUTCOME.set("superseded");
                    // Superseded by a newer play or stopped by
                    // the user while preparing: discard, never
                    // start late. True = no fallback channel.
                    try{ mp.release(); }catch(Exception ignored){}
                    if(pfd!=null) try{ pfd.close(); }
                        catch(Exception ignored){}
                    return true;
                }
                if(player!=null&&(player.isPlaying()||paused)
                        &&((sev>=3&&playingSev>=3)
                           ||!shouldInterrupt(playingSev,sev))){
                    PLAY_OUTCOME.set("superseded");
                    // A sev3 loop took over meanwhile; it owns
                    // playback and its owner stays intact.
                    pendingSev=0; pendingOwner="";
                    pendingPaused=false;
                    releaseWakeIfIdleLocked();
                    try{ mp.release(); }catch(Exception ignored){}
                    if(pfd!=null) try{ pfd.close(); }
                        catch(Exception ignored){}
                    return true;
                }
                boolean startPaused=pendingPaused;
                pendingSev=0; pendingOwner=""; pendingPaused=false;
                if(player!=null) stopLocked();
                audioMgr=(AudioManager)app.getSystemService(
                    Context.AUDIO_SERVICE);
                if(audioMgr!=null)
                    vol=audioMgr.getStreamVolume(directStream(sev));
                if(sev>=3){
                    acquireWakeLocked(app,true);
                    // Emergency min volume: ONLY when the user
                    // explicitly turned it ON (default OFF,
                    // never enabled here) alarm volume gets a
                    // 40% floor for the loop, restored after.
                    // Otherwise never raise stream volume.
                    try{
                        if(audioMgr!=null
                                &&emergencyMinVolumeEnabled(app)){
                            int mx=audioMgr.getStreamMaxVolume(
                                AudioManager.STREAM_ALARM);
                            int target=EmergencyCoordinator
                                .minVolumeTarget(vol,mx,true);
                            if(target>vol){
                                raisedFromVol=vol;
                                raisedToVol=target;
                                persistRaisedLocked(app,
                                    vol,target);
                                audioMgr.setStreamVolume(
                                    AudioManager.STREAM_ALARM,
                                    target,0);
                                vol=target;
                            }
                        }
                    }catch(Exception ignored){}
                }
                if(audioMgr!=null&&Build.VERSION.SDK_INT>=26){
                    focusReq=new AudioFocusRequest.Builder(
                        sev>=3?AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                        :AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(aa).build();
                    audioMgr.requestAudioFocus(focusReq);
                }
                int maxVol=audioMgr!=null?audioMgr
                    .getStreamMaxVolume(directStream(sev)):-1;
                int streamPct=(vol>=0&&maxVol>0)
                    ?Math.round(volumeFraction(vol,maxVol)*100):-1;
                try{ app.getSharedPreferences(WeatherEngine.PREFS,
                    Context.MODE_PRIVATE).edit()
                    .putInt("directVolumePct",streamPct)
                    .putInt("directVolumeMax",maxVol).apply(); }
                catch(Exception ignored){}
                try{ mp.start(); }
                catch(Exception startErr){
                    // Prepared but start failed: try bundled
                    // once. This rare local-file prepare is
                    // the only prepare still under the lock.
                    try{ mp.release(); }catch(Exception ignored){}
                    if(pfd!=null){ try{ pfd.close(); }
                        catch(Exception ignored){} pfd=null; }
                    if("bundled".equals(source)) throw startErr;
                    mp=new MediaPlayer(); mp.setAudioAttributes(aa);
                    if(sev>=3) try{ mp.setWakeMode(app,
                        PowerManager.PARTIAL_WAKE_LOCK); }
                        catch(Exception ignored){}
                    mp.setDataSource(
                        toneFile(app).getAbsolutePath());
                    mp.setLooping(sev>=3);
                    mp.setVolume(1.0f,1.0f);
                    final MediaPlayer fbRef=mp;
                    mp.setOnCompletionListener(new MediaPlayer
                        .OnCompletionListener(){
                        public void onCompletion(MediaPlayer m){
                            synchronized(DirectSound.class){
                                if(player==fbRef) stopLocked();
                            }
                        }});
                    mp.prepare(); mp.start(); source="bundled";
                }
                player=mp; mp=null;
                openPfd=pfd; pfd=null;
                playingSev=sev; paused=false;
                playingOwner=owner==null?"":owner;
                playingSource=source;
                if(startPaused){
                    // Pause pressed while preparing (explicit).
                    userPaused=true;
                    try{ player.pause(); paused=true;
                        armPausedExpiryLocked(player); }
                    catch(Exception ignored){}
                    record(app,sev,"playing-paused",vol,t0,source);
                }else{
                    userPaused=false;
                    if(sev>=3) armSev3Deadline(player);
                    vibrate(app,sev);
                    record(app,sev,"playing",vol,t0,source);
                }
                return true;
            }
        }catch(Exception e){
            if(mp!=null) try{ mp.release(); }
                catch(Exception ignored){}
            if(pfd!=null) try{ pfd.close(); }
                catch(Exception ignored){}
            synchronized(DirectSound.class){
                if(token!=pendingGen) return true;
                pendingSev=0; pendingOwner=""; pendingPaused=false;
                // Genuine failure: old player stops too, so
                // the caller's sounding-channel fallback is
                // the only sound (never double, never silent).
                stopLocked();
            }
            try{ record(app,sev,
                "fail:"+e.getClass().getSimpleName(),vol,t0,source); }
            catch(Exception ignored){}
            return false;
        }
    }
    // v3.68 honest exposure check: Drip is claimed ONLY when
    // a notification ringtone titled Drip is actually visible
    // to this app inside the container. Default is labelled
    // system-default, never Drip. User-chosen URI wins.
    static Uri chosenUri(Context app){
        return slotUri(app,false);
    }
    static Uri emergencyUri(Context app){
        return slotUri(app,true);
    }
    static Uri slotUri(Context app,boolean emerg){
        try{
            String u=app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).getString(
                emerg?"emergSoundUri":"chosenSoundUri","");
            return u!=null&&u.length()>0?Uri.parse(u):null;
        }catch(Exception e){ return null; }
    }
    static String copyKey(boolean emerg,String part){
        return emerg?"emergCopy"+part:"chosenCopy"+part;
    }
    static String copyBase(boolean emerg){
        return emerg?"emergency_sound_copy":"chosen_sound_copy";
    }
    // One prepared candidate plus its pfd fallback descriptor
    // (local to the prepare, NOT a shared static: prepares now
    // run outside the class lock and may overlap a superseded
    // one). The pfd becomes openPfd only at install and is
    // closed in stopLocked; a discarded prepare closes its own.
    static class Prepared{
        MediaPlayer mp;
        android.os.ParcelFileDescriptor pfd;
    }
    // Prepare one candidate fully or throw. Exactly one of
    // uri/path is non-null.
    static Prepared tryPrepare(Context app,AudioAttributes aa,
            int sev,Uri uri,String path) throws Exception{
        MediaPlayer trial=new MediaPlayer();
        android.os.ParcelFileDescriptor localPfd=null;
        try{
            trial.setAudioAttributes(aa);
            if(sev>=3) try{ trial.setWakeMode(app,
                PowerManager.PARTIAL_WAKE_LOCK); }
                catch(Exception ignored){}
            if(path!=null){
                trial.setDataSource(path);
            }else try{ trial.setDataSource(app,uri); }
            catch(Exception e1){
                // Container content URIs sometimes need
                // an open file descriptor instead.
                android.os.ParcelFileDescriptor pfd=app
                    .getContentResolver()
                    .openFileDescriptor(uri,"r");
                if(pfd==null) throw e1;
                localPfd=pfd;
                trial.reset(); trial.setAudioAttributes(aa);
                if(sev>=3) try{ trial.setWakeMode(app,
                    PowerManager.PARTIAL_WAKE_LOCK); }
                    catch(Exception ignored){}
                trial.setDataSource(pfd.getFileDescriptor());
            }
            trial.prepare();
            Prepared out=new Prepared();
            out.mp=trial; out.pfd=localPfd;
            return out;
        }catch(Exception e){
            try{ trial.release(); }catch(Exception ignored){}
            if(localPfd!=null){ try{ localPfd.close(); }
                catch(Exception ignored){} }
            throw e;
        }
    }
    public static void setChosenUri(Context ctx,Uri u,String title){
        setSlotUri(ctx,u,title,false);
    }
    public static void setEmergencyUri(Context ctx,Uri u,String title){
        setSlotUri(ctx,u,title,true);
    }
    static void setSlotUri(Context ctx,Uri u,String title,
            final boolean emerg){
        final Context app=ctx.getApplicationContext();
        // COPY_LOCK (not the class lock): a slot change waits
        // only for an in-flight copy, never blocks Stop, and
        // an in-flight copy cannot resurrect the old choice's
        // copy prefs after this clear.
        synchronized(COPY_LOCK){
            app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putString(emerg?"emergSoundUri":"chosenSoundUri",
                    u==null?"":u.toString())
                .putString(emerg?"emergSoundTitle":"chosenSoundTitle",
                    title==null?"":title)
                .remove(copyKey(emerg,"Path"))
                .remove(copyKey(emerg,"ForUri"))
                .remove(copyKey(emerg,"Size"))
                .remove(copyKey(emerg,"Error"))
                .apply();
            // Old copy invalidated at once: it must never
            // play for the new (or cleared) choice.
            deleteChosenCopyFiles(app,emerg);
        }
        if(u!=null){
            // Copy off the caller's (UI) thread. play() also
            // ensures the copy, so an immediate test play
            // still uses the copy, never races it: both paths
            // serialise on COPY_LOCK while copying.
            final Uri fu=u;
            Thread t=new Thread(new Runnable(){
                public void run(){
                    synchronized(COPY_LOCK){
                        Uri cur=slotUri(app,emerg);
                        if(cur!=null&&cur.equals(fu))
                            ensureChosenCopy(app,fu,emerg);
                    }
                }});
            t.setDaemon(true);
            t.start();
        }
    }
    // Copy the chosen sound into app-private storage, or
    // return the existing valid copy for this exact URI.
    // Returns null (and records chosenCopyError) when the
    // sound is empty, over the size cap, truncated, or
    // unreadable; the caller then falls back to the URI.
    // Serialised on COPY_LOCK so a half-written copy is
    // never observed and Stop never waits for a copy.
    static java.io.File ensureChosenCopy(Context app,Uri chosen,boolean emerg){
        synchronized(COPY_LOCK){
            return ensureChosenCopyLocked(app,chosen,emerg);
        }
    }
    static java.io.File ensureChosenCopyLocked(Context app,Uri chosen,boolean emerg){
        try{
            SharedPreferences pr=app.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            String uriStr=chosen.toString();
            String path=pr.getString(copyKey(emerg,"Path"),"");
            if(path!=null&&path.length()>0
                    &&uriStr.equals(
                        pr.getString(copyKey(emerg,"ForUri"),""))){
                java.io.File f=new java.io.File(path);
                if(isInFilesDir(app,f)&&f.isFile()
                        &&f.length()==pr.getLong(copyKey(emerg,"Size"),-1)
                        &&chosenCopySizeOk(f.length()))
                    return f;
                // Stale/corrupt copy: remove before recopying.
                deleteChosenCopyFiles(app,emerg);
                pr.edit().remove(copyKey(emerg,"Path"))
                    .remove(copyKey(emerg,"ForUri"))
                    .remove(copyKey(emerg,"Size")).apply();
            }
            long declared=queryDeclaredSize(app,chosen);
            if(declared>CHOSEN_COPY_MAX_BYTES){
                recordCopyError(app,emerg,"too-large "+declared
                    +" bytes, cap "+CHOSEN_COPY_MAX_BYTES);
                return null;
            }
            if(declared==0){
                recordCopyError(app,emerg,"empty file");
                return null;
            }
            java.io.File dir=app.getFilesDir();
            if(dir==null){
                recordCopyError(app,emerg,"no app storage");
                return null;
            }
            String ext=chosenExtension(app,chosen);
            java.io.File tmp=new java.io.File(dir,
                copyBase(emerg)+".tmp");
            java.io.File dst=new java.io.File(dir,
                copyBase(emerg)
                +(ext.length()>0?"."+ext:""));
            long total=0; boolean tooLarge=false;
            java.io.InputStream in=null;
            java.io.FileOutputStream out=null;
            try{
                in=app.getContentResolver().openInputStream(chosen);
                if(in==null) throw new java.io.IOException(
                    "no stream for chosen URI");
                out=new java.io.FileOutputStream(tmp);
                byte[] buf=new byte[16384]; int n;
                while((n=in.read(buf))>0){
                    total+=n;
                    if(total>CHOSEN_COPY_MAX_BYTES){
                        tooLarge=true; break;
                    }
                    out.write(buf,0,n);
                }
                out.flush();
                try{ out.getFD().sync(); }
                catch(Exception ignored){}
            }catch(Exception e){
                closeQuietly(in); closeQuietly(out);
                try{ tmp.delete(); }catch(Exception ignored){}
                recordCopyError(app,emerg,
                    e.getClass().getSimpleName());
                return null;
            }
            closeQuietly(in); closeQuietly(out);
            if(tooLarge){
                try{ tmp.delete(); }catch(Exception ignored){}
                recordCopyError(app,emerg,"too-large over cap "
                    +CHOSEN_COPY_MAX_BYTES+" bytes");
                return null;
            }
            if(!chosenCopySizeOk(total)){
                try{ tmp.delete(); }catch(Exception ignored){}
                recordCopyError(app,emerg,"empty file");
                return null;
            }
            if(declared>0&&total!=declared){
                try{ tmp.delete(); }catch(Exception ignored){}
                recordCopyError(app,emerg,"truncated copy "+total
                    +" of "+declared+" bytes");
                return null;
            }
            if(dst.exists()) dst.delete();
            if(!tmp.renameTo(dst)){
                try{ tmp.delete(); }catch(Exception ignored){}
                recordCopyError(app,emerg,"could not save copy");
                return null;
            }
            deleteStaleChosenCopies(app,dst,emerg);
            pr.edit().putString(copyKey(emerg,"Path"),
                    dst.getAbsolutePath())
                .putString(copyKey(emerg,"ForUri"),uriStr)
                .putLong(copyKey(emerg,"Size"),total)
                .remove(copyKey(emerg,"Error")).apply();
            return dst;
        }catch(Exception e){
            recordCopyError(app,emerg,e.getClass().getSimpleName());
            return null;
        }
    }
    static void closeQuietly(java.io.Closeable c){
        if(c!=null) try{ c.close(); }catch(Exception ignored){}
    }
    static void recordCopyError(Context app,boolean emerg,String err){
        try{
            app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putString(copyKey(emerg,"Error"),err==null?"":err)
                .remove(copyKey(emerg,"Path"))
                .remove(copyKey(emerg,"ForUri"))
                .remove(copyKey(emerg,"Size")).apply();
        }catch(Exception ignored){}
    }
    static boolean isInFilesDir(Context app,java.io.File f){
        try{
            java.io.File dir=app.getFilesDir();
            if(dir==null) return false;
            return dir.getCanonicalPath().equals(
                f.getCanonicalFile().getParent());
        }catch(Exception e){ return false; }
    }
    static void deleteChosenCopyFiles(Context app,boolean emerg){
        synchronized(COPY_LOCK){
            deleteStaleChosenCopies(app,null,emerg);
        }
    }
    // Delete this slot's copy files in app storage except keep.
    static void deleteStaleChosenCopies(Context app,
            java.io.File keep,boolean emerg){
        try{
            java.io.File dir=app.getFilesDir();
            if(dir==null) return;
            java.io.File[] files=dir.listFiles();
            if(files==null) return;
            for(int i=0;i<files.length;i++){
                if(!files[i].getName()
                        .startsWith(copyBase(emerg)))
                    continue;
                if(keep!=null&&files[i].getAbsolutePath()
                        .equals(keep.getAbsolutePath()))
                    continue;
                try{ files[i].delete(); }
                catch(Exception ignored){}
            }
        }catch(Exception ignored){}
    }
    // Declared size via OpenableColumns, -1 when unknown
    // (system ringtone URIs often do not expose it; the
    // streaming cap check still applies either way).
    static long queryDeclaredSize(Context app,Uri uri){
        android.database.Cursor c=null;
        try{
            c=app.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.SIZE},
                null,null,null);
            if(c!=null&&c.moveToFirst()){
                int idx=c.getColumnIndex(
                    android.provider.OpenableColumns.SIZE);
                if(idx>=0&&!c.isNull(idx)) return c.getLong(idx);
            }
        }catch(Exception ignored){}
        finally{ if(c!=null) try{ c.close(); }
            catch(Exception ignored){} }
        return -1;
    }
    static String chosenExtension(Context app,Uri uri){
        String ext=null;
        try{
            String mime=app.getContentResolver().getType(uri);
            if(mime!=null) ext=android.webkit.MimeTypeMap
                .getSingleton().getExtensionFromMimeType(mime);
        }catch(Exception ignored){}
        if(ext==null||ext.length()==0){
            try{
                String seg=uri.getLastPathSegment();
                if(seg!=null){
                    int dot=seg.lastIndexOf('.');
                    if(dot>=0&&dot<seg.length()-1)
                        ext=seg.substring(dot+1);
                }
            }catch(Exception ignored){}
        }
        if(ext==null) return "";
        ext=ext.toLowerCase(java.util.Locale.US)
            .replaceAll("[^a-z0-9]","");
        return ext.length()<=5?ext:"";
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
            if(chosen!=null&&chosen.length()>0){
                sb.append("\nChosen sound: ").append(chosen);
                String copyPath=pr.getString("chosenCopyPath","");
                String copyErr=pr.getString("chosenCopyError","");
                if(copyPath!=null&&copyPath.length()>0)
                    sb.append("\nChosen copy: saved in app storage (")
                      .append(pr.getLong("chosenCopySize",0)/1024)
                      .append(" KB), plays first");
                else
                    sb.append("\nChosen copy: not saved")
                      .append(copyErr!=null&&copyErr.length()>0
                          ?" ("+copyErr+")":"")
                      .append("; chosen URI will be used");
            }else if(drip==null)
                sb.append("\nNo chosen sound. Use Choose sound below and pick your Drip file/system sound; it will be stored and used for alerts.");
            String emergTitle=pr.getString("emergSoundTitle","");
            if(emergTitle!=null&&emergTitle.length()>0){
                sb.append("\nEmergency sound: ").append(emergTitle);
                String ePath=pr.getString("emergCopyPath","");
                sb.append(ePath!=null&&ePath.length()>0
                    ?" (copy saved, plays first for emergency)"
                    :" (URI will be used for emergency)");
            }else
                sb.append("\nEmergency sound: same as chosen sound (fallback)");
            sb.append("\n").append(detailsLine(app));
            sb.append("\nPlayer: ").append(playerState());
            return sb.toString();
        }catch(Exception e){ return "Sound check failed"; }
    }
    public static synchronized String playerState(){
        String deferred=deferredSev>0
            ?" (deferred sev"+deferredSev+" waiting)":"";
        if(player==null) return (pendingSev>0
            ?"preparing sev"+pendingSev:"stopped")+deferred;
        try{ if(player.isPlaying())
            return "playing sev"+playingSev+deferred; }
        catch(Exception ignored){}
        return (paused?"paused sev"+playingSev:"stopped")
            +deferred;
    }
    // Sev3 loop capped at 60s from (re)start, then release.
    // Generation+identity guard: an old timer can never kill
    // a later player. Resume/takeover re-arm a fresh cap, so
    // a loop paused past the old deadline cannot run forever.
    static void armSev3Deadline(final MediaPlayer mine){
        final int gen=++generation;
        Runnable due=new Runnable(){ public void run(){
            synchronized(DirectSound.class){
                if(gen==generation&&player==mine
                        &&playingSev>=3&&!paused)
                    stopLocked();
            }}};
        new Handler(Looper.getMainLooper())
            .postDelayed(due,60000);
        // Background backstop: a frozen main looper must not
        // leave a manual/test sev3 loop sounding past 60s.
        Thread t=new Thread(new Runnable(){public void run(){
            try{ Thread.sleep(60000); }
            catch(InterruptedException e){ return; }
            due.run();
        }});
        t.setDaemon(true); t.start();
    }
    // v5.01-A paused expiry: a paused player (sev3 loop or
    // sev1/2) must not sit indefinite holding raised
    // volume / blocking the deferred slot. Still paused
    // after 60s = release; resume re-arms its own caps.
    private static int pausedGen=0;
    static void armPausedExpiryLocked(final MediaPlayer mine){
        final int gen=++pausedGen;
        Runnable due=new Runnable(){ public void run(){
            synchronized(DirectSound.class){
                if(gen==pausedGen&&player==mine&&paused)
                    stopLocked();
            }}};
        new Handler(Looper.getMainLooper())
            .postDelayed(due,60000);
        Thread t=new Thread(new Runnable(){public void run(){
            try{ Thread.sleep(60000); }
            catch(InterruptedException e){ return; }
            due.run();
        }});
        t.setDaemon(true); t.start();
    }
    public static synchronized boolean pause(){
        try{
            if(player!=null&&player.isPlaying()){
                player.pause(); paused=true; userPaused=true;
                armPausedExpiryLocked(player);
                // Repeating sev3 vibration must not buzz on
                // while the sound is paused.
                cancelVibration(appCtx);
                return true;
            }
        }catch(Exception ignored){}
        return false;
    }
    public static synchronized boolean resume(){
        try{
            if(player!=null&&paused){
                // Re-read system volume is unnecessary: player
                // volume stays 1.0 and the usage stream volume
                // governs loudness live, exactly as set by
                // the user. Never scale, never raise.
                player.setVolume(1.0f,1.0f);
                player.start(); paused=false; userPaused=false;
                pausedGen++;
                if(playingSev>=3){
                    if(appCtx!=null) acquireWakeLocked(appCtx,true);
                    armSev3Deadline(player);
                    if(appCtx!=null) vibrate(appCtx,playingSev);
                }
                return true;
            }
        }catch(Exception ignored){}
        return false;
    }
    // Stop button / reset: stop player + vibration.
    // v3.80 last play details history thake, screenshot-e
    // karon bojha jay; stop-e muche fela hoy na.
    public static synchronized void stopAndReset(Context ctx){
        cancelAllDeferredLocked();
        cancelPendingLocked();
        stopLocked();
        try{
            Context app=ctx.getApplicationContext();
            Vibrator v=(Vibrator)app.getSystemService(
                Context.VIBRATOR_SERVICE);
            if(v!=null) v.cancel();
            // Details history rakha holo (v3.80).
        }catch(Exception ignored){}
    }
    // Bundled tone ships as base64 text resource (repo push is
    // UTF-8 only); decode once to cache, MediaPlayer plays it.
    static java.io.File toneFile(Context app) throws Exception{
        // Two prepares (new + superseded) must not decode/
        // write the same cache file at once.
        synchronized(TONE_LOCK){ return toneFileLocked(app); }
    }
    static java.io.File toneFileLocked(Context app) throws Exception{
        java.io.File f=new java.io.File(app.getCacheDir(),
            "alert_tone_drip_v366.wav");
        java.io.InputStream in=app.getResources()
            .openRawResource(R.raw.alert_tone);
        java.io.ByteArrayOutputStream bos=
            new java.io.ByteArrayOutputStream();
        byte[] buf=new byte[8192]; int n;
        try{ while((n=in.read(buf))>0) bos.write(buf,0,n); }
        finally{ in.close(); }
        byte[] wav=android.util.Base64.decode(
            bos.toString("UTF-8"),android.util.Base64.DEFAULT);
        // Exact length is the validity check: a partial
        // cache from an old build (process death mid-write,
        // still >10000 bytes) is healed, never played.
        if(f.exists()&&f.length()==wav.length) return f;
        // v4.95 tone cache atomic: write tmp + fsync +
        // rename, so no reader/process-death can ever
        // observe a half-written tone as the cache file.
        java.io.File tmp=new java.io.File(app.getCacheDir(),
            "alert_tone_drip_v366.wav.tmp");
        java.io.FileOutputStream out=new java.io.FileOutputStream(tmp);
        try{
            out.write(wav); out.flush();
            try{ out.getFD().sync(); }catch(Exception ignored){}
        }finally{ out.close(); }
        if(f.exists()) f.delete();
        if(!tmp.renameTo(f)){
            try{ tmp.delete(); }catch(Exception ignored){}
            throw new java.io.IOException("tone cache rename failed");
        }
        return f;
    }
    static void vibrate(Context app,int sev){
        try{
            if(app==null) return;
            Vibrator v=(Vibrator)app.getSystemService(
                Context.VIBRATOR_SERVICE);
            if(v==null) return;
            // Sev3 pattern repeats (index 0) for as long as
            // the sev3 loop runs; every stop path, pause and
            // the 60s deadline cancel it via stopLocked/
            // pause. Trailing 800ms gap keeps repeats apart.
            long[] pat=sev>=3?new long[]{0,400,200,400,800}
                             :new long[]{0,250,120,250};
            int repeat=vibrationRepeatIndex(sev);
            if(Build.VERSION.SDK_INT>=26){
                AudioAttributes aa=new AudioAttributes.Builder()
                    .setUsage(directUsage(sev))
                    .setContentType(
                        AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
                v.vibrate(VibrationEffect
                    .createWaveform(pat,repeat),aa);
            } else v.vibrate(pat,repeat);
        }catch(Exception ignored){}
    }
    static void cancelVibration(Context app){
        try{
            if(app==null) return;
            Vibrator v=(Vibrator)app.getSystemService(
                Context.VIBRATOR_SERVICE);
            if(v!=null) v.cancel();
        }catch(Exception ignored){}
    }
    static synchronized void stopLocked(){
        // Repeating sev3 vibration ends with the sound on
        // every path: stop, ack, completion, 60s deadline,
        // interrupt, and play failure cleanup.
        cancelVibration(appCtx);
        if(player!=null){
            try{ player.stop(); }catch(Exception ignored){}
            try{ player.release(); }catch(Exception ignored){}
        }
        player=null; playingSev=0; paused=false; userPaused=false; generation++; pausedGen++; playingOwner="";
        playingSource="";
        if(openPfd!=null){ try{ openPfd.close(); }
            catch(Exception ignored){} openPfd=null; }
        try{
            if(audioMgr!=null&&focusReq!=null
               &&Build.VERSION.SDK_INT>=26)
                audioMgr.abandonAudioFocusRequest(focusReq);
        }catch(Exception ignored){}
        focusReq=null;
        // v4.95 wakelock pending sev3: stopping the current
        // player (e.g. a sev1/2 completing while a sev3 is
        // still preparing) must not release the lock the
        // pending sev3 prepare is relying on screen-off.
        // Release only when nothing sev3 is pending/playing;
        // stop/stopAndReset cancel pending first, so a user
        // stop still releases at once.
        releaseWakeIfIdleLocked();
        // Min-volume ferot: user majhe volume bodle thakle
        // tar notun level-e hat na.
        boolean volumeSettled=raisedFromVol<0;
        try{
            if(raisedFromVol>=0&&audioMgr!=null){
                if(audioMgr.getStreamVolume(
                        AudioManager.STREAM_ALARM)==raisedToVol)
                    audioMgr.setStreamVolume(
                        AudioManager.STREAM_ALARM,raisedFromVol,0);
                // Restored, or user changed it meanwhile:
                // either way the record may clear. With no
                // AudioManager it stays for orphan restore.
                volumeSettled=true;
            }
        }catch(Exception ignored){}
        raisedFromVol=-1; raisedToVol=-1;
        if(volumeSettled) clearPersistedRaisedLocked(appCtx);
    }
    public static synchronized void stop(){
        // Stop means stop: every deferred sev1/2 cancelled.
        cancelAllDeferredLocked();
        cancelPendingLocked();
        stopLocked();
    }
    static void record(Context app,int sev,String result,int vol,
            long t0,String source){
        try{
            long now=System.currentTimeMillis();
            int max=-1; String mode="unknown";
            try{
                AudioManager am=(AudioManager)app.getSystemService(
                    Context.AUDIO_SERVICE);
                if(am!=null){
                    max=am.getStreamMaxVolume(directStream(sev));
                    mode=ringerModeName(am.getRingerMode());
                }
            }catch(Exception ignored){}
            int pct=(vol>=0&&max>0)
                ?Math.round(volumeFraction(vol,max)*100):-1;
            app.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putLong("directPlayAt",now)
                .putString("directUsage",usageName(sev))
                .putString("directResult",result)
                .putInt("directVolume",vol)
                .putInt("directVolumeMax",max)
                .putInt("directVolumePct",pct)
                .putInt("directSev",sev)
                .putString("directRingerMode",mode)
                .putLong("directMs",now-t0)
                .putString("directSource",source)
                .apply();
        }catch(Exception ignored){}
    }
    // App main volume: the Sound page bar. Dragging it is
    // the user's own action and sets notification+alarm
    // streams together; nothing here runs on its own and
    // the app never raises volume by itself.
    public static int appVolumePct(Context ctx){
        try{
            AudioManager am=(AudioManager)ctx.getSystemService(
                Context.AUDIO_SERVICE);
            if(am==null) return 0;
            int vol=am.getStreamVolume(
                AudioManager.STREAM_NOTIFICATION);
            int max=am.getStreamMaxVolume(
                AudioManager.STREAM_NOTIFICATION);
            return Math.round(volumeFraction(vol,max)*100);
        }catch(Exception e){ return 0; }
    }
    public static void setAppVolumePct(Context ctx,int pct){
        try{
            int p=Math.max(0,Math.min(100,pct));
            AudioManager am=(AudioManager)ctx.getSystemService(
                Context.AUDIO_SERVICE);
            if(am==null) return;
            int[] streams={AudioManager.STREAM_NOTIFICATION,
                AudioManager.STREAM_ALARM};
            for(int i=0;i<streams.length;i++){
                int max=am.getStreamMaxVolume(streams[i]);
                int target=Math.round(max*p/100f);
                am.setStreamVolume(streams[i],target,0);
            }
            ctx.getSharedPreferences(WeatherEngine.PREFS,
                Context.MODE_PRIVATE).edit()
                .putInt("appVolumePct",p).apply();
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
                +" mode="+pr.getString("directRingerMode","?")
                +" chosen="+pr.getString("directChosenTitle","")
                +" candErr="+pr.getString("directCandidateError","");
        }catch(Exception e){ return "Direct sound: unknown"; }
    }

    // v3.80 sound details, pending page-er moto: source,
    // volume, phone silent/vibrate/normal, play time.
    // Phone default system-i thake, app volume baray na.
    public static String detailsLine(Context ctx){
        try{
            SharedPreferences pr=ctx.getSharedPreferences(
                WeatherEngine.PREFS,Context.MODE_PRIVATE);
            long at=pr.getLong("directPlayAt",0);
            if(at<=0) return "Sound last play: not played yet"
                +"\nPhone mode now: "+currentRingerMode(ctx)
                +", phone default system";
            java.text.SimpleDateFormat f=
                new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.US);
            StringBuilder sb=new StringBuilder();
            sb.append("Sound last play: ")
              .append(f.format(new java.util.Date(at)))
              .append(", sev").append(pr.getInt("directSev",0))
              .append(" ").append(pr.getString("directUsage","?"))
              .append(" ").append(pr.getString("directResult","?"))
              .append(" in ").append(pr.getLong("directMs",0))
              .append("ms");
            sb.append("\nSound source: ")
              .append(pr.getString("directSource","bundled"));
            String chosen=pr.getString("directChosenTitle","");
            if(chosen!=null&&chosen.length()>0)
                sb.append(" (").append(chosen).append(")");
            sb.append("\nSound volume: ")
              .append(pr.getInt("directVolume",-1)).append("/")
              .append(pr.getInt("directVolumeMax",-1))
              .append(" (").append(pr.getInt("directVolumePct",-1))
              .append("%), phone default, app baray na");
            sb.append("\nPhone mode at play: ")
              .append(pr.getString("directRingerMode","unknown"))
              .append(", now: ").append(currentRingerMode(ctx));
            String err=pr.getString("directCandidateError","");
            if(err!=null&&err.length()>0)
                sb.append("\nSound candidate error: ").append(err);
            sb.append("\nPlayer: ").append(playerState());
            return sb.toString();
        }catch(Exception e){ return "Sound details: unknown"; }
    }
    static String currentRingerMode(Context ctx){
        try{
            AudioManager am=(AudioManager)ctx.getSystemService(
                Context.AUDIO_SERVICE);
            if(am!=null) return ringerModeName(am.getRingerMode());
        }catch(Exception ignored){}
        return "unknown";
    }
}
