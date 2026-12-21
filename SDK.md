# Android SDK 2.0.0 接入指南

[构建与登录](README.md) · [实施计划](ROADMAP.md) · [测试边界](VALIDATION.md) · [可运行的 CPU 自检](demo/src/main/java/dev/colab/demo/RuntimeCheck.java)

使用 `dev.colab.mobile` 包。下文 Java 片段分别展示一个操作。宿主负责提供 `context`、交互回调 `ui`、本地路径和授权信息。会话、传输、模板、历史、任务与策略处理都在工作线程调用。先通过 `whoami` 主动登录，SDK 后台请求不会弹出 Google 登录页。可用 `Colab.SDK_VERSION` 读取 Android SDK 版本，CLI 的 `version` 显示打包的上游版本。

## 1.4 管理机器

```java
Colab cli = new Colab(context);
List<Session> active = cli.sessions().list();
// 只在用户确认后分配，可能消耗 CU。
Session vm = cli.sessions().create("train01", SessionManager.Accelerator.CPU, false);
String savedId = vm.id; // 由宿主保存
RuntimeMetrics metrics = vm.metrics();
Session same = cli.sessions().restore(savedId);
```

- 可选择 CPU、T4、L4、G4、H100、A100、V5E1、V6E1，末尾布尔参数请求高内存，实际配置取决于账号和后端。名称限 1–64 个英文字母、数字、下划线、点或短横线，首字符禁用点和短横线。本地同名会报错，请核对会话，不要盲目重试分配。
- `id` 沿用监控接口的端点摘要。远端机器可能没有本机名称，先确认归属再用 `vm.attach("local01")` 获取有名称的句柄。恢复需要当前账号仍可见同一端点。不会根据同名创建替代机器。
- `vm.restartKernel()` 会丢失内核变量。`vm.stop()` 终止指定 VM，使用前请取回结果并同步卸载 Drive。重启、挂载需要本机名称。SDK 与原始 CLI 共享上游状态，不要并发修改同一会话。
- `cli.snapshot()` 和原来的 `cli.monitor(seconds,listener)` 不执行 SSH。`cli.snapshot(true)`、`cli.monitor(seconds,true,listener)` 或 `snapshot --metrics` 为已命名会话增加独立 SSH 采样。`vm.snapshot()` 只采样指定会话，余额仍是账号级。不要向同一管理器混用不同范围的快照。
- 每轮 SSH 采集 Linux CPU 型号、逻辑核、CPU 利用率、内存、/content 所在磁盘、非回环网卡收发速度和系统开机秒数。CPU 和网络使用约 300 ms 的采样窗口，数值受容器可见范围影响。内核状态独立查询 Jupyter，可为 NONE、IDLE、BUSY、UNKNOWN。采样不运行 Notebook 代码。NVIDIA 指标使用 nvidia-smi，包含多卡、利用率、显存、温度、功耗。没有工具时 `gpuQueryAvailable=false`，缺少的单项返回 null，未提供 TPU 利用率。
- 无 SSH 能力、SSH 并发额度用尽及网络异常均可能导致 `metricsError`。不强制断开已有 SSH。各轮采样结束后才开始下一次间隔，长任务会增加实际间隔。监控不提供云端保活。

## 1.5 任务

```java
Job job = vm.jobs().allocate();
// 在发起请求前保存 vm.id 和 job.id，可以核对响应丢失的提交。
job.submit("project/train.py", "--epochs", "3");
Job resumed = cli.sessions().restore(savedId).jobs().open(job.id);
Job.Info current = resumed.status();
Job.Log chunk = resumed.logs(0);
long next = chunk.nextOffset;
if (current.state == Job.State.SUCCEEDED) {
    resumed.downloadOutput("result.bin", localResult, null);
}
```

脚本是远端路径。默认工作目录 /content，可用 `submitIn` 设置其他工作目录及进程变量。也可直接 `vm.jobs().submit(path,args)`。每个任务由独立 Python 进程运行，拥有自己的日志，无法共享 Notebook 内核变量。每次查询用新的连接。用 `vm.jobs().list()` 找回该机器的记录，或从 `cli.history().get(savedId).jobs` 恢复本机任务 ID。

日志每次最多 64 KiB，按返回的字节偏移继续读，跨块解码请保留未完成的 UTF-8 序列。状态为 PENDING、RUNNING、SUCCEEDED、FAILED、CANCELLED、UNKNOWN、LOST。退出码可为空。`cancel()` 向该任务的监督进程提交取消请求，必须再查询终态。脱离进程组的程序可能继续运行。收到 UNKNOWN 或连接错误时先查询，重复使用同一 ID 不会再次启动脚本。

状态和合并日志在 VM 用户目录的 `.colab-mobile-jobs`，脚本与输出在用户指定的工作区。服务端回收虚拟机后无法恢复文件或继续运行。手机进程结束后只能在原机器仍存活、作业进程仍受平台允许时重新连接。按需把重要结果写到持久存储。参数、环境变量和凭据不要写进脚本输出。

## 1.6 文件

```java
RemoteFiles files = vm.files();
files.mkdir("project");
String sha256 = files.upload(localScript, "project/train.py", false,
        (done, total) -> reportProgress(done,total));
List<RemoteFiles.Entry> scripts = files.search("project", "*.py");
files.downloadTree("project", localDirectory, false, null);
```

- 远端路径位于 /content 内，禁止上级跳转和指向外部的链接。普通文件可以使用已挂载的 Drive 路径，传输需要目标文件系统支持锁、同步和同目录重命名。只在可信运行时使用。路径检查不能隔离同一 VM 内其他进程。
- `list` 列举直接子项，`search` 递归匹配，结果上限 5000 项。`readText`、`writeText` 使用 UTF-8，限 1 MiB。`rename`、`zip` 和 `unzip` 需要新目标。`delete` 只删除文件或空目录。仅解压可信 ZIP，请事先确认磁盘空间。
- `upload`、`download` 按 256 KiB 分块，布尔参数表示允许替换，默认示例拒绝覆盖。接收端暂存为同目录的 `.colab-part-*`。断线后再次指定相同源和目标，前缀校验通过就继续，不匹配就重传，最终 SHA-256 校验通过才改名。若响应丢失，先确认目标是否已落盘。请勿并发写入同一路径。传输超时约一小时，可再次续传。
- `uploadTree`、`downloadTree` 为单向递归复制，保留空目录和目标端多余文件，跳过符号链接。每个文件单独上报进度，失败时保留已完成的文件。

## 1.7 外部服务

```java
GitHub repo = vm.github("owner/project", "project");
String revision = repo.cloneRepo(gitToken);
repo.pull(gitToken);
// 仅在用户确认后提交指定路径并推送。
repo.commit(author, email, message, "train.py");
repo.push(gitToken);
HuggingFace hub = vm.huggingFace();
String account = hub.whoami(hfToken);
hub.download(HuggingFace.Type.DATASET, datasetRepo, revisionName, "data", hfToken);
hub.download(HuggingFace.Type.MODEL, modelRepo, revisionName, "weights", hfToken);
String uploaded = hub.uploadModel(modelRepo, "outputs", hfToken);
```

Git 目标仅支持 github.com 的 owner/repo，拉取使用 fast-forward only。Hugging Face 需要 VM 中安装 huggingface_hub，支持模型和数据集快照下载，模型目录上传到已有仓库。公开下载可用 null。接口基于 [Git 凭据交互](https://git-scm.com/docs/gitcredentials)、[Hugging Face 账号](https://huggingface.co/docs/huggingface_hub/en/package_reference/hf_api)、[下载](https://huggingface.co/docs/huggingface_hub/en/guides/download)和[上传](https://huggingface.co/docs/huggingface_hub/en/guides/upload)。

令牌随请求发给目标运行时。只向可信机器和代码传递最小权限、短期、可撤销的令牌。SDK 不把服务令牌写进模板、Git 远端 URL 或本机历史。已挂载的云盘和同一台 VM 上的其他进程可能接触到任务数据。推送或上传前核对仓库和待发布的所有文件。

## 1.8 环境模板

```java
Environment env = Environment.builder()
    .mountDrive("/content/drive")
    .gitHub("owner/project", "project")
    .workingDirectory("project")
    .systemPackages("git")
    .pythonPackages("huggingface_hub")
    .requirements("project/requirements.txt")
    .initialize("project/setup.py").build();
cli.templates().save("training",env);
cli.history().annotate(vm.id,"训练机","gpu","实验 1","training");
Environment.Report report = vm.restoreEnvironment(ui,gitToken,variables,step -> showStep(step));
Job training = env.submit(vm,variables,"project/train.py");
```

未配置的步骤跳过，默认仅确保工作目录存在并检查 Python、常用框架版本和 CUDA 工具。先处理 Drive 和 GitHub，已有仓库会核对 origin 并拉取。随后准备目录、运行 apt-get 和 pip，执行用户指定的 Python 初始化文件并诊断。首次拉取依赖 VM 已安装 Git。脚本、requirements 等路径相对 /content，工作目录只控制执行位置。变量在应用时提供给初始化脚本，提交作业时另行传给作业进程。失败立即停止，已执行的步骤不会回滚。再次应用会重新运行初始化，脚本应可重复执行。

`cli.templates().list/load/delete` 管理模板。可在新机器上调用 `cli.templates().load("training").prepare(newVm,ui,gitToken,variables,listener)` 重建环境。模板只保存路径、仓库名、包名和步骤配置。切勿将秘密填写在模板字段或备注中。

## 1.9 观测、历史和释放

```java
RuntimeManager manager = new RuntimeManager(cli, 5, 900);
// 仅对专用机器，用户明确要求任务结束释放时才调用。
// manager.releaseAfter(vm.id,job.id);
ColabMonitor monitor = cli.monitor(60,true,sample -> {
    for (RuntimeManager.Event e : manager.observe(sample)) {
        handleEvent(e);
    }
});
// 停止订阅时调用 monitor.close()。
```

- 一个管理器对应一个账号和一个固定观测范围。按顺序传入新快照。`usage.estimatedHours()` 按当前 CU 速率估算，速率为零时返回 null。余额低于或等于配置阈值触发提醒，恢复后再次越界可重新触发。连续两次成功查询均缺少已知机器才报告消失。查询失败、挂载未知和已卸载分别处理。
- 启用历史管理后，已跟踪的未完成任务会通过 SSH 拉取状态。空闲秒数为 0 时关闭空闲提醒。空闲判断还需要开启硬件采集，依赖本地执行标记、Jupyter 内核和 SDK 任务，无法判断任意外部进程。事件通过回调返回，Demo 提供系统通知。手机休眠或应用冻结期间，处理可能延迟或中断。
- `releaseAfter` 只在管理器内存中保留一次性规则，一台机器一条。用 `disarm(id)` 撤销。仅在观察到本机跟踪的指定任务成功、失败或取消后尝试释放。要求快照在 90 秒内、本地无执行、内核空闲或不存在、无其他未完成任务，且 Drive 明确未挂载。条件不满足会报告 RELEASE_SKIPPED，调用失败报告 RELEASE_FAILED，不自动重试停止。只能在专用运行时开启，状态检查和终止不是原子操作。关闭订阅、进程被杀或断网可能导致机器继续消耗 CU，请用服务端列表核实。
- SDK 创建与停止、本机任务提交与状态查询、管理器观测会更新本地记录。用 `history().list/get/annotate/forget` 读取、编辑或移除。记录为安装范围的私有文件，包含时间、会话名、ID、备注、模板名和任务状态。没有额外逐文件加密，logout 不会删除历史、模板或工作区。共享设备切换账号前请按需清理。停止监控只取消本机查询。
- `Session.Failure.code` 包含 AUTH_REQUIRED、NETWORK、DISCONNECTED、LOST、NAME_IN_USE、EXISTS、CHECKSUM 等错误，另需处理本地 IO、JSON 和中断异常。网络错误不能证明操作未生效，尤其不要直接重放创建、提交、上传、推送或释放。

## 2.0 Notebook

```java
Notebook book = Notebook.create().bind(vm);
book.insert(0, Notebook.Type.MARKDOWN, "# 计算示例");
book.insert(1, Notebook.Type.CODE, "x = 6 * 7");
book.insert(2, Notebook.Type.CODE, "print(x)");
Notebook.Result status = book.runAll((index, event) -> {
    // 工作线程按顺序收到事件，切回主线程更新 UI。
});
Notebook.Cell last = book.cell(2);
book.saveAs(new File(cli.workspace(),"example.ipynb"));
book.setSource(2,"print(x + 1)");
Notebook.Result rerun = book.runCell(2);
book.save();
```

- 本地 `Notebook.open(File)`、`create()`、`cells()`、`cell(i)`、`insert`、`setSource`、`remove`、`clearOutputs()` 和保存可离线使用。单元格按文档从 0 计数，支持 CODE、MARKDOWN 和 RAW。读取返回独立副本。修改代码会清掉该格的旧输出和计数。导入会保留 nbformat 4 中现有的元数据、附件、ID 和其他字段。
- `vm.openNotebook(File)` 打开本机文件并绑定此会话。`vm.openNotebook("project/example.ipynb")` 通过 SSH 下载 /content 下的远端文件，`save()` 会替换原远端路径。请避免多人同时修改原文件。`saveAs(File)` 另存到不存在的本地路径，后续保存将以此文件为准。编辑器只列出工作区顶层的 .ipynb。本地保存使用同目录临时文件原子替换。
- `runCell(i)` 执行一个代码格，`runAll()` 仅依序执行代码格。二者都可传 `Listener`，事件有 start、count、output、update、clear、end。调用 `cell(i).outputs` 获取标准 Jupyter 输出数组。使用 `Notebook.text(value)` 拼接字符串或行数组。输出保留完整 MIME 数据，可由宿主定制渲染。
- 复用已命名会话的 Jupyter 内核，变量由同一内核上的所有操作共享。每台机器同一时刻只允许本机一个 Notebook 请求。请勿与其他客户端并发使用内核。回调从执行线程发出，不要在主线程执行或在监听器中等待用户操作。交互式 input() 不可用。整本执行出错即停，后续未执行格保留原结果。断线时不重放代码，检查远端状态后再决定是否重跑。
- 另一线程可调用 `book.interrupt()`，返回 true 表示本机已发出或登记请求。执行返回 SUCCEEDED、FAILED 或 INTERRUPTED，传输、超时或中断失败可抛异常。执行期间禁止编辑、切换会话和保存。中断无法保证撤销副作用，执行有 24 小时本机超时，运行时寿命和后台策略可能更短。
- 文档读写上限 32 MiB，单次执行事件序列化后累计上限 16 MiB。Demo 提供基础 Markdown 排版、静态 HTML 与表格文本、PNG/JPEG、Matplotlib 图和 traceback 预览，不执行 JS、外部图片或交互式组件。每格最多预览前 200 项和 4 张内嵌图片，写回保留未预览的输出。敏感结果可能随文件保存和导出。
