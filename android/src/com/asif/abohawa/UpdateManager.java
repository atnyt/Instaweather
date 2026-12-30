package com.asif.abohawa;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.ClipData;
import java.security.MessageDigest;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;
import org.json.JSONObject;
import java.io.*;
import java.net.*;

public class UpdateManager {
    static final String[] VERSION_URLS={
        "https://raw.githubusercontent.com/atnyt/Instaweather/main/version.json",
        "https://api.github.com/repos/atnyt/Instaweather/contents/version.json?ref=main",
        "https://github.com/atnyt/Instaweather/raw/main/version.json",
        "https://cdn.jsdelivr.net/gh/atnyt/Instaweather@main/version.json"
    };
    static final String[] APK_URLS={
        "https://api.github.com/repos/atnyt/Instaweather/contents/releases/instaweather.apk.b64?ref=main",
        "https://raw.githubusercontent.com/atnyt/Instaweather/main/releases/instaweather.apk.b64",
        "https://github.com/atnyt/Instaweather/raw/main/releases/instaweather.apk.b64",
        "https://cdn.jsdelivr.net/gh/atnyt/Instaweather@main/releases/instaweather.apk.b64"
    };
    public static String lastError="";
    // The running code's own version. In the HarmonyOS container the
    // package manager can report the OLD version after an update install
    // while this (new) code is already running, which kept the
    // "Update available" banner on screen forever. The embedded code is
    // ground truth for what is running, so never report less than it.
    static final int SELF_CODE=238;
    static final String SELF_NAME="5.18";
    static final String RELEASE_PAGE="https://github.com/atnyt/Instaweather";
    static final long CHECK_INTERVAL=6*60*60*1000L;

    static SharedPreferences p(Context c){return c.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE);}
    public static int installedCode(Context c){
        int code=SELF_CODE;
        try{ PackageInfo pi=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
            int pc=Build.VERSION.SDK_INT>=28?(int)pi.getLongVersionCode():pi.versionCode;
            if(pc>code) code=pc;
        }catch(Exception e){}
        return code;
    }
    public static String installedName(Context c){
        try{ PackageInfo pi=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
            int pc=Build.VERSION.SDK_INT>=28?(int)pi.getLongVersionCode():pi.versionCode;
            if(pc>=SELF_CODE&&pi.versionName!=null) return pi.versionName;
        }catch(Exception e){}
        return SELF_NAME;
    }
    // Clear every cached pending-update field once the pending version is
    // installed (or older). Returns true if a stale pending was cleared.
    public static boolean clearStalePending(Context ctx){
        SharedPreferences pr=p(ctx);
        int pending=pr.getInt("pendingCode",0);
        // Poisoned pending (absurdly far ahead) can never be
        // installed and would block every real update: drop it.
        if(pending>installedCode(ctx)+500){
            clearPending(ctx); cleanupUpdateFiles(ctx); return true;
        }
        if(pending>0&&pending<=installedCode(ctx)){
            pr.edit().remove("pendingCode").remove("pendingName")
                .remove("pendingApkUrl").remove("pendingNotes")
                .remove("pendingSince").remove("pendingLowerCode")
                .remove("pendingLowerCount").apply();
            if(pr.getInt("notifiedUpdateCode",0)<=installedCode(ctx))
                pr.edit().remove("notifiedUpdateCode").apply();
            cleanupUpdateFiles(ctx);
            return true;
        }
        return false;
    }
    static void clearPending(Context ctx){
        p(ctx).edit().remove("pendingCode").remove("pendingName")
            .remove("pendingApkUrl").remove("pendingNotes")
            .remove("pendingSince").remove("pendingLowerCode")
            .remove("pendingLowerCount").apply();
    }
    // v5.01-A temp APK leak: downloaded/validate files are
    // removed once the update is installed/cleared or a
    // download fails, never left in cache/files forever.
    static void cleanupUpdateFiles(Context ctx){
        cleanupUpdateFiles(ctx,true);
    }
    // includeApk=false on a failed download: the APK file
    // may be the one the installer is currently reading
    // from a previous launch; deleting it mid-install
    // breaks that install. Only temp/validate files go.
    static void cleanupUpdateFiles(Context ctx,
            boolean includeApk){
        try{
            File cache=ctx.getCacheDir();
            if(cache!=null){
                if(includeApk)
                    new File(cache,"instaweather-update.apk")
                        .delete();
                File[] files=cache.listFiles();
                if(files!=null) for(File f:files)
                    if(f.getName().startsWith("validate-update-"))
                        f.delete();
            }
            File filesDir=ctx.getFilesDir();
            if(filesDir!=null)
                new File(filesDir,"instaweather-update.tmp").delete();
        }catch(Exception ignored){}
    }
    // v5.01-A per-purpose download caps: version.json is
    // tiny, the APK b64 is under 1 MB today; a mirror
    // streaming 20 MB x4 into memory is refused early.
    static final long VERSION_MAX_BYTES=64*1024L;
    static final long APK_B64_MAX_BYTES=8*1024*1024L;
    static final long APK_MAX_BYTES=6*1024*1024L;
    static byte[] httpGetBytes(String url)throws Exception{
        return httpGetBytes(url,APK_B64_MAX_BYTES);
    }
    static byte[] httpGetBytes(String url,long maxBytes)throws Exception{
        String u=url+(url.contains("?")?"&":"?")+"t="+System.currentTimeMillis();
        // Redirects are followed MANUALLY and every hop
        // (including the final URL) must pass the same
        // allowlist as the initial URL: auto-follow let a
        // mirror redirect the download anywhere.
        HttpURLConnection con=null;
        for(int hop=0;hop<=5;hop++){
            if(!allowedApkUrl(u))
                throw new Exception("update URL not allowed");
            con=(HttpURLConnection)new URL(u).openConnection();
            con.setInstanceFollowRedirects(false);
            con.setUseCaches(false); con.setRequestProperty("Cache-Control","no-cache");
            con.setConnectTimeout(5000); con.setReadTimeout(6000);
            con.setRequestProperty("User-Agent","Instaweather/2.9 (personal weather app)");
            con.setRequestProperty("Accept","application/vnd.github.raw+json, application/json");
            int rc0=con.getResponseCode();
            if(rc0>=300&&rc0<400){
                String loc=con.getHeaderField("Location");
                con.disconnect();
                if(loc==null||loc.length()==0)
                    throw new Exception("redirect without location");
                u=new URL(new URL(u),loc).toString();
                continue;
            }
            break;
        }
        if(con==null||!allowedApkUrl(con.getURL().toString()))
            throw new Exception("final update URL not allowed");
        InputStream in=null;
        try{
            int rc=con.getResponseCode();
            if(rc<200||rc>=300) throw new Exception("HTTP "+rc);
            in=con.getInputStream();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[8192]; int n;
            long deadline=System.currentTimeMillis()+45000;
            while((n=in.read(buf))>0){
                out.write(buf,0,n);
                if(out.size()>maxBytes) throw new Exception("file too large");
                if(System.currentTimeMillis()>deadline) throw new Exception("download timed out");
            }
            return out.toByteArray();
        }finally{
            try{if(in!=null)in.close();}catch(Exception e){}
            try{con.disconnect();}catch(Exception e){}
        }
    }
    static String httpGet(String url)throws Exception{
        return new String(httpGetBytes(url,VERSION_MAX_BYTES),"UTF-8");
    }
    static boolean allowedApkUrl(String url){
        if(url==null) return false;
        // Path traversal / encoded traversal must never ride
        // on an otherwise-allowed prefix.
        String low=url.toLowerCase(java.util.Locale.US);
        if(url.contains("..")||low.contains("%2e%2e")
                ||url.contains("\\")) return false;
        return url.startsWith("https://raw.githubusercontent.com/atnyt/Instaweather/")
            ||url.startsWith("https://github.com/atnyt/Instaweather/")
            ||url.startsWith("https://api.github.com/repos/atnyt/Instaweather/")
            ||url.startsWith("https://cdn.jsdelivr.net/gh/atnyt/Instaweather@");
    }
    // v4.95 mirror validity (pure): sane code (v4.94
    // poison guard kept), and a newer release must carry
    // a name + allowed APK URL. A not-newer answer needs
    // no URL (it only proves latest).
    static boolean mirrorUsablePure(int code,int installed,
            String vName,boolean apkUrlAllowed){
        // Poison cap +500 (the old +50 hard-expired genuine
        // updates after a long gap), plus versionName
        // sanity: a plausible dotted numeric name only.
        if(code<=0||code>installed+500) return false;
        if(code>installed&&(vName==null||vName.length()==0
                ||!apkUrlAllowed||!versionNameSane(vName)))
            return false;
        return true;
    }
    static boolean versionNameSane(String vName){
        if(vName==null) return false;
        String[] p=vName.trim().split("\\.");
        if(p.length<2||p.length>3) return false;
        try{
            int major=Integer.parseInt(p[0]);
            int minor=Integer.parseInt(p[1]);
            if(major<1||major>99||minor<0||minor>999) return false;
            // No sign/space/leading-zero major ("05.00",
            // "+5.00" are not our release spelling).
            if(!p[0].equals(String.valueOf(major))) return false;
            if(p.length==3){
                int patch=Integer.parseInt(p[2]);
                if(patch<0||patch>999) return false;
            }
            return true;
        }catch(Exception e){ return false; }
    }
    // Numeric tuple compare; -2 when either is insane.
    static int versionNameCompare(String a,String b){
        if(!versionNameSane(a)||!versionNameSane(b)) return -2;
        String[] pa=a.trim().split("\\.");
        String[] pb=b.trim().split("\\.");
        for(int i=0;i<3;i++){
            int va=i<pa.length?Integer.parseInt(pa[i]):0;
            int vb=i<pb.length?Integer.parseInt(pb[i]):0;
            if(va!=vb) return va<vb?-1:1;
        }
        return 0;
    }
    // A newer code must not carry an older/absurd name:
    // name at least the installed name, major at most
    // installed major + 2.
    static boolean versionNamePlausible(String vName,
            String installedName){
        if(!versionNameSane(vName)) return false;
        if(installedName==null||!versionNameSane(installedName))
            return true;
        if(versionNameCompare(vName,installedName)<0)
            return false;
        int major=Integer.parseInt(vName.trim().split("\\.")[0]);
        int instMajor=Integer.parseInt(
            installedName.trim().split("\\.")[0]);
        return major<=instMajor+2;
    }
    // Returns: "new" update available, "latest" already latest, "skip" too soon, "error"
    static final java.util.concurrent.atomic.AtomicBoolean CHECKING=new java.util.concurrent.atomic.AtomicBoolean(false);
    public static String check(Context ctx,boolean force){
        if(!CHECKING.compareAndSet(false,true)) return "skip";
        try{ return checkInner(ctx,force); }
        finally{ CHECKING.set(false); }
    }
    private static String checkInner(Context ctx,boolean force){
        clearStalePending(ctx);
        SharedPreferences pr=p(ctx);
        long now=System.currentTimeMillis();
        if(!force && now-pr.getLong("lastUpdateCheck",0)<CHECK_INTERVAL) return "skip";
        // Error backoff: a failed check must not refire 4 mirror
        // requests on every resume/alarm. Exponential 5m..6h,
        // cleared on success; force (manual/installer) bypasses.
        if(!force && now<pr.getLong("updateNextCheckAt",0)) return "skip";
        pr.edit().putLong("lastUpdateAttempt",now).apply();
        try{
            // Take the HIGHEST versionCode across all sources: a stale
            // mirror (jsDelivr lagging behind) must not hide a newer release.
            final JSONObject[] results=new JSONObject[VERSION_URLS.length];
            final Exception[] errors=new Exception[VERSION_URLS.length];
            Thread[] ts=new Thread[VERSION_URLS.length];
            for(int i=0;i<VERSION_URLS.length;i++){
                final int idx=i;
                ts[i]=new Thread(new Runnable(){public void run(){
                    try{ results[idx]=new JSONObject(httpGet(VERSION_URLS[idx])); }
                    catch(Exception e){ errors[idx]=e; }
                }}); ts[i].start();
            }
            long deadline=System.currentTimeMillis()+7000;
            for(Thread t:ts){
                long wait=deadline-System.currentTimeMillis();
                if(wait>0) try{ t.join(wait); }catch(Exception e){}
            }
            // If the best answer so far is not newer than installed / the
            // known pending, a slow fresh source may still be coming while
            // a fast stale mirror (jsDelivr) already answered old. Wait a
            // little longer for unfinished sources before trusting stale.
            int knownPending=pr.getInt("pendingCode",0);
            for(int round=0;round<2;round++){
                int bestSoFar=-1; boolean anyAlive=false;
                for(int i=0;i<results.length;i++){
                    if(results[i]!=null) bestSoFar=Math.max(bestSoFar,results[i].optInt("versionCode",-1));
                    if(ts[i].isAlive()) anyAlive=true;
                }
                if(!anyAlive) break;
                if(bestSoFar>installedCode(ctx)&&bestSoFar>=knownPending) break;
                long extra=System.currentTimeMillis()+4000;
                for(Thread t:ts){
                    long wait=extra-System.currentTimeMillis();
                    if(wait>0) try{ t.join(wait); }catch(Exception e){}
                }
            }
            // v4.95 invalid mirror fallback: try mirrors
            // highest-code first and fall through to the
            // next VALID one. One poisoned/broken mirror
            // (absurd code, bad name/URL, missing fields)
            // used to fail the whole check even when
            // another mirror answered correctly.
            java.util.List<JSONObject> cands=
                new java.util.ArrayList<JSONObject>();
            Exception last=null;
            for(int i=0;i<results.length;i++){
                if(results[i]!=null) cands.add(results[i]);
                else if(errors[i]!=null) last=errors[i];
            }
            java.util.Collections.sort(cands,
                new java.util.Comparator<JSONObject>(){
                    public int compare(JSONObject a,JSONObject b){
                        return Integer.compare(
                            b.optInt("versionCode",-1),
                            a.optInt("versionCode",-1)); }});
            JSONObject j=null; int code=-1;
            for(JSONObject cand:cands){
                if(!mirrorUsablePure(cand.optInt("versionCode",-1),
                        installedCode(ctx),
                        cand.optString("versionName",""),
                        allowedApkUrl(cand.optString("apkUrl",""))))
                    continue;
                if(cand.optInt("versionCode",-1)>installedCode(ctx)
                        &&!versionNamePlausible(
                            cand.optString("versionName",""),
                            installedName(ctx)))
                    continue;
                j=cand; code=cand.optInt("versionCode",-1); break;
            }
            if(j==null) throw last!=null?last:
                new Exception("no valid update mirror answered");
            pr.edit().putLong("lastUpdateCheck",now)
                .remove("updateErrorCount").remove("updateNextCheckAt").apply();
            // Monotonic pending: a stale mirror must never downgrade the
            // banner (e.g. v2.6 shown while v2.7 was already known).
            int prevPending=pr.getInt("pendingCode",0);
            if(prevPending>code&&prevPending>installedCode(ctx)){
                // Monotonic, but not forever: a poisoned or
                // rolled-back pending must not block updates
                // for good. Accept the lower code when the
                // mirrors agree on it in two successful
                // checks, or when the pending is over 7 days
                // old (expiry). Highest-valid-mirror selection
                // above already guards a single stale mirror.
                long since=pr.getLong("pendingSince",0);
                boolean expired=since>0
                    &&now-since>7*86400000L;
                int lowerCount=pr.getInt("pendingLowerCode",0)==code
                    ?pr.getInt("pendingLowerCount",0)+1:1;
                if(!expired&&lowerCount<2){
                    pr.edit().putInt("pendingLowerCode",code)
                        .putInt("pendingLowerCount",lowerCount)
                        .apply();
                    lastError="";
                    return "new";
                }
                // fall through: accept code as the pending
            }
            if(code>installedCode(ctx)){
                String apkUrl=j.optString("apkUrl","");
                String vName=j.optString("versionName","");
                if(vName.length()>32) vName=vName.substring(0,32);
                if(vName.length()==0||!allowedApkUrl(apkUrl))
                    throw new Exception("bad update info from server");
                SharedPreferences.Editor ped=pr.edit()
                    .putInt("pendingCode",code)
                    .remove("pendingLowerCode")
                    .remove("pendingLowerCount");
                if(prevPending!=code||pr.getLong("pendingSince",0)<=0)
                    ped.putLong("pendingSince",now);
                ped.putString("pendingName",vName)
                    .putString("pendingApkUrl",apkUrl)
                    .putString("pendingNotes",j.optString("notes","").length()>500
                        ?j.optString("notes","").substring(0,500)
                        :j.optString("notes",""));
                ped.apply();
                if(pr.getInt("notifiedUpdateCode",0)!=code
                        ||!vName.equals(pr.getString(
                            "notifiedUpdateName",""))){
                    // Mark notified only after confirmed
                    // delivery (async on main thread).
                    final int fCode=code;
                    final String fName=vName;
                    WeatherEngine.notifyAlertSevMeta(ctx,
                        "Instaweather update available",
                        "Version "+vName+" is here. Open the app and tap Update.",
                        2001,1,null,new Runnable(){public void run(){
                            pr.edit().putInt("notifiedUpdateCode",fCode)
                                .putString("notifiedUpdateName",fName)
                                .apply();
                        }},null,System.currentTimeMillis(),
                        new WeatherEngine.AlertMeta("update",
                            System.currentTimeMillis(),0));
                }
                lastError="";
                return "new";
            }
            clearPending(ctx);
            if(pr.getInt("notifiedUpdateCode",0)<=installedCode(ctx))
                pr.edit().remove("notifiedUpdateCode").apply();
            lastError="";
            return "latest";
        }catch(Exception e){
            lastError=e.getClass().getSimpleName()+": "+e.getMessage();
            int fails=pr.getInt("updateErrorCount",0)+1;
            long delay=Math.min(CHECK_INTERVAL,
                5*60*1000L<<Math.min(6,fails-1));
            pr.edit().putInt("updateErrorCount",fails)
                .putLong("updateNextCheckAt",now+delay).apply();
            return "error";
        }
    }
    public static boolean hasPending(Context ctx){
        clearStalePending(ctx);
        return p(ctx).getInt("pendingCode",0)>installedCode(ctx);
    }
    // Recheck on resume (e.g. returning from the installer) without
    // hammering the network on every screen unlock.
    public static void checkOnResume(final Context ctx,final Runnable done){
        clearStalePending(ctx);
        SharedPreferences pr=p(ctx);
        boolean fromInstaller=pr.getInt("installerLaunchedFor",0)>0;
        if(fromInstaller) pr.edit().remove("installerLaunchedFor").apply();
        long now=System.currentTimeMillis();
        // Backoff on attempts (not only successes) so offline resumes do not
        // fire 4 requests every unlock; returning from installer bypasses.
        if(!fromInstaller && now-pr.getLong("lastUpdateAttempt",0)<60*1000L){
            if(done!=null) done.run();
            return;
        }
        // Force only when returning from the installer;
        // ordinary resumes respect the 6h check interval
        // instead of fetching 4 mirrors every unlock.
        final boolean forceCheck=fromInstaller;
        new Thread(new Runnable(){public void run(){
            try{ check(ctx,forceCheck); }catch(Exception e){}
            if(done!=null) done.run();
        }}).start();
    }
    public static boolean installerLaunched(Context ctx){
        int f=p(ctx).getInt("installerLaunchedFor",0);
        return f>0 && f==p(ctx).getInt("pendingCode",0);
    }
    public interface Status{ void show(String msg); }
    static final java.util.concurrent.atomic.AtomicBoolean
        downloading=new java.util.concurrent.atomic
            .AtomicBoolean(false);
    // Download APK (direct .apk or base64 .b64) and launch installer.
    public static void downloadAndInstall(final Activity act,final Status status){
        // Atomic claim first: check-then-set let two fast
        // taps both download/write the same APK file.
        if(!downloading.compareAndSet(false,true)){
            status.show("Update is already downloading. Please wait."); return; }
        clearStalePending(act);
        final SharedPreferences pr=p(act);
        if(!hasPending(act)){ downloading.set(false); status.show("You already have the newest version ("+installedName(act)+")."); return; }
        final String url=pr.getString("pendingApkUrl","");
        if(url==null||url.length()==0){ downloading.set(false); status.show("Update link not found. Check for updates again."); return; }
        if(Build.VERSION.SDK_INT>=26 && !act.getPackageManager().canRequestPackageInstalls()){
            downloading.set(false);
            status.show("Allow installing from this app first. Opening settings - turn Allow ON, come back and tap Update again.");
            try{
                Intent i=new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+act.getPackageName()));
                act.startActivity(i);
            }catch(Exception e){
                try{ act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+act.getPackageName()))); }catch(Exception e2){}
            }
            return;
        }
        status.show("Downloading update...");
        final int pendingCode=pr.getInt("pendingCode",0);
        final String pendingName=pr.getString("pendingName","");
        new Thread(new Runnable(){public void run(){
            try{
                java.util.List<String> tries=new java.util.ArrayList<String>();
                for(String au:APK_URLS) tries.add(au); // fresh API mirror first
                if(allowedApkUrl(url)&&!tries.contains(url)) tries.add(url);
                byte[] apk=null; Exception last=null;
                for(String tu:tries){
                    try{
                        byte[] raw=httpGetBytes(tu);
                        byte[] cand;
                        if(tu.contains(".b64"))
                            cand=Base64.decode(new String(raw,"UTF-8").replaceAll("\\s",""),Base64.DEFAULT);
                        else cand=raw;
                        if(cand.length>APK_MAX_BYTES)
                            throw new Exception("APK too large");
                        validateApk(act,cand,pendingCode,pendingName);
                        apk=cand; break;
                    }catch(Exception e){ last=e; }
                }
                if(apk==null) throw last!=null?last:new Exception("download failed");
                File tmp=new File(act.getFilesDir(),"instaweather-update.tmp");
                File f=new File(act.getCacheDir(),"instaweather-update.apk");
                FileOutputStream fos=new FileOutputStream(tmp);
                fos.write(apk); fos.close();
                if(f.exists()) f.delete();
                if(!tmp.renameTo(f)){
                    // cross-filesystem fallback
                    FileInputStream fis=new FileInputStream(tmp);
                    FileOutputStream fos2=new FileOutputStream(f);
                    byte[] buf=new byte[8192]; int n;
                    while((n=fis.read(buf))>0) fos2.write(buf,0,n);
                    fis.close(); fos2.close(); tmp.delete();
                }
                // v4.92 keep downloading=true until installer
                // actually launched: a fast second tap must not
                // overwrite the APK the installer is reading
                final Uri uri=Uri.parse("content://com.asif.abohawa.apkprovider/instaweather-update.apk");
                act.runOnUiThread(new Runnable(){public void run(){
                    // v4.94 clear only after launch attempt below
                    if(act.isFinishing()||act.isDestroyed()){
                        downloading.set(false); return; }
                    try{
                        Intent i=new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri,"application/vnd.android.package-archive");
                        i.setClipData(ClipData.newRawUri("",uri));
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_ACTIVITY_NEW_TASK);
                        act.startActivity(i);
                        // Keep pending (banner returns if install is cancelled);
                        // flag only hides banner until we resume.
                        p(act).edit().putInt("installerLaunchedFor",pendingCode).apply();
                        status.show("Installer opened. Tap Install / Update to finish.");
                    }catch(Exception e){
                        status.show("Could not open installer. Opening the GitHub page in your browser.");
                        try{ act.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(RELEASE_PAGE))); }catch(Exception e2){}
                    }
                    downloading.set(false);
                }});
            }catch(final Throwable e){
                downloading.set(false);
                cleanupUpdateFiles(act,false);
                act.runOnUiThread(new Runnable(){public void run(){
                    if(act.isFinishing()||act.isDestroyed()) return;
                    status.show("Download failed ("+e.getMessage()+"). Check your internet and tap Update again.");
                }});
            }
        }}).start();
    }

    // A stale mirror must never install an old/other APK: verify package,
    // versionCode (at least the pending one, above installed) and signer.
    static void validateApk(Context ctx,byte[] apk,int pendingCode)throws Exception{
        validateApk(ctx,apk,pendingCode,null);
    }
    static void validateApk(Context ctx,byte[] apk,int pendingCode,
            String pendingName)throws Exception{
        if(apk==null||apk.length<10000) throw new Exception("too small");
        if(apk[0]!='P'||apk[1]!='K'||apk[2]!=3||apk[3]!=4)
            throw new Exception("downloaded file is not a valid APK");
        File t=new File(ctx.getCacheDir(),
            "validate-update-"+System.nanoTime()+".apk"); // v4.92 unique
        FileOutputStream fos=new FileOutputStream(t); fos.write(apk); fos.close();
        try{
            PackageManager pm=ctx.getPackageManager();
            int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
            PackageInfo pi=pm.getPackageArchiveInfo(t.getAbsolutePath(),flags);
            if(pi==null) throw new Exception("APK cannot be read");
            if(!ctx.getPackageName().equals(pi.packageName))
                throw new Exception("wrong app package");
            int vc=Build.VERSION.SDK_INT>=28?(int)pi.getLongVersionCode():pi.versionCode;
            // Racing newer APK accepted: vc at or above the
            // pending code (mirror raced ahead of the
            // version.json we read), within the poison cap.
            // Package + signer below still fail closed.
            if(vc<=installedCode(ctx)||vc<pendingCode
                    ||vc>installedCode(ctx)+500)
                throw new Exception("server sent old version "+vc+", try again in a few minutes");
            // v5.01-A the APK's own versionName must match
            // the promised one (raced-newer code: at least
            // it), never a weak/absurd name.
            if(!versionNamePlausible(pi.versionName,
                    installedName(ctx)))
                throw new Exception("APK version name not plausible");
            if(pendingName!=null&&pendingName.length()>0){
                int cmp=versionNameCompare(pi.versionName,
                    pendingName);
                if(cmp<0||(vc==pendingCode&&cmp!=0))
                    throw new Exception(
                        "APK version name does not match update");
            }
            String mine=signerDigest(pm.getPackageInfo(ctx.getPackageName(),flags));
            String theirs=signerDigest(pi);
            // Fail closed: unreadable signer on either side is a
            // reject, never a pass.
            if(mine==null||theirs==null||!mine.equals(theirs))
                throw new Exception("APK signer does not match");
        }finally{ t.delete(); }
    }
    static String signerDigest(PackageInfo pi){
        try{
            Signature[] sigs=null;
            if(Build.VERSION.SDK_INT>=28&&pi.signingInfo!=null)
                sigs=pi.signingInfo.getApkContentsSigners();
            if((sigs==null||sigs.length==0)&&pi.signatures!=null) sigs=pi.signatures;
            if(sigs==null||sigs.length==0) return null;
            // v4.92 full signer SET, sorted (not just first)
            java.util.ArrayList<String> digests=new java.util.ArrayList<>();
            for(Signature sig:sigs){
                byte[] d=MessageDigest.getInstance("SHA-256")
                    .digest(sig.toByteArray());
                StringBuilder one=new StringBuilder();
                for(byte b:d) one.append(String.format("%02x",b));
                digests.add(one.toString());
            }
            java.util.Collections.sort(digests);
            return String.join(",",digests);
        }catch(Exception e){ return null; }
    }
}
