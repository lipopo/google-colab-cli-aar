# Android 验证记录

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
