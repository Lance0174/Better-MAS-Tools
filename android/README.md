# Android 本地客户端工程

Android 应用使用 Kotlin、Jetpack Compose 与官方 Miuix。Chaquopy 在应用进程内运行 CPython。共享业务保留在 `app/`，Android 自行管理导航、文件选择、网络与加密存储。

| 路径 | 职责 |
| --- | --- |
| `android/app/src/main/java/io/github/lance0174/bmat/NativeMainActivity.kt` | Compose 入口、系统文件选择和安装器 |
| `android/app/src/main/java/io/github/lance0174/bmat/NativeApp.kt` | 窗口边距、启动、引导、主题和页面导航 |
| `android/app/src/main/java/io/github/lance0174/bmat/EmbeddedEngine.kt` | 应用进程内的解释器、请求、取消和启动状态 |
| `android/app/src/main/java/io/github/lance0174/bmat/NativeCaptcha.kt`、`android/captcha/` | 官方验证页的隔离载入和本次验证结果回传 |
| `app/core/android_embedded.py`、`app/core/android_runtime.py` | Python 事件循环、已有 API 的进程内访问、状态恢复及前台调度 |
| `app/services/android.py` | 平台请求和状态存储的业务侧适配 |
| `android/app/build/native-prepared/` | 准备脚本生成的插图、授权、验证页、Python 源码和 wheel |
| `android/app/src/test/` | 原生策略、日志和更新安装策略回归 |
| `android/app/src/e2e/`、`tests/e2e_android.py` | 无联网权限的专用 APK、合成平台响应和模拟器端到端测试 |

启动先绘制 Compose 界面，再初始化解释器。已完成的初始化随进程复用，Activity 重建读取同一份应用外观偏好。加密状态读取成功后可进入页面，网络和资料库在各自入口加载。新旧系统桌面图标通过原 Activity 名称的别名指向同一 Kotlin 入口。

源码、编译和验证流程见 [Android 使用和构建说明](../docs/ANDROID.md)。
