package dev.colab.monitor;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.view.View;
import android.widget.RemoteViews;
import org.json.JSONObject;

public abstract class Widgets extends AppWidgetProvider {
    public static final class Small extends Widgets {}
    public static final class Medium extends Widgets {}
    public static final class Large extends Widgets {}
    static final Class<?>[] TYPES={Small.class,Medium.class,Large.class};
    static Runnable observer; // Main thread only, cleared by Dashboard.onStop.
    private static final String REFRESH="dev.colab.monitor.REFRESH";
    private static final int FLAGS=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;

    static boolean installed(Context c) {
        AppWidgetManager m=AppWidgetManager.getInstance(c);
        for(Class<?> type:TYPES)
            if(m.getAppWidgetIds(new ComponentName(c,type)).length>0)return true;
        return false;
    }
    static PendingIntent open(Context c,String id) {
        Intent intent=new Intent(c,Dashboard.class).setAction("show."+id).putExtra("host",id);
        return PendingIntent.getActivity(c,0,intent,FLAGS);
    }
    static RemoteViews views(Context c,Reading r,int size) {
        RemoteViews v=new RemoteViews(c.getPackageName(),R.layout.widget);
        v.setImageViewBitmap(R.id.card,new Card(r,size,c.getResources().getDisplayMetrics().density).bitmap);
        v.setContentDescription(R.id.card,r.signed?"Colab 余额 "+r.number("balance")+" CU，每小时消耗 "+
            r.number("rate")+" CU，"+r.count()+" "+r.flag():"登录 Colab");
        v.setOnClickPendingIntent(R.id.card,open(c,""));
        Intent sync=new Intent(c,TYPES[size]).setAction(REFRESH);
        v.setOnClickPendingIntent(R.id.refresh,r.signed?PendingIntent.getBroadcast(c,0,sync,FLAGS):open(c,""));
        if(size==2 && r.signed) {
            v.setViewVisibility(R.id.hosts,View.VISIBLE);
            for(int i=0;i<2;i++) {
                int target=i==0?R.id.first:R.id.second;
                JSONObject h=r.hosts.optJSONObject(i);
                v.setOnClickPendingIntent(target,open(c,h==null?"":h.optString("id")));
                v.setContentDescription(target,h==null?"查看全部":r.name(h)+" "+Reading.drive(h));
            }
        } else v.setViewVisibility(R.id.hosts,View.GONE);
        return v;
    }
    static void publish(Context c) {
        AppWidgetManager m=AppWidgetManager.getInstance(c);
        Reading r=new Reading(c);
        for(int i=0;i<TYPES.length;i++) {
            int[] ids=m.getAppWidgetIds(new ComponentName(c,TYPES[i]));
            if(ids.length>0)m.updateAppWidget(ids,views(c,r,i));
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->{
            if(observer!=null)observer.run();
        });
    }
    @Override public void onUpdate(Context c,AppWidgetManager m,int[] ids) {
        publish(c);
        SyncJob.schedule(c);
        if(new Reading(c).signed)SyncJob.request(c);
    }
    @Override public void onDisabled(Context c) { SyncJob.schedule(c); }
    @Override public void onReceive(Context c,Intent i) {
        if(REFRESH.equals(i.getAction())){
            android.widget.Toast.makeText(c,"正在刷新 Colab…",android.widget.Toast.LENGTH_SHORT).show();
            SyncJob.request(c);
        }
        else super.onReceive(c,i);
    }
}
