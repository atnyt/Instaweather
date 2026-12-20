package com.asif.abohawa;
import android.content.*;
public class BootReceiver extends BroadcastReceiver{
    public void onReceive(Context ctx,Intent intent){
        Scheduler.schedule(ctx);
        final PendingResult pr=goAsync();
        final Context app=ctx.getApplicationContext();
        new Thread(new Runnable(){public void run(){
            try{WeatherEngine.check(app,true);}catch(Exception e){}
            pr.finish();
        }}).start();
    }
}
