# Colab Terminal for Android

[上游 google-colab-cli](https://github.com/googlecolab/google-colab-cli/tree/8ba63ff1702dc15a7ac47bf68d187ca826f1d9b7) 的 Android 封装。AAR 内置 CPython 3.13.8、原版 CLI、Google 的 Jupyter 客户端分支、Python 依赖、OpenSSH 和 Android 适配层。每条命令启动独立进程，手机无需 Termux、电脑代理或 Python 安装。代码在 Colab 运行时执行。Google 登录、Colab 后端和 WebSocket 都需要网络。

## 下载

[Android AAR](dist/colab.aar) · [Demo APK](dist/colab-demo.apk) · [源码包](dist/colab-android-src.zip) · [SHA-256 校验值](dist/SHA256SUMS)

克隆仓库后运行 `(cd dist && sha256sum -c SHA256SUMS)` 校验制品。重新构建后运行 `bash package.sh` 更新源码包和校验值。

## 试用

使用 arm64-v8a Android 设备。清单最低 API 26，实际测试机为 Android 16 PHK110。安装 dist/colab-demo.apk 后打开 Colab Terminal。首次启动命令会解压运行包。

1. 点「登录 / 账号」执行 whoami。在系统浏览器检查 Google 权限并授权，复制 Google 页面显示的一次性授权码，返回应用粘贴并提交。登录后可用 sessions 列出会话。auth 命令用于将凭据传入运行时，与客户端登录用途不同。
2. 命令栏输入 help、new --help 或 exec --help。可省略 colab。支持引号和反斜线转义，管道与重定向请使用下方标准输入和文件功能。
3. 确认额度后用 new 创建运行时。exec 不带文件时在标准输入框输入 print(6*7) 后点 EOF。repl 可逐行发送，/quit 退出。运行时可能消耗额度，中断本地进程不会自动释放远端资源。用 sessions 核实名称，并用 stop -s 名称 停止自己创建的会话。
4. 「导入」将 .py、.ipynb 等复制到私有工作目录，文件同名时拒绝覆盖。exec -f hello.py 可直接执行导入的脚本。download 后点「文件 / 导出」另存，edit 可编辑远端文本。
5. logout 清除本地 OAuth 及上游处理的会话令牌，不停止远端 VM，也不会撤销 Google 账号授权。上游 --auth adc 可读取工作目录中的 application_default_credentials.json，需包含 Colab 和用户邮箱权限。ADC 文件由用户管理，logout 不会删除它，切勿把不可信凭据导入应用。

## 接入 AAR

把 dist/colab.aar 放入 Android 工程 app/libs。在 app/build.gradle.kts 中加入以下内容。宿主需合并 AAR 的 INTERNET 权限。打包后必须将 JNI 库解压到 nativeLibraryDir，使独立进程可执行。若宿主已有 libc++_shared.so，请核对 ABI 和版本兼容性。

```kotlin
android {
    defaultConfig {
        minSdk = 26
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies { implementation(files("libs/colab.aar")) }
```

Java 入口是 dev.colab.mobile.Colab。完整的回调和流处理见 demo/MainActivity.java。以下片段在工作线程运行，ui 为宿主实现的 Colab.Interaction。

```java
Colab cli = new Colab(context);
File work = cli.workspace();
Process child = cli.start(ui, false, "sessions");
child.getOutputStream().close();
// 并行读取 child.getInputStream() 与 child.getErrorStream()，避免管道填满。
// 两条流排空后调用 child.waitFor() 获取退出码。
```

start 的参数依次为交互回调、是否使用逐行 REPL 和命令参数数组。通过进程标准输入写入脚本或回复提示。授权码使用独立的同 UID 本地套接字传输，不占用脚本标准输入。authorize 在工作线程等待用户返回授权码，取消返回 null。browse 处理 HTTPS 地址，edit 在应用缓存中修改临时文件。OAuth 令牌由 Android Keystore 中的 AES 密钥以 GCM 模式加密，密文保存在 noBackupFilesDir。工作文件、ADC、上游会话元数据及历史记录均属于应用私有数据，不享受相同的逐文件加密。宿主只应执行受信任的命令，避免记录授权码或敏感输出。

## 构建和测试

在 Linux x86_64 上准备 Bash、Git、curl、zip、unzip、dpkg-deb、Python 3.13、pip 和 adb。首次准备需访问 GitHub、Android SDK、Maven、PyPI、Flet 和 Termux 仓库。上游版本以 bootstrap.sh 的提交为准。依赖版本见 requirements.lock，JDK 和 Termux 索引为滚动下载。

```sh
bash bootstrap.sh
bash build.sh
adb install --no-incremental -r dist/colab-demo.apk
adb shell am start -n dev.colab.demo/.MainActivity
bash tests/device.sh
```

构建脚本使用 javac、D8、aapt2 和 Apktool 2.12.1，先生成 AAR，再解包该 AAR 组装 Demo，经 Apktool 重建、zipalign 对齐、apksigner 测试签名及校验。tools/debug.jks 只供本地调试。tests/device.sh 在 Android 16 的 adb shell 下用独立目录和合成凭据执行，检查版本、Keystore 往返、退出和 OAuth 取消路径。tests/check.py 检查上游全部命令的帮助及 PKCE 参数。测试不会创建 Colab 运行时。

## 已知边界

- 只打包 arm64-v8a。CLI 版本标签 0.7.1+8ba63ff 标识本次源码快照。上游 pyproject 声明 jupyter-kernel-client 0.9.0，但 uv.lock 固定的 Google 分支 f18e982 报告 0.8.0，本项目采用锁文件提交。
- Demo 是文本控制台，支持逐行 REPL 和 SSH 输入，不提供完整终端模拟、全屏程序或桌面快捷键。首次 SSH 默认生成应用私有 Ed25519 身份。SSH 继承上游代理及主机密钥策略。
- update 可检查更新。Android 不支持桌面版 update --install 自更新，升级需重建并安装新 APK。后台自动更新检查已关闭。
- Google 授权、账号配额、远端运行时、Drive、SSH 和实际文件传输需要在线验证。手机熄屏或应用被回收时，命令可能中断。

## 验证记录

真机结果见 [VALIDATION.md](VALIDATION.md)。本地可运行 python3 tests/artifacts.py 核对 AAR 和 APK 中的资产与原生库。tests/device.sh 还会从打包的 Python 环境运行 tests/check.py 和 tests/download.py，分别验证命令帮助与原始文件下载适配。首次使用脚本需要解锁并授权 USB 调试。它仅使用测试目录，不读取 Demo 的登录凭据。
