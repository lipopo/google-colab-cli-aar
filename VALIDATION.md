# PHK110 真机验证记录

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
