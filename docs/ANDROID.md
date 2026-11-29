# Android 客户端

Better-MAS-Tools 支持 Android 10 起的 ARM64 和 x86_64 设备。界面使用 Kotlin、Jetpack Compose 和官方 Miuix。Chaquopy 在应用进程中运行共享的社区业务代码，通过 Android HTTPS 适配执行请求。引擎通过进程内 ASGI 调用复用接口，手机不创建 HTTP 监听。

## 启动和数据

启动首帧展示本机进度，后台加载内置 CPython、解密状态并初始化接口。首页出现后可独立加载日历、资料库和便笺。打开时签到与按北京时间的定时签到仅在应用前台调度。Android 支持手动官方人机验证。

读取加密状态失败时会显示重试和诊断日志。诊断可通过系统文件选择器导出。原有应用 ID、固定签名、Keystore 别名和加密文件格式沿用旧版，覆盖安装可保留账号、抽卡记录和引导状态。应用在私有目录保存状态，安装器由用户确认。卸载会清除本机数据和密钥。

## 构建

需要 Python 3.12、JDK 17、Android SDK platform 35 和 build-tools 35.0.0。Gradle Wrapper 固定 8.14，AGP 固定 8.10.1，Kotlin 及 Compose 编译插件固定 2.2.10。运行依赖包括 Miuix 0.5.1 和 Chaquopy 17.2.0。通过终端环境变量传入 `JAVA_HOME`、`ANDROID_SDK_ROOT`、`ANDROID_HOME`、`GRADLE_USER_HOME` 以及指向 Python 3.12 可执行文件的 `BMT_BUILD_PYTHON`。

```powershell
python scripts/prepare-android-native.py
Push-Location android
try {
    .\gradlew.bat --no-daemon :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug :app:lintRelease
} finally { Pop-Location }
python scripts/verify-android-signing.py android/app/build/outputs/apk/release/app-release.apk
```

准备脚本校验两种 ABI 的 Pydantic Core wheel，并同步 Python 业务代码、插图、验证页与授权说明。版本固定于 `android/requirements-python.txt` 与 Gradle 脚本。运行时资源和包进入 APK，手机首次启动可离线完成。已缓存 wheel 时可以用 `prepare-android-native.py --offline`，Gradle 的仓库依赖仍需事先缓存。

正式 APK 使用同一证书。准备本地忽略的 `android/keystore.properties` 或提供 `ANDROID_KEYSTORE_PATH`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。发布前将实际 APK 的证书与 `android/signing-certificate.sha256` 比对。 [发布流程](RELEASE.md)

## 验证

端到端测试使用独立模拟器。E2E APK 采用专用包名，清单移除了互联网和安装其他 APK 的权限。测试点击真实 Compose 页面和 Android 系统选件，运行 Chaquopy 业务接口及 Keystore 存储，并用合成返回值模拟社区、更新服务和人机验证 SDK。

从仓库根目录准备原生构建资源后运行以下命令。将 `$TestSerial` 设为 `adb devices` 中的测试模拟器序列号。

```powershell
Push-Location android
try { .\gradlew.bat --no-daemon :app:assembleE2e } finally { Pop-Location }
python -X utf8 tests/e2e_android.py --serial $TestSerial `
    --adb "$env:ANDROID_SDK_ROOT/platform-tools/adb.exe" `
    --aapt "$env:ANDROID_SDK_ROOT/build-tools/35.0.0/aapt.exe"
```

测试从空状态开始，覆盖启动与重启、账号绑定及角色选择、便笺、签到、抽卡、日历、外观、资料库、软件更新和日志。逐项结果写入 `local/android-e2e/results.json`。可用 `--adb-port` 和 `--report` 指定隔离 ADB 服务端口以及结果路径。

账号回归同时检查空白名称被拒绝、取消后账号列表为空、名称去除首尾空白，以及米游社扫码后能查询昵称、UID 和区服。采用游戏昵称保存后，重启并重新进入账号编辑器再次查询角色。扫码夹具只接受新版角色接口请求。

从 0.2.0 迁移时按页面核对原有入口。首页活动轮播、签到汇总、便笺原图与角色选择沿用原数据。首页与便笺页共享选中的角色，便笺可调整展示顺序，并在详情中显示资源、每日和每周任务以及查询状态。抽卡保留明日方舟森空岛绑定、各游戏已有的官方链接和 JSON、终末地小黑盒补录及撤销。设置保留系统与手动主题，更新页默认沿用当前版本所属通道。运行日志支持搜索、级别过滤、暂停、分页和导出。

Android 原生端的社区验证使用官方手动流程，旧配置里的验证码模式值保留在升级数据中。

固定签名包的覆盖升级和存储损坏后的重试分别由设备检查与后端回归覆盖。官方扫码、短信、验证码与签到仍需用测试账号联调。
