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
    static final String VERSION_URL="https://raw.githubusercontent.com/atnyt/Instaweather/main/version.json";
    static final String RELEASE_PAGE="https://github.com/atnyt/Instaweather";
    static final long CHECK_INTERVAL=6*60*60*1000L;

    static SharedPreferences p(Context c){return c.getSharedPreferences(WeatherEngine.PREFS,Context.MODE_PRIVATE);}
    public static int installedCode(Context c){
        try{ PackageInfo pi=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
            return Build.VERSION.SDK_INT>=28?(int)pi.getLongVersionCode():pi.versionCode;
        }catch(Exception e){return 0;}
    }
    public static String installedName(Context c){
        try{ return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName; }
        catch(Exception e){return "?";}
    }
    static String httpGet(String url)throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(15000); con.setReadTimeout(20000);
        con.setRequestProperty("User-Agent","Instaweather/1.4 (personal weather app)");
        InputStream in=con.getInputStream();
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buf=new byte[8192]; int n;
        while((n=in.read(buf))>0) out.write(buf,0,n);
        in.close(); con.disconnect();
        return out.toString("UTF-8");
    }
    // Returns: "new" update available, "latest" already latest, "skip" too soon, "error"
    public static String check(Context ctx,boolean force){
        SharedPreferences pr=p(ctx);
        long now=System.currentTimeMillis();
        if(!force && now-pr.getLong("lastUpdateCheck",0)<CHECK_INTERVAL) return "skip";
        try{
            JSONObject j=new JSONObject(httpGet(VERSION_URL));
            int code=j.getInt("versionCode");
            pr.edit().putLong("lastUpdateCheck",now).apply();
            if(code>installedCode(ctx)){
                pr.edit().putInt("pendingCode",code)
                    .putString("pendingName",j.optString("versionName",""))
                    .putString("pendingApkUrl",j.optString("apkUrl",""))
                    .putString("pendingNotes",j.optString("notes","")).apply();
                if(pr.getInt("notifiedUpdateCode",0)!=code){
                    pr.edit().putInt("notifiedUpdateCode",code).apply();
                    WeatherEngine.notifyAlert(ctx,"🔄 Instaweather নতুন আপডেট আছে",
                        "নতুন version "+j.optString("versionName","")+" এসেছে। অ্যাপ খুলে \u201cআপডেট করো\u201d বাটনে চাপ দিলেই আপডেট হয়ে যাবে।",2001);
                }
                return "new";
            }
            pr.edit().remove("pendingCode").apply();
            return "latest";
        }catch(Exception e){ return "error"; }
    }
    public static boolean hasPending(Context ctx){
        return p(ctx).getInt("pendingCode",0)>installedCode(ctx);
    }
    public interface Status{ void show(String msg); }
    // Download APK (direct .apk or base64 .b64) and launch installer.
    public static void downloadAndInstall(final Activity act,final Status status){
        final SharedPreferences pr=p(act);
        final String url=pr.getString("pendingApkUrl","");
        if(url==null||url.length()==0){ status.show("আপডেটের link পাওয়া যায়নি। আবার আপডেট চেক করো।"); return; }
        if(Build.VERSION.SDK_INT>=26 && !act.getPackageManager().canRequestPackageInstalls()){
            status.show("আগে এই অ্যাপ থেকে install করার অনুমতি দাও। সেটিংস খুলছি, \u201cAllow\u201d ON করে ফিরে এসে আবার আপডেট বাটনে চাপ দাও।");
            try{
                Intent i=new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+act.getPackageName()));
                act.startActivity(i);
            }catch(Exception e){
                try{ act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+act.getPackageName()))); }catch(Exception e2){}
            }
            return;
        }
        status.show("আপডেট ডাউনলোড হচ্ছে...");
        new Thread(new Runnable(){public void run(){
            try{
                String body=httpGet(url);
                byte[] apk;
                if(url.endsWith(".b64")) apk=Base64.decode(body.replaceAll("\\s",""),Base64.DEFAULT);
                else apk=body.getBytes("ISO-8859-1");
                File f=new File(act.getCacheDir(),"instaweather-update.apk");
                FileOutputStream fos=new FileOutputStream(f);
                fos.write(apk); fos.close();
                if(f.length()<10000) throw new Exception("too small");
                final Uri uri=Uri.parse("content://com.asif.abohawa.apkprovider/instaweather-update.apk");
                act.runOnUiThread(new Runnable(){public void run(){
                    try{
                        Intent i=new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(uri,"application/vnd.android.package-archive");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_ACTIVITY_NEW_TASK);
                        act.startActivity(i);
                        status.show("Install-এর পর্দা খুলেছে। \u201cInstall/Update\u201d চাপ দিলেই হয়ে যাবে।");
                    }catch(Exception e){
                        status.show("Install খোলা গেল না। Browser-এ GitHub পেজ খুলছি, সেখান থেকে ডাউনলোড করো।");
                        try{ act.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(RELEASE_PAGE))); }catch(Exception e2){}
                    }
                }});
            }catch(final Exception e){
                act.runOnUiThread(new Runnable(){public void run(){
                    status.show("ডাউনলোড হয়নি। ইন্টারনেট দেখে আবার চেষ্টা করো।");
                }});
            }
        }}).start();
    }
}
