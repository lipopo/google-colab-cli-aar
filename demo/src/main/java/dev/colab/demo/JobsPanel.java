package dev.colab.demo;

import android.app.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import dev.colab.mobile.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Session and job actions with explicit selection and confirmations. */
final class JobsPanel {
    private final Activity activity;
    private final Colab cli;
    private final Runnable refresh;
    private boolean running;

    JobsPanel(Activity activity, Colab cli, Runnable refresh) {
        this.activity=activity;
        this.cli=cli;
        this.refresh=refresh;
    }

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(activity).setTitle(title).setNegativeButton("返回", null);
    }
    private void message(String title, String text) { dialog(title).setMessage(text).show(); }

    private <T> void load(Callable<T> fn, Consumer<T> display) {
        if (running) return;
        running=true;
        AlertDialog wait = new AlertDialog.Builder(activity).setMessage("正在处理…").setCancelable(false).show();
        new Thread(()->{
            Runnable show;
            try {
                T result=fn.call();
                show=()->display.accept(result);
            } catch(Exception error) {
                String label=error instanceof Session.Failure ? ((Session.Failure)error).code :
                    error.getClass().getSimpleName();
                show=()->message("操作未确认",label+"。请先刷新状态，再决定是否重试。");
            }
            Runnable action=show;
            activity.runOnUiThread(()->{
                running=false;
                if(activity.isDestroyed() || activity.isFinishing()) return;
                wait.dismiss();
                action.run();
            });
        },"colab-jobs").start();
    }

    void show() {
        dialog("任务与历史").setItems(new String[]{"选择活动机器","查看本机历史"},(d,i)->{
            if(i==0) load(()->cli.sessions().list(),this::sessions);
            else load(()->cli.history().list(),this::history);
        }).show();
    }
    private void history(List<RuntimeHistory.Record> list) {
        if(list.isEmpty()) { message("本机历史","暂无记录"); return; }
        String[] labels=new String[list.size()];
        for(int i=0;i<labels.length;i++) {
            RuntimeHistory.Record r=list.get(i);
            labels[i]=(r.label.isEmpty()?r.name:r.label)+" · "+r.id.substring(0,8)
                    +(r.endedMillis>0?" · 已结束":" · 最近观测");
        }
        dialog("本机历史").setItems(labels,(d,i)->{
            RuntimeHistory.Record r=list.get(i);
            StringBuilder text=new StringBuilder(r.id).append("\n标签 ").append(r.tags)
                .append("\n备注 ").append(r.notes).append("\n模板 ").append(r.template);
            if(r.createdMillis>0) text.append("\n创建 ").append(new Date(r.createdMillis));
            if(r.lastSeenMillis>0) text.append("\n观测 ").append(new Date(r.lastSeenMillis));
            if(r.endedMillis>0) text.append("\n结束 ").append(new Date(r.endedMillis));
            for(Map.Entry<String,Job.State> e:r.jobs.entrySet())
                text.append("\n").append(e.getKey().substring(0,8)).append(" · ").append(e.getValue());
            message("会话记录",text.toString());
        }).show();
    }

    private void sessions(List<Session> list) {
        if(list.isEmpty()) { message("活动机器","请先创建会话"); return; }
        String[] labels=new String[list.size()];
        for(int i=0;i<labels.length;i++) {
            Session vm=list.get(i);
            labels[i]=(vm.name==null?"远端":vm.name)+" · "+vm.id.substring(0,8);
        }
        dialog("选择可信机器").setItems(labels,(d,i)->{
            Session vm=list.get(i);
            dialog(labels[i]).setItems(new String[]{"任务列表","提交远端脚本","修改标签与备注"},(menu,choice)->{
                if(choice==0) jobs(vm);
                if(choice==1) submit(vm);
                if(choice==2) load(()->cli.history().get(vm.id),r->edit(r));
            }).show();
        }).show();
    }
    private void edit(RuntimeHistory.Record record) {
        LinearLayout form=new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        String[] hints={"显示名称","标签","备注"};
        String[] values={record.label,record.tags,record.notes};
        EditText[] fields=new EditText[3];
        for(int i=0;i<3;i++) {
            fields[i]=new EditText(activity);
            fields[i].setHint(hints[i]);
            fields[i].setText(values[i]);
            form.addView(fields[i]);
        }
        dialog("本机记录").setView(form).setPositiveButton("保存",(d,w)->{
            for(int i=0;i<3;i++) values[i]=fields[i].getText().toString();
            load(()->{
                cli.history().annotate(record.id,values[0],values[1],values[2],record.template);
                return record.id;
            }, id->message("已保存",id));
        }).show();
    }

    private void submit(Session vm) {
        EditText path=new EditText(activity);
        path.setHint("/content/train.py");
        dialog("运行可信脚本").setMessage("使用独立 Python 进程，可能产生费用。任务结束后保留会话。")
            .setView(path).setPositiveButton("提交",(d,n)->{
                String script=path.getText().toString().trim();
                if(!script.endsWith(".py")) { message("路径无效","请输入远端 .py 文件路径"); return; }
                load(()->vm.jobs().submit(script),job->{
                    refresh.run();
                    message("任务已提交",job.id+"\n可在任务列表查看日志与状态。");
                });
            }).show();
    }

    private void jobs(Session vm) {
        load(()->vm.jobs().list(),rows->{
            if(rows.isEmpty()) { message("任务列表","未找到 SDK 任务"); return; }
            String[] labels=new String[rows.size()];
            for(int i=0;i<labels.length;i++) {
                Job.Info info=rows.get(i);
                labels[i]=info.id.substring(0,8)+" · "+info.state;
            }
            dialog("选择任务").setItems(labels,(d,i)->{
                Job.Info info=rows.get(i);
                Job job=vm.jobs().open(info.id);
                AlertDialog.Builder actions=dialog(labels[i]).setMessage(info.id)
                        .setPositiveButton("刷新列表",(a,n)->jobs(vm))
                        .setNeutralButton("日志",(a,n)->logs(job,0));
                if(!info.finished()) actions.setNegativeButton("取消任务",(a,n)->
                    dialog("确认取消任务？").setMessage(info.id).setPositiveButton("终止",(b,m)->
                        load(job::cancel,x->{refresh.run();jobs(vm);})).show());
                actions.show();
            }).show();
        });
    }

    private void logs(Job job,long offset) {
        load(()->job.logs(offset),page->{
            AlertDialog.Builder view=dialog("任务日志 · "+offset).setMessage(page.bytes.length==0 ?
                "暂无新输出" : new String(page.bytes,UTF_8));
            view.setPositiveButton("继续读取",(d,i)->logs(job,page.nextOffset)).show();
        });
    }
}
