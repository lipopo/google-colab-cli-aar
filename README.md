# Google Colab for Android

[App Gallery](#app-gallery) · [SDK 接入与 API 示例](SDK.md) · [1.4 至 1.9 实施计划](ROADMAP.md) · [分阶段验证](VALIDATION.md)

[v2.1.0](https://github.com/lipopo/google-colab-cli-aar/releases/tag/v2.1.0) 包含两款可独立安装的应用。用 **Colab Monitor** 在桌面查看余额和主机，用 **Colab Terminal** 执行命令和 Notebook。两款应用使用 Android SDK 2.0.0，分别登录。

[上游 google-colab-cli](https://github.com/googlecolab/google-colab-cli/tree/8ba63ff1702dc15a7ac47bf68d187ca826f1d9b7) 的 Android 封装。AAR 内置 CPython 3.12.13、原版 CLI、Google 的 Jupyter 客户端分支、Python 依赖、OpenSSH 和 Android 适配层。每条命令启动独立进程，手机无需 Termux、电脑代理或 Python 安装。代码在 Colab 运行时执行。Google 登录、Colab 后端和 WebSocket 都需要网络。

## App Gallery

### Colab Monitor · 1.0.0

[下载 Monitor APK](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-monitor.apk) · [独立源码包（含 AAR）](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-monitor-src.zip) · [安装与使用](monitor/README.md)

用桌面卡片查看账号还剩多少 CU、当前每小时消耗多少，以及哪些主机仍在运行。点击右上角可手动刷新。以下预览由 Android 在 PHK110 上使用合成数据绘制。

| 小号 2 × 2 | 中号 4 × 2 | 大号 4 × 4 |
| --- | --- | --- |
| <img src="monitor/src/main/res/drawable-xxhdpi/small_preview.png" width="166" alt="小卡显示 CU 余额、消耗速率和主机数"> | <img src="monitor/src/main/res/drawable-xxhdpi/medium_preview.png" width="348" alt="中卡显示预计可用时长和机型分布"> | <img src="monitor/src/main/res/drawable-xxhdpi/large_preview.png" width="348" alt="大卡显示两台主机的挂载状态和硬件指标"> |
| 余额、速率和主机数 | 增加预计时长和机型分布 | 展示前两台主机及可选的硬件指标 |

**如何读图**

- 底部橙色折线表示近 6 小时的账号消耗速率（CU/h），右端圆点表示最后一次采样。首次使用需积累至少两个采样点。长时间缺测时断线，过期或查询失败时曲线变灰。
- 预计可用时长等于余额除以当前消耗速率。零消耗时显示横线。该估算无法预测单台主机何时回收。
- 大卡的橙色进度条显示 GPU 或 CPU 使用率，灰色条显示内存占用。需要先在 Monitor 中为自己的主机命名并开启 SSH 采样。指标缺失时显示横线。
- 余额达到提醒阈值时，卡片增加橙色描边和「余额低」标签。默认阈值为 10 CU，可自行调整或关闭。

[查看低余额效果](design/amber-low.png) · [下载离线交互稿和预览图](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-gallery.zip) · [应用与图表元数据](gallery.json)

登录后可选择 15、30、60 或 120 分钟刷新间隔。Android 后台调度可能延迟，请以卡片时间戳为准。ColorOS 如未弹出添加确认页，可在「卡片 → 全部卡片」滑到底部进入「插件」。PHK110 的桌面绑定和持续后台刷新尚未完成验证。

### Colab Terminal · 2.0.0

[下载 Terminal APK](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-demo.apk) · [工程源码](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-android-src.zip) · [快速试用](#试用)

在手机上运行 Colab CLI，管理会话、挂载 Drive、传输文件和重连任务。原生 Notebook 编辑器支持连续执行单元格、预览富媒体输出、中断和保存。

### Gallery 数据与构建

[gallery.json](gallery.json) 的 `apps` 按包名标识应用。`widgets` 记录尺寸、预览图和字段，`design.charts` 描述折线和资源条的来源、单位及缺测处理。图片路径相对于仓库根目录，外部页面可拼接 `assetBaseUrl`。解压 `colab-gallery.zip` 后打开 `design/amber.html` 可离线切换六种状态。

运行 `bash monitor/build.sh` 可用仓库中的通用 AAR 构建 Monitor。运行 `python3 scripts/gallery.py` 校验目录并生成独立源码包和图集。GitHub Actions 在发布前验证两个 APK、五份 AAR、源码和 Gallery。两款 APK 均使用测试签名。

## 下载

[Android AAR](dist/colab.aar) · [Monitor APK](dist/colab-monitor.apk) · [Demo APK](dist/colab-demo.apk) · [源码包](dist/colab-android-src.zip) · [SHA-256 校验值](dist/SHA256SUMS)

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

Demo 顶部的「任务 / 历史」可选择机器、提交远端 Python 脚本、查看日志、取消任务及维护本机记录。「CPU 自检」会先确认，再创建临时 CPU 机器，验证环境、文件、重连、提醒和释放。可能消耗 CU，请保持应用在前台。意外退出后请用 sessions 核实 check 开头的测试机器。

## Notebook

1. 从顶部「Notebook」新建一个工作区文件，也可先从「导入」选择已有的 .ipynb。支持 nbformat 4，打开时不会执行文件内容。
2. 在编辑器中用「目录」或「上一格 / 下一格」切换，添加代码或 Markdown、修改源码、预览、删除和保存。返回时可选择放弃未保存的修改。导入后编辑的是应用私有副本，通过「文件 / 导出」另存到外部。
3. 在终端登录并准备可信的已命名会话。点「运行本格」或「运行全部」，选择机器并确认。整本运行按顺序跳过非代码格，出错即停。图像、HTML 表格、文本和异常直接在当前格下方预览。保存文件才会写回结果。
4. 「中断」请求中断当前 Jupyter 内核，请等待回复再操作。使用独占内核，避免与其他客户端或 CLI 同时执行。已做出的远程修改无法撤销。不要运行来历不明的文件，代码可读取运行时中的凭据和已挂载的 Drive。
5. 横向滑动顶部操作栏可找到「笔记本自检」。确认后新建可能消耗 CU 的 CPU 会话，自动验证执行、富媒体、远端保存和中断，最后释放本次机器。若应用被终止，请检查 sessions 中本次 nb 开头的会话。

详见 [Notebook API](SDK.md#20-notebook)。

## 持续监控

在 Demo 顶栏点「监控」，选择 15 秒、30 秒、1 分钟、2 分钟或 5 分钟，点「开始监控」。首次立即查询，后续从上次查询结束时计时。点「返回」可继续运行命令。「立即刷新」可提前采样，命令执行完毕也会触发刷新。在面板或通知中点「停止监控」仅取消本机查询，已创建的会话和已挂载的 Drive 保持原状。

| 数据 | 来源及含义 |
| --- | --- |
| 用量 | 账号的 CU 余额、每小时消耗和计费接口报告的实例数。与上游 `usage` 一致，不含单台机器的 CPU 或内存利用率。 |
| 会话 | 从 Colab 查询当前账号的活动实例、硬件和规格。优先显示本地名称，其他实例用稳定的匿名 ID 标识。两个接口的实例数可能短暂不同。 |
| Drive | 对每台机器通过 Jupyter 读取挂载表，并只查询个人云盘根目录的元数据。可识别默认路径及自定义路径，无需先在本机绑定。不会列出云盘文件、执行内核代码、创建实例或主动挂载。 |

监控面板可选两项扩展，默认关闭。「采集硬件指标」对本机已命名的机器使用 SSH，显示 CPU、内存、磁盘、网速、内核与可用的 NVIDIA 数据。「记录历史与提醒」会记录会话变化，检查已跟踪任务并提示低余额、任务结果、掉载和会话结束。两项都开启时还会检查持续空闲 15 分钟的机器。Demo 普通监控没有自动释放规则。详见 [SDK 接入指南](SDK.md)。

默认监控只在内存中保存最新一次结果，界面显示采样时间和次数。超过一个刷新间隔再加 60 秒仍未更新时会标记过期，回到前台会补查，并显示最近一次超出时限的两次更新相隔多少秒。可以先在终端执行 `snapshot`，以 JSON 查看一次结果。未登录时需主动执行 `whoami` 登录，后台查询不会弹出授权页面。

若后台刷新经常中断，可从监控面板点「打开应用设置」，检查手机对该应用的后台运行限制。允许后台运行可能增加耗电。PHK110 实测即使允许通知和后台运行，ColorOS 仍会冻结应用进程，详见 [验证记录](VALIDATION.md)。在该设备上需要连续观察时，请将 Demo 保持在前台。恢复后只补查当前状态，无法还原冻结期间的状态变化。

Demo 由用户启动 `dataSync` 前台服务，通知权限可选。系统休眠、厂商省电策略或进程回收可能推迟或停止刷新。移除 Demo 任务会停止服务，重启后需要手动开启。按 [Android 前台服务超时说明](https://developer.android.com/develop/background-work/services/fgs/timeout)，Android 15 及以上对目标 API 35 及以上应用的这类服务设有每 24 小时合计 6 小时的后台运行上限。监控不会主动发送保活请求，也不能保证云端实例持续运行。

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

### 监控 API

`cli.snapshot()` 会阻塞，放在工作线程中调用。持续订阅由 [ColabMonitor](lib/src/main/java/dev/colab/mobile/ColabMonitor.java) 管理。宿主保存返回的句柄，在不再需要时关闭。

```java
import dev.colab.mobile.ColabMonitor;

// 在 Activity 中启动。render 为宿主提供的界面更新方法。
ColabMonitor monitor = cli.monitor(60, sample ->
    runOnUiThread(() -> render(sample)));

// 按需读取或刷新
ColabMonitor.Snapshot latest = monitor.latest(); // 首次回调前为 null
monitor.refresh();

// 在宿主结束订阅时调用
monitor.close();
```

- 每个订阅串行采样，间隔最小 5 秒。采样中的多次 `refresh()` 合并为一次追加查询。单个采样子进程最多等待 60 秒。回调在工作线程执行。建议同一账号共享一个订阅，在退出账号之前关闭它。
- `Snapshot.timestampMillis` 为采样完成时间。检查 `usageError` 后读取 `usage.balance`、`hourly`、`count`。仅在 `sessionsError == null` 时，空的 `sessions` 才表示无活动会话。错误包括 `AUTH_REQUIRED`、`NETWORK`、`TIMEOUT`、`RATE_LIMIT` 和 `UNAVAILABLE`，各项独立返回。
- `Session` 包含 `id`、`name`、`variant`、`accelerator`、`shape`、`localBusy`、`drive`、`path` 和 `driveError`。没有本地记录时，名称和本机任务标记均为 null。`localBusy` 只表示本地 CLI 记录的任务，无法判断其他客户端的执行状态。
- `MOUNTED` 表示已挂载且根目录可访问，`UNMOUNTED` 表示挂载表确认没有 Drive，`UNAVAILABLE` 表示已有挂载但未找到可用的个人云盘目录。`UNKNOWN` 表示无法确认，需检查 `driveError`。请勿据此自动重挂载。

AAR 不申请通知或前台服务权限。订阅的生命周期受宿主进程限制，需要后台监控时可参考 [MonitorService](demo/src/main/java/dev/colab/demo/MonitorService.java) 和 [Demo 清单](demo/src/main/AndroidManifest.xml)。

### Drive API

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

命令覆盖率、模拟范围和真机结果见 [VALIDATION.md](VALIDATION.md)。使用 `python3 tests/sdk.py -v` 可在 Linux 临时目录回归远端代码、文件传输、Git 与环境模板。完成构建后可运行 `bash tests/consumer.sh`，从源码包编译文档示例和独立 AAR 消费工程。另可运行 python3 tests/artifacts.py 核对 AAR 和 APK 中的资产与原生库。tests/device.sh 和 tests/intel.sh 都会在打包的 Python 环境中运行 tests/check.py、tests/download.py 和 tests/commands.py，分别验证命令帮助、原始文件下载及 31 个独立命令和 3 个别名的离线行为。运行 tests/device.sh 前请解锁并授权 USB 调试。它仅使用测试目录，不读取 Demo 的登录凭据。

在启用了 IA32 兼容的 x86_64 Linux 上，可用 `bash tests/intel.sh x86` 和 `bash tests/intel.sh x86_64` 补充测试。需要 e2fsprogs 的 debugfs、Android 11 系统镜像及约 6 GiB 临时磁盘空间。脚本只修改测试副本的 ELF 解释器路径。测试范围与已知限制见验证记录。
