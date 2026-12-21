## Colab Monitor 1.0.0 与 App Gallery

[安装 Monitor](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-monitor.apk) · [安装 Terminal](https://github.com/lipopo/google-colab-cli-aar/releases/download/v2.1.0/colab-demo.apk) · [浏览 App Gallery](https://github.com/lipopo/google-colab-cli-aar/blob/v2.1.0/README.md#app-gallery)

本次仓库版本为 v2.1.0。新增独立的 Colab Monitor 1.0.0，沿用 Android SDK 和 Colab Terminal 2.0.0。两款应用可同时安装，需分别登录 Google 账号。

![Colab Monitor 三种卡片设计，示例数据](https://raw.githubusercontent.com/lipopo/google-colab-cli-aar/v2.1.0/design/amber.png)

- 2×2 卡片展示余额、每小时消耗和主机数。4×2 增加预计可用时长与机型分布。4×4 增加主机、Drive 状态和可选的 SSH 硬件指标。
- 六小时折线按本地采样绘制。支持手动刷新、调整刷新间隔、低余额提示和隐藏主机名称。
- 新增机器可读的 gallery.json，记录应用、下载链接、卡片、品牌色和图表规则。解压 colab-gallery.zip 后打开 design/amber.html 即可离线切换六种示例状态。

## 下载选择

| 文件 | 内容 |
| --- | --- |
| colab-monitor.apk | 桌面卡片与用量监控 |
| colab-monitor-src.zip | 独立 Monitor 工程，含通用 AAR 和 Gradle Wrapper |
| colab-demo.apk | Terminal、CLI 和 Notebook |
| colab.aar、四份单架构 AAR | SDK 2.0.0，支持 arm64-v8a、armeabi-v7a、x86 和 x86_64 |
| colab-android-src.zip | SDK、两个应用、构建脚本、测试和设计稿的源码 |
| gallery.json、colab-gallery.zip | 应用目录和离线设计预览 |
| SHA256SUMS、SHA256SUMS.aar | 全部下载文件及仅 AAR 的 SHA-256 清单 |

最低 Android 8.0。APK 使用测试签名。PHK110 上已验证 Monitor 登录、用量查询和空主机列表，18 种卡片组合使用合成数据测试。ColorOS 的桌面绑定与后台持续刷新尚未完成验证。若一键添加无响应，可在桌面「卡片 → 全部卡片」滑到底部进入「插件」。系统省电可能延迟刷新。

[Monitor 指南](https://github.com/lipopo/google-colab-cli-aar/blob/v2.1.0/monitor/README.md) · [SDK 接入](https://github.com/lipopo/google-colab-cli-aar/blob/v2.1.0/SDK.md)
