package dev.colab.demo;

import dev.colab.mobile.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Explicitly confirmed CPU-only end-to-end check. No changes to existing sessions. */
final class RuntimeCheck {
    static void run(Colab cli, Consumer<String> log) throws Exception {
        String name = "check" + UUID.randomUUID().toString().substring(0,8);
        log.accept("创建临时 CPU 会话 " + name);
        Session vm = cli.sessions().create(name,SessionManager.Accelerator.CPU,false);
        boolean released=false;
        try {
            log.accept("读取资源");
            RuntimeMetrics m = vm.metrics();
            if (m.cores<=0 || m.memoryBytes<=0 || m.diskBytes<=0) throw new IOException();
            log.accept("CPU "+m.cores+" 核 · 内存 "+(m.memoryBytes>>20)+" MiB · 内核 "+m.kernel);
            RemoteFiles files = vm.files();
            files.writeText("init.py","import os\nopen('ready','w').write(os.environ['CHECK'])",false);
            Environment env = Environment.builder().workingDirectory("example").initialize("init.py").build();
            String template=UUID.randomUUID().toString();
            cli.templates().save(template,env);
            try {
                cli.history().annotate(vm.id,"CPU 自检","test","",template);
                Environment.Report report = vm.restoreEnvironment(null,null,Collections.singletonMap("CHECK","initialized"),
                        step -> log.accept("准备环境 · "+step));
                log.accept("Python "+report.python+" · 文件往返");
            } finally {
                cli.templates().delete(template);
                cli.history().annotate(vm.id,"CPU 自检","test","",null);
            }
            Path source = Files.createTempFile(cli.workspace().toPath(), "sdk-", ".py");
            Path result = source.resolveSibling(source.getFileName()+".result");
            try {
                byte[] script = ("import time\nprint('started')\ntime.sleep(5)\n"
                    +"assert open('ready').read()=='initialized'\n"
                    +"open('result','w').write('42')\nprint('finished')\n").getBytes(UTF_8);
                Files.write(source,script);
                String hash = files.upload(source.toFile(),"example/test.py",false,null);
                if (!hash.equals(files.download("example/test.py",result.toFile(),false,null))
                        || !Arrays.equals(script,Files.readAllBytes(result))) throw new IOException();
                Files.delete(result);
                log.accept("传输校验通过 · 提交任务");
                Job job = env.submit(vm,Collections.emptyMap(),"example/test.py");
                Session restored = cli.sessions().restore(vm.id);
                Job reopened = restored.jobs().open(job.id);
                for (int i=0; i<10; i++) {
                    Job.Info info = reopened.status();
                    log.accept("重连 · "+info.state);
                    if (info.finished()) {
                        if (info.state!=Job.State.SUCCEEDED) throw new IOException();
                        break;
                    }
                    if (i==9) throw new IOException();
                    Thread.sleep(1500);
                }
                if (!new String(reopened.logs(0).bytes,UTF_8).contains("finished")) throw new IOException();
                reopened.downloadOutput("example/result",result.toFile(),null);
                if (!"42".equals(new String(Files.readAllBytes(result),UTF_8))) throw new IOException();
                log.accept("日志与任务结果通过 · 验证生命周期");
                RuntimeManager manager = new RuntimeManager(cli,0,0);
                manager.releaseAfter(vm.id,job.id);
                ColabMonitor.Snapshot sample = vm.snapshot();
                boolean complete=false;
                for (RuntimeManager.Event event : manager.observe(sample)) {
                    if (!vm.id.equals(event.sessionId)) continue;
                    if (event.kind==RuntimeManager.Kind.RELEASED) released=true;
                    if (event.kind==RuntimeManager.Kind.JOB_SUCCEEDED) complete=true;
                }
                if (!complete || !released || cli.history().get(vm.id).jobs.get(job.id)!=Job.State.SUCCEEDED)
                    throw new IOException();
                log.accept("历史恢复、任务完成提醒与自动释放通过");
            } finally {
                Files.deleteIfExists(source);
                Files.deleteIfExists(result);
            }
        } finally {
            if (!released) {
                log.accept("检查并释放 "+name);
                for (Session s : cli.sessions().list()) if (s.id.equals(vm.id)) vm.stop();
            }
            for (Session s : cli.sessions().list()) if (s.id.equals(vm.id)) throw new IOException();
            log.accept("已确认临时会话释放");
        }
    }
}
