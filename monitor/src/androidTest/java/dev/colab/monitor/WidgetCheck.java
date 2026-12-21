package dev.colab.monitor;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import dev.colab.mobile.ColabMonitor;
import java.io.*;
import java.lang.reflect.Constructor;
import org.json.*;

/** Runs in a separate preferences namespace. No network and no real user data. */
public final class WidgetCheck extends Instrumentation {
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    @Override public void onStart(){
        Bundle report=new Bundle();
        try{
            Context context=new ContextWrapper(getTargetContext()){
                @Override public SharedPreferences getSharedPreferences(String name,int mode){
                    return super.getSharedPreferences("synthetic-widget",mode);
                }
            };
            SharedPreferences prefs=context.getSharedPreferences("monitor",0);
            prefs.edit().clear().commit();
            check(context,"login");
            prefs.edit().putBoolean("signed",true).putBoolean("metrics",true).commit();
            Constructor<ColabMonitor.Snapshot> build=ColabMonitor.Snapshot.class.getDeclaredConstructor(JSONObject.class);
            build.setAccessible(true);
            JSONObject host=new JSONObject().put("id","abcde12345678910").put("name","model-train")
                .put("variant","GPU").put("shape","STANDARD").put("accelerator","T4").put("drive","MOUNTED");
            JSONObject metrics=new JSONObject().put("cpu","x").put("cores",2).put("kernel","BUSY")
                .put("percent",12).put("ram",100).put("available",38).put("disk",50).put("free",20)
                .put("rx",10).put("tx",10).put("uptime",90).put("gpus",new JSONArray().put(
                    new JSONObject().put("name","T4").put("percent",86)));
            host.put("metrics",metrics);
            JSONObject second=new JSONObject(host.toString()).put("id","fedcb12345678910").put("name","data-prep")
                .put("drive","UNMOUNTED").put("accelerator","NONE");
            second.getJSONObject("metrics").put("kernel","IDLE").put("gpus",new JSONArray());
            JSONObject usage=new JSONObject().put("balance",86.4).put("hourly",2.4).put("count",2);
            JSONObject data=new JSONObject().put("usage",usage).put("sessions",new JSONArray().put(host).put(second));
            JSONArray points=new JSONArray();
            long t=System.currentTimeMillis();
            for(int i=24;i>0;i--)points.put(new JSONArray().put(t-i*900000L).put(1.6+Math.cos(i*.8)));
            prefs.edit().putString("data",new JSONObject().put("points",points).toString()).commit();
            new Reading(context).save(build.newInstance(data));
            Reading r=new Reading(context);
            if(!"36".equals(r.estimate())||r.hosts.length()!=2)throw new AssertionError("usage");
            check(context,"normal");
            usage.put("balance",3.2);
            new Reading(context).save(build.newInstance(data));
            if(!new Reading(context).low())throw new AssertionError("threshold");
            check(context,"low");
            data.put("sessionsError","NETWORK").put("sessions",new JSONArray());
            new Reading(context).save(build.newInstance(data));
            if(new Reading(context).hosts.length()!=2)throw new AssertionError("failed list discarded cache");
            check(context,"partial");
            data.remove("sessionsError");usage.put("hourly",0);
            new Reading(context).save(build.newInstance(data));
            r=new Reading(context);
            if(r.hosts.length()!=0||!"—".equals(r.estimate()))throw new AssertionError("empty");
            check(context,"empty");
            prefs.edit().putString("data",r.data.put("usageAt",t-7200000L).toString()).commit();
            if(!"已过期".equals(new Reading(context).flag()))throw new AssertionError("stale");
            check(context,"stale");
            data.put("usageError","AUTH_REQUIRED");
            new Reading(context).save(build.newInstance(data));
            if(new Reading(context).signed||prefs.contains("data"))throw new AssertionError("auth");
            prefs.edit().clear().commit();
            report.putString("result","18 RemoteViews, trend, estimates, failures and logout passed");
            finish(Activity.RESULT_OK,report);
        }catch(Throwable e){
            report.putString("error",android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,report);
        }
    }
    void check(Context c,String scenario)throws Exception{
        Reading r=new Reading(c);
        for(int i=0;i<3;i++){
            RemoteViews v=Widgets.views(c,r,i);
            View view=v.apply(c,new FrameLayout(c));
            ImageView image=view.findViewById(R.id.card);
            if(image.getDrawable()==null||!image.isClickable())throw new AssertionError("preview");
            if(scenario.equals("normal")){
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                new Card(r,i,2).bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
                Bundle preview=new Bundle();
                preview.putString("preview"+i, android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP));
                sendStatus(1,preview);
            }
        }
    }
}
