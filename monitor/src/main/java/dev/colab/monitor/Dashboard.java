package dev.colab.monitor;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import dev.colab.mobile.*;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.*;
import static dev.colab.monitor.Card.*;

public final class Dashboard extends Activity implements Colab.Interaction {
    private final Runnable changes=()->{if(!this.busy)render();};
    private LinearLayout content;
    private ScrollView page;
    private boolean busy;
    private int pinSize=-1;
    private int size=1;
    private AlertDialog auth;
    private String message="";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){
        public void run(){
            Reading r=new Reading(Dashboard.this);
            if(!busy && r.signed && System.currentTimeMillis()-r.data.optLong("attempt")>r.minutes*60000L) refresh();
            main.postDelayed(this,60000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        page=new ScrollView(this);
        page.setBackgroundColor(PAGE);
        page.setOnApplyWindowInsetsListener((v,in)->{
            if(Build.VERSION.SDK_INT>=35) {
                android.graphics.Insets b=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(b.left,b.top,b.right,b.bottom);
            }
            return in;
        });
        content=box(false);
        content.setPadding(dp(18),dp(12),dp(18),dp(30));
        page.addView(content);
        setContentView(page);
        if(state!=null)size=state.getInt("size",1);
        route(getIntent());
    }
    @Override protected void onSaveInstanceState(Bundle state){
        state.putInt("size",size);super.onSaveInstanceState(state);
    }
    @Override protected void onNewIntent(Intent i){ super.onNewIntent(i);route(i); }
    private void route(Intent i){
        String id=i.getStringExtra("host");
        if(id==null || id.isEmpty())return;
        Reading r=new Reading(this);
        for(int j=0;j<r.hosts.length();j++){
            JSONObject h=r.hosts.optJSONObject(j);
            if(id.equals(h.optString("id"))){ detail(r,h);return; }
        }
    }
    @Override protected void onStart(){
        super.onStart();
        Widgets.observer=changes;
        SyncJob.schedule(this);
        render();
        main.post(tick);
    }
    @Override protected void onStop(){
        main.removeCallbacks(tick);
        if(Widgets.observer==changes)Widgets.observer=null;
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(auth!=null)auth.dismiss();
        super.onDestroy();
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout box(boolean row){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private GradientDrawable shape(int color,int border){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);d.setCornerRadius(dp(16));d.setStroke(dp(1),border);return d;
    }
    private TextView text(String s,int sp,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(sp);t.setTextColor(TEXT);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0,dp(5),0,dp(5));return t;
    }
    private TextView action(String s,boolean selected,Runnable click){
        TextView t=text(s,14,true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(44));t.setPadding(dp(8),dp(8),dp(8),dp(8));
        t.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x33e06d00),
            shape(selected?WARM:WHITE,selected?ORANGE:LINE),null));
        t.setOnClickListener(v->click.run());return t;
    }
    private void add(View v,int gap){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(gap);content.addView(v,lp);
    }
    private void cell(LinearLayout row,View v){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
        if(row.getChildCount()>0)lp.leftMargin=dp(6);
        row.addView(v,lp);
    }
    private void render(){
        if(isDestroyed())return;
        Reading r=new Reading(this);
        content.removeAllViews();
        LinearLayout title=box(true);
        cell(title,text("Colab Monitor",23,true));
        title.addView(action(busy?"请稍候":r.signed?"刷新":"登录",true,()->{
            if(r.signed)refresh();else login();
        }));
        add(title,0);
        LinearLayout sizes=box(true);
        String[] labels={"小  2 × 2","中  4 × 2","大  4 × 4"};
        for(int i=0;i<3;i++){
            int index=i;
            cell(sizes,action(labels[i],size==i,()->{size=index;render();}));
        }
        add(sizes,16);
        ImageView preview=new ImageView(this);
        preview.setImageBitmap(new Card(r,size,getResources().getDisplayMetrics().density).bitmap);
        preview.setAdjustViewBounds(true);preview.setMaxWidth(dp(size==0?166:348));
        preview.setContentDescription(r.signed?r.count()+"，余额 "+r.number("balance")+" CU":"登录查看用量");
        preview.setOnClickListener(v->{if(r.signed)refresh();else login();});
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
        lp.gravity=Gravity.CENTER_HORIZONTAL;lp.topMargin=dp(15);
        content.addView(preview,lp);
        if(!message.isEmpty())add(text(message,13,true),6);
        if(r.signed){
            add(text("近 6 小时消耗速率（CU / 小时）",13,true),6);
            add(text("用量 "+r.stamp(r.usageAt)+"   ·   主机 "+r.stamp(r.hostsAt)+"   ·   预计时长按当前速率计算",12,false),0);
            if(!r.flag().isEmpty())add(text(r.flag()+"  "+("余额低".equals(r.flag())?"余额已达到提醒阈值。":"显示最近成功获取的数据，请刷新。"),13,true),0);
        } else {
            add(text("使用 Google 账号登录后，卡片会显示 CU 余额、消耗趋势和活动主机。",14,false),8);
            add(action("使用 Google 账号登录",true,this::login),6);
        }
        add(action("添加"+labels[size].substring(0,1)+"号卡片到桌面",r.signed,this::pin),10);
        if(pinSize>=0 && AppWidgetManager.getInstance(this).getAppWidgetIds(
                new ComponentName(this,Widgets.TYPES[pinSize])).length==0){
            TextView guide=text("若未弹出确认页，请长按桌面空白处进入小组件。ColorOS 请双指捏合桌面，点「卡片」→「全部卡片」，滑到底部进入「插件」，在 Colab Monitor 中选择"+labels[pinSize]+"。",13,false);
            guide.setBackground(shape(WARM,WARM));
            guide.setPadding(dp(12),dp(10),dp(12),dp(10));
            add(guide,8);
        }
        if(r.signed){
            add(text("活动主机  ·  "+r.count(),17,true),14);
            for(int i=0;i<r.hosts.length();i++){
                JSONObject h=r.hosts.optJSONObject(i);
                add(action(h.optString("type")+"   "+r.name(h)+"   ·   "+Reading.drive(h)+"   ›",false,()->detail(r,h)),6);
            }
        }
        add(text("卡片设置",17,true),14);
        add(action("刷新间隔     "+r.minutes+" 分钟",false,()->choose("刷新间隔（分钟）","minutes",new int[]{15,30,60,120})),6);
        add(action("低余额提醒     "+(r.limit==0?"关闭":r.limit+" CU"),false,()->choose("低余额提醒（CU）","limit",new int[]{0,5,10,20,50,100})),6);
        toggle("隐藏主机名","hidden",r.hidden);
        toggle("使用 SSH 采集硬件指标","metrics",r.metrics);
        add(text("硬件采样仅适用于本应用已命名的主机。桌面刷新由系统调度，省电模式可能延迟更新。",13,false),2);
        if(r.signed)add(action("退出登录并清除本地趋势",false,()->new AlertDialog.Builder(this)
            .setTitle("退出 Colab Monitor？").setMessage("清除本应用的登录和监控快照，远端主机继续运行。")
            .setNegativeButton("取消",null).setPositiveButton("退出",(d,w)->logout()).show()),14);
    }
    private void toggle(String title,String key,boolean enabled){
        Switch v=new Switch(this);
        v.setText(title);v.setTextColor(TEXT);v.setTextSize(15);v.setChecked(enabled);
        v.setMinHeight(dp(48));
        v.setOnCheckedChangeListener((button,on)->{
            new Reading(this).prefs.edit().putBoolean(key,on).apply();
            Widgets.publish(this);
            if(key.equals("metrics")&&on)refresh();
        });
        add(v,2);
    }
    private void choose(String title,String key,int[] values){
        String[] list=new String[values.length];
        for(int i=0;i<list.length;i++)list[i]=values[i]==0?"关闭":Integer.toString(values[i]);
        new AlertDialog.Builder(this).setTitle(title).setItems(list,(d,i)->{
            new Reading(this).prefs.edit().putInt(key,values[i]).apply();
            SyncJob.schedule(this);Widgets.publish(this);
        }).show();
    }
    private void pin(){
        pinSize=size;
        render();
        AppWidgetManager m=AppWidgetManager.getInstance(this);
        if(!m.isRequestPinAppWidgetSupported() || !m.requestPinAppWidget(new ComponentName(this,Widgets.TYPES[size]),null,null))
            Toast.makeText(this,"请长按桌面，从小组件列表添加 Colab Monitor",Toast.LENGTH_LONG).show();
    }
    private void detail(Reading r,JSONObject h){
        String info=h.optString("type")+"  ·  "+h.optString("shape")+"\n"+Reading.drive(h)+"\n"+r.kernel(h);
        if(r.metrics)for(String key:new String[]{"gpu","cpu","ram"})
            if(h.has(key))info+="\n"+key.toUpperCase(java.util.Locale.US)+"   "+Math.round(h.optDouble(key))+"%";
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(r.name(h))
            .setMessage(info+"\n上次更新  "+r.stamp(r.hostsAt)).setNegativeButton("关闭",null);
        if(!h.has("name")){
            EditText field=new EditText(this);field.setSingleLine();field.setHint("为自己的主机设置本地名称");
            dialog.setView(field).setPositiveButton("绑定名称",(d,w)->{
                String name=field.getText().toString().trim();
                if(!name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,30}")){
                    Toast.makeText(this,"名称以字母开头，可含数字、横线或下划线，最多 31 位",Toast.LENGTH_LONG).show();return;
                }
                work("正在绑定…",()->{
                    new Colab(this).sessions().restore(h.getString("id")).attach(name);
                    SyncJob.sample(this);
                });
            });
        }
        dialog.show();
    }

    private interface Task {void run() throws Exception;}
    private void work(String title,Task task){
        if(busy)return;
        busy=true;message=title;render();
        SyncJob.SERIAL.execute(()->{
            boolean ok;
            try {task.run();ok=true;}
            catch(Exception e){ok=false;}
            final boolean done=ok;
            main.post(()->{
                busy=false;message=done?"":"操作未完成，请检查网络或重新授权。";
                SyncJob.schedule(this);Widgets.publish(this);
                render();
            });
        });
    }
    private void refresh(){if(new Reading(this).signed)work("正在刷新…",()->SyncJob.sample(this));}
    private void login(){
        work("正在等待 Google 授权…",()->{
            command("whoami");
            new Reading(this).prefs.edit().putBoolean("signed",true).commit();
            SyncJob.sample(this);
        });
    }
    private void logout(){
        work("正在退出…",()->{command("logout");new Reading(this).clear();});
    }
    private static void drain(InputStream stream){
        try(InputStream in=stream){
            byte[] buf=new byte[4096];
            while(in.read(buf)!=-1){}
        }catch(IOException ignored){}
    }
    private void command(String name)throws Exception {
        Process child=new Colab(this).start(this,false,name);
        new Thread(()->drain(child.getInputStream())).start();
        new Thread(()->drain(child.getErrorStream())).start();
        try{
            child.getOutputStream().close();
            if(!child.waitFor(5,TimeUnit.MINUTES)||child.exitValue()!=0)throw new IOException();
        }finally{
            if(child.isAlive())child.destroyForcibly();
            main.post(()->{if(auth!=null)auth.dismiss();});
        }
    }
    public boolean browse(String url){
        Uri uri=Uri.parse(url);
        if(!"https".equals(uri.getScheme())||!"accounts.google.com".equals(uri.getHost()))return false;
        try{startActivity(new Intent(Intent.ACTION_VIEW,uri));return true;}
        catch(ActivityNotFoundException e){return false;}
    }
    public String authorize(String url)throws Exception {
        CompletableFuture<String> answer=new CompletableFuture<>();
        main.post(()->{
            if(isFinishing()||isDestroyed()){answer.complete(null);return;}
            EditText field=new EditText(this);
            field.setSingleLine(true);field.setSaveEnabled(false);
            field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setHint("粘贴一次性授权码");
            auth=new AlertDialog.Builder(this).setTitle("Google 授权")
                .setMessage("在浏览器中完成 Google 授权，复制授权码并返回这里。")
                .setView(field).setNegativeButton("取消",null).setNeutralButton("打开浏览器",null)
                .setPositiveButton("登录",(d,w)->answer.complete(field.getText().toString().trim())).create();
            auth.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            auth.setOnDismissListener(d->{field.setText("");answer.complete(null);});
            auth.show();
            auth.getButton(-3).setOnClickListener(v->browse(url));
            if(!browse(url))Toast.makeText(this,"请安装支持 HTTPS 的浏览器",Toast.LENGTH_LONG).show();
        });
        return answer.get(290,TimeUnit.SECONDS);
    }
    public void edit(File file)throws IOException {throw new IOException();}
}
