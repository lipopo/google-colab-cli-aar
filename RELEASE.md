## Colab Android SDK 2.0.0

- 新增 Notebook 编辑器和 Java API。可新建、打开、编辑及保存 nbformat 4 文件，在同一 Jupyter 内核中执行当前格或全部代码，预览富媒体输出并中断执行。
- 集成 Drive 挂载管理、运行时资源采样、任务重连与日志、分块文件传输、GitHub、Hugging Face、环境模板、历史和用量提醒。
- 保留上游 CLI 调用方式与四种 Android ABI，最低 Android 8.0（API 26）。

## 选择制品

宿主应用只需引用一份 AAR。通用版为 `colab.aar`，也可选用 arm64-v8a、armeabi-v7a、x86 或 x86_64 单架构版。Demo APK 使用测试签名，供体验与验证。源码包中包括构建脚本、源码和测试，首次构建需准备外部依赖。使用 SHA256SUMS 校验下载文件。

请只执行可信的 Notebook。代码能访问运行时中的文件与凭据。运行可能消耗 CU，关闭应用不会释放机器。硬件采集、任务、远端 Notebook 文件读写需要运行时支持 SSH。Android 后台刷新可能受系统限制。

[快速上手](https://github.com/lipopo/google-colab-cli-aar/blob/v2.0.0/README.md) · [SDK 指南](https://github.com/lipopo/google-colab-cli-aar/blob/v2.0.0/SDK.md) · [验证范围](https://github.com/lipopo/google-colab-cli-aar/blob/v2.0.0/VALIDATION.md)
