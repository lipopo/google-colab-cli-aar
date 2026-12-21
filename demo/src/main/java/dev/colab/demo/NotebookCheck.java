package dev.colab.demo;

import dev.colab.mobile.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** A reproducible check, always on a new CPU VM. Never execute user-provided code here. */
final class NotebookCheck {
    private static void require(boolean condition,String check) throws IOException {
        if(!condition) throw new IOException(check);
    }
    static void run(Colab cli, Consumer<String> log) throws Exception {
        String name="nb"+UUID.randomUUID().toString().substring(0,8);
        log.accept("创建临时 CPU 会话 "+name);
        Session vm=cli.sessions().create(name,SessionManager.Accelerator.CPU,false);
        try {
            Notebook book=Notebook.create().bind(vm);
            book.insert(0,Notebook.Type.MARKDOWN,"# Notebook 2.0");
            book.insert(1,Notebook.Type.CODE,"answer = 6 * 7\nprint('ready')");
            book.insert(2,Notebook.Type.CODE,"from IPython.display import display, HTML, Image\n"+
                "import base64\ndisplay(HTML('<table><tr><td>42</td></tr></table>'))\n"+
                "display(Image(data=base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII='),format='png'))\nanswer");
            log.accept("执行代码与富媒体单元格");
            require(book.runAll()==Notebook.Result.SUCCEEDED,"runAll");
            Notebook.Cell data=book.cell(2);
            String outputs=data.outputs.toString().replace("\\/","/");
            require(data.executionCount!=null && outputs.contains("image/png") &&
                    outputs.contains("text/html") && outputs.contains("42"),"MIME");
            Path dir=Files.createTempDirectory(cli.workspace().toPath(),"notebook-check-");
            File file=dir.resolve("test.ipynb").toFile();
            try {
                book.saveAs(file);
                vm.files().upload(file,"test.ipynb",false,null);
                Notebook reopened=vm.openNotebook("test.ipynb");
                require(reopened.cell(2).outputs.length()==data.outputs.length(),"reopen");
                log.accept("富媒体和远端打开通过 · 触发受控异常");
                reopened.insert(3,Notebook.Type.CODE,"assert answer == 42\nraise ValueError('expected')");
                require(reopened.runCell(3)==Notebook.Result.FAILED &&
                    reopened.cell(3).outputs.toString().contains("ValueError"),"exception");
                reopened.setSource(3,"import time\nprint('waiting')\ntime.sleep(15)");
                log.accept("验证内核中断");
                Notebook.Result stop=reopened.runCell(3,(i,event)->{
                    if(event.equals("output")) try { reopened.interrupt(); } catch(IOException ignored) {}
                });
                require(stop==Notebook.Result.INTERRUPTED &&
                    reopened.cell(3).outputs.toString().contains("KeyboardInterrupt"),"interrupt");
                log.accept("中断通过 · 恢复内核并保存");
                reopened.setSource(3,"print(answer + 1)");
                require(reopened.runCell(3)==Notebook.Result.SUCCEEDED,"resume");
                reopened.save();
                require(vm.openNotebook("test.ipynb").cell(3).outputs.toString().contains("43"),"remote save");
                log.accept("跨格变量、单格重跑和保存回读通过");
            } finally {
                Files.deleteIfExists(file.toPath());
                Files.deleteIfExists(dir);
            }
        } finally {
            log.accept("释放 "+name);
            vm.stop();
            for(Session other:cli.sessions().list()) require(!vm.id.equals(other.id),"stop");
            log.accept("已确认临时会话释放");
        }
    }
}
