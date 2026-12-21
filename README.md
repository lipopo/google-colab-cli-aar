# Colab Terminal for Android

[上游 google-colab-cli](https://github.com/googlecolab/google-colab-cli/tree/8ba63ff1702dc15a7ac47bf68d187ca826f1d9b7) 的 Android 封装。AAR 内置 CPython 3.12.13、原版 CLI、Google 的 Jupyter 客户端分支、Python 依赖、OpenSSH 和 Android 适配层。每条命令启动独立进程，手机无需 Termux、电脑代理或 Python 安装。代码在 Colab 运行时执行。Google 登录、Colab 后端和 WebSocket 都需要网络。

## 下载

[Android AAR](dist/colab.aar) · [Demo APK](dist/colab-demo.apk) · [源码包](dist/colab-android-src.zip) · [SHA-256 校验值](dist/SHA256SUMS)

克隆仓库后运行 `(cd dist && sha256sum -c SHA256SUMS)` 校验制品。重新构建后运行 `bash package.sh` 更新源码包和校验值。

### 选择一个 AAR

| 制品 | 适用场景 | Gradle 任务 |
| --- | --- | --- |
| [colab.aar](dist/colab.aar) | 通用版，包含下列四种 ABI | :lib:assembleUniversalRelease |
| [colab-arm64-v8a.aar](dist/colab-arm64-v8a.aar) | 64 位 ARM 手机、平板 | :lib:assembleArm64Release |
| [colab-armeabi-v7a.aar](dist/colab-armeabi-v7a.aar) | 32 位 ARM 应用和设备 | :lib:assembleArmv7Release |
| [colab-x86_64.aar](dist/colab-x86_64.aar) | 64 位 Intel / AMD 安卓模拟器 | :lib:assembleX64Release |
| [colab-x86.aar](dist/colab-x86.aar) | 32 位 x86 Android 环境 | :lib:assembleX86Release |

宿主只需选择一份。通用版将 Python 标准库及纯 Python 依赖放在共享资源中。启动时读取 Android 选中的 libcolab.so 的 ELF 头，按实际进程架构解压扩展和 SSH 依赖。标准 ABI 过滤只处理 JNI 库，无法自动裁剪 assets 中其他架构的压缩包。若宿主只发布一种 ABI，建议选择对应的单架构 AAR，并将宿主 ndk.abiFilters 设为相同 ABI。

## 试用

支持以下四种 ABI，最低 Android 8.0（API 26）。实际测试机为 Android 16 PHK110。安装 dist/colab-demo.apk 后打开 Colab Terminal。首次启动命令会解压运行包。

1. 点「登录 / 账号」执行 whoami。在系统浏览器检查 Google 权限并授权，复制 Google 页面显示的一次性授权码，返回应用粘贴并提交。登录后可用 sessions 列出会话。auth 命令用于将凭据传入运行时，与客户端登录用途不同。
2. 命令栏输入 help、new --help 或 exec --help。可省略 colab。支持引号和反斜线转义，管道与重定向请使用下方标准输入和文件功能。
3. 确认额度后用 new 创建运行时。exec 不带文件时在标准输入框输入 print(6*7) 后点 EOF。repl 可逐行发送，/quit 退出。运行时可能消耗额度，中断本地进程不会自动释放远端资源。用 sessions 核实名称，并用 stop -s 名称 停止自己创建的会话。
4. 「导入」将 .py、.ipynb 等复制到私有工作目录，文件同名时拒绝覆盖。exec -f hello.py 可直接执行导入的脚本。download 后点「文件 / 导出」另存，edit 可编辑远端文本。
5. logout 清除本地 OAuth 及上游处理的会话令牌，不停止远端 VM，也不会撤销 Google 账号授权。上游 --auth adc 可读取工作目录中的 application_default_credentials.json，需包含 Colab 和用户邮箱权限。ADC 文件由用户管理，logout 不会删除它，切勿把不可信凭据导入应用。

## 绑定 Google Drive

Demo 点「绑定 Google Drive」，选择可信会话。没有本机可用的会话时可确认创建默认 CPU 会话，可能消耗额度。若 Google 要求授权，请在浏览器使用 Colab 登录时的账号授权，回到 Demo 点「已授权，继续」。应用会检查云端 Drive 文件系统和个人云盘目录。重复绑定已挂载目录会直接验证状态。

从 1.2.1 起，应用先检查挂载点并关闭本次检查的 Jupyter 连接，再等待浏览器授权。Google 确认已向当前运行时传递授权后，应用重新连接同一个内核执行挂载。等待浏览器确认期间没有挂起的内核命令。如果挂载或卸载时连接断开，应用会重新查询一次状态，避免重复执行操作。重挂载过程中断线时，即使仍能看到原挂载点，也无法证明重挂载完成，此时会报告错误。

「Drive 管理」提供检查、重新挂载和同步卸载。挂载后，运行时内的代码可以读写云盘。请只使用可信代码。卸载会同步待写入的更改，不会撤销账号授权或停止运行时。重新挂载会先同步卸载，若重新授权失败，Drive 可能保持未挂载。挂载仅在当前云端运行时有效。使用完可执行 `stop -s 会话名` 释放运行时。

以下命令均为 Android 扩展，原版 `drivemount` 命令仍可使用。

```sh
drive mount                 # 交互选择，无会话时先确认
drive create -s work        # 显式创建新的 CPU 会话并挂载
drive status -s work        # 退出码 0 已挂载，3 未挂载，其他值表示错误
drive unmount -s work
drive mount -s work --path /content/files
drive remount -s work --path /content/files
```

默认挂载点为 `/content/drive`。自定义路径必须在 `/content` 下，各段以英文字母、数字、下划线或短横线开头，后续也可以使用点。管理时使用相同路径。已有其他挂载点时操作会失败，避免影响已有挂载。绑定失败后仅尝试释放本次自动创建的会话。若强制中断、网络异常或应用被回收，请用 `sessions` 检查是否有遗留会话。

## 接入 AAR

把 dist/colab.aar 放入 Android 工程 app/libs。在 app/build.gradle.kts 中加入以下内容。宿主需合并 AAR 的 INTERNET 权限。打包后必须将 JNI 库解压到 nativeLibraryDir，使独立进程可执行。若宿主已有 libc++_shared.so，请核对 ABI 和版本兼容性。

```kotlin
android {
    defaultConfig {
        minSdk = 26
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies { implementation(files("libs/colab.aar")) }
```

Java 入口是 dev.colab.mobile.Colab。完整的回调和流处理见 [MainActivity.java](demo/src/main/java/dev/colab/demo/MainActivity.java)。以下片段在工作线程运行，ui 为宿主实现的 Colab.Interaction。

```java
Colab cli = new Colab(context);
File work = cli.workspace();
Process child = cli.start(ui, false, "sessions");
child.getOutputStream().close();
// 并行读取 child.getInputStream() 与 child.getErrorStream()，避免管道填满。
// 两条流排空后调用 child.waitFor() 获取退出码。
```

Drive 的 Java 接口同样在工作线程调用。以下代码使用已有的 `work` 会话。

```java
Drive drive = cli.drive(ui);
drive.mount("work");
boolean mounted = drive.isMounted("work");
// 在这里使用云盘。按需调用 drive.remount("work")。
drive.unmount("work");
```

可用 `drive.createAndMount("fresh")` 新建 CPU 会话并挂载，或 `drive.at("/content/files")` 获取指定挂载路径的接口。调用失败抛出异常，只有明确未挂载时 `isMounted` 才返回 false。宿主实现 `Colab.Interaction.authorizeDrive(url)`，在浏览器打开授权地址，等待用户确认后返回 true，取消返回 false。使用无会话名的交互命令时，`selectDriveSession(action, sessions)` 返回所选会话下标，返回 -1 取消。列表为空时仅在用户同意创建 CPU 会话后返回 0。两个新增回调默认均取消。示例见 Demo 的 MainActivity。

start 的参数依次为交互回调、是否使用逐行 REPL 和命令参数数组。通过进程标准输入写入脚本或回复提示。授权码使用独立的同 UID 本地套接字传输，不占用脚本标准输入。authorize 在工作线程等待用户返回授权码，取消返回 null。browse 处理 HTTPS 地址，edit 在应用缓存中修改临时文件。OAuth 令牌由 Android Keystore 中的 AES 密钥以 GCM 模式加密，密文保存在 noBackupFilesDir。工作文件、ADC、上游会话元数据及历史记录均属于应用私有数据，不享受相同的逐文件加密。宿主只应执行受信任的命令，避免记录授权码或敏感输出。

## 构建和测试

工程使用 Gradle Wrapper 8.11.1 和 Android Gradle Plugin 8.9.2。lib 是 Android Library 模块，demo 是 Android Application 模块，默认依赖 universalRelease。直接以项目模块引入时，宿主可在 defaultConfig 添加 `missingDimensionStrategy("abi", "universal")`。

在 Linux x86_64 准备 Bash、Git、curl、zip、unzip、dpkg-deb、binutils、Python 3.12+、pip、LLVM 的 llvm-objcopy 和 adb。可通过 LLVM_OBJCOPY 指定可执行文件路径。首次准备需联网。bootstrap.sh 下载 SDK 35、JDK 21、固定提交的上游代码、Flet CPython 3.12.13、Android 扩展和 OpenSSH。原生依赖的 URL 与 SHA-256 见 scripts/native.lock.json。32 位 x86 额外编译 LLVM compiler-rt 的原子操作支持库。

```sh
bash bootstrap.sh
bash build.sh
(cd dist && sha256sum -c SHA256SUMS)
adb install --no-incremental -r dist/colab-demo.apk
adb shell am start -n dev.colab.demo/.MainActivity
bash tests/device.sh
```

build.sh 用 Gradle 同时生成所有 Release 变体，收集到 dist，执行 ELF、签名、对齐及内容校验。Demo 使用本机 tools/debug.jks 测试签名。若自行构建的 APK 与已安装版本签名不同，不能保留数据直接覆盖安装。

也可在准备依赖后单独运行 Gradle。单个任务只产出对应制品，预处理阶段仍会准备四种原生依赖。

```sh
export JAVA_HOME="$PWD/tools/jdk"
export GRADLE_USER_HOME="$PWD/tools/gradle-home"
./gradlew :lib:assembleRelease :demo:assembleRelease
./gradlew :lib:assembleArm64Release
```

Gradle 原始产物位于 lib/build/outputs/aar 和 demo/build/outputs/apk/release。Android Studio 可直接打开项目根目录。首次导入前在 Linux 环境完成 bootstrap.sh，Gradle JDK 使用 JDK 21。

## 已知边界

- CLI 版本标签 0.7.1+8ba63ff 标识本次源码快照。上游 pyproject 声明 jupyter-kernel-client 0.9.0，但 uv.lock 固定的 Google 分支 f18e982 报告 0.8.0，本项目采用锁文件提交。
- Demo 是文本控制台，支持逐行 REPL 和 SSH 输入，不提供完整终端模拟、全屏程序或桌面快捷键。上游 exec、run 和 repl 关闭了内核 stdin，提交的 Python 代码不能通过 input() 继续提问。首次 SSH 默认生成应用私有 Ed25519 身份。SSH 继承上游代理及主机密钥策略。
- update 可检查更新。Android 不支持桌面版 update --install 自更新，升级需重建并安装新 APK。后台自动更新检查已关闭。
- Google 授权、账号配额、远端运行时、Drive、SSH 和实际文件传输需要在线验证。手机熄屏或应用被回收时，命令可能中断。

## 验证记录

命令覆盖率、模拟范围和真机结果见 [VALIDATION.md](VALIDATION.md)。本地可运行 python3 tests/artifacts.py 核对 AAR 和 APK 中的资产与原生库。tests/device.sh 和 tests/intel.sh 都会在打包的 Python 环境中运行 tests/check.py、tests/download.py 和 tests/commands.py，分别验证命令帮助、原始文件下载及 30 个独立命令和 3 个别名的离线行为。运行 tests/device.sh 前请解锁并授权 USB 调试。它仅使用测试目录，不读取 Demo 的登录凭据。

在启用了 IA32 兼容的 x86_64 Linux 上，可用 `bash tests/intel.sh x86` 和 `bash tests/intel.sh x86_64` 补充测试。需要 e2fsprogs 的 debugfs、Android 11 系统镜像及约 6 GiB 临时磁盘空间。脚本只修改测试副本的 ELF 解释器路径。测试范围与已知限制见验证记录。
