# Android 验证记录

## 2.0.0 原生 Notebook

在 PHK110（Android 16）上覆盖安装通用 APK，确认包版本为 2.0.0，versionCode 12，minSdk 26，targetSdk 35。Demo 使用已登录的账号，从「笔记本自检」运行 [NotebookCheck](demo/src/main/java/dev/colab/demo/NotebookCheck.java)。全程只使用新建的临时 CPU 会话和合成文件，没有挂载 Drive。

| 在线检查 | 结果 |
| --- | --- |
| 整本执行 | 跳过 Markdown，第一格定义 answer，第二格输出 HTML 表格、PNG 和计算结果。确认输出有执行计数、两个 MIME 类型与 42。 |
| 本地和远端文件 | saveAs 写本地文件，经 SSH 上传到临时 VM 后按远端路径打开，核对富媒体输出项数。 |
| 异常与中断 | 独立执行一格，访问上次内核变量并主动抛出 ValueError，确认返回 FAILED 和异常输出。修改同一格，收到输出后发出中断，返回 INTERRUPTED，输出含 KeyboardInterrupt。 |
| 重跑与回写 | 中断后同一内核仍可使用 answer。重跑打印 answer + 1，保存远端文件后重新下载并打开，读到 43。 |
| 清理 | 删除本机自检临时文件，释放自检机器，再查询服务端列表确认该 ID 已消失。 |

PHK110 运行 arm64-v8a 和 armeabi-v7a 两种解释器，Linux 加载 Android Bionic 运行 x86 与 x86_64。四种 ABI 均通过 34 个入口和 Notebook 消息回归，Java API 在 PHK110 隔离测试目录验证。

[离线协议测试](tests/commands.py) 使用合成 Jupyter 消息和实际的上游流式消息循环验证执行计数、标准输出、延迟清除、JPEG、display_id 更新、缺失错误输出时补全、失败后停止以及中断调用。[Java 端测试](tests/DeviceTest.java) 检查数组形式的源码、插入删除、执行结果更新、文件与单元格元数据保留、保存回读、编辑后清除旧输出和拒绝覆盖。

通用版和四份单架构 AAR 均已通过 Java 类一致性、Python 源码、资源、ELF 架构与依赖验证。Demo 通过签名与对齐检查。使用独立工程直接引用通用 AAR，编译通过 SDK 指南的 7 段 Java 示例与 Demo APK。Linux 的 8 组任务、传输、环境和服务测试通过。

在线检查以 API 数据为准，未逐像素验证静态 HTML、图片或 Markdown 的显示效果。无完整浏览器脚本和交互式 widgets 支持。真实 GPU/TPU、外部账号推送及设备后台限制见下方历史记录。

## 1.9.0 会话、任务、文件、服务和生命周期

交付范围见 [实施计划](ROADMAP.md)，调用示例见 [SDK 指南](SDK.md)。按 1.4 至 1.9 分阶段实现，统一交付 1.9.0。原版 CLI 快照保持 0.7.1+8ba63ff。

### PHK110 在线验证

使用用户允许的临时 CPU 会话、合成脚本和输出文件。运行时均为 2 个逻辑 CPU、12975 MiB 内存、Python 3.13.18。资源采集时 Jupyter 内核列表为空，显示 NONE。测试未挂载 Drive、未访问私人仓库、未上传到第三方服务。

| 阶段 | 实际结果 |
| --- | --- |
| 入场检查 | 1.3 的通用与四种单 ABI AAR、Demo 和源码包 SHA-256 均通过。1.4 的构建、打包与 x86_64 离线回归通过。 |
| 1.8 测试版 | Demo CPU 自检创建会话，独立 SSH 读取指标，配置目录和初始化变量，上传和下载脚本并比对 SHA-256 和原始字节。提交任务，恢复会话后重新打开任务，状态 SUCCEEDED，日志含 finished，下载结果为 42。显式释放后服务端列表已无该机器。 |
| 最终 1.9.0 | 再次从 Demo 点「CPU 自检」，把环境模板保存到本机、关联临时会话并从记录恢复。执行目录准备、初始化、版本诊断、文件传输、后台任务。通过独立命令重新连接并读取 SUCCEEDED、日志与结果。对该 ID 单独采样，管理器报告 JOB_SUCCEEDED 和 RELEASED。本机索引匹配，服务端列表确认该会话已释放。 |
| 冷启动 | 终止并重新启动 Demo，UI 自动化在「任务 / 历史」中确认测试标签、时间、已结束状态与 SUCCEEDED 仍可读取。监控面板有硬件和历史提醒开关。确认安装版本为 1.9.0，清理了独立 shell 测试目录。 |

这里的重连测试使用独立 SSH 命令和恢复的会话句柄。没有模拟真机断电、网络切换或后台长时冻结。任务完成事件已验证，未核验各厂商系统的通知展示和送达时间。

### 离线回归与制品

| 运行方式 | 覆盖与证据 |
| --- | --- |
| `python3 tests/sdk.py -v` | Linux 临时目录中 8 组用例。运行与 SSH 相同的 Python 协议代码，验证 CPU 采样、无 GPU 和模拟 NVIDIA 输出，异步任务重连、重复提交、非零退出、增量日志、进程组取消、未知状态和任务变量未写入记录。 |
| 同一组文件测试 | 对 4 MiB 加 9 字节随机数据分块上传和下载，两个方向都在传输过程中中断，重连从非零位置续传，结果逐字节一致。覆盖损坏校验、旧前缀不匹配时从零重传、拒绝覆盖、文本、重命名、搜索、ZIP 及空目录、越界和链接拒绝。 |
| 同一组外部服务与环境测试 | 在本地临时裸 Git 仓库和两个克隆之间验证提交、推送、快进拉取及 URL 与令牌分离。用模拟的 huggingface_hub 验证身份、模型和数据集下载参数及上传返回值。初始化脚本在隔离目录中实际执行，验证重复准备、变量传入、执行失败和非法参数。apt-get 与 pip 使用模拟进程核对参数。 |
| `bash tests/device.sh` | PHK110 的 arm64-v8a、armeabi-v7a 两种 Python 运行环境均通过 Java API、Keystore、PKCE 回调、未登录静默失败、定时监控、关闭、合成硬件指标、模板及本机记录测试。策略测试包括低余额与空闲去重、挂载时跳过自动释放、掉载、一次性指定机器释放以及失败查询不触发消失事件。 |
| `bash tests/intel.sh x86_64`、`bash tests/intel.sh x86` 及真机命令测试 | 两种 x86 在 Linux 加载 Android Bionic，测试日志含缺失 Android 时区数据的警告。四种 ABI 均通过原始下载和 34 个入口、31 个独立处理函数的回归。包含模拟后端的 SDK 会话创建、名称冲突、重新关联、内核重启、同名替换后拒绝释放、指标失败隔离、指定 ID 采样。 |
| `bash build.sh --offline`、`python3 tests/artifacts.py` | 通用与四种单 ABI AAR 的 Java 类字节一致，包含 1.9.0 API。Python 适配层与源码一致，检查了共享资源、JNI、ELF 架构、依赖、64 位 LOAD 段对齐及 Demo 签名和对齐。APK 清单为 versionCode 11、versionName 1.9.0、minSdk 26、targetSdk 35。 |
| `bash tests/consumer.sh` | 在全新临时目录解压源码包，用通用 AAR 的 classes.jar 编译 SDK 指南的 6 段 Java 示例。去除 Android Library 工程依赖，改用本地 AAR 离线构建 Demo，APK 签名验证通过。 |

未进行真实 GPU/TPU 分配、第三方令牌登录、公开发布、购买订阅或真实系统包安装。目录树传输接口通过编译，线上文件传输使用单文件。没有在完整 x86 模拟器、16 KiB 真机或所有 Android 版本实测。现有 Android 前台服务和 ColorOS 冻结限制仍适用。

## 1.3.0 用量、会话和 Drive 监控

PHK110（Android 16）使用已有的 Google 登录测试。首次测试授权等待结束后，`sessions` 确认服务器没有活动会话。覆盖安装含窗口复用和过期补查修复的 1.3.0 后，再次创建 CPU 会话 `monitorb7` 做真实挂载和连续监控。

| 范围 | 结果 |
| --- | --- |
| 真实账号与 CPU 会话 | 新建一个 CPU 会话后，`snapshot` 读到余额、每小时消耗、1 个实例、会话名及 CPU / STANDARD 规格，Drive 为 `UNMOUNTED`。随后释放该会话。 |
| 前台连续采样 | Demo 在 15 秒间隔下收到了多次快照，界面显示采样时间、次数及空会话列表。 |
| 后台观察 | PHK110 首次退到桌面 96 秒没有刷新。授予通知权限后再次测试，系统报告前台服务仍在运行，但 ColorOS 的 OplusHansManager 记录该进程被冻结 78 秒。17:22:47 回到应用时仍是 17:21:18 的第 7 次更新，界面提示数据过期。自动补查后于 17:22:57 看到第 9 次更新。 |
| 真实 Drive 授权 | 执行 `drive create -s monitorb7`，在系统浏览器确认授权后返回 Demo 确认。授权传递与挂载完成，退出码 0。 |
| 同一监控订阅，第 1 次更新（17:19:38） | 计费实例数 1，活动会话 `monitorb7`，CPU / STANDARD，独立挂载探测结果为 `MOUNTED`，路径 `/content/drive`。 |
| 第 3 次更新（17:20:12） | `drive unmount -s monitorb7` 完成同步卸载，退出码 0。会话和计费实例仍在，监控状态切换到 `UNMOUNTED`。 |
| 第 6 次更新（17:20:58） | `stop -s monitorb7` 释放成功，`sessions` 确认服务器无活动会话，两条命令均返回 0。监控面板显示计费实例数 0、暂无活动会话。 |

本轮未列出、读取或写入个人云盘文件。挂载探测和卸载操作分别由监控接口与 Drive 命令执行。前台测试使用 15 秒间隔，手动执行的命令结束后还会触发刷新。

### 允许后台运行后的复测

Demo 增加应用设置入口和恢复后的采样间隔提示后，五份 AAR 的 SHA-256 均未变化。用户在手机设置中允许后台运行，系统确认应用所在 UID 已加入设备空闲白名单。使用空会话和 15 秒间隔再测。17:27:19 退到桌面，17:27:23 ColorOS 的 OplusHansManager 在 `StrictMode-3|LcdOn` 场景冻结应用。前台服务标志始终为真，通知的更新时间未变化。17:28:43 回到应用时仍显示 17:27:12 的样本并提示过期。17:28:52 已恢复到第 3 次更新，界面显示上次两次更新相隔 95 秒。停止监控后确认前台服务已结束。这一轮未创建运行时。

离线测试以模拟的 Colab 接口与挂载表覆盖多会话、远端会话、本地缓存损坏、自定义路径、四种 Drive 状态、限流、网络错误及超时。校验输出不含运行时代理地址或令牌，监控不分配实例、不清理会话记录。真机另行验证 Java 解析双会话结果、空值、只读列表、用量接口单独失败及最小间隔限制。测试目录与 Demo 的账号数据隔离。

### 制品和架构

通用 AAR、四个单 ABI AAR 和 Demo APK 通过资产比对、ELF 依赖与架构校验。Demo 已通过签名和 16 KiB 对齐检查。四种 ABI 均通过原始下载测试及全部 34 个入口的离线回归，其中 31 个独立命令、3 个别名。Android 扩展为 `drive` 与 `snapshot`。

PHK110 在 arm64-v8a 和 armeabi-v7a 两种解释器下均通过 Java 监控测试。未登录时同步和周期采样均返回 `AUTH_REQUIRED`，没有请求浏览器交互。5 秒间隔连续返回两个样本，手动刷新又返回一个样本，关闭后 6 秒未收到回调。x86 和 x86_64 的命令测试使用 Linux 上的 Android Bionic，未使用完整模拟器。

## 1.2.1 Google Drive 真机回归

PHK110（Android 16，arm64-v8a）覆盖安装通用 Demo，保留已有 OAuth 登录。1.2.0 曾在打开浏览器后两次返回 `RuntimeError`，旧版未保存具体错误原因。1.2.1 将浏览器确认移至内核挂载命令之前。检查挂载点后关闭探测连接，确认授权已传递给目标运行时，再重新连接同一个内核，以支持标准输入的交互模式执行挂载。

| 真机操作 | 实测结果 |
| --- | --- |
| 绑定 Google Drive → 创建并绑定 | 新建 CPU 会话，打开 Google 授权页。手机确认后，授权传递成功，云端文件系统与个人云盘目录检查通过，退出码 0 |
| 独立进程执行 `drive status -s 会话名` | 已挂载，退出码 0 |
| `drive unmount -s 会话名` | 同步并卸载成功，退出码 0 |
| 再次执行 `drive status` 指定该会话 | 未挂载，退出码 3，符合接口约定 |
| `stop` 指定本轮会话，随后执行 `sessions` | 会话已释放，服务器无活动会话，两条命令均返回 0 |

本轮没有列出、读取或写入云盘文件。重挂载、拒绝授权和断线恢复使用离线测试。新增用例校验授权在挂载请求之前完成、授权失败不发起挂载、已挂载时不重复授权，以及连接中断后仅检查状态且不重放挂载。两种 ARM 在 PHK110、两种 x86 在 Linux 加载 Android Bionic 环境中均通过 33 个入口的离线回归。五份 AAR 与 Demo 已通过制品校验。

## 1.2.0 Drive 扩展

通用版与四个单架构 AAR 均已构建，Demo APK 已覆盖安装在 PHK110。原登录状态保留，`sessions` 首次查询成功。arm64-v8a、armeabi-v7a 在该手机上运行，x86、x86_64 通过 Linux 加载 Android Bionic 运行。四种环境均通过 [命令回归](tests/commands.py)，共 33 个入口、30 个独立命令，其中 `drive` 是 Android 新增命令。两种 ARM 还通过 Java 入口验证 Drive 帮助、未知会话抛出异常以及危险路径在申请资源前被拒绝。

[Drive 回归](tests/drive.py) 在临时 HOME 中模拟挂载表、Google 回调、网络和内核，实际执行生成的远端 Python。覆盖取消选择、无会话创建、自动清理、已有会话保留、重复挂载、重新挂载、同步卸载、路径验证、多会话选择、拒绝非受信任的授权地址、未收到状态时拒绝报告成功。该测试不访问用户云盘。

首次在线测试从 Demo 点击「绑定 Google Drive」，确认创建 CPU 会话，收到 Google 授权请求并打开浏览器。授权确认超时后，初版仍在等待内核返回。手动中断本地命令后，`drive unmount` 返回未挂载，`stop` 成功，随后 `sessions` 确认没有活动会话。修订版将授权等待移至独立线程，取消或失败时向内核回复错误，并通过离线测试校验该错误分支。后续真机结果见上方 1.2.1 记录。

## 1.1.0 制品的命令覆盖率

以 Google 上游提交 `8ba63ff` 为基准。五份 AAR 中的 `src/colab_cli` 对应文件均与上游 23 个文件逐字节一致。Android 适配由额外的 `mobile.py` 在运行时加载。

| 统计口径 | 结果 | 范围 |
| --- | --- | --- |
| 命令帮助 | 32/32 | 四个 ABI，含隐藏命令及别名 |
| 离线命令回归 | 29/29 | x86 和 x86_64，按命令处理函数去重。另测 start、README 和 SKILL 三个别名 |
| 历次真实联网验证 | 10/29 | ARM64 手机上的 whoami、new、sessions、exec、ls、upload、download、rm、ssh、stop。包括 1.0 记录，1.1.0 仅复核 sessions 联网 |

联网比例的分母也包含无需联网的命令。三行结果不可相加，均不代表所有参数组合或全部场景通过。新版 ARM 回归结果见上方 1.2.0 记录。

### 离线回归范围

运行 `bash tests/intel.sh x86_64` 或 `bash tests/intel.sh x86`。脚本从对应 AAR 解包，使用 Android Bionic 执行 [commands.py](tests/commands.py)。测试以临时目录作为 HOME 和工作目录，阻止 Python 发起网络连接和启动外部程序。加载 Android 适配后，在同一进程调用实际 Typer 命令。脚本按注册表检查覆盖范围，新增命令未测试时会失败。

| 命令 | 实际检查 | 模拟边界 |
| --- | --- | --- |
| help、version、readme、skill | 子命令帮助、版本、文档内容和大小写别名一致性 | 读取制品内资源 |
| whoami、logout | 过期凭据刷新后回存、ADC 读取、登出清理 | 合成凭据、模拟密钥存储、刷新及 tokeninfo 响应 |
| pay、url、update | 浏览器回调地址、升级版本缓存、拒绝自安装 | 浏览器、PyPI 和公告响应 |
| test-public-api、usage | 区分两个 API 的可用性、余额格式 | 服务端结果 |
| new、sessions、status、restart-kernel、stop | 多会话状态、加速器选项、代理令牌更新、重启调用和清理 | 分配、内核及释放接口 |
| ls、upload、download、edit、rm | 二进制逐字节往返、临时文件修改回传、删除请求 | HTTP 返回和编辑回调 |
| exec、repl、run、log | Notebook 输出写回、PNG 字节、逐行提交、退出码 7、断线清理、四种历史导出格式 | 内核执行结果 |
| install、auth、drivemount | 远端代码生成和语法、标准输入选项、Drive 成功和 HTTP 403 的协议回复 | 内核及凭据传播服务，不授予权限 |
| ssh | Android SSH 路径、代理命令、非终端参数及退出码 | 进程调用 |

另用模拟 Jupyter 客户端运行实际消息循环，验证忽略其他请求的输出、区分 stdout 和 stderr、启动超时重试、输出超时、掉线报错和关闭通道。执行中掉线不会自动续跑。上游 `exec`、`run` 和 `repl` 的流式执行设置 `allow_stdin=False`，标准输入可提交代码，但代码内部的 `input()` 不能继续向用户提问。Drive 拒绝测试仅检查握手响应，挂载是否成功仍需真实内核确认。

## 多 ABI 版本 1.1.0

使用 Gradle Wrapper 8.11.1 和 Android Gradle Plugin 8.9.2 构建 universal、arm64、armv7、x64、x86 五份 Release AAR 及通用 Demo。四种 ABI 均采用 CPython 3.12.13。制品中的 JNI 库和运行包按字节比对。每个架构检查 ELF 机器类型、位数、解释器路径和所需库。64 位架构还检查所有 ELF LOAD 段的 16 KiB 对齐。实际手机页大小为 4 KiB，尚未在 16 KiB 系统运行。

| ABI | 环境 | 结果 |
| --- | --- | --- |
| arm64-v8a | Android 16 PHK110 | 测试进程与通用 Demo 均通过，安装后 version 和已登录的 sessions 退出码均为 0 |
| armeabi-v7a | 同一手机的 32 位兼容模式 | 32 位启动程序、授权回调、Keystore 往返和退出测试通过 |
| x86_64 | Linux x86_64 加载 Android 11 Bionic | 运行时测试通过 |
| x86 | Linux IA32 兼容环境加载 Android 11 Bionic | 发现并修复缺失的 compiler-rt 原子操作符号，运行时复测通过 |

四种架构均运行了 CLI version、32 个命令的帮助、PKCE 参数校验、模拟下载回归和 OpenSSH 版本检查。两种 ARM 的测试通过 Android Java 适配层执行。两种 x86 使用 tests/intel.sh 从 AAR 解包后在测试副本调整解释器路径，未在完整 Android 模拟器上安装或验证 Keystore、UI 和真实登录。Linux 测试存在缺少 Android 时区数据的警告。

本轮已确认覆盖安装后复用既有 Google 登录，未创建新的云端会话。下方为旧版 ARM64 联网测试记录。

## 1.0 版 PHK110 在线测试

设备为 Android 16，arm64-v8a。使用 Demo 的命令栏和标准输入完成以下在线测试。账号信息及运行时地址未写入记录。

| 项目 | 验证结果 |
| --- | --- |
| Google OAuth | 用户在手机完成授权。whoami 返回 oauth2 和有效期。新命令 sessions 复用凭据成功 |
| 运行时分配 | new -s droid7k2 返回 READY，使用默认 CPU |
| 远端 Python | exec -s droid7k2 配合标准输入执行 print(6*7)，得到 42 |
| 文件列表 | ls 可见新建脚本和回传脚本 |
| SSH | ssh -s droid7k2 -- python droid7k2.py 输出 12345 |
| 文件执行 | exec -s droid7k2 -f droid7k2.py 输出 12345 |
| 文件往返 | 以 .txt 远端路径下载同一脚本，再上传为 roundtrip.py。SSH 运行 cmp 返回退出码 0 |
| Android 适配 | 独立测试进程验证 Android Keystore 合成数据加解密、logout 清除、PKCE 回调和取消授权，本测试未登出 Demo 账号 |
| CLI 加载 | 32 个注册入口的 --help 全部通过，含别名及隐藏入口 |

首次测试中，直接下载 .py 后服务端返回 Notebook JSON，原始 12 字节变成 576 字节。修订版为下载增加 type=file 和 format=base64，并拒绝将意外的 Notebook 响应写入目标文件。tests/download.py 使用模拟响应验证二进制数据、换行保留与异常响应处理。

没有测试付费 GPU/TPU、Drive 授权、ADC 真实凭据、支付或其他有额外权限和费用影响的操作。帮助测试仅验证命令加载和参数解析。

首轮清理已验证。rm 删除了 content/roundtrip.py。stop -s droid7k2 返回 Session terminated，随后 sessions 显示无活动会话。

## 修订版在线回归

使用与 dist/colab-demo.apk 相同的 APK 覆盖安装，应用冷启动后 sessions 没有要求再次登录。创建独立 CPU 会话 droid8p3，使用 exec 写入包含 print(67890) 的 12 字节脚本。直接执行 download -s droid8p3 content/raw8p3.py raw8p3.py 成功，再执行 exec -s droid8p3 -f raw8p3.py 得到 67890，退出码为 0。

将 raw8p3.py 再上传到 content/copy8p3.py，通过 ssh -s droid8p3 -- cmp raw8p3.py copy8p3.py 比较，退出码为 0，确认字节一致。stop -s droid8p3 返回 Session terminated，最终 sessions 返回 No active sessions found on server。两轮测试均未使用 GPU 或 TPU。

在独立目录解压源码包，复用已准备的上游源码、工具链和依赖缓存，改用 files(...) 直接引用通用 AAR 编译 Demo。离线 Gradle 构建通过，五份 AAR 的 SHA-256 与原始构建完全相同。
