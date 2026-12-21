# Colab Monitor

独立 Android 应用，包名 `dev.colab.monitor`，最低 Android 8.0。直接依赖 `dist/colab.aar` 2.0.0，支持 arm64-v8a、armeabi-v7a、x86 和 x86_64。与 Colab Terminal 分开安装，凭据和本地名称不共享。

## 使用

1. 打开 Colab Monitor，点「使用 Google 账号登录」。在系统浏览器完成授权，把一次性授权码粘贴回应用。
2. 切换预览，点「添加卡片到桌面」。如启动器未显示确认窗口，请从桌面小组件列表选择 Colab Monitor。ColorOS 16 可双指捏合桌面，在「卡片」的「全部卡片」滑到底部进入「插件」。[OPPO 插件入口说明](https://support.oppo.com/cn/answer/?aid=SI2106555)
3. 小卡显示余额、速率和主机数，中卡增加预计时长与机型分布，大卡显示前两台主机及 Drive 状态。点卡片打开应用，点大卡主机行查看详情。点右上角刷新。
4. 如需硬件指标，先在活动主机列表中选择自己的会话并绑定本地名称，再启用 SSH 采样。采样不可用时显示横线。隐藏主机名会用 ID 前四位代替名称。
5. 退出登录清除应用的 OAuth 凭据、用量与监控快照，不释放远端主机。

三种尺寸共用一份私有缓存和刷新计划。折线是最近六小时账号每小时 CU 消耗速率，每分钟最多保留一个点。长时间缺测会断开曲线。按当前速率估算余额可用时间，速率为零时不显示时长。低余额提醒是卡片上的颜色和文字提示。

桌面有卡片且已登录时，JobScheduler 按选定的 15、30、60 或 120 分钟间隔请求更新。后台调度可能受系统省电、冻结和网络影响。卡片是上次渲染的快照，请查看时间戳。下次渲染时，超过设置间隔加一分钟的数据标记为过期。主机或用量查询失败时保留该项上一次成功结果。配置和最近的主机数据保存在应用私有目录，OAuth 由 AAR 使用 Android Keystore 保护。

## 构建与测试

在工程根目录执行 `bash monitor/build.sh --offline`。沿用仓库 Android 工具链和测试签名，输出 `dist/colab-monitor.apk`。若从 SDK 源码包构建，先放入通用 AAR 或运行根目录的 `bash build.sh`。

`./gradlew :monitor:assembleReleaseAndroidTest` 构建真机测试包。安装应用和测试包后，运行 `adb shell am instrument -w dev.colab.monitor.test/dev.colab.monitor.WidgetCheck`。测试使用隔离的合成数据，输出三张 PNG 的 Base64 和检查结果。测试会重启应用进程，请先完成登录流程。
