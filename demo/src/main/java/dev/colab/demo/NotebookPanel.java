package dev.colab.demo;

import android.app.*;
import android.graphics.*;
import android.os.SystemClock;
import android.text.Html;
import android.view.*;
import android.widget.*;
import dev.colab.mobile.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import org.json.*;

/** Local editor with static, non-scriptable MIME previews. */
final class NotebookPanel {
    private final Activity a;
    private final Colab cli;
    private final Runnable refresh;
    private Dialog window;
    private Notebook book;
    private String filename;
    private TextView title, progress;
    private EditText source;
    private LinearLayout output, controls;
    private Button execute, all, interrupt;
    private int current;
    private boolean working;
    private long lastPreview;

    NotebookPanel(Activity activity,Colab cli,Runnable refresh) {
        a=activity;
        this.cli=cli;
        this.refresh=refresh;
    }

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(a).setTitle(title).setNegativeButton("取消",null);
    }
    private void error(Exception e) {
        String msg=e instanceof Session.Failure ? ((Session.Failure)e).code :
                e instanceof FileAlreadyExistsException ? "同名文件已存在" : e.getClass().getSimpleName();
        dialog("操作未完成").setMessage(msg+"。请检查文件或会话状态，代码不会自动重试。").show();
    }
    private <T> void load(Callable<T> task, Consumer<T> display) {
        AlertDialog busy=new AlertDialog.Builder(a).setMessage("正在加载…").setCancelable(false).show();
        new Thread(()->{
            Runnable result;
            try {
                T value=task.call();
                result=()->display.accept(value);
            } catch(Exception e) { result=()->error(e); }
            Runnable action=result;
            a.runOnUiThread(()->{
                if(a.isDestroyed() || a.isFinishing())return;
                busy.dismiss();
                action.run();
            });
        },"notebook-load").start();
    }
    void show() {
        File[] files=cli.workspace().listFiles(f->f.isFile() && f.getName().endsWith(".ipynb"));
        if(files==null) return;
        Arrays.sort(files);
        String[] names=new String[files.length+1];
        names[0]="＋ 新建 Notebook";
        for(int i=0;i<files.length;i++) names[i+1]=files[i].getName();
        dialog("Notebook · 工作区").setItems(names,(d,i)->{
            if(i==0) {
                EditText name=new EditText(a);
                name.setSingleLine(true);
                name.setText("Notebook-"+System.currentTimeMillis());
                name.selectAll();
                dialog("新建 .ipynb").setView(name).setPositiveButton("创建",(box,n)->{
                    String value=name.getText().toString().trim();
                    if(value.isEmpty() || value.contains("/") || value.contains("\\")) {
                        Toast.makeText(a,"请输入文件名",Toast.LENGTH_SHORT).show();
                        return;
                    }
                    filename=value.endsWith(".ipynb")?value:value+".ipynb";
                    load(()->{
                        Notebook created=Notebook.create();
                        created.insert(0,Notebook.Type.CODE,"print(6 * 7)");
                        created.saveAs(new File(cli.workspace(),filename));
                        return created;
                    },this::open);
                }).show();
            } else {
                filename=names[i];
                load(()->Notebook.open(files[i-1]),this::open);
            }
        }).show();
    }

    private int dp(int n){return (int)(n*a.getResources().getDisplayMetrics().density);}
    private LinearLayout row(boolean vertical) {
        LinearLayout r=new LinearLayout(a);
        r.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        return r;
    }
    private Button button(LinearLayout parent,String text,Runnable action) {
        Button b=new Button(a);
        b.setText(text);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(v->action.run());
        parent.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        return b;
    }
    private TextView text(LinearLayout parent,CharSequence value,int color) {
        TextView t=new TextView(a);
        t.setText(value);
        t.setTextSize(15);
        t.setTextColor(color);
        t.setPadding(dp(6),dp(6),dp(6),dp(6));
        parent.addView(t);
        return t;
    }
    private void open(Notebook value) {
        book=value;
        current=0;
        window=new Dialog(a,android.R.style.Theme_Material_Light_NoActionBar);
        window.setCancelable(false);
        LinearLayout page=row(true);
        page.setPadding(dp(12),dp(12),dp(12),dp(12));
        page.setBackgroundColor(0xfff1f5fa);
        title=text(page,filename,0xff12315b);
        title.setTextSize(18);
        title.setSingleLine();
        title.setTypeface(Typeface.DEFAULT_BOLD);
        controls=row(true);
        page.addView(controls);
        LinearLayout menu=row(false);
        controls.addView(menu);
        button(menu,"返回",this::close);
        button(menu,"添加",()->dialog("在当前格后插入").setItems(new String[]{"代码","Markdown"},
                (d,i)->insert(i==0?Notebook.Type.CODE:Notebook.Type.MARKDOWN)).show());
        button(menu,"删除",()->{
            if(book.size()>0) dialog("删除当前单元格？").setPositiveButton("删除",(d,n)->{
                try { book.remove(current); select(Math.max(0,Math.min(current,book.size()-1))); }
                catch(Exception e) { error(e); }
            }).show();
        });
        button(menu,"保存",()->save(false));
        LinearLayout nav=row(false);
        controls.addView(nav);
        button(nav,"上一格",()->move(-1));
        button(nav,"目录",this::index);
        button(nav,"下一格",()->move(1));
        progress=text(page,"",0xff175cac);
        ScrollView scroll=new ScrollView(a);
        LinearLayout body=row(true);
        source=new EditText(a);
        source.setMinLines(4);
        source.setTextColor(0xff122131);
        source.setBackgroundColor(Color.WHITE);
        source.setHint("在此编辑单元格");
        source.setGravity(Gravity.TOP|Gravity.START);
        source.setTypeface(Typeface.MONOSPACE);
        source.setTextSize(15);
        source.setSaveEnabled(false);
        source.setPadding(dp(12),dp(12),dp(12),dp(12));
        body.addView(source);
        output=row(true);
        body.addView(output);
        scroll.addView(body);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout bottom=row(false);
        page.addView(bottom);
        execute=button(bottom,"运行本格",()->choose(false));
        all=button(bottom,"运行全部",()->choose(true));
        interrupt=button(bottom,"中断",()->{
            try {
                if(book.interrupt()) progress.setText("已请求中断，等待内核回复…");
            } catch(Exception e) { error(e); }
        });
        window.setContentView(page);
        window.setOnKeyListener((d,code,event)->{
            if(code!=KeyEvent.KEYCODE_BACK)return false;
            if(event.getAction()==KeyEvent.ACTION_UP && !working) close();
            return true;
        });
        window.show();
        window.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        select(0);
    }
    private boolean commit() {
        try {
            if(book.size()>0)book.setSource(current,source.getText().toString());
            return true;
        } catch(Exception e) { error(e); return false; }
    }
    private void close() {
        if(!commit())return;
        if(!book.isDirty())window.dismiss();
        else dialog("保存修改和输出？").setPositiveButton("保存",(d,n)->save(true))
            .setNeutralButton("放弃修改",(d,n)->window.dismiss()).show();
    }
    private void save(boolean exit) {
        if(!commit())return;
        load(()->{book.save();return true;},ignored->{
            if(exit) window.dismiss();
            else {select(current);progress.append(" · 已保存");}
        });
    }
    private void insert(Notebook.Type type) {
        if(!commit())return;
        try {
            int next=book.size()==0?0:current+1;
            book.insert(next,type,"");
            select(next);
        } catch(Exception e) { error(e); }
    }
    private void move(int delta) {
        if(commit() && current+delta>=0 && current+delta<book.size())select(current+delta);
    }
    private void index() {
        if(!commit())return;
        try {
            String[] entries=new String[book.size()];
            for(int i=0;i<entries.length;i++) {
                String s=book.cell(i).source;
                entries[i]=(i+1)+"   "+s.substring(0,Math.min(s.length(),45)).replace('\n',' ');
            }
            dialog("跳转单元格").setItems(entries,(d,i)->select(i)).show();
        } catch(Exception e){error(e);}
    }
    private void select(int index) {
        try {
            current=index;
            Notebook.Cell cell=book.size()==0?null:book.cell(current);
            title.setText((book.isDirty()?"●  ":"")+filename);
            source.setVisibility(cell==null?View.GONE:View.VISIBLE);
            source.setText(cell==null?"":cell.source);
            source.setEnabled(!working);
            controls.setVisibility(working?View.GONE:View.VISIBLE);
            execute.setEnabled(!working && cell!=null && cell.type!=Notebook.Type.RAW);
            execute.setText(cell!=null && cell.type==Notebook.Type.MARKDOWN?"预览":"运行本格");
            all.setEnabled(!working && cell!=null);
            interrupt.setEnabled(working);
            progress.setText(cell==null?"添加单元格开始编辑":(working?"执行中 · ":"")+
                    (index+1)+" / "+book.size()+"   "+cell.type+
                    (cell.executionCount==null?"":"  In ["+cell.executionCount+"]"));
            output.removeAllViews();
            if(cell!=null) render(cell);
        } catch(Exception e){progress.setText("无法预览此单元格");}
    }
    private void choose(boolean every) {
        if(!commit())return;
        try {
            if(!every && book.cell(current).type==Notebook.Type.MARKDOWN) {select(current);return;}
        } catch(Exception e){error(e);return;}
        load(()->cli.sessions().list(),list->{
            List<Session> machines=new ArrayList<>();
            for(Session s:list)if(s.name!=null)machines.add(s);
            if(machines.isEmpty()){
                dialog("请先创建或关联会话").setMessage("保存后在终端使用 new 创建会话。").show();return;
            }
            String[] names=new String[machines.size()];
            for(int i=0;i<names.length;i++) names[i]=machines.get(i).name+" · "+machines.get(i).id.substring(0,8);
            dialog("选择可信的运行时").setItems(names,(d,i)->dialog(every?"执行所有代码单元格？":"执行当前代码？")
                .setMessage("代码能访问 "+names[i]+" 上的文件、凭据和已挂载的云盘，可能消耗 CU。请先审查代码。")
                .setPositiveButton("运行",(box,n)->run(machines.get(i),every)).show()).show();
        });
    }
    private void run(Session vm,boolean every) {
        int start=current;
        working=true;
        select(start);
        new Thread(()->{
            Notebook.Listener listener=(i,event)->{
                long now=SystemClock.elapsedRealtime();
                if(!event.equals("start") && !event.equals("end") && now-lastPreview<300)return;
                lastPreview=now;
                a.runOnUiThread(()->{if(window.isShowing())select(i);});
            };
            String result;
            try {
                book.bind(vm);
                Notebook.Result end=every?book.runAll(listener):book.runCell(start,listener);
                result=end==Notebook.Result.SUCCEEDED?"执行完成":end==Notebook.Result.INTERRUPTED?"已中断":"执行出错";
            } catch(Exception e) {
                result="执行未确认 · "+(e instanceof Session.Failure?((Session.Failure)e).code:"请检查会话");
            }
            String message=result;
            a.runOnUiThread(()->{
                working=false;
                if(a.isDestroyed() || !window.isShowing())return;
                select(current);progress.append(" · "+message);
                refresh.run();
            });
        },"notebook-run").start();
    }

    private void render(Notebook.Cell cell) throws Exception {
        if(cell.type==Notebook.Type.MARKDOWN) {
            String escaped=android.text.TextUtils.htmlEncode(cell.source);
            text(output,Html.fromHtml(escaped.replaceAll("(?m)^#{1,6} (.+)$","<b>$1</b>")
                    .replaceAll("\\*\\*([^*]+)\\*\\*","<b>$1</b>").replace("\n","<br>"),0),0xff163254);
        }
        int images=0;
        for(int i=0;i<Math.min(200,cell.outputs.length());i++) {
            JSONObject item=cell.outputs.getJSONObject(i);
            JSONObject data=item.optJSONObject("data");
            CharSequence content;
            int color=0xff122131;
            if(data!=null) {
                String image=data.has("image/png")?"image/png":"image/jpeg";
                if(data.has(image) && images++<4 && image(Notebook.text(data.get(image)))) continue;
                if(data.has("text/html")){
                    String html=Notebook.text(data.get("text/html"));
                    content=Html.fromHtml(html.replaceAll("(?is)<(script|style)\\b[^>]*>.*?</\\1>","")
                        .replaceAll("(?i)</t[dh]>","　").replaceAll("(?i)</tr>","<br>"),0);
                } else if(data.has("text/plain")) content=Notebook.text(data.get("text/plain"));
                else if(data.has("text/markdown")) content=Notebook.text(data.get("text/markdown"));
                else content="已保留富媒体输出";
            } else if("error".equals(item.optString("output_type"))) {
                JSONArray lines=item.optJSONArray("traceback");
                StringBuilder trace=new StringBuilder();
                if(lines!=null) for(int j=0;j<lines.length();j++)trace.append(lines.getString(j)).append('\n');
                content=trace.length()>0?trace.toString().replaceAll("\u001B\\[[;0-9]*m",""):
                    item.optString("ename")+" · "+item.optString("evalue");
                color=0xffaa2424;
            } else {
                content=Notebook.text(item.get("text"));
                if("stderr".equals(item.optString("name")))color=0xffaa2424;
            }
            TextView view=text(output,content,color);
            view.setTypeface(Typeface.MONOSPACE);
            view.setTextIsSelectable(true);
        }
        if(cell.outputs.length()>200 || images>4)text(output,"已折叠部分输出，保存时保留全部数据。",0xff175cac);
    }
    private boolean image(String value) {
        try {
            byte[] data=android.util.Base64.decode(value,android.util.Base64.DEFAULT);
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(data,0,data.length,options);
            if(options.outWidth<=0 || options.outHeight<=0)return false;
            options.inJustDecodeBounds=false;
            options.inSampleSize=1;
            while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>1400) options.inSampleSize*=2;
            Bitmap bitmap=BitmapFactory.decodeByteArray(data,0,data.length,options);
            if(bitmap==null)return false;
            ImageView view=new ImageView(a);view.setAdjustViewBounds(true);view.setImageBitmap(bitmap);
            view.setContentDescription("单元格图像");
            output.addView(view,new LinearLayout.LayoutParams(-1,-2));
            return true;
        } catch(IllegalArgumentException invalid){return false;}
    }
}
