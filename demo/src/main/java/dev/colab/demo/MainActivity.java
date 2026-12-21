package dev.colab.demo;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import dev.colab.mobile.Colab;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class MainActivity extends Activity implements Colab.Interaction {
    private static final int INK=0xff122131, BLUE=0xff115aaa, WHITE=0xffffffff;
    private Colab cli;
    private MonitorPanel monitor;
    private TextView output, status;
    private EditText command, input;
    private ScrollView scroll;
    private Button run, cancel;
    private volatile Process current;
    private volatile boolean busy;
    private File exporting;
    private final ExecutorService writer=Executors.newSingleThreadExecutor();

    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout row(boolean vertical) {
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private void style(View v,int color) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        v.setBackground(bg);
        v.setPadding(dp(12),dp(10),dp(12),dp(10));
    }
    private TextView label(String s,int size,int color) {
        TextView t=new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        return t;
    }
    private Button button(String name, Runnable click) {
        Button b=new Button(this);
        b.setText(name); b.setTextColor(BLUE); b.setAllCaps(false);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setTextSize(14);
        b.setOnClickListener(v -> click.run());
        style(b,0xffe4eefc);
        return b;
    }
    private EditText field(String hint) {
        EditText e=new EditText(this);
        e.setHint(hint); e.setTextSize(15); e.setTextColor(INK);
        e.setTypeface(Typeface.MONOSPACE); e.setMaxLines(4);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|
                       InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        style(e,WHITE);
        return e;
    }
    private void add(LinearLayout row, View v, float weight) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(weight>0?0:-2,-2,weight);
        p.setMargins(dp(3),dp(4),dp(3),dp(4));
        row.addView(v,p);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        cli=new Colab(this);
        LinearLayout page=row(true);
        page.setBackgroundColor(0xfff1f5fa);
        page.setOnApplyWindowInsetsListener((v,w)-> {
            v.setPadding(dp(12),w.getSystemWindowInsetTop()+dp(10),dp(12),
                         w.getSystemWindowInsetBottom()+dp(8));
            return w.consumeSystemWindowInsets();
        });
        LinearLayout header=row(false);
        TextView title=label("Colab Terminal",23,INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        add(header,title,1);
        Button badge=button("监控",()->monitor.show());
        monitor=new MonitorPanel(this,badge);
        add(header,badge,0);
        status=label("就绪",13,BLUE);
        add(header,status,0);
        page.addView(header);
        HorizontalScrollView tools=new HorizontalScrollView(this);
        LinearLayout shortcuts=row(false);
        String[][] items={{"登录 / 账号","whoami"},{"绑定 Google Drive","drive mount"},
                          {"会话","sessions"},{"帮助","--help"},
                          {"用量","usage"},{"版本","version"},{"退出登录","logout"}};
        for(String[] shortcut:items) {
            String item=shortcut[0],cmd=shortcut[1];
            add(shortcuts,button(item,()->{if(!busy){command.setText(cmd); execute();}}),0);
        }
        shortcuts.addView(button("Drive 管理",this::driveMenu),2);
        shortcuts.addView(button("CPU 自检",()->selfCheck(false)),1);
        shortcuts.addView(button("Notebook",()->{if(!busy)new NotebookPanel(this,cli,monitor::afterCommand).show();}),1);
        shortcuts.addView(button("笔记本自检",()->selfCheck(true)),2);
        JobsPanel jobs = new JobsPanel(this,cli,monitor::afterCommand);
        shortcuts.addView(button("任务 / 历史",()->{if(!busy)jobs.show();}),2);
        tools.addView(shortcuts);
        page.addView(tools);
        scroll=new ScrollView(this);
        style(scroll,INK);
        output=label("欢迎使用 Colab CLI\n\n先点「登录 / 账号」，在浏览器授权后回到这里粘贴授权码。\n\n输入命令时可省略 colab。\n  new --help\n  exec -f hello.py\n  ls\n\n文件保存在应用工作区。\n执行 exec 时可在下方输入代码，再点 EOF。",14,0xffd4e9fb);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        scroll.addView(output);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout files=row(false);
        add(files,button("导入",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),10)),1);
        add(files,button("文件 / 导出",()->files(cli.workspace())),1.5f);
        add(files,button("清屏",()->output.setText("")),1);
        page.addView(files);
        LinearLayout line=row(false);
        command=field("colab --help"); command.setSingleLine(true);
        add(line,command,1);
        run=button("运行",this::execute);
        style(run,BLUE); run.setTextColor(WHITE);
        add(line,run,0);
        cancel=button("中断",()->{
            Process p=current;
            if(p!=null) {
                p.destroyForcibly();
                print("本地进程已中断，请用 sessions 检查云端会话。\n");
            }
        });
        cancel.setVisibility(View.GONE);
        add(line,cancel,0);
        page.addView(line);
        LinearLayout stdin=row(false);
        input=field("标准输入 / Python 代码");
        add(stdin,input,1);
        add(stdin,button("发送",()->send(false)),0);
        add(stdin,button("EOF",()->send(true)),0);
        page.addView(stdin);
        setContentView(page);
    }

    private void print(String s) {
        runOnUiThread(()->{
            if(output.length()>120000) output.setText(output.getText().subSequence(output.length()-90000,output.length()));
            output.append(s);
            scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void send(boolean eof) {
        Process p=current;
        if(p==null)return;
        String s=input.getText().toString();
        input.setText("");
        writer.execute(()->{
            try {
                OutputStream out=p.getOutputStream();
                if(!eof || !s.isEmpty()) out.write((s+"\n").getBytes(UTF_8));
                out.flush();
                if(eof) out.close();
            } catch(IOException ex){print("输入已关闭\n");}
        });
    }

    private Thread drain(InputStream stream) {
        Thread t=new Thread(()->{
            try(Reader reader=new InputStreamReader(stream,UTF_8)) {
                char[] buf=new char[4096];
                for(int n;(n=reader.read(buf))!=-1;) print(new String(buf,0,n));
            }catch(IOException ignored){}
        });
        t.start();
        return t;
    }

    private void selfCheck(boolean notebook) {
        if (busy) return;
        String title=notebook?"笔记本自检":"CPU 自检";
        new AlertDialog.Builder(this).setTitle(title)
            .setMessage(notebook?"将新建临时 CPU 会话，可能消耗算力。用合成文件检查运行、富媒体、中断和保存后释放。如中断请核对 nb 开头的测试机器。":
                "将新建临时 CPU 会话，可能消耗算力。检查资源、环境、传输和任务重连后释放。请保持应用在前台，若中断，请在会话列表核实并释放本次 check 会话。")
            .setNegativeButton("取消",null).setPositiveButton("开始自检",(d,n)->{
                if (busy) return;
                busy=true;
                run.setEnabled(false);
                status.setText("自检中");
                new Thread(()->{
                    try {
                        if(notebook) NotebookCheck.run(cli,line->print("\n"+line));
                        else RuntimeCheck.run(cli,line->print("\n"+line));
                        print("\n"+title+"通过\n");
                    } catch(Exception e) {
                        String code=e instanceof dev.colab.mobile.Session.Failure ?
                            ((dev.colab.mobile.Session.Failure)e).code : e.getClass().getSimpleName();
                        print("\n自检失败 · "+code+"，请核实会话列表。\n");
                    } finally {
                        runOnUiThread(()->{
                            busy=false;
                            run.setEnabled(true);
                            status.setText("就绪");
                            monitor.afterCommand();
                        });
                    }
                },"colab-check").start();
            }).show();
    }

    private void execute() {
        if(busy)return;
        String line=command.getText().toString().trim();
        final String[] args;
        try { args=Arguments.parse(line); }
        catch(IllegalArgumentException error) { print(error.getMessage()+"\n"); return; }
        if ("logout".equals(args[args.length-1])) monitor.beforeLogout();
        busy=true;
        run.setVisibility(View.GONE);
        cancel.setVisibility(View.VISIBLE);
        status.setText("启动中");
        print("\n$ "+(line.isEmpty()?"colab --help":line)+"\n");
        new Thread(()->{
            try {
                Process p=cli.start(this,Arrays.asList(args).contains("repl"),args);
                current=p;
                if(isDestroyed())p.destroyForcibly();
                runOnUiThread(()->status.setText("运行中"));
                Thread o=drain(p.getInputStream()),e=drain(p.getErrorStream());
                int result=p.waitFor();
                o.join();e.join();
                print("\n[退出码 "+result+"]\n");
                runOnUiThread(monitor::afterCommand);
            } catch(Exception ex) {print(ex+"\n");}
            finally {
                current=null;
                runOnUiThread(()->{
                    busy=false;
                    status.setText("就绪");
                    cancel.setVisibility(View.GONE);
                    run.setVisibility(View.VISIBLE);
                });
            }
        }).start();
    }

    @Override public boolean browse(String url) {
        Uri uri=Uri.parse(url);
        if(!"https".equals(uri.getScheme()))return false;
        try {startActivity(new Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE));return true;}
        catch(ActivityNotFoundException ex){return false;}
    }

    private void driveMenu() {
        if(busy)return;
        String[] actions={"status","remount","unmount"};
        new AlertDialog.Builder(this).setTitle("Google Drive")
            .setItems(new String[]{"检查挂载状态","重新挂载","同步并卸载"},(dialog,index)->{
                command.setText("drive "+actions[index]);
                execute();
            }).show();
    }

    @Override public int selectDriveSession(String action,String[] names) throws Exception {
        CompletableFuture<Integer> answer=new CompletableFuture<>();
        runOnUiThread(()->{
            if(isDestroyed() || isFinishing()){answer.complete(-1);return;}
            String title="status".equals(action)?"检查挂载状态":
                         "unmount".equals(action)?"同步并卸载":
                         "remount".equals(action)?"重新挂载":"绑定 Google Drive";
            String warning="仅选择可信会话。挂载后，运行时中的代码可读写你的云盘。";
            AlertDialog.Builder dialog=new AlertDialog.Builder(this)
                .setTitle(title).setNegativeButton("取消",null)
                .setOnDismissListener(d->answer.complete(-1));
            if(names.length==0){
                dialog.setMessage("本机没有可用会话。创建 CPU 会话可能消耗额度，使用完请运行 stop 释放。\n\n"+warning)
                    .setPositiveButton("创建并绑定",(d,w)->answer.complete(0));
            }else{
                String[] choices=names.clone();
                for(int i=0;i<choices.length;i++)choices[i]=title+" · "+choices[i];
                if("mount".equals(action)||"remount".equals(action))
                    dialog.setTitle(warning);
                dialog.setItems(choices,(d,i)->answer.complete(i));
            }
            AlertDialog shown=dialog.show();
            answer.whenComplete((result,error)->runOnUiThread(shown::dismiss));
        });
        try {return answer.get();}
        finally {answer.complete(-1);}
    }

    @Override public boolean authorizeDrive(String url) throws Exception {
        CompletableFuture<Boolean> answer=new CompletableFuture<>();
        runOnUiThread(()->{
            if(isDestroyed() || isFinishing()){answer.complete(false);return;}
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("授权 Google Drive")
                .setMessage("在浏览器中使用 Colab 登录时的账号授权。完成后返回并确认，应用将检查云端挂载状态。")
                .setNegativeButton("取消",null)
                .setPositiveButton("已授权，继续",(d,w)->answer.complete(true))
                .setNeutralButton("打开浏览器",null).create();
            dialog.setOnDismissListener(d->answer.complete(false));
            dialog.show();
            answer.whenComplete((result,error)->runOnUiThread(dialog::dismiss));
            dialog.getButton(-3).setOnClickListener(v->browse(url));
            if(!browse(url))Toast.makeText(this,"无法打开浏览器，请重试或取消",Toast.LENGTH_LONG).show();
        });
        try {return answer.get(210,TimeUnit.SECONDS);}
        catch(TimeoutException timeout){return false;}
        finally {answer.complete(false);}
    }

    @Override public String authorize(String url) throws Exception {
        if(!"accounts.google.com".equals(Uri.parse(url).getHost()))return null;
        CompletableFuture<String> code=new CompletableFuture<>();
        runOnUiThread(()->{
            EditText text=field("在此粘贴 Google 授权码");
            text.setSingleLine(true);
            text.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            text.setSaveEnabled(false);
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Google 授权")
                .setMessage("在浏览器完成登录，复制授权码后返回这里。")
                .setView(text).setNegativeButton("取消",null)
                .setPositiveButton("提交",(d,w)->code.complete(text.getText().toString().trim()))
                .setNeutralButton("打开浏览器",null).create();
            dialog.setOnDismissListener(d->{text.setText("");code.complete(null);});
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.show();
            dialog.getButton(-3).setOnClickListener(v->browse(url));
            if(!browse(url))Toast.makeText(this,"请安装支持 HTTPS 的浏览器",Toast.LENGTH_LONG).show();
        });
        return code.get();
    }

    @Override public void edit(File file) throws Exception {
        String content=new String(Files.readAllBytes(file.toPath()),UTF_8);
        CompletableFuture<String> answer=new CompletableFuture<>();
        runOnUiThread(()->{
            EditText text=field("文件内容");
            text.setMaxLines(18);text.setText(content);
            new AlertDialog.Builder(this).setTitle("编辑远程文件").setView(text)
                .setPositiveButton("保存",(d,w)->answer.complete(text.getText().toString()))
                .setNegativeButton("取消",null).setOnDismissListener(d->answer.complete(null)).show();
        });
        String result=answer.get();
        if(result!=null)Files.write(file.toPath(),result.getBytes(UTF_8));
    }

    private void files(File dir) {
        File[] entries=dir.listFiles();
        if(entries==null || entries.length==0){print("目录为空\n");return;}
        String[] names=new String[entries.length];
        for(int i=0;i<names.length;i++)names[i]=entries[i].getName();
        new AlertDialog.Builder(this).setTitle("选择文件导出").setItems(names,(d,i)->{
            File f=entries[i];
            if(Files.isSymbolicLink(f.toPath()))return;
            if(f.isDirectory()){files(f);return;}
            exporting=f;
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,f.getName()),11);
        }).show();
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null)return;
        Uri uri=data.getData();
        File selected=exporting;
        new Thread(()->{
            try{
                ContentResolver r=getContentResolver();
                if(request==10){
                    String name="input.py";
                    try(Cursor c=r.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                        if(c!=null&&c.moveToFirst())name=new File(c.getString(0)).getName();
                    }
                    if(name.isEmpty()||name.equals(".")||name.equals(".."))
                        throw new IOException("无效文件名");
                    try(InputStream in=r.openInputStream(uri)){
                        Files.copy(in,cli.workspace().toPath().resolve(name));
                    }
                    print("已导入 "+name+"\n");
                }else if(request==11){
                    try(OutputStream out=r.openOutputStream(uri,"wt")){
                        Files.copy(selected.toPath(),out);
                    }
                    print("已导出 "+selected.getName()+"\n");
                }
            }catch(Exception ex){print(ex+"\n");}
        }).start();
    }
    @Override protected void onStart(){super.onStart();monitor.bind();}
    @Override protected void onStop(){monitor.unbind();super.onStop();}
    @Override protected void onDestroy(){
        monitor.destroy();
        super.onDestroy();
        Process p=current;
        if(p!=null)p.destroyForcibly();
        writer.shutdownNow();
    }
}
