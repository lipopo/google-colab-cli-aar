# Android 验证记录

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
