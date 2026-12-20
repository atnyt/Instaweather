package com.asif.abohawa;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageInfo;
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
    static final int SELF_CODE=17;
    static final String SELF_NAME="2.7";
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
        if(pending>0&&pending<=installedCode(ctx)){
            pr.edit().remove("pendingCode").remove("pendingName")
                .remove("pendingApkUrl").remove("pendingNotes").apply();
            if(pr.getInt("notifiedUpdateCode",0)<=installedCode(ctx))
                pr.edit().remove("notifiedUpdateCode").apply();
            return true;
        }
        return false;
    }
    static void clearPending(Context ctx){
        p(ctx).edit().remove("pendingCode").remove("pendingName")
            .remove("pendingApkUrl").remove("pendingNotes").apply();
    }
    static String httpGet(String url)throws Exception{
        String u=url+(url.contains("?")?"&":"?")+"t="+System.currentTimeMillis();
        HttpURLConnection con=(HttpURLConnection)new URL(u).openConnection();
        con.setUseCaches(false); con.setRequestProperty("Cache-Control","no-cache");
        con.setConnectTimeout(5000); con.setReadTimeout(6000);
        con.setRequestProperty("User-Agent","Instaweather/2.7 (personal weather app)");
        con.setRequestProperty("Accept","application/vnd.github.raw+json, application/json");
        int rc=con.getResponseCode();
        if(rc<200||rc>=300) throw new Exception("HTTP "+rc);
        InputStream in=con.getInputStream();
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buf=new byte[8192]; int n;
        while((n=in.read(buf))>0) out.write(buf,0,n);
        in.close(); con.disconnect();
        return out.toString("UTF-8");
    }
    // Returns: "new" update available, "latest" already latest, "skip" too soon, "error"
    public static String check(Context ctx,boolean force){
        clearStalePending(ctx);
        SharedPreferences pr=p(ctx);
        long now=System.currentTimeMillis();
        if(!force && now-pr.getLong("lastUpdateCheck",0)<CHECK_INTERVAL) return "skip";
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
            JSONObject j=null; Exception last=null; int bestCode=-1;
            for(int i=0;i<results.length;i++){
                if(results[i]!=null){
                    int cc=results[i].optInt("versionCode",-1);
                    if(cc>bestCode){ bestCode=cc; j=results[i]; }
                }else if(errors[i]!=null) last=errors[i];
            }
            if(j==null) throw last!=null?last:new Exception("no server answered");
            int code=j.getInt("versionCode");
            pr.edit().putLong("lastUpdateCheck",now).apply();
            if(code>installedCode(ctx)){
                pr.edit().putInt("pendingCode",code)
                    .putString("pendingName",j.optString("versionName",""))
                    .putString("pendingApkUrl",j.optString("apkUrl",""))
                    .putString("pendingNotes",j.optString("notes","")).apply();
                if(pr.getInt("notifiedUpdateCode",0)!=code){
                    pr.edit().putInt("notifiedUpdateCode",code).apply();
                    WeatherEngine.notifyAlert(ctx,"Instaweather update available",
                        "Version "+j.optString("versionName","")+" is here. Open the app and tap Update.",2001);
                }
                lastError="";
                return "new";
            }
            clearPending(ctx);
            if(pr.getInt("notifiedUpdateCode",0)<=installedCode(ctx))
                pr.edit().remove("notifiedUpdateCode").apply();
            lastError="";
            return "latest";
        }catch(Exception e){ lastError=e.getClass().getSimpleName()+": "+e.getMessage(); return "error"; }
    }
    public static boolean hasPending(Context ctx){
        clearStalePending(ctx);
        return p(ctx).getInt("pendingCode",0)>installedCode(ctx);
    }
    // Recheck on resume (e.g. returning from the installer) without
    // hammering the network on every screen unlock.
    static volatile boolean checking=false;
    public static void checkOnResume(final Context ctx,final Runnable done){
        clearStalePending(ctx);
        long now=System.currentTimeMillis();
        if(checking||now-p(ctx).getLong("lastUpdateCheck",0)<20000){
            if(done!=null) done.run();
            return;
        }
        checking=true;
        new Thread(new Runnable(){public void run(){
            try{ check(ctx,true); }catch(Exception e){}
            checking=false;
            if(done!=null) done.run();
        }}).start();
    }
    public interface Status{ void show(String msg); }
    static volatile boolean downloading=false;
    // Download APK (direct .apk or base64 .b64) and launch installer.
    public static void downloadAndInstall(final Activity act,final Status status){
        if(downloading){ status.show("Update is already downloading. Please wait."); return; }
        clearStalePending(act);
        final SharedPreferences pr=p(act);
        if(!hasPending(act)){ status.show("You already have the newest version ("+installedName(act)+")."); return; }
        final String url=pr.getString("pendingApkUrl","");
        if(url==null||url.length()==0){ status.show("Update link not found. Check for updates again."); return; }
        if(Build.VERSION.SDK_INT>=26 && !act.getPackageManager().canRequestPackageInstalls()){
            status.show("Allow installing from this app first. Opening settings - turn Allow ON, come back and tap Update again.");
            try{
                Intent i=new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+act.getPackageName()));
                act.startActivity(i);
            }catch(Exception e){
                try{ act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+act.getPackageName()))); }catch(Exception e2){}
            }
            return;
        }
        downloading=true;
        status.show("Downloading update...");
        new Thread(new Runnable(){public void run(){
            try{
                String body=null; Exception last=null;
                java.util.List<String> tries=new java.util.ArrayList<String>();
                tries.add(url); for(String au:APK_URLS) if(!au.equals(url)) tries.add(au);
                for(String tu:tries){ try{ body=httpGet(tu); break; }catch(Exception e){ last=e; } }
                if(body==null) throw last!=null?last:new Exception("download failed");
                byte[] apk;
                if(url.endsWith(".b64")) apk=Base64.decode(body.replaceAll("\\s",""),Base64.DEFAULT);
                else apk=body.getBytes("ISO-8859-1");
                if(apk.length<10000) throw new Exception("too small");
                // Validate ZIP/APK magic (PK\x03\x04) before writing/installing:
                // a stale/error page decoded as base64 must never reach install.
                if(apk[0]!='P'||apk[1]!='K'||apk[2]!=3||apk[3]!=4)
                    throw new Exception("downloaded file is not a valid APK");
                File f=new File(act.getCacheDir(),"instaweather-update.apk");
                FileOutputStream fos=new FileOutputStream(f);
                fos.write(apk); fos.close();
                downloading=false;
                final Uri uri=Uri.parse("content://com.asif.abohawa.apkprovider/instaweather-update.apk");
                act.runOnUiThread(new Runnable(){public void run(){
                    try{
                        Intent i=new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri,"application/vnd.android.package-archive");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_ACTIVITY_NEW_TASK);
                        act.startActivity(i);
                        // Hide the banner now; if the user cancels the
                        // install, the on-resume recheck brings it back.
                        clearPending(act);
                        status.show("Installer opened. Tap Install / Update to finish.");
                    }catch(Exception e){
                        status.show("Could not open installer. Opening the GitHub page in your browser.");
                        try{ act.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(RELEASE_PAGE))); }catch(Exception e2){}
                    }
                }});
            }catch(final Exception e){
                downloading=false;
                act.runOnUiThread(new Runnable(){public void run(){
                    status.show("Download failed ("+e.getMessage()+"). Check your internet and tap Update again.");
                }});
            }
        }}).start();
    }
}
