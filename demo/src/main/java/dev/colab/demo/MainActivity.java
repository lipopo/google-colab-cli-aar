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
        status=label("就绪",13,BLUE);
        add(header,status,0);
        page.addView(header);
        HorizontalScrollView tools=new HorizontalScrollView(this);
        LinearLayout shortcuts=row(false);
        String[][] items={{"登录 / 账号","whoami"},{"会话","sessions"},{"帮助","--help"},
                          {"用量","usage"},{"版本","version"},{"退出登录","logout"}};
        for(String[] shortcut:items) {
            String item=shortcut[0],cmd=shortcut[1];
            add(shortcuts,button(item,()->{if(!busy){command.setText(cmd); execute();}}),0);
        }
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
        cancel=button("中断",()->{Process p=current;if(p!=null)p.destroyForcibly();});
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

    private void execute() {
        if(busy)return;
        String line=command.getText().toString().trim();
        busy=true;
        run.setVisibility(View.GONE);
        cancel.setVisibility(View.VISIBLE);
        status.setText("启动中");
        print("\n$ "+(line.isEmpty()?"colab --help":line)+"\n");
        new Thread(()->{
            try {
                String[] args=Arguments.parse(line);
                Process p=cli.start(this,Arrays.asList(args).contains("repl"),args);
                current=p;
                if(isDestroyed())p.destroyForcibly();
                runOnUiThread(()->status.setText("运行中"));
                Thread o=drain(p.getInputStream()),e=drain(p.getErrorStream());
                int result=p.waitFor();
                o.join();e.join();
                print("\n[退出码 "+result+"]\n");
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
    @Override protected void onDestroy(){
        super.onDestroy();
        Process p=current;
        if(p!=null)p.destroyForcibly();
        writer.shutdownNow();
    }
}
